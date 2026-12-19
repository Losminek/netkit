package cz.netkit.app.backup

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.fragment.app.FragmentActivity
import cz.netkit.app.R
import cz.netkit.app.ssh.*
import cz.netkit.app.ui.*
import cz.netkit.app.ui.about.SubscreenHeader
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.backup.BackupSection

internal val BackupSection.title: Int get() = when (this) {
    BackupSection.SSH -> R.string.backup_ssh
    BackupSection.TELNET -> R.string.backup_telnet
    BackupSection.SERIAL -> R.string.backup_serial
    BackupSection.SNIPPETS -> R.string.backup_snippets
    BackupSection.FORWARDS -> R.string.backup_forwards
    BackupSection.KNOWN_HOSTS -> R.string.backup_known_hosts
    BackupSection.WOL -> R.string.backup_wol
    BackupSection.TOOLS -> R.string.backup_tools
    BackupSection.FAVORITES -> R.string.backup_favorites
    BackupSection.SERVERS -> R.string.backup_servers
    BackupSection.INVENTORY -> R.string.inventory_title
    BackupSection.SETTINGS -> R.string.settings_title
}

@Composable
internal fun BackupScreen(ssh: SshViewModel, canClose: () -> Boolean, onBack: () -> Unit, modifier: Modifier) {
    BackHandler(onBack = onBack)
    val activity = LocalActivity.current as FragmentActivity
    val model = remember(activity) { ViewModelProvider(activity)[BackupViewModel::class.java] }
    DisposableEffect(model) { onDispose { if (!activity.isChangingConfigurations) model.reset() } }
    SshLockHost(ssh.access, modifier) {
        BackupContent(model, ssh.access, canClose, onBack, modifier) {
            activity.finishAndRemoveTask()
            // Explicitly confirmed cold restart: all DataStore owners release the previous generation.
            kotlin.system.exitProcess(0)
        }
    }
}

