package cz.netkit.app.lan

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.PingChip
import java.util.Locale

/**
 * Vlna 6 F4: top-bar chip of a ping or TCP ping that keeps running on another tab, e.g.
 * "Ping 10.0.0.1 · 2 ms · ztráta 0 %". Tap returns to Nástroje, Stop ends the run.
 */
@Composable
fun LanRunChip(chip: PingChip, onOpen: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    val colors = NetKitTheme.colors
    val name = stringResource(if (chip.tcp) R.string.tools48_tcp_ping else R.string.lan_ping)
    val rtt = chip.lastRttMs?.let { stringResource(R.string.lan_rtt, chipRtt(it)) } ?: stringResource(R.string.lan_missing_value)
    val loss = chip.lossPercent?.let { stringResource(R.string.lan_run_chip_loss, it) }
    val text = listOfNotNull("$name ${chip.target}", rtt, loss).joinToString(SEPARATOR)
    Row(modifier.fillMaxWidth().clip(NetKitShape.nested).background(colors.surface2)
        .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lan_run_chip_open), onClick = onOpen)
        .heightIn(min = 48.dp).padding(start = 14.dp, end = Spacing.tiny).testTag("lan_run_chip"),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(text, Modifier.weight(1f), style = NetKitType.label, color = colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
        NeutralButton(stringResource(R.string.lan_stop), onStop, Modifier.testTag("lan_run_chip_stop"), small = true)
    }
}

private fun chipRtt(value: Double): String = String.format(Locale.getDefault(), if (value < 10.0) "%.1f" else "%.0f", value)
