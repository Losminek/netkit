package cz.netkit.app.speed

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.cellular.CellDetailViewModel
import cz.netkit.app.ui.SegmentedTabs
import cz.netkit.app.ui.Spacing
import cz.netkit.app.wifi.live.SignalScreen
import cz.netkit.app.wifi.live.WifiLiveViewModel

/**
 * Signal tab: segment "Živě" (live telemetry) or "Rychlost" (speed test), same pattern as
 * Devices/Tools. This is the only segmented control of the tab; the live screen picks its chart
 * with a metric picker. Only the visible segment is composed, so the live 1 Hz ICMP/DNS probes are
 * stopped while a speed test runs (they would add load and skew the loaded latency), and leaving
 * the speed segment cancels a running test.
 */
/** Segments of the Signal tab (index in its [SegmentedTabs]). */
const val SIGNAL_SEGMENT_LIVE = 0
const val SIGNAL_SEGMENT_SPEED = 1

@Composable
fun SignalHost(live: WifiLiveViewModel, speed: SpeedTestViewModel, modifier: Modifier = Modifier,
    updateCard: (@Composable () -> Unit)? = null, onOpenAbout: (() -> Unit)? = null, onOpenSettings: (() -> Unit)? = null,
    cellDetail: CellDetailViewModel? = null,
    onRdap: ((String) -> Unit)? = null, segmentRequest: Pair<Long, Int>? = null, onSegmentShown: () -> Unit = {},
    onDiagnose: (() -> Unit)? = null) {
    var segment by rememberSaveable { mutableIntStateOf(SIGNAL_SEGMENT_LIVE) }
    // Zadání 55 S4: the Speed widget opens the Rychlost segment; revize 69 V3: the "Signál Wi-Fi" tile and shortcut
    // open Živě. The request is consumed at once (revize S4), so a SignalHost composed again later (back to the tab)
    // keeps the user's own segment choice.
    LaunchedEffect(segmentRequest) {
        segmentRequest?.let { (_, requested) -> segment = requested; onSegmentShown() }
    }
    Column(modifier) {
        SegmentedTabs(
            listOf(stringResource(R.string.wifi_signal_segment_live), stringResource(R.string.speed_segment_speed)),
            segment, { segment = it },
            Modifier.padding(horizontal = Spacing.normal, vertical = Spacing.small),
            testTags = listOf("signal_segment_live", "speed_segment"),
        )
        if (segment == SIGNAL_SEGMENT_LIVE) SignalScreen(live, Modifier.weight(1f), topCard = updateCard, onOpenAbout = onOpenAbout,
            onOpenSettings = onOpenSettings, cellDetailModel = cellDetail, onRdap = onRdap, onDiagnose = onDiagnose)
        else SpeedTestScreen(speed, Modifier.weight(1f))
    }
}
