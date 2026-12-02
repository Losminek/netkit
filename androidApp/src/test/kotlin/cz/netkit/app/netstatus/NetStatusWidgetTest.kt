package cz.netkit.app.netstatus

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cz.netkit.shared.netstatus.NetStatusData
import cz.netkit.shared.netstatus.NetStatusLabel
import cz.netkit.shared.netstatus.NetStatusRadioSource
import cz.netkit.shared.netstatus.NetStatusSettings
import cz.netkit.shared.netstatus.NetStatusWidgetSize
import cz.netkit.shared.netstatus.netStatusRadio
import java.io.File
import java.nio.file.Files
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.runBlocking
import kotlin.test.*

/**
 * Zadání 37 on the JVM: the snapshot file, the widget sizes and the static guarantees of the refresh path
 * (AC-002: no location flag, no network callback, no socket, HTTP or DNS API in the widget code; the
 * instrumentation phase `netstatus-widget` checks the same at run time on the emulator).
 */
class NetStatusWidgetTest {
    private val t0 = 1_800_000_000_000L
    private val sources = File(File(".").canonicalFile, "src/main/kotlin/cz/netkit/app/netstatus")

    @Test fun fileStoreRoundTripAndAtomicReplace() = runBlocking {
        val dir = Files.createTempDirectory("netstatus").toFile()
        try {
            val file = File(dir, NET_STATUS_FILE)
            val store = FileNetStatusStore(file)
            assertEquals(NetStatusData(), store.read(), "missing file = empty, options off")
            val data = NetStatusData(settings = NetStatusSettings(showSsid = true),
                radio = netStatusRadio(t0, 2437, -61, 144, 144, NetStatusRadioSource.FOREGROUND), ssid = NetStatusLabel(t0, "TestNet"))
            store.update { data }
            assertEquals(data, FileNetStatusStore(file).read())
            assertEquals(data, store.data.value)
            assertFalse(File(dir, "$NET_STATUS_FILE.tmp").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun corruptFileReadsAsEmptyAndIsReplacedOnWrite() = runBlocking {
        val dir = Files.createTempDirectory("netstatus").toFile()
        try {
            val file = File(dir, NET_STATUS_FILE).apply { writeText("""{"schema":1,"ssid":{"atMs":1,"value":""}}""") }
            val store = FileNetStatusStore(file)
            assertEquals(NetStatusData(), store.read())
            store.update { it.copy(settings = NetStatusSettings(showPublicIp = true)) }
            assertEquals(NetStatusSettings(showPublicIp = true), FileNetStatusStore(file).read().settings)
        } finally { dir.deleteRecursively() }
    }

    @Test fun responsiveSizes() {
        assertEquals(NetStatusWidgetSize.SMALL, netStatusSize(NET_STATUS_SMALL))
        assertEquals(NetStatusWidgetSize.MEDIUM, netStatusSize(NET_STATUS_MEDIUM))
        assertEquals(NetStatusWidgetSize.SMALL, netStatusSize(DpSize(400.dp, 60.dp)), "wide but one row stays small")
        assertTrue(NET_STATUS_SMALL.width < NET_STATUS_MEDIUM.width && NET_STATUS_SMALL.height < NET_STATUS_MEDIUM.height)
    }

    @Test fun chronometerBaseShowsTheAge() {
        // Measured 12 min ago: the chronometer starts at elapsed − 12 min and counts on by itself.
        assertEquals(1_000_000L - 720_000, netStatusChronometerBase(t0 - 720_000, t0, 1_000_000))
        assertEquals(1_000_000L, netStatusChronometerBase(t0 + 5_000, t0, 1_000_000), "never in the future")
    }

    @Test fun refreshPathHasNoLocationFlagNoCallbackAndNoNetworkApi() {
        val files = sources.listFiles { f -> f.extension == "kt" }.orEmpty()
        assertTrue(files.map { it.name }.containsAll(listOf("NetStatusService.kt", "NetStatusWidget.kt", "NetStatusWidgetConfigActivity.kt")))
        val forbidden = listOf("FLAG_INCLUDE_LOCATION_INFO", "registerNetworkCallback", "requestNetwork", "registerDefaultNetworkCallback",
            "Socket", "okhttp3", "OkHttp", "URL(", "HttpURLConnection", "openConnection", "DnsResolver", "InetAddress", "getByName",
            "WorkManager", "PeriodicWork", "AlarmManager", "ACCESS_BACKGROUND_LOCATION", "startScan", "getScanResults", "scanResults")
        for (file in files) {
            val code = file.readLines().filterNot { it.trimStart().startsWith("*") || it.trimStart().startsWith("//") || it.trimStart().startsWith("/*") }
                .joinToString("\n")
            for (token in forbidden) assertFalse(token in code, "${file.name} uses $token")
        }
        // The only Wi-Fi reads of the refresh: one-shot capabilities (API 31+) or connectionInfo (API 29–30), radio fields only.
        val reader = File(sources, "NetStatusService.kt").readText().substringAfter("internal class AndroidNetStatusRadioReader")
        assertFalse(".ssid" in reader || ".bssid" in reader || "macAddress" in reader, "the reader never touches SSID/BSSID")
    }

    @Test fun widgetInfoHasNoPeriodicUpdate() {
        val info = File(File(".").canonicalFile, "src/main/res/xml/netstatus_widget_info.xml")
        val root = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder().parse(info).documentElement
        val android = "http://schemas.android.com/apk/res/android"
        assertEquals("0", root.getAttributeNS(android, "updatePeriodMillis"))
        assertEquals("cz.netkit.app.netstatus.NetStatusWidgetConfigActivity", root.getAttributeNS(android, "configure"))
        assertEquals(setOf("home_screen", "keyguard"), root.getAttributeNS(android, "widgetCategory").split('|').toSet())
    }
}
