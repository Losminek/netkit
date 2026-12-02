package cz.netkit.shared.speed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpeedHistoryClearTest {
    private fun record(engine: SpeedEngine, ts: Long) = SpeedRecord(ts, engine, "server-$ts")
    private val data = SpeedStoreData(
        ndt7ConsentMs = 1_000L,
        records = listOf(record(SpeedEngine.IPERF3, 5), record(SpeedEngine.LIBRESPEED, 4), record(SpeedEngine.NDT7, 3), record(SpeedEngine.IPERF3, 2)),
        iperfHost = "192.0.2.10", iperfPort = 5202,
    )

    @Test fun countsByKind() {
        assertEquals(2, data.records.countOf(SpeedHistoryKind.SPEED_TEST))
        assertEquals(2, data.records.countOf(SpeedHistoryKind.IPERF3))
    }

    @Test fun clearingSpeedTestKeepsIperf3AndEverythingElse() {
        val cleared = data.withoutHistory(SpeedHistoryKind.SPEED_TEST)
        assertEquals(listOf(5L, 2L), cleared.records.map { it.timestampMs })
        assertEquals(data.copy(records = cleared.records), cleared)
    }

    @Test fun clearingIperf3KeepsSpeedTestAndTarget() {
        val cleared = data.withoutHistory(SpeedHistoryKind.IPERF3)
        assertEquals(listOf(SpeedEngine.LIBRESPEED, SpeedEngine.NDT7), cleared.records.map { it.engine })
        assertEquals("192.0.2.10", cleared.iperfHost)
        assertEquals(1_000L, cleared.ndt7ConsentMs)
    }

    @Test fun forgettingTargetAndConsent() {
        val noTarget = data.withoutIperfTarget()
        assertEquals("", noTarget.iperfHost)
        assertEquals(5201, noTarget.iperfPort)
        assertEquals(data.records, noTarget.records)
        val noConsent = data.withoutNdt7Consent()
        assertNull(noConsent.ndt7ConsentMs)
        assertEquals(data.copy(ndt7ConsentMs = null), noConsent)
        // The cleared store still encodes and decodes.
        assertEquals(noTarget.withoutNdt7Consent(), SpeedStoreCodec.decode(SpeedStoreCodec.encode(noTarget.withoutNdt7Consent())))
    }

    /** Settings shows the stored server, never the edited form (revize kolo 1). */
    @Test fun savedIperfTargetComesFromTheStore() {
        assertEquals("192.0.2.10:5202", data.savedIperfTarget())
        assertEquals("[2001:db8::10]:5201", data.copy(iperfHost = "2001:db8::10", iperfPort = 5201).savedIperfTarget())
        assertNull(data.withoutIperfTarget().savedIperfTarget())
        assertNull(data.copy(iperfHost = "   ").savedIperfTarget())
    }
}
