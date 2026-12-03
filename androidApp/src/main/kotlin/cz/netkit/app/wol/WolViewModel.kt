package cz.netkit.app.wol

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.R
import cz.netkit.app.ssh.AndroidSecretStore
import cz.netkit.app.ssh.SshStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import cz.netkit.shared.wol.WolController
import cz.netkit.shared.wol.WolDeviceStore
import cz.netkit.shared.wol.WolDeviceDraft
import java.util.UUID
import android.net.Uri
import android.provider.DocumentsContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import android.os.SystemClock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import cz.netkit.shared.wol.decodeWolImportAny
import cz.netkit.shared.wol.encodeWolExport
import cz.netkit.shared.wol.encodeWolCsvExport
import cz.netkit.shared.wol.wolGroupFromNote
import cz.netkit.shared.wol.WOL_TRANSFER_LIMIT
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.wol.widget.WolWidgets
import cz.netkit.shared.nav.AppRecordKind
import cz.netkit.shared.wol.uniqueWolDevicesByKey

open class NetKitApplication : Application() {
    open val devices: WolDeviceStore by lazy { createDeviceStore() }
    protected open fun createDeviceStore(): WolDeviceStore = AndroidDeviceStore(this)
    open fun createSshSecretStore(): AndroidSecretStore = AndroidSecretStore(this)
    /** SecureOn passwords (zadání 39): own Keystore alias and directory, separate from SSH. */
    open fun createWolSecretStore(): AndroidSecretStore = AndroidSecretStore(this, "wol")
    internal fun wolVault() = AndroidWolSecureOnStore(createWolSecretStore(), cz.netkit.app.backup.RestoreFiles(this).wolRevocations())
    /**
     * The only SSH DataStore of the process (zadání 36 §2.8): DataStore must never have two active
     * instances over one file, and the ViewModel, shortcuts and navigation share it. Its scope lives
     * as long as the process.
     */
    val sshStore: SshStore by lazy { SshStore(this, CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
    /** Process scope for short app-level work that must outlive a screen (widget snapshot writes). */
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    /**
     * The only owner of the network status widget snapshot (zadání 37): screens offer foreground measurements,
     * the widget reads and refreshes it. One instance per process (single writer of its file).
     */
    val netStatus: cz.netkit.app.netstatus.NetStatusService by lazy { cz.netkit.app.netstatus.NetStatusService(this, appScope) }
    /** Snapshot of the "Mobilní síť" widget (zadání 55, S3): single writer of its file, fed by Přehled and widget taps. */
    val cellWidget: cz.netkit.app.cellular.widget.CellWidgetStore by lazy { cz.netkit.app.cellular.widget.CellWidgetStore(this, appScope) }
    /** Snapshot of the "Veřejná IP" widget (zadání 55, S3): only lookups the app ran with the lookup enabled. */
    val publicIpWidget: cz.netkit.app.publicip.widget.PublicIpWidgetStore by lazy { cz.netkit.app.publicip.widget.PublicIpWidgetStore(this, appScope) }

    internal var restoreApplied: Boolean? = null
        private set

    internal var restoreIoError = false
        private set

    /** A damaged restore map was set aside at this start; Settings tells the user once (revize 51, kolo 2). */
    internal var restoreMapReset = false
        private set

    override fun onCreate() {
        super.onCreate()
        // Before any store or ViewModel: a damaged map falls back to the default paths instead of a crash loop.
        restoreMapReset = try { cz.netkit.app.backup.RestoreFiles(this).recoverDamagedMap() } catch (_: Exception) { false }
        try {
            restoreApplied = cz.netkit.app.backup.RestoreFiles(this).activate(
                { cz.netkit.app.settings.AppLanguageSystem.current(this) },
                forgetSsh = { refs ->
                    // These local references were detached by the SSH v2 import, after commit.
                    val secrets = createSshSecretStore()
                    kotlinx.coroutines.runBlocking(Dispatchers.IO) { refs.forEach { secrets.delete(it) } }
                },
                setLanguage = { cz.netkit.app.settings.AppLanguageSystem.set(this, it) },
            )
        } catch (_: Exception) {
            // The durable request can be retried on the next launch, including a pending locale change.
            restoreIoError = true
        }
        // Zadání 37 §2.4: at every app start a revoked location permission or a switched-off option deletes the
        // stored SSID / public IP (also checked on every widget update).
        appScope.launch {
            try { netStatus.enforcePrivacy() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
            try { publicIpWidget.enforcePrivacy() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        // Zadání 55: generated widget-picker previews (API 35+), once per version and language.
        appScope.launch(Dispatchers.IO) {
            try { cz.netkit.app.widget.WidgetPreviews.publishIfNeeded(this@NetKitApplication) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
    }
    /** Link between the SSH sessions (ViewModel) and the session foreground service (zadání 42). */
    val sshKeeper: cz.netkit.app.ssh.SshSessionKeeper by lazy { cz.netkit.app.ssh.SshSessionKeeper(this) }
    /** Background limit without the foreground service; instrumentation shortens it (zadání 42 AC-001). */
    open val sshBackgroundGraceMillis: Long get() = cz.netkit.shared.ssh.SshBackgroundPolicy.BACKGROUND_GRACE_MILLIS
}

/**
 * "Skupina: " / "Group: " in the current and every bundled language (cs, en), current first.
 * Only reads strings already in the APK (no app bundle language splits), so the lint hint does not apply.
 */
@android.annotation.SuppressLint("AppBundleLocaleChanges")
private fun groupNotePrefixes(app: Application): List<String> {
    val locales = listOf(java.util.Locale.forLanguageTag("cs"), java.util.Locale.ENGLISH)
    val bundled = locales.map { locale ->
        val config = android.content.res.Configuration(app.resources.configuration).apply { setLocale(locale) }
        app.createConfigurationContext(config).getString(R.string.wol_import_group_note, "")
    }
    return (listOf(app.getString(R.string.wol_import_group_note, "")) + bundled).distinct()
}

/** JSON is NetKit's own lossless format; WEBB_CSV is the file the Wake On Lan app (Mike Webb) imports. */
enum class WolExportFormat { JSON, WEBB_CSV }

enum class WolTransferMessage { IMPORT_FAILED, IMPORT_SIZE, IMPORT_UTF8, IMPORT_FORMAT, IMPORT_SCHEMA, IMPORT_UNKNOWN_FIELD, IMPORT_DUPLICATE_ID, IMPORT_INVALID_DEVICE, EXPORT_FAILED, EXPORTED, IMPORT_BLOCKED, CANCELLED, DOCUMENT_UNAVAILABLE }

class WolViewModel(application: Application) : AndroidViewModel(application) {
    private val transferState = MutableStateFlow<WolTransferMessage?>(null)
    val transferMessage = transferState.asStateFlow()
    fun clearTransferMessage() { transferState.value = null }
    private var transferJob: Job? = null
    fun cancelTransfer() {
        if (transferBusyState.value) { transferState.value = WolTransferMessage.CANCELLED; transferJob?.cancel() }
    }
    fun documentUnavailable() { transferState.value = WolTransferMessage.DOCUMENT_UNAVAILABLE }
    private val transferBusyState = MutableStateFlow(false)
    val transferBusy = transferBusyState.asStateFlow()
    fun importFrom(uri: Uri) {
        if (transferBusyState.value) return
        val state = controller.state.value
        if (state.draft != null || state.sendingDeviceId != null || state.saving || state.loading || state.loadFailed) {
            transferState.value = WolTransferMessage.IMPORT_BLOCKED
            return
        }
        clearTransferMessage()
        transferBusyState.value = true
        transferJob = viewModelScope.launch {
            try {
                val cancellation = CancellationSignal()
                val bytes = BoundedStreamIo.read(open = {
                    val descriptor = getApplication<Application>().contentResolver.openFileDescriptor(uri,"r",cancellation)
                        ?: error("Import stream unavailable")
                    ParcelFileDescriptor.AutoCloseInputStream(descriptor)
                },cancelOpen=cancellation::cancel,limit=WOL_TRANSFER_LIMIT)
                val app = getApplication<Application>()
                val imported = withContext(Dispatchers.IO) {
                    decodeWolImportAny(bytes, System.currentTimeMillis()) { group -> app.getString(R.string.wol_import_group_note, group) }
                }
                transferState.value = if (controller.previewImport(imported.devices, imported.skipped.size,
                        imported.secureOnDropped)) null else WolTransferMessage.IMPORT_BLOCKED
            } catch (e: cz.netkit.shared.wol.WolImportException) {
                transferState.value = when (e.reason) {
                    cz.netkit.shared.wol.WolImportFailure.SIZE -> WolTransferMessage.IMPORT_SIZE
                    cz.netkit.shared.wol.WolImportFailure.UTF8 -> WolTransferMessage.IMPORT_UTF8
                    cz.netkit.shared.wol.WolImportFailure.FORMAT -> WolTransferMessage.IMPORT_FORMAT
                    cz.netkit.shared.wol.WolImportFailure.SCHEMA -> WolTransferMessage.IMPORT_SCHEMA
                    cz.netkit.shared.wol.WolImportFailure.UNKNOWN_FIELD -> WolTransferMessage.IMPORT_UNKNOWN_FIELD
                    cz.netkit.shared.wol.WolImportFailure.DUPLICATE_ID -> WolTransferMessage.IMPORT_DUPLICATE_ID
                    cz.netkit.shared.wol.WolImportFailure.INVALID_DEVICE -> WolTransferMessage.IMPORT_INVALID_DEVICE
                }
            } catch (_: StreamSizeLimitException) { transferState.value = WolTransferMessage.IMPORT_SIZE
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive(); transferState.value = WolTransferMessage.IMPORT_FAILED
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { transferState.value = WolTransferMessage.IMPORT_FAILED }
            finally { transferBusyState.value = false }
        }
    }
    fun exportTo(uri: Uri, format: WolExportFormat) {
        if (transferBusyState.value) return
        clearTransferMessage()
        transferBusyState.value = true
        val snapshot = controller.state.value.devices.toList()
        transferJob = viewModelScope.launch {
            var saved = false
            try {
                val app = getApplication<Application>()
                val bytes = withContext(Dispatchers.IO) {
                    when (format) {
                        WolExportFormat.JSON -> encodeWolExport(snapshot)
                        WolExportFormat.WEBB_CSV -> {
                            // The note was written in the language active at import time, so accept every bundled one.
                            val prefixes = groupNotePrefixes(app)
                            encodeWolCsvExport(snapshot, { device -> prefixes.firstNotNullOfOrNull { wolGroupFromNote(device.note, it) } },
                                app.getString(R.string.wol_export_default_group))
                        }
                    }
                }
                val cancellation = CancellationSignal()
                BoundedStreamIo.write(open = {
                    val descriptor = getApplication<Application>().contentResolver.openFileDescriptor(uri,"wt",cancellation)
                        ?: error("Export stream unavailable")
                    ParcelFileDescriptor.AutoCloseOutputStream(descriptor)
                },cancelOpen=cancellation::cancel,bytes=bytes)
                saved = true
                transferState.value = WolTransferMessage.EXPORTED
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive(); transferState.value = WolTransferMessage.EXPORT_FAILED
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { transferState.value = WolTransferMessage.EXPORT_FAILED }
            finally {
                if (!saved) withContext(NonCancellable + Dispatchers.IO) {
                    try { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri) }
                    catch (_: Exception) { /* Provider may refuse deletion; error remains visible. */ }
                }
                transferBusyState.value = false
            }
        }
    }
    private var draftBaseline: WolDeviceDraft? = null
    fun add(prefill: WolDeviceDraft = WolDeviceDraft()) { controller.add(prefill); draftBaseline = controller.state.value.draft }
    fun edit(id: String) { controller.edit(id); draftBaseline = controller.state.value.draft }
    fun hasDraftChanges(): Boolean = controller.state.value.draft != draftBaseline

    val controller = WolController(
        store = (application as NetKitApplication).devices,
        networkInfo = AndroidNetworkInfoProvider(application),
        sender = AndroidPacketSender(application),
        scope = viewModelScope,
        nowMillis = System::currentTimeMillis,
        newId = { UUID.randomUUID().toString() },
        prober = AndroidWakeProber(application),
        monotonicMillis = SystemClock::elapsedRealtime,
        nameComparator = czechWolNameComparator(),
        secureOn = (application as NetKitApplication).wolVault(),
    )

    init {
        // Pinned shortcuts and WoL widgets follow every successfully loaded device list (zadání 36 §2.3, §2.6).
        viewModelScope.launch {
            controller.state.map { if (it.loading || it.loadFailed) null else it.devices }.filterNotNull().distinctUntilChanged()
                .collect { devices -> onDevicesChanged(devices) }
        }
    }

    private suspend fun onDevicesChanged(devices: List<cz.netkit.shared.wol.WolDevice>) = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        // Keyed by the opaque device key: a replaced device (same ID, other MAC) keeps the old shortcut disabled.
        // An ambiguous key is left out, so its shortcut is disabled rather than enabled for either device.
        AppShortcuts.sync(app, AppRecordKind.WOL_DEVICE, uniqueWolDevicesByKey(devices).mapValues { it.value.name }, app.getString(R.string.shortcut_disabled_wol))
        try { WolWidgets.sync(app, devices) }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* A widget redraw failure must not affect the WoL screen. */ }
    }
}
