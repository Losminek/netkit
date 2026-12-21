package cz.netkit.app.lan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.shared.lan.*

@Composable
internal fun MacCopyMenu(mac: String) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val formats = remember(mac) { macCopyFormats(mac) }
    if (formats.isEmpty()) return
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderIconButton(NetKitIcons.More, stringResource(R.string.lan73_mac_copy), { open = true })
        DropdownMenu(open, { open = false }) {
            formats.forEach { value -> DropdownMenuItem(text = { Text(value) }, onClick = {
                open = false
                copyFeedback(context, copyPlainText(context, resources.getString(R.string.device_mac), value, sensitive = true))
            }) }
        }
    }
}

@Composable
internal fun GatewayAction(address: String) {
    val urls = remember(address) { gatewayUrls(address) }
    if (urls.isEmpty()) return
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    Box {
        NeutralButton(stringResource(R.string.lan73_gateway, address), { open = true }, small = true)
        DropdownMenu(open, { open = false }) {
            urls.forEach { url -> DropdownMenuItem(text = { Text(url) }, onClick = {
                open = false
                openInBrowser(context, url)
            }) }
        }
    }
}

internal fun LazyListScope.neighborTool(state: LanUiState, model: LanViewModel, onSsh: (String) -> Unit) {
    item("status") {
        SectionCard(stringResource(R.string.lan73_neighbors)) {
            Text(stringResource(R.string.lan73_neighbor_help))
            if (state.busy) NeutralButton(stringResource(R.string.lan_stop), model::cancelActive)
            else PrimaryButton(stringResource(R.string.lan_start), { model.start() }, enabled = state.wifiAddress != null)
            if (state.wifiAddress == null) StatusBanner(stringResource(R.string.lan_no_wifi))
            if (state.runStatus == LanRunStatus.FINISHED) Text(stringResource(R.string.lan73_neighbor_count, state.neighbors.size))
        }
    }
    state.error?.let { label -> item("error") { StatusBanner(stringResource(label), StatusKind.ERROR) } }
    state.notice?.let { label -> item("notice") { StatusBanner(stringResource(label), StatusKind.WARNING) } }
    items(state.neighbors.size, key = { state.neighbors[it].mac }) { i ->
        val row = state.neighbors[i]
        val context = LocalContext.current
        val resources = LocalResources.current
        SectionCard(row.name ?: row.mac, meta = row.sources.joinToString(" · ") { if (it == NeighborProtocol.MNDP) "MNDP" else "Ubiquiti" },
            trailing = { MacCopyMenu(row.mac) }) {
            val vendor = state.neighborVendors[row.mac]
            KeyValueRows(listOfNotNull(
                KeyValue(stringResource(R.string.device_mac), row.mac, monospace = true),
                row.model?.let { KeyValue(stringResource(R.string.lan73_model), it) },
                row.version?.let { KeyValue(stringResource(R.string.lan73_version), it) },
                row.interfaces.takeIf { it.isNotEmpty() }?.let { KeyValue(stringResource(R.string.lan39_info_interface), it.joinToString(", ")) },
            ))
            Text(if (vendor == null) stringResource(R.string.wifi_vendor_unknown) else stringResource(R.string.wifi_vendor, vendor))
            row.uptimeSeconds?.let { totalSeconds ->
                val (days, hours, minutes, seconds) = neighborUptime(totalSeconds)
                Text(when {
                    days > 0 -> stringResource(R.string.lan73_uptime_days, days, hours, minutes)
                    hours > 0 -> stringResource(R.string.lan73_uptime_hours, hours, minutes)
                    else -> stringResource(R.string.lan73_uptime_minutes, minutes, seconds)
                })
            }
            row.addresses.forEach { ip ->
                var open by remember(ip) { mutableStateOf(false) }
                Box {
                    NeutralButton(ip, { open = true }, small = true)
                    DropdownMenu(open, { open = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.lan_ping)) }, onClick = { open = false; model.selectHost(ip) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.lan_devices_ui_open_ssh)) }, onClick = { open = false; onSsh(ip) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.lan_copy_ip)) }, onClick = {
                            open = false
                            copyFeedback(context, copyPlainText(context, resources.getString(R.string.lan_copy_ip), ip, sensitive = true))
                        })
                    }
                }
            }
        }
    }
}
