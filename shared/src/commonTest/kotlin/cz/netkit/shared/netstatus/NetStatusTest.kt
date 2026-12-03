package cz.netkit.shared.netstatus

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Zadání 37 AC-001 (snapshot: serialization, throttling, SSID and public IP rules) and the common part
 * of AC-002 (refresh: radio only, SSID untouched, deadline). Synthetic SSIDs and documentation addresses only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NetStatusTest {
    private val t0 = 1_800_000_000_000L
    private val allowed = NetStatusPrivacy(locationGranted = true, publicIpLookupEnabled = true)

    /** In-memory store counting the writes that changed the data, like the file store. */
    private class Store(var data: NetStatusData = NetStatusData(), var updateGate: (suspend () -> Unit)? = null) : NetStatusStore {
        private val mutex = Mutex()
        val writes = mutableListOf<Pair<Long, NetStatusData>>()
        var clock: () -> Long = { 0 }
        override suspend fun read() = mutex.withLock { data }
        override suspend fun update(transform: (NetStatusData) -> NetStatusData): NetStatusData = mutex.withLock {
            updateGate?.invoke()
            transform(data).also { if (it != data) { writes += clock() to it; data = it } }
        }
    }

    private fun TestScope.recorder(store: Store, privacy: () -> NetStatusPrivacy = { allowed }, redraws: MutableList<NetStatusData> = mutableListOf()) =
        NetStatusRecorder(this, store, { privacy() }, { currentTime }, { wallNow }, { redraws += it }).also { store.clock = { currentTime } }

    /** Wall clock of the recorder; tests move it backwards to simulate a clock change. */
    private var wallNow = t0 + 3_600_000

    private fun radio(at: Long, rssi: Int = -60, frequency: Int = 5180) =
        netStatusRadio(at, frequency, rssi, 866, 780, NetStatusRadioSource.FOREGROUND)

    // --- Serialization -----------------------------------------------------------------------------

    @Test fun roundTripKeepsEveryPart() {
        val data = NetStatusData(
            settings = NetStatusSettings(showSsid = true, showPublicIp = true),
            radio = radio(t0), width = NetStatusWidth(t0, 5180, 80), gateway = NetStatusGateway(t0, 2.5),
            speed = NetStatusSpeed(t0 - 1000, 412.5, 98.1, 11.0), ssid = NetStatusLabel(t0, "TestNet-5G"),
            publicIp = NetStatusLabel(t0, "203.0.113.7"),
        )
        assertEquals(data, NetStatusCodec.decode(NetStatusCodec.encode(data)))
        // Defaults: both options off.
        assertEquals(NetStatusSettings(false, false), NetStatusCodec.decode("""{"schema":1}""").settings)
    }

    @Test fun decodeIsStrict() {
        for (text in listOf("", "[]", "{}", """{"schema":2}""", """{"schema":1,"radio":{"atMs":1,"wifi":true,"rssiDbm":40}}""",
            """{"schema":1,"publicIp":{"atMs":1,"value":"192.168.1.1"}}""", """{"schema":1,"publicIp":{"atMs":1,"value":"example.com"}}""",
            """{"schema":1,"ssid":{"atMs":1,"value":"${"x".repeat(33)}"}}""", """{"schema":1,"gateway":{"atMs":0,"latencyMs":1}}""",
            """{"schema":1,"radio":{"atMs":1,"wifi":false,"rssiDbm":-50}}""", "{" + " ".repeat(NET_STATUS_MAX_BYTES) + "}")) {
            assertFailsWith<NetStatusCorrupt>(text.take(60)) { NetStatusCodec.decode(text) }
        }
    }

    @Test fun encodeDropsInvalidParts() {
        val text = NetStatusCodec.encode(NetStatusData(gateway = NetStatusGateway(t0, Double.NaN), ssid = NetStatusLabel(t0, "a\u0000b"),
            publicIp = NetStatusLabel(t0, "10.0.0.1"), radio = radio(t0)))
        val back = NetStatusCodec.decode(text)
        assertNull(back.gateway); assertNull(back.ssid); assertNull(back.publicIp); assertNotNull(back.radio)
    }

    // --- Throttling ---------------------------------------------------------------------------------

    @Test fun foregroundWritesAtMostOncePer30Seconds() = runTest {
        val store = Store()
        val recorder = recorder(store)
        // Přehled at 1 Hz for 95 s.
        for (second in 0 until 95) {
            recorder.offer(NetStatusPatch(radio = radio(t0 + second * 1000L, rssi = -40 - second % 50)))
            advanceTimeBy(1_000)
        }
        advanceUntilIdle()
        val times = store.writes.map { it.first }
        assertEquals(listOf(0L, 30_000L, 60_000L, 90_000L, 120_000L), times)
        times.zipWithNext().forEach { (a, b) -> assertTrue(b - a >= NET_STATUS_WRITE_INTERVAL_MS) }
        // The trailing write carries the newest offered values.
        assertEquals(t0 + 94_000, store.data.radio?.atMs)
    }

    @Test fun speedResultInsideTheWindowIsWrittenAtOnce() = runTest {
        // Zadání 55: a finished speed test is a new fact for the widget, not a 1 Hz reading.
        val store = Store()
        val recorder = recorder(store)
        recorder.offer(NetStatusPatch(radio = radio(t0)))
        runCurrent()
        advanceTimeBy(5_000)
        recorder.offer(NetStatusPatch(speed = NetStatusSpeed(t0 + 5_000, 300.0, 50.0, 12.0)))
        runCurrent()
        assertEquals(2, store.writes.size)
        assertEquals(300.0, store.data.speed?.downloadMbps)
        assertEquals(5_000L, store.writes[1].first)
    }

    // --- Zadání 55: SSID / public IP missing on the widget (oprava) --------------------------------

    /**
     * The cause on the phone: Přehled offers the first link at once (one write), the public IP arrives ~1 s
     * later and an SSID only after the location-aware callback. Both used to wait for the 30 s trailing write;
     * leaving Přehled earlier let HyperOS freeze/kill the cached process and the values never reached the file.
     */
    @Test fun publicIpAndLateSsidAreWrittenAtOnceNotAfterTheInterval() = runTest {
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true, showPublicIp = true)))
        val recorder = recorder(store)
        recorder.offer(NetStatusPatch(radio = radio(t0), ssid = NetStatusSsidReport(t0, null)))
        runCurrent()
        assertEquals(1, store.writes.size)
        assertNull(store.data.ssid)
        advanceTimeBy(1_000)
        recorder.offer(NetStatusPatch(publicIp = NetStatusLabel(t0 + 1_000, "198.51.100.20", "EXAMPLE-AS")))
        runCurrent()
        assertEquals("198.51.100.20", store.data.publicIp?.value, "public IP must not wait 30 s")
        assertEquals("EXAMPLE-AS", store.data.publicIp?.detail)
        advanceTimeBy(1_000)
        recorder.offer(ssidPatch(t0 + 2_000))
        runCurrent()
        assertEquals("TestNet", store.data.ssid?.value, "an SSID that appeared after the first tick must not wait 30 s")
        assertTrue(store.writes.all { it.first <= 2_000L })
        // The same SSID on the next 1 Hz ticks is throttled again (no write per second).
        val before = store.writes.size
        for (i in 3..20) { advanceTimeBy(1_000); recorder.offer(ssidPatch(t0 + i * 1_000L)) }
        runCurrent()
        assertEquals(before, store.writes.size)
    }

    @Test fun ssidWithTheOptionOffNeverForcesAWrite() = runTest {
        val store = Store()
        val recorder = recorder(store)
        recorder.offer(ssidPatch(t0))
        runCurrent()
        for (i in 1..10) { advanceTimeBy(1_000); recorder.offer(ssidPatch(t0 + i * 1_000L)) }
        runCurrent()
        assertEquals(1, store.writes.size)
    }

    @Test fun flushWritesPendingValuesWithoutWaiting() = runTest {
        val store = Store()
        val recorder = recorder(store)
        recorder.offer(NetStatusPatch(radio = radio(t0, rssi = -60)))
        runCurrent()
        advanceTimeBy(2_000)
        recorder.offer(NetStatusPatch(radio = radio(t0 + 2_000, rssi = -45)))
        runCurrent()
        assertEquals(-60, store.data.radio?.rssiDbm, "throttled")
        recorder.flush()
        runCurrent()
        assertEquals(-45, store.data.radio?.rssiDbm)
        assertEquals(2_000L, store.writes.last().first)
    }

    @Test fun urgentRules() {
        val last = NetStatusData(settings = NetStatusSettings(showSsid = true, showPublicIp = true), radio = radio(t0),
            ssid = NetStatusLabel(t0, "TestNet"), publicIp = NetStatusLabel(t0, "198.51.100.20"),
            cell = NetStatusCell(t0, "Operator", "LTE", -95))
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(radio = radio(t0)), null), "first write of the process")
        assertTrue(!isUrgentNetStatusPatch(NetStatusPatch(radio = radio(t0 + 1_000, rssi = -70)), last), "1 Hz signal")
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(radio = radio(t0 + 1_000, frequency = 2437)), last), "channel change")
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(radio = NetStatusRadio(t0 + 1_000, wifi = false)), last), "Wi-Fi lost")
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(ssid = NetStatusSsidReport(t0, "Other")), last))
        assertTrue(!isUrgentNetStatusPatch(NetStatusPatch(ssid = NetStatusSsidReport(t0, "TestNet")), last))
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(publicIp = NetStatusLabel(t0, "198.51.100.21")), last))
        assertTrue(!isUrgentNetStatusPatch(NetStatusPatch(publicIp = NetStatusLabel(t0, "198.51.100.21")),
            last.copy(settings = NetStatusSettings())), "option off: nothing to show")
        assertTrue(!isUrgentNetStatusPatch(NetStatusPatch(cell = NetStatusCell(t0 + 1, "Operator", "LTE", -90)), last))
        assertTrue(isUrgentNetStatusPatch(NetStatusPatch(cell = NetStatusCell(t0 + 1, "Operator", "NR_NSA", -90)), last))
        assertTrue(!isUrgentNetStatusPatch(NetStatusPatch(cell = NetStatusCell(t0 + 1, "Operator", "BOGUS", -90)), last), "invalid never urgent")
    }

    @Test fun cellAndProviderRoundTripAndValidation() {
        val data = NetStatusData(cell = NetStatusCell(t0, "Operator CZ", "NR_NSA", -97, -11, 14),
            publicIp = NetStatusLabel(t0, "198.51.100.20", "EXAMPLE-AS Example s.r.o."))
        assertEquals(data, NetStatusCodec.decode(NetStatusCodec.encode(data)))
        for (bad in listOf(NetStatusCell(t0, rat = "XX"), NetStatusCell(t0, dbm = 5), NetStatusCell(t0, operator = "a\u0001"),
            NetStatusCell(t0, operator = "x".repeat(NET_STATUS_OPERATOR_MAX + 1)))) assertNull(NetStatusCodec.decode(NetStatusCodec.encode(NetStatusData(cell = bad))).cell)
        assertNull(NetStatusCodec.decode(NetStatusCodec.encode(NetStatusData(ssid = NetStatusLabel(t0, "Net", "detail")))).ssid)
        // A 2.0 file (no cell, no provider) still reads.
        assertNull(NetStatusCodec.decode("""{"schema":1,"publicIp":{"atMs":1,"value":"198.51.100.20"}}""").publicIp?.detail)
    }

    @Test fun longProviderIsCutNotTheWholePublicIpDropped() = runTest {
        // Revize S1 (P2): the lookup's provider may have up to 80 chars, the file at most 64. Unnormalised, the
        // validation dropped the whole part, address included.
        val long = "A".repeat(80)
        val raw = NetStatusLabel(t0, "203.0.113.7", long)
        assertFalse(validPublicIp(raw), "precondition: the raw lookup result is invalid as stored")
        val label = netStatusPublicIp(t0, "203.0.113.7", "  $long  ")
        assertEquals(NET_STATUS_PROVIDER_MAX, label.detail?.length)
        assertTrue(validPublicIp(label))
        assertNull(netStatusPublicIp(t0, "203.0.113.7", "   ").detail)
        assertNull(netStatusPublicIp(t0, "203.0.113.7", null).detail)
        val store = Store(NetStatusData(settings = NetStatusSettings(showPublicIp = true)))
        // TestNG shares one instance between tests: the wall clock is read, never moved here.
        recorder(store).applyNow(NetStatusPatch(publicIp = netStatusPublicIp(wallNow, "203.0.113.7", long)))
        assertEquals("203.0.113.7", store.data.publicIp?.value)
        assertEquals("A".repeat(NET_STATUS_PROVIDER_MAX), store.data.publicIp?.detail)
    }

    @Test fun olderPartNeverOverwritesNewerOne() = runTest {
        val store = Store(NetStatusData(radio = netStatusRadio(t0 + 10_000, 2437, -50, null, null, NetStatusRadioSource.WIDGET_REFRESH)))
        recorder(store).offer(NetStatusPatch(radio = radio(t0)))
        advanceUntilIdle()
        assertEquals(NetStatusRadioSource.WIDGET_REFRESH, store.data.radio?.source)
        assertEquals(t0 + 10_000, store.data.radio?.atMs)
    }

    @Test fun redrawOnlyAfterAChange() = runTest {
        val store = Store()
        val redraws = mutableListOf<NetStatusData>()
        val recorder = recorder(store, redraws = redraws)
        recorder.enforcePrivacy()
        assertEquals(0, redraws.size)
        recorder.offer(NetStatusPatch(radio = radio(t0)))
        advanceUntilIdle()
        assertEquals(1, redraws.size)
    }

    // --- SSID ---------------------------------------------------------------------------------------

    private fun ssidPatch(at: Long, value: String? = "TestNet") = NetStatusPatch(radio = radio(at), ssid = NetStatusSsidReport(at, value))

    @Test fun ssidIsNotStoredWithTheOptionOff() = runTest {
        val store = Store()
        recorder(store).offer(ssidPatch(t0))
        advanceUntilIdle()
        assertNull(store.data.ssid)
        assertNotNull(store.data.radio)
    }

    @Test fun ssidIsStoredWithOptionAndLocationAndDeletedWhenTheOptionGoesOff() = runTest {
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true)))
        val recorder = recorder(store)
        recorder.offer(ssidPatch(t0))
        advanceUntilIdle()
        assertEquals("TestNet", store.data.ssid?.value)
        recorder.update { it.copy(settings = it.settings.copy(showSsid = false)) }
        assertNull(store.data.ssid)
        assertNull(NetStatusCodec.decode(NetStatusCodec.encode(store.data)).ssid)
    }

    @Test fun ssidIsDeletedWhenLocationIsMissing() = runTest {
        var privacy = allowed
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true)))
        val recorder = recorder(store, privacy = { privacy })
        recorder.offer(ssidPatch(t0))
        advanceUntilIdle()
        assertNotNull(store.data.ssid)
        // Location revoked: the check at app start / widget update removes it.
        privacy = privacy.copy(locationGranted = false)
        recorder.enforcePrivacy()
        assertNull(store.data.ssid)
        // And a foreground reading without location never stores one.
        recorder.offer(ssidPatch(t0 + 60_000))
        advanceUntilIdle()
        assertNull(store.data.ssid)
    }

    @Test fun readingWithoutSsidClearsTheStoredOne() = runTest {
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true), ssid = NetStatusLabel(t0, "OldNet")))
        recorder(store).offer(ssidPatch(t0 + 1_000, value = null))
        advanceUntilIdle()
        assertNull(store.data.ssid)
    }

    // --- Public IP ----------------------------------------------------------------------------------

    @Test fun publicIpIsNotStoredWhileLookupIsDisabled() = runTest {
        val store = Store(NetStatusData(settings = NetStatusSettings(showPublicIp = true)))
        val recorder = recorder(store, privacy = { allowed.copy(publicIpLookupEnabled = false) })
        recorder.offer(NetStatusPatch(publicIp = NetStatusLabel(t0, "198.51.100.20")))
        advanceUntilIdle()
        assertNull(store.data.publicIp)
    }

    @Test fun publicIpNeedsTheOptionAndIsDeletedWhenLookupGoesOff() = runTest {
        var privacy = allowed
        val store = Store()
        val recorder = recorder(store, privacy = { privacy })
        recorder.offer(NetStatusPatch(publicIp = NetStatusLabel(t0, "198.51.100.20")))
        advanceUntilIdle()
        assertNull(store.data.publicIp, "option off by default")
        recorder.update { it.copy(settings = NetStatusSettings(showPublicIp = true)) }
        recorder.offer(NetStatusPatch(publicIp = NetStatusLabel(t0 + 40_000, "2001:db8::20")))
        advanceUntilIdle()
        assertEquals("2001:db8::20", store.data.publicIp?.value)
        privacy = privacy.copy(publicIpLookupEnabled = false)
        recorder.enforcePrivacy()
        assertNull(store.data.publicIp)
    }

    // --- Revize kolo 1 ------------------------------------------------------------------------------------

    @Test fun deletionAfterRevocationIsNeverOverwrittenByAWriteThatCheckedEarlier() = runTest {
        // The writer reads "lookup on" and stalls; meanwhile the lookup is switched off and the copy deleted.
        var lookup = true
        var first = true
        val stall = CompletableDeferred<Unit>()
        val store = Store(NetStatusData(settings = NetStatusSettings(showPublicIp = true)))
        val recorder = NetStatusRecorder(this, store, {
            val read = allowed.copy(publicIpLookupEnabled = lookup)
            if (first) { first = false; stall.await() }
            read
        }, { currentTime }, { wallNow }, { })
        recorder.offer(NetStatusPatch(publicIp = NetStatusLabel(t0, "198.51.100.20")))
        runCurrent()
        lookup = false
        val deletion = launch { recorder.update { it.copy(publicIp = null) } }
        runCurrent()
        assertTrue(deletion.isActive, "the deletion waits for the write that already checked privacy")
        // Before the fix the stalled writer stored the address after the deletion with its stale "lookup on".
        stall.complete(Unit)
        advanceUntilIdle()
        assertNull(store.data.publicIp)
        assertNull(store.writes.lastOrNull()?.second?.publicIp)
    }

    @Test fun laterOfferWinsEvenWithAnEarlierWallTime() = runTest {
        // Clock moved backwards between two offers inside one throttle window: the later offer is written.
        val store = Store()
        val recorder = recorder(store)
        recorder.offer(NetStatusPatch(radio = radio(t0)))
        runCurrent()
        recorder.offer(NetStatusPatch(radio = radio(t0 + 10_000, rssi = -70)))
        advanceTimeBy(5_000)
        recorder.offer(NetStatusPatch(radio = radio(t0 + 5_000, rssi = -45)))
        advanceUntilIdle()
        assertEquals(-45, store.data.radio?.rssiDbm)
    }

    @Test fun futurePartsAfterAClockChangeAreReplaced() = runTest {
        // Snapshot written before the clock went back by a day: every part lies in the future now.
        val future = wallNow + 86_400_000
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true), radio = radio(future, rssi = -80),
            gateway = NetStatusGateway(future, 9.0), ssid = NetStatusLabel(future, "OldNet")))
        val recorder = recorder(store)
        assertEquals(NetStatusState.STALE, netStatusView(store.data, wallNow, cz.netkit.shared.widget.WidgetSizeClass.LARGE, false).state)
        recorder.offer(ssidPatch(wallNow, value = "TestNet").copy(radio = radio(wallNow, rssi = -55)))
        advanceUntilIdle()
        assertEquals(-55, store.data.radio?.rssiDbm)
        assertEquals("TestNet", store.data.ssid?.value)
        assertNull(store.data.gateway, "an untrusted future gateway value is dropped")
        assertEquals(NetStatusState.FRESH, netStatusView(store.data, wallNow, cz.netkit.shared.widget.WidgetSizeClass.LARGE, false).state)
        // The refresh tap replaces a future radio part as well (it used to report UPDATED and keep it).
        val again = Store(NetStatusData(radio = radio(future)))
        assertEquals(NetStatusRefreshResult.UPDATED, refreshNetStatus({ NetStatusRadioReading(2412, -48, 72, 72) }, recorder(again), { wallNow }))
        assertEquals(wallNow, again.data.radio?.atMs)
        assertEquals(-48, again.data.radio?.rssiDbm)
        // A part measured within the tolerance is still ordered normally.
        assertTrue(NET_STATUS_FUTURE_TOLERANCE_MS > 0)
    }

    // --- Refresh (AC-002, common part) ----------------------------------------------------------------

    @Test fun refreshUpdatesRadioOnlyAndKeepsSsid() = runTest {
        val ssid = NetStatusLabel(t0, "TestNet")
        val store = Store(NetStatusData(settings = NetStatusSettings(showSsid = true), radio = radio(t0, rssi = -70, frequency = 2412),
            ssid = ssid, gateway = NetStatusGateway(t0, 3.0)))
        val recorder = recorder(store)
        val started = currentTime
        val result = refreshNetStatus({ NetStatusRadioReading(5500, -48, 1200, 960) }, recorder, { t0 + 600_000 })
        assertEquals(NetStatusRefreshResult.UPDATED, result)
        assertTrue(currentTime - started < 10_000)
        val radio = assertNotNull(store.data.radio)
        assertEquals(-48, radio.rssiDbm); assertEquals(5500, radio.frequencyMhz); assertEquals(NetStatusRadioSource.WIDGET_REFRESH, radio.source)
        val view = netStatusView(store.data, t0 + 600_000, cz.netkit.shared.widget.WidgetSizeClass.LARGE, lockscreen = false)
        assertEquals(100, view.channel)
        // SSID is not touched by the refresh: same value and time, shown with its own (older) time.
        assertEquals(ssid, store.data.ssid)
        assertEquals(t0, view.ssid?.ownTimeMs)
        assertEquals(3.0, store.data.gateway?.latencyMs)
    }

    @Test fun refreshWithoutWifiStoresNoWifi() = runTest {
        val store = Store(NetStatusData(radio = radio(t0)))
        assertEquals(NetStatusRefreshResult.NO_WIFI, refreshNetStatus({ null }, recorder(store), { t0 + 1_000 }))
        assertEquals(false, store.data.radio?.wifi)
    }

    @Test fun hangingReaderEndsWithinTheDeadlineAndChangesNothing() = runTest {
        val before = NetStatusData(radio = radio(t0))
        val store = Store(before)
        val started = currentTime
        assertEquals(NetStatusRefreshResult.TIMEOUT, refreshNetStatus({ awaitCancellation() }, recorder(store), { t0 + 1 }))
        assertEquals(NET_STATUS_REFRESH_READ_MS, currentTime - started)
        assertEquals(before, store.data)
    }

    @Test fun hangingStoreEndsWithinTheDeadline() = runTest {
        val store = Store(NetStatusData(), updateGate = { awaitCancellation() })
        val started = currentTime
        assertEquals(NetStatusRefreshResult.TIMEOUT, refreshNetStatus({ NetStatusRadioReading(2412, -50, 72, 72) }, recorder(store), { t0 }))
        assertEquals(NET_STATUS_REFRESH_BUDGET_MS, currentTime - started)
        assertTrue(NET_STATUS_REFRESH_BUDGET_MS < 10_000)
    }

    @Test fun failingReaderIsReported() = runTest {
        val store = Store()
        assertEquals(NetStatusRefreshResult.FAILED, refreshNetStatus({ error("binder") }, recorder(store), { t0 }))
        assertTrue(store.writes.isEmpty())
    }
}
