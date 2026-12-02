package cz.netkit.shared.wifi

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Zadání 34 bod 4: centre of a bonded AP without `centerFreq0`. Synthetic, locally administered BSSIDs. */
class BondingCenterTest {
    private fun ap(frequency: Int, width: Int?, center: Int? = null, rssi: Int = -50, id: Int = 1): AccessPoint =
        AccessPoint("fixture", "02:00:00:00:01:${id.toString(16).padStart(2, '0')}", rssi, frequency,
            centerFrequencyMhz = center, channel = channelForFrequency(frequency), band = bandForFrequency(frequency),
            widthMhz = width, security = WifiSecurity.WPA2, standard = "ax", ageMs = 0, locallyAdministered = true)

    private data class Case(val name: String, val frequency: Int, val width: Int?, val center: Int?,
                            val lower: Double, val upper: Double, val source: BondingCenterSource)

    private val cases = listOf(
        // 2.4 GHz 40 MHz: 1–4 HT40+, 10–13 HT40−, 5–9 ambiguous, 14 cannot bond.
        Case("2.4 ch1 40", 2412, 40, null, 2402.0, 2442.0, BondingCenterSource.RASTER),
        Case("2.4 ch4 40", 2427, 40, null, 2417.0, 2457.0, BondingCenterSource.RASTER),
        Case("2.4 ch5 40", 2432, 40, null, 2422.0, 2442.0, BondingCenterSource.UNKNOWN),
        Case("2.4 ch9 40", 2452, 40, null, 2442.0, 2462.0, BondingCenterSource.UNKNOWN),
        Case("2.4 ch10 40", 2457, 40, null, 2427.0, 2467.0, BondingCenterSource.RASTER),
        Case("2.4 ch13 40", 2472, 40, null, 2442.0, 2482.0, BondingCenterSource.RASTER),
        Case("2.4 ch14 40", 2484, 40, null, 2474.0, 2494.0, BondingCenterSource.UNKNOWN),
        Case("2.4 ch1 80 (invalid)", 2412, 80, null, 2402.0, 2422.0, BondingCenterSource.UNKNOWN),
        // 5 GHz fixed blocks.
        Case("5 ch36 40", 5180, 40, null, 5170.0, 5210.0, BondingCenterSource.RASTER),
        Case("5 ch40 40", 5200, 40, null, 5170.0, 5210.0, BondingCenterSource.RASTER),
        Case("5 ch44 40", 5220, 40, null, 5210.0, 5250.0, BondingCenterSource.RASTER),
        Case("5 ch40 80", 5200, 80, null, 5170.0, 5250.0, BondingCenterSource.RASTER),
        Case("5 ch64 80", 5320, 80, null, 5250.0, 5330.0, BondingCenterSource.RASTER),
        Case("5 ch144 80", 5720, 80, null, 5650.0, 5730.0, BondingCenterSource.RASTER),
        Case("5 ch165 80", 5825, 80, null, 5815.0, 5895.0, BondingCenterSource.RASTER),
        Case("5 ch40 160", 5200, 160, null, 5170.0, 5330.0, BondingCenterSource.RASTER),
        Case("5 ch165 160", 5825, 160, null, 5735.0, 5895.0, BondingCenterSource.RASTER),
        Case("5 ch144 160 (outside block)", 5720, 160, null, 5710.0, 5730.0, BondingCenterSource.UNKNOWN),
        Case("5 ch32 40 (outside block)", 5160, 40, null, 5150.0, 5170.0, BondingCenterSource.UNKNOWN),
        Case("5 ch36 320", 5180, 320, null, 5170.0, 5190.0, BondingCenterSource.UNKNOWN),
        // 6 GHz blocks from channel 1; 320 MHz has two overlapping rasters.
        Case("6 ch1 80", 5955, 80, null, 5945.0, 6025.0, BondingCenterSource.RASTER),
        Case("6 ch13 80", 6015, 80, null, 5945.0, 6025.0, BondingCenterSource.RASTER),
        Case("6 ch17 80", 6035, 80, null, 6025.0, 6105.0, BondingCenterSource.RASTER),
        Case("6 ch225 80 (incomplete block)", 7075, 80, null, 7065.0, 7085.0, BondingCenterSource.UNKNOWN),
        Case("6 ch33 160", 6115, 160, null, 6105.0, 6265.0, BondingCenterSource.RASTER),
        Case("6 ch233 40 (incomplete block)", 7115, 40, null, 7105.0, 7125.0, BondingCenterSource.UNKNOWN),
        Case("6 ch2 40 (special)", 5935, 40, null, 5925.0, 5945.0, BondingCenterSource.UNKNOWN),
        Case("6 ch1 320", 5955, 320, null, 5945.0, 5965.0, BondingCenterSource.UNKNOWN),
        Case("6 ch33 320", 6115, 320, null, 6105.0, 6125.0, BondingCenterSource.UNKNOWN),
        // Reported centre always wins, even where the raster would disagree or is ambiguous.
        Case("2.4 ch5 40 reported HT40+", 2432, 40, 2442, 2422.0, 2462.0, BondingCenterSource.REPORTED),
        Case("2.4 ch13 40 reported", 2472, 40, 2462, 2442.0, 2482.0, BondingCenterSource.REPORTED),
        Case("5 ch36 80 reported", 5180, 80, 5210, 5170.0, 5250.0, BondingCenterSource.REPORTED),
        Case("6 ch1 320 reported", 5955, 320, 6105, 5945.0, 6265.0, BondingCenterSource.REPORTED),
        // 20 MHz and unknown width: primary channel, never a note.
        Case("2.4 ch6 20", 2437, 20, null, 2427.0, 2447.0, BondingCenterSource.PRIMARY),
        Case("5 ch36 width unknown", 5180, null, null, 5170.0, 5190.0, BondingCenterSource.PRIMARY),
    )

