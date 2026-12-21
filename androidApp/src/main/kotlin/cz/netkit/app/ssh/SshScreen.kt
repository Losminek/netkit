@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package cz.netkit.app.ssh

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.PersistableBundle
import android.text.Editable
import android.text.TextWatcher
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Alignment
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import android.app.Activity
import android.content.pm.ApplicationInfo
import android.view.WindowManager
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import android.widget.Toast
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.shared.nav.AppTarget
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.IntSize
import com.jcraft.jsch.KeyPair
import cz.netkit.app.R
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.app.BuildConfig
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.DarkNetKitColors
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.Json
import kotlinx.coroutines.delay
import cz.netkit.shared.ssh.*
import cz.netkit.shared.net.localTargetNeedsVpn
import java.util.UUID

/** The terminal is dark in both themes, so its chrome (pills, input strip) always uses the dark tokens. */
internal val TerminalChrome = DarkNetKitColors

private enum class KeyPage { USER_KEYS, HOST_KEYS }

@Composable
fun SshScreen(viewModel: SshViewModel, modifier: Modifier = Modifier, prefillHost: String? = null, onPrefillConsumed: () -> Unit = {},
    /** Vlna 6 F1: port of the prefilled form; [prefillTelnet] opens a new Telnet console form instead of an SSH profile. */
    prefillPort: Int? = null, prefillTelnet: Boolean = false,
    connectProfileId: String? = null, onConnectRequestConsumed: () -> Unit = {}, landscape: Boolean = false,
    onTerminalVisible: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var secureScreen by rememberSaveable {
        mutableStateOf(context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0)
    }
    DisposableEffect(context, secureScreen) {
        val activity = context as? Activity
        if (secureScreen) activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        if (android.os.Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(!secureScreen)
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            if (android.os.Build.VERSION.SDK_INT >= 33) activity?.setRecentsScreenshotEnabled(true)
        }
    }
    // A device credential prompt can stop the activity. Keep navigation owned by its host
    // so the successful callback can open the requested page after the content is re-created.
    var keyPage by rememberSaveable { mutableStateOf<KeyPage?>(null) }
    var forwardDetails by rememberSaveable { mutableStateOf<String?>(null) }
    var destination by rememberSaveable { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) viewModel.cancelExport() else destination = uri.toString()
    }
    SshLockHost(viewModel.access, modifier) {
        LaunchedEffect(destination) {
            destination?.let { value ->
                destination = null
                viewModel.export(value.toUri())
            }
        }
        SshContent(viewModel, modifier, prefillHost, prefillPort, prefillTelnet, onPrefillConsumed, connectProfileId, onConnectRequestConsumed,
            landscape, onTerminalVisible, keyPage, { keyPage = it },
            forwardDetails, { forwardDetails = it }, secureScreen, { secureScreen = it },
            onExport = { export.launch("netkit-ssh-profiles.json") })
    }
}