@Composable
private fun BackupContent(model: BackupViewModel, access: SshAccess, canClose: () -> Boolean, onBack: () -> Unit,
    modifier: Modifier, close: () -> Unit) {
    val state by model.state.collectAsStateWithLifecycle()
    var encrypt by rememberSaveable { mutableStateOf(true) }
    var includeInventory by rememberSaveable(encrypt) { mutableStateOf(encrypt) }
    var password by remember { mutableStateOf("") } // Never save to a Bundle, logs or preferences.
    var warning by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var blocked by remember { mutableStateOf(false) }
    var pickerFailed by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) model.reset() else access.protect { model.write(uri) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) access.protect { model.read(uri) }
    }
    // The picker starts from the composition that is current when the export is ready (revize 51, kolo 1).
    LaunchedEffect(state.pickDocument) {
        if (!state.pickDocument) return@LaunchedEffect
        model.documentPickerShown()
        password = ""
        try { create.launch("netkit-backup-v1.json") } catch (_: android.content.ActivityNotFoundException) {
            model.reset(); pickerFailed = true
        }
    }
    val scroll = rememberLazyListState()
    LaunchedEffect(state.preview, state.needsPassword) { scroll.scrollToItem(0) }
    LazyColumn(modifier.fillMaxSize().testTag("backup_screen"), state = scroll, contentPadding = PaddingValues(Spacing.normal),
        verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
        item { SubscreenHeader(stringResource(R.string.backup_title), "backup_back", onBack) }
        if (state.preview) {
            item {
                if (!state.authenticatedFile) StatusBanner(stringResource(R.string.backup_plain_warning), StatusKind.WARNING)
                Text(stringResource(R.string.backup_preview), Modifier.testTag("backup_preview"))
            }
            for (section in BackupSection.entries) {
                if (section == BackupSection.INVENTORY && model.document?.inventory == null) continue
                val selected = section in state.selected
                val changes = state.plan?.changes?.get(section)
                item(key = section.name) {
                    Column {
                        CheckRow(selected, stringResource(section.title)) { model.select(section, it) }
                        changes?.let { Text(stringResource(R.string.backup_changes, it.added, it.changed, it.skipped)) }
                        if (section == BackupSection.KNOWN_HOSTS) Text(stringResource(R.string.backup_trust_note))
                        if (selected && section == BackupSection.WOL) Text(stringResource(R.string.backup_wol_note))
                    }
                }
                if (!selected) continue
                // Each record is lazy, including large known_hosts and snippet lists.
                when (section) {
                    BackupSection.KNOWN_HOSTS -> model.document?.knownHosts?.let { rows -> items(rows.size) { i ->
                        Text("${rows[i].endpoint}  ${rows[i].fingerprint}")
                    } }
                    BackupSection.SSH -> model.importedProfiles?.profiles?.let { rows -> items(rows.size) { i ->
                        val row = rows[i]
                        Column {
                            Text("${row.alias} · ${row.username}@${row.host}:${row.port}  ${row.startupCommand}")
                            // Revize 51, kolo 2: keys are local, a restored key profile must get its key again.
                            if (row.alias in state.plan?.keyless.orEmpty())
                                Text(stringResource(R.string.backup_key_missing), color = NetKitTheme.colors.warn)
                        }
                    } }
                    BackupSection.SNIPPETS -> model.importedProfiles?.snippets?.let { rows -> items(rows.size) { i ->
                        Text("${rows[i].name} · ${rows[i].text}")
                    } }
                    BackupSection.TELNET, BackupSection.SERIAL -> {
                        val kind = if (section == BackupSection.SERIAL) cz.netkit.shared.ssh.ConsoleKind.SERIAL else cz.netkit.shared.ssh.ConsoleKind.TELNET
                        val rows = model.document?.consoles.orEmpty().filter { it.kind == kind }
                        items(rows.size) { i -> val row = rows[i]
                            Text(if (kind == cz.netkit.shared.ssh.ConsoleKind.SERIAL) "${row.name} · ${row.serial.baud}" else "${row.name} · ${row.host}:${row.port}")
                        }
                    }
                    BackupSection.WOL -> model.importedDevices.let { rows -> items(rows.size) { i ->
                        Text("${rows[i].name} · ${rows[i].mac}")
                    } }
                    BackupSection.FAVORITES -> model.document?.favorites?.let { rows -> items(rows.size) { i ->
                        Text(listOf(rows[i].label, rows[i].value).filter(String::isNotBlank).joinToString(" · "))
                    } }
                    BackupSection.SERVERS -> model.document?.servers?.let { servers -> item {
                        servers.libreSpeed?.let { Text(it) }
                        if (servers.iperfHost.isNotEmpty()) Text("iperf3 · ${servers.iperfHost} · ${servers.iperfPort}")
                    } }
                    BackupSection.FORWARDS -> model.document?.forwards?.filter { it.local.isNotEmpty() || it.dynamicPort != null }?.let { rows ->
                        items(rows.size) { i -> Column {
                            val row = rows[i]
                            for (rule in row.local) Text("${row.profile} · ${rule.localPort} → ${rule.target}")
                            row.dynamicPort?.let { Text("${row.profile} · SOCKS5 · $it") }
                        } }
                    }
                    BackupSection.INVENTORY -> model.document?.inventory?.let { networks -> items(networks.size) { i ->
                        Text(stringResource(R.string.inventory_count, networks[i].label, networks[i].devices.size))
                    } }
                    BackupSection.TOOLS, BackupSection.SETTINGS -> Unit
                }
            }
            item { PrimaryButton(stringResource(R.string.backup_restore), { confirm = true },
                Modifier.testTag("backup_apply"), enabled = !state.busy && state.plan != null && state.selected.isNotEmpty()) }
        } else {
            if (!state.needsPassword) item {
                Text(stringResource(R.string.backup_contents))
                CheckRow(encrypt, stringResource(R.string.backup_encrypt)) { if (!it) warning = true else encrypt = true }
                CheckRow(includeInventory, stringResource(R.string.inventory_title)) { includeInventory = it }
                if (!encrypt) StatusBanner(stringResource(R.string.backup_plain_warning), StatusKind.WARNING)
            }
            if (encrypt || state.needsPassword) item {
                OutlinedTextField(password, { if (it.length <= 1024) password = it }, singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("backup_password"),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.backup_password)) })
            }
            if (state.needsPassword) item {
                PrimaryButton(stringResource(R.string.backup_unlock), {
                    model.unlock(password.toCharArray()); password = ""
                }, enabled = !state.busy && password.isNotEmpty())
            } else item {
                PrimaryButton(stringResource(R.string.backup_export), { access.protect {
                    model.prepare(if (encrypt) password.toCharArray() else null, includeInventory)
                } }, Modifier.testTag("backup_export"), enabled = !state.busy && (!encrypt || password.isNotEmpty()))
                NeutralButton(stringResource(R.string.backup_open), {
                    password = ""
                    try { open.launch(arrayOf("application/json", "application/octet-stream", "text/*")) }
                    catch (_: android.content.ActivityNotFoundException) { pickerFailed = true }
                }, Modifier.testTag("backup_open"), enabled = !state.busy)
            }
        }
        if (state.preview || state.needsPassword) item {
            NeutralButton(stringResource(R.string.settings_cancel), { model.reset(); password = "" }, enabled = !state.busy)
        }
        state.message?.let { item { StatusBanner(stringResource(it), if (it == R.string.backup_exported) StatusKind.INFO else StatusKind.ERROR) } }
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (blocked || pickerFailed) item { StatusBanner(stringResource(if (blocked) R.string.backup_blocked else R.string.backup_failed), StatusKind.WARNING) }
    }
    if (warning || confirm) NetKitDialog(onDismiss = { warning = false; confirm = false },
        title = stringResource(if (warning) R.string.backup_plain_title else R.string.backup_restore),
        text = { Text(stringResource(if (warning) R.string.backup_plain_warning else R.string.backup_restart_note), style = NetKitType.body) },
        confirm = { PrimaryButton(stringResource(if (warning) R.string.backup_plain_button else R.string.backup_restart), {
            if (warning) { encrypt = false; password = ""; warning = false } else {
                confirm = false
                access.protect { if (canClose()) model.apply(close) else blocked = true }
            }
        }, Modifier.testTag("backup_confirm"), small = true) },
        dismiss = { NeutralButton(stringResource(R.string.settings_cancel), { warning = false; confirm = false }, small = true) })
}
