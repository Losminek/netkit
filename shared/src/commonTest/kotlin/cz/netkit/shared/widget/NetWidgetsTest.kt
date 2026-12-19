package cz.netkit.shared.widget

import cz.netkit.shared.cellular.CellTech
import cz.netkit.shared.cellular.ServingBand
import cz.netkit.shared.cellular.ServiceBandReport
import cz.netkit.shared.cellular.servingBand
import cz.netkit.shared.cellular.CellLegs
import cz.netkit.shared.cellular.CellNetworkType
import cz.netkit.shared.cellular.CellOverrideType
import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellSignal
import cz.netkit.shared.cellular.CellSignalMetric
import cz.netkit.shared.cellular.CellularSim
import cz.netkit.shared.cellular.CellularState
import cz.netkit.shared.cellular.lteCarrierAggregation
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.publicip.IpFamily
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Zadání 55 S3: Mobilní síť and Veřejná IP widgets (snapshot, codecs, view rules, action URIs). */
class NetWidgetsTest {
    private val now = 1_800_000_000_000L
    private val elapsed = 5_000_000L

    private fun sim(slot: Int, data: Boolean, rat: CellRat, signal: CellSignal?, operator: String? = "Operator $slot",
                    ageMs: Long = 2_000, ca: Boolean = false) =
        CellularSim(slot, 10 + slot, operator, data, rat, signal, false, elapsed - ageMs, ca)

    private fun lte(rsrp: Int, rsrq: Int = -11, sinr: Int = 12) = CellSignal(rsrp, rsrq, sinr, null, 3, CellRat.LTE)

    private fun state(vararg sims: CellularSim, airplane: Boolean = false, noSim: Boolean = false) =
        CellularState(sims.toList(), phoneStatePermission = true, locationPermission = false, airplaneMode = airplane, noSim = noSim)

    @Test fun snapshotKeepsOwnSignalTimesAndNoIdentifiers() {
        val d = cellWidgetData(state(sim(0, true, CellRat.NR_NSA, lte(-95)), sim(1, false, CellRat.LTE, lte(-80), ageMs = 60_000)),
            now, elapsed, CellWidgetSource.WIDGET_REFRESH, askPhoneState = false)
        assertEquals(listOf(now - 2_000, now - 60_000), d.sims.map { it.atMs })
        assertEquals(listOf(-95, -80), d.sims.map { it.dbm })
        assertEquals("LTE", d.sims[0].signalRat)
        val text = CellWidgetCodec.encode(d)
        assertEquals(d, CellWidgetCodec.decode(text))
        assertFalse(text.contains("subscription", ignoreCase = true), "no subscription ID in the file")
    }

    @Test fun widgetSinrFollowsItsOwnRadioAndTimestamp() {
        val nr = CellSignal(-85, -9, null, null, 3, CellRat.NR_NSA)
        val sim = sim(0, true, CellRat.NR_NSA, nr).copy(legs = CellLegs(lte(-75, sinr = 17), nr))
        val data = cellWidgetData(state(sim), now, elapsed, CellWidgetSource.FOREGROUND, false)
        val stored = data.sims.single()
        assertEquals(17, stored.sinrDb)
        assertEquals("LTE", stored.sinrRat)
        val view = cellWidgetView(data, now, WidgetSizeClass.LARGE).sims.single()
        assertEquals(CellRat.NR_NSA, view.signalRat)
        assertEquals(CellRat.LTE, view.sinrRat)
        val freshNr = sim.copy(signal = nr.copy(sinrDb = 7))
        val newData = cellWidgetData(state(freshNr), now, elapsed, CellWidgetSource.FOREGROUND, false)
        assertEquals(7, newData.sims.single().sinrDb)
        assertEquals("NR_NSA", newData.sims.single().sinrRat)
        assertTrue(cellWidgetWriteNow(data, elapsed, newData, elapsed + 1))
        val newGauge = data.copy(sims = listOf(stored.copy(signalRat = "LTE")))
        assertTrue(cellWidgetWriteNow(data, elapsed, newGauge, elapsed + 1))
        val noReport = stored.copy(dbm = null, sinrDb = null, sinrRat = null, signalRat = null, atMs = now)
        val merged = mergeCellWidget(data, data.copy(sims = listOf(noReport))).sims.single()
        assertEquals(stored, merged)
    }