@Composable
private fun SshContent(viewModel: SshViewModel, modifier: Modifier, prefillHost: String?, prefillPort: Int?, prefillTelnet: Boolean, onPrefillConsumed: () -> Unit,
    connectProfileId: String?, onConnectRequestConsumed: () -> Unit, landscape: Boolean,
    onTerminalVisible: (Boolean) -> Unit, keyPage: KeyPage?, showKeys: (KeyPage?) -> Unit,
    forwardDetails: String?, showForwards: (String?) -> Unit,
    secureScreen: Boolean, setSecureScreen: (Boolean) -> Unit, onExport: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var editorJson by rememberSaveable { mutableStateOf<String?>(null) }
    val editor = remember(editorJson) { editorJson?.let { Json.decodeFromString<SshProfile>(it) } }
    var snippets by rememberSaveable { mutableStateOf(false) }
    var logWarning by remember { mutableStateOf<String?>(null) }
    var logTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var deleting by remember { mutableStateOf<SshProfile?>(null) }
    var connecting by remember { mutableStateOf<SshProfile?>(null) }
    var reconnecting by remember { mutableStateOf<Pair<String, SshProfile>?>(null) }
    // Revize 69 V12: like the SSH editor, the open Telnet/USB editor survives rotation (the profile has no secrets).
    var consoleEditorJson by rememberSaveable { mutableStateOf<String?>(null) }
    val consoleEditor = remember(consoleEditorJson) { consoleEditorJson?.let { Json.decodeFromString<ConsoleProfile>(it) } }
    fun editConsole(profile: ConsoleProfile?) { consoleEditorJson = profile?.let { Json.encodeToString(it) } }
    var consoleConnect by remember { mutableStateOf<ConsoleProfile?>(null) }
    var consoleReplacement by remember { mutableStateOf<String?>(null) }
    var consoleDeleting by remember { mutableStateOf<ConsoleProfile?>(null) }
    var closing by remember { mutableStateOf<String?>(null) }
    var closingAll by remember { mutableStateOf(false) }
    var recovering by remember { mutableStateOf(false) }
    var sessionMenu by remember { mutableStateOf(false) }
    var actionsMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val colors = NetKitTheme.colors
    val grant by viewModel.access.state.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    val listPrefs = remember(context) { context.getSharedPreferences("ssh_list", Context.MODE_PRIVATE) }
    var sort by remember { mutableStateOf(ProfileSort.entries.find { it.name == listPrefs.getString("sort", null) } ?: ProfileSort.MANUAL) }
    val groups = remember(state.data, query, sort) { state.data.profileGroups(query, sort) }
    val importProfiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::previewProfileImport) }
    // Session log destination: the user picks the file (SAF); nothing is written before that.
    val logFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val id = logTarget; logTarget = null
        if (uri != null && id != null) viewModel.startLog(id, uri)
    }
    // Zadání 42: POST_NOTIFICATIONS is asked once, together with the first connection; the answer only
    // decides whether the session service may run (denied = 5-minute background limit as before).
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { viewModel.notificationPermissionChanged() }
    LaunchedEffect(state.sessions.isNotEmpty()) {
        if (state.sessions.isNotEmpty() && viewModel.shouldAskNotifications()) {
            viewModel.notificationsAsked()
            try { notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
            catch (_: android.content.ActivityNotFoundException) { }
        }
    }
    val sftpController by viewModel.sftp.collectAsStateWithLifecycle()
    val serviceForeground by viewModel.serviceForeground.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    // Re-read on resume (the user may have changed notification settings) and when sessions change.
    val notificationsOn = remember(lifecycleState, state.sessions.size, serviceForeground) { viewModel.notificationsAllowed() }
    consoleEditor?.let { profile -> ConsoleForm(profile, state.busy,
        save = { viewModel.saveConsole(it) { editConsole(null) } }, close = { editConsole(null) }) }
    consoleConnect?.let { profile -> ConsoleConnect(profile, viewModel, consoleReplacement) { consoleConnect = null; consoleReplacement = null } }
    consoleDeleting?.let { profile ->
        ConfirmDialog(stringResource(R.string.ssh_delete_profile, profile.name), onCancel = { consoleDeleting = null }) {
            viewModel.deleteConsole(profile.id); consoleDeleting = null
        }
    }
    val terminalStateHolder = rememberSaveableStateHolder()
    val profileFormStateHolder = rememberSaveableStateHolder()
    val active = state.sessions.find { it.id == state.selectedSession }
    val sftpOpen = sftpController?.takeIf { active != null && it.sessionId == active.id }
    val inList = editor == null && keyPage == null && !snippets
    // The SFTP browser (42) replaces the terminal: then neither landscape compact mode (52) nor KeepScreenOn (46) applies.
    val terminalVisible = active?.connected == true && !active.tunnelOnly && inList && sftpOpen == null
    DisposableEffect(terminalVisible) {
        onTerminalVisible(terminalVisible)
        onDispose { onTerminalVisible(false) }
    }
    val compact = landscape && terminalVisible
    var controlsExpanded by rememberSaveable(active?.id) { mutableStateOf(false) }
    val showControls = !compact || controlsExpanded
    // The import transaction must not race a profile/key edit or a connection confirmation.
    val dialogOpen = consoleEditor != null || consoleConnect != null || consoleDeleting != null || editor != null || keyPage != null || connecting != null || reconnecting != null || state.keySelectionRequired != null || deleting != null
    LaunchedEffect(dialogOpen) { viewModel.setProfileImportBlockedByDialog(dialogOpen) }
    // Device detail "Otevřít SSH": open the new-profile form with the host filled in, once.
    LaunchedEffect(prefillHost, state.loaded) {
        val host = prefillHost ?: return@LaunchedEffect
        if (!state.loaded) return@LaunchedEffect
        val name = if (ipv4Number(host) != null)
            resources.getString(R.string.ssh_device_by_octet, host.substringAfterLast('.'))
        else resources.getString(R.string.ssh_prefill_device)
        val port = prefillPort?.takeIf { it in 1..65535 }
        if (prefillTelnet) {
            if (consoleEditor == null && editorJson == null)
                editConsole(ConsoleProfile(UUID.randomUUID().toString(), name, ConsoleKind.TELNET, host, port ?: 23))
        } else if (editorJson == null) {
            editorJson = Json.encodeToString(SshProfile(UUID.randomUUID().toString(), name, host, port = port ?: 22, username = ""))
        }
        onPrefillConsumed()
    }
    // Pinned shortcut (zadání 36 §2.1): show the usual connect confirmation; connecting needs a tap.
    LaunchedEffect(connectProfileId, state.loaded, state.storeFailed) {
        val id = connectProfileId ?: return@LaunchedEffect
        if (!state.loaded && !state.storeFailed) return@LaunchedEffect
        val profile = state.data.profiles.find { it.id == id }
        val dialogFree = editorJson == null && connecting == null && reconnecting == null && consoleConnect == null && consoleEditor == null
        if (profile != null && dialogFree) connecting = profile
        // Zadání 55 S4: the SSH widget opens Telnet/USB console profiles the same way (their connect dialog, never a connection).
        else if (profile == null && dialogFree) state.data.consoles.find { it.id == id }?.let { consoleConnect = it }
        onConnectRequestConsumed()
    }
    state.pendingProfileImport?.let { pending ->
        ProfileImportDialog(pending, state, onConfirm = viewModel::confirmProfileImport, onCancel = viewModel::cancelProfileImport)
    }
    BackHandler(enabled = active != null && sftpOpen == null && inList) {
        if (showControls) closing = active?.id else controlsExpanded = true
    }
    // Zadání 46 §4: a connected terminal in the foreground keeps the display on.
    KeepScreenOn(terminalVisible)
    fun addProfile() { editorJson = Json.encodeToString(SshProfile(UUID.randomUUID().toString(), "", "", username = "")) }
    fun importFile() {
        try { importProfiles.launch(arrayOf("application/json", "text/plain")) }
        catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, R.string.ssh_share_unavailable, Toast.LENGTH_LONG).show()
        }
    }
    val directoryHeader: @Composable () -> Unit = {
        ScreenHeader(stringResource(R.string.ssh_title),
            subtitle = if (state.loaded) sshSubtitle(state.data) else null) {
            PrimaryButton(stringResource(R.string.ssh_add), small = true, icon = NetKitIcons.Plus, enabled = state.loaded && !state.busy,
                onClick = ::addProfile,
                modifier = Modifier.testTag("ssh_add"))
            Box {
                IconButton(onClick = { actionsMenu = true }, modifier = Modifier.testTag("ssh_more")) {
                    Icon(NetKitIcons.More, contentDescription = stringResource(R.string.ssh_more_actions), tint = colors.muted)
                }
                NetKitMenu(expanded = actionsMenu, onDismiss = { actionsMenu = false }) {
                    ConsoleKind.entries.forEach { kind ->
                        DropdownMenuItem(text = { MenuText(stringResource(R.string.console_add, consoleType(kind))) },
                            enabled = state.loaded && !state.busy && !state.profileImportBusy,
                            onClick = { actionsMenu = false; editConsole(ConsoleProfile(UUID.randomUUID().toString(), "", kind)) })
                    }
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_host_keys)) }, enabled = state.loaded,
                        leadingIcon = { Icon(NetKitIcons.Router, null, Modifier.size(20.dp)) },
                        onClick = { actionsMenu = false; viewModel.access.protect { showKeys(KeyPage.HOST_KEYS) } }, modifier = Modifier.testTag("ssh_host_keys"))
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_export)) }, enabled = state.loaded && !state.busy,
                        leadingIcon = { Icon(NetKitIcons.Download, null, Modifier.size(20.dp)) },
                        onClick = { actionsMenu = false; viewModel.prepareExport(onExport) }, modifier = Modifier.testTag("ssh_export"))
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_import_profiles)) },
                        enabled = state.loaded && !state.busy && !state.profileImportBusy,
                        leadingIcon = { Icon(NetKitIcons.Download, null, Modifier.size(20.dp)) },
                        onClick = { actionsMenu = false; importFile() }, modifier = Modifier.testTag("ssh_import_profiles"))
                    SettingsMenuItem { actionsMenu = false }
                }
            }
        }
    }
    Column(modifier.imePadding().padding(if (compact) Spacing.tiny else Spacing.normal),
        verticalArrangement = Arrangement.spacedBy(if (compact) 0.dp else Spacing.small)) {
        if (active == null && inList && !landscape) directoryHeader()
        if (state.busy) NetKitProgress()
        if (state.error) StatusBanner(stringResource(if (state.data.retiredPasswordRef != null && state.failure == SshFailure.STORAGE)
            R.string.ssh_password_cleanup_pending else sshFailureResource(state.failure)), StatusKind.ERROR,
            stringResource(R.string.ssh_ok), viewModel::clearError)
        state.exportFailure?.let { failure ->
            StatusBanner(when (failure) {
                is SshProfileExportError.DuplicateNames -> stringResource(R.string.ssh_export_duplicates, failure.names.joinToString(", "))
                SshProfileExportError.TooLarge -> stringResource(R.string.ssh_export_size)
            }, StatusKind.WARNING, stringResource(R.string.ssh_ok), viewModel::clearError)
        }
        if (state.profileUnavailable) StatusBanner(stringResource(R.string.ssh_profile_unavailable), StatusKind.WARNING,
            stringResource(R.string.ssh_ok), viewModel::clearError)
        if (state.exported) StatusBanner(stringResource(R.string.ssh_exported))
        if (state.profileImportBusy) NetKitProgress()
        state.profileImportFailure?.let { failure ->
            StatusBanner(stringResource(profileImportErrorResource(failure)), StatusKind.ERROR,
                stringResource(R.string.ssh_ok), viewModel::cancelProfileImport)
        }
        when {
            keyPage == KeyPage.USER_KEYS -> KeyManager(state, viewModel, onClose = { showKeys(null) })
            editor != null -> profileFormStateHolder.SaveableStateProvider(editor.id) {
                ProfileForm(editor, state, viewModel, onClose = { editorJson = null; profileFormStateHolder.removeState(editor.id) },
                    onCreateKey = { viewModel.access.protect { showKeys(KeyPage.USER_KEYS) } })
            }
            keyPage == KeyPage.HOST_KEYS -> HostKeys(state, viewModel, onClose = { showKeys(null) })
            snippets -> SnippetManager(state, viewModel, onClose = { snippets = false })
            else -> {
                if (showControls && state.sessions.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        verticalAlignment = Alignment.CenterVertically) {
                        SessionTab(stringResource(R.string.ssh_profiles), selected = active == null, tone = null) { viewModel.selectSession(null) }
                        state.sessions.forEach { session ->
                            SessionTab(session.name, selected = active?.id == session.id, tone = sessionTone(session)) { viewModel.selectSession(session.id) }
                        }
                    }
                    if (active != null) Box {
                        IconButton(onClick = { sessionMenu = true }, modifier = Modifier.testTag("ssh_options")) {
                            Icon(NetKitIcons.More, contentDescription = stringResource(R.string.ssh_session_options), tint = colors.muted)
                        }
                        NetKitMenu(expanded = sessionMenu, onDismiss = { sessionMenu = false }) {
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_secure_screen)) },
                                onClick = { setSecureScreen(!secureScreen); sessionMenu = false },
                                trailingIcon = { Switch(checked = secureScreen, onCheckedChange = null, colors = netKitSwitchColors()) },
                                modifier = Modifier.testTag("ssh_secure_screen"))
                            if (active.logging) DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_log_stop)) },
                                onClick = { sessionMenu = false; viewModel.stopLog(active.id) }, modifier = Modifier.testTag("ssh_log_stop"))
                            else if (!active.tunnelOnly && active.consoleKind != ConsoleKind.TELNET) DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_log_start)) }, enabled = !active.ended,
                                onClick = { sessionMenu = false; logWarning = active.id }, modifier = Modifier.testTag("ssh_log_start"))
                            // SFTP only on an SSH session (zadání 44: not for Telnet or the USB serial console).
                            if (!active.tunnelOnly && active.consoleKind == null) DropdownMenuItem(text = { MenuText(stringResource(R.string.sftp_open)) }, enabled = active.connected && !active.ended,
                                leadingIcon = { Icon(NetKitIcons.Folder, null, Modifier.size(20.dp)) },
                                onClick = { sessionMenu = false; viewModel.openSftp(active.id) }, modifier = Modifier.testTag("ssh_sftp_open"))
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_close_all)) }, onClick = { closingAll = true; sessionMenu = false })
                        }
                    }
                }
                if (active != null) {
                    if (showControls) SessionStatusRow(active, onReconnect = {
                        if (active.consoleKind == null) viewModel.reconnectProfile(active.id)?.let { reconnecting = active.id to it }
                        else state.data.consoles.find { it.id == active.profileId }?.let { consoleReplacement = active.id; consoleConnect = it }
                    }, canReconnect = active.consoleKind == null || state.data.consoles.any { it.id == active.profileId },
                        onClose = { closing = active.id })
                    active.failure?.let { StatusBanner(stringResource(sshFailureResource(it)), StatusKind.ERROR) }
                    if (active.failure == SshFailure.ALGORITHMS) active.algorithmMismatch?.let { SshAlgorithmMismatchDetail(it, active.legacyHintProfile) }
                    if (active.consoleKind != null && active.failed) StatusBanner(stringResource(
                        if (active.consoleKind == ConsoleKind.SERIAL) R.string.console_usb_error else R.string.ssh_error_connection), StatusKind.ERROR)
                    // While typing the terminal needs the height; the hint returns when the keyboard closes.
                    if (showControls && !active.ended && !notificationsOn && !WindowInsets.isImeVisible) BackgroundLimitBanner()
                    if (sftpOpen != null) SftpBrowser(sftpOpen, onTransfer = { action -> viewModel.access.protect(action = action) }, onClose = viewModel::closeSftp, modifier = Modifier.weight(1f))
                    else if (active.tunnelOnly) TunnelPanel(active, viewModel.access)
                    else {
                        SessionLogStatus(active, viewModel)
                        if (showControls) SessionForwards(active, viewModel.access, forwardDetails == active.id) { showForwards(if (it) active.id else null) }
                        terminalStateHolder.SaveableStateProvider(active.id) {
                            Terminal(active, viewModel, if (active.consoleKind == null) state.data.snippetsFor(active.profileId) else emptyList(), Modifier.weight(1f),
                                compact, showControls, onToggleControls = { controlsExpanded = !controlsExpanded })
                        }
                    }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
                        if (landscape) item("directory_header") { directoryHeader() }
                        if (state.storeFailed) item {
                            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                StatusBanner(stringResource(R.string.ssh_storage_failed), StatusKind.ERROR)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                    PrimaryButton(stringResource(R.string.ssh_retry), onClick = viewModel::reload, small = true)
                                    if (state.storeRecoverable) NeutralButton(stringResource(R.string.ssh_recover), onClick = { recovering = true }, small = true)
                                }
                            }
                        }
                        state.archivePath?.let { path -> item { Text(stringResource(R.string.ssh_archive_path, path), style = NetKitType.label, color = colors.muted) } }
                        if (!state.loaded && !state.storeFailed) item {
                            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = colors.accent) }
                        }
                        if (state.loaded && state.data.profiles.isEmpty() && state.data.consoles.isEmpty()) item {
                            EmptyProfiles(enabled = !state.busy && !state.profileImportBusy, ::addProfile, ::importFile)
                        }
                        if (state.data.profiles.isNotEmpty() || state.data.consoles.isNotEmpty()) item(key = "filter") {
                            DirectoryFilter(query, { query = it }, sort) {
                                sort = it
                                listPrefs.edit { putString("sort", it.name) }
                            }
                            if (groups.isEmpty()) Hint(stringResource(R.string.ssh_no_matches))
                        }
                        groups.forEach { (group, rows) ->
                            item(key = "group:${group.orEmpty()}") {
                                Text(group ?: stringResource(R.string.ssh_ungrouped), style = NetKitType.panelTitle)
                            }
                            items(rows.size, key = { rows[it].listKey }) { index ->
                                val profile = rows[index]
                                val editable = !state.busy && !state.profileImportBusy && state.pendingProfileImport == null
                                val canConnect = editable && state.sessions.count { !it.ended } < 4
                                val first = sort != ProfileSort.MANUAL || index == 0
                                val last = sort != ProfileSort.MANUAL || index == rows.lastIndex
                                fun move(delta: Int) {
                                    rows.getOrNull(index + delta)?.let { viewModel.swapProfileRows(profile.listKey, it.listKey) }
                                }
                                Panel {
                                    when (profile) {
                                        is ConsoleProfile -> ProfileRow(profile,
                                            live = state.sessions.any { it.connected && !it.ended && it.consoleKind == profile.kind && it.profileId == profile.id },
                                            canConnect = canConnect, busy = !editable, first = first, last = last,
                                            onConnect = { consoleConnect = profile }, onEdit = { editConsole(profile) },
                                            onDelete = { consoleDeleting = profile }, onMove = ::move)
                                        is SshProfile -> ProfileRow(profile,
                                            live = state.sessions.any { it.connected && !it.ended && viewModel.reconnectProfile(it.id)?.id == profile.id },
                                            canConnect = canConnect, busy = !editable, first = first, last = last,
                                            onConnect = { connecting = profile }, onEdit = { editorJson = Json.encodeToString(profile) },
                                            onDelete = { deleting = profile }, onMove = ::move,
                                            onPin = if (AppShortcuts.canPin(context, cz.netkit.shared.nav.AppRecordKind.SSH_PROFILE, profile.id)) ({
                                                if (!AppShortcuts.requestPin(context, AppTarget.SshProfile(profile.id), profile.name))
                                                    Toast.makeText(context, R.string.shortcut_pin_failed, Toast.LENGTH_SHORT).show()
                                            }) else null)
                                    }
                                }
                            }
                        }
                        if (state.loaded) item(key = "snippets") { SnippetCard(state, onOpen = { snippets = true }) }
                        if (state.loaded) item(key = "keys") {
                            // The whole card is the tap target; ListRow only lays out icon, texts and chevron.
                            Panel(Modifier.testTag("ssh_keys"), padding = 0.dp, onClick = { viewModel.access.protect { showKeys(KeyPage.USER_KEYS) } }) {
                                ListRow(stringResource(R.string.ssh_keys), keyCardSubtitle(state.data.keys), NetKitIcons.Key,
                                    modifier = Modifier.padding(horizontal = Spacing.normal, vertical = Spacing.tiny)) {
                                    Icon(NetKitIcons.ChevronRight, null, Modifier.size(18.dp), tint = colors.dim)
                                }
                            }
                        }
                        item(key = "privacy") {
                            Panel(padding = Spacing.small) {
                                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested).testTag("ssh_secure_screen")
                                    .toggleable(secureScreen, role = Role.Switch, onValueChange = setSecureScreen)
                                    .padding(horizontal = Spacing.small), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                                    Text(stringResource(R.string.ssh_secure_screen), Modifier.weight(1f), style = NetKitType.body, color = colors.text)
                                    Switch(checked = secureScreen, onCheckedChange = null, colors = netKitSwitchColors())
                                }
                                SshLockSettings(viewModel.access, grant)
                                if (state.sessions.isNotEmpty()) TextButton(onClick = { closingAll = true }, shape = NetKitShape.buttonSmall,
                                    colors = ButtonDefaults.textButtonColors(contentColor = colors.err)) {
                                    Text(stringResource(R.string.ssh_close_all), style = NetKitType.body.copy(fontWeight = FontWeight.Bold))
                                }
                            }
                        }
                        item(key = "info") {
                            InfoNote(stringResource(R.string.ssh_connection_summary), listOf(stringResource(R.string.ssh_network_notice),
                                stringResource(R.string.ssh_ime_privacy), stringResource(R.string.ssh_terminal_limits)).joinToString("\n\n"))
                        }
                    }
                }
            }
        }
    }
    state.keySelectionRequired?.let { profile ->
        val currentProfile = state.data.profiles.find { it.id == profile.id }
        NetKitDialog(onDismiss = viewModel::dismissKeySelection,
            text = { Text(stringResource(if (currentProfile == null) R.string.ssh_profile_unavailable else R.string.ssh_select_profile_key), Modifier.testTag("ssh_missing_key"), style = NetKitType.body) },
            confirm = { if (currentProfile != null) PrimaryButton(stringResource(R.string.ssh_edit), small = true, modifier = Modifier.testTag("ssh_missing_key_edit"), onClick = {
                editorJson = Json.encodeToString(currentProfile)
                viewModel.dismissKeySelection()
            }) },
            dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = viewModel::dismissKeySelection) })
    }
    if (recovering) ConfirmDialog(stringResource(R.string.ssh_recover_confirm), onCancel = { recovering = false }) {
        viewModel.recoverStore(); recovering = false
    }
    if (closingAll) ConfirmDialog(stringResource(R.string.ssh_close_all_confirm), onCancel = { closingAll = false }) {
        viewModel.closeAllSessions(); closingAll = false
    }
    deleting?.let { profile ->
        val dependents = state.data.profiles.filter { it.jumpProfileId == profile.id }.joinToString(", ") { it.name }
        ConfirmDialog(stringResource(R.string.ssh_delete_profile, profile.name), onCancel = { deleting = null },
            warning = dependents.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.ssh_delete_profile_jump_warning, it) }) {
            viewModel.deleteProfile(profile.id); deleting = null
        }
    }
    logWarning?.let { sessionId ->
        NetKitDialog(onDismiss = { logWarning = null }, title = stringResource(R.string.ssh_log_title),
            text = { Box(Modifier.testTag("ssh_log_warning")) { StatusBanner(stringResource(R.string.ssh_log_warning), StatusKind.WARNING) } },
            confirm = { PrimaryButton(stringResource(R.string.ssh_log_choose), small = true, modifier = Modifier.testTag("ssh_log_confirm"), onClick = {
                logWarning = null; logTarget = sessionId
                val name = state.sessions.find { it.id == sessionId }?.name.orEmpty().filter { it.isLetterOrDigit() || it in "-_." }.take(40)
                val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
                try { logFile.launch("netkit-ssh-${name.ifEmpty { "session" }}-$stamp.txt") }
                catch (_: android.content.ActivityNotFoundException) {
                    logTarget = null
                    android.widget.Toast.makeText(context, R.string.ssh_share_unavailable, android.widget.Toast.LENGTH_LONG).show()
                }
            }) },
            dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = { logWarning = null }) })
    }
    closing?.let { id -> ConfirmDialog(stringResource(R.string.ssh_close_confirm), onCancel = { closing = null }) { viewModel.closeSession(id); closing = null } }
    // Only a hint: a VPN outside the Android API (split tunnel) may still reach the address, so connecting stays allowed.
    @Composable fun localWarning(profile: SshProfile): String? =
        if (localTargetNeedsVpn(profile.host, state.activeKind, state.activeViaVpn)) stringResource(R.string.ssh_local_target_warning) else null
    connecting?.let { profile -> ConfirmDialog(connectionConfirmation(profile),
        onCancel = { connecting = null }, warning = localWarning(profile)) { viewModel.connect(profile); connecting = null } }
    reconnecting?.let { (id, profile) -> ConfirmDialog(
        connectionConfirmation(profile),
        onCancel = { reconnecting = null }, warning = localWarning(profile),
    ) { viewModel.reconnect(id, profile); reconnecting = null } }
    state.hostChallenge?.let { challenge -> HostDialog(challenge, viewModel) }
    state.authChallenge?.let { challenge -> key(challenge) { AuthenticationDialog(challenge, viewModel) } }
}

