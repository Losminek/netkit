package cz.netkit.app.ui

import cz.netkit.app.R
import cz.netkit.app.lan.LanDeviceScan
import cz.netkit.app.lan.LanDevicesState
import cz.netkit.app.lan.LanTool
import cz.netkit.app.lan.keepsScreenOn
import cz.netkit.app.lan.LanUiState
import cz.netkit.app.speed.SpeedPhase
import cz.netkit.app.speed.SpeedUiState
import cz.netkit.app.ui.chart.SeriesReadings
import cz.netkit.app.ui.chart.seriesReadings
import cz.netkit.app.wifi.strongestTrace
import cz.netkit.shared.wifi.*
import cz.netkit.shared.lan.*
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.ThroughputSummary
import kotlin.test.*

class AccessibilityTest {
    private val finished = LanUiState(runStatus = LanRunStatus.FINISHED)
    private val down = ThroughputSummary(22.5, 23.0, 0, 1000, 100)
    private val up = down.copy(mbps = 8.5)

    private fun phrase(actual: ResultPhrase, id: Int, vararg args: Any) {
        assertEquals(id, actual.resource)
        assertEquals(args.toList(), actual.arguments.toList())
    }

    @Test fun pingCountsAllAttemptsAndAveragesRepliesInTheRetainedWindow() {
        val ping = finished.copy(tool = LanTool.PING, sent = 3, received = 2, samples = listOf(2.0, null, 4.0))
        val summary = lanSummary(ping)
        phrase(summary.first(), R.string.a11y_ping_done, 2, 3)
        phrase(summary.last(), R.string.a11y_ping_average, 3.0)
        phrase(lanSummary(ping.copy(sent = 605)).last(), R.string.a11y_ping_window_average, 3, 3.0)
        phrase(pingSummary(2, 0, listOf(null, null)).single(), R.string.a11y_ping_done, 0, 2)
        assertTrue(lanSummary(ping.copy(mtuSweep = true)).isEmpty())
    }

    @Test fun tcpPingSummarizesBothRepliesAndTimeouts() {
        val ping = finished.copy(tool = LanTool.TCP_PING, sent = 4, received = 2, samples = listOf(3.0, null, 5.0))
        phrase(lanSummary(ping).first(), R.string.a11y_tcp_ping_done, 2, 4)
        phrase(lanSummary(ping).last(), R.string.a11y_ping_window_average, 3, 4.0)
        phrase(lanSummary(ping.copy(received = 0, samples = listOf(null))).single(), R.string.a11y_tcp_ping_done, 0, 4)
        assertTrue(lanSummary(ping.copy(runStatus = LanRunStatus.CANCELLED)).isEmpty())
    }

    @Test fun longLanMeasurementsKeepDisplayOnOnlyWhileRunning() {
        val tools = setOf(LanTool.PING, LanTool.TCP_PING, LanTool.TRACE, LanTool.PORTS)
        for (status in LanRunStatus.entries) {
            assertEquals(if (status == LanRunStatus.RUNNING) tools else emptySet(),
                LanTool.entries.filter { finished.copy(tool = it, runStatus = status).keepsScreenOn }.toSet())
        }
    }

    @Test fun tracePortsAndDnsCountTheirOwnResults() {
        val rows = listOf(LanResult("192.0.2.1"), LanResult(""))
        phrase(lanSummary(finished.copy(tool = LanTool.TRACE, results = rows)).single(), R.string.a11y_trace_done, 2, 1)
        phrase(lanSummary(finished.copy(tool = LanTool.PORTS, probeCounts = ProbeCounts(open = 1, refused = 2),
            progress = 3)).single(), R.string.a11y_ports_done, 1, 3)
        phrase(lanSummary(finished.copy(tool = LanTool.DNS)).single(), R.string.a11y_dns_done, 0)
        phrase(lanSummary(finished.copy(tool = LanTool.RECORDS, results = rows)).single(), R.string.a11y_records_done, 2)
        phrase(lanSummary(finished.copy(tool = LanTool.DISCOVERY, results = rows.take(1))).single(), R.string.a11y_scan_done, 1)
    }

