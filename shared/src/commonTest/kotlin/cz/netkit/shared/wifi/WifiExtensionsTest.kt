package cz.netkit.shared.wifi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Zadání 38: pins (AC-001), ESS groups (AC-002), scan export (AC-003), regional raster (AC-005). */
class WifiExtensionsTest {
    private fun ap(id: Int, frequency: Int, rssi: Int, ssid: String? = "net$id", current: Boolean = false,
                   bssid: String = "02:00:00:00:38:${id.toString(16).padStart(2, '0')}", width: Int? = 20) = AccessPoint(
        ssid, bssid, rssi, frequency, centerFrequencyMhz = null, channel = channelForFrequency(frequency),
        band = bandForFrequency(frequency), widthMhz = width, security = WifiSecurity.WPA2, standard = "ax", ageMs = 0,
        locallyAdministered = true, isCurrent = current)

    private fun keys(traces: List<SpectrumTrace>) = traces.map { it.accessPoint.bssid.takeLast(2) }

    // --- AC-001 pins --------------------------------------------------------------------------

    @Test fun drawnOrderIsConnectedThenPinnedThenStrongestUpToSix() {
        val points = (1..10).map { ap(it, 2412 + (it % 13) * 5, -40 - it * 3) } +
            ap(0x20, 2437, -85, current = true)
        val traces = spectrumTraces(points, WifiBand.GHZ_2_4)
        var pins = emptyList<PinnedAccessPoint>()
        // Pin the three weakest non-connected APs (9, 10, 8), in that order.
        for (id in listOf(9, 10, 8)) {
            val update = togglePinnedAccessPoint(pins, points.single { it.bssid.endsWith(id.toString(16).padStart(2, '0')) })
            assertEquals(PinChange.PINNED, update.change)
            pins = update.pins
        }
        val selection = spectrumSelection(traces, pins, WifiBand.GHZ_2_4, points)
        assertEquals(WIFI_CHART_AP_LIMIT, selection.drawn.size)
        assertEquals(listOf("20", "09", "0a", "08", "01", "02"), keys(selection.drawn))
        assertEquals(3, selection.pinnedKeys.size)
        assertTrue(selection.missingPins.isEmpty())
        // Without pins: the connected AP first, then the strongest.
        assertEquals(listOf("20", "01", "02", "03", "04", "05"), keys(spectrumSelection(traces).drawn))
    }

    @Test fun fourthPinIsRefusedAndTogglingUnpins() {
        val points = (1..4).map { ap(it, 2437, -50) }
        var pins = emptyList<PinnedAccessPoint>()
        points.take(3).forEach { pins = togglePinnedAccessPoint(pins, it).pins }
        assertEquals(3, pins.size)
        val refused = togglePinnedAccessPoint(pins, points[3])
        assertEquals(PinChange.LIMIT_REACHED, refused.change)
        assertEquals(pins, refused.pins)
        val unpinned = togglePinnedAccessPoint(pins, points[1])
        assertEquals(PinChange.UNPINNED, unpinned.change)
        assertEquals(listOf("02:00:00:00:38:01", "02:00:00:00:38:03"), unpinned.pins.map { it.bssid })
        assertEquals(PinChange.NO_BSSID, togglePinnedAccessPoint(pins, ap(9, 2437, -50, bssid = "")).change)
        assertTrue(isPinned(pins, points[0].copy(bssid = "02:00:00:00:38:01".uppercase())))
    }

    @Test fun pinSurvivesNewScanByBssidAndMissingPinIsReportedInItsBand() {
        val first = listOf(ap(1, 2412, -50), ap(2, 2437, -60, ssid = "Old name"), ap(3, 5180, -55))
        var pins = togglePinnedAccessPoint(emptyList(), first[1]).pins
        pins = togglePinnedAccessPoint(pins, first[2]).pins
        // New scan: AP 2 reappears with another SSID and RSSI, AP 3 (5 GHz) is gone.
        val second = listOf(ap(1, 2412, -50), ap(2, 2437, -70, ssid = "New name"), ap(4, 2462, -40))
        pins = refreshPinnedAccessPoints(pins, second)
        assertEquals("New name", pins.first().ssid)
        val selection24 = spectrumSelection(spectrumTraces(second, WifiBand.GHZ_2_4), pins, WifiBand.GHZ_2_4, second)
        assertEquals(listOf("02", "04", "01"), keys(selection24.drawn))
        assertTrue(selection24.missingPins.isEmpty()) // the missing pin was last seen on 5 GHz
        val selection5 = spectrumSelection(spectrumTraces(second, WifiBand.GHZ_5), pins, WifiBand.GHZ_5, second)
        assertTrue(selection5.drawn.isEmpty())
        assertEquals(listOf("02:00:00:00:38:03"), selection5.missingPins.map { it.bssid })
        // A pin present in the scan but on another band is not "missing".
        val moved = listOf(ap(3, 2422, -60))
        assertTrue(spectrumSelection(spectrumTraces(moved, WifiBand.GHZ_5), pins, WifiBand.GHZ_5, moved).missingPins.isEmpty())
    }