    @Test fun fallbackTable() {
        for (case in cases) {
            val layout = occupiedLayout(ap(case.frequency, case.width, case.center))
            assertEquals(listOf(OccupiedFrequencySegment(case.lower, case.upper)), layout.segments, case.name)
            assertEquals(case.source, layout.centerSource, case.name)
            assertEquals(case.source == BondingCenterSource.UNKNOWN, layout.centerUnknown, case.name)
            assertEquals(layout.segments, occupiedFrequencySegments(ap(case.frequency, case.width, case.center)), case.name)
            assertEquals(layout.centerUnknown, bondingCenterUnknown(ap(case.frequency, case.width, case.center)), case.name)
        }
    }

    @Test fun rasterCentreIsNullWhenAmbiguous() {
        assertEquals(2422.0, bondingRasterCenterMhz(2412, WifiBand.GHZ_2_4, 40))
        assertNull(bondingRasterCenterMhz(2437, WifiBand.GHZ_2_4, 40))
        assertNull(bondingRasterCenterMhz(2412, WifiBand.GHZ_2_4, 20))
        assertEquals(5250.0, bondingRasterCenterMhz(5180, WifiBand.GHZ_5, 160))
        assertNull(bondingRasterCenterMhz(5180, WifiBand.GHZ_5, 320))
        assertNull(bondingRasterCenterMhz(5180, WifiBand.GHZ_6, 80)) // band does not match the frequency
        assertNull(bondingRasterCenterMhz(2477, WifiBand.GHZ_2_4, 40)) // not a channel
        assertNull(bondingRasterCenterMhz(2412, WifiBand.UNKNOWN, 40))
    }

    @Test fun eightyPlusEightyWithoutCentreUsesThe80RasterForThePrimarySegment() {
        val plus = ap(5180, 160).copy(secondaryCenterFrequencyMhz = 5530, is80Plus80 = true)
        val layout = occupiedLayout(plus)
        assertEquals(listOf(OccupiedFrequencySegment(5170.0, 5250.0), OccupiedFrequencySegment(5490.0, 5570.0)), layout.segments)
        assertEquals(BondingCenterSource.RASTER, layout.centerSource)
    }

    @Test fun spectrumTraceCarriesTheSourceAndDrawsOnlyThePrimaryWhenUnknown() {
        val traces = spectrumTraces(listOf(ap(2472, 40, id = 1, rssi = -40), ap(2437, 40, id = 2, rssi = -60),
            ap(2412, 20, id = 3, rssi = -70)), WifiBand.GHZ_2_4)
        assertEquals(listOf(BondingCenterSource.RASTER, BondingCenterSource.UNKNOWN, BondingCenterSource.PRIMARY),
            traces.map { it.centerSource })
        assertEquals(listOf(false, true, false), traces.map { it.centerUnknown })
        assertEquals(2442.0 to 2482.0, traces[0].shapes.single().let { it.lowerMhz to it.upperMhz })
        assertEquals(2427.0 to 2447.0, traces[1].shapes.single().let { it.lowerMhz to it.upperMhz })
        // Channel 13 at 40 MHz without centre no longer runs past the 2.4 GHz axis.
        val axis = spectrumAxis(WifiBand.GHZ_2_4)!!
        assertTrue(traces[0].shapes.single().upperMhz < axis.maxMhz)
    }

    @Test fun overlapScoreAndHealthFollowTheFallback() {
        // Channel 13 HT40− without centre occupies 2442–2482: channel 9 (2442–2462) fully covered.
        // Before: primary ±20 MHz = 2452–2492, i.e. only half of channel 9.
        val ch13 = listOf(ap(2472, 40, rssi = -50))
        assertEquals(1e-5, overlapScore(9, WifiBand.GHZ_2_4, ch13), 1e-15)
        // Channel 14 (2474–2494) overlaps 8 MHz of it (before: 18 MHz).
        assertEquals(0.4e-5, overlapScore(14, WifiBand.GHZ_2_4, ch13), 1e-15)
        // Channel 1 HT40+ without centre: 2402–2442 covers channel 5 (2422–2442) fully, nothing below 2402.
        val ch1 = listOf(ap(2412, 40, rssi = -50))
        assertEquals(1e-5, overlapScore(5, WifiBand.GHZ_2_4, ch1), 1e-15)
        // Ambiguous channel 6: only its primary 20 MHz counts (channel 3 overlaps 5 of 20 MHz).
        val ch6 = listOf(ap(2437, 40, rssi = -50))
        assertEquals(0.25e-5, overlapScore(3, WifiBand.GHZ_2_4, ch6), 1e-15)
        assertEquals(0.0, overlapScore(10, WifiBand.GHZ_2_4, ch6), 1e-15)

        // 5 GHz 80 MHz on primary 36 without centre: block 36–48, so channel 48 is overlapped.
        val health = scoreChannelHealth(listOf(ap(5180, 80, rssi = -50)), WifiBand.GHZ_5)
        assertEquals(1, health.single { it.channel == 48 }.overlappingAccessPoints)
        assertEquals(0, health.single { it.channel == 52 }.overlappingAccessPoints)
        assertFalse(health.any { it.channel == 32 })
    }
}
