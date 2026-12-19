package cz.netkit.app.test

import android.app.Instrumentation
import android.content.res.Configuration
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.lan.*
import cz.netkit.app.speed.MeasurementCard
import cz.netkit.app.speed.SpeedPhase
import cz.netkit.app.speed.SpeedUiState
import cz.netkit.app.speed.TraceCard
import cz.netkit.app.ui.OffscreenRunSummary
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.SegmentedTabs
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.chart.ChartLine
import cz.netkit.app.ui.chart.TimeSeriesChart
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.wifi.HeatStrip
import cz.netkit.app.wifi.heatCells
import cz.netkit.app.wifi.SpectrumPanel
import cz.netkit.app.wifi.spectrumDrawnTraces
import cz.netkit.shared.lan.LanAliveMethod
import cz.netkit.shared.lan.LanDevice
import cz.netkit.shared.lan.LanResult
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.ProbeCounts
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.ThroughputSummary
import cz.netkit.shared.wifi.*
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.roundToInt

/** Exercise production composables and the semantics exposed to Android accessibility services. */
@OptIn(ExperimentalComposeUiApi::class)
internal suspend fun accessibilityEvidence(test: Instrumentation, activity: ComponentActivity,
    screenshot: (String) -> Unit, marker: (String) -> Unit) {
    val ui = SshEvidenceUi(test)
    val polite = View.ACCESSIBILITY_LIVE_REGION_POLITE
    val speed = SpeedUiState(phase = SpeedPhase.DONE, engine = SpeedEngine.LIBRESPEED,
        download = ThroughputSummary(20.5, 25.0, 0, 1000, 100), upload = ThroughputSummary(8.5, 10.0, 0, 1000, 100),
        downloadPoints = listOf(25.0, 16.0, 20.5), uploadPoints = listOf(7.0, 10.0, 8.5))
    val weak = AccessPoint("Lab A", "02:00:00:00:49:01", -80, 2412, channel = 1, band = WifiBand.GHZ_2_4,
        widthMhz = 20, security = WifiSecurity.WPA2, standard = null, ageMs = 0, locallyAdministered = true)
    val strong = weak.copy(ssid = "Lab B", bssid = "02:00:00:00:49:02", frequencyMhz = 2437, channel = 6, rssiDbm = -48)
    val spectrum = requireNotNull(bandSpectrum(listOf(weak, strong), WifiBand.GHZ_2_4))

    for (language in listOf("cs", "en")) {
        val config = Configuration(activity.resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
        val context = activity.createConfigurationContext(config)
        val res = context.resources
        fun show(content: @Composable () -> Unit) {
            test.runOnMainSync {
                activity.setContent {
                    CompositionLocalProvider(LocalConfiguration provides config, LocalContext provides context) {
                        NetKitTheme(darkTheme = language == "en") {
                            Surface(Modifier.fillMaxSize(), color = NetKitTheme.colors.background) {
                                Column(Modifier.safeDrawingPadding().padding(12.dp).semantics { testTagsAsResourceId = true }, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    content()
                                }
                            }
                        }
                    }
                }
            }
            test.waitForIdleSync()
        }
        suspend fun capture(scene: String) {
            // Accessibility nodes may update before the emulator composites the new scene.
            delay(1500)
            test.waitForIdleSync()
            test.uiAutomation.waitForIdle(200, 4000)
            screenshot("accessibility-$language-$scene.png")
        }
        suspend fun spoken(text: String) = ui.await {
            it.isVisibleToUser && it.liveRegion == polite && it.contentDescription?.toString() == text
        }

        val header = res.getString(R.string.lan_results_title)
        check(header == if (language == "cs") "Výsledky" else "Results")
        val note = res.getString(R.string.lan_network_note)
        val ping = LanUiState(tool = LanTool.PING, runStatus = LanRunStatus.RUNNING, total = 3)
        var state by mutableStateOf(ping)
        show {
            SectionCard(header) {
                StatusBanner(note)
                SegmentedTabs(listOf(stringResource(R.string.lan_ping), stringResource(R.string.lan_trace)), 0, {},
                    testTags = listOf("accessibility_ping", "accessibility_trace"))
                RunStatus(state)
            }
            SectionCard("192.0.2.1", heading = false) { Text("A") }
        }
        ui.await { it.isHeading && it.text?.toString() == header }
        ui.await { it.isVisibleToUser && it.text?.toString() == "192.0.2.1" && !it.isHeading }
        ui.await { it.liveRegion == polite && it.text?.toString() == note }
        val tab = ui.await { it.isVisibleToUser && it.isClickable && it.viewIdResourceName == "accessibility_trace" }
        val bounds = Rect().also(tab::getBoundsInScreen)
        val minimum = (48 * res.displayMetrics.density).roundToInt()
        check(bounds.width() >= minimum && bounds.height() >= minimum)
        spoken(res.getString(R.string.lan_chip_running_plain))
        test.runOnMainSync { state = ping.copy(runStatus = LanRunStatus.FINISHED, sent = 3, received = 2,
            samples = listOf(2.0, null, 4.0), results = List(3) { LanResult("192.0.2.1") }) }
        spoken(res.getString(R.string.a11y_ping_done, 2, 3) + " " + res.getString(R.string.a11y_ping_average, 3.0))
        marker("ACCESSIBILITY:$language:HEADING_STATUS_TARGET:PASS")
        capture("ping")

        // The user is reading a different item when a run ends.
        var running by mutableStateOf(true)
        val offscreenResult = res.getString(R.string.a11y_dns_done, 2)
        show {
            val list = rememberLazyListState()
            OffscreenRunSummary(running, if (running) "" else offscreenResult, list, "status")
            LazyColumn(Modifier.height(48.dp), state = list) {
                item("results") { Text(header, Modifier.height(48.dp)) }
                item("status") { Text(offscreenResult) }
            }
        }
        ui.await { it.text?.toString() == header && !it.isHeading && it.isVisibleToUser }
        test.uiAutomation.executeAndWaitForEvent(
            { test.runOnMainSync { running = false } },
            { it.eventType == AccessibilityEvent.TYPE_ANNOUNCEMENT && offscreenResult in it.text },
            5000,
        )
        marker("ACCESSIBILITY:$language:OFFSCREEN:PASS")

        val done = LanUiState(runStatus = LanRunStatus.FINISHED)
        val rows = listOf(LanResult("192.0.2.1"), LanResult(""))
        val peer = LanDevice("192.0.2.1", firstSeenElapsedMs = 0, lastSeenElapsedMs = 1, method = LanAliveMethod.ICMP)
        val devices = LanDevicesState(scan = LanDeviceScan(LanRunStatus.FINISHED),
            devices = listOf(peer, peer.copy(address = "192.0.2.2", stale = true), peer.copy(address = "192.0.2.3", isSelf = true)))
        show {
            SectionCard(stringResource(R.string.lan_trace)) { RunStatus(done.copy(tool = LanTool.TRACE, results = rows)) }
            SectionCard(stringResource(R.string.lan_ports)) { RunStatus(done.copy(tool = LanTool.PORTS, probeCounts = ProbeCounts(open = 1), progress = 3)) }
            SectionCard(stringResource(R.string.lan_dns)) { RunStatus(done.copy(tool = LanTool.DNS, results = rows.take(1))) }
            SectionCard(stringResource(R.string.lan_discovery)) { DeviceScanTag(devices) }
        }
        spoken(res.getString(R.string.a11y_trace_done, 2, 1))
        spoken(res.getString(R.string.a11y_ports_done, 1, 3))
        spoken(res.getString(R.string.a11y_dns_done, 1))
        spoken(res.getString(R.string.a11y_scan_done, 3))
        marker("ACCESSIBILITY:$language:LAN_RESULTS:PASS")
        capture("lan")

        for (engine in listOf(SpeedEngine.LIBRESPEED, SpeedEngine.IPERF3)) {
            val iperf = engine == SpeedEngine.IPERF3
            show { MeasurementCard(speed.copy(engine = engine, download = if (iperf) null else speed.download), {}, {}) }
            val expected = listOfNotNull(res.getString(if (iperf) R.string.a11y_iperf_done else R.string.a11y_speed_done),
                if (iperf) null else res.getString(R.string.a11y_speed_download, 20.5), res.getString(R.string.a11y_speed_upload, 8.5))
            spoken(expected.joinToString(" "))
            val scene = if (iperf) "iperf" else "speed"
            marker("ACCESSIBILITY:$language:$scene:PASS")
            capture(scene)
        }
        show {
            TimeSeriesChart(listOf(ChartLine("RSSI", listOf(-70f, -50f, null), Color.Blue)), 3, 1000, null, null,
                "dBm", "RSSI", height = 100.dp)
            TraceCard(speed)
        }
        val signal = res.getString(R.string.a11y_series, "RSSI", "−70 dBm", "−50 dBm", res.getString(R.string.a11y_missing))
        ui.await { it.contentDescription?.contains(signal) == true && it.liveRegion == View.ACCESSIBILITY_LIVE_REGION_NONE }
        val rate = if (language == "cs") "20,5" else "20.5"
        val download = res.getString(R.string.a11y_series, res.getString(R.string.speed_download), "16 Mbit/s", "25 Mbit/s", "$rate Mbit/s")
        ui.await { it.contentDescription?.contains(download) == true }
        marker("ACCESSIBILITY:$language:CHARTS:PASS")
        capture("charts")

        val cells = heatCells(scoreChannelHealth(listOf(weak, strong), WifiBand.GHZ_2_4))
        show {
            SpectrumPanel(spectrum, "2.4 GHz", spectrumDrawnTraces(spectrum.traces))
            var selected by remember { mutableIntStateOf(1) }
            // Off the left edge: at the 12 dp test margin channel 1 would lie in the system back-gesture zone (24 dp).
            Box(Modifier.padding(start = 40.dp).width(300.dp).testTag("accessibility_heat_strip")) {
                HeatStrip(cells, setOf(1, 6, 11), selected) { selected = it }
            }
        }
        suspend fun channel(number: Int, selected: Boolean): AccessibilityNodeInfo {
            val title = res.getString(R.string.wifi_health_channel_title, number)
            return ui.await { it.isVisibleToUser && it.isSelected == selected &&
                it.contentDescription?.toString()?.substringBefore(" · ") == title }
        }
        val first = Rect().also(channel(1, true)::getBoundsInScreen)
        val lastNumber = cells.filterNotNull().last().channel
        val last = Rect().also(channel(lastNumber, false)::getBoundsInScreen)
        check(channel(2, false).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        channel(2, true)
        /*
         * Integrace 2.0 (first emulator run): the swipe used the centres of the accessibility bounds of channels 1 and
         * 13, but Compose widens those to the 48 dp minimum touch target, so channel 1's centre lay left of the drawn
         * strip and the drag never started on it. Drag between the centres of the drawn end cells instead.
         */
        val strip = Rect().also(ui.await { it.viewIdResourceName == "accessibility_heat_strip" }::getBoundsInScreen)
        val half = strip.width() / (2 * cells.size)
        val swipe = "input swipe ${strip.left + half} ${first.centerY()} ${strip.right - half} ${last.centerY()} 350"
        ParcelFileDescriptor.AutoCloseInputStream(test.uiAutomation.executeShellCommand(swipe)).use { it.readBytes() }
        channel(lastNumber, true)
        val strongest = res.getString(R.string.a11y_strongest, "Lab B", 6, "−48")
        ui.await { it.contentDescription?.contains(strongest) == true && it.liveRegion == View.ACCESSIBILITY_LIVE_REGION_NONE }
        marker("ACCESSIBILITY:$language:SPECTRUM:PASS")
        capture("spectrum")
    }
}
