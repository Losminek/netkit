package cz.netkit.app.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import cz.netkit.app.R
import cz.netkit.app.lan.LanDevicesState
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.LanUiState
import cz.netkit.app.speed.SpeedPhase
import cz.netkit.app.speed.SpeedUiState
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.pingStatistics
import cz.netkit.shared.speed.SpeedEngine

/** Only the status label belongs in this node. Keep changing counters and sibling actions separate. */
internal fun Modifier.spokenStatus(description: String) = clearAndSetSemantics {
    liveRegion = LiveRegionMode.Polite
    contentDescription = description
}

/**
 * A lazy list disposes the status node when the user reads results farther down.
 * Announce that transition once from the foreground view; opening an old result stays quiet.
 */
@Composable
internal fun OffscreenRunSummary(running: Boolean, summary: String, list: LazyListState, statusKey: String) {
    val view = LocalView.current
    var wasRunning by remember { mutableStateOf(false) }
    LaunchedEffect(running, summary) {
        if (wasRunning && !running && summary.isNotEmpty() && view.hasWindowFocus() &&
            list.layoutInfo.visibleItemsInfo.none { it.key == statusKey }) {
            view.announceForAccessibility(summary)
        }
        wasRunning = running
    }
}

internal class ResultPhrase(@StringRes val resource: Int, vararg val arguments: Any)

@Composable
internal fun List<ResultPhrase>.spoken(): String = map { stringResource(it.resource, *it.arguments) }.joinToString(" ")

internal fun pingSummary(sent: Int, received: Int, samples: List<Double?>,
    @StringRes completion: Int = R.string.a11y_ping_done): List<ResultPhrase> = buildList {
    add(ResultPhrase(completion, received, sent))
    pingStatistics(samples).average?.let { average ->
        add(if (sent > samples.size) ResultPhrase(R.string.a11y_ping_window_average, samples.size, average)
            else ResultPhrase(R.string.a11y_ping_average, average))
    }
}

internal fun lanSummary(state: LanUiState): List<ResultPhrase> {
    if (state.runStatus != LanRunStatus.FINISHED || state.mtuSweep) return emptyList()
    return when (state.tool) {
        LanTool.PING -> pingSummary(state.sent, state.received, state.samples)
        LanTool.TCP_PING -> pingSummary(state.sent, state.received, state.samples, R.string.a11y_tcp_ping_done)
        LanTool.TRACE -> listOf(ResultPhrase(R.string.a11y_trace_done, state.results.size, state.results.count { it.address.isNotEmpty() }))
        LanTool.PORTS -> listOf(ResultPhrase(R.string.a11y_ports_done, state.probeCounts.open, state.progress))
        LanTool.DISCOVERY -> listOf(ResultPhrase(R.string.a11y_scan_done, state.results.size))
        LanTool.DNS -> listOf(ResultPhrase(R.string.a11y_dns_done, state.results.size))
        // A DNS records row can also be a header, an RCODE or a per-route failure.
        LanTool.RECORDS -> listOf(ResultPhrase(R.string.a11y_records_done, state.results.size))
        else -> emptyList()
    }
}

internal fun deviceScanSummary(state: LanDevicesState): List<ResultPhrase> =
    if (state.scan.status == LanRunStatus.FINISHED)
        listOf(ResultPhrase(R.string.a11y_scan_done, state.devices.size))
    else emptyList()

internal fun speedSummary(state: SpeedUiState): List<ResultPhrase> = buildList {
    if (state.phase != SpeedPhase.DONE) return@buildList
    add(ResultPhrase(if (state.engine == SpeedEngine.IPERF3) R.string.a11y_iperf_done else R.string.a11y_speed_done))
    state.download?.let { add(ResultPhrase(R.string.a11y_speed_download, it.mbps)) }
    state.upload?.let { add(ResultPhrase(R.string.a11y_speed_upload, it.mbps)) }
}