    /** Codex revize kolo 1: a pin missing from the scan can be removed by BSSID and frees the limit. */
    @Test fun missingPinCanBeUnpinnedByBssid() {
        val points = (1..4).map { ap(it, 2437, -50) }
        var pins = emptyList<PinnedAccessPoint>()
        points.take(3).forEach { pins = togglePinnedAccessPoint(pins, it).pins }
        val scan = listOf(points[1], points[2], points[3]) // AP 1 is gone
        val missing = spectrumSelection(spectrumTraces(scan, WifiBand.GHZ_2_4), pins, WifiBand.GHZ_2_4, scan).missingPins
        assertEquals(listOf("02:00:00:00:38:01"), missing.map { it.bssid })
        assertEquals(PinChange.LIMIT_REACHED, togglePinnedAccessPoint(pins, points[3]).change)
        pins = unpinAccessPoint(pins, missing.single().bssid.uppercase())
        assertEquals(2, pins.size)
        assertEquals(PinChange.PINNED, togglePinnedAccessPoint(pins, points[3]).change)
        assertEquals(pins, unpinAccessPoint(pins, "02:00:00:00:38:99"))
        assertEquals(pins, unpinAccessPoint(pins, " "))
    }

    @Test fun connectedPinnedApIsDrawnOnce() {
        val points = listOf(ap(1, 2412, -70, current = true), ap(2, 2437, -50))
        val pins = togglePinnedAccessPoint(emptyList(), points[0]).pins
        val selection = spectrumSelection(spectrumTraces(points, WifiBand.GHZ_2_4), pins, WifiBand.GHZ_2_4, points)
        assertEquals(listOf("01", "02"), keys(selection.drawn))
        assertEquals(1, selection.pinnedKeys.size)
    }

    // --- AC-002 ESS groups --------------------------------------------------------------------

    @Test fun groupsAggregateBssidsBandsChannelsAndStrongestRssi() {
        val points = listOf(
            ap(1, 2412, -70, ssid = "Home"), ap(2, 5180, -52, ssid = "Home"), ap(3, 5500, -61, ssid = "Home", current = true),
            ap(4, 2437, -45, ssid = "Office"),
            ap(5, 2462, -40, ssid = null), ap(6, 2462, -80, ssid = null),
            ap(7, 5955, -66, ssid = "Home"),
        )
        val entries = essListEntries(sortedAccessPoints(points, null, WifiSort.SIGNAL), WifiSort.SIGNAL)
        // Hidden SSIDs stay single rows; order by the strongest RSSI of each entry.
        assertEquals(listOf("single", "ess", "ess", "single"), entries.map { it.key.substringBefore(':') })
        val home = entries.filterIsInstance<EssListEntry.Group>().single { it.ssid == "Home" }
        assertEquals(4, home.apCount)
        assertEquals(listOf(WifiBand.GHZ_2_4, WifiBand.GHZ_5, WifiBand.GHZ_6), home.bands)
        assertEquals(mapOf(WifiBand.GHZ_2_4 to listOf(1), WifiBand.GHZ_5 to listOf(36, 100), WifiBand.GHZ_6 to listOf(1)),
            home.channelsByBand)
        assertEquals(-52, home.strongestRssiDbm)
        assertTrue(home.hasCurrent)
        assertEquals(listOf(-52, -61, -66, -70), home.accessPoints.map { it.rssiDbm })
        assertEquals(2, entries.filterIsInstance<EssListEntry.Single>().size)
        assertTrue(entries.filterIsInstance<EssListEntry.Group>().none { it.ssid.isEmpty() })
    }

    @Test fun groupsSortByNameAndChannel() {
        val points = listOf(ap(1, 5180, -50, ssid = "beta"), ap(2, 2462, -60, ssid = "Alpha"), ap(3, 2412, -70, ssid = null),
            ap(4, 2437, -55, ssid = "beta"))
        assertEquals(listOf("Alpha", "beta", null),
            essListEntries(points, WifiSort.NAME).map { (it as? EssListEntry.Group)?.ssid })
        // CHANNEL: lowest band first, then its lowest channel: hidden on 1, beta on 6, Alpha on 11.
        assertEquals(listOf(null, "beta", "Alpha"),
            essListEntries(points, WifiSort.CHANNEL).map { (it as? EssListEntry.Group)?.ssid })
        // Same SSID differing in case are different networks.
        assertEquals(2, essListEntries(listOf(ap(1, 2412, -50, ssid = "a"), ap(2, 2412, -50, ssid = "A"))).size)
    }

    // --- AC-003 export ------------------------------------------------------------------------

    private val tricky = "Kavárna, \"U Lípy\"\nPatro 2"

