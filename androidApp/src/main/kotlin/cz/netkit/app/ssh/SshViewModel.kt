package cz.netkit.app.ssh

import androidx.core.content.edit
import android.app.Application
import android.net.Uri
import android.net.Network
import android.net.ConnectivityManager
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import androidx.lifecycle.AndroidViewModel
import com.jcraft.jsch.KeyPair
import cz.netkit.app.net.ActiveNetworkMonitor
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.ssh.*
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.app.wol.BoundedStreamIo
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.shared.nav.AppTarget
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SshSessionState(val id: String, val name: String, val terminal: TerminalSnapshot,
    val connected: Boolean = false, val ended: Boolean = false, val failed: Boolean = false, val failure: SshFailure? = null, val networkLost: Boolean = false,
    val profileId: String? = null, val forwards: List<SshForwardStatus> = emptyList(),
    val logging: Boolean = false, val logStop: SshLogStop? = null, val consoleKind: ConsoleKind? = null, val notificationName: String? = null,
    /** Vlna 6 F5: detail shown with [SshFailure.ALGORITHMS]; sanitized in `shared`. */
    val algorithmMismatch: SshAlgorithmMismatch? = null, val tunnelOnly: Boolean = false, val connectedSince: Long? = null,
    val legacyHintProfile: String? = null) {
    fun copy(terminal: TerminalSnapshot = this.terminal, connected: Boolean = this.connected,
        ended: Boolean = this.ended, failed: Boolean = this.failed, failure: SshFailure? = this.failure, networkLost: Boolean = this.networkLost,
        forwards: List<SshForwardStatus> = this.forwards, logging: Boolean = this.logging, logStop: SshLogStop? = this.logStop,
        name: String = this.name, notificationName: String? = this.notificationName,
        algorithmMismatch: SshAlgorithmMismatch? = this.algorithmMismatch, tunnelOnly: Boolean = this.tunnelOnly, connectedSince: Long? = this.connectedSince,
        legacyHintProfile: String? = this.legacyHintProfile) =
        SshSessionState(id, name, terminal, connected, ended, failed, failure, networkLost, profileId, forwards, logging, logStop, consoleKind, notificationName, algorithmMismatch, tunnelOnly, connectedSince, legacyHintProfile)
}
data class HostChallenge(val requestId: String, val sessionId: String, val offered: TrustedHostKey, val previous: TrustedHostKey?, val lastRejected: TrustedHostKey? = null)
data class AuthChallenge(val requestId: String, val sessionId: String, val trustedIdentity: String, val name: String, val instruction: String, val prompts: List<String>, val echo: List<Boolean>)
data class SshUiState(val data: SshData = SshData(), val loaded: Boolean = false, val storeFailed: Boolean = false,
    val keySelectionRequired: SshProfile? = null,
    val exportFailure: SshProfileExportError? = null, val profileUnavailable: Boolean = false,
    val busy: Boolean = false, val error: Boolean = false, val failure: SshFailure? = null,
    val storeRecoverable: Boolean = false, val archivePath: String? = null, val protection: KeyProtection? = null,
    val sessions: List<SshSessionState> = emptyList(), val selectedSession: String? = null,
    val hostChallenge: HostChallenge? = null, val authChallenge: AuthChallenge? = null, val exported: Boolean = false,
    val pendingProfileImport: PendingSshProfileImport? = null, val profileImportBusy: Boolean = false,
    val profileImportFailure: SshProfileImportError? = null, val profileImportBlockedByDialog: Boolean = false,
    /** Default network for the "local target without VPN" hint; the connection itself does not use it. */
    val activeKind: NetKind? = null, val activeViaVpn: Boolean = false)

/** Restore export after process death; validate before opening/truncating the destination. */
internal suspend fun completeSshProfileExport(
    prepared: ByteArray?, read: suspend () -> SshData, write: suspend (ByteArray) -> Unit,
): SshProfileExportError? {
    val bytes = try { prepared ?: encodeSshProfileExport(read(), source = "netkit-android") }
    catch (error: SshProfileExportException) { return error.reason }
    write(bytes) // Provider/IO failures still use the normal operation error handler.
    return null
}

