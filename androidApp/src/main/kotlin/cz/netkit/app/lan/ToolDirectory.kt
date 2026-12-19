package cz.netkit.app.lan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Tag
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.shortWindow
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType

data class ToolNavigation(val detail: Boolean = false, val recent: List<LanTool> = emptyList()) {
    fun open(tool: LanTool) = ToolNavigation(true, (listOf(tool) + recent.filterNot { it == tool }).take(3))
    fun directory() = copy(detail = false)

    fun withStoredRecent(names: List<String>): ToolNavigation {
        val known = names.mapNotNull { name -> LanTool.entries.find { it.name == name } }
        return copy(recent = (recent + known).distinct().take(3))
    }
}

internal fun LanUiState.openDetail() = copy(navigation = navigation.open(tool))
internal fun LanUiState.openDirectory() = copy(navigation = navigation.directory())

internal enum class ToolGroup(val title: Int, vararg val tools: LanTool) {
    REACH(R.string.visual_reach, LanTool.PING, LanTool.TCP_PING, LanTool.TRACE),
    DNS(R.string.visual_dns, LanTool.DNS, LanTool.RECORDS, LanTool.MDNS),
    NET(R.string.visual_net, LanTool.DISCOVERY, LanTool.NEIGHBORS, LanTool.PORTS),
    WEB(R.string.visual_web, LanTool.WEB, LanTool.RDAP),
    CALC(R.string.visual_calc, LanTool.SUBNET, LanTool.MAC_VENDOR)
}

internal fun toolIcon(tool: LanTool): ImageVector = when (tool) {
    LanTool.PING -> NetKitIcons.Echo
    LanTool.TCP_PING -> NetKitIcons.Link
    LanTool.TRACE -> NetKitIcons.Route
    LanTool.DNS -> NetKitIcons.Lookup
    LanTool.RECORDS -> NetKitIcons.Document
    LanTool.MDNS -> NetKitIcons.Signal
    LanTool.DISCOVERY -> NetKitIcons.Devices
    LanTool.NEIGHBORS -> NetKitIcons.Router
    LanTool.PORTS -> NetKitIcons.EthernetPort
    LanTool.WEB -> NetKitIcons.Globe
    LanTool.RDAP -> NetKitIcons.Folder
    LanTool.SUBNET -> NetKitIcons.Subnet
    LanTool.MAC_VENDOR -> NetKitIcons.Chip
}

private fun description(tool: LanTool) = when (tool) {
    LanTool.PING -> R.string.visual_ping_desc
    LanTool.TCP_PING -> R.string.visual_tcp_ping_desc
    LanTool.TRACE -> R.string.visual_trace_desc
    LanTool.DNS -> R.string.visual_dns_desc
    LanTool.RECORDS -> R.string.visual_records_desc
    LanTool.MDNS -> R.string.visual_mdns_desc
    LanTool.DISCOVERY -> R.string.visual_discovery_desc
    LanTool.NEIGHBORS -> R.string.visual_neighbors_desc
    LanTool.PORTS -> R.string.visual_ports_desc
    LanTool.WEB -> R.string.visual_web_desc
    LanTool.RDAP -> R.string.visual_rdap_desc
    LanTool.SUBNET -> R.string.visual_subnet_desc
    LanTool.MAC_VENDOR -> R.string.visual_mac_vendor_desc
}

@Composable
internal fun ToolDirectory(state: LanUiState, open: (LanTool) -> Unit) {
    val colors = NetKitTheme.colors
    val short = shortWindow()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = if (LocalDensity.current.fontScale >= 1.3f) 1 else (maxWidth / 155.dp).toInt().coerceIn(2, 6)
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (state.navigation.recent.isNotEmpty()) {
                Text(stringResource(R.string.visual_recent), style = NetKitType.panelTitle, color = colors.text)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    state.navigation.recent.forEach { tool ->
                        NeutralButton(stringResource(toolLabel(tool)), { open(tool) }, small = true)
                    }
                }
            }
            ToolGroup.entries.forEach { group ->
                Text(stringResource(group.title), style = NetKitType.panelTitle, color = colors.text)
                group.tools.asList().chunked(columns).forEach { row ->
                    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { tool ->
                            ToolTile(tool, running = state.busy && state.tool == tool, short = short,
                                onClick = { open(tool) }, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolTile(tool: LanTool, running: Boolean, short: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val colors = NetKitTheme.colors
    val icon: @Composable () -> Unit = {
        Icon(toolIcon(tool), null, Modifier.size(20.dp), tint = if (running) colors.accent else colors.muted)
    }
    val title: @Composable () -> Unit = {
        Text(stringResource(toolLabel(tool)), style = NetKitType.panelTitle, color = colors.text)
    }
    Column(modifier.clip(NetKitShape.nested).background(colors.surface)
        .clickable(role = Role.Button, onClick = onClick).testTag("tool_${tool.name}").padding(12.dp)) {
        if (short) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                icon()
                title()
            }
        } else {
            icon()
            title()
        }
        if (running) Tag(stringResource(R.string.visual_running), Tone.ACCENT, dot = true)
        else Text(stringResource(description(tool)), style = NetKitType.label, color = colors.muted,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
