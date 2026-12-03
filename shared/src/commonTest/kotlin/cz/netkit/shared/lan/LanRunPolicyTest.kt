package cz.netkit.shared.lan

import kotlin.test.*

class LanRunPolicyTest {
    @Test fun onlyPingAndTcpPingSurviveNavigation() {
        assertTrue(lanRunSurvivesNavigation(LanRunKind.PING))
        assertTrue(lanRunSurvivesNavigation(LanRunKind.TCP_PING))
        assertFalse(lanRunSurvivesNavigation(LanRunKind.MTU_SWEEP))
        assertFalse(lanRunSurvivesNavigation(LanRunKind.OTHER))
    }

    @Test fun chipShowsTargetLastRttAndLoss() {
        assertEquals(PingChip(false, "10.0.0.1", 2.0, 0), pingChip(LanRunKind.PING, "10.0.0.1", null, listOf(1.0, 2.0), 2, 2))
        assertEquals(PingChip(true, "10.0.0.1:22", null, 33), pingChip(LanRunKind.TCP_PING, "10.0.0.1", 22, listOf(1.0, 2.0, null), 3, 2))
        assertEquals("[fd00::1]:443", pingChip(LanRunKind.TCP_PING, "fd00::1", 443, emptyList(), 0, 0)?.target)
        assertEquals("fd00::1", pingChip(LanRunKind.PING, "fd00::1", null, emptyList(), 0, 0)?.target)
        assertNull(pingChip(LanRunKind.PING, "10.0.0.1", null, emptyList(), 0, 0)?.lossPercent)
        // Loss counts the whole run (samples keep only a window).
        assertEquals(50, pingChip(LanRunKind.PING, "h", null, List(10) { 1.0 }, 1000, 500)?.lossPercent)
        assertEquals(100, pingChip(LanRunKind.PING, "h", null, listOf(null), 4, -1)?.lossPercent)
        assertNull(pingChip(LanRunKind.MTU_SWEEP, "10.0.0.1", null, emptyList(), 0, 0))
        assertNull(pingChip(LanRunKind.OTHER, "10.0.0.1", null, emptyList(), 0, 0))
        assertNull(pingChip(LanRunKind.PING, " ", null, emptyList(), 0, 0))
    }
}