/** "3 profily · klíč Ed25519 v Keystore": profile count and what the phone holds for key login. */
@Composable
private fun sshSubtitle(data: SshData): String {
    val profiles = pluralStringResource(R.plurals.ssh_subtitle_profiles, data.profiles.size + data.consoles.size, data.profiles.size + data.consoles.size)
    val keys = when (data.keys.size) {
        0 -> stringResource(R.string.ssh_subtitle_no_key)
        1 -> stringResource(R.string.ssh_subtitle_key, keyAlgorithm(data.keys.single().publicKey))
        else -> pluralStringResource(R.plurals.ssh_subtitle_keys, data.keys.size, data.keys.size)
    }
    return "$profiles · $keys"
}

/** Algorithm label from the OpenSSH public key prefix (`ssh-ed25519 AAAA…`). */
private fun keyAlgorithm(publicKey: String): String = when (publicKey.substringBefore(' ')) {
    "ssh-ed25519" -> "Ed25519"
    "ssh-rsa" -> "RSA"
    "ecdsa-sha2-nistp256", "ecdsa-sha2-nistp384", "ecdsa-sha2-nistp521" -> "ECDSA"
    else -> publicKey.substringBefore(' ')
}

@Composable
private fun keyCardSubtitle(keys: List<SshKeyInfo>): String =
    if (keys.isEmpty()) stringResource(R.string.ssh_key_card_empty)
    else stringResource(R.string.ssh_key_card_subtitle, keys.joinToString(", ") { it.name })