class SshViewModel(application: Application) : AndroidViewModel(application) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val access = SshAccess(application, scope)
    /** Process-wide singleton (zadání 36 §2.8); the ViewModel never closes it. */
    private val store = (application as NetKitApplication).sshStore
    private val secrets = (application as NetKitApplication).createSshSecretStore()
    private val _state = MutableStateFlow(SshUiState())
    val state = _state.asStateFlow()
    private val operations = Mutex(); private val prompts = Mutex()
    private val profileImporter = SshProfileImportController(scope, operations, store::read, store::update,
        blocked = { _state.value.blocksProfileImport() }, generateId = { UUID.randomUUID().toString() }, deleteSecret = secrets::delete)
    private val connections = mutableMapOf<String, TerminalConnection>()
    private val usb = UsbConsole(application)
    private val buffers = java.util.concurrent.ConcurrentHashMap<String, TerminalSessionBuffers>()
    private val attempts = SshAttemptGate()
    private val sessionProfiles = mutableMapOf<String, SshProfile>()
    private val sessionNetworks = java.util.concurrent.ConcurrentHashMap<String, Network>()
    /** Zadání 72: running pastes and the local echo of console sessions, both used only on the main thread. */
    private val pasteSessions = TerminalPasteSessions(scope)
    val pastes get() = pasteSessions.state
    private val echoes = mutableMapOf<String, TerminalLocalEcho>()
    private val logs = java.util.concurrent.ConcurrentHashMap<String, SshSessionLog>()
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onLost(network: Network) = networkWarning { it == network }
        override fun onAvailable(network: Network) = networkWarning { it != network }
    }
    private var observingNetwork = false
    private fun networkWarning(matches: (Network) -> Boolean) {
        _state.update { state -> state.copy(sessions = state.sessions.map { session ->
            if (session.connected && sessionNetworks[session.id]?.let(matches) == true) session.copy(networkLost = true) else session
        }) }
    }
    fun reconnectProfile(id: String): SshProfile? = sessionProfiles[id]?.let { previous ->
        _state.value.data.profiles.find { it.id == previous.id } ?: previous
    }
    /** Called only after the same connection/startup-command confirmation as a new session. */
    fun reconnect(id: String, confirmedProfile: SshProfile) {
        if (sessionProfiles[id]?.id != confirmedProfile.id || _state.value.data.profiles.none { it.id == confirmedProfile.id }) {
            _state.update { it.copy(profileUnavailable = true, keySelectionRequired = null) }; return
        }
        startConnection(confirmedProfile, id)
    }
    private val hostReplies = PromptReplyGate<Boolean>()
    private val authReplies = PromptReplyGate<List<String>?>()
    private val backgroundPolicy = SshBackgroundPolicy((application as NetKitApplication).sshBackgroundGraceMillis,
        android.os.SystemClock::elapsedRealtime)
    private var backgroundTimeout: Job? = null
    private var loader: Job? = null
    /** Zadání 42: foreground service while a session is live; it lifts the 5-minute background limit. */
    private val keeper = (application as NetKitApplication).sshKeeper
    private val disconnectAll: () -> Unit = { scope.launch { closeAllSessions() } }
    fun onForeground() {
        access.refresh()
        backgroundTimeout?.cancel(); backgroundTimeout = null
        if (sshBackgroundCloses(backgroundPolicy.foreground(), keeper.serviceForeground.value)) cancelActive()
        // Notifications may have been allowed in system settings meanwhile: start the service now.
        publishLiveSessions()
    }
    fun onBackground() {
        access.leave()
        backgroundPolicy.background()
        if (backgroundTimeout?.isActive == true) return
        backgroundTimeout = scope.launch {
            delay(backgroundPolicy.remainingMillis() ?: return@launch)
            if (sshBackgroundCloses(backgroundPolicy.expired(), keeper.serviceForeground.value)) cancelActive()
        }
    }
    fun closeAllSessions() { _state.value.sessions.map { it.id }.forEach(::closeSession) }

    /** Called after the POST_NOTIFICATIONS answer (granted or not) so the service follows at once. */
    fun notificationPermissionChanged() { publishLiveSessions() }
    private val prefs = application.getSharedPreferences(SshSessionKeeper.PREFS, android.content.Context.MODE_PRIVATE)
    /** The runtime notification question comes once, at the first connection (zadání 42 §2.1). */
    fun shouldAskNotifications(): Boolean = android.os.Build.VERSION.SDK_INT >= 33 && !keeper.notificationsAllowed() &&
        !prefs.getBoolean(SshSessionKeeper.PREF_ASKED, false)
    fun notificationsAsked() { prefs.edit { putBoolean(SshSessionKeeper.PREF_ASKED, true) } }
    fun notificationsAllowed(): Boolean = keeper.notificationsAllowed()
    val serviceForeground get() = keeper.serviceForeground
    private fun publishLiveSessions() {
        val live = _state.value.sessions.filter { !it.ended }
        keeper.update(SshLiveSessions(live.size, live.map { it.notificationName }))
    }

    // --- SFTP browser (zadání 42 §2.3): one at a time, on the selected session -------------------
    private val _sftp = MutableStateFlow<SftpController?>(null)
    val sftp = _sftp.asStateFlow()
    fun openSftp(sessionId: String) = access.protect { openAuthorizedSftp(sessionId) }
    private fun openAuthorizedSftp(sessionId: String) {
        // SFTP exists only on an SSH transport (zadání 44: Telnet and USB serial sessions have none).
        val connection = connections[sessionId] as? JschConnection ?: return
        if (_state.value.sessions.none { it.id == sessionId && it.connected && !it.ended && !it.tunnelOnly }) return
        closeSftp()
        val controller = SftpController(scope, sessionId, getApplication<Application>().contentResolver,
            open = connection::openSftp, release = connection::releaseSftp, canOperate = access::canView)
        _sftp.value = controller
        controller.start()
    }
    fun closeSftp() { _sftp.value?.close(); _sftp.value = null }
    private fun closeSftpOf(sessionId: String) { if (_sftp.value?.sessionId == sessionId) closeSftp() }

    init {
        keeper.attach(disconnectAll)
        scope.launch {
            _state.map { state -> state.sessions.filter { !it.ended }.map { it.notificationName } }.distinctUntilChanged().collect { publishLiveSessions() }
        }
        scope.launch {
            profileImporter.state.collect { transfer ->
                _state.update { it.copy(pendingProfileImport = transfer.pendingProfileImport,
                    profileImportBusy = transfer.busy, profileImportFailure = transfer.failure) }
            }
        }
        scope.launch {
            ActiveNetworkMonitor(connectivity).observe().collect { info ->
                _state.update { it.copy(activeKind = info?.kind, activeViaVpn = info?.viaVpn == true) }
            }
        }
        try { connectivity.registerDefaultNetworkCallback(networkCallback); observingNetwork = true }
        catch (_: SecurityException) { /* Connection still has transport errors; no false network status claim. */ }
        // Pinned shortcuts follow every successfully loaded profile list (zadání 36 §2.3).
        scope.launch {
            _state.map { state -> state.data.profiles.takeIf { state.loaded && !state.storeFailed } }.filterNotNull()
                .distinctUntilChanged().collect { profiles ->
                    val app = getApplication<Application>()
                    withContext(Dispatchers.IO) {
                        AppShortcuts.sync(app, cz.netkit.shared.nav.AppRecordKind.SSH_PROFILE, profiles.associate { it.id to it.name }, app.getString(cz.netkit.app.R.string.shortcut_disabled_ssh))
                    }
                }
        }
        // Zadání 55 S4: SSH widgets follow renamed and deleted profiles (names and IDs only).
        scope.launch {
            _state.map { state -> state.data.takeIf { state.loaded && !state.storeFailed }?.let { d ->
                d.profiles.map { "s:${it.id}:${it.name}" } + d.consoles.map { "c:${it.id}:${it.kind}:${it.name}" } } }
                .filterNotNull().distinctUntilChanged().collect {
                    cz.netkit.app.ssh.widget.SshWidgets.refresh(getApplication<Application>())
                }
        }
        reload(); scope.launch { try { val value = secrets.protection(); _state.update { it.copy(protection = value) } } catch (error: Exception) { _state.update { it.copy(error = true, failure = classifySshFailure(error)) } } } }
    fun reload() {
        loader?.cancel()
        loader = scope.launch {
            try { store.data.collect { data ->
                _state.update { it.copy(data = data, loaded = true, storeFailed = false, archivePath = store.archivePath) }
                if (data.retiredPasswordRef != null) operations.withLock {
                    try { finishPasswordDeletion(store.read(), secrets, store::update) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { _state.update { it.copy(error = true, failure = SshFailure.STORAGE) } }
                }
            } }
            catch (e: CancellationException) { throw e }
            catch (error: Exception) { _state.update { it.copy(storeFailed = true, loaded = false, storeRecoverable = error is androidx.datastore.core.CorruptionException) } }
        }
    }
    fun recoverStore() {
        if (profileImporter.active || !_state.value.storeRecoverable) return
        loader?.cancel()
        operation {
            loader?.join()
            val data = store.recover()
            _state.update { it.copy(data = data, archivePath = store.archivePath, storeFailed = false, storeRecoverable = false, loaded = true) }
            withContext(Dispatchers.Main) { reload() }
        }
    }
    private fun operation(block: suspend () -> Unit) {
        if (profileImporter.active) { _state.update { it.copy(error = true) }; return }
        scope.launch { operations.withLock {
            if (profileImporter.active) { _state.update { it.copy(error = true) }; return@withLock }
            _state.update { it.copy(busy = true, error = false, failure = null, exported = false) }
            try { withContext(Dispatchers.IO) { block() } }
            catch (e: CancellationException) { throw e }
            catch (error: Exception) { _state.update { it.copy(error = true, failure = classifySshFailure(error)) } }
            finally { _state.update { it.copy(busy = false) } }
        } }
    }
    /** UI must acquire this guard before opening a profile/key/connection dialog and release on close. */
    fun setProfileImportBlockedByDialog(open: Boolean): Boolean {
        if (open && profileImporter.active) return false
        _state.update { it.copy(profileImportBlockedByDialog = open) }
        return true
    }
    fun previewProfileImport(uri: Uri) = profileImporter.preview {
        val cancellation = CancellationSignal()
        BoundedStreamIo.read(open = {
            val descriptor = getApplication<Application>().contentResolver.openFileDescriptor(uri, "r", cancellation)
                ?: throw java.io.IOException("Import stream unavailable")
            ParcelFileDescriptor.AutoCloseInputStream(descriptor)
        }, cancelOpen = cancellation::cancel, limit = SSH_PROFILE_IMPORT_LIMIT)
    }
    fun confirmProfileImport(keyRef: String?) = profileImporter.confirm(keyRef)
    fun cancelProfileImport() = profileImporter.cancel()
    fun dismissKeySelection() { _state.update { it.copy(keySelectionRequired = null) } }
    fun clearError() { _state.update { it.copy(error = false, failure = null, exported = false, exportFailure = null, profileUnavailable = false) } }
    fun saveProfile(profile: SshProfile, password: String, remember: Boolean,
        choice: SavedPasswordChoice? = null, previous: SshProfile? = state.value.data.profiles.find { it.id == profile.id },
        onSaved: () -> Unit) = operation {
        finishPasswordDeletion(store.read(), secrets, store::update)
        val cleanupComplete = persistSshProfile(previous, profile, password, remember, choice, secrets, store::update)
        if (!cleanupComplete) _state.update { it.copy(error = true, failure = SshFailure.STORAGE) }
        withContext(Dispatchers.Main) { onSaved() }
    }
    fun swapProfileRows(key: String, neighbor: String) = operation { store.update { it.swapProfiles(key, neighbor) } }
    fun deleteProfile(id: String) = operation {
        val profile = store.read().profiles.find { it.id == id } ?: return@operation
        // Its own snippets go with it; profiles that used it as a jump host lose the link (the dialog warned).
        store.update { removeSshProfile(it, id) }
        profile.secretRef?.let { secrets.delete(it) }
    }
    /** Snippets are not secrets; the UI warns before saving text that looks like a credential. */
    fun saveSnippet(snippet: SshSnippet, onSaved: () -> Unit = {}) = operation {
        store.update { data -> requireNotNull(upsertSnippet(data, snippet)) }
        withContext(Dispatchers.Main) { onSaved() }
    }
    fun deleteSnippet(id: String) = operation { store.update { data -> data.copy(snippets = data.snippets.filterNot { it.id == id }) } }
    /** Sends exactly the snippet text (+ Enter when set) through the same bounded write queue as typing. */
    fun sendSnippet(sessionId: String, snippet: SshSnippet) { send(sessionId, snippet.payload()) }
    /** Explicit per-session opt-in via SAF; never on by default. Stops at session end, close or 50 MiB. */
    fun startLog(sessionId: String, uri: Uri) {
        val session = _state.value.sessions.find { it.id == sessionId } ?: return
        if (session.tunnelOnly || session.consoleKind == ConsoleKind.TELNET || session.ended || logs.containsKey(sessionId)) return
        val resolver = getApplication<Application>().contentResolver
        val holder = AtomicReference<SshSessionLog?>()
        // A cancellable open: a provider that never answers is cancelled by the log's I/O timeout (review of 41).
        val opening = android.os.CancellationSignal()
        val log = SshSessionLog(scope, session.name, open = {
            val descriptor = resolver.openFileDescriptor(uri, "wt", opening) ?: throw java.io.IOException("Log destination unavailable")
            android.os.ParcelFileDescriptor.AutoCloseOutputStream(descriptor) // closing the stream closes the descriptor
        }, cancelOpen = opening::cancel, onStopped = { reason ->
            holder.get()?.let { logs.remove(sessionId, it) }
            _state.update { state -> state.copy(sessions = state.sessions.map {
                if (it.id == sessionId) it.copy(logging = false, logStop = reason) else it }) }
        })
        holder.set(log)
        if (logs.putIfAbsent(sessionId, log) != null) return
        // Publish "logging" before start: a fast failure then always ends in logging = false + reason.
        _state.update { state -> state.copy(sessions = state.sessions.map {
            if (it.id == sessionId) it.copy(logging = true, logStop = null) else it }) }
        log.start()
    }
    fun stopLog(sessionId: String) { logs[sessionId]?.stop(SshLogStop.USER) }
    fun dismissLogStop(sessionId: String) {
        _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == sessionId) it.copy(logStop = null) else it }) }
    }
    fun forgetHost(endpoint: String) = operation {
        // Do not let an open session silently retain old trust while the user changes it.
        withContext(Dispatchers.Main) { cancelConnections(connections.values.filterIsInstance<JschConnection>()) }
        store.update { it.copy(hostKeys = it.hostKeys.filterNot { key -> key.endpoint == endpoint }) }
    }
    fun generateKey(name: String, type: Int = KeyPair.ED25519) = operation {
        require(name.isNotBlank() && name.length <= 100)
        val (privateKey, publicKey) = SshCrypto.generate(type)
        saveKey(name, privateKey, publicKey)
    }
    fun importKey(uri: Uri, name: String, passphrase: String) = operation {
        require(name.isNotBlank() && name.length <= 100)
        val bytes = getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytesBounded(262144) } ?: error("Unreadable key")
        val phrase = passphrase.encodeToByteArray()
        try {
            val (privateKey, publicKey) = SshCrypto.import(bytes, phrase)
            saveKey(name, privateKey, publicKey)
        } finally { bytes.fill(0); phrase.fill(0) }
    }
    private suspend fun saveKey(name: String, privateKey: ByteArray, publicKey: String) {
        val id = UUID.randomUUID().toString()
        try {
            secrets.put(id, privateKey)
            try { store.update { it.copy(keys = it.keys + SshKeyInfo(id, name, publicKey)) } }
            catch (e: Exception) { secrets.delete(id); throw e }
        } finally { privateKey.fill(0) }
    }
    fun deleteKey(id: String) = operation {
        store.update { data -> require(data.profiles.none { it.keyRef == id }); data.copy(keys = data.keys.filterNot { it.id == id }) }
        secrets.delete(id)
    }
    private var preparedExport: ByteArray? = null
    /** Validate and freeze bytes BEFORE the document picker can create a destination. */
    internal fun canCloseForRestore() = !operations.isLocked && !profileImporter.active && !state.value.blocksProfileImport()

    fun prepareExport(onReady: () -> Unit) = access.protect { prepareAuthorizedExport(onReady) }
    private fun prepareAuthorizedExport(onReady: () -> Unit) = operation {
        preparedExport = null
        _state.update { it.copy(exportFailure = null) }
        try { preparedExport = encodeSshProfileExport(store.read(), source = "netkit-android") }
        catch (error: SshProfileExportException) {
            _state.update { it.copy(exportFailure = error.reason) }; return@operation
        }
        withContext(Dispatchers.Main) { onReady() }
    }
    fun cancelExport() { preparedExport = null }
    fun export(uri: Uri) = access.protect { exportAuthorized(uri) }
    private fun exportAuthorized(uri: Uri) = operation {
        val prepared = preparedExport
        preparedExport = null
        _state.update { it.copy(exportFailure = null) }
        val failure = completeSshProfileExport(prepared, store::read) { bytes ->
            getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("Export failed")
        }
        _state.update { it.copy(exportFailure = failure, exported = failure == null) }
    }
    fun saveConsole(profile: ConsoleProfile, done: () -> Unit) = operation {
        require(profile.valid())
        store.update { data ->
            val old = data.consoles.find { it.id == profile.id }
            val saved = profile.copy(skipTelnetWarning = old?.skipTelnetWarning == true &&
                old.kind == profile.kind && old.host == profile.host && old.port == profile.port)
            data.copy(consoles = if (old == null) data.consoles + saved else data.consoles.map { if (it.id == saved.id) saved else it })
        }
        withContext(Dispatchers.Main) { done() }
    }

    fun deleteConsole(id: String) = operation {
        store.update { data -> data.copy(consoles = data.consoles.filterNot { it.id == id },
            profileOrder = data.profileOrder - "console:$id", recentProfiles = data.recentProfiles - "console:$id") }
    }

    suspend fun usbPorts() = withContext(Dispatchers.IO) { usb.ports() }

    fun connectConsole(profile: ConsoleProfile, port: ConsoleUsbPort?, warningAccepted: Boolean, remember: Boolean,
        replacement: String? = null) = access.protect { connectAuthorizedConsole(profile, port, warningAccepted, remember, replacement) }

    private fun connectAuthorizedConsole(profile: ConsoleProfile, port: ConsoleUsbPort?, warningAccepted: Boolean, remember: Boolean,
        replacement: String?) {
        if (profileImporter.active || !_state.value.loaded || profile !in _state.value.data.consoles ||
            replacement != null && _state.value.sessions.none { it.id == replacement && it.profileId == profile.id } ||
            _state.value.sessions.count { !it.ended && it.id != replacement } >= 4 ||
            profile.kind == ConsoleKind.SERIAL && port == null ||
            profile.kind == ConsoleKind.TELNET && !profile.skipTelnetWarning && !warningAccepted) {
            _state.update { it.copy(error = true) }; return
        }
        if (profile.kind == ConsoleKind.TELNET && warningAccepted && remember) operation {
            store.update { data -> data.copy(consoles = data.consoles.map {
                if (it == profile) it.copy(skipTelnetWarning = true) else it
            }) }
        }
        openTab(profile.name, profile.host, profile.id, profile.kind, replacement, localEcho = profile.localEcho) { _, _, events ->
            ConsoleConnection(scope, open = {
                when (profile.kind) {
                    ConsoleKind.TELNET -> openTelnet(profile.host, profile.port)
                    ConsoleKind.SERIAL -> usb.open(requireNotNull(port), profile.serial, profile.lineEnding)
                }
            }, onText = events.onText, onConnected = events.onConnected, onEnd = events.onEnd)
        }
    }

    fun serialBreak(id: String) {
        if (_state.value.sessions.none { it.id == id && it.consoleKind == ConsoleKind.SERIAL && it.connected } || pasteSessions.running(id)) return
        if ((connections[id] as? ConsoleConnection)?.sendBreak() != true) _state.update { it.copy(error = true) }
    }
    fun connect(profile: SshProfile) { startConnection(profile, null) }
    private fun startConnection(profile: SshProfile, replacement: String?) = access.protect {
        if (replacement == null || _state.value.data.profiles.any { it.id == profile.id }) startAuthorizedConnection(profile, replacement)
        else _state.update { it.copy(profileUnavailable = true) }
    }
    private fun startAuthorizedConnection(profile: SshProfile, replacement: String?) {
        if (profileImporter.active || !profile.valid() || !_state.value.loaded ||
            _state.value.sessions.count { !it.ended && it.id != replacement } >= 4 ||
            replacement != null && _state.value.sessions.none { it.id == replacement }) {
            _state.update { it.copy(error = true) }; return
        }
        val chain = resolveSshJumpChain(_state.value.data.profiles, profile)
        if (chain !is SshJumpResolution.Chain) {
            _state.update { it.copy(error = true, failure = SshFailure.JUMP_CHAIN) }; return
        }
        val hops = chain.hops
        (hops + profile).firstOrNull { it.needsKeySelection(_state.value.data) }?.let { missing ->
            _state.update { it.copy(keySelectionRequired = missing) }
            return // No session, buffer, attempt, transport or DNS is created.
        }
        _state.update { it.copy(keySelectionRequired = null, profileUnavailable = false) }
        openTab(profile.name, profile.host, profile.id, null, replacement, tunnelOnly = profile.tunnelOnly) { id, attempt, events ->
            sessionProfiles[id] = profile
            JschConnection(profile, store, secrets, sshInteraction(profile, id, attempt), scope,
                onText = events.onText, onConnected = events.onConnected, onEnd = events.onEnd,
                onFailure = events.onFailure, jumps = hops, onForwards = { forwards ->
                    attempts.publish(id, attempt) { _state.update { state -> state.copy(sessions = state.sessions.map {
                        if (it.id == id) it.copy(forwards = forwards) else it }) } }
                }, onAlgorithmMismatch = { mismatch, hop ->
                    attempts.publish(id, attempt) { _state.update { state -> state.copy(sessions = state.sessions.map {
                        if (it.id == id) it.copy(algorithmMismatch = mismatch, legacyHintProfile = hop.name.takeIf { !hop.legacyAlgorithms && mismatch.legacyCouldHelp() }) else it }) } }
                })
        }
    }

    private fun sshInteraction(profile: SshProfile, id: String, attempt: Long) = object : SshInteraction {
        override suspend fun confirmHost(offered: TrustedHostKey, previous: TrustedHostKey?): Boolean = prompts.withLock {
            if (!attempts.isCurrent(id, attempt)) throw CancellationException()
            val requestId = UUID.randomUUID().toString()
            val answer = hostReplies.open(requestId)
            try {
                val rejected = store.read().rejectedHostKeys.find { it.endpoint == offered.endpoint }
                if (!attempts.publish(id, attempt) { _state.update { it.copy(hostChallenge = HostChallenge(requestId, id, offered, previous, distinctRejectedHostKey(offered, rejected))) } }) throw CancellationException()
                answer.await()
            } finally {
                withContext(NonCancellable) { hostReplies.close(requestId) }
                _state.update { if (it.hostChallenge?.requestId == requestId) it.copy(hostChallenge = null) else it }
            }
        }
        override suspend fun authenticate(name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? =
            authenticateHop(profile, name, instruction, prompts, echo)
        override suspend fun authenticateHop(hop: SshProfile, name: String, instruction: String, prompts: List<String>, echo: List<Boolean>): List<String>? = this@SshViewModel.prompts.withLock {
            if (!attempts.isCurrent(id, attempt)) throw CancellationException()
            val requestId = UUID.randomUUID().toString()
            val answer = authReplies.open(requestId)
            try {
                // A jump hop names itself, so a password is never typed for the wrong server.
                val identity = "${hop.name} · ${hop.username}@${hop.endpoint}" + if (hop.id != profile.id) " → ${profile.name}" else ""
                if (!attempts.publish(id, attempt) { _state.update { it.copy(authChallenge = AuthChallenge(requestId, id, identity, name, instruction, prompts, echo)) } }) throw CancellationException()
                answer.await()
            } finally {
                withContext(NonCancellable) { authReplies.close(requestId) }
                _state.update { if (it.authChallenge?.requestId == requestId) it.copy(authChallenge = null) else it }
            }
        }
    }

    private class TerminalEvents(val onText: (String) -> Unit, val onConnected: () -> Unit,
        val onEnd: (Boolean) -> Unit, val onFailure: (SshFailure) -> Unit)

    private fun openTab(name: String, host: String, profileId: String, kind: ConsoleKind?, replacement: String?,
        localEcho: Boolean = false, tunnelOnly: Boolean = false,
        create: (String, Long, TerminalEvents) -> TerminalConnection) {
        // A replacement reuses its existing tab; keep its previous output until onConnected.
        if (replacement == null) while (_state.value.sessions.size >= 4) {
            val ended = _state.value.sessions.firstOrNull { it.ended } ?: break
            closeSession(ended.id)
        }
        val id = replacement ?: UUID.randomUUID().toString()
        // Revize 69 V2: attempts.begin makes the old transport's onEnd stale, so it would no longer stop the log or
        // close SFTP. A reconnect ends both here: the log of the old connection closes, SFTP was bound to it.
        if (replacement != null) { logs[id]?.stop(SshLogStop.SESSION_ENDED); closeSftpOf(id) }
        // The rest of a paste never continues on the new connection.
        pasteSessions.clear(id); echoes.remove(id)
        val attempt = attempts.begin(id)
        connections.remove(id)?.close()
        val terminal = buffers.getOrPut(id) { TerminalSessionBuffers() }
        val buffer = synchronized(terminal) { terminal.beginConnection() }
        val echo = if (localEcho) TerminalLocalEcho(buffer).also { echoes[id] = it } else null
        sessionNetworks.remove(id)
        if (kind != ConsoleKind.SERIAL) connectivity.activeNetwork?.let { sessionNetworks[id] = it }
        val notificationName = sessionNotificationName(name, host)
        _state.update { state -> state.copy(sessions = if (replacement == null)
            state.sessions + SshSessionState(id, name, buffer.snapshot(), profileId = profileId, consoleKind = kind, notificationName = notificationName, tunnelOnly = tunnelOnly)
            else state.sessions.map { if (it.id == id) it.copy(name = name, notificationName = notificationName, connected = false, ended = false, failed = false, failure = null, networkLost = false, forwards = emptyList(), algorithmMismatch = null, tunnelOnly = tunnelOnly, connectedSince = null, legacyHintProfile = null) else it },
            selectedSession = id) }
        val replyTransport = AtomicReference<TerminalConnection?>()
        val events = TerminalEvents(onText = { text ->
            if (attempts.isCurrent(id, attempt)) logs[id]?.append(text)
            var reply = ""
            attempts.publish(id, attempt) {
                synchronized(terminal) {
                    reply = echo?.receive(text) ?: buffer.feed(text)
                    val snapshot = buffer.snapshot()
                    _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(terminal = snapshot) else it }) }
                }
            }
            if (reply.isNotEmpty() && attempts.isCurrent(id, attempt)) {
                // Direct, nonblocking send to the transport's 32-item channel; no unbounded Main queue.
                replyTransport.get()?.let { transport ->
                    if (!transport.send(reply)) {
                        attempts.publish(id, attempt) { _state.update { state -> state.copy(error = true, failure = SshFailure.CONNECTION,
                            sessions = state.sessions.map { if (it.id == id) it.copy(failed = true, failure = SshFailure.CONNECTION) else it }) } }
                        transport.close()
                    }
                }
            }
        }, onConnected = {
            attempts.publish(id, attempt) {
                val key = if (kind == null) "ssh:$profileId" else "console:$profileId"
                scope.launch {
                    try { store.update { it.profileUsed(key) } }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { _state.update { it.copy(error = true, failure = SshFailure.STORAGE) } }
                }
                synchronized(terminal) {
                    terminal.connected(buffer)
                    _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(terminal = buffer.snapshot(), connected = true, connectedSince = if (tunnelOnly) android.os.SystemClock.elapsedRealtime() else null) else it }) }
                }
            }
        }, onFailure = { failure ->
            attempts.publish(id, attempt) { _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(failure = failure) else it }) } }
        }, onEnd = { failed ->
            synchronized(terminal) { terminal.ended(buffer) }
            if (attempts.isCurrent(id, attempt)) logs[id]?.stop(SshLogStop.SESSION_ENDED)
            attempts.publish(id, attempt) { _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(connected = false, ended = true, failed = it.failed || failed, forwards = emptyList()) else it }) } }
            if (attempts.isCurrent(id, attempt)) scope.launch { closeSftpOf(id) }
            scope.launch { if (attempts.isCurrent(id, attempt)) pasteSessions.stop(id) }
        })
        val connection = create(id, attempt, events)
        replyTransport.set(connection)
        connections[id] = connection
        // Initialize PTY before start; same-tab reconnect does not retrigger the Compose size effect.
        synchronized(terminal) { connection.resize(buffer.columns, buffer.rows) }
        connection.start()
    }
    fun confirmHost(requestId: String, accept: Boolean) {
        val challenge = _state.value.hostChallenge
        val permitted = accept && challenge != null && challenge.requestId == requestId && challenge.previous == null
        scope.launch { hostReplies.answer(requestId, permitted) }
    }
    fun answerAuthentication(requestId: String, answers: List<String>?) {
        scope.launch { authReplies.answer(requestId, answers) }
    }
    fun selectSession(id: String?) { _state.update { it.copy(selectedSession = id) } }
    /** Keyboard, key bar, snippets and the input field. Ignored while a paste runs: its lines must stay together. */
    fun send(id: String, text: String, reportFailure: Boolean = true) {
        if (pasteSessions.running(id)) return
        if (connections[id]?.send(text) == true) echo(id, text)
        else if (reportFailure) _state.update { it.copy(error = true) }
    }
    /** Line by line with [delayMillis] between lines, or one block when the remote side asked for bracketed paste. */
    fun paste(id: String, paste: TerminalPaste, delayMillis: Long) {
        val session = _state.value.sessions.find { it.id == id && it.connected && !it.ended && !it.tunnelOnly } ?: return
        val connection = connections[id] ?: return
        val block = session.terminal.bracketedPaste
        pasteSessions.start(id, paste.steps(block), delayMillis, block, connection) { echo(id, it) }
    }
    fun stopPaste(id: String) = pasteSessions.stop(id)
    fun dismissPaste(id: String) = pasteSessions.dismiss(id)
    /** Display only: local echo can contain a typed password, so it never goes through onText into the session log. */
    private fun echo(id: String, sent: String) {
        val echo = echoes[id] ?: return
        val terminal = buffers[id] ?: return
        synchronized(terminal) {
            if (!echo.echo(sent)) return
            val snapshot = terminal.visible.snapshot()
            _state.update { state -> state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(terminal = snapshot) else it }) }
        }
    }
    fun resize(id: String, columns: Int, rows: Int) {
        val terminal = buffers[id] ?: return
        synchronized(terminal) {
            terminal.resize(columns, rows)
            val snapshot = terminal.visible.snapshot()
            _state.update { state -> if (buffers[id] !== terminal) state else
                state.copy(sessions = state.sessions.map { if (it.id == id) it.copy(terminal = snapshot) else it }) }
        }
        connections[id]?.resize(columns, rows)
    }
    fun closeSession(id: String) {
        attempts.invalidate(id)
        _state.value.hostChallenge?.takeIf { it.sessionId == id }?.let { confirmHost(it.requestId, false) }
        _state.value.authChallenge?.takeIf { it.sessionId == id }?.let { answerAuthentication(it.requestId, null) }
        logs[id]?.stop(SshLogStop.USER)
        pasteSessions.clear(id); echoes.remove(id)
        closeSftpOf(id)
        connections.remove(id)?.close(); buffers.remove(id); sessionProfiles.remove(id); sessionNetworks.remove(id)
        _state.update { state -> val list = state.sessions.filterNot { it.id == id }; state.copy(sessions = list, selectedSession = if (state.selectedSession == id) list.lastOrNull()?.id else state.selectedSession) }
    }
    fun cancelActive() = cancelConnections(connections.values)

    private fun cancelConnections(active: Collection<TerminalConnection>) {
        _state.value.hostChallenge?.let { confirmHost(it.requestId, false) }
        _state.value.authChallenge?.let { answerAuthentication(it.requestId, null) }
        active.forEach { it.close() }
    }
    override fun onCleared() {
        access.close()
        if (observingNetwork) connectivity.unregisterNetworkCallback(networkCallback)
        closeSftp(); cancelActive()
        // Connections live in this ViewModel: without it nothing is live, so the service stops.
        keeper.detach(disconnectAll); keeper.update(SshLiveSessions())
        scope.cancel(); super.onCleared()
    }
}
