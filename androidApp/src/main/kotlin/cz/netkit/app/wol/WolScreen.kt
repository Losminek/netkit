package cz.netkit.app.wol

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import android.widget.Toast
import androidx.compose.ui.platform.LocalContext
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.nav.AppRecordKind
import cz.netkit.shared.wol.wolDeviceKey
import cz.netkit.shared.wol.uniqueWolDevicesByKey
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.State
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.ui.wolHaptic
import cz.netkit.app.ui.HapticOnChange
import cz.netkit.app.ui.EmptyState
import cz.netkit.app.ui.Eyebrow
import cz.netkit.app.ui.InfoNote
import cz.netkit.app.ui.ItemAction
import cz.netkit.app.ui.ItemActionsMenu
import cz.netkit.app.ui.NetKitDialog
import cz.netkit.app.ui.itemActions
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.ScreenHeader
import cz.netkit.app.ui.SettingsHeaderButton
import cz.netkit.app.ui.SettingsMenuItem
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.motion.MotionToken
import cz.netkit.app.ui.motion.SPIN_MS
import cz.netkit.app.ui.motion.animateListItem
import cz.netkit.app.ui.motion.rememberLoopingAllowed
import cz.netkit.app.ui.motion.rememberNetKitTween
import cz.netkit.app.ui.theme.NetKitFonts
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.ui.tone
import cz.netkit.shared.wol.DeviceField
import cz.netkit.shared.wol.SendFailure
import cz.netkit.shared.wol.StoreFailure
import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WakeProbeStatus
import cz.netkit.shared.wol.WolController
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolDeviceDraft
import cz.netkit.shared.wol.WolMessage
import cz.netkit.shared.wol.WolSendOutcome

/**
 * JSON export of NetKit plus the CSV export of the Wake On Lan app. Providers label CSV
 * inconsistently (some as octet-stream), so any file can be picked; the content decides the format.
 */