/**
 * Session state (dot + text) with reconnect/close on the right. A flow row: at 360 dp and large
 * font the buttons drop under the state instead of squeezing the text into a narrow column.
 */
/** Notifications off: the session keeps the 5-minute background limit; one tap to the app's notification settings. */
@Composable
private fun BackgroundLimitBanner() {
    val context = LocalContext.current
    // One compact line: the terminal or SFTP list below must keep its height.
    Row(Modifier.fillMaxWidth().testTag("ssh_background_limited"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(stringResource(R.string.ssh_background_limited), Modifier.weight(1f), style = NetKitType.label,
            color = NetKitTheme.colors.muted)
        TextButton(onClick = {
            val intent = android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName)
            try { context.startActivity(intent) } catch (_: android.content.ActivityNotFoundException) { }
        }) { Text(stringResource(R.string.ssh_background_enable), style = NetKitType.label) }
    }
}

@Composable
private fun SessionStatusRow(session: SshSessionState, onReconnect: () -> Unit, canReconnect: Boolean, onClose: () -> Unit) {
    val colors = NetKitTheme.colors
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalArrangement = Arrangement.spacedBy(Spacing.small),
        itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.heightIn(min = 36.dp).padding(end = Spacing.small), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.tone(sessionTone(session)).foreground))
            Text(stringResource(when {
                session.networkLost && !session.ended -> R.string.ssh_network_lost
                session.failed -> R.string.ssh_failed
                session.ended -> R.string.ssh_ended
                session.connected -> R.string.ssh_connected
                else -> R.string.ssh_connecting
            }), Modifier.testTag("ssh_status"), style = NetKitType.body.copy(fontWeight = FontWeight.SemiBold), color = colors.text)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
            if (canReconnect && (session.ended || session.networkLost)) TonalButton(stringResource(R.string.ssh_reconnect), onClick = onReconnect, small = true)
            NeutralButton(stringResource(if (session.tunnelOnly && !session.ended) R.string.ssh_tunnel_disconnect else R.string.ssh_close), onClick = onClose, small = true, modifier = Modifier.testTag("ssh_close"))
        }
    }
}

/** State dot of a session: live OK, lost network WARN, ended or failed ERR, handshake in progress INFO. */
internal fun sessionTone(session: SshSessionState): Tone = when {
    session.networkLost && !session.ended -> Tone.WARN
    session.failed || session.ended -> Tone.ERR
    session.connected -> Tone.OK
    else -> Tone.INFO
}

// --- Token-styled building blocks shared by the SSH screen and its dialogs -----------------------

/** Indeterminate progress bar on the `surface3` track. */
@Composable
internal fun NetKitProgress() {
    LinearProgressIndicator(Modifier.fillMaxWidth(), color = NetKitTheme.colors.accent, trackColor = NetKitTheme.colors.surface3)
}

/** Popup menu on `surface2` with the card radius; tags of its items are exposed as resource ids. */
@Composable
internal fun NetKitMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = NetKitShape.nested,
        containerColor = NetKitTheme.colors.surface2, tonalElevation = 0.dp,
        modifier = Modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG }, content = content)
}

@Composable
internal fun MenuText(text: String) {
    Text(text, style = NetKitType.body, color = NetKitTheme.colors.text)
}

@Composable
internal fun netKitSwitchColors() = NetKitTheme.colors.let { colors ->
    SwitchDefaults.colors(checkedThumbColor = colors.accentInk, checkedTrackColor = colors.accent, checkedBorderColor = colors.accent,
        uncheckedThumbColor = colors.muted, uncheckedTrackColor = colors.surface3, uncheckedBorderColor = colors.border)
}

@Composable
internal fun netKitRadioColors() = NetKitTheme.colors.let { colors ->
    RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.muted, disabledSelectedColor = colors.dim,
        disabledUnselectedColor = colors.dim)
}

@Composable
internal fun netKitCheckboxColors() = NetKitTheme.colors.let { colors ->
    CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.accentInk,
        disabledCheckedColor = colors.dim, disabledUncheckedColor = colors.dim)
}

/** Outlined text field colours: hairline `border`, accent focus, `err` for validation. */
@Composable
internal fun netKitFieldColors() = NetKitTheme.colors.let { colors ->
    OutlinedTextFieldDefaults.colors(
        focusedTextColor = colors.text, unfocusedTextColor = colors.text, disabledTextColor = colors.dim, errorTextColor = colors.text,
        cursorColor = colors.accent, errorCursorColor = colors.err,
        focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, disabledBorderColor = colors.divider, errorBorderColor = colors.err,
        focusedLabelColor = colors.accent, unfocusedLabelColor = colors.muted, disabledLabelColor = colors.dim, errorLabelColor = colors.err,
        focusedSupportingTextColor = colors.muted, unfocusedSupportingTextColor = colors.muted, errorSupportingTextColor = colors.err,
        focusedPlaceholderColor = colors.muted, unfocusedPlaceholderColor = colors.muted,
    )
}

/** Field text: body 15 for words, mono 0.92× for hosts, ports and commands. */
internal val FieldText = NetKitType.body.copy(fontSize = 15.sp, lineHeight = 22.sp)
internal val FieldMono = NetKitType.addressFor(FieldText)

/** Selectable radio row (48 dp, radius 12) used by forms and the import dialog. */
@Composable
internal fun ChoiceRow(selected: Boolean, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    Row(modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested)
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick).padding(horizontal = Spacing.tiny),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        RadioButton(selected = selected, onClick = null, enabled = enabled, colors = netKitRadioColors())
        Text(label, Modifier.weight(1f), style = NetKitType.body, color = if (enabled) NetKitTheme.colors.text else NetKitTheme.colors.dim)
    }
}

@Composable
internal fun CheckRow(checked: Boolean, label: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested)
        .toggleable(checked, role = Role.Checkbox, onValueChange = onChange).padding(horizontal = Spacing.tiny),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Checkbox(checked, onCheckedChange = null, colors = netKitCheckboxColors())
        Text(label, Modifier.weight(1f), style = NetKitType.body, color = NetKitTheme.colors.text)
    }
}

@Composable
private fun SessionTab(label: String, selected: Boolean, tone: Tone?, onClick: () -> Unit) {
    val colors = NetKitTheme.colors
    Box(Modifier.heightIn(min = 48.dp).clip(NetKitShape.pill).selectable(selected = selected, role = Role.Tab, onClick = onClick),
        contentAlignment = Alignment.Center) {
        Row(Modifier.clip(NetKitShape.pill).background(if (selected) colors.accentSoft else colors.surface2)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tone?.let { Box(Modifier.size(6.dp).clip(CircleShape).background(colors.tone(it).foreground)) }
            Text(label, Modifier.widthIn(max = 160.dp), style = NetKitType.tag.copy(fontSize = 13.sp, lineHeight = 18.sp),
                color = if (selected) colors.accent else colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Two or three letter monogram for the leading tile: initials of words, or the first two characters. */
private fun profileMonogram(name: String): String {
    val initials = name.split(' ', '-', '_', '.', '/', ':', '@').mapNotNull { word -> word.firstOrNull { it.isLetterOrDigit() } }
    val letters = if (initials.size >= 2) initials.take(3) else name.filter { it.isLetterOrDigit() }.take(2).toList()
    return letters.joinToString("").uppercase().ifEmpty { "?" }
}

internal fun hostPort(host: String, port: Int): String =
    if (':' in host) "[$host]:$port" else "$host:$port"

@Composable
private fun DirectoryFilter(query: String, onQuery: (String) -> Unit, sort: ProfileSort, onSort: (ProfileSort) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    fun label(value: ProfileSort) = when (value) {
        ProfileSort.MANUAL -> R.string.ssh_sort_manual
        ProfileSort.ALPHABETICAL -> R.string.ssh_sort_alpha
        ProfileSort.RECENT -> R.string.ssh_sort_recent
    }
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        OutlinedTextField(query, onQuery, label = { Text(stringResource(R.string.ssh_search)) },
            singleLine = true, colors = netKitFieldColors(), modifier = Modifier.fillMaxWidth().testTag("ssh_search"))
        Box {
            NeutralButton(stringResource(label(sort)), onClick = { menu = true }, modifier = Modifier.testTag("ssh_sort"), small = true)
            NetKitMenu(expanded = menu, onDismiss = { menu = false }) {
                ProfileSort.entries.forEach { option ->
                    DropdownMenuItem(text = { Text(stringResource(label(option))) }, onClick = { menu = false; onSort(option) })
                }
            }
        }
    }
}

/**
 * Profile row (vlna 6, V2): avatar | name + `user@host` | Připojit and ⋮. Edit, pin to the home screen
 * (zadání 36 §2.3: opens the connect confirmation, never connects by itself), move up / down and the
 * separated delete live in the ⋮ menu, which a long press on the row opens too; TalkBack gets them as
 * custom actions. Tags: `ssh_connect_<id>` on Připojit, `ssh_more_<id>` on ⋮, `ssh_edit_<id>`,
 * `ssh_pin_<id>`, `ssh_up_<id>`, `ssh_down_<id>` and `ssh_delete_<id>` on the menu items.
 */
@Composable
internal fun ProfileRow(profile: TerminalProfile, live: Boolean, canConnect: Boolean, busy: Boolean, first: Boolean, last: Boolean,
    onConnect: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onMove: (Int) -> Unit, onPin: (() -> Unit)? = null) {
    val colors = NetKitTheme.colors
    val rowId = if (profile is ConsoleProfile) profile.listKey else profile.id
    val address = when (profile) {
        is SshProfile -> "${profile.username}@${hostPort(profile.host, profile.port)}"
        is ConsoleProfile -> when (profile.kind) {
            ConsoleKind.TELNET -> stringResource(R.string.console_profile_telnet, hostPort(profile.host, profile.port))
            ConsoleKind.SERIAL -> stringResource(R.string.console_profile_serial, profile.serial.baud)
        }
    }
    var menu by remember { mutableStateOf(false) }
    val actions = buildList {
        add(ItemAction(stringResource(R.string.ssh_edit), NetKitIcons.Edit, onEdit, enabled = !busy, testTag = "ssh_edit_$rowId",
            description = stringResource(R.string.ssh_edit_profile, profile.name)))
        if (onPin != null) add(ItemAction(stringResource(R.string.shortcut_pin), NetKitIcons.Pin, onPin, testTag = "ssh_pin_$rowId"))
        add(ItemAction(stringResource(R.string.wol_move_up), NetKitIcons.ArrowUp, { onMove(-1) }, enabled = !busy && !first,
            testTag = "ssh_up_$rowId", description = stringResource(R.string.ssh_move_up, profile.name)))
        add(ItemAction(stringResource(R.string.wol_move_down), NetKitIcons.ArrowDown, { onMove(1) }, enabled = !busy && !last,
            testTag = "ssh_down_$rowId", description = stringResource(R.string.ssh_move_down, profile.name)))
        add(ItemAction(stringResource(R.string.ssh_delete), NetKitIcons.Delete, onDelete, enabled = !busy, destructive = true,
            testTag = "ssh_delete_$rowId", description = stringResource(R.string.ssh_delete_profile_action, profile.name)))
    }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.padding(end = Spacing.small).semantics(mergeDescendants = true) {}
            .itemActions(actions, stringResource(R.string.item_more_actions)) { menu = true },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Box(Modifier.size(44.dp).clip(NetKitShape.nested).background(colors.surface2), contentAlignment = Alignment.Center) {
                if (profile is ConsoleProfile) {
                    Icon(if (profile.kind == ConsoleKind.SERIAL) NetKitIcons.Link else NetKitIcons.Terminal,
                        null, Modifier.size(24.dp), tint = colors.accent)
                } else Text(profileMonogram(profile.name), style = NetKitType.panelTitle.copy(fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.02).em),
                    color = colors.accent, maxLines = 1, softWrap = false)
            }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(profile.name, style = NetKitType.panelTitle, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(address, style = NetKitType.addressFor(NetKitType.label), color = colors.muted)
                if (profile is SshProfile && profile.legacyAlgorithms) WeakAlgorithmsTag()
                if (live) Tag(stringResource(R.string.ssh_chip_live), Tone.OK, dot = true)
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TonalButton(stringResource(R.string.ssh_connect), onClick = onConnect, enabled = canConnect, small = true,
                modifier = Modifier.testTag("ssh_connect_$rowId"))
            ItemActionsMenu(actions, menu, { menu = it }, stringResource(R.string.shortcut_more_actions, profile.name), "ssh_more_$rowId")
        }
    }
}

@Composable
internal fun ConfirmDialog(message: String, onCancel: () -> Unit, warning: String? = null, onConfirm: () -> Unit) {
    NetKitDialog(onDismiss = onCancel, text = {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            if (warning != null) Box(Modifier.testTag("ssh_local_warning")) { StatusBanner(warning, StatusKind.WARNING) }
            Text(message, style = NetKitType.body)
        }
    },
        confirm = { PrimaryButton(stringResource(R.string.ssh_confirm), onClick = onConfirm, small = true, modifier = Modifier.testTag("ssh_confirm")) },
        dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), onClick = onCancel, small = true) })
}

