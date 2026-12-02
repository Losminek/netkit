package cz.netkit.app.speed

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.overview.reportLabels
import cz.netkit.app.ssh.netKitSwitchColors
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.shareText
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.report.speedShareText

/** The stored record of the run on screen (zadání 47 §4); null while running or when nothing was stored. */
internal fun shareableRecord(state: SpeedUiState): SpeedRecord? =
    if (state.running) null else state.startedAtMs?.let { start -> state.history.firstOrNull { it.timestampMs == start } }

/**
 * Share text of one speed-test / iperf3 result: preview, SSID off by default, then the system
 * share sheet. Nothing is sent by the app itself.
 */
@Composable
internal fun SpeedShareDialog(record: SpeedRecord, onDismiss: () -> Unit) {
    val colors = NetKitTheme.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var includeSsid by rememberSaveable { mutableStateOf(false) }
    val labels = remember(configuration) { reportLabels(context) }
    val hasSsid = !record.ssid.isNullOrBlank()
    val text = remember(record, includeSsid, labels) { speedShareText(record, labels, includeSsid && hasSsid) }
    val chooser = stringResource(R.string.speed_share_chooser)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        modifier = Modifier.testTag("speed_share_dialog").semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        title = { Text(stringResource(R.string.speed_share_title), style = NetKitType.panelTitle, color = colors.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(stringResource(R.string.speed_share_note), style = NetKitType.label, color = colors.muted)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = includeSsid && hasSsid, enabled = hasSsid, role = Role.Switch) { includeSsid = it }
                        .testTag("speed_share_include_ssid"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
                ) {
                    Text(stringResource(R.string.speed_share_include_ssid), Modifier.weight(1f), style = NetKitType.body,
                        color = if (hasSsid) colors.text else colors.dim)
                    Switch(checked = includeSsid && hasSsid, onCheckedChange = null, enabled = hasSsid, colors = netKitSwitchColors())
                }
                Box(Modifier.fillMaxWidth().heightIn(max = 220.dp).background(colors.surface2, NetKitShape.nested)
                    .verticalScroll(rememberScrollState()).padding(Spacing.medium).testTag("speed_share_preview")) {
                    Text(text, style = NetKitType.addressFor(NetKitType.label), color = colors.text)
                }
            }
        },
        confirmButton = {
            TextButton({
                if (shareText(context, chooser, text)) onDismiss()
                else Toast.makeText(context, R.string.speed_share_failed, Toast.LENGTH_SHORT).show()
            }, Modifier.testTag("speed_share_confirm")) { Text(stringResource(R.string.speed_share_confirm), color = colors.accent) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.speed_share_cancel), color = colors.muted) } },
    )
}
