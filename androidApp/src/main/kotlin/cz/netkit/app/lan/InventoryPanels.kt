package cz.netkit.app.lan

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.*
import java.text.DateFormat
import java.util.Date

internal fun inventoryTime(time: Long) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))

@Composable
private fun InventoryConfirm(title: String, description: String, button: Int, close: () -> Unit, accept: () -> Unit) {
    NetKitDialog(onDismiss = close, title = title, text = { Text(description, Modifier.verticalScroll(rememberScrollState())) },
        confirm = { PrimaryButton(stringResource(button), { close(); accept() }, small = true) },
        dismiss = { NeutralButton(stringResource(R.string.cancel), close, small = true) })
}

@Composable
internal fun InventoryStatus(state: InventoryState, model: LanInventoryController) {
    var recover by remember { mutableStateOf(false) }
    when (state.notice) {
        InventoryNotice.UNREADABLE -> StatusBanner(stringResource(R.string.inventory_unreadable), StatusKind.ERROR,
            stringResource(R.string.inventory_recover), { recover = true })
        InventoryNotice.FULL -> StatusBanner(stringResource(R.string.inventory_full), StatusKind.WARNING)
        InventoryNotice.FAILED -> StatusBanner(stringResource(R.string.save_failed), StatusKind.ERROR)
        null -> Unit
    }
    if (recover) InventoryConfirm(stringResource(R.string.inventory_recover), stringResource(R.string.inventory_archive),
        R.string.inventory_recover, { recover = false }, model::recover)
}

@Composable
internal fun InventoryOptions(state: LanDevicesState, saved: InventoryState, model: LanInventoryController) {
    val key = state.inventoryKey
    val network = saved.data.bound(key)
    val enabled = saved.data.bindings[network?.id]?.enabled == true
    var options by remember(key, network?.id) { mutableStateOf(false) }
    var choose by remember(key, network?.id) { mutableStateOf(false) }
    var disable by remember(key, network?.id) { mutableStateOf(false) }
    val detached = saved.data.networks.filter { it.id !in saved.data.bindings }
    if (key == null) {
        Text(stringResource(R.string.inventory_no_key), style = NetKitType.label, color = NetKitTheme.colors.muted)
        return
    }
    NeutralButton(stringResource(if (enabled) R.string.inventory_enabled else R.string.inventory_remember),
        { options = true }, small = true, enabled = saved.loaded)
    if (options) NetKitDialog(onDismiss = { options = false }, title = stringResource(R.string.inventory_remember),
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(stringResource(R.string.inventory_consent))
            if (detached.isNotEmpty()) NeutralButton(stringResource(R.string.inventory_attach), { options = false; choose = true })
        } },
        confirm = { PrimaryButton(stringResource(if (enabled) R.string.inventory_disable else R.string.inventory_enable), {
            options = false
            if (enabled) disable = true else model.enable(key, state.network?.ssid)
        }, small = true) },
        dismiss = { NeutralButton(stringResource(R.string.cancel), { options = false }, small = true) })
    if (choose) NetKitDialog(onDismiss = { choose = false }, title = stringResource(R.string.inventory_attach),
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(stringResource(R.string.inventory_consent))
            if (network != null) Text(stringResource(R.string.inventory_detach_note, network.label))
            for (candidate in detached) NeutralButton(stringResource(R.string.inventory_count, candidate.label, candidate.devices.size), {
                choose = false
                model.enable(key, state.network?.ssid, candidate.id)
            })
        } }, confirm = { NeutralButton(stringResource(R.string.cancel), { choose = false }, small = true) })
    if (disable && network != null) NetKitDialog(onDismiss = { disable = false }, title = network.label,
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.inventory_pause_question))
            NeutralButton(stringResource(R.string.inventory_pause), { disable = false; model.pause(network.id) })
        } }, confirm = { PrimaryButton(stringResource(R.string.inventory_delete), { disable = false; model.delete(network.id) }, small = true) },
        dismiss = { NeutralButton(stringResource(R.string.cancel), { disable = false }, small = true) })
}