/** Back (ChevronLeft on a 40 dp `surface2` tile) + title, for the profile form, keys and trusted servers. */
@Composable
internal fun SubscreenHeader(title: String, onBack: () -> Unit, enabled: Boolean = true) {
    val colors = NetKitTheme.colors
    val back = stringResource(R.string.ssh_back)
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Box(Modifier.minimumInteractiveComponentSize().size(40.dp).clip(NetKitShape.nested).background(colors.surface2)
            .clickable(enabled = enabled, role = Role.Button, onClick = onBack).semantics { contentDescription = back },
            contentAlignment = Alignment.Center) {
            Icon(NetKitIcons.ChevronLeft, null, Modifier.size(20.dp), tint = if (enabled) colors.text else colors.dim)
        }
        Text(title, Modifier.weight(1f), style = NetKitType.screenTitle, color = colors.text)
    }
}

@Composable
internal fun Hint(text: String) {
    Text(text, style = NetKitType.label, color = NetKitTheme.colors.muted)
}

// Compare the values the form can save, including profiles imported with settings hidden by the current mode.
private fun SshProfile.editorValues() = copy(
    group = group?.trim()?.ifEmpty { null }, host = host.trim(), username = username.trim(),
    keyRef = keyRef.takeIf { authentication == SshAuthentication.KEY },
    dynamicForwardNoAuth = dynamicForwardPort != null && dynamicForwardNoAuth,
)

internal fun profileHasEdits(original: SshProfile, draft: SshProfile, passwordEntered: Boolean, savePassword: Boolean): Boolean =
    draft.editorValues() != original.editorValues() || passwordEntered || savePassword != (original.secretRef != null)

@Composable
private fun ProfileForm(original: SshProfile, state: SshUiState, viewModel: SshViewModel, onClose: () -> Unit, onCreateKey: () -> Unit) {
    var name by rememberSaveable(original.id) { mutableStateOf(original.name) }; var host by rememberSaveable(original.id) { mutableStateOf(original.host) }
    var group by rememberSaveable(original.id) { mutableStateOf(original.group.orEmpty()) }
    var port by rememberSaveable(original.id) { mutableStateOf(original.port.toString()) }; var user by rememberSaveable(original.id) { mutableStateOf(original.username) }
    var auth by rememberSaveable(original.id) { mutableStateOf(original.authentication) }; var keyRef by rememberSaveable(original.id) { mutableStateOf(original.keyRef) }
    var command by rememberSaveable(original.id) { mutableStateOf(original.startupCommand) }; var keepalive by rememberSaveable(original.id) { mutableStateOf(original.keepaliveSeconds.toString()) }
    // Deliberately not rememberSaveable: credentials must never reach savedInstanceState.
    var password by remember { mutableStateOf("") }; var savePassword by rememberSaveable { mutableStateOf(original.secretRef != null) }
    var discard by remember { mutableStateOf(false) }
    var legacy by rememberSaveable(original.id) { mutableStateOf(original.legacyAlgorithms) }
    var tunnelOnly by rememberSaveable(original.id) { mutableStateOf(original.tunnelOnly) }
    var choosingPassword by rememberSaveable(original.id) { mutableStateOf(false) }
    val existing = original.takeIf { state.data.profiles.any { row -> row.id == original.id } }
    val routing = rememberProfileRouting(original)
    // Reads the field states when called: a back press right after an edit (before recomposition)
    // must still see the edit, so the dirty check does not use the draft captured by the last composition.
    fun currentDraft() = routing.apply(original.copy(
        name = name, group = group, host = host, port = port.toIntOrNull() ?: 0, username = user,
        legacyAlgorithms = legacy, tunnelOnly = tunnelOnly, authentication = auth, keyRef = keyRef, startupCommand = command, keepaliveSeconds = keepalive.toIntOrNull() ?: -1,
    )).editorValues()
    val draft = currentDraft()
    fun save(choice: SavedPasswordChoice?) {
        choosingPassword = false
        viewModel.saveProfile(draft, password, savePassword, choice, existing) { password = ""; onClose() }
    }
    val chainValid = resolveSshJumpChain(state.data.profiles, draft) is SshJumpResolution.Chain
    val close = {
        if (routing.hasPendingForward || profileHasEdits(original, currentDraft(), password.isNotEmpty(), savePassword)) discard = true
        else onClose()
    }
    BackHandler { if (!state.busy) close() }
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        SubscreenHeader(stringResource(R.string.ssh_profile), onBack = close, enabled = !state.busy)
        SshField(name, { name = it.take(100) }, R.string.ssh_name)
        SshField(group, { group = it.take(60) }, R.string.ssh_group)
        SshField(host, { host = it.take(253) }, R.string.ssh_host, mono = true, hint = R.string.ssh_host_hint)
        SshField(port, { port = it.take(5) }, R.string.ssh_port, number = true, mono = true)
        SshField(user, { user = it.take(128) }, R.string.ssh_username)
        Column {
            SshAuthentication.entries.forEach { type ->
                ChoiceRow(auth == type, stringResource(when (type) { SshAuthentication.PASSWORD -> R.string.ssh_password; SshAuthentication.KEY -> R.string.ssh_key; SshAuthentication.INTERACTIVE -> R.string.ssh_interactive }),
                    onClick = { auth = type })
            }
        }
        if (auth == SshAuthentication.PASSWORD) {
            OutlinedTextField(password, { password = it.take(4096) }, label = { Text(stringResource(R.string.ssh_password_optional)) }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, textStyle = FieldText,
                shape = NetKitShape.nested, colors = netKitFieldColors(), modifier = Modifier.fillMaxWidth())
            CheckRow(savePassword, stringResource(R.string.ssh_remember_password)) { savePassword = it }
            Hint(stringResource(R.string.ssh_password_hint))
        }
        if (auth == SshAuthentication.KEY) {
            if (draft.needsKeySelection(state.data)) Box(Modifier.testTag("ssh_editor_missing_key")) {
                StatusBanner(stringResource(R.string.ssh_select_profile_key), StatusKind.WARNING)
            }
            if (state.data.keys.isEmpty()) {
                Hint(stringResource(R.string.ssh_add_key_first))
            }
            if (draft.needsKeySelection(state.data)) NeutralButton(stringResource(R.string.ssh_create_key), enabled = !state.busy,
                modifier = Modifier.testTag("ssh_editor_create_key"), onClick = onCreateKey)
            Column { state.data.keys.forEach { key -> ChoiceRow(keyRef == key.id, key.name, onClick = { keyRef = key.id }) } }
        }
        CheckRow(legacy, stringResource(R.string.ssh_legacy_option)) { legacy = it }
        if (legacy) {
            WeakAlgorithmsTag()
            StatusBanner(stringResource(R.string.ssh_legacy_warning), StatusKind.WARNING)
        }
        CheckRow(tunnelOnly, stringResource(R.string.ssh_tunnel_only)) { tunnelOnly = it }
        if (tunnelOnly) Hint(stringResource(R.string.ssh_tunnel_hint))
        else SshField(command, { command = it.take(4096) }, R.string.ssh_startup_command, mono = true)
        SshField(keepalive, { keepalive = it.take(3) }, R.string.ssh_keepalive, number = true)
        ProfileRoutingFields(draft, state.data, routing)
        Hint(stringResource(R.string.ssh_profile_validation))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            PrimaryButton(stringResource(R.string.ssh_save), modifier = Modifier.testTag("ssh_profile_save"), enabled = draft.valid() && chainValid && !state.busy && (auth != SshAuthentication.KEY || state.data.keys.any { it.id == keyRef }),
                onClick = { if (needsPasswordChoice(existing, draft, savePassword, password)) choosingPassword = true else save(null) })
            NeutralButton(stringResource(R.string.ssh_back), enabled = !state.busy, onClick = close)
        }
    }
    if (choosingPassword && existing != null) PasswordTargetDialog(existing, draft, ::save) { choosingPassword = false }
    if (discard) ConfirmDialog(stringResource(R.string.ssh_discard), onCancel = { discard = false }) { password = ""; onClose() }
}