private val WOL_IMPORT_MIME_TYPES = arrayOf("application/json", "text/plain", "text/csv", "text/comma-separated-values",
    "application/csv", "application/vnd.ms-excel", "application/octet-stream", "*/*")

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun WolScreen(viewModel: WolViewModel, modifier: Modifier = Modifier, highlightId: String? = null) {
    val controller = viewModel.controller
    val state by controller.state.collectAsStateWithLifecycle()
    val transferBusy by viewModel.transferBusy.collectAsStateWithLifecycle()
    val transferMessage by viewModel.transferMessage.collectAsStateWithLifecycle()
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var exportConfirm by rememberSaveable { mutableStateOf<WolExportFormat?>(null) }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(viewModel::importFrom) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { viewModel.exportTo(it, WolExportFormat.JSON) } }
    val exportCsvLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri?.let { viewModel.exportTo(it, WolExportFormat.WEBB_CSV) } }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    val draft = state.draft
    val message = state.message
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = LocalFocusManager.current
    val imeVisible = WindowInsets.isImeVisible
    val colors = NetKitTheme.colors
    val requestDiscard: () -> Unit = {
        if (!state.saving) {
            if (viewModel.hasDraftChanges()) confirmDiscard = true else controller.cancelDraft()
        }
    }
    BackHandler(enabled = draft != null) {
        if (imeVisible) { keyboard?.hide(); focus.clearFocus() } else requestDiscard()
    }
    if (draft != null) {
        WolForm(draft, state.errors, state.saving, message, controller, requestDiscard, modifier)
    } else {
        // Same condition as the former add button and "Manage devices" menu button.
        val manageEnabled = !state.saving && !transferBusy && state.sendingDeviceId == null
        val showManage = !state.loading && !state.loadFailed
        // The header stays outside the list: `wol_add` is always visible, so the instrumentation
        // recognises the list screen at any scroll position.
        Column(modifier) {
            val addLabel = stringResource(R.string.add_device)
            Box(Modifier.padding(start = Spacing.normal, end = Spacing.normal, top = Spacing.normal)) {
                ScreenHeader(stringResource(R.string.wol_title), stringResource(R.string.wol_authorized), trailing = if (!showManage) ({ SettingsHeaderButton() }) else ({
                    NeutralButton(stringResource(R.string.wol_add_compact), onClick = viewModel::add, enabled = manageEnabled, small = true,
                        icon = NetKitIcons.Plus, modifier = Modifier.testTag("wol_add").semantics { contentDescription = addLabel })
                    Box {
                        IconButton(onClick = { menuOpen = true }, enabled = manageEnabled) {
                            Icon(NetKitIcons.More, stringResource(R.string.wol_actions), tint = colors.muted)
                        }
                        WolMenu(expanded = menuOpen, onDismiss = { menuOpen = false }) {
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.wol_sort_name)) }, onClick = { menuOpen = false; controller.sortByName() })
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.wol_import)) }, onClick = {
                                menuOpen = false; viewModel.clearTransferMessage()
                                try { importLauncher.launch(WOL_IMPORT_MIME_TYPES) }
                                catch (_: ActivityNotFoundException) { viewModel.documentUnavailable() }
                            })
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.wol_export)) }, onClick = {
                                menuOpen = false; viewModel.clearTransferMessage(); exportConfirm = WolExportFormat.JSON
                            })
                            DropdownMenuItem(text = { MenuText(stringResource(R.string.wol_export_csv)) }, onClick = {
                                menuOpen = false; viewModel.clearTransferMessage(); exportConfirm = WolExportFormat.WEBB_CSV
                            })
                            SettingsMenuItem { menuOpen = false }
                        }
                    }
                }))
            }
            val listState = rememberLazyListState()
            // Pinned shortcut or widget (zadání 36 §2.1): scroll to the device; waking still needs a tap.
            LaunchedEffect(highlightId, state.loading, state.devices.size) {
                val index = state.devices.indexOfFirst { it.id == highlightId }
                if (index < 0 || state.loading || state.loadFailed) return@LaunchedEffect
                val before = listOf(transferMessage != null, transferBusy, message == WolMessage.SAVE_FAILED, state.archivePath != null)
                listState.animateScrollToItem(index + before.count { it })
            }
            val context = LocalContext.current
            val uniqueKeys = remember(state.devices) { uniqueWolDevicesByKey(state.devices).keys }
            fun canPin(device: WolDevice) = wolDeviceKey(device) in uniqueKeys &&
                AppShortcuts.canPin(context, AppRecordKind.WOL_DEVICE, wolDeviceKey(device))
            fun pin(device: WolDevice) {
                if (!AppShortcuts.requestPin(context, AppTarget.WolDevice(wolDeviceKey(device)), device.name))
                    Toast.makeText(context, R.string.shortcut_pin_failed, Toast.LENGTH_SHORT).show()
            }
            LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(Spacing.normal), verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
                transferMessage?.let { transfer -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        StatusBanner(stringResource(when (transfer) {
                            WolTransferMessage.IMPORT_FAILED -> R.string.wol_import_failed
                            WolTransferMessage.IMPORT_SIZE -> R.string.wol_import_size
                            WolTransferMessage.IMPORT_UTF8 -> R.string.wol_import_utf8
                            WolTransferMessage.IMPORT_FORMAT -> R.string.wol_import_format
                            WolTransferMessage.IMPORT_SCHEMA -> R.string.wol_import_schema
                            WolTransferMessage.IMPORT_UNKNOWN_FIELD -> R.string.wol_import_unknown_field
                            WolTransferMessage.IMPORT_DUPLICATE_ID -> R.string.wol_import_duplicate_id
                            WolTransferMessage.IMPORT_INVALID_DEVICE -> R.string.wol_import_invalid_device
                            WolTransferMessage.EXPORT_FAILED -> R.string.wol_export_failed
                            WolTransferMessage.EXPORTED -> R.string.wol_export_done
                            WolTransferMessage.IMPORT_BLOCKED -> R.string.wol_import_blocked
                            WolTransferMessage.CANCELLED -> R.string.wol_transfer_cancelled
                            WolTransferMessage.DOCUMENT_UNAVAILABLE -> R.string.wol_document_unavailable
                        }), if (transfer in listOf(WolTransferMessage.EXPORTED, WolTransferMessage.CANCELLED)) StatusKind.INFO else StatusKind.ERROR)
                        NeutralButton(stringResource(R.string.wol_dismiss_message), onClick = viewModel::clearTransferMessage, small = true)
                    }
                } }
                if (transferBusy) item {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                        CircularProgressIndicator(Modifier.size(24.dp), color = colors.accent, trackColor = colors.surface3, strokeWidth = 2.dp)
                        NeutralButton(stringResource(R.string.wol_cancel_transfer), onClick = viewModel::cancelTransfer, small = true)
                    }
                }
                if (state.loading) item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = colors.accent) }
                }
                if (message == WolMessage.SAVE_FAILED) item { StatusMessage(message) }
                state.archivePath?.let { path -> item {
                    Text(stringResource(R.string.recovery_archive, path), modifier = Modifier.testTag("recovery_archive"),
                        style = NetKitType.label, color = colors.muted)
                } }
                if (state.loadFailed) {
                    item {
                        Box(Modifier.testTag("wol_load_error")) {
                            StatusBanner(stringResource(when (state.loadFailure) {
                                StoreFailure.CORRUPT -> R.string.load_corrupt
                                StoreFailure.UNSUPPORTED_SCHEMA -> R.string.load_unsupported
                                else -> R.string.load_io
                            }), StatusKind.ERROR)
                        }
                    }
                    if (state.recovering) item { CircularProgressIndicator(color = colors.accent) }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            PrimaryButton(stringResource(R.string.retry), onClick = controller::retryLoad, enabled = !state.recovering,
                                small = true, modifier = Modifier.testTag("wol_retry"))
                            if (state.loadFailure == StoreFailure.CORRUPT || state.loadFailure == StoreFailure.UNSUPPORTED_SCHEMA)
                                NeutralButton(stringResource(R.string.recover_action), onClick = controller::requestRecovery,
                                    enabled = !state.recovering, small = true, modifier = Modifier.testTag("wol_recover"))
                        }
                    }
                }
                if (!state.loading && !state.loadFailed) {
                    if (state.devices.isEmpty()) item {
                        Panel {
                            EmptyState(stringResource(R.string.no_devices), NetKitIcons.Power) {
                                PrimaryButton(addLabel, onClick = viewModel::add, enabled = manageEnabled, icon = NetKitIcons.Plus)
                            }
                        }
                    }
                    items(state.devices, key = { it.id }) { device ->
                        DeviceCard(device, state.devices, highlighted = device.id == highlightId,
                            onPin = if (canPin(device)) ({ pin(device) }) else null, sending = state.sendingDeviceId == device.id, probing = state.probingDeviceId == device.id,
                            probe = state.probes[device.id], outcome = state.outcomes[device.id], manageEnabled = manageEnabled,
                            wakeEnabled = state.sendingDeviceId == null && state.probingDeviceId != device.id && !state.saving && !transferBusy,
                            onWake = { controller.wake(device.id) }, onCancel = controller::cancelWake,
                            onEdit = { viewModel.edit(device.id) }, onDelete = { deletingId = device.id },
                            onMove = { controller.move(device.id, it) }, modifier = animateListItem())
                    }
                    item { InfoNote(stringResource(R.string.wol_network_note), stringResource(R.string.wol_vpn_notice)) }
                }
            }
        }
    }
    exportConfirm?.let { format ->
        val csv = format == WolExportFormat.WEBB_CSV
        NetKitDialog(onDismiss = { exportConfirm = null },
            title = stringResource(if (csv) R.string.wol_export_csv else R.string.wol_export),
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource(R.string.wol_export_warning), style = NetKitType.body)
                    if (csv) Text(stringResource(R.string.wol_export_csv_note), style = NetKitType.body, color = colors.muted)
                }
            },
            confirm = { PrimaryButton(stringResource(R.string.wol_export_confirm), small = true, onClick = {
                exportConfirm = null
                try { if (csv) exportCsvLauncher.launch("wol-netkit.csv") else exportLauncher.launch("netkit-wol.json") }
                catch (_: ActivityNotFoundException) { viewModel.documentUnavailable() }
            }) },
            dismiss = { NeutralButton(stringResource(R.string.cancel), small = true, onClick = { exportConfirm = null }) })
    }
    state.pendingImport?.let { incoming ->
        val existing = state.devices.map { it.id }.toSet()
        val overwritten = incoming.count { it.id in existing }
        NetKitDialog(onDismiss = controller::cancelImport, title = stringResource(R.string.wol_import_title),
            text = { LazyColumn(Modifier.heightIn(max = 360.dp), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(stringResource(R.string.wol_import_preview, incoming.size - overwritten, overwritten),
                            style = NetKitType.body, color = colors.text)
                        val vpnCount = incoming.count { it.allowVpn }
                        if (vpnCount > 0) {
                            Text(stringResource(R.string.wol_import_vpn_count, vpnCount), style = NetKitType.body, color = colors.text)
                        }
                        val duplicates = cz.netkit.shared.wol.duplicateMacCount(state.devices.filterNot { old -> incoming.any { it.id == old.id } } + incoming)
                        if (duplicates > 0) StatusBanner(pluralStringResource(R.plurals.wol_import_duplicate_mac, duplicates, duplicates), StatusKind.WARNING)
                        // CSV from Wake On Lan (Mike Webb): rejected rows and dropped SecureOn passwords are disclosed, never silent.
                        if (state.skippedCount > 0) StatusBanner(stringResource(R.string.wol_import_skipped, state.skippedCount), StatusKind.WARNING)
                        if (state.secureOnDropped > 0) StatusBanner(stringResource(R.string.wol_import_secure_on_dropped, state.secureOnDropped), StatusKind.WARNING)
                    }
                }
                items(incoming, key = { it.id }) { device ->
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
                        HorizontalDivider(Modifier.padding(bottom = Spacing.small), thickness = 1.dp, color = colors.divider)
                        Text(device.name, style = NetKitType.panelTitle, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        val old = state.devices.find { it.id == device.id }
                        Text(stringResource(if (old == null) R.string.wol_import_add_item else R.string.wol_import_replace_item, old?.name ?: device.name),
                            style = NetKitType.label, color = colors.muted)
                        Text(deviceAddressLine(device), style = NetKitType.label, color = colors.muted)
                        val customTarget = device.customTarget?.takeIf { device.targetMode == TargetMode.CUSTOM }
                        customTarget?.let { target ->
                            if (!cz.netkit.shared.wol.isPrivateWolImportTarget(target)) StatusBanner(stringResource(R.string.wol_import_target_warning), StatusKind.WARNING)
                        }
                        if (device.probeEnabled) device.probeHost?.let { host ->
                            Text(stringResource(R.string.saved_probe, host, device.probePort?.toString().orEmpty()),
                                style = NetKitType.addressFor(NetKitType.label), color = colors.muted)
                            if (!cz.netkit.shared.wol.isPrivateWolImportTarget(host)) StatusBanner(stringResource(R.string.wol_import_target_warning), StatusKind.WARNING)
                        }
                    }
                }
            } },
            confirm = { PrimaryButton(stringResource(R.string.wol_import_confirm), small = true, onClick = controller::confirmImport,
                enabled = !state.saving && !transferBusy && state.sendingDeviceId == null) },
            dismiss = { NeutralButton(stringResource(R.string.cancel), small = true, onClick = controller::cancelImport) })
    }
    if (state.recoveryConfirmationPending) {
        NetKitDialog(
            onDismiss = controller::cancelRecovery,
            title = stringResource(R.string.recover_title),
            text = { Text(stringResource(R.string.recover_question), style = NetKitType.body) },
            confirm = { PrimaryButton(stringResource(R.string.recover_action), small = true, onClick = controller::confirmRecovery,
                modifier = Modifier.testTag("recovery_confirm")) },
            dismiss = { NeutralButton(stringResource(R.string.cancel), small = true, onClick = controller::cancelRecovery,
                modifier = Modifier.testTag("recovery_cancel")) },
        )
    }
    if (confirmDiscard && draft != null) {
        NetKitDialog(
            onDismiss = { confirmDiscard = false },
            title = stringResource(R.string.discard_title),
            text = { Text(stringResource(R.string.discard_question), style = NetKitType.body) },
            confirm = { PrimaryButton(stringResource(R.string.discard), small = true, onClick = { confirmDiscard = false; controller.cancelDraft() },
                modifier = Modifier.testTag("draft_discard_confirm")) },
            dismiss = { NeutralButton(stringResource(R.string.keep_editing), small = true, onClick = { confirmDiscard = false },
                modifier = Modifier.testTag("draft_discard_cancel")) },
        )
    }
    deletingId?.let { id ->
        NetKitDialog(
            onDismiss = { deletingId = null },
            title = stringResource(R.string.delete_title),
            text = { Text(stringResource(R.string.delete_question), style = NetKitType.body) },
            confirm = { PrimaryButton(stringResource(R.string.delete), small = true, onClick = { controller.delete(id); deletingId = null },
                modifier = Modifier.testTag("device_delete_confirm")) },
            dismiss = { NeutralButton(stringResource(R.string.cancel), small = true, onClick = { deletingId = null },
                modifier = Modifier.testTag("device_delete_cancel")) },
        )
    }
}

