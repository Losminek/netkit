package cz.netkit.shared.lan

import kotlin.test.*

class Ipv6Test {
    @Test fun shortenedFormsZoneAndBracketsParse() {
        assertEquals("::1", Ipv6Address.parse("::1")!!.canonical)
        assertEquals("::", Ipv6Address.parse("::")!!.canonical)
        assertEquals("2001:db8::1", Ipv6Address.parse("2001:0DB8:0000:0000:0000:0000:0000:0001")!!.canonical)
        assertEquals("2001:db8:0:1::1", Ipv6Address.parse("2001:db8:0:1:0:0:0:1")!!.canonical)
        // RFC 5952 4.2.2: a single zero group is not shortened; 4.2.3: the first of equal runs wins.
        assertEquals("2001:db8:0:1:1:1:1:1", Ipv6Address.parse("2001:db8::1:1:1:1:1")!!.canonical)
        assertEquals("2001:db8::1:0:0:1", Ipv6Address.parse("2001:db8:0:0:1:0:0:1")!!.canonical)
        val zoned = Ipv6Address.parse("fe80::1%wlan0")!!
        assertEquals("wlan0", zoned.zone)
        assertEquals("fe80::1%wlan0", zoned.toString())
        assertEquals(Ipv6Scope.LINK_LOCAL, zoned.scope)
        assertEquals("fe80::1", Ipv6Address.parse("[fe80::1]")!!.canonical)
        assertEquals(Ipv6Address.parse("fe80::1%wlan0"), Ipv6Address.parse("[fe80:0::1%wlan0]"))
    }

    @Test fun invalidLiteralsAndHostnamesAreRejected() {
        listOf("", ":", ":::", "1::2::3", "12345::1", "g::1", "1:2:3:4:5:6:7:8:9", "1:2:3:4:5:6:7", "fe80::1%", "fe80::1%wl an0",
            "fe80::1%" + "x".repeat(16), "[::1", "::1]", "localhost", "192.168.1.1", "::ffff:192.0.2", "192.0.2.4::", "::1/64")
            .forEach { assertNull(Ipv6Address.parse(it), it) }
    }

    @Test fun ipv4MappedBecomesIpv4() {
        val mapped = Ipv6Address.parse("::ffff:192.168.1.10")!!
        assertEquals(Ipv6Scope.IPV4_MAPPED, mapped.scope)
        assertEquals("192.168.1.10", mapped.mappedIpv4)
        assertEquals(LanNumericAddress.V4("192.168.1.10"), lanNumericAddress("::ffff:c0a8:010a"))
        assertEquals(LanNumericAddress.V4("10.0.0.1"), lanNumericAddress(" 10.0.0.1 "))
        assertNull(lanNumericAddress("router.lan"))
        assertEquals("::1", (lanNumericAddress("0:0:0:0:0:0:0:1") as LanNumericAddress.V6).text)
    }

    @Test fun classification() {
        mapOf("::" to Ipv6Scope.UNSPECIFIED, "::1" to Ipv6Scope.LOOPBACK, "fe80::abcd" to Ipv6Scope.LINK_LOCAL,
            "febf::1" to Ipv6Scope.LINK_LOCAL, "fec0::1" to Ipv6Scope.GLOBAL, "fd12:3456::1" to Ipv6Scope.UNIQUE_LOCAL,
            "fc00::1" to Ipv6Scope.UNIQUE_LOCAL, "ff02::1" to Ipv6Scope.MULTICAST, "2001:db8::5" to Ipv6Scope.DOCUMENTATION,
            "2001:db9::5" to Ipv6Scope.GLOBAL)
            .forEach { (text, scope) -> assertEquals(scope, Ipv6Address.parse(text)!!.scope, text) }
    }

    @Test fun prefixesMaskAndContain() {
        val prefix = Ipv6Prefix.parse("fd00:1:2:3:4::9/64")!!
        assertEquals("fd00:1:2:3::/64", prefix.toString())
        assertTrue(prefix.contains(Ipv6Address.parse("fd00:1:2:3::99")!!))
        assertFalse(prefix.contains(Ipv6Address.parse("fd00:1:2:4::99")!!))
        val odd = Ipv6Prefix.parse("2001:db8:ff00::/39")!!
        assertTrue(odd.contains(Ipv6Address.parse("2001:db8:ff00::1")!!))
        assertTrue(odd.contains(Ipv6Address.parse("2001:db8:ff01::1")!!))
        assertTrue(odd.contains(Ipv6Address.parse("2001:db8:fe00::1")!!))
        assertFalse(odd.contains(Ipv6Address.parse("2001:db8:fc00::1")!!))
        assertTrue(Ipv6Prefix.parse("::/0")!!.contains(Ipv6Address.parse("2001:db8::1")!!))
        listOf("fd00::/129", "fd00::", "fd00::/", "fd00::/-1", "fe80::1%wlan0/64", "fd00::/0x10").forEach { assertNull(Ipv6Prefix.parse(it), it) }
    }

    @Test fun targetsAndConfirmation() {
        assertTrue(validLanTarget("fe80::1%wlan0"))
        assertTrue(validLanTarget("[2001:db8::1]"))
        assertTrue(validLanTarget("router.lan"))
        assertTrue(validLanTarget("192.168.1.1"))
        assertFalse(validLanTarget("::"))
        assertFalse(validLanTarget("ff02::1"))
        assertFalse(validLanTarget("1::2::3"))
        assertFalse(validLanTarget("192.168.1.256"))

        val own = listOf(Ipv6Prefix.parse("fd00:1::/64")!!, Ipv6Prefix.parse("2001:db8:1::/64")!!)
        fun reasons(text: String, prefixes: List<Ipv6Prefix>? = own, ports: Int = 0) =
            ipv6TargetConfirmationReasons(Ipv6Address.parse(text)!!, prefixes, ports)
        assertEquals(emptySet(), reasons("fe80::1%wlan0"))
        assertEquals(emptySet(), reasons("fe80::1", prefixes = null))
        assertEquals(emptySet(), reasons("fd00:1::20"))
        assertEquals(setOf(TargetConfirmationReason.NON_PRIVATE_ADDRESS), reasons("2001:db8:1::20"))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI), reasons("fd00:2::20"))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI, TargetConfirmationReason.NON_PRIVATE_ADDRESS), reasons("2001:db8:2::20"))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI), reasons("::1"))
        assertEquals(setOf(TargetConfirmationReason.OUTSIDE_WIFI), reasons("fd00:1::20", prefixes = null))
        assertEquals(setOf(TargetConfirmationReason.LARGE_PORT_SET), reasons("fd00:1::20", ports = 255))
    }
}
