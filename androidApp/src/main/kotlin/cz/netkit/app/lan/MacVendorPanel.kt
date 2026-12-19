package cz.netkit.app.lan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.Tag
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.MacInputError
import cz.netkit.shared.lan.MacVendorRow
import cz.netkit.shared.lan.SwitchLocation

/** Rows per lazy item: a pasted table with thousands of addresses is never composed at once. */
private const val MAC_ROWS_PER_ITEM = 25

/** Zadání 48: "MAC → výrobce" — one MAC or a pasted MAC table, vendor from the bundled IEEE OUI list. */
internal fun LazyListScope.macVendorTool(state: LanUiState, viewModel: LanViewModel) {
    item(key = "mac_input") { MacInputPanel(state, viewModel) }
    state.macError?.let { error -> item(key = "mac_error") {
        StatusBanner(when (error) {
            MacInputError.TOO_LARGE -> stringResource(R.string.tools48_mac_too_large)
            MacInputError.TOO_MANY_LINES -> stringResource(R.string.tools48_mac_too_many_lines)
        }, StatusKind.ERROR)
    } }
    // Export (SAF/clipboard/share) failures land in state.error; without this the user would not see them here.
    state.error?.let { error -> item(key = "mac_state_error") { Box(Modifier.testTag("mac_state_error")) { StatusBanner(stringResource(error), StatusKind.ERROR) } } }
    state.notice?.let { notice -> item(key = "mac_notice") { StatusBanner(stringResource(notice)) } }
    if (state.ouiMissing) item(key = "mac_oui_missing") { StatusBanner(stringResource(R.string.tools48_mac_oui_missing), StatusKind.WARNING) }
    if (state.macRows.isEmpty()) return
    item(key = "mac_summary") {
        val count = state.macRows.size
        val known = state.macRows.count { it.vendor != null }
        SectionCard(stringResource(R.string.tools48_mac_results), meta = stringResource(R.string.tools48_mac_count, count)) {
            Text(stringResource(R.string.tools48_mac_summary, known, count - known), style = NetKitType.label, color = NetKitTheme.colors.muted)
        }
    }
    val chunks = state.macRows.chunked(MAC_ROWS_PER_ITEM)
    chunks.forEachIndexed { index, chunk ->
        item(key = "mac_rows_$index") {
            Panel(padding = Spacing.normal) {
                Column { chunk.forEachIndexed { row, entry -> MacVendorLine(entry, state.switchLocations[entry.mac.text], showDivider = row > 0) } }
            }
        }
    }
}

@Composable
private fun MacInputPanel(state: LanUiState, viewModel: LanViewModel) {
    val colors = NetKitTheme.colors
    Panel {
        OutlinedTextField(value = state.macInput, onValueChange = viewModel::macInput, enabled = !state.busy,
            label = { Text(stringResource(R.string.tools48_mac_input)) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).testTag("mac_input"), minLines = 4, maxLines = 10,
            shape = NetKitShape.nested, textStyle = NetKitType.addressFor(NetKitType.label),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = colors.text, unfocusedTextColor = colors.text, disabledTextColor = colors.muted,
                focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, disabledBorderColor = colors.borderSoft,
                focusedLabelColor = colors.accent, unfocusedLabelColor = colors.muted, disabledLabelColor = colors.dim, cursorColor = colors.accent))
        Text(stringResource(R.string.tools48_mac_help), style = NetKitType.label, color = colors.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            PrimaryButton(stringResource(R.string.tools48_mac_lookup), viewModel::lookupMacs, Modifier.weight(1f).testTag("mac_lookup"),
                enabled = !state.busy && state.macInput.isNotBlank())
            NeutralButton(stringResource(R.string.tools48_mac_clear), { viewModel.macInput("") }, enabled = !state.busy && state.macInput.isNotEmpty())
        }
    }
}

@Composable
private fun MacVendorLine(entry: MacVendorRow, location: SwitchLocation?, showDivider: Boolean) {
    val colors = NetKitTheme.colors
    val mac = entry.mac
    val vendor = entry.vendor ?: stringResource(when {
        mac.multicast -> R.string.tools48_mac_no_vendor_multicast
        mac.locallyAdministered -> R.string.tools48_mac_no_vendor_local
        else -> R.string.tools48_mac_unknown_vendor
    })
    LanRow(AnnotatedString(mac.text), AnnotatedString(vendor), Modifier.testTag("mac_row_${mac.text}"),
        titleStyle = NetKitType.addressFor(LanRowTitle), showDivider = showDivider) {
        MacCopyMenu(mac.text)
    }
    Column {
        val fields = listOfNotNull(location?.vlan?.let { stringResource(R.string.lan73_switch_vlan, it) },
            location?.port?.let { stringResource(R.string.lan73_switch_port, it) })
        if (fields.isNotEmpty()) Text(fields.joinToString(SEPARATOR), style = NetKitType.label, color = colors.muted)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.tiny)) {
            if (mac.locallyAdministered) Tag(stringResource(R.string.tools48_mac_flag_local), Tone.INFO)
            if (mac.multicast) Tag(stringResource(R.string.tools48_mac_flag_multicast), Tone.WARN)
            if (mac.occurrences > 1) Tag(stringResource(R.string.tools48_mac_occurrences, mac.occurrences))
        }
    }
}
