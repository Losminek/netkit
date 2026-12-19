package cz.netkit.app.backup

import android.app.Application
import android.net.Uri
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.R
import cz.netkit.app.lan.LanInventoryController
import cz.netkit.app.wol.BoundedStreamIo
import cz.netkit.shared.backup.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal data class BackupUiState(val busy: Boolean = false, val needsPassword: Boolean = false,
    val preview: Boolean = false, val authenticatedFile: Boolean = false, val selected: Set<BackupSection> = emptySet(), val plan: RestorePlan? = null,
    val message: Int? = null,
    /** A prepared export waits for the document picker of the CURRENT composition (revize 51, kolo 1). */
    val pickDocument: Boolean = false)

class BackupViewModel(application: Application) : AndroidViewModel(application) {
    private val repo = BackupRepository(application)
    private val inventories = LanInventoryController.forApplication(application)
    private val resolver = application.contentResolver
    private val mutable = MutableStateFlow(BackupUiState())
    internal val state = mutable.asStateFlow()
    private var encrypted: ByteArray? = null
    private var authenticatedFile = false
    private var export: ByteArray? = null
    private var snapshot: BackupSnapshot? = null
    private var incoming: ValidatedBackup? = null
    private var work: Job? = null

    internal fun reset() {
        work?.cancel()
        encrypted = null
        authenticatedFile = false
        export?.fill(0)
        export = null
        snapshot = null
        incoming = null
        mutable.value = BackupUiState()
    }

    private fun run(action: suspend () -> Unit) {
        if (state.value.busy) return
        mutable.value = state.value.copy(busy = true, message = null)
        work = viewModelScope.launch {
            try { action() }
            catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                mutable.value = state.value.copy(message = R.string.backup_failed)
            }
            catch (_: InventoryBackupUnavailable) { mutable.value = state.value.copy(message = R.string.inventory_unreadable) }
            catch (_: BackupTooLarge) { mutable.value = state.value.copy(message = R.string.inventory_backup_large) }
            catch (_: cz.netkit.shared.lan.InventoryFull) { mutable.value = state.value.copy(message = R.string.inventory_full) }
            catch (_: BackupContainsCredential) { mutable.value = state.value.copy(message = R.string.backup_credential_text) }
            catch (_: cz.netkit.shared.ssh.SshProfileExportException) { mutable.value = state.value.copy(message = R.string.backup_profile_error) }
            catch (_: BackupAuthenticationFailed) { mutable.value = state.value.copy(message = R.string.backup_wrong_password) }
            catch (_: StaleBackupPreview) { mutable.value = BackupUiState(message = R.string.backup_stale) }
            catch (_: Exception) { mutable.value = state.value.copy(message = R.string.backup_failed) }
            finally { if (isActive) mutable.value = state.value.copy(busy = false) }
        }
    }

    /**
     * Without [ready] the result is a state flag, never a callback: PBKDF2 can outlive a rotation, and a
     * launcher captured by the old composition is unregistered by then.
     */
    internal fun prepare(password: CharArray?, includeInventory: Boolean = password != null, ready: (() -> Unit)? = null) = run {
        try {
            if (includeInventory) inventories.awaitPendingWrites()
            val portable = repo.snapshot(includeInventory)
            export = withContext(Dispatchers.Default) {
                val plain = portable.export(includeInventory)
                if (password == null) plain else try { BackupCrypto.seal(plain, password) } finally { plain.fill(0) }
            }
            if (ready != null) ready() else mutable.value = state.value.copy(pickDocument = true)
        } finally { password?.fill('\u0000') }
    }

    /** Consume the request before launching, so a recomposition or rotation never opens a second picker. */
    internal fun documentPickerShown() { mutable.value = state.value.copy(pickDocument = false) }

    internal fun write(uri: Uri?) = run {
        val bytes = export ?: error("No prepared export")
        export = null
        try {
            if (uri != null) {
                val signal = CancellationSignal()
                BoundedStreamIo.write({ ParcelFileDescriptor.AutoCloseOutputStream(
                    requireNotNull(resolver.openFileDescriptor(uri, "wt", signal))) }, signal::cancel, bytes)
                mutable.value = state.value.copy(message = R.string.backup_exported)
            }
        } finally { bytes.fill(0) }
    }

    internal fun read(uri: Uri) = run {
        val signal = CancellationSignal()
        val bytes = BoundedStreamIo.read({ ParcelFileDescriptor.AutoCloseInputStream(
            requireNotNull(resolver.openFileDescriptor(uri, "r", signal))) }, signal::cancel, BACKUP_FILE_BYTES)
        receive(bytes)
    }

    private suspend fun receive(bytes: ByteArray) {
        if (withContext(Dispatchers.Default) { encryptedBackup(bytes) }) {
            encrypted = bytes
            mutable.value = BackupUiState(needsPassword = true)
        } else { authenticatedFile = false; preview(bytes) }
    }

    internal fun unlock(password: CharArray) = run {
        try {
            val plain = withContext(Dispatchers.Default) { BackupCrypto.open(requireNotNull(encrypted), password) }
            authenticatedFile = true
            try { preview(plain) } finally { plain.fill(0) }
            encrypted = null
        } finally { password.fill('\u0000') }
    }

    private suspend fun preview(plain: ByteArray) {
        incoming = withContext(Dispatchers.Default) { repo.validate(plain) }
        val hasInventory = incoming?.file?.inventory != null
        if (hasInventory) inventories.awaitPendingWrites()
        var inventoryReadable = true
        snapshot = try { repo.snapshot(includeInventory = hasInventory) }
        catch (_: InventoryBackupUnavailable) {
            inventoryReadable = false
            repo.snapshot(includeInventory = false)
        }
        replan(BackupSection.entries.filter { it != BackupSection.KNOWN_HOSTS &&
            (it != BackupSection.INVENTORY || hasInventory && inventoryReadable) }.toSet())
        if (!inventoryReadable) mutable.value = state.value.copy(message = R.string.inventory_unreadable)
    }

    private suspend fun replan(sections: Set<BackupSection>) {
        mutable.value = BackupUiState(preview = true, authenticatedFile = authenticatedFile, selected = sections, busy = true)
        val plan = withContext(Dispatchers.Default) { repo.plan(requireNotNull(snapshot), requireNotNull(incoming), sections) }
        mutable.value = state.value.copy(plan = plan, busy = false)
    }
    internal fun select(section: BackupSection, enabled: Boolean) = run {
        if (section == BackupSection.INVENTORY && enabled && ConfigFile.INVENTORY !in requireNotNull(snapshot).stamps) {
            mutable.value = state.value.copy(message = R.string.inventory_unreadable)
            return@run
        }
        replan(if (enabled) state.value.selected + section else state.value.selected - section)
    }

    internal val importedDevices get() = incoming?.devices.orEmpty()
    internal val document get() = incoming?.file
    internal val importedProfiles get() = incoming?.profiles
    internal fun apply(closed: () -> Unit) = run {
        val current = requireNotNull(snapshot)
        inventories.awaitPendingWrites()
        repo.stage(current, requireNotNull(state.value.plan))
        closed()
    }
    override fun onCleared() = reset()
}
