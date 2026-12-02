package cz.netkit.shared.lan

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LanDeviceExportTest {
    private val devices = listOf(
        LanDevice("192.168.1.20", names = listOf(LanDeviceName(LanNameSource.MDNS, "=HYPERLINK(\"x\")"), LanDeviceName(LanNameSource.PTR, "nas.lan")),
            firstSeenElapsedMs = 0, lastSeenElapsedMs = 50_000, lastRttMs = 1.234, method = LanAliveMethod.ICMP,
            openPorts = listOf(OpenPort(22, banner = "SSH-2.0-Open\u001b[31mSSH\nInjected: line")), netBiosMac = "AA-BB-CC-00-11-22",
            upnp = LanUpnpInfo(friendlyName = "NAS\u202E", manufacturer = "Example", modelName = "DS", modelNumber = "220+")),
        LanDevice("192.168.1.1", isGateway = true, firstSeenElapsedMs = 0, lastSeenElapsedMs = 59_000, method = LanAliveMethod.TCP),
        LanDevice("192.168.1.50", isSelf = true, firstSeenElapsedMs = 0, lastSeenElapsedMs = 60_000, method = LanAliveMethod.SELF, stale = false),
    )

    @Test fun rowsAreSortedSanitizedAndRelative() {
        val rows = lanDeviceExportRows(devices, nowElapsedMs = 60_000)
        assertEquals(listOf("192.168.1.1", "192.168.1.20", "192.168.1.50"), rows.map { it.address })
        val nas = rows[1]
        assertEquals("mdns", nas.nameSource)
        assertEquals("nas.lan", nas.ptr)
        assertEquals("AA:BB:CC:00:11:22", nas.mac)
        assertEquals(1.2, nas.rttMs)
        assertEquals(10, nas.lastSeenAgoS)
        val banner = nas.openPorts.single().banner!!
        assertFalse(banner.any { it == '\u001b' || it == '\n' }, "control characters are replaced")
        assertFalse('\u202E' in nas.upnpName!!, "bidi override is replaced")
        assertEquals("DS 220+", nas.upnpModel)
        assertNull(rows[0].name, "an address-only device has no name")
    }

    @Test fun csvGuardsFormulasAndQuotes() {
        val csv = exportLanDevices(devices, LanExport.CSV, 60_000, "2026-12-02T10:00:00.000Z")
        val lines = csv.trimEnd().lines()
        assertEquals(4, lines.size)
        assertTrue(lines[0].startsWith("address,name,nameSource"))
        assertTrue("\"'=HYPERLINK(\"\"x\"\")\"" in lines[2], lines[2])
        assertTrue("\"22/SSH\"" in lines[2])
    }

    @Test fun jsonRoundTripsAndTextHasOneBlockPerDevice() {
        val json = exportLanDevices(devices, LanExport.JSON, 60_000, "2026-12-02T10:00:00.000Z", network = "192.168.1.0/24")
        val document = Json.decodeFromString(LanDevicesExportDocument.serializer(), json)
        assertEquals(LAN_DEVICES_EXPORT_FORMAT, document.format)
        assertEquals("192.168.1.0/24", document.network)
        assertEquals(3, document.devices.size)
        val text = exportLanDevices(devices, LanExport.TEXT, 60_000, "2026-12-02T10:00:00.000Z")
        assertTrue(text.startsWith("NetKit devices · 2026-12-02T10:00:00.000Z\n"))
        assertTrue("192.168.1.1 · gateway\n" in text)
        assertTrue("192.168.1.50 · self\n" in text)
        assertEquals(1, text.lines().count { it.startsWith("  banner 22:") }, "a banner stays on one line")
    }
}