@Composable
internal fun InventorySettings(model: LanInventoryController) {
    val state by model.state.collectAsStateWithLifecycle()
    var rename by remember { mutableStateOf<InventoryNetwork?>(null) }
    var delete by remember { mutableStateOf<InventoryNetwork?>(null) }
    var all by remember { mutableStateOf(false) }
    SectionCard(stringResource(R.string.inventory_title)) {
        InventoryStatus(state, model)
        Text(stringResource(R.string.inventory_independent))
        for ((index, network) in state.data.networks.withIndex()) key(network.id) {
            var menu by remember { mutableStateOf(false) }
            val actions = listOf(
                ItemAction(stringResource(R.string.inventory_rename), NetKitIcons.Edit, { rename = network }),
                ItemAction(stringResource(R.string.inventory_delete), NetKitIcons.Delete, { delete = network }, destructive = true),
            )
            val menuLabel = stringResource(R.string.inventory_actions, network.label)
            ListRow(stringResource(R.string.inventory_count, network.label, network.devices.size),
                network.lastScan?.let { stringResource(R.string.inventory_scan, inventoryTime(it)) }
                    ?: stringResource(R.string.inventory_unscanned), NetKitIcons.Router,
                modifier = Modifier.itemActions(actions, menuLabel) { menu = true },
                showDivider = index > 0, titleMaxLines = Int.MAX_VALUE, subtitleMaxLines = Int.MAX_VALUE) {
                ItemActionsMenu(actions, menu, { menu = it }, menuLabel, "inventory_menu_${network.id}")
            }
        }
        if (state.data.networks.isNotEmpty()) {
            HorizontalDivider(color = NetKitTheme.colors.divider)
            NeutralButton(stringResource(R.string.inventory_delete_all), { all = true }, small = true)
        }
    }
    rename?.let { network ->
        var label by remember(network.id) { mutableStateOf(network.label) }
        NetKitDialog(onDismiss = { rename = null }, title = stringResource(R.string.inventory_rename),
            text = { OutlinedTextField(label, { if (it.length <= 64) label = it }, singleLine = true,
                label = { Text(stringResource(R.string.inventory_label)) }) },
            confirm = { PrimaryButton(stringResource(R.string.save), {
                val name = inventoryText(label, 64)
                model.edit(network.id) { it.copy(label = name) }; rename = null
            }, small = true, enabled = inventoryText(label, 64).isNotBlank()) },
            dismiss = { NeutralButton(stringResource(R.string.cancel), { rename = null }, small = true) })
    }
    if (delete != null || all) {
        val target = delete
        InventoryConfirm(stringResource(if (all) R.string.inventory_delete_all else R.string.inventory_delete),
            if (target == null) stringResource(R.string.inventory_delete_all_confirm)
            else stringResource(R.string.inventory_delete_confirm, target.label),
            R.string.delete, { all = false; delete = null }, { model.delete(target?.id) })
    }
}

internal data class InventoryDraft(val id: String, val alias: String, val note: String)

@Composable
internal fun InventoryFields(network: InventoryNetwork, row: InventoryDevice, model: LanInventoryController,
    draft: InventoryDraft?, onEdit: (InventoryDraft) -> Unit) {
    val editor = draft?.takeIf { it.id == row.id } ?: InventoryDraft(row.id, row.alias, row.note)
    var forget by remember(row.id) { mutableStateOf(false) }
    SectionCard(stringResource(R.string.inventory_record)) {
        InventoryStatus(model.state.collectAsStateWithLifecycle().value, model)
        KeyValueRows(listOf(
            KeyValue(stringResource(R.string.inventory_first), inventoryTime(row.firstSeen)),
            KeyValue(stringResource(R.string.inventory_last_label), inventoryTime(row.lastSeen)),
        ))
        row.name?.let { Text(it + " · " + stringResource(nameSourceLabel(requireNotNull(row.source)))) }
        row.mac?.let { Text(it) }
        OutlinedTextField(editor.alias, { if (it.length <= 64) onEdit(editor.copy(alias = it)) }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.inventory_alias)) })
        OutlinedTextField(editor.note, { if (it.length <= 500) onEdit(editor.copy(note = it)) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.inventory_note)) })
        NeutralButton(stringResource(R.string.save), {
            val name = inventoryText(editor.alias, 64)
            val text = inventoryText(editor.note, 500)
            onEdit(editor.copy(alias = name, note = text))
            model.edit(network.id) { it.copy(devices = it.devices.map { d -> if (d.id == row.id) d.copy(alias = name, note = text) else d }) }
        }, enabled = editor.alias != row.alias || editor.note != row.note)
        NeutralButton(stringResource(R.string.inventory_forget), { forget = true })
    }
    if (forget) InventoryConfirm(stringResource(R.string.inventory_forget), stringResource(R.string.inventory_delete_confirm, row.title),
        R.string.delete, { forget = false }, { model.edit(network.id) { it.copy(devices = it.devices.filterNot { d -> d.id == row.id }) } })
}

@Composable
internal fun SavedInventoryDetail(row: InventoryDevice, fields: @Composable (InventoryDevice) -> Unit,
    modifier: Modifier, wol: LanWolBridge?, close: () -> Unit) {
    LazyColumn(modifier, contentPadding = PaddingValues(Spacing.normal), verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
        item { Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            BackRow(close)
            DeviceHero(null, row)
        } }
        item { fields(row) }
        if (wol != null) item {
            // An offline IP can already belong to a different machine. Only wake a saved matching MAC.
            val sameMac = wol.state.devices.filter { row.mac != null && it.mac.equals(row.mac, true) }
            val action = if (sameMac.isEmpty()) LanWolAction.Add(cz.netkit.shared.wol.WolDeviceDraft(
                name = row.title, mac = row.mac.orEmpty(), probeHost = row.address)) else
                LanWolAction.Wake(sameMac.map { LanWolCandidate(it.id, it.name) })
            WolAction(action, wol)
        }
    }
}