/**
 * Device card (prototype `vWol`, vlna 6 V2): avatar | name, MAC and target in mono, state tag | the
 * round wake button and ⋮. Edit, pin, move up / down and the separated delete live in the ⋮ menu, which
 * a long press on the card text opens too; TalkBack gets them as custom actions. Tags: `wol_send_<id>`,
 * `wol_more_<id>` and on the menu items `wol_edit_<id>`, `wol_pin_<id>`, `wol_up_<id>`, `wol_down_<id>`,
 * `device_delete_<id>` (the instrumentation opens ⋮ first).
 */
@Composable
private fun DeviceCard(
    device: WolDevice, devices: List<WolDevice>, highlighted: Boolean, onPin: (() -> Unit)?, sending: Boolean, probing: Boolean, probe: WakeProbeStatus?, outcome: WolSendOutcome?,
    manageEnabled: Boolean, wakeEnabled: Boolean, onWake: () -> Unit, onCancel: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
    onMove: (Int) -> Unit, modifier: Modifier = Modifier,
) {
    val colors = NetKitTheme.colors
    val state = wolState(sending, probing, probe, outcome, device.probePort)
    // Vlna 6 (V8): the answer of the woken device (or a failed send) is felt, not only shown.
    HapticOnChange(outcome?.timestamp to probe, wolHaptic(outcome, probe))
    var menu by remember { mutableStateOf(false) }
    val actions = buildList {
        add(ItemAction(stringResource(R.string.edit), NetKitIcons.Edit, onEdit, enabled = manageEnabled, testTag = "wol_edit_${device.id}",
            description = stringResource(R.string.wol_edit_device, device.name)))
        if (onPin != null) add(ItemAction(stringResource(R.string.shortcut_pin), NetKitIcons.Pin, onPin, testTag = "wol_pin_${device.id}"))
        add(ItemAction(stringResource(R.string.wol_move_up), NetKitIcons.ArrowUp, { onMove(-1) },
            enabled = manageEnabled && devices.first().id != device.id, testTag = "wol_up_${device.id}",
            description = stringResource(R.string.wol_move_device_up, device.name)))
        add(ItemAction(stringResource(R.string.wol_move_down), NetKitIcons.ArrowDown, { onMove(1) },
            enabled = manageEnabled && devices.last().id != device.id, testTag = "wol_down_${device.id}",
            description = stringResource(R.string.wol_move_device_down, device.name)))
        add(ItemAction(stringResource(R.string.delete), NetKitIcons.Delete, onDelete, enabled = manageEnabled, destructive = true,
            testTag = "device_delete_${device.id}", description = stringResource(R.string.wol_delete_device, device.name)))
    }
    Panel(modifier.testTag("wol_device_${device.id}")
        .then(if (highlighted) Modifier.border(2.dp, colors.accent, NetKitShape.card) else Modifier)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Row(Modifier.weight(1f).semantics(mergeDescendants = true) {}
                .itemActions(actions, stringResource(R.string.item_more_actions)) { menu = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Box(Modifier.size(44.dp).clip(NetKitShape.nested).background(colors.surface2), contentAlignment = Alignment.Center) {
                    Icon(NetKitIcons.Device, null, Modifier.size(22.dp), tint = colors.accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(device.name, style = DeviceName, color = colors.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(deviceAddressLine(device), style = NetKitType.label, color = colors.muted)
                    device.note?.let { Text(it, style = NetKitType.label, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    StateTag(state, Modifier.padding(top = Spacing.small),
                        textModifier = if (outcome != null) Modifier.testTag("wol_status_${device.id}") else Modifier)
                }
            }
            WakeButton(busy = sending || probing, done = state.done, enabled = wakeEnabled, onClick = onWake,
                label = stringResource(R.string.wake) + " " + device.name, modifier = Modifier.testTag("wol_send_${device.id}"))
            ItemActionsMenu(actions, menu, { menu = it }, stringResource(R.string.shortcut_more_actions, device.name), "wol_more_${device.id}")
        }
        state.detail?.let { Text(stringResource(it), style = NetKitType.label, color = if (state.tone == Tone.ERR) colors.err else colors.muted) }
        if (sending || probing) NeutralButton(stringResource(if (probing) R.string.wol_cancel_probe else R.string.cancel_sending), onClick = onCancel,
            small = true, modifier = Modifier.testTag("wol_cancel_${device.id}"))
    }
}

private val DeviceName = NetKitType.panelTitle.copy(fontSize = 16.sp, lineHeight = 22.sp)

/** "B4:2E:99:…:7C · broadcast Wi-Fi · UDP 9" with MAC, address targets and the port in mono. */
@Composable
private fun deviceAddressLine(device: WolDevice) = buildAnnotatedString {
    val mono = SpanStyle(fontFamily = NetKitFonts.mono, fontSize = 0.92.em, fontWeight = FontWeight.Medium, letterSpacing = (-0.01).em)
    withStyle(mono) { append(device.mac) }
    append(" · ")
    when (device.targetMode) {
        TargetMode.CUSTOM -> withStyle(mono) { append(device.customTarget.orEmpty()) }
        TargetMode.LIMITED_BROADCAST -> withStyle(mono) { append(stringResource(R.string.wol_target_short_limited)) }
        TargetMode.AUTO_BROADCAST -> append(stringResource(R.string.wol_target_short_auto))
    }
    append(" · ")
    append(stringResource(R.string.wol_port_short, device.port))
}

/** Card state: text and tone of the tag, whether the wake button is filled, optional detail line. */
private data class WolCardState(val text: String, val tone: Tone, val done: Boolean = false, val detail: Int? = null)

/**
 * Card state from the controller: an active send or check wins, then the last outcome combined
 * with the probe result ("odesláno · odpovídá na 22"). Every post-send text starts with
 * `R.string.sent`, which the instrumentation looks for in `wol_status_<id>`.
 */
@Composable
private fun wolState(sending: Boolean, probing: Boolean, probe: WakeProbeStatus?, outcome: WolSendOutcome?, probePort: Int?): WolCardState {
    val waiting = probing || probe == WakeProbeStatus.WAITING
    if (sending) return WolCardState(stringResource(R.string.wol_chip_sending), Tone.INFO)
    if (outcome == null) return WolCardState(stringResource(if (waiting) R.string.wol_chip_checking else R.string.wol_state_idle),
        if (waiting) Tone.INFO else Tone.NEUTRAL)
    if (!outcome.sent) return when (outcome.reason) {
        SendFailure.CANCELLED -> WolCardState(stringResource(R.string.wol_chip_cancelled), Tone.NEUTRAL, detail = R.string.send_cancelled)
        else -> WolCardState(stringResource(R.string.wol_state_failed), Tone.ERR, detail = sendFailure(outcome.reason))
    }
    val sent = stringResource(if (outcome.viaVpn) R.string.wol_sent_vpn else R.string.wol_sent_wifi)
    val (suffix, tone) = if (waiting) stringResource(R.string.wol_chip_checking) to Tone.INFO else when (probe) {
        null -> stringResource(R.string.wol_state_unverified) to Tone.ACCENT
        WakeProbeStatus.RESPONDS -> (if (probePort != null) stringResource(R.string.wol_state_responds_port, probePort)
            else stringResource(R.string.wol_state_responds_ping)) to Tone.OK
        WakeProbeStatus.ALREADY_RESPONDED -> stringResource(R.string.wol_chip_already) to Tone.INFO
        WakeProbeStatus.NO_RESPONSE -> stringResource(R.string.wol_chip_no_response) to Tone.WARN
        WakeProbeStatus.UNAVAILABLE -> stringResource(R.string.wol_chip_unavailable) to Tone.NEUTRAL
        WakeProbeStatus.CANCELLED -> stringResource(R.string.wol_state_probe_cancelled) to Tone.NEUTRAL
        WakeProbeStatus.WAITING -> stringResource(R.string.wol_chip_checking) to Tone.INFO
    }
    return WolCardState("$sent · $suffix", tone, done = !waiting && (probe == null || probe == WakeProbeStatus.RESPONDS))
}

private fun sendFailure(reason: SendFailure?) = when (reason) {
    null -> R.string.sent
    SendFailure.DNS -> R.string.send_dns
    SendFailure.TIMEOUT -> R.string.send_timeout
    SendFailure.NETWORK_LOST -> R.string.send_network_lost
    SendFailure.IO -> R.string.send_io
    SendFailure.CANCELLED -> R.string.send_cancelled
    SendFailure.NO_VPN -> R.string.wol_no_vpn
    SendFailure.NO_VPN_ROUTE -> R.string.wol_no_vpn_route
    SendFailure.NO_WIFI -> R.string.no_wifi
    SendFailure.NO_BROADCAST -> R.string.no_broadcast
    SendFailure.SECURE_ON_UNAVAILABLE -> R.string.wol_secureon_unavailable
}

/**
 * State tag in the look of `Tag` (radius 8, padding 4 × 9, `tag` style, 6 dp dot), but the text
 * may wrap: "odesláno · odpovídal už předtím" must not be cut at 360 dp and font scale 1.3.
 * [textModifier] lands on the text node so its accessibility text is the tag text.
 */
@Composable
private fun StateTag(state: WolCardState, modifier: Modifier = Modifier, textModifier: Modifier = Modifier) {
    val target = NetKitTheme.colors.tone(state.tone)
    val fg by animateColorAsState(target.foreground, rememberNetKitTween(MotionToken.FAST), label = "wol-tag-fg")
    val fill by animateColorAsState(target.fill, rememberNetKitTween(MotionToken.FAST), label = "wol-tag-fill")
    Row(modifier.clip(NetKitShape.tag).background(fill).padding(horizontal = 9.dp, vertical = Spacing.tiny),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (state.tone != Tone.NEUTRAL) Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
        Text(state.text, textModifier, style = NetKitType.tag, color = fg)
    }
}

/**
 * Round wake button (design.md §5): 52 dp, `accentSoft`/`accent`; while sending or checking a
 * ring spins around it (`spin` token, static when motion is reduced), after success it is filled
 * `accent`. Cancelling stays a separate button, so a second tap never cancels by accident.
 */
@Composable
private fun WakeButton(busy: Boolean, done: Boolean, enabled: Boolean, onClick: () -> Unit, label: String, modifier: Modifier) {
    val colors = NetKitTheme.colors
    val filled = done && !busy
    val container by animateColorAsState(when { filled -> colors.accent; enabled || busy -> colors.accentSoft; else -> colors.surface2 },
        rememberNetKitTween(MotionToken.FAST), label = "wake-fill")
    val tint by animateColorAsState(when { filled -> colors.accentInk; enabled || busy -> colors.accent; else -> colors.dim },
        rememberNetKitTween(MotionToken.FAST), label = "wake-tint")
    Box(Modifier.size(60.dp), contentAlignment = Alignment.Center) {
        if (busy) SpinRing(colors.accent)
        Box(modifier.minimumInteractiveComponentSize().size(52.dp).clip(CircleShape).background(container)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = label },
            contentAlignment = Alignment.Center) {
            Icon(NetKitIcons.Power, null, Modifier.size(24.dp), tint = tint)
        }
    }
}

@Composable
private fun SpinRing(color: Color) {
    val angle: State<Float>? = if (rememberLoopingAllowed()) {
        val transition = rememberInfiniteTransition(label = "wake-spin")
        transition.animateFloat(0f, 360f, infiniteRepeatable(tween(SPIN_MS, easing = LinearEasing), RepeatMode.Restart), label = "wake-angle")
    } else null
    // The angle is read in the layer block (draw phase), so the spin does not recompose every frame.
    Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = angle?.value ?: 0f }) {
        val stroke = 2.dp.toPx()
        drawArc(color, startAngle = -90f, sweepAngle = 90f, useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
            size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
            style = Stroke(stroke, cap = StrokeCap.Round))
    }
}

@Composable
private fun MenuText(text: String) {
    Text(text, style = NetKitType.body, color = NetKitTheme.colors.text)
}

@Composable
private fun WolMenu(expanded: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss, shape = NetKitShape.nested,
        containerColor = NetKitTheme.colors.surface2, tonalElevation = 0.dp,
        modifier = Modifier.semantics { testTagsAsResourceId = BuildConfig.DEBUG }, content = content)
}

