package cz.netkit.app.overview

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import cz.netkit.app.R
import cz.netkit.app.cellular.CellDetailEntry
import cz.netkit.app.cellular.CellDetailStatus
import cz.netkit.app.cellular.CellDetailUiState
import cz.netkit.app.ui.Eyebrow
import cz.netkit.app.ui.KeyValue
import cz.netkit.app.ui.KeyValueRow
import cz.netkit.app.ui.KeyValueRows
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.Tag
import cz.netkit.app.ui.TonalButton
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.cellular.CellBand
import cz.netkit.shared.cellular.CellDetail
import cz.netkit.shared.cellular.CellTech
import cz.netkit.shared.cellular.CellularSim
import cz.netkit.shared.cellular.NeighborCell
import cz.netkit.shared.cellular.ServingCell
import cz.netkit.shared.cellular.lteEnodeb
import cz.netkit.shared.cellular.lteLocalCellId
import java.text.NumberFormat
import java.util.Locale

/**
 * Everything the mobile cards need for the expandable "Detail buňky" (zadání 53). The permission
 * requests reuse the Overview launchers: location as for Wi-Fi, READ_PHONE_STATE as "Zobrazit
 * obě SIM" (O-4). [locationBlocked] / [phoneDenied] switch the request button to app settings.
 */
internal class CellDetailHost(
    val state: CellDetailUiState,
    val onShow: (Int) -> Unit,
    val onHide: (Int) -> Unit,
    val onRequestLocation: () -> Unit,
    val onRequestPhone: () -> Unit,
    val onAppSettings: () -> Unit,
    val locationBlocked: Boolean,
    val phoneDenied: Boolean,
)

/**
 * "Detail buňky ›" under one SIM; expanded it shows serving cells and neighbours. Cell info is
 * requested only while the expanded detail is composed and the app is resumed (`show`/`hide`),
 * so a collapsed, scrolled-away or backgrounded card costs nothing.
 */
@Composable
internal fun CellDetailToggle(sim: CellularSim, host: CellDetailHost?) {
    host ?: return
    val colors = NetKitTheme.colors
    val id = sim.subscriptionId
    var expanded by rememberSaveable(id) { mutableStateOf(false) }
    val stateText = stringResource(if (expanded) R.string.cell_detail_expanded else R.string.cell_detail_collapsed)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = stateText }
            .testTag("cell_detail_toggle_$id"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        Text(stringResource(R.string.cell_detail_title), style = NetKitType.body.copy(fontWeight = FontWeight.SemiBold),
            color = colors.accent, modifier = Modifier.weight(1f))
        Icon(NetKitIcons.ChevronRight, null, Modifier.size(18.dp).rotate(if (expanded) 90f else 0f), tint = colors.accent)
    }
    if (expanded) CellDetailBody(id, host)
}

@Composable
private fun CellDetailBody(id: Int, host: CellDetailHost) {
    val context = LocalContext.current
    // Re-read the permissions after every resume (the system dialog pauses the activity).
    var epoch by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        epoch++
        onPauseOrDispose { }
    }
    val location = remember(epoch) { context.granted(Manifest.permission.ACCESS_FINE_LOCATION) }
    val phone = remember(epoch) { context.granted(Manifest.permission.READ_PHONE_STATE) }
    Column(Modifier.fillMaxWidth().testTag("cell_detail_$id"), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        val entry = host.state.bySim[id]
        if (!location || !phone) {
            PermissionExplanation(location, phone, host)
        } else {
            LifecycleResumeEffect(id) {
                host.onShow(id)
                onPauseOrDispose { host.onHide(id) }
            }
            DetailContent(entry)
        }
    }
}

@Composable
private fun PermissionExplanation(location: Boolean, phone: Boolean, host: CellDetailHost) {
    val colors = NetKitTheme.colors
    Column(Modifier.fillMaxWidth().testTag("cell_detail_permission"), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(stringResource(R.string.cell_detail_permission_why), style = NetKitType.body, color = colors.muted)
        val settings = (!location && host.locationBlocked) || (!phone && host.phoneDenied)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (!location && !host.locationBlocked) TonalButton(stringResource(R.string.cell_detail_allow_location), host.onRequestLocation,
                small = true, modifier = Modifier.testTag("cell_detail_allow_location"))
            if (!phone && !host.phoneDenied) TonalButton(stringResource(R.string.cell_detail_allow_phone), host.onRequestPhone,
                small = true, modifier = Modifier.testTag("cell_detail_allow_phone"))
            if (settings) NeutralButton(stringResource(R.string.cell_detail_app_settings), host.onAppSettings, small = true,
                modifier = Modifier.testTag("cell_detail_app_settings"))
        }
    }
}

@Composable
private fun DetailContent(entry: CellDetailEntry?) {
    val colors = NetKitTheme.colors
    val detail = entry?.detail
    when {
        detail == null -> Text(
            stringResource(when (entry?.status) {
                CellDetailStatus.FAILED -> R.string.cell_detail_failed
                // Revoked between the UI check and the request: the next resume shows the buttons.
                CellDetailStatus.NO_PERMISSION -> R.string.cell_detail_permission_why
                else -> R.string.cell_detail_loading
            }),
            style = NetKitType.body, color = colors.muted, modifier = Modifier.testTag("cell_detail_status"),
        )
        detail.isEmpty -> Text(stringResource(R.string.cell_detail_empty), style = NetKitType.body, color = colors.muted,
            modifier = Modifier.testTag("cell_detail_status"))
        else -> DetailCells(detail)
    }
    Text(stringResource(R.string.cell_detail_local_note), style = NetKitType.label, color = colors.muted)
}