    @Test fun csvEscapesCommasQuotesAndNewlinesInSsid() {
        val points = listOf(
            ap(1, 2437, -48, ssid = tricky).copy(vendor = "Acme, Inc.", stationCount = 3, channelUtilizationPercent = 40,
                centerFrequencyMhz = 2447, widthMhz = 40, seenAtElapsedMs = 9_000),
            ap(2, 5180, -70, ssid = "=HYPERLINK(\"x\")"),
            ap(3, 2412, -60, ssid = null),
        )
        val csv = exportWifiScan(points, WifiExportFormat.CSV, nowEpochMs = 1_764_579_903_042, nowElapsedMs = 10_000,
            scanReceivedElapsedMs = 9_500)
        val lines = csv.split('\n')
        assertEquals("time,ssid,bssid,vendor,band,channel,width_mhz,center_mhz,center2_mhz,frequency_mhz," +
            "rssi_dbm,security,standard,bss_load_stations,bss_load_utilization_percent,connected", lines[0])
        // Order: band, channel → hidden (ch 1), tricky (ch 6), 5 GHz.
        assertEquals("\"2025-12-01T09:05:02.542Z\",,\"02:00:00:00:38:03\",,\"2.4\",1,20,,,2412,-60,\"WPA2\",\"ax\",,,false", lines[1])
        // RFC 4180: the quoted SSID keeps its comma and line break, quotes are doubled; RSSI stays a number.
        assertTrue(csv.contains("\"2025-12-01T09:05:02.042Z\",\"Kavárna, \"\"U Lípy\"\"\nPatro 2\",\"02:00:00:00:38:01\"," +
            "\"Acme, Inc.\",\"2.4\",6,40,2447,,2437,-48,\"WPA2\",\"ax\",3,40,false\n"))
        // Formula neutralised.
        assertTrue(csv.contains(",\"'=HYPERLINK(\"\"x\"\")\","))
        assertEquals(parseCsv(csv).map { it.size }.distinct(), listOf(16))
        assertEquals(tricky, parseCsv(csv)[1][1])
    }

    @Test fun jsonRoundTripsTrickySsidAndCarriesAllColumns() {
        val points = listOf(ap(1, 2437, -48, ssid = tricky, current = true).copy(stationCount = 3, channelUtilizationPercent = 40))
        val text = exportWifiScan(points, WifiExportFormat.JSON, nowEpochMs = 0, nowElapsedMs = 0, scanReceivedElapsedMs = null)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals(WIFI_SCAN_EXPORT_FORMAT, root.getValue("format").jsonPrimitive.content)
        assertEquals("1970-01-01T00:00:00.000Z", root.getValue("exportedAt").jsonPrimitive.content)
        val row = root.getValue("accessPoints").jsonArray.single().jsonObject
        assertEquals(tricky, row.getValue("ssid").jsonPrimitive.content)
        assertEquals(-48, row.getValue("rssiDbm").jsonPrimitive.int)
        assertEquals(setOf("time", "ssid", "bssid", "vendor", "band", "channel", "widthMhz", "centerMhz", "center2Mhz",
            "frequencyMhz", "rssiDbm", "security", "standard", "bssLoadStations", "bssLoadUtilizationPercent", "connected"), row.keys)
        assertEquals(3, row.getValue("bssLoadStations").jsonPrimitive.int)
        assertEquals("true", row.getValue("connected").jsonPrimitive.content)
    }

    @Test fun isoUtcFormatsKnownInstants() {
        assertEquals("1970-01-01T00:00:00.000Z", isoUtc(0))
        assertEquals("2000-02-29T23:59:59.999Z", isoUtc(951_868_799_999))
        assertEquals("2026-12-01T00:00:00.000Z", isoUtc(1_796_083_200_000))
        assertEquals("1969-12-31T23:59:59.999Z", isoUtc(-1))
        assertNull(elapsedToEpochMs(11, 1_000, 10))
        assertEquals(995, elapsedToEpochMs(5, 1_000, 10))
    }

    // --- AC-005 regional raster ---------------------------------------------------------------

    @Test fun regionalRasterMapsCountryCodes() {
        assertEquals(Regional24Raster(WifiRegion.EU, "CZ", 1, 13), regional24Raster("cz"))
        assertEquals(WifiRegion.EU, regional24Raster(" de ")?.region)
        assertEquals(Regional24Raster(WifiRegion.US, "US", 1, 11), regional24Raster("us"))
        val jp = regional24Raster("JP")!!
        assertEquals(14, jp.lastChannel)
        assertEquals(14, jp.dsssOnlyChannel)
        assertFalse(jp.allowsOfdm(14))
        assertTrue(jp.allowsOfdm(13))
        assertFalse(regional24Raster("US")!!.allowsOfdm(12))
        assertEquals(27, EU_COUNTRY_CODES.size)
        // Without a code (or an unknown one) nothing is shown.
        for (code in listOf(null, "", "  ", "XX", "CH", "GB", "cze", "c1")) assertNull(regional24Raster(code), "$code")
    }

    /** Minimal RFC 4180 reader for the assertions (quoted cells may contain , " and \n). */
    private fun parseCsv(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var index = 0
        while (index < text.length) {
            val c = text[index]
            when {
                quoted && c == '"' && text.getOrNull(index + 1) == '"' -> { cell.append('"'); index++ }
                c == '"' -> quoted = !quoted
                !quoted && c == ',' -> { row += cell.toString(); cell.clear() }
                !quoted && c == '\n' -> { row += cell.toString(); cell.clear(); rows += row; row = mutableListOf() }
                else -> cell.append(c)
            }
            index++
        }
        return rows.drop(1)
    }
}