@Composable
private fun WolForm(
    draft: WolDeviceDraft, errors: Set<DeviceField>, saving: Boolean, message: WolMessage?,
    controller: WolController, requestDiscard: () -> Unit, modifier: Modifier,
) {
    val colors = NetKitTheme.colors
    LazyColumn(modifier.imePadding().testTag("device_form"), contentPadding = PaddingValues(Spacing.normal), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        item { FormHeader(stringResource(if (draft.id == null) R.string.add_device else R.string.edit_device), onBack = requestDiscard, enabled = !saving) }
        if (message == WolMessage.SAVE_FAILED) item { StatusMessage(message) }
        item { FormSection(R.string.wol_section_device) }
        item { DeviceTextField(draft.name, { controller.updateDraft(draft.copy(name = it)) }, R.string.device_name, "device_name", DeviceField.NAME in errors, saving) }
        item { DeviceTextField(draft.mac, { controller.updateDraft(draft.copy(mac = it)) }, R.string.device_mac, "device_mac", DeviceField.MAC in errors, saving) }
        item { FormSection(R.string.target_mode) }
        items(TargetMode.entries) { mode ->
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested).testTag("target_mode_${modeTag(mode)}")
                    .selectable(selected = draft.targetMode == mode, enabled = !saving,
                        role = Role.RadioButton, onClick = { controller.updateDraft(draft.copy(targetMode = mode, allowVpn = mode == TargetMode.CUSTOM && draft.allowVpn)) })
                    .padding(horizontal = Spacing.tiny),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                RadioButton(selected = draft.targetMode == mode, onClick = null, enabled = !saving,
                    colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.muted,
                        disabledSelectedColor = colors.dim, disabledUnselectedColor = colors.dim))
                Text(stringResource(targetLabel(mode)), Modifier.weight(1f), style = NetKitType.body, color = colors.text)
            }
        }
        if (draft.targetMode == TargetMode.CUSTOM) item {
            DeviceTextField(draft.customTarget, { controller.updateDraft(draft.copy(customTarget = it)) }, R.string.custom_target, "custom_target", DeviceField.CUSTOM_TARGET in errors, saving)
        }
        if (draft.targetMode == TargetMode.CUSTOM) item {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = draft.allowVpn, enabled = !saving,
                role = Role.Checkbox, onValueChange = { controller.updateDraft(draft.copy(allowVpn = it)) }),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Checkbox(checked = draft.allowVpn, onCheckedChange = null, enabled = !saving)
                Text(stringResource(R.string.wol_allow_vpn), style = NetKitType.body, color = colors.text)
            }
            Text(stringResource(R.string.wol_allow_vpn_hint), style = NetKitType.label, color = colors.muted)
        }
        item { DeviceTextField(draft.port, { controller.updateDraft(draft.copy(port = it)) }, R.string.device_port, "device_port", DeviceField.PORT in errors, saving, KeyboardType.Number) }
        item { FormSection(R.string.wol_secureon_section) }
        item { Text(stringResource(when {
            draft.secureOnStored -> R.string.wol_secureon_stored
            draft.secureOnStale -> R.string.wol_secureon_stale
            else -> R.string.wol_secureon_hint
        }), style = NetKitType.label, color = if (draft.secureOnStale) colors.warn else colors.muted) }
        if (!draft.secureOnRemove) item {
            DeviceTextField(draft.secureOn, { controller.updateDraft(draft.copy(secureOn = it.take(32))) }, R.string.wol_secureon_field, "device_secureon",
                DeviceField.SECURE_ON in errors, saving, KeyboardType.Password, secret = true)
        }
        if (draft.secureOnStored || draft.secureOnStale) item { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested).testTag("device_secureon_remove")
            .toggleable(value = draft.secureOnRemove, enabled = !saving, role = Role.Checkbox,
                onValueChange = { controller.updateDraft(draft.copy(secureOnRemove = it, secureOn = "")) }).padding(horizontal = Spacing.tiny),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Checkbox(checked = draft.secureOnRemove, onCheckedChange = null, enabled = !saving,
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.accentInk,
                    disabledCheckedColor = colors.dim, disabledUncheckedColor = colors.dim))
            Text(stringResource(R.string.wol_secureon_remove), Modifier.weight(1f), style = NetKitType.body, color = colors.text)
        } }
        item { FormSection(R.string.wol_section_repeat) }
        item { DeviceTextField(draft.repeatCount, { controller.updateDraft(draft.copy(repeatCount = it)) }, R.string.wol_repeat_count, "repeat_count", DeviceField.REPEAT_COUNT in errors, saving, KeyboardType.Number) }
        item { DeviceTextField(draft.repeatIntervalMs, { controller.updateDraft(draft.copy(repeatIntervalMs = it)) }, R.string.wol_repeat_interval, "repeat_interval", DeviceField.REPEAT_INTERVAL in errors, saving, KeyboardType.Number) }
        item { FormSection(R.string.wol_section_probe) }
        item { Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(NetKitShape.nested).toggleable(value = draft.probeEnabled, enabled = !saving, role = Role.Checkbox,
            onValueChange = { controller.updateDraft(draft.copy(probeEnabled = it)) }).padding(horizontal = Spacing.tiny),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Checkbox(checked = draft.probeEnabled, onCheckedChange = null, enabled = !saving,
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, uncheckedColor = colors.muted, checkmarkColor = colors.accentInk,
                    disabledCheckedColor = colors.dim, disabledUncheckedColor = colors.dim))
            Text(stringResource(R.string.wol_probe_enabled), Modifier.weight(1f), style = NetKitType.body, color = colors.text)
        } }
        item { DeviceTextField(draft.probeDelaySeconds, { controller.updateDraft(draft.copy(probeDelaySeconds = it)) }, R.string.wol_probe_delay, "probe_delay", DeviceField.PROBE_DELAY in errors, saving, KeyboardType.Number) }
        item { Text(stringResource(R.string.probe_hint), style = NetKitType.label, color = colors.muted) }
        item { DeviceTextField(draft.probeHost, { controller.updateDraft(draft.copy(probeHost = it)) }, R.string.probe_host, "probe_host", DeviceField.PROBE_HOST in errors, saving) }
        item { DeviceTextField(draft.probePort, { controller.updateDraft(draft.copy(probePort = it)) }, R.string.probe_port, "probe_port", DeviceField.PROBE_PORT in errors, saving, KeyboardType.Number) }
        item { FormSection(R.string.wol_section_note) }
        item { DeviceTextField(draft.note, { controller.updateDraft(draft.copy(note = it)) }, R.string.device_note, "device_note", DeviceField.NOTE in errors, saving, singleLine = false) }
        item {
            Row(Modifier.padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                PrimaryButton(stringResource(R.string.save), onClick = controller::save, enabled = !saving,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("device_save"))
                NeutralButton(stringResource(R.string.cancel), onClick = requestDiscard, enabled = !saving,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("device_cancel"))
            }
        }
    }
}

