package cz.netkit.app.lan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.ui.KeyValue
import cz.netkit.app.ui.KeyValueRows
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.SectionCard
import cz.netkit.shared.lan.LanNetworkInfo
import cz.netkit.shared.lan.LanNetworkInfoField
import cz.netkit.shared.lan.LanNetworkInfoValue
import cz.netkit.shared.lan.lanNetworkInfoRows

/**
 * "Info o síti" (zadání 39 §2.2): the Wi-Fi link as Android reports it (LinkProperties), no
 * probe. Collapsed by default so the device list stays first; the IPv4 row is always visible.
 */
@Composable
internal fun NetworkInfoCard(info: LanNetworkInfo, initiallyExpanded: Boolean = false) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val rows = lanNetworkInfoRows(info)
    val shown = if (expanded) rows else rows.filter { it.field == LanNetworkInfoField.IPV4 }
    val none = stringResource(R.string.lan39_info_none)
    val unknown = stringResource(R.string.lan39_info_unknown)
    val unavailable = stringResource(R.string.lan39_info_dhcp_unavailable)
    val values = shown.map { row ->
        val text = when (row.state) {
            LanNetworkInfoValue.VALUES -> row.values.joinToString("\n")
            LanNetworkInfoValue.NONE -> none
            LanNetworkInfoValue.UNKNOWN -> unknown
            LanNetworkInfoValue.UNAVAILABLE -> unavailable
        }
        KeyValue(stringResource(infoLabel(row.field)), text, monospace = row.state == LanNetworkInfoValue.VALUES && row.field != LanNetworkInfoField.DOMAINS)
    }
    Box(Modifier.testTag("network_info")) {
        SectionCard(stringResource(R.string.lan39_info_title), trailing = {
            NeutralButton(stringResource(if (expanded) R.string.lan39_info_collapse else R.string.lan39_info_expand), { expanded = !expanded },
                Modifier.testTag("network_info_toggle"), small = true)
        }) {
            KeyValueRows(values)
            if (expanded) shown.firstOrNull { it.field == LanNetworkInfoField.GATEWAY }?.values?.forEach { GatewayAction(it) }
        }
    }
}

private fun infoLabel(field: LanNetworkInfoField): Int = when (field) {
    LanNetworkInfoField.INTERFACE -> R.string.lan39_info_interface
    LanNetworkInfoField.IPV4 -> R.string.lan39_info_ipv4
    LanNetworkInfoField.GATEWAY -> R.string.lan39_info_gateway
    LanNetworkInfoField.DNS -> R.string.lan39_info_dns
    LanNetworkInfoField.DOMAINS -> R.string.lan39_info_domains
    LanNetworkInfoField.DHCP -> R.string.lan39_info_dhcp
    LanNetworkInfoField.MTU -> R.string.lan39_info_mtu
    LanNetworkInfoField.IPV6_GLOBAL -> R.string.lan39_info_ipv6_global
    LanNetworkInfoField.IPV6_ULA -> R.string.lan39_info_ipv6_ula
    LanNetworkInfoField.IPV6_LINK_LOCAL -> R.string.lan39_info_ipv6_link_local
}