@Composable
internal fun SshField(value: String, change: (String) -> Unit, label: Int, number: Boolean = false, mono: Boolean = false, hint: Int? = null) {
    OutlinedTextField(value, change, label = { Text(stringResource(label)) }, singleLine = true,
        supportingText = hint?.let { { Text(stringResource(it)) } },
        textStyle = if (mono) FieldMono else FieldText, shape = NetKitShape.nested, colors = netKitFieldColors(),
        keyboardOptions = KeyboardOptions(keyboardType = if (number) KeyboardType.Number else KeyboardType.Text), modifier = Modifier.fillMaxWidth())
}

@Composable
private fun KeyManager(state: SshUiState, viewModel: SshViewModel, onClose: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }; var phrase by remember { mutableStateOf("") }; var type by rememberSaveable { mutableIntStateOf(KeyPair.ED25519) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }; var deleting by remember { mutableStateOf<SshKeyInfo?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri = it }
    val context = LocalContext.current
    val colors = NetKitTheme.colors
    var discard by remember { mutableStateOf(false) }
    val close: () -> Unit = { if (name.isNotEmpty() || uri != null || phrase.isNotEmpty()) discard = true else onClose() }
    BackHandler(onBack = close)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        item { SubscreenHeader(stringResource(R.string.ssh_keys), onBack = close) }
        item {
            val protection = state.protection
            StatusBanner(stringResource(when (protection) { KeyProtection.STRONGBOX -> R.string.ssh_strongbox; KeyProtection.HARDWARE -> R.string.ssh_hardware; KeyProtection.SOFTWARE -> R.string.ssh_software; null -> R.string.ssh_protection_unknown }),
                if (protection == KeyProtection.STRONGBOX || protection == KeyProtection.HARDWARE) StatusKind.INFO else StatusKind.WARNING)
        }
        item { SshField(name, { name = it.take(100) }, R.string.ssh_key_name) }
        item {
            val types = listOf(KeyPair.ED25519 to R.string.ssh_ed25519, KeyPair.RSA to R.string.ssh_rsa, KeyPair.ECDSA to R.string.ssh_ecdsa)
            SegmentedTabs(types.map { stringResource(it.second) }, types.indexOfFirst { it.first == type }, onSelect = { type = types[it].first })
        }
        item { PrimaryButton(stringResource(R.string.ssh_generate), enabled = name.isNotBlank() && !state.busy, onClick = { viewModel.generateKey(name, type) }) }
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                NeutralButton(stringResource(R.string.ssh_choose_key), enabled = !state.busy, onClick = { picker.launch(arrayOf("*/*")) })
                if (uri != null) Tag(stringResource(R.string.ssh_file_selected), Tone.ACCENT, dot = true)
            }
        }
        item {
            OutlinedTextField(phrase, { phrase = it.take(4096) }, label = { Text(stringResource(R.string.ssh_passphrase)) }, visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), singleLine = true, textStyle = FieldText,
                shape = NetKitShape.nested, colors = netKitFieldColors(), modifier = Modifier.fillMaxWidth())
        }
        item { TonalButton(stringResource(R.string.ssh_import), enabled = uri != null && name.isNotBlank() && !state.busy, onClick = { uri?.let { viewModel.importKey(it, name, phrase) }; phrase = ""; uri = null }) }
        item { Hint(stringResource(R.string.ssh_key_policy)) }
        if (state.data.keys.isEmpty()) item { Panel { EmptyState(stringResource(R.string.ssh_add_key_first), NetKitIcons.Key) } }
        items(state.data.keys, key = { it.id }) { key -> Panel {
            Text(key.name, style = NetKitType.panelTitle, color = colors.text)
            if (remember(key.publicKey) { SshCrypto.weakerRsa(key.publicKey) }) Tag(stringResource(R.string.ssh_rsa_weaker), Tone.WARN)
            SelectionContainer { Text(key.publicKey, style = NetKitType.addressFor(NetKitType.label), color = colors.muted) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                TonalButton(stringResource(R.string.ssh_copy_public), small = true, onClick = { viewModel.access.protect { copyText(context, key.publicKey) } })
                // Public half only: the PC script `install-pubkey` distributes it to the aliases.
                NeutralButton(stringResource(R.string.ssh_share_public), small = true, onClick = { viewModel.access.protect { sharePublicKey(context, key.name, key.publicKey) } })
                DangerTextButton(stringResource(R.string.ssh_delete), enabled = !state.busy && state.data.profiles.none { it.keyRef == key.id }) { deleting = key }
            }
        } }
    }
    deleting?.let { key -> ConfirmDialog(stringResource(R.string.ssh_delete_key, key.name), onCancel = { deleting = null }) { viewModel.deleteKey(key.id); deleting = null } }
    if (discard) ConfirmDialog(stringResource(R.string.ssh_discard), onCancel = { discard = false }) { phrase = ""; onClose() }
}

/** Destructive action without a filled container: `err` text, small-button radius. */
@Composable
internal fun DangerTextButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, shape = NetKitShape.buttonSmall, modifier = Modifier.heightIn(min = 36.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = NetKitTheme.colors.err, disabledContentColor = NetKitTheme.colors.dim)) {
        Text(text, style = NetKitType.body.copy(fontWeight = FontWeight.Bold))
    }
}

private fun sharePublicKey(context: Context, name: String, publicKey: String) {
    if (!shareText(context, context.getString(R.string.ssh_share_public), publicKey + "\n", subject = "$name.pub")) {
        android.widget.Toast.makeText(context, R.string.ssh_share_unavailable, android.widget.Toast.LENGTH_LONG).show()
    }
}

internal fun copyText(context: Context, text: String, sensitive: Boolean = false) {
    // Clipboard is Binder IPC. A full scrollback can exceed its shared transaction buffer.
    if (text.length > 65_536) {
        android.widget.Toast.makeText(context, R.string.ssh_clipboard_too_large, android.widget.Toast.LENGTH_LONG).show()
        return
    }
    try {
        val clip = ClipData.newPlainText(context.getString(R.string.ssh_clipboard), text)
        if (sensitive && Build.VERSION.SDK_INT >= 33) {
            clip.description.extras = PersistableBundle().apply {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            }
        }
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(clip)
    } catch (_: RuntimeException) {
        android.widget.Toast.makeText(context, R.string.ssh_clipboard_failed, android.widget.Toast.LENGTH_LONG).show()
    }
}

/** Endpoint, algorithm and fingerprint as labelled monospace values; selectable for manual comparison. */
@Composable
private fun HostKeyDetails(endpoint: String, algorithm: String, fingerprint: String, modifier: Modifier = Modifier) {
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            LabeledValue(stringResource(R.string.ssh_fp_server), endpoint, monospace = true)
            LabeledValue(stringResource(R.string.ssh_fp_algorithm), algorithm, monospace = true)
            LabeledValue(stringResource(R.string.ssh_fp_fingerprint), fingerprint, monospace = true)
        }
    }
}

@Composable
private fun HostKeys(state: SshUiState, viewModel: SshViewModel, onClose: () -> Unit) {
    var deleting by remember { mutableStateOf<TrustedHostKey?>(null) }
    BackHandler(onBack = onClose)
    LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        item { SubscreenHeader(stringResource(R.string.ssh_host_keys), onBack = onClose) }
        if (state.data.hostKeys.isEmpty()) item { Panel { EmptyState(stringResource(R.string.ssh_no_trusted_hosts), NetKitIcons.Router) } }
        items(state.data.hostKeys, key = { it.endpoint }) { host -> Panel {
            HostKeyDetails(host.endpoint, host.algorithm, host.fingerprint)
            DangerTextButton(stringResource(R.string.ssh_forget_host), enabled = !state.busy) { deleting = host }
        } }
    }
    deleting?.let { host -> ConfirmDialog(stringResource(R.string.ssh_forget_warning, host.endpoint) + state.data.rejectedHostKeys.find { it.endpoint == host.endpoint }?.let { "\n" + stringResource(R.string.ssh_rejected_fingerprint, it.fingerprint) }.orEmpty(), onCancel = { deleting = null }) { viewModel.forgetHost(host.endpoint); deleting = null } }
}

