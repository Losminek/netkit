package cz.netkit.shared.lan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class TcpPingTest {
    @Test fun optionsValidatePortAndCount() {
        assertEquals(TcpPingOptions(443, 10), tcpPingOptions("443", "10"))
        assertEquals(TcpPingOptions(22, null), tcpPingOptions(" 22 ", ""))
        assertEquals(TcpPingOptions(65535, TCP_PING_MAX_COUNT), tcpPingOptions("65535", "1000"))
        listOf("0" to "1", "65536" to "1", "-1" to "1", "４４３" to "1", "" to "1", "443" to "0", "443" to "1001", "443" to "1e3", "443" to "-5")
            .forEach { (port, count) -> assertNull(tcpPingOptions(port, count), "$port/$count") }
    }

    @Test fun rowsAndStatisticsCountOnlyCompletedHandshakes() {
        var rows = emptyList<LanResult>()
        val outcomes = listOf(12.0 to ProbeStatus.OPEN, null to ProbeStatus.TIMEOUT, 14.0 to ProbeStatus.OPEN,
            3.0 to ProbeStatus.REFUSED, 10.0 to ProbeStatus.OPEN)
        outcomes.forEachIndexed { index, (rtt, status) ->
            rows = appendTcpPingResult(rows, "192.0.2.80", 443, index + 1L, index * TCP_PING_INTERVAL_MS, rtt, status)
        }
        assertEquals(listOf(12.0, null, 14.0, null, 10.0), rows.map { it.milliseconds })
        assertEquals(listOf("", "TIMEOUT", "", "REFUSED", ""), rows.map { it.detail })
        assertEquals(setOf("TCP"), rows.map { it.method }.toSet())
        assertEquals(setOf(443), rows.map { it.port }.toSet())
        val stats = pingStatistics(rows.map { it.milliseconds })
        assertEquals(5, stats.sent); assertEquals(3, stats.received); assertEquals(40.0, stats.lossPercent)
        assertEquals(10.0, stats.minimum); assertEquals(12.0, stats.average); assertEquals(14.0, stats.maximum)
        // Jitter only between consecutive replies: |12-14| is not adjacent (a loss in between), none are.
        assertNull(stats.jitter)
        assertFailsWith<IllegalArgumentException> { appendTcpPingResult(rows, "192.0.2.80", 443, 5, 9000, 1.0, ProbeStatus.OPEN) }
    }

    @Test fun keepsTheNewest600Rows() {
        var rows = emptyList<LanResult>()
        for (sequence in 1L..605L) rows = appendTcpPingResult(rows, "192.0.2.80", 22, sequence, sequence, 1.0, ProbeStatus.OPEN)
        assertEquals(600, rows.size)
        assertEquals(6L, rows.first().sequence)
    }
}
