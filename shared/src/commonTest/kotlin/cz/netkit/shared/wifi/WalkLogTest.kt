package cz.netkit.shared.wifi

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Zadání 38 AC-004: walk recorder in virtual time (elapsed milliseconds are plain numbers). */
class WalkLogTest {
    private val a = "02:00:00:00:38:0a"
    private val b = "02:00:00:00:38:0b"

    @Test fun recordsSamplesEventsMarksAndSummary() {
        val recorder = WalkRecorder()
        val roaming = RoamingDetector()
        recorder.start(elapsedMs = 100_000, epochMs = 1_796_083_200_000)
        var lost = 0
        for (second in 0 until 20) {
            val t = 100_000L + second * 1_000
            val bssid = if (second < 10) a else b
            val channel = if (second < 5) 1 else if (second < 10) 6 else 11 // channel change on AP a at 5 s
            val isLost = second == 3 || second == 4
            if (isLost) lost++
            recorder.observeGateway(t, if (isLost) null else 2.5 + second, isLost)
            val roam = roaming.observe(t, bssid, 2407 + channel * 5)
            assertTrue(recorder.sample(t, -50 - second, bssid, channel, 433, 390, roam))
            // A second reading within the same second is not a new sample.
            assertFalse(recorder.sample(t + 200, -99, bssid, channel, 1, 1))
        }
        assertEquals(WalkMarkResult.ADDED, recorder.mark(112_500, "  Kuchyň,\n2. patro  "))
        assertEquals(WalkMarkResult.EMPTY, recorder.mark(112_600, " \t "))
        assertEquals(WalkMarkResult.TOO_LONG, recorder.mark(112_700, "x".repeat(WALK_MARK_MAX_LENGTH + 1)))
        assertEquals(WalkMarkResult.ADDED, recorder.mark(112_800, "x".repeat(WALK_MARK_MAX_LENGTH)))
        recorder.stop(120_000, WalkStopReason.USER)
        assertEquals(WalkStatus.STOPPED, recorder.status)
        assertFalse(recorder.sample(121_000, -50, a, 1, 1, 1))
        assertEquals(WalkMarkResult.NOT_RECORDING, recorder.mark(121_000, "late"))

        val log = recorder.snapshot(500_000)
        val summary = log.summary!!
        assertEquals(20_000, summary.durationMs)
        assertEquals(20, summary.samples)
        assertEquals(1, summary.roamings)
        assertEquals(1, summary.channelChanges) // 1 → 6 on a; the 6 → 11 jump comes with the roam to b
        assertEquals(2, summary.marks)
        assertEquals(-69, summary.minRssiDbm)
        assertEquals(20, summary.gatewaySent)
        assertEquals(2, summary.gatewayLost)
        assertEquals(WalkStopReason.USER, summary.stopReason)
        assertEquals("Kuchyň, 2. patro", log.events.single { it.elapsedMs == 112_500L }.detail)
        assertEquals("$a → $b", log.events.single { it.kind == WalkEventKind.ROAMING }.detail)
        // Gateway echo attached to its sample: lost at 3 s, value at 2 s.
        assertTrue(log.samples[3].gatewayLost)
        assertNull(log.samples[3].gatewayMs)
        assertEquals(4.5, log.samples[2].gatewayMs)
    }

    /** Codex revize kolo 1 (P2): a timeout completes after the sample of its second and must still show up. */
    @Test fun asyncTimeoutLandsOnTheNextSampleAndLateResultsAreNotDropped() {
        val recorder = WalkRecorder()
        recorder.start(0, 0)
        // Probe started at 1 ms; the sample at 1000 ms runs before the timeout is known.
        assertTrue(recorder.sample(1_000, -60, a, 6, null, null))
        recorder.observeGateway(1_001, null, lost = true)          // timeout completes after the sample
        recorder.observeGateway(1_950, 4.0, lost = false)          // next probe answers
        assertTrue(recorder.sample(2_000, -60, a, 6, null, null))
        // The loop stalled: a loss completed 1.4 s before the next sample is still attached.
        recorder.observeGateway(2_600, null, lost = true)
        assertTrue(recorder.sample(4_000, -60, a, 6, null, null))
        // A result completed after a sample's time waits for the following one (virtual time).
        recorder.observeGateway(4_600, 7.0, lost = false)
        assertTrue(recorder.sample(4_500, -60, a, 6, null, null))
        assertNull(recorder.snapshot(4_500).samples.last().gatewayMs)
        recorder.observeGateway(5_200, null, lost = true)          // after the last sample
        recorder.stop(5_300, WalkStopReason.USER)
        val samples = recorder.snapshot(5_300).samples
        assertEquals(listOf(false, true, true, true), samples.map { it.gatewayLost })
        assertEquals(listOf(null, 4.0, null, 7.0), samples.map { it.gatewayMs })
        val summary = recorder.summary(5_300)!!
        assertEquals(5, summary.gatewaySent)
        assertEquals(3, summary.gatewayLost)
        // Every counted loss is visible in at least one sample of the CSV.
        val csv = exportWalkLog(recorder.snapshot(5_300), WifiExportFormat.CSV)!!
        assertEquals(3, csv.lines().count { it.startsWith("sample,") && it.endsWith(",true,") })
    }