@Composable
private fun HostDialog(challenge: HostChallenge, viewModel: SshViewModel) {
    val context = LocalContext.current
    val colors = NetKitTheme.colors
    val changed = challenge.previous != null
    NetKitDialog(onDismiss = { viewModel.confirmHost(challenge.requestId, false) },
        title = stringResource(if (!changed) R.string.ssh_unknown_host else R.string.ssh_changed_host), titleColor = if (changed) colors.err else colors.text,
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            if (!changed) Text(stringResource(R.string.ssh_verify_fingerprint), style = NetKitType.body, color = colors.text)
            else StatusBanner(stringResource(R.string.ssh_changed_warning), StatusKind.ERROR)
            HostKeyDetails(challenge.offered.endpoint, challenge.offered.algorithm, challenge.offered.fingerprint,
                Modifier.fillMaxWidth().clip(NetKitShape.nested).background(colors.surface2).padding(Spacing.medium))
            NeutralButton(stringResource(R.string.ssh_copy_fingerprint), small = true, onClick = { copyText(context, challenge.offered.fingerprint) })
            challenge.previous?.let { Text(stringResource(R.string.ssh_previous_fingerprint, it.fingerprint), style = NetKitType.addressFor(NetKitType.label), color = colors.muted) }
            challenge.lastRejected?.let { Text(stringResource(R.string.ssh_rejected_fingerprint, it.fingerprint), style = NetKitType.addressFor(NetKitType.label), color = colors.err) }
        } },
        confirm = { if (!changed) PrimaryButton(stringResource(R.string.ssh_trust), small = true, onClick = { viewModel.confirmHost(challenge.requestId, true) }, modifier = Modifier.testTag("ssh_trust")) },
        dismiss = { NeutralButton(stringResource(R.string.ssh_reject), small = true, onClick = { viewModel.confirmHost(challenge.requestId, false) }) })
}

@Composable
private fun AuthenticationDialog(challenge: AuthChallenge, viewModel: SshViewModel) {
    var answers by remember { mutableStateOf(List(challenge.prompts.size) { "" }) }
    val colors = NetKitTheme.colors
    NetKitDialog(onDismiss = { viewModel.answerAuthentication(challenge.requestId, null) }, title = stringResource(R.string.ssh_authenticate),
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(stringResource(R.string.ssh_auth_identity, challenge.trustedIdentity), style = NetKitType.addressFor(NetKitType.body), color = colors.text)
            Text(stringResource(R.string.ssh_server_prompts), style = NetKitType.label, color = colors.muted)
            Text(challenge.name, style = NetKitType.body, color = colors.text); Text(challenge.instruction, style = NetKitType.body, color = colors.muted)
            challenge.prompts.forEachIndexed { index, prompt -> OutlinedTextField(answers[index], { value -> answers = answers.mapIndexed { i, old -> if (i == index) value.take(4096) else old } },
                label = { Text(if (prompt == "Password") stringResource(R.string.ssh_password) else prompt) }, singleLine = true,
                visualTransformation = if (challenge.echo[index]) VisualTransformation.None else PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = if (challenge.echo[index]) KeyboardType.Text else KeyboardType.Password),
                textStyle = FieldText, shape = NetKitShape.nested, colors = netKitFieldColors(), modifier = Modifier.fillMaxWidth()) }
        } },
        confirm = { PrimaryButton(stringResource(R.string.ssh_send), small = true, onClick = { viewModel.answerAuthentication(challenge.requestId, answers); answers = List(answers.size) { "" } }) },
        dismiss = { NeutralButton(stringResource(R.string.ssh_cancel), small = true, onClick = { viewModel.answerAuthentication(challenge.requestId, null); answers = List(answers.size) { "" } }) })
}

/**
 * Extra-key pill on the terminal background: 48 dp touch height, 36 dp visual pill (tag radius),
 * equal [width]. [active] != null makes it a toggle (Ctrl/Alt/more keys) on the accent soft fill.
 */
@Composable
internal fun KeyPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    active: Boolean? = null, icon: ImageVector? = null, width: Dp = 52.dp, description: String? = null,
    interactionSource: MutableInteractionSource? = null, gesture: Modifier = Modifier) {
    val chrome = TerminalChrome
    val on = active == true
    val shape = NetKitShape.tag
    val interaction = if (active != null) Modifier.toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = { onClick() })
        else Modifier.clickable(interactionSource, LocalIndication.current, enabled = enabled, role = Role.Button, onClick = onClick)
    val spoken = description ?: label.takeIf { icon != null }
    Box(modifier.heightIn(min = 48.dp).clip(shape).then(interaction).then(gesture)
        .then(if (spoken != null) Modifier.semantics { contentDescription = spoken } else Modifier), contentAlignment = Alignment.Center) {
        Box(Modifier.widthIn(min = width).height(36.dp).clip(shape).background(if (on) chrome.accentSoft else chrome.surface2)
            .padding(horizontal = Spacing.small), contentAlignment = Alignment.Center) {
            val tint = when { !enabled -> chrome.dim; on -> chrome.accent; else -> chrome.text }
            if (icon != null) Icon(icon, null, Modifier.size(18.dp), tint = tint)
            else Text(label, style = NetKitType.tag.copy(fontSize = 13.sp, lineHeight = 18.sp), color = tint, maxLines = 1)
        }
    }
}

/** Terminal font steps (docs/design.md §3: 12.5/20, adjustable 8–24); the line height keeps the 1.6 ratio. */
private const val TERMINAL_FONT_DEFAULT = 12.5f
private const val TERMINAL_LINE_RATIO = 1.6f
/** The transport queue takes 16384 characters per item including the bracketed-paste markers. */
private const val DIRECT_SEND_LIMIT = 16000