/** Back (ChevronLeft on a 40 dp `surface2` tile) + title, the same subscreen header as SSH. */
@Composable
private fun FormHeader(title: String, onBack: () -> Unit, enabled: Boolean) {
    val colors = NetKitTheme.colors
    val back = stringResource(R.string.cancel)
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
private fun FormSection(title: Int) {
    Eyebrow(stringResource(title), Modifier.padding(top = Spacing.small))
}

private val FieldText = NetKitType.body.copy(fontSize = 15.sp, lineHeight = 22.sp)
private val FieldMono = NetKitType.addressFor(FieldText)

@Composable
private fun DeviceTextField(
    value: String, change: (String) -> Unit, label: Int, tag: String, error: Boolean,
    saving: Boolean, keyboard: KeyboardType = KeyboardType.Text, singleLine: Boolean = true, secret: Boolean = false,
) {
    val colors = NetKitTheme.colors
    OutlinedTextField(
        value = value, onValueChange = change, label = { Text(stringResource(label)) },
        modifier = Modifier.fillMaxWidth().testTag(tag), enabled = !saving,
        singleLine = singleLine, isError = error,
        textStyle = if (tag in MONO_FIELDS) FieldMono else FieldText,
        visualTransformation = if (secret) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        shape = NetKitShape.nested,
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.text, unfocusedTextColor = colors.text, disabledTextColor = colors.dim, errorTextColor = colors.text,
            cursorColor = colors.accent, errorCursorColor = colors.err,
            focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, disabledBorderColor = colors.divider, errorBorderColor = colors.err,
            focusedLabelColor = colors.accent, unfocusedLabelColor = colors.muted, disabledLabelColor = colors.dim, errorLabelColor = colors.err,
            focusedSupportingTextColor = colors.muted, unfocusedSupportingTextColor = colors.muted, errorSupportingTextColor = colors.err,
        ),
        supportingText = if (error) ({ Text(stringResource(when {
            tag == "device_mac" -> R.string.invalid_mac
            tag == "device_secureon" -> R.string.wol_secureon_invalid
            tag == "device_name" && value.length > 100 -> R.string.name_too_long
            tag == "device_note" -> R.string.note_too_long
            (tag == "custom_target" || tag == "probe_host") && value.length > 253 -> R.string.host_too_long
            else -> R.string.invalid_value
        }), style = NetKitType.label) }) else null,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = if (secret) false else null),
    )
}

