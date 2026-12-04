package cz.netkit.shared.cellular

import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CellDetailTest {
    private val u = CELL_UNAVAILABLE

    private fun lteSignal(rsrp: Int = u, rsrq: Int = u, rssnr: Int = u) = CellStrengthReading.Lte(rsrp, rsrq, rssnr, u, 0)

    private fun nrSignal(ssRsrp: Int = u, ssRsrq: Int = u, ssSinr: Int = u, csiRsrp: Int = u) =
        CellStrengthReading.Nr(ssRsrp, ssRsrq, ssSinr, csiRsrp, u, u, 0)

    private fun lte(
        registered: Boolean = false, status: Int = CellConnection.NONE, earfcn: Int = u, pci: Int = u, ci: Int = u,
        tac: Int = u, bandwidth: Int = u, bands: List<Int> = emptyList(), rsrp: Int = u, rsrq: Int = u, rssnr: Int = u, ta: Int = u,
    ) = CellInfoReading.Lte(registered, status, earfcn, pci, ci, tac, bandwidth, bands, lteSignal(rsrp, rsrq, rssnr), ta)

    private fun nr(
        registered: Boolean = false, status: Int = CellConnection.NONE, arfcn: Int = u, pci: Int = u,
        nci: Long = CELL_UNAVAILABLE_LONG, tac: Int = u, bands: List<Int> = emptyList(), rsrp: Int = u, ta: Int = u,
    ) = CellInfoReading.Nr(registered, status, arfcn, pci, nci, tac, bands, nrSignal(ssRsrp = rsrp), ta)

    // --- LTE EARFCN → band (TS 36.101 Table 5.7.3-1) --------------------------------------------

    @Test fun lteBandEdges() {
        assertEquals(1, lteBandForEarfcn(0))
        assertEquals(1, lteBandForEarfcn(599))
        assertEquals(2, lteBandForEarfcn(600))
        assertEquals(3, lteBandForEarfcn(1_200))
        assertEquals(3, lteBandForEarfcn(1_949))
        assertEquals(7, lteBandForEarfcn(2_750))
        assertEquals(7, lteBandForEarfcn(3_449))
        assertEquals(8, lteBandForEarfcn(3_450))
        assertEquals(8, lteBandForEarfcn(3_799))
        assertEquals(20, lteBandForEarfcn(6_150))
        assertEquals(20, lteBandForEarfcn(6_449))
        assertEquals(28, lteBandForEarfcn(9_210))
        assertEquals(28, lteBandForEarfcn(9_659))
        assertEquals(32, lteBandForEarfcn(10_359))
        assertEquals(33, lteBandForEarfcn(36_000))
        assertEquals(38, lteBandForEarfcn(37_750))
        assertEquals(66, lteBandForEarfcn(67_335))
        assertEquals(67, lteBandForEarfcn(67_336))
        assertEquals(88, lteBandForEarfcn(70_645))
    }

    @Test fun lteEarfcnOutsideAnyBand() {
        assertNull(lteBandForEarfcn(-1))
        assertNull(lteBandForEarfcn(5_009)) // gap between B11 and B12
        assertNull(lteBandForEarfcn(5_380)) // gap between B14 and B17
        assertNull(lteBandForEarfcn(10_360)) // after B32 until B33
        assertNull(lteBandForEarfcn(35_999))
        assertNull(lteBandForEarfcn(60_255))
        assertNull(lteBandForEarfcn(65_535))
        assertNull(lteBandForEarfcn(70_646))
        assertNull(lteBandForEarfcn(262_143))
        assertNull(lteBandForEarfcn(CELL_UNAVAILABLE))
    }

    @Test fun lteDownlinkFrequency() {
        assertEquals(2_110_000, lteDownlinkKhz(0))
        assertEquals(2_169_900, lteDownlinkKhz(599))
        assertEquals(1_815_000, lteDownlinkKhz(1_300)) // B3: 1805 + 0.1 × 100
        assertEquals(806_000, lteDownlinkKhz(6_300)) // B20
        assertEquals(2_660_000, lteDownlinkKhz(3_150)) // B7
        assertEquals(426_900, lteDownlinkKhz(70_645)) // B88 top: 422 + 0.1 × 49
        assertNull(lteDownlinkKhz(5_009))
    }

    // --- NR-ARFCN → band and frequency (TS 38.104) ---------------------------------------------

    @Test fun nrBandsPreferEuropeanUseInOverlaps() {
        assertEquals(listOf(78, 77), nrBandsForArfcn(620_000))
        assertEquals(listOf(78, 77), nrBandsForArfcn(653_333))
        assertEquals(listOf(77), nrBandsForArfcn(653_334))
        assertEquals(listOf(77), nrBandsForArfcn(680_000))
        assertEquals(listOf(78, 77, 48), nrBandsForArfcn(640_000))
        assertEquals(listOf(1, 65, 66), nrBandsForArfcn(422_000))
        assertEquals(listOf(65, 66), nrBandsForArfcn(434_001))
        assertEquals(listOf(28, 14), nrBandsForArfcn(151_600))
        assertEquals(listOf(20, 28), nrBandsForArfcn(158_200))
        assertEquals(listOf(20), nrBandsForArfcn(164_200))
        assertEquals(listOf(79), nrBandsForArfcn(693_334))
        assertEquals(listOf(79), nrBandsForArfcn(733_333))
        assertEquals(listOf(258), nrBandsForArfcn(2_016_667))
        assertEquals(listOf(260), nrBandsForArfcn(2_279_165))
    }

    @Test fun nrArfcnOutsideAnyBand() {
        assertEquals(emptyList(), nrBandsForArfcn(0))
        assertEquals(emptyList(), nrBandsForArfcn(123_399))
        assertEquals(emptyList(), nrBandsForArfcn(680_001))
        assertEquals(emptyList(), nrBandsForArfcn(733_334))
        assertEquals(emptyList(), nrBandsForArfcn(3_279_165))
        assertEquals(emptyList(), nrBandsForArfcn(CELL_UNAVAILABLE))
    }

    @Test fun nrFrequencyOnGlobalRaster() {
        assertEquals(0, nrFrequencyKhz(0))
        assertEquals(2_999_995, nrFrequencyKhz(599_999))
        assertEquals(3_000_000, nrFrequencyKhz(600_000))
        assertEquals(3_549_990, nrFrequencyKhz(636_666))
        assertEquals(24_249_990, nrFrequencyKhz(2_016_666))
        assertEquals(24_250_080, nrFrequencyKhz(2_016_667))
        assertEquals(99_999_960, nrFrequencyKhz(3_279_165))
        assertEquals(2_110_000, nrFrequencyKhz(422_000))
        assertNull(nrFrequencyKhz(-1))
        assertNull(nrFrequencyKhz(3_279_166))
    }

    @Test fun reportedBandWinsOverDerived() {
        assertEquals(CellBand(CellTech.NR, 77), cellBand(CellTech.NR, listOf(77), 630_000))
        assertEquals(CellBand(CellTech.NR, 78, derived = true, ambiguous = true), cellBand(CellTech.NR, emptyList(), 630_000))
        assertEquals(CellBand(CellTech.NR, 79, derived = true), cellBand(CellTech.NR, emptyList(), 700_000))
        assertEquals(CellBand(CellTech.LTE, 3, derived = true), cellBand(CellTech.LTE, listOf(0, 300), 1_300))
        assertEquals(CellBand(CellTech.LTE, 20), cellBand(CellTech.LTE, listOf(20), 6_300))
        assertNull(cellBand(CellTech.LTE, emptyList(), null))
        assertNull(cellBand(CellTech.NR, emptyList(), 0))
    }

    @Test fun enodebSplit() {
        assertEquals(48_225L, lteEnodeb(48_225L * 256 + 78))
        assertEquals(78, lteLocalCellId(48_225L * 256 + 78))
        assertEquals(1_048_575L, lteEnodeb(268_435_455L))
        assertEquals(255, lteLocalCellId(268_435_455L))
    }

    // --- Validation ------------------------------------------------------------------------------

    @Test fun lteServingValidatesEveryField() {
        val detail = cellDetailOf(listOf(lte(registered = true, status = CellConnection.PRIMARY_SERVING, earfcn = 1_300,
            pci = 503, ci = 268_435_455, tac = 65_535, bandwidth = 20_000, rsrp = -95, rsrq = -11, rssnr = 12, ta = 1_282)))
        assertEquals(
            ServingCell(CellTech.LTE, true, CellBand(CellTech.LTE, 3, derived = true), 1_300, 1_815_000, 503, 268_435_455L,
                65_535, 20_000, 1_282, -95, -11, 12),
            detail.serving.single(),
        )
        val bad = cellDetailOf(listOf(lte(registered = true, earfcn = 262_144, pci = 504, ci = 268_435_456, tac = 65_536,
            bandwidth = 1_399, rsrp = -141, rsrq = 4, rssnr = 31, ta = 1_283))).serving.single()
        assertEquals(ServingCell(CellTech.LTE, true, null, null, null, null, null, null, null, null, null, null, null), bad)
        val unavailable = cellDetailOf(listOf(lte(registered = true))).serving.single()
        assertEquals(ServingCell(CellTech.LTE, true, null, null, null, null, null, null, null, null, null, null, null), unavailable)
        assertEquals(1_400, cellDetailOf(listOf(lte(registered = true, bandwidth = 1_400))).serving.single().bandwidthKhz)
        assertEquals(0, cellDetailOf(listOf(lte(registered = true, ta = 0, pci = 0, tac = 0, ci = 0))).serving.single().timingAdvance)
    }

    @Test fun nrServingValidatesEveryField() {
        val ok = cellDetailOf(listOf(nr(registered = true, arfcn = 636_666, pci = 1_007, nci = 68_719_476_735L,
            tac = 16_777_215, bands = listOf(78), rsrp = -90, ta = 3_846))).serving.single()
        assertEquals(ServingCell(CellTech.NR, true, CellBand(CellTech.NR, 78), 636_666, 3_549_990, 1_007, 68_719_476_735L,
            16_777_215, null, 3_846, -90, null, null), ok)
        val bad = cellDetailOf(listOf(nr(registered = true, arfcn = 3_279_166, pci = 1_008, nci = 68_719_476_736L,
            tac = 16_777_216, rsrp = -157, ta = 3_847))).serving.single()
        assertEquals(ServingCell(CellTech.NR, true, null, null, null, null, null, null, null, null, null, null, null), bad)
        val unavailable = cellDetailOf(listOf(nr(registered = true))).serving.single()
        assertNull(unavailable.cellId)
        assertNull(unavailable.arfcn)
        assertNull(cellDetailOf(listOf(nr(registered = true, nci = -1))).serving.single().cellId)
    }

    @Test fun nrCsiRsrpFallsBackLikeTheGauge() {
        val reading = CellInfoReading.Nr(true, CellConnection.PRIMARY_SERVING, 636_666, 1, 1L, 1, emptyList(),
            nrSignal(csiRsrp = -101), u)
        assertEquals(-101, cellDetailOf(listOf(reading)).serving.single().rsrpDbm)
    }

    // --- Serving vs neighbours -------------------------------------------------------------------

    @Test fun unidentifiedNrMeasurementDoesNotPromoteANeighbor() {
        val cells = listOf(lte(registered = true), nr(pci = 8))
        val nr = nrSignal(-92, -9, 12)
        val detail = cellDetailOf(cells, listOf(nr))
        assertEquals(CellTech.LTE, detail.serving.single().tech)
        assertNull(detail.neighbors.single().rsrpDbm)
        assertEquals(8, detail.neighbors.single().pci)
        assertEquals(cellSignalOf(nr), detail.unidentifiedNr)
        assertNull(cellDetailOf(cells, listOf(nr, nrSignal())).unidentifiedNr)
        assertNull(cellDetailOf(cells, listOf(nrSignal())).unidentifiedNr)
        val secondary = cellDetailOf(cells + nr(status = CellConnection.SECONDARY_SERVING), listOf(nr))
        assertNull(secondary.unidentifiedNr)
        assertEquals(12, secondary.serving.single { it.tech == CellTech.NR }.sinrDb)
    }

    @Test fun nsaAnchorFirstThenSecondaryNrLeg() {
        val detail = cellDetailOf(listOf(
            nr(status = CellConnection.SECONDARY_SERVING, arfcn = 636_666, pci = 12, rsrp = -88),
            lte(registered = true, status = CellConnection.PRIMARY_SERVING, earfcn = 1_300, pci = 100, rsrp = -95),
            lte(earfcn = 6_300, pci = 7, rsrp = -100),
        ))
        assertEquals(listOf(CellTech.LTE to true, CellTech.NR to false), detail.serving.map { it.tech to it.primary })
        assertEquals(listOf(NeighborCell(CellTech.LTE, 7, 6_300, CellBand(CellTech.LTE, 20, derived = true), -100)), detail.neighbors)
        assertNull(detail.otherRat)
    }

    @Test fun unknownConnectionStatusIsNeighbourUnlessRegistered() {
        val detail = cellDetailOf(listOf(
            lte(registered = true, status = CellConnection.UNKNOWN, earfcn = 1_300, pci = 1),
            lte(status = CellConnection.UNKNOWN, earfcn = 1_300, pci = 2, rsrp = -110),
        ))
        assertEquals(1, detail.serving.single().pci)
        assertEquals(2, detail.neighbors.single().pci)
    }

    @Test fun neighboursSortedStrongestFirstDedupedAndCapped() {
        val cells = (0 until 30).map { lte(earfcn = 1_300, pci = it, rsrp = -140 + it) } +
            lte(earfcn = 1_300, pci = 29, rsrp = -120) + // duplicate of the strongest, weaker copy
            nr(arfcn = 636_666, pci = 5) + // no RSRP: after every measured cell
            lte(earfcn = u, pci = u, rsrp = -50) // nothing to identify: dropped
        val neighbors = cellDetailOf(cells).neighbors
        assertEquals(CELL_DETAIL_MAX_NEIGHBORS, neighbors.size)
        assertEquals((29 downTo 14).toList(), neighbors.map { it.pci })
        assertEquals(-111, neighbors.first().rsrpDbm)
        val all = sortNeighbors(cellDetailOf(cells).neighbors + NeighborCell(CellTech.NR, 5, 636_666, null, null), limit = 100)
        assertEquals(NeighborCell(CellTech.NR, 5, 636_666, null, null), all.last())
    }

    @Test fun neighbourTieBreakIsStable() {
        val sorted = sortNeighbors(listOf(
            NeighborCell(CellTech.NR, 3, 636_666, null, -90),
            NeighborCell(CellTech.LTE, 9, 6_300, null, -90),
            NeighborCell(CellTech.LTE, 4, 1_300, null, -90),
            NeighborCell(CellTech.LTE, 2, 1_300, null, null),
        ))
        assertEquals(listOf(4, 9, 3, 2), sorted.map { it.pci })
        assertEquals(emptyList(), sortNeighbors(sorted, limit = -1))
    }

    @Test fun otherRatOnlyWithoutLteOrNrServing() {
        val gsm = CellInfoReading.Other(true, CellConnection.PRIMARY_SERVING, CellRat.GSM)
        assertEquals(CellRat.GSM, cellDetailOf(listOf(gsm, lte(earfcn = 1_300, pci = 1, rsrp = -100))).otherRat)
        assertNull(cellDetailOf(listOf(gsm, lte(registered = true, earfcn = 1_300))).otherRat)
        assertNull(cellDetailOf(listOf(CellInfoReading.Other(false, CellConnection.NONE, CellRat.UMTS))).otherRat)
        assertTrue(cellDetailOf(emptyList()).isEmpty)
    }

    // --- Same-subscription SINR fallback ---------------------------------------------------------

    @Test fun missingLteSinrUsesOnlySinrFromSignalStrength() {
        val cells = listOf(lte(registered = true, rsrp = -100, rsrq = -13))
        val original = cellDetailOf(cells).serving.single()
        val detail = cellDetailOf(cells, listOf(lteSignal(rsrp = -80, rsrq = -7, rssnr = 9)))
        assertEquals(original.copy(sinrDb = 9), detail.serving.single())
    }

    @Test fun validCellInfoSinrWinsOverSignalStrength() {
        val cells = listOf(lte(registered = true, rssnr = 5))
        assertEquals(5, cellDetailOf(cells, listOf(lteSignal(rssnr = 9))).serving.single().sinrDb)
    }

    @Test fun nsaFallbackMatchesEachServingTechnology() {
        val cells = listOf(lte(registered = true, rssnr = 31), nr(status = CellConnection.SECONDARY_SERVING), nr(pci = 2))
        val detail = cellDetailOf(cells, listOf(nrSignal(ssSinr = -4), lteSignal(rssnr = 9)))
        assertEquals(listOf(9, -4), detail.serving.map { it.sinrDb })
        assertEquals(cellDetailOf(cells).neighbors, detail.neighbors)
    }

    @Test fun multipleServingNrCellsCannotShareFallback() {
        val cells = listOf(nr(registered = true), nr(status = CellConnection.SECONDARY_SERVING))
        assertEquals(listOf(null, null), cellDetailOf(cells, listOf(nrSignal(ssSinr = 8))).serving.map { it.sinrDb })
    }

    @Test fun lteAggregationFallbackIsOnlyForPrimaryCell() {
        val cells = listOf(lte(registered = true), lte(status = CellConnection.SECONDARY_SERVING))
        assertEquals(listOf(9, null), cellDetailOf(cells, listOf(lteSignal(rssnr = 9))).serving.map { it.sinrDb })
    }

    @Test fun invalidFallbackSinrStaysMissing() {
        val cells = listOf(lte(registered = true), nr(status = CellConnection.SECONDARY_SERVING))
        val detail = cellDetailOf(cells, listOf(lteSignal(rssnr = -21), nrSignal(ssSinr = 41).copy(csiSinr = 24)))
        assertEquals(listOf(null, null), detail.serving.map { it.sinrDb })
    }

    @Test fun emptyFallbackRetainsCellInfo() {
        val cells = listOf(lte(registered = true), nr(status = CellConnection.SECONDARY_SERVING))
        val detail = cellDetailOf(cells, emptyList())
        assertEquals(listOf(null, null), detail.serving.map { it.sinrDb })
        assertEquals(cellDetailOf(cells), detail)
    }

    @Test fun duplicateSignalReadingsCannotMatchEvenIfOnlyOneHasSinr() {
        val cells = listOf(lte(registered = true), nr(status = CellConnection.SECONDARY_SERVING))
        val signals = listOf(lteSignal(rssnr = 9), lteSignal(), nrSignal(), nrSignal(ssSinr = 8))
        assertEquals(listOf(null, null), cellDetailOf(cells, signals).serving.map { it.sinrDb })
    }

    @Test fun standaloneNrFallbackPrefersSsThenCsiSinr() {
        val cells = listOf(nr(registered = true))
        val signal = nrSignal(ssSinr = 0).copy(csiSinr = 12)
        assertEquals(0, cellDetailOf(cells, listOf(signal)).serving.single().sinrDb)
        assertEquals(12, cellDetailOf(cells, listOf(signal.copy(ssSinr = u))).serving.single().sinrDb)
    }

    // --- Refresh throttle ------------------------------------------------------------------------

    @Test fun scheduleRespectsFiveSeconds() {
        assertEquals(emptyList<Int>() to CELL_DETAIL_INTERVAL_MS, cellDetailSchedule(emptySet(), emptyMap(), 1_000))
        assertEquals(listOf(1, 2) to 5_000L, cellDetailSchedule(setOf(2, 1), emptyMap(), 1_000))
        assertEquals(emptyList<Int>() to 1_000L, cellDetailSchedule(setOf(1), mapOf(1 to 10_000L), 14_000))
        assertEquals(listOf(1) to 5_000L, cellDetailSchedule(setOf(1), mapOf(1 to 10_000L), 15_000))
        // SIM 2 was asked 2 s ago: only SIM 1 is due, the loop wakes up again for SIM 2 in 3 s.
        assertEquals(listOf(1) to 3_000L, cellDetailSchedule(setOf(1, 2), mapOf(1 to 0L, 2 to 18_000L), 20_000))
        // A clock that went backwards does not block the refresh forever.
        assertEquals(listOf(1) to 5_000L, cellDetailSchedule(setOf(1), mapOf(1 to 50_000L), 20_000))
    }

    // Revize kolo 1: the time of each SIM is taken right before its own request.
    @Test fun slowFirstReadDoesNotBackdateTheSecondSim() = runTest {
        var now = 0L
        val last = mutableMapOf<Int, Long>()
        val requested = mutableListOf<Pair<Int, Long>>()
        val wait = cellDetailRefreshPass({ setOf(1, 2) }, last, { now }) { id ->
            requested += id to now
            if (id == 1) now += 3_000 // SIM 1 answers after 3 s
        }
        assertEquals(listOf(1 to 0L, 2 to 3_000L), requested)
        assertEquals(mapOf(1 to 0L, 2 to 3_000L), last)
        assertEquals(2_000L, wait) // SIM 1 is due at 5 s
        // Only SIM 2 reopened at 5 s: 2 s after its request, it must wait until 8 s.
        now = 5_000
        assertEquals(emptyList<Int>() to 3_000L, cellDetailSchedule(setOf(2), last, now))
        val again = mutableListOf<Int>()
        assertEquals(3_000L, cellDetailRefreshPass({ setOf(2) }, last, { now }) { again += it })
        assertEquals(emptyList(), again)
        now = 8_000
        assertEquals(5_000L, cellDetailRefreshPass({ setOf(2) }, last, { now }) { again += it })
        assertEquals(listOf(2), again)
    }

    @Test fun refreshPassSkipsHiddenSimsAndReportsDueOnes() = runTest {
        var now = 0L
        var shown = setOf(1, 2)
        val last = mutableMapOf<Int, Long>()
        val requested = mutableListOf<Int>()
        // SIM 2 is hidden while SIM 1 is being read: it is not requested.
        cellDetailRefreshPass({ shown }, last, { now }) { id -> requested += id; shown = setOf(1); now += 1_000 }
        assertEquals(listOf(1), requested)
        assertEquals(CELL_DETAIL_INTERVAL_MS, cellDetailRefreshPass({ emptySet() }, last, { now }) { requested += it })
        // A newly shown SIM that was never requested is due at once (wait 0) when the pass skipped it.
        shown = setOf(1, 3)
        now = 2_000
        val wait = cellDetailRefreshPass({ shown }, last, { now }) { id -> requested += id; if (id == 3) shown = setOf(1, 3, 4) }
        assertEquals(listOf(1, 3), requested)
        assertEquals(0L, wait)
    }
}
