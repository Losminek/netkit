package cz.netkit.shared.lan

import kotlin.test.*

class LanNetworkInfoTest {
    private fun info(
        dhcpSupported: Boolean = true, dhcp: String? = "192.168.1.1", mtu: Int = 1500,
        ipv6: List<String> = listOf("2001:db8:1:0:0:0:0:10/64", "fd00:1::10/64", "fe80::10%wlan0/64"),
        domains: String? = "home.lan corp.example",
    ) = LanNetworkInfo("wlan0", "192.168.1.30", 24, listOf("192.168.1.1", "fe80::1%wlan0"), listOf("192.168.1.1", "fd00:1::1"),
        domains, dhcpSupported, dhcp, mtu, ipv6)

    @Test fun fullLinkFormatsEveryRowInOrder() {
        val rows = lanNetworkInfoRows(info())
        assertEquals(LanNetworkInfoField.entries, rows.map { it.field })
        val byField = rows.associateBy { it.field }
        assertEquals(listOf("wlan0"), byField.getValue(LanNetworkInfoField.INTERFACE).values)
        assertEquals(listOf("192.168.1.30/24"), byField.getValue(LanNetworkInfoField.IPV4).values)
        assertEquals(listOf("192.168.1.1", "fe80::1"), byField.getValue(LanNetworkInfoField.GATEWAY).values)
        assertEquals(listOf("192.168.1.1", "fd00:1::1"), byField.getValue(LanNetworkInfoField.DNS).values)
        assertEquals(listOf("home.lan", "corp.example"), byField.getValue(LanNetworkInfoField.DOMAINS).values)
        assertEquals(listOf("192.168.1.1"), byField.getValue(LanNetworkInfoField.DHCP).values)
        assertEquals(listOf("1500"), byField.getValue(LanNetworkInfoField.MTU).values)
        assertEquals(listOf("2001:db8:1::10/64"), byField.getValue(LanNetworkInfoField.IPV6_GLOBAL).values)
        assertEquals(listOf("fd00:1::10/64"), byField.getValue(LanNetworkInfoField.IPV6_ULA).values)
        assertEquals(listOf("fe80::10/64"), byField.getValue(LanNetworkInfoField.IPV6_LINK_LOCAL).values)
    }

    @Test fun missingFactsUseExplicitStates() {
        val rows = lanNetworkInfoRows(info(dhcpSupported = false, dhcp = null, mtu = 0, ipv6 = emptyList(), domains = null)).associateBy { it.field }
        assertEquals(LanNetworkInfoValue.UNAVAILABLE, rows.getValue(LanNetworkInfoField.DHCP).state)
        assertEquals(LanNetworkInfoValue.UNKNOWN, rows.getValue(LanNetworkInfoField.MTU).state)
        assertEquals(LanNetworkInfoValue.NONE, rows.getValue(LanNetworkInfoField.DOMAINS).state)
        assertFalse(LanNetworkInfoField.IPV6_GLOBAL in rows)
        assertFalse(LanNetworkInfoField.IPV6_LINK_LOCAL in rows)
        // API 30+ without a lease server (static address): NONE, not UNAVAILABLE.
        assertEquals(LanNetworkInfoValue.NONE, lanNetworkInfoRows(info(dhcp = null)).first { it.field == LanNetworkInfoField.DHCP }.state)
        assertEquals(LanNetworkInfoValue.NONE, lanNetworkInfoRows(info(dhcp = "0.0.0.0")).first { it.field == LanNetworkInfoField.DHCP }.state)
        assertEquals(LanNetworkInfoValue.UNKNOWN, lanNetworkInfoRows(LanNetworkInfo(null, null, null, emptyList(), emptyList(), null, true, null, -1, emptyList()))
            .first { it.field == LanNetworkInfoField.INTERFACE }.state)
    }

    @Test fun untrustedValuesAreFilteredAndBounded() {
        val hostile = LanNetworkInfo("wlan0", "not-an-ip", 24, listOf("x", "192.168.1.1", "192.168.1.1"),
            List(20) { "10.0.0.${it + 1}" }, "ok.lan bad\u0007name -bad.lan", true, "999.1.1.1", 9000,
            listOf("fe80::1/64", "garbage/64", "fd00::1/129", "fd00::2"))
        val rows = lanNetworkInfoRows(hostile).associateBy { it.field }
        assertEquals(LanNetworkInfoValue.NONE, rows.getValue(LanNetworkInfoField.IPV4).state)
        assertEquals(listOf("192.168.1.1"), rows.getValue(LanNetworkInfoField.GATEWAY).values)
        assertEquals(LAN_NETWORK_INFO_MAX_VALUES, rows.getValue(LanNetworkInfoField.DNS).values.size)
        assertEquals(listOf("ok.lan"), rows.getValue(LanNetworkInfoField.DOMAINS).values)
        assertEquals(LanNetworkInfoValue.NONE, rows.getValue(LanNetworkInfoField.DHCP).state)
        assertEquals(listOf("fe80::1/64"), rows.getValue(LanNetworkInfoField.IPV6_LINK_LOCAL).values)
        assertFalse(LanNetworkInfoField.IPV6_ULA in rows)
    }
}
