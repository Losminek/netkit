package cz.netkit.app.overview

import cz.netkit.app.speed.SpeedUiState
import cz.netkit.app.speed.shareableRecord
import cz.netkit.app.wifi.live.LiveLatency
import cz.netkit.app.wifi.live.LiveLink
import cz.netkit.app.wifi.live.LiveWifiStandard
import cz.netkit.app.wifi.live.PublicIpUiState
import cz.netkit.app.wifi.live.WifiLiveState
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.publicip.IpFamily
import cz.netkit.shared.publicip.PublicAddress
import cz.netkit.shared.publicip.PublicIpInfo
import cz.netkit.shared.report.buildDiagnosticReport
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.wifi.LiveSample
import cz.netkit.shared.wifi.LiveSeries
import cz.netkit.shared.wifi.WifiBand
import java.io.File
import kotlin.test.*

/** Zadání 47 §1: what the Overview hands to the report, and what it must never touch. */
class DiagnosticReportInputTest {
    private val now = 1_000_000L
    private fun series(vararg points: Pair<Long, Double?>) = LiveSeries(points.map { (t, v) -> LiveSample(t, v) })
    private val link = LiveLink(now, "HomeNet", "aa:bb:cc:00:11:22", -60, 866, 780, 5500, 100, WifiBand.GHZ_5, "192.168.1.50",
        "192.168.1.1", LiveWifiStandard.AX)
    private val live = WifiLiveState(
        link = link,
        gatewayLatency = LiveLatency("192.168.1.1", series(now - 61_000 to 50.0, now - 30_000 to 2.0, now - 1_000 to null, now to 4.0)),
        internetLatency = LiveLatency("1.1.1.1", series(now - 59_000 to 10.0, now to 12.0)),
        publicIp = PublicIpUiState(enabled = true, settingLoaded = true,
            info = PublicIpInfo(PublicAddress(IpFamily.V4, "203.0.113.7"), null, 64500, null, "Example", null, null, 0)),
    )
    private val wifiNet = ReportNetworkFacts(NetKind.WIFI, false, "wlan0", "192.168.1.50", null, "192.168.1.1",
        listOf("192.168.1.1"), false, null, "192.168.1.1", 1500)
    private val records = listOf(
        SpeedRecord(3_000, SpeedEngine.IPERF3, "192.0.2.10:5201", downloadMbps = 900.0),
        SpeedRecord(2_000, SpeedEngine.NDT7, "M-Lab", downloadMbps = 300.0),
        SpeedRecord(1_000, SpeedEngine.LIBRESPEED, "Old", downloadMbps = 100.0),
        SpeedRecord(4_000, SpeedEngine.LIBRESPEED, "New", downloadMbps = 200.0),
    )

    @Test fun latencyCoversTheLastMinuteOnly() {
        val input = diagnosticReportInput(live, wifiNet, records, 80, "2.0.0", 5_000, now)
        assertEquals(listOf(2.0, null, 4.0), input.gatewayLatency!!.samples, "the 61 s old sample is outside the window")
        assertEquals(listOf(10.0, 12.0), input.internetLatency!!.samples)
        assertEquals(80, input.wifi!!.widthMhz)
        assertEquals("802.11ax (Wi-Fi 6)", input.wifi!!.standard)
        assertEquals(1500, input.mtu)
    }

    @Test fun newestRecordPerEngineGroup() {
        val input = diagnosticReportInput(live, wifiNet, records, null, "2.0.0", 5_000, now)
        assertEquals("New", input.lastSpeedTest!!.serverName)
        assertEquals(SpeedEngine.IPERF3, input.lastIperf3!!.engine)
    }

    @Test fun mobileDataHasNoWifiAndNoGateway() {
        val cellular = wifiNet.copy(kind = NetKind.CELLULAR, interfaceName = "rmnet0", gateway = null)
        val input = diagnosticReportInput(live, cellular, emptyList(), null, "2.0.0", 5_000, now)
        assertNull(input.wifi)
        assertNull(input.gatewayLatency)
        assertNull(input.lastSpeedTest)
    }