    @Test fun sampleLimitStopsTheRecording() {
        val recorder = WalkRecorder(maxSamples = 5)
        recorder.start(0, 0)
        for (second in 0 until 10) recorder.sample(second * 1_000L, -60, a, 6, null, null)
        assertEquals(WalkStatus.STOPPED, recorder.status)
        assertEquals(WalkStopReason.SAMPLE_LIMIT, recorder.stopReason)
        assertEquals(5, recorder.sampleCount)
        assertEquals(4_000, recorder.summary(99_000)!!.durationMs)
    }

    @Test fun defaultLimitsAreTwoHoursAnd7200Samples() {
        val recorder = WalkRecorder()
        recorder.start(0, 0)
        var t = 0L
        while (recorder.status == WalkStatus.RECORDING) { recorder.sample(t, -60, a, 6, null, null); t += 1_000 }
        assertEquals(WALK_MAX_SAMPLES, recorder.sampleCount)
        assertEquals(WalkStopReason.SAMPLE_LIMIT, recorder.stopReason)
        // With gaps the duration limit comes first: 2 h after the start, no more samples.
        val sparse = WalkRecorder()
        sparse.start(0, 0)
        assertTrue(sparse.sample(WALK_MAX_DURATION_MS - 1, -60, a, 6, null, null))
        assertFalse(sparse.sample(WALK_MAX_DURATION_MS, -60, a, 6, null, null))
        assertEquals(WalkStopReason.DURATION_LIMIT, sparse.stopReason)
        assertEquals(WALK_MAX_DURATION_MS, sparse.summary(10 * WALK_MAX_DURATION_MS)!!.durationMs)
    }

    @Test fun pauseStopsAndRestartClears() {
        val recorder = WalkRecorder()
        assertNull(recorder.summary(0))
        recorder.start(1_000, 0)
        recorder.sample(1_000, -60, a, 6, null, null)
        recorder.stop(1_500, WalkStopReason.PAUSED)
        assertEquals(WalkStopReason.PAUSED, recorder.summary(9_000)!!.stopReason)
        recorder.start(10_000, 0)
        assertEquals(0, recorder.sampleCount)
        assertEquals(WalkStatus.RECORDING, recorder.status)
        // Running summary counts up to "now".
        assertEquals(5_000, recorder.summary(15_000)!!.durationMs)
        recorder.clear()
        assertEquals(WalkLog.EMPTY, recorder.snapshot(0))
        assertNull(exportWalkLog(recorder.snapshot(0), WifiExportFormat.CSV))
    }

    @Test fun exportsCsvAndJson() {
        val recorder = WalkRecorder()
        recorder.start(5_000, 1_796_083_200_000)
        recorder.observeGateway(5_050, 3.14159, lost = false)
        recorder.sample(5_100, -55, a, 36, 866, 780)
        recorder.mark(5_100, "Chodba, \"sever\"")
        recorder.sample(6_100, null, null, null, null, null)
        recorder.stop(7_000, WalkStopReason.USER)
        val log = recorder.snapshot(7_000)
        val csv = exportWalkLog(log, WifiExportFormat.CSV)!!
        assertEquals(listOf(
            "type,time,offset_s,rssi_dbm,bssid,channel,rx_link_mbps,tx_link_mbps,gateway_ms,gateway_lost,detail",
            "sample,\"2026-12-01T00:00:00.100Z\",0.1,-55,\"$a\",36,866,780,3.142,false,",
            "mark,\"2026-12-01T00:00:00.100Z\",0.1,,,,,,,,\"Chodba, \"\"sever\"\"\"",
            "sample,\"2026-12-01T00:00:01.100Z\",1.1,,,,,,,false,",
            "",
        ), csv.split('\n'))
        val json = Json.parseToJsonElement(exportWalkLog(log, WifiExportFormat.JSON)!!).jsonObject
        assertEquals(WALK_EXPORT_FORMAT, json.getValue("format").jsonPrimitive.content)
        assertEquals("2026-12-01T00:00:00.000Z", json.getValue("startedAt").jsonPrimitive.content)
        val summary = json.getValue("summary").jsonObject
        assertEquals(2.0, summary.getValue("durationS").jsonPrimitive.double)
        assertEquals(2, summary.getValue("samples").jsonPrimitive.int)
        assertEquals("USER", summary.getValue("stopReason").jsonPrimitive.content)
        assertEquals(2, json.getValue("samples").jsonArray.size)
        assertEquals("Chodba, \"sever\"", json.getValue("events").jsonArray.single().jsonObject.getValue("detail").jsonPrimitive.content)
    }
}
