package cz.netkit.app.lan

import cz.netkit.app.R
import cz.netkit.shared.lan.Ipv4Subnet
import cz.netkit.shared.lan.Ipv6Prefix
import cz.netkit.shared.lan.TargetConfirmationReason
import java.net.InetAddress
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.*
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

class LanIpv6ToolsTest {
    private fun address(text: String) = InetAddress.getByAddress(when {
        ':' in text -> cz.netkit.shared.lan.Ipv6Address.parse(text)!!.bytes
        else -> text.split('.').map { it.toInt().toByte() }.toByteArray()
    })

    @Test fun lookupMergeKeepsIpv4FirstAndFailsOnlyWithoutAnyAddress() {
        val a = address("192.168.1.10"); val aaaa = address("fd00::10")
        assertEquals(listOf(a, aaaa), mergeLookups(Result.success(listOf(a)), Result.success(listOf(aaaa))))
        // IPv4-only name: the AAAA "no record" error is not shown.
        assertEquals(listOf(a), mergeLookups(Result.success(listOf(a)), Result.failure(DnsFailure(R.string.lan_dns_no_record))))
        // IPv6-only name: the A error is not shown.
        assertEquals(listOf(aaaa), mergeLookups(Result.failure(DnsFailure(R.string.lan_dns_no_record)), Result.success(listOf(aaaa))))
        val nx = DnsFailure(R.string.lan_dns_nxdomain)
        assertSame(nx, assertFailsWith<DnsFailure> { mergeLookups(Result.failure(nx), Result.failure(DnsFailure(R.string.lan_dns_rcode, 2))) })
        assertEquals(R.string.lan_dns_no_record, assertFailsWith<DnsFailure> { mergeLookups(Result.success(emptyList()), Result.success(emptyList())) }.resource)
        assertFailsWith<CancellationException> { mergeLookups(Result.success(listOf(a)), Result.failure(CancellationException())) }
    }

    @Test fun pickedTargetPrefersIpv4ThenCanonicalIpv6() {
        assertEquals("192.168.1.10", pickToolAddress(listOf(address("fd00::10"), address("192.168.1.10"))))
        assertEquals("fd00::10", pickToolAddress(listOf(address("fd00:0:0:0:0:0:0:10"))))
        assertNull(pickToolAddress(emptyList()))
    }

    @Test fun confirmationAndLinkUseBothFamilies() {
        val subnet = Ipv4Subnet.parse("192.168.1.0/24")!!
        val prefixes = listOf(Ipv6Prefix.parse("fd00:1::/64")!!)
        assertEquals(emptySet(), toolTargetReasons("192.168.1.20", subnet, prefixes, 3))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI), toolTargetReasons("192.168.2.20", subnet, prefixes, 3))
        assertEquals(emptySet(), toolTargetReasons("fd00:1::20", subnet, prefixes, 3))
        assertEquals(emptySet(), toolTargetReasons("fe80::20%wlan0", subnet, prefixes, 3))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI), toolTargetReasons("fd00:2::20", subnet, prefixes, 3))
        // IPv4-mapped is judged as its IPv4.
        assertEquals(emptySet(), toolTargetReasons("::ffff:192.168.1.20", subnet, prefixes, 3))
        assertTrue(onWifiLink("fe80::1", subnet) { error("link-local needs no prefixes") })
        assertTrue(onWifiLink("fd00:1::1", subnet) { prefixes })
        assertFalse(onWifiLink("fd00:2::1", subnet) { prefixes })
        assertTrue(onWifiLink("192.168.1.1", subnet) { error("IPv4 needs no prefixes") })
        assertFalse(onWifiLink("router.lan", subnet) { prefixes })
    }

    @Test fun traceAndMtuStayIpv4() {
        assertEquals(R.string.lan39_ipv6_trace_unsupported, ipv6Refusal(LanTool.TRACE, "fd00::1", false))
        assertEquals(R.string.lan39_ipv6_mtu_unsupported, ipv6Refusal(LanTool.PING, "fd00::1", true))
        assertNull(ipv6Refusal(LanTool.PING, "fd00::1", false))
        // Revize 69 V6: an IPv6 payload above 1452 B is refused, not shrunk; IPv4 keeps its 1472 B.
        assertNull(ipv6Refusal(LanTool.PING, "fd00::1", false, 1452))
        assertEquals(R.string.lan69_ipv6_payload_too_large, ipv6Refusal(LanTool.PING, "fd00::1", false, 1453))
        assertNull(ipv6Refusal(LanTool.PING, "192.168.1.1", false, 1472))
        assertNull(ipv6Refusal(LanTool.PORTS, "fd00::1", false))
        assertNull(ipv6Refusal(LanTool.TRACE, "192.168.1.1", false))
    }

    @Test fun ipv4LiteralNeedsNoInterface() {
        assertEquals(address("192.168.1.10"), toolInetAddress("192.168.1.10", null))
        assertEquals(address("fd00::10"), toolInetAddress("fd00::10", null))
        assertFailsWith<Ipv6ZoneMismatchException> { toolInetAddress("fd00::10%rmnet0", "wlan0") }
        assertFailsWith<Ipv6ZoneMismatchException> { toolInetAddress("fe80::10", null) }
        assertFailsWith<IllegalArgumentException> { toolInetAddress("router.lan", "wlan0") }
    }

    @Test fun numericZoneOfTheRouteInterfaceIsAccepted() {
        // Our own TCP/DNS rows print a scope set by index as "%12"; the Ping action must accept it back.
        assertTrue(zoneMatches(null, "wlan0") { error("no lookup without zone") })
        assertTrue(zoneMatches("wlan0", "wlan0") { error("no lookup for a name") })
        assertTrue(zoneMatches("12", "wlan0") { 12 })
        assertFalse(zoneMatches("13", "wlan0") { 12 })
        assertFalse(zoneMatches("0", "wlan0") { 0 })
        assertFalse(zoneMatches("rmnet0", "wlan0") { 12 })
        assertFalse(zoneMatches("12", null) { 12 })
        assertFalse(zoneMatches("99999999999", "wlan0") { 12 })
    }

    @Test fun droppedAaaaDoesNotLoseTheIpv4Answer() = runTest {
        val a = address("192.168.1.10")
        val started = currentTime
        val result = lookupBoth({ delay(50); listOf(a) }, { awaitCancellation() })
        assertEquals(listOf(a), result)
        assertEquals(LOOKUP_TYPE_TIMEOUT_MS, currentTime - started, "waits only the per-type limit")
        assertTrue(LOOKUP_TYPE_TIMEOUT_MS < 4_000, "inside the 4 s limit of the whole resolution")
        // IPv6-only name whose A query is dropped.
        val aaaa = address("fd00::10")
        assertEquals(listOf(aaaa), lookupBoth({ awaitCancellation() }, { listOf(aaaa) }))
        // Both silent: a DNS timeout, not an empty success.
        assertEquals(R.string.lan_dns_timeout, assertFailsWith<DnsFailure> { lookupBoth({ awaitCancellation() }, { awaitCancellation() }) }.resource)
    }

    @Test fun cancellingTheLookupIsNotTurnedIntoAResult() = runTest {
        var finished = false
        val job = launch { lookupBoth({ awaitCancellation() }, { awaitCancellation() }); finished = true }
        advanceTimeBy(100)
        job.cancel()
        job.join()
        assertTrue(job.isCancelled)
        assertFalse(finished)
    }
}