@Composable
private fun Terminal(session: SshSessionState, viewModel: SshViewModel, snippets: List<SshSnippet>, modifier: Modifier,
    compact: Boolean, showControls: Boolean, onToggleControls: () -> Unit) {
    // Terminal input/paste must not survive in savedInstanceState.
    var input by remember(session.id) { mutableStateOf("") }
    var paste by remember(session.id) { mutableStateOf<TerminalPasteCheck?>(null) }
    var pasteFromField by remember(session.id) { mutableStateOf(false) }
    val pastes by viewModel.pastes.collectAsStateWithLifecycle()
    val pasteProgress = pastes[session.id]
    // Zadání 72: a running paste owns the input; SshViewModel.send refuses anything else as well.
    val inputEnabled = session.connected && pasteProgress?.running != true
    var fallback by rememberSaveable(session.id) { mutableStateOf(false) }
    var moreKeys by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var fontSize by rememberSaveable { mutableFloatStateOf(TERMINAL_FONT_DEFAULT) }
    var control by remember { mutableStateOf(false) }; var alt by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val resources = LocalResources.current
    val list = rememberLazyListState(); val measurer = rememberTextMeasurer()
    var followTail by remember(session.id) { mutableStateOf(true) }
    val style = NetKitType.terminal.copy(fontSize = fontSize.sp, lineHeight = (fontSize * TERMINAL_LINE_RATIO).sp)
    val cell = measurer.measure("M", style).size
    var terminalSize by remember { mutableStateOf(IntSize.Zero) }
    LaunchedEffect(terminalSize, cell, session.id) {
        delay(100) // Coalesce the IME animation before changing both local grid and remote PTY.
        if (terminalSize.width > 0 && terminalSize.height > 0 && cell.width > 0 && cell.height > 0)
            viewModel.resize(session.id, (terminalSize.width / cell.width).coerceIn(10, 240), (terminalSize.height / cell.height).coerceIn(2, 100))
    }
    val rows = remember(session.terminal) { session.terminal.history + session.terminal.screen }
    var directInput by remember { mutableStateOf<DirectTerminalInput?>(null) }
    val sendTextRaw: (String, Boolean, Boolean) -> Unit = { text, ctrlPressed, altPressed ->
        if (text.isNotEmpty()) viewModel.send(session.id, terminalTextSequence(text, control || ctrlPressed, alt || altPressed))
        control = false; alt = false
    }
    val sendKeyRaw: (TerminalKey, Boolean, Boolean, Boolean) -> Unit = { key, ctrlPressed, altPressed, shiftPressed ->
        viewModel.send(session.id, terminalKeySequence(key, session.terminal.applicationCursorKeys, control || ctrlPressed, alt || altPressed, shiftPressed))
        control = false; alt = false
    }
    val sendText: (String, Boolean, Boolean) -> Unit = { text, ctrlPressed, altPressed ->
        directInput?.flushComposing(); sendTextRaw(text, ctrlPressed, altPressed)
    }
    val sendKey: (TerminalKey, Boolean, Boolean, Boolean) -> Unit = { key, ctrlPressed, altPressed, shiftPressed ->
        directInput?.flushComposing(); sendKeyRaw(key, ctrlPressed, altPressed, shiftPressed)
    }
    val sendInput: () -> Unit = {
        directInput?.flushComposing()
        if (input.length <= DIRECT_SEND_LIMIT) {
            val payload = terminalFallbackPayload(input, control, alt, session.terminal.bracketedPaste)
            if (payload.isNotEmpty()) viewModel.send(session.id, payload)
            control = false; alt = false; input = ""
        } else when (val check = checkTerminalPaste(input)) {
            // Longer than one queue item: the paste path splits it instead of cutting it.
            is TerminalPasteCheck.Ready -> { viewModel.paste(session.id, check.paste, 0); control = false; alt = false; input = "" }
            is TerminalPasteCheck.Rejected -> { pasteFromField = true; paste = check }
        }
    }
    val colors = NetKitTheme.colors
    val chrome = TerminalChrome
    val background = colors.terminalBackground
    val foregroundDefault = colors.terminalText
    val terminalTheme = TerminalTheme(foregroundDefault.toArgb(), background.toArgb(), chrome.accent, chrome.accentInk)
    val heading = session.terminal.title.takeIf { it.isNotBlank() }?.let { stringResource(R.string.ssh_terminal_title, session.name, it) } ?: session.name
    val grid = if (terminalSize.width > 0 && terminalSize.height > 0 && cell.width > 0 && cell.height > 0)
        (terminalSize.width / cell.width).coerceIn(10, 240) to (terminalSize.height / cell.height).coerceIn(2, 100) else null
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Column(Modifier.weight(1f).fillMaxWidth().clip(NetKitShape.card).background(background)
            .padding(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.tiny), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Box(Modifier.size(6.dp).clip(CircleShape).background(chrome.tone(sessionTone(session)).foreground))
                Text(grid?.let { (columns, height) -> stringResource(R.string.ssh_terminal_header, heading, columns, height) } ?: heading,
                    Modifier.weight(1f), style = NetKitType.label, color = chrome.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            SelectionContainer(Modifier.weight(1f).fillMaxWidth().background(background).testTag("ssh_terminal_output")) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().onSizeChanged { terminalSize = it }) {
                    items(rows.size) { index ->
                        val terminal = session.terminal
                        val cursor = if (session.connected && terminal.cursorVisible && index == terminal.history.size + terminal.cursorRow) terminal.cursorColumn else -1
                        TerminalLine(rows[index], cursor, style, terminalTheme)
                    }
                }
            }
            // Revize 69 V1: follow the tail by the position before new output arrives, changed only when a scroll ends.
            // Testing the last visible row against the grown history lost the tail after one block longer than the
            // screen (show run, /export, cat): the view stayed in the middle of the output instead of at the prompt.
            LaunchedEffect(list, session.id) {
                snapshotFlow { list.isScrollInProgress }.drop(1).collect { scrolling -> if (!scrolling) followTail = !list.canScrollForward }
            }
            LaunchedEffect(session.terminal) {
                // Never while the user drags or a fling runs: a jump to the tail would cut the scroll through the history.
                if (followTail && !list.isScrollInProgress) list.scrollToItem((rows.size - 1).coerceAtLeast(0))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
            AndroidView(
                factory = { inputContext -> DirectTerminalInput(inputContext).apply {
                    id = R.id.ssh_direct_input; directInput = this
                    typeface = inputContext.resources.getFont(R.font.manrope); textSize = 13.5f
                } },
                update = { field ->
                    field.isEnabled = inputEnabled
                    field.text = resources.getString(R.string.ssh_direct_input)
                    field.contentDescription = resources.getString(R.string.ssh_direct_input)
                    field.setTextColor(chrome.muted.toArgb()); field.setBackgroundColor(chrome.surface2.toArgb())
                    field.sendText = sendTextRaw; field.sendKey = sendKeyRaw
                    field.confirmPaste = { pasteFromField = false; paste = checkTerminalPaste(it) }
                },
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).clip(NetKitShape.nested).testTag("ssh_direct_input"),
            )
            Box {
                IconButton(onClick = { directInput?.flushComposing(); menu = true }, modifier = Modifier.testTag("ssh_terminal_options")) {
                    Icon(NetKitIcons.More, contentDescription = stringResource(R.string.ssh_terminal_options), tint = chrome.muted)
                }
                NetKitMenu(expanded = menu, onDismiss = { menu = false }) {
                    if (compact) DropdownMenuItem(text = { MenuText(stringResource(
                        if (showControls) R.string.ssh_hide_controls else R.string.ssh_show_controls)) },
                        onClick = { menu = false; onToggleControls() }, modifier = Modifier.testTag("ssh_toggle_controls"))
                    if (session.consoleKind == ConsoleKind.SERIAL && inputEnabled) DropdownMenuItem(
                        text = { MenuText(stringResource(R.string.console_break)) }, onClick = { menu = false; viewModel.serialBreak(session.id) })
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_font_smaller)) }, onClick = { fontSize = (fontSize - 1).coerceAtLeast(8f) })
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_font_larger)) }, onClick = { fontSize = (fontSize + 1).coerceAtMost(24f) })
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_paste)) }, enabled = pasteProgress?.running != true, onClick = {
                        menu = false
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }?.let {
                            pasteFromField = false; paste = checkTerminalPaste(it)
                        }
                    })
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_copy_terminal)) }, onClick = { menu = false; copyText(context, rows.joinToString("\n") { it.text.trimEnd() }, sensitive = true) })
                    DropdownMenuItem(text = { MenuText(stringResource(R.string.ssh_fallback_input)) }, onClick = { menu = false; fallback = !fallback }, modifier = Modifier.testTag("ssh_fallback_toggle"))
                }
            }
            }
            pasteProgress?.let { progress ->
                TerminalPasteStatus(progress, onStop = { viewModel.stopPaste(session.id) }, onDismiss = { viewModel.dismissPaste(session.id) })
            }
            if (showControls) SnippetBar(snippets, enabled = inputEnabled) { snippet ->
                directInput?.flushComposing(); control = false; alt = false
                viewModel.sendSnippet(session.id, snippet)
            }
            if (showControls) TerminalKeyRows(TerminalKeyActions(control, alt, moreKeys,
                toggleControl = { directInput?.flushComposing(); control = !control },
                toggleAlt = { directInput?.flushComposing(); alt = !alt },
                toggleMore = { directInput?.flushComposing(); moreKeys = !moreKeys },
                key = { key, shift -> sendKey(key, false, false, shift) },
                repeat = { key, controlHeld, altHeld ->
                    directInput?.flushComposing()
                    viewModel.send(session.id, terminalKeySequence(key, session.terminal.applicationCursorKeys, controlHeld, altHeld), reportFailure = false)
                    control = false; alt = false
                },
                text = { text, controlKey -> sendText(text, controlKey, false) }), enabled = inputEnabled)
        }
        if (fallback) {
            // The fallback field sits outside the terminal container and follows the app theme.
            AndroidView(
                factory = { inputContext -> PrivateTerminalEditText(inputContext).apply {
                    hint = inputContext.getString(R.string.ssh_terminal_input); contentDescription = hint
                    this.background = null; typeface = inputContext.resources.getFont(R.font.manrope); textSize = 15f
                    val inset = (Spacing.medium.value * inputContext.resources.displayMetrics.density).toInt()
                    setPadding(inset, 0, inset, 0)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                            val value = s?.toString().orEmpty()
                            if (terminalPasteNeedsReview(value) || value.length > TERMINAL_PASTE_MAX_BYTES) {
                                pasteFromField = true; paste = checkTerminalPaste(value)
                                // The dialog decides; until then the field keeps its previous content.
                                post { if (text.toString() != input) { setText(input); setSelection(text.length) } }
                            } else input = value
                        }
                        override fun afterTextChanged(s: Editable?) = Unit
                    })
                } },
                update = { field ->
                    field.isEnabled = inputEnabled
                    field.setTextColor(colors.text.toArgb()); field.setHintTextColor(colors.muted.toArgb())
                    if (field.text.toString() != input) { field.setText(input); field.setSelection(field.text.length) }
                    field.setOnEditorActionListener { _, _, _ -> sendInput(); true }
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested).background(colors.surface2).testTag("ssh_terminal_input"),
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                PrimaryButton(stringResource(R.string.ssh_send_text), small = true, enabled = inputEnabled && input.isNotEmpty(), onClick = sendInput, modifier = Modifier.testTag("ssh_send_text"))
                NeutralButton(stringResource(R.string.ssh_enter), small = true, enabled = inputEnabled, onClick = { sendKey(TerminalKey.ENTER, false, false, false) })
                NeutralButton(stringResource(R.string.ssh_ctrl_c), small = true, enabled = inputEnabled, onClick = { sendText("c", true, false) })
            }
            Hint(stringResource(R.string.ssh_input_hint))
        }
    }
    paste?.let { check -> TerminalPasteDialog(check, session.terminal.bracketedPaste, session.connected,
        onInsert = { input = it.singleLine; fallback = true; paste = null },
        onSendLines = { text, delayMillis ->
            directInput?.flushComposing()
            viewModel.paste(session.id, text, delayMillis)
            if (pasteFromField) input = ""
            paste = null
        }, onDismiss = { paste = null }) }
}

/** Theme colours of the terminal surface; immutable, so unchanged rows skip recomposition and re-layout. */
@Immutable
private data class TerminalTheme(val foreground: Int, val background: Int, val cursor: Color, val cursorText: Color)

/**
 * One terminal row. [TerminalBuffer] returns the same [TerminalRow] instance for an unchanged row, so with
 * strong skipping only changed rows (and the cursor row) are rebuilt; colours come from [TerminalPalette].
 */
@Composable
private fun TerminalLine(row: TerminalRow, cursorColumn: Int, style: TextStyle, theme: TerminalTheme) {
    val text = remember(row, cursorColumn, theme) { terminalLineText(row, cursorColumn, theme) }
    Text(text, style = style, softWrap = false, maxLines = 1)
}

private fun terminalLineText(row: TerminalRow, cursorColumn: Int, theme: TerminalTheme): AnnotatedString = buildAnnotatedString {
    row.runs.forEach { run ->
        val colors = TerminalPalette.resolve(run, theme.foreground, theme.background)
        val decoration = when {
            run.underline && run.strikethrough -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            run.underline -> TextDecoration.Underline
            run.strikethrough -> TextDecoration.LineThrough
            else -> null
        }
        withStyle(SpanStyle(color = Color(colors.foreground), background = Color(colors.background),
            fontWeight = if (run.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (run.italic) FontStyle.Italic else FontStyle.Normal, textDecoration = decoration)) { append(run.text) }
    }
    if (cursorColumn >= 0) {
        val plain = row.text
        val start = row.offsetOf(cursorColumn)
        if (start < plain.length) {
            val end = if (plain[start].isHighSurrogate() && start + 1 < plain.length) start + 2 else start + 1
            addStyle(SpanStyle(color = theme.cursorText, background = theme.cursor), start, end)
        }
    }
}

private fun sshFailureResource(failure: SshFailure?): Int = when (failure) {
    SshFailure.HOST_KEY_CHANGED -> R.string.ssh_error_host_changed
    SshFailure.HOST_KEY_REJECTED -> R.string.ssh_error_host_rejected
    SshFailure.AUTHENTICATION -> R.string.ssh_error_authentication
    SshFailure.ALGORITHMS -> R.string.ssh_error_algorithms
    SshFailure.DNS -> R.string.ssh_error_dns
    SshFailure.TIMEOUT -> R.string.ssh_error_timeout
    SshFailure.CONNECTION -> R.string.ssh_error_connection
    SshFailure.IMPORT_RSA_SMALL -> R.string.ssh_error_import_rsa
    SshFailure.IMPORT_DSA -> R.string.ssh_error_import_dsa
    SshFailure.IMPORT_PASSPHRASE -> R.string.ssh_error_import_phrase
    SshFailure.IMPORT_FORMAT -> R.string.ssh_error_import_format
    SshFailure.SECRET_UNAVAILABLE -> R.string.ssh_error_secret
    SshFailure.STORAGE -> R.string.ssh_storage_failed
    SshFailure.JUMP_CHAIN -> R.string.ssh_error_jump_chain
    else -> R.string.ssh_operation_failed
}