    @Test fun deviceScanAnnouncesDisplayedCountIncludingSelfAndStaleEntries() {
        val peer = LanDevice("192.0.2.1", firstSeenElapsedMs = 0, lastSeenElapsedMs = 1, method = LanAliveMethod.ICMP)
        val state = LanDevicesState(scan = LanDeviceScan(LanRunStatus.FINISHED),
            devices = listOf(peer, peer.copy(address = "192.0.2.2", stale = true), peer.copy(address = "192.0.2.3", isSelf = true)))
        phrase(deviceScanSummary(state).single(), R.string.a11y_scan_done, 3)
        phrase(deviceScanSummary(state.copy(devices = emptyList())).single(), R.string.a11y_scan_done, 0)
        assertTrue(deviceScanSummary(state.copy(scan = LanDeviceScan(LanRunStatus.CANCELLED))).isEmpty())
    }

    @Test fun speedNamesOnlyMeasuredDirectionsIncludingZero() {
        val state = SpeedUiState(phase = SpeedPhase.DONE, engine = SpeedEngine.NDT7, download = down, upload = up)
        val both = speedSummary(state)
        phrase(both[0], R.string.a11y_speed_done)
        phrase(both[1], R.string.a11y_speed_download, 22.5)
        phrase(both[2], R.string.a11y_speed_upload, 8.5)
        val upload = speedSummary(state.copy(engine = SpeedEngine.IPERF3, download = null, upload = up.copy(mbps = 0.0)))
        assertEquals(2, upload.size)
        phrase(upload[0], R.string.a11y_iperf_done)
        phrase(upload[1], R.string.a11y_speed_upload, 0.0)
        phrase(speedSummary(state.copy(engine = SpeedEngine.IPERF3, upload = null)).last(), R.string.a11y_speed_download, 22.5)
    }

    @Test fun partialResultsNeverAnnounceCompletion() {
        (LanRunStatus.entries - LanRunStatus.FINISHED).forEach {
            assertTrue(lanSummary(finished.copy(tool = LanTool.DNS, runStatus = it)).isEmpty())
        }
        (SpeedPhase.entries - SpeedPhase.DONE).forEach {
            assertTrue(speedSummary(SpeedUiState(phase = it, download = down)).isEmpty())
        }
    }

    @Test fun strongestApUsesMeasuredPowerIndependentOfDrawingOrder() {
        val connected = AccessPoint("Lab A", "02:00:00:00:49:01", -70, 2412, channel = 1, band = WifiBand.GHZ_2_4,
            widthMhz = 20, security = WifiSecurity.WPA2, standard = null, ageMs = 0, locallyAdministered = true, isCurrent = true)
        val hidden = connected.copy(ssid = null, bssid = "02:00:00:00:49:02", isCurrent = false, rssiDbm = -40)
        val spectrum = requireNotNull(bandSpectrum(listOf(connected, hidden), WifiBand.GHZ_2_4))
        for (traces in listOf(spectrum.traces, spectrum.traces.reversed())) {
            assertEquals(hidden, spectrum.copy(traces = traces).strongestTrace()?.accessPoint)
        }
        assertNull(spectrum.copy(traces = emptyList()).strongestTrace())
    }

    @Test fun graphUsesOnlyVisibleSlotsAndPreservesMissingLastSample() {
        val values = listOf(90f, -70f, -60f, null, Float.NaN, 85f)
        assertEquals(SeriesReadings(-70f, -60f, -60f), seriesReadings(values, 1..2))
        assertEquals(SeriesReadings(-70f, -60f, null), seriesReadings(values, 1..3))
        assertEquals(SeriesReadings(-70f, -60f, null), seriesReadings(values, 1..4))
        assertNull(seriesReadings(values, 3..4))
        assertNull(seriesReadings(values, IntRange.EMPTY))
    }
}