/** Address and port fields use the mono face, like the values they produce on the card. */
private val MONO_FIELDS = setOf("device_mac", "custom_target", "device_port", "probe_host", "probe_port")

@Composable
private fun StatusMessage(message: WolMessage) {
    Box(Modifier.testTag("wol_status")) {
        StatusBanner(stringResource(when (message) {
            WolMessage.LOAD_FAILED -> R.string.load_failed
            WolMessage.SAVE_FAILED -> R.string.save_failed
            WolMessage.SEND_FAILED -> R.string.send_failed
            WolMessage.NO_WIFI -> R.string.no_wifi
            WolMessage.NO_BROADCAST -> R.string.no_broadcast
            WolMessage.SENT -> R.string.sent
            WolMessage.SECURE_ON_UNAVAILABLE -> R.string.wol_secureon_unavailable
        }), if (message == WolMessage.SENT) StatusKind.INFO else StatusKind.ERROR)
    }
}

private fun targetLabel(mode: TargetMode) = when (mode) {
    TargetMode.AUTO_BROADCAST -> R.string.target_auto
    TargetMode.LIMITED_BROADCAST -> R.string.target_limited
    TargetMode.CUSTOM -> R.string.target_custom
}
private fun modeTag(mode: TargetMode) = when (mode) {
    TargetMode.AUTO_BROADCAST -> "auto"
    TargetMode.LIMITED_BROADCAST -> "limited"
    TargetMode.CUSTOM -> "custom"
}