    @Test fun schemaOneWithoutSinrRadioUsesTheOriginalGauge() {
        val legacy = """{"schema":1,"atMs":100,"source":"FOREGROUND","sims":[{"slot":0,"dataSim":true,"rat":"NR_NSA",
            "signalRat":"NR_NSA","dbm":-85,"sinrDb":12,"atMs":100}]}"""
        val data = CellWidgetCodec.decode(legacy)!!
        assertEquals(CellRat.NR_NSA, cellWidgetView(data, 100, WidgetSizeClass.SQUARE).sims.single().sinrRat)
        val invalid = legacy.replace("\"sinrDb\":12", "\"sinrDb\":12,\"sinrRat\":\"WiFi\"")
        assertNull(CellWidgetCodec.decode(invalid))
    }

    @Test fun operatorIsShortenedAndCleaned() {
        val d = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90), operator = "  " + "O".repeat(60) + " ")), now, elapsed,
            CellWidgetSource.FOREGROUND, false)
        assertEquals(CELL_WIDGET_OPERATOR_MAX, d.sims.single().operator!!.length)
        assertNull(cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90), operator = "a\u0007b")), now, elapsed,
            CellWidgetSource.FOREGROUND, false).sims.single().operator)
    }

    @Test fun codecRejectsForeignOrDamagedFiles() {
        val good = CellWidgetCodec.encode(cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90))), now, elapsed, CellWidgetSource.FOREGROUND, false))
        assertNull(CellWidgetCodec.decode(good.replace("\"schema\":1", "\"schema\":2")))
        assertNull(CellWidgetCodec.decode(good.replace("-90", "-5")), "value outside the RSRP range")
        assertNull(CellWidgetCodec.decode(good.replace("\"LTE\"", "\"WIMAX\"")))
        assertNull(CellWidgetCodec.decode("{"))
        assertNull(CellWidgetCodec.decode("x".repeat(CELL_WIDGET_MAX_BYTES + 1)))
    }

    @Test fun oneOffReadWaitsForDisplayInfoWhereThePlatformSendsIt() {
        // Review of S3: a signal arriving before onDisplayInfoChanged gives rat LTE (measured); stopping there would
        // store "4G" for a 5G NSA / 4G+ connection.
        val signal = sim(0, true, CellRat.LTE, lte(-90))
        val unavailable = ServiceBandReport(elapsed, null)
        assertFalse(cellReadComplete(state(signal.copy(displayInfo = true)), displayInfoExpected = true))
        assertFalse(cellReadComplete(state(signal), displayInfoExpected = false))
        assertEquals(2_500L, CELL_WIDGET_READ_MS)
        val signalOnly = state(signal.copy(service = unavailable))
        assertFalse(cellReadComplete(signalOnly, displayInfoExpected = true))
        assertTrue(cellReadComplete(signalOnly, displayInfoExpected = false), "API 29 / API 30 without the permission: no display info")
        val withInfo = state(signal.copy(rat = CellRat.NR_NSA, displayInfo = true, service = unavailable))
        assertTrue(cellReadComplete(withInfo, displayInfoExpected = true))
        val oneSimMissing = state(sim(0, true, CellRat.NR_NSA, lte(-90)).copy(displayInfo = true), sim(1, false, CellRat.LTE, lte(-95)))
        assertFalse(cellReadComplete(oneSimMissing, displayInfoExpected = true), "every SIM")
        assertFalse(cellReadComplete(state(sim(0, true, CellRat.UNKNOWN, null).copy(displayInfo = true)), displayInfoExpected = true))
        assertTrue(cellReadComplete(state(airplane = true), displayInfoExpected = true))
        assertTrue(cellReadComplete(state(noSim = true), displayInfoExpected = true))
        assertFalse(cellReadComplete(state(), displayInfoExpected = true), "no SIM listed yet, not reported as no SIM")
    }

    @Test fun primaryBandUsesTheChannelRegistrationEvenWithNsaOverride() {
        val lte = CellNetworkType.LTE
        val nr = CellNetworkType.NR
        val b3 = ServingBand(CellTech.LTE, 3, false)
        assertEquals(b3, servingBand(lte, null, 1404))
        assertEquals(b3, servingBand(null, lte, 1404))
        assertEquals(b3, servingBand(CellNetworkType.LTE_CA, lte, 1404))
        assertEquals(ServingBand(CellTech.NR, 78, true), servingBand(nr, null, 630_000))
        assertNull(servingBand(lte, nr, 1404))
        assertNull(servingBand(null, null, 1404))
        assertNull(servingBand(CellNetworkType.UNKNOWN, null, 1404))
        for (invalid in listOf(-1, Int.MAX_VALUE, 72_000)) assertNull(servingBand(lte, null, invalid))
        val standard = cz.netkit.shared.cellular.simRat(lte, CellOverrideType.NR_NSA, null, false, true, false)
        assertEquals(CellRat.NR_NSA, standard)
        assertEquals(b3, ServiceBandReport(elapsed, servingBand(lte, lte, 1404)).forStandard(standard, false).band)
    }

    @Test fun schemaOneKeepsOnlyBandIdentityAndIndependentTime() {
        val legacy = """{"schema":1,"atMs":100,"source":"FOREGROUND","sims":[{"slot":0,"dataSim":true,"rat":"NR_NSA",
            "signalRat":"NR_NSA","sinrRat":"LTE","atMs":100,"arfcn":1404,"pci":42}]}"""
        val old = CellWidgetCodec.decode(legacy)!!
        assertNull(old.sims.single().band)
        val clean = CellWidgetCodec.encode(old)
        assertFalse("arfcn" in clean || "pci" in clean)
        val b3 = ServingBand(CellTech.LTE, 3, false)
        val sim = sim(0, true, CellRat.NR_NSA, lte(-90)).copy(service = ServiceBandReport(elapsed - 10_000, b3))
        val data = cellWidgetData(state(sim), now, elapsed, CellWidgetSource.FOREGROUND, false)
        assertEquals(now - 10_000, data.sims.single().bandAtMs)
        assertEquals(now - 2_000, data.sims.single().atMs)
        val encoded = CellWidgetCodec.encode(data)
        assertEquals(data, CellWidgetCodec.decode(encoded))
        for (number in listOf(-3, 0, 15, 999)) assertNull(CellWidgetCodec.decode(encoded.replace("\"number\":3", "\"number\":$number")))
        assertNull(CellWidgetCodec.decode(encoded.replace("\"tech\":\"LTE\"", "\"tech\":\"WiFi\"")))
        assertNull(CellWidgetCodec.decode(encoded.replace("\"bandAtMs\":${now - 10_000}", "\"bandAtMs\":null")))
        assertNull(cellWidgetView(data, now + CELL_WIDGET_STALE_AFTER_MS - 5_000, WidgetSizeClass.SMALL).sims.single().band)
    }

    @Test fun serviceChangesInvalidateBandAndMergeCannotAttachItToAnotherSignal() {
        val band = ServingBand(CellTech.LTE, 3, false)
        val service = ServiceBandReport(elapsed, band).forStandard(CellRat.NR_NSA, false)
        val nr = requireNotNull(servingBand(CellNetworkType.NR, null, 630_000))
        val early = ServiceBandReport(elapsed, nr).forStandard(CellRat.LTE, false)
        val waiting = sim(0, true, CellRat.LTE, lte(-90)).copy(service = early)
        assertNull(cellWidgetData(state(waiting), now, elapsed, CellWidgetSource.FOREGROUND, false).sims.single().band)
        assertEquals(nr, early.forStandard(CellRat.NR_SA, false).band)
        val changed = service.forStandard(CellRat.LTE, false)
        assertNull(changed.band)
        assertNull(changed.forStandard(CellRat.NR_NSA, false).band)
        assertNull(service.forStandard(CellRat.NR_NSA, true).band)
        val sim = sim(0, true, CellRat.NR_NSA, lte(-90)).copy(service = service)
        fun data(sim: CellularSim) = cellWidgetData(state(sim), now, elapsed, CellWidgetSource.FOREGROUND, false)
        val initial = data(sim)
        val lost = data(sim.copy(service = ServiceBandReport(elapsed + 1, null)))
        assertNull(mergeCellWidget(initial, lost).sims.single().band)
        assertTrue(cellWidgetWriteNow(initial, elapsed, lost, elapsed + 1))
        val newBand = data(sim.copy(service = ServiceBandReport(elapsed, band.copy(number = 20))))
        assertTrue(cellWidgetWriteNow(initial, elapsed, newBand, elapsed + 1))
        val newStandard = data(sim.copy(rat = CellRat.LTE, service = changed, signal = lte(-75)))
        assertEquals(newStandard, mergeCellWidget(initial, newStandard))
        val bandOnly = data(sim.copy(signal = null, service = ServiceBandReport(elapsed, band.copy(number = 20))))
        assertNull(mergeCellWidget(initial, bandOnly).sims.single().dbm)
    }

    @Test fun standardLabels() {
        assertEquals(listOf("4G", "4G+", "5G NSA", "5G SA", "3G", "2G", null),
            listOf(cellStandardLabel(CellRat.LTE, false), cellStandardLabel(CellRat.LTE, true), cellStandardLabel(CellRat.NR_NSA, true),
                cellStandardLabel(CellRat.NR_SA, false), cellStandardLabel(CellRat.UMTS, false), cellStandardLabel(CellRat.GSM, false),
                cellStandardLabel(CellRat.UNKNOWN, false)))
        assertTrue(lteCarrierAggregation(CellNetworkType.LTE_CA, null))
        assertTrue(lteCarrierAggregation(CellNetworkType.LTE, CellOverrideType.LTE_CA))
        assertTrue(lteCarrierAggregation(CellNetworkType.LTE, CellOverrideType.LTE_ADVANCED_PRO))
        assertFalse(lteCarrierAggregation(CellNetworkType.LTE, CellOverrideType.NR_NSA))
    }

    @Test fun valueKindFollowsTheMeasurementRat() {
        val gsm = cellWidgetData(state(sim(0, true, CellRat.GSM, CellSignal(null, null, null, -85, 3, CellRat.GSM))), now, elapsed,
            CellWidgetSource.FOREGROUND, false)
        val view = cellWidgetView(gsm, now, WidgetSizeClass.SQUARE)
        assertEquals(CellSignalMetric.RSSI, view.sims.single().metric)
        assertEquals(-85, view.sims.single().dbm)
        assertEquals(CellQuality.EXCELLENT, view.sims.single().quality, "2G thresholds, not LTE ones")
    }

    @Test fun dataSimFirstAndTwoSimsFromLarge() {
        val d = cellWidgetData(state(sim(0, false, CellRat.LTE, lte(-105)), sim(1, true, CellRat.NR_SA, CellSignal(-85, -10, 20, null, 3, CellRat.NR_SA))),
            now, elapsed, CellWidgetSource.FOREGROUND, false)
        val small = cellWidgetView(d, now, WidgetSizeClass.SMALL)
        assertEquals(listOf(1), small.sims.map { it.slot })
        assertEquals(1, small.moreSims)
        val large = cellWidgetView(d, now, WidgetSizeClass.LARGE)
        assertEquals(listOf(1, 0), large.sims.map { it.slot })
        assertEquals(listOf(WidgetTone.GOOD, WidgetTone.POOR), large.sims.map { it.tone })
        assertEquals(CellWidgetState.FRESH, large.state)
    }

    @Test fun freshnessFollowsTheShownSims() {
        // Revize 69 V4: an outdated data SIM next to a fresh second SIM.
        val both = cellWidgetData(state(sim(1, true, CellRat.LTE, lte(-85)), sim(0, false, CellRat.LTE, lte(-112))),
            now, elapsed, CellWidgetSource.FOREGROUND, false)
        val d = both.copy(sims = both.sims.map { if (it.dataSim) it.copy(atMs = now - CELL_WIDGET_STALE_AFTER_MS - 10_000) else it })
        val small = cellWidgetView(d, now, WidgetSizeClass.SMALL)
        assertEquals(listOf(1), small.sims.map { it.slot })
        assertEquals(CellWidgetState.STALE, small.state, "2×1 shows only the outdated data SIM")
        val large = cellWidgetView(d, now, WidgetSizeClass.LARGE)
        assertEquals(CellWidgetState.FRESH, large.state)
        assertEquals(listOf(CellQuality.NONE, CellQuality.POOR), large.sims.map { it.quality }, "no quality for the outdated SIM")
        assertEquals(WidgetTone.NEUTRAL, large.sims.first().tone)
        // All shown SIMs outdated: STALE keeps their quality, as before.
        val old = both.copy(sims = both.sims.map { it.copy(atMs = now - CELL_WIDGET_STALE_AFTER_MS - 10_000) })
        assertEquals(CellWidgetState.STALE, cellWidgetView(old, now, WidgetSizeClass.LARGE).state)
        assertEquals(CellQuality.GOOD, cellWidgetView(old, now, WidgetSizeClass.LARGE).sims.first().quality)
    }

    // --- Zadání 74 (69 P4): a registered SIM without a signal value stays visible ---

    private fun snapshot(vararg sims: CellularSim, airplane: Boolean = false) =
        cellWidgetData(state(*sims, airplane = airplane), now, elapsed, CellWidgetSource.FOREGROUND, false)

    private fun assertUnavailable(sim: CellWidgetSimView, standard: String, operator: String) {
        assertEquals(listOf<Any?>(standard, operator, null, null, null, null),
            listOf(sim.standard, sim.operator, sim.dbm, sim.rsrqDb, sim.sinrDb, sim.metric))
        assertEquals(CellQuality.NONE, sim.quality)
        assertEquals(WidgetTone.NEUTRAL, sim.tone)
    }

    @Test fun oneRegisteredSimWithoutValueIsShownAsUnavailable() {
        // An RSRQ without RSRP must not give the row a quality or metrics either.
        for (signal in listOf(null, CellSignal(null, -11, 12, null, null, CellRat.LTE))) {
            val d = snapshot(sim(0, true, CellRat.LTE, signal, ageMs = 3_600_000))
            for (size in WidgetSizeClass.entries) {
                val view = cellWidgetView(d, now, size)
                assertEquals(CellWidgetState.FRESH, view.state, "$size")
                assertUnavailable(view.sims.single(), "4G", "Operator 0")
                assertEquals(now, view.sims.single().atMs, "known as of the read, not since the registration")
                assertEquals(0, view.moreSims)
            }
        }
    }

    @Test fun twoRegisteredSimsWithoutValues() {
        val d = snapshot(sim(0, false, CellRat.LTE, null), sim(1, true, CellRat.NR_NSA, null))
        val small = cellWidgetView(d, now, WidgetSizeClass.SMALL)
        assertUnavailable(small.sims.single(), "5G NSA", "Operator 1")
        assertEquals(1, small.moreSims)
        val large = cellWidgetView(d, now, WidgetSizeClass.LARGE)
        assertEquals(listOf(1, 0), large.sims.map { it.slot }, "data SIM first")
        assertEquals(CellWidgetState.FRESH, large.state)
        assertEquals(0, large.moreSims)
    }

    @Test fun dataSimWithoutValueKeepsItsPlaceBeforeAMeasuredSim() {
        val d = snapshot(sim(0, false, CellRat.LTE, lte(-80)), sim(1, true, CellRat.NR_SA, null))
        val small = cellWidgetView(d, now, WidgetSizeClass.SMALL)
        assertUnavailable(small.sims.single(), "5G SA", "Operator 1")
        assertEquals(CellWidgetState.FRESH, small.state)
        assertEquals(1, small.moreSims, "the measured SIM did not fit")
        val large = cellWidgetView(d, now, WidgetSizeClass.LARGE)
        assertEquals(listOf<Int?>(null, -80), large.sims.map { it.dbm })
        assertEquals(listOf(WidgetTone.NEUTRAL, WidgetTone.GOOD), large.sims.map { it.tone })
        assertEquals(0, large.moreSims)
    }

    @Test fun onlyUnregisteredSimsAreNotInTheNetwork() {
        // The operator name comes from the SIM itself, so it does not prove a registration.
        val none = snapshot(sim(0, true, CellRat.UNKNOWN, null), sim(1, false, CellRat.UNKNOWN, null))
        for (size in listOf(WidgetSizeClass.SMALL, WidgetSizeClass.LARGE)) {
            val view = cellWidgetView(none, now, size)
            assertEquals(CellWidgetState.NO_SIGNAL, view.state)
            assertEquals(emptyList(), view.sims)
            assertEquals(0, view.moreSims)
        }
        // One registered SIM is enough; the other is neither shown nor counted.
        val one = cellWidgetView(snapshot(sim(0, true, CellRat.UNKNOWN, null), sim(1, false, CellRat.LTE, null)), now, WidgetSizeClass.SMALL)
        assertEquals(CellWidgetState.FRESH, one.state)
        assertEquals(listOf(1), one.sims.map { it.slot })
        assertEquals(0, one.moreSims)
    }

    @Test fun airplaneHidesSimsWithAndWithoutValues() {
        val d = snapshot(sim(0, true, CellRat.LTE, null), sim(1, false, CellRat.LTE, lte(-80)), airplane = true)
        for (size in listOf(WidgetSizeClass.SMALL, WidgetSizeClass.LARGE)) {
            val view = cellWidgetView(d, now, size)
            assertEquals(CellWidgetState.AIRPLANE, view.state)
            assertEquals(emptyList(), view.sims)
            assertEquals(0, view.moreSims)
        }
    }

    @Test fun smallTapRefreshesUnlessItShowsAValue() {
        val value = snapshot(sim(0, true, CellRat.LTE, lte(-80)))
        // The data SIM has no value; the measured second SIM is not in the 2×1, so it does not decide there.
        val noValue = snapshot(sim(0, false, CellRat.LTE, lte(-80)), sim(1, true, CellRat.LTE, null))
        fun refreshes(data: CellWidgetData?, size: WidgetSizeClass, at: Long = now) = cellWidgetTapRefreshes(cellWidgetView(data, at, size))
        assertFalse(refreshes(value, WidgetSizeClass.SMALL))
        assertTrue(refreshes(noValue, WidgetSizeClass.SMALL))
        assertTrue(refreshes(value, WidgetSizeClass.SMALL, now + CELL_WIDGET_STALE_AFTER_MS + 10_000), "stale")
        assertTrue(refreshes(null, WidgetSizeClass.SMALL), "no data")
        assertTrue(refreshes(snapshot(sim(0, true, CellRat.UNKNOWN, null)), WidgetSizeClass.SMALL), "not in the network")
        // Larger sizes have their own refresh icon; the body opens Přehled.
        for (size in WidgetSizeClass.entries - WidgetSizeClass.SMALL) for (data in listOf(value, noValue, null))
            assertFalse(refreshes(data, size), "$size")
    }

    @Test fun oldReadWithoutValueIsStaleNotFresh() {
        val d = snapshot(sim(0, true, CellRat.LTE, null))
        assertEquals(CellWidgetState.STALE, cellWidgetView(d, now + CELL_WIDGET_STALE_AFTER_MS + 10_000, WidgetSizeClass.SMALL).state)
        // A file of 2.1.1 (no new field) gets the same view after the update.
        val old = CellWidgetCodec.decode("""{"schema":1,"atMs":$now,"source":"FOREGROUND","sims":[{"slot":0,"dataSim":true,"operator":"Operator","rat":"LTE","atMs":$now}]}""")!!
        assertUnavailable(cellWidgetView(old, now, WidgetSizeClass.SMALL).sims.single(), "4G", "Operator")
    }

    @Test fun emptyStates() {
        assertEquals(CellWidgetState.NO_DATA, cellWidgetView(null, now, WidgetSizeClass.LARGE).state)
        assertEquals(CellWidgetState.AIRPLANE,
            cellWidgetView(cellWidgetData(state(airplane = true), now, elapsed, CellWidgetSource.FOREGROUND, false), now, WidgetSizeClass.LARGE).state)
        assertEquals(CellWidgetState.NO_SIM,
            cellWidgetView(cellWidgetData(state(noSim = true), now, elapsed, CellWidgetSource.FOREGROUND, false), now, WidgetSizeClass.LARGE).state)
        assertEquals(CellWidgetState.NO_SIGNAL,
            cellWidgetView(cellWidgetData(state(sim(0, true, CellRat.UNKNOWN, null)), now, elapsed, CellWidgetSource.FOREGROUND, false), now, WidgetSizeClass.LARGE).state)
        val old = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90))), now, elapsed, CellWidgetSource.FOREGROUND, false)
        assertEquals(CellWidgetState.STALE, cellWidgetView(old, now + CELL_WIDGET_STALE_AFTER_MS + 10_000, WidgetSizeClass.LARGE).state)
        assertEquals(CellWidgetState.STALE, cellWidgetView(old, now - 3_600_000, WidgetSizeClass.LARGE).state, "time in the future")
    }

    @Test fun phoneStateHintOnlyWithRoomAndOneSim() {
        val d = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90))), now, elapsed, CellWidgetSource.FOREGROUND, askPhoneState = true)
        assertTrue(cellWidgetView(d, now, WidgetSizeClass.LARGE).askPhoneState)
        assertFalse(cellWidgetView(d, now, WidgetSizeClass.SQUARE).askPhoneState)
        assertFalse(cellWidgetView(d.copy(askPhoneState = false), now, WidgetSizeClass.TALL).askPhoneState)
    }

    @Test fun mergeKeepsAnOlderValueWithItsOwnTime() {
        val before = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90), ageMs = 10_000)), now, elapsed, CellWidgetSource.FOREGROUND, false)
        val next = cellWidgetData(state(sim(0, true, CellRat.LTE, null, ageMs = 0)), now + 60_000, elapsed + 60_000, CellWidgetSource.WIDGET_REFRESH, false)
        val merged = mergeCellWidget(before, next).sims.single()
        assertEquals(-90, merged.dbm)
        assertEquals(now - 10_000, merged.atMs)
        val fresh = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-70), ageMs = 0)), now + 60_000, elapsed + 60_000, CellWidgetSource.WIDGET_REFRESH, false)
        assertEquals(-70, mergeCellWidget(before, fresh).sims.single().dbm)
    }

    @Test fun throttleWritesStructureAtOnceValuesEvery30s() {
        val a = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-90))), now, elapsed, CellWidgetSource.FOREGROUND, false)
        val b = cellWidgetData(state(sim(0, true, CellRat.LTE, lte(-93))), now, elapsed, CellWidgetSource.FOREGROUND, false)
        val c = cellWidgetData(state(sim(0, true, CellRat.NR_NSA, lte(-93))), now, elapsed, CellWidgetSource.FOREGROUND, false)
        assertTrue(cellWidgetWriteNow(null, null, a, elapsed))
        assertFalse(cellWidgetWriteNow(a, elapsed, b, elapsed + 5_000))
        assertTrue(cellWidgetWriteNow(a, elapsed, b, elapsed + CELL_WIDGET_WRITE_INTERVAL_MS))
        assertTrue(cellWidgetWriteNow(a, elapsed, c, elapsed + 5_000), "standard changed")
    }

    // --- Public IP ---

    @Test fun publicIpProviderIsShortenedNotDropped() {
        val d = publicIpWidgetData(now, "203.0.113.7", "2001:db8::7", 64500, "P".repeat(80), NetKind.WIFI)
        assertEquals(PUBLIC_IP_WIDGET_PROVIDER_MAX, d.provider!!.length)
        assertEquals(d, PublicIpWidgetCodec.decode(PublicIpWidgetCodec.encode(d)))
    }

    @Test fun publicIpRejectsPrivateOrForeignValues() {
        assertNull(publicIpWidgetData(now, "192.168.1.1", null, null, null, null).v4)
        assertNull(publicIpWidgetData(now, "2001:db8::1", null, null, null, null).v4, "wrong family")
        val good = PublicIpWidgetCodec.encode(publicIpWidgetData(now, "203.0.113.7", null, 64500, "EXAMPLE-AS", NetKind.CELLULAR))
        assertNull(PublicIpWidgetCodec.decode(good.replace("203.0.113.7", "10.0.0.1")))
        assertNull(PublicIpWidgetCodec.decode(good.replace("CELLULAR", "MARS")))
        assertNull(PublicIpWidgetCodec.decode(good.replace("\"schema\":1", "\"schema\":9")))
    }

    @Test fun failedRefreshKeepsTheOldAddressWithItsOwnAge() {
        val ok = publicIpWidgetData(now, "203.0.113.7", null, 64500, "EXAMPLE-AS", NetKind.WIFI)
        val failed = publicIpWidgetFailed(ok, now + 120_000)
        val view = publicIpWidgetView(failed, true, now + 130_000, WidgetSizeClass.LARGE, false)
        assertEquals(PublicIpWidgetState.READY, view.state)
        assertEquals(now, view.atMs)
        assertEquals(now + 120_000, view.failedAtMs)
        assertEquals(PublicIpWidgetState.FAILED, publicIpWidgetView(publicIpWidgetFailed(null, now), true, now, WidgetSizeClass.LARGE, false).state)
        assertNull(publicIpWidgetView(publicIpWidgetData(now + 200_000, "203.0.113.8", null, null, null, null), true, now, WidgetSizeClass.LARGE, false).failedAtMs)
    }

    @Test fun olderLookupResultNeverReplacesANewerWidgetResult() {
        // Review of S3: the widget refreshed at now+5 min (203.0.113.8); Přehled then hands over its cached result from now.
        val cached = publicIpWidgetData(now, "203.0.113.7", null, 64500, "EXAMPLE-AS", NetKind.WIFI)
        val widget = publicIpWidgetData(now + 300_000, "203.0.113.8", null, 64500, "EXAMPLE-AS", NetKind.CELLULAR)
        assertEquals(widget, mergePublicIpWidget(widget, cached, now + 310_000))
        // A later failed refresh stays recorded when the older cached result arrives.
        val failedLater = publicIpWidgetFailed(widget, now + 400_000)
        assertEquals(failedLater, mergePublicIpWidget(failedLater, cached, now + 410_000))
        // Stored addresses older than the result, failure after it: new addresses, failure kept.
        val failedOnly = publicIpWidgetFailed(publicIpWidgetData(now - 600_000, "203.0.113.9", null, null, null, null), now + 60_000)
        val merged = mergePublicIpWidget(failedOnly, cached, now + 70_000)
        assertEquals("203.0.113.7", merged.v4)
        assertEquals(now, merged.atMs)
        assertEquals(now + 60_000, merged.failedAtMs)
        // A newer result replaces the addresses and clears an older failure.
        val newer = publicIpWidgetData(now + 500_000, "203.0.113.10", null, null, null, null)
        assertEquals(newer, mergePublicIpWidget(failedLater, newer, now + 510_000))
        assertEquals(cached, mergePublicIpWidget(null, cached, now))
    }

    @Test fun clockSetBackDoesNotFreezeThePublicIp() {
        // Review of S3: stored at 10:00, the clock then moved back an hour. A result at 09:00 (now) must be taken.
        val tenOClock = publicIpWidgetData(now + 3_600_000, "203.0.113.7", null, null, null, null)
        val nine = publicIpWidgetData(now, "203.0.113.8", null, null, null, null)
        assertEquals(nine, mergePublicIpWidget(tenOClock, nine, now))
        // The same with a future failure: ignored, not kept on the new result.
        assertNull(mergePublicIpWidget(publicIpWidgetFailed(tenOClock, now + 3_600_000), nine, now).failedAtMs)
        // Within the tolerance the order still holds (Přehled's cache stays older than a widget refresh).
        val justNow = publicIpWidgetData(now + 30_000, "203.0.113.9", null, null, null, null)
        assertEquals(justNow, mergePublicIpWidget(justNow, nine, now))
        // The widget's own tap is new by definition, whatever the stored time says.
        val tap = publicIpWidgetData(now - 1_000, "203.0.113.10", null, null, null, null)
        assertEquals(tap, mergePublicIpWidget(justNow, tap, now, fresh = true))
        assertNull(mergePublicIpWidget(publicIpWidgetFailed(justNow, now + 20_000), tap, now, fresh = true).failedAtMs)
    }

    @Test fun publicIpLookupOffAndLockscreenShowNothing() {
        val d = publicIpWidgetData(now, "203.0.113.7", "2001:db8::7", 64500, "EXAMPLE-AS", NetKind.WIFI)
        val off = publicIpWidgetView(d, lookupEnabled = false, now, WidgetSizeClass.TALL, lockscreen = false)
        assertEquals(PublicIpWidgetState.LOOKUP_OFF, off.state)
        assertNull(off.primary)
        val locked = publicIpWidgetView(d, true, now, WidgetSizeClass.TALL, lockscreen = true)
        assertEquals(PublicIpWidgetState.LOCKSCREEN, locked.state)
        assertNull(locked.primary)
        assertNull(locked.provider)
    }

    @Test fun publicIpRowsBySize() {
        val d = publicIpWidgetData(now, "203.0.113.7", "2001:db8::7", 64500, "EXAMPLE-AS", NetKind.WIFI)
        fun rows(size: WidgetSizeClass) = publicIpWidgetView(d, true, now, size, false).rows
        assertEquals(emptyList(), rows(WidgetSizeClass.SMALL))
        assertEquals(listOf(PublicIpRow.PROVIDER), rows(WidgetSizeClass.SQUARE))
        assertEquals(listOf(PublicIpRow.PROVIDER, PublicIpRow.IPV6), rows(WidgetSizeClass.LARGE))
        assertEquals(listOf(PublicIpRow.PROVIDER, PublicIpRow.IPV6, PublicIpRow.NETWORK), rows(WidgetSizeClass.TALL))
        val v6only = publicIpWidgetView(publicIpWidgetData(now, null, "2001:db8::7", null, null, null), true, now, WidgetSizeClass.TALL, false)
        assertEquals("2001:db8::7", v6only.primary)
        assertEquals(IpFamily.V6, v6only.primaryFamily)
        assertEquals(emptyList(), v6only.rows)
        assertTrue(publicIpWidgetView(d, true, now + PUBLIC_IP_WIDGET_STALE_AFTER_MS + 1, WidgetSizeClass.LARGE, false).stale)
    }

    @Test fun copyAndShorten() {
        assertEquals("203.0.113.7", publicIpCopyText(publicIpWidgetData(now, "203.0.113.7", "2001:db8::7", null, null, null)))
        assertEquals("2001:db8::7", publicIpCopyText(publicIpWidgetData(now, null, "2001:db8::7", null, null, null)))
        assertNull(publicIpCopyText(null))
        assertEquals("2001:db8:85a3…", shortenIpv6("2001:db8:85a3:0:0:8a2e:370:7334", 15))
        assertEquals("2001:db8::7", shortenIpv6("2001:db8::7", 15))
    }

    @Test fun actionUrisAreStrict() {
        val text = netWidgetActionData(NetWidgetKind.PUBLIC_IP, NetWidgetAction.COPY, 42)
        assertEquals(NetWidgetActionData(NetWidgetKind.PUBLIC_IP, NetWidgetAction.COPY, 42), parseNetWidgetActionData(text))
        assertEquals(NetWidgetActionData(NetWidgetKind.CELL, NetWidgetAction.REFRESH, 7),
            parseNetWidgetActionData(netWidgetActionData(NetWidgetKind.CELL, NetWidgetAction.REFRESH, 7)))
        for (bad in listOf(null, "", "netkit-widget://cell/copy/7", "netkit-widget://cell/refresh/0", "netkit-widget://cell/refresh/-1",
            "netkit-widget://cell/refresh/7/x", "netkit-widget://wifi/refresh/7", "https://cell/refresh/7", "netkit-widget://cell/refresh/99999999999")) {
            assertNull(parseNetWidgetActionData(bad), bad)
        }
    }
}