@Composable
private fun DetailCells(detail: CellDetail) {
    val colors = NetKitTheme.colors
    detail.otherRat?.let { rat ->
        Text(stringResource(R.string.cell_detail_other_rat, stringResource(ratText(rat))), style = NetKitType.body, color = colors.muted)
    }
    detail.serving.forEachIndexed { index, cell -> ServingCellBlock(cell, index) }
    detail.unidentifiedNr?.let { signal ->
        Text(stringResource(R.string.cell_detail_nr_measurement), style = NetKitType.body, color = colors.text)
        RadioMeasurementRow(signal)
    }
    if (detail.neighbors.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().testTag("cell_detail_neighbors")) {
            Eyebrow(stringResource(R.string.cell_detail_neighbors, detail.neighbors.size), Modifier.padding(top = Spacing.small, bottom = Spacing.tiny))
            detail.neighbors.forEachIndexed { index, cell ->
                val dbm = cell.rsrpDbm?.let { stringResource(R.string.cellular_value_dbm, signed(it)) } ?: stringResource(R.string.wifi_signal_no_value)
                KeyValueRow(neighborLabel(cell), dbm, showDivider = index > 0)
            }
        }
    } else if (detail.serving.isNotEmpty()) {
        Text(stringResource(R.string.cell_detail_no_neighbors), style = NetKitType.label, color = colors.muted)
    }
}

@Composable
private fun ServingCellBlock(cell: ServingCell, index: Int) {
    val dash = stringResource(R.string.wifi_signal_no_value)
    val locale = LocalConfiguration.current.locales[0]
    val db = stringResource(R.string.cellular_unit_db)
    Column(Modifier.fillMaxWidth().testTag("cell_detail_serving_$index"), verticalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
        val title = listOfNotNull(
            stringResource(if (cell.tech == CellTech.LTE) R.string.cellular_rat_lte else R.string.cell_detail_nr),
            cell.band?.let { bandLabel(it) },
            cell.downlinkKhz?.let { stringResource(R.string.cell_detail_mhz, formatMhz(it, locale)) },
        ).joinToString(" · ")
        Row(Modifier.fillMaxWidth().padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(title, style = NetKitType.body.copy(fontWeight = FontWeight.SemiBold), color = NetKitTheme.colors.text,
                modifier = Modifier.weight(1f))
            Tag(stringResource(if (cell.primary) R.string.cell_detail_primary else R.string.cell_detail_secondary),
                if (cell.primary) Tone.ACCENT else Tone.NEUTRAL)
        }
        val lte = cell.tech == CellTech.LTE
        val cellId = cell.cellId?.let { id ->
            if (lte) stringResource(R.string.cell_detail_eci_value, id.toString(), lteEnodeb(id).toString(), lteLocalCellId(id)) else id.toString()
        }
        KeyValueRows(listOfNotNull(
            KeyValue(stringResource(if (lte) R.string.cell_detail_earfcn else R.string.cell_detail_nrarfcn), cell.arfcn?.toString() ?: dash, monospace = cell.arfcn != null),
            KeyValue(stringResource(R.string.cell_detail_pci), cell.pci?.toString() ?: dash, monospace = cell.pci != null),
            KeyValue(stringResource(if (lte) R.string.cell_detail_eci else R.string.cell_detail_nci), cellId ?: dash, monospace = cellId != null),
            KeyValue(stringResource(R.string.cell_detail_tac), cell.tac?.toString() ?: dash, monospace = cell.tac != null),
            if (lte) KeyValue(stringResource(R.string.cell_detail_bandwidth),
                cell.bandwidthKhz?.let { stringResource(R.string.cell_detail_mhz, formatMhz(it, locale)) } ?: dash) else null,
            cell.timingAdvance?.let { KeyValue(stringResource(R.string.cell_detail_ta), it.toString()) },
            KeyValue(stringResource(R.string.cellular_rsrp), cell.rsrpDbm?.let { stringResource(R.string.cellular_value_dbm, signed(it)) } ?: dash),
            KeyValue(stringResource(R.string.cellular_rsrq), cell.rsrqDb?.let { "${signed(it)} $db" } ?: dash),
            KeyValue(stringResource(R.string.cellular_sinr), cell.sinrDb?.let { "${signed(it)} $db" } ?: dash),
        ))
    }
}

@Composable
private fun neighborLabel(cell: NeighborCell): String {
    val parts = listOfNotNull(
        stringResource(if (cell.tech == CellTech.LTE) R.string.cellular_rat_lte else R.string.cell_detail_nr),
        cell.band?.let { bandLabel(it) },
        cell.pci?.let { stringResource(R.string.cell_detail_pci_value, it) },
        cell.arfcn?.let { stringResource(R.string.cell_detail_arfcn_value, it) },
    )
    return parts.joinToString(" · ")
}

/** "B3", "n78"; a band derived from an ambiguous NR-ARFCN gets "(odhad)". */
@Composable
internal fun bandLabel(band: CellBand): String {
    val name = if (band.tech == CellTech.LTE) "B${band.number}" else "n${band.number}"
    return if (band.derived && band.ambiguous) stringResource(R.string.cell_detail_band_estimate, name) else name
}

/** kHz → MHz with up to 3 decimals in the UI locale ("1815", "3549,99"), no grouping. */
internal fun formatMhz(khz: Int, locale: Locale): String =
    NumberFormat.getNumberInstance(locale).apply {
        minimumFractionDigits = 0
        maximumFractionDigits = 3
        isGroupingUsed = false
    }.format(khz / 1000.0)

private fun Context.granted(permission: String): Boolean = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