    /** Revize kolo 1 (P2): with mobile data or a VPN as default, Wi-Fi values do not fill missing ones. */
    @Test fun wifiFallbackOnlyWhenWifiIsTheReportedNetwork() {
        for (kind in listOf(NetKind.CELLULAR, NetKind.VPN)) {
            val other = wifiNet.copy(kind = kind, ipv4 = null, gateway = null)
            val input = diagnosticReportInput(live, other, emptyList(), null, "2.0.0", 5_000, now)
            assertNull(input.ipv4, "$kind")
            assertNull(input.gateway, "$kind")
        }
        val wifiMissing = diagnosticReportInput(live, wifiNet.copy(ipv4 = null, gateway = null), emptyList(), null, "2.0.0", 5_000, now)
        assertEquals("192.168.1.50", wifiMissing.ipv4)
        assertEquals("192.168.1.1", wifiMissing.gateway)
        val unknown = diagnosticReportInput(live, null, emptyList(), null, "2.0.0", 5_000, now)
        assertNull(unknown.ipv4, "no reported network: nothing is guessed")
    }

    @Test fun publicIpOnlyWhenLookupEnabledAndStillOptIn() {
        val off = diagnosticReportInput(live.copy(publicIp = live.publicIp.copy(enabled = false)), wifiNet, emptyList(), null, "2.0.0", 5_000, now)
        assertNull(off.publicIp)
        val on = diagnosticReportInput(live, wifiNet, emptyList(), null, "2.0.0", 5_000, now)
        assertEquals("203.0.113.7", on.publicIp!!.ipv4)
        assertNull(buildDiagnosticReport(on).publicIp, "default options still leave it out")
    }

    @Test fun standardNames() {
        assertEquals("802.11ax (Wi-Fi 6E)", standardText(LiveWifiStandard.AX, WifiBand.GHZ_6))
        assertEquals("802.11be (Wi-Fi 7)", standardText(LiveWifiStandard.BE, WifiBand.GHZ_5))
    }

    @Test fun shareableRecordIsTheStoredRecordOfTheShownRun() {
        val record = SpeedRecord(7_000, SpeedEngine.LIBRESPEED, "Praha", downloadMbps = 1.0)
        assertEquals(record, shareableRecord(SpeedUiState(startedAtMs = 7_000, history = listOf(record))))
        assertNull(shareableRecord(SpeedUiState(startedAtMs = 8_000, history = listOf(record))), "a run that stored nothing")
        assertNull(shareableRecord(SpeedUiState(history = listOf(record))))
    }

    /**
     * D31 / zadání 53: the report sources must not read the cell detail, the mobile card state or
     * any secret store. A source guard, because the Kotlin types alone would not stop a later edit
     * from adding such a read to [diagnosticReportInput].
     */
    @Test fun reportSourcesDoNotReadCellDetailOrSecrets() {
        val module = File(".").canonicalFile
        val sources = listOf("overview/DiagnosticReportViewModel.kt", "overview/DiagnosticReportDialog.kt", "ui/ShareActions.kt",
            "speed/SpeedShare.kt", "lan/DevicesExport.kt").map { File(module, "src/main/kotlin/cz/netkit/app/$it") }
        val forbidden = listOf("CellDetail", "cellDetail", "CellularState", "CellularMonitor", ".cellular", "CellInfo", "SecureOn", "secureOn", "SshSecret", "secretRef",
            "Keystore", "password", "privateKey", "WolSecureOnStorage")
        sources.forEach { file ->
            assertTrue(file.isFile, "missing $file")
            val code = file.readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/**") }
                .joinToString("\n")
            forbidden.forEach { token -> assertFalse(token in code, "${file.name} references $token") }
        }
    }
}
