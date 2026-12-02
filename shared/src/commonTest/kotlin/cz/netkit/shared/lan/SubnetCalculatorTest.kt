package cz.netkit.shared.lan

import kotlin.test.*

class SubnetCalculatorTest {
    @Test fun prefixAndHostBoundaries() {
        for ((input, first, last) in listOf(
            Triple("0.0.0.0/0", "0.0.0.1", "255.255.255.254"),
            Triple("10.2.3.4/8", "10.0.0.1", "10.255.255.254"),
            Triple("192.0.2.12/24", "192.0.2.1", "192.0.2.254"),
            Triple("192.0.2.5/30", "192.0.2.5", "192.0.2.6"),
            Triple("255.255.255.255/31", "255.255.255.254", "255.255.255.255"),
            Triple("255.255.255.255/32", "255.255.255.255", "255.255.255.255"),
        )) {
            val result = assertNotNull(calculateSubnet(input))
            assertEquals(first, result.firstHost)
            assertEquals(last, result.lastHost)
            assertEquals(ipv4Number(last)!! - ipv4Number(first)!! + 1, result.subnet.hostCount)
            assertEquals(result.subnet.prefix >= 31, result.broadcast == null)
        }
    }

    @Test fun equivalentInputsAndInvalidMask() {
        val cidr = assertNotNull(calculateSubnet("192.0.2.10/27"))
        assertEquals(cidr, calculateSubnet("192.0.2.10 255.255.255.224"))
        assertEquals(cidr, calculateSubnet("192.0.2.10 0.0.0.31"))
        assertEquals(cidr, calculateSubnet("192.0.2.10/255.255.255.224"))
        assertNull(calculateSubnet("192.0.2.10/255.0.255.0"))
        assertEquals("192.0.2.0/27", cidr.subnet.toString())
        assertEquals("192.0.2.31", cidr.broadcast)
        assertEquals("0.0.0.31", cidr.wildcard)
        assertEquals("255.255.255.224", cidr.mask)
        assertNull(calculateSubnet("192.0.2.10 255.0.255.0"))
    }

    @Test fun splitIsBoundedEvenForEntireAddressSpace() {
        assertEquals(listOf(0, 64, 128, 192).map { "192.0.2.$it/26" },
            calculateSubnet("192.0.2.10/24")!!.split(26)!!.rows.map { it.toString() })
        val split = calculateSubnet("0.0.0.0/0")!!.split(32)!!
        assertEquals(256, split.rows.size)
        assertEquals(4294967040L, split.remaining)
        assertNull(calculateSubnet("192.0.2.8/30")!!.split(24))
    }

    @Test fun ambiguousDottedMasksExposeBothInterpretations() {
        for ((suffix, prefix) in listOf("0.0.0.0" to 0, "255.255.255.255" to 32)) {
            for (separator in listOf(" ", "/")) {
                val input = "192.0.2.10$separator$suffix"
                val mask = assertNotNull(calculateSubnet(input))
                assertEquals(prefix, mask.subnet.prefix)
                assertEquals(MaskInterpretation.NETMASK, mask.ambiguousInterpretation)
                val wildcard = assertNotNull(calculateSubnet(input, MaskInterpretation.WILDCARD))
                assertEquals(32 - prefix, wildcard.subnet.prefix)
                assertEquals(MaskInterpretation.WILDCARD, wildcard.ambiguousInterpretation)
            }
        }
        assertNull(calculateSubnet("192.0.2.10/32")!!.ambiguousInterpretation)
    }

    @Test fun partialOverlapsClassifyTheWholeSubnetAsMixed() {
        for (input in listOf("172.16.0.0/11", "100.64.0.0/9", "100.127.255.254/9", "0.0.0.0/0")) {
            assertEquals(AddressRange.MIXED, calculateSubnet(input)?.range, input)
        }
        assertEquals(AddressRange.PRIVATE, calculateSubnet("172.16.0.0/12")?.range)
        assertEquals(AddressRange.CGNAT, calculateSubnet("100.64.0.0/10")?.range)
    }

    @Test fun addressClassUsesOriginalAddressEvenInASupernet() {
        for ((octet, expected) in mapOf(127 to AddressClass.A, 128 to AddressClass.B, 191 to AddressClass.B,
            192 to AddressClass.C, 223 to AddressClass.C, 224 to AddressClass.D, 239 to AddressClass.D,
            240 to AddressClass.E, 255 to AddressClass.E)) {
            assertEquals(expected, calculateSubnet("$octet.0.0.1/0")?.addressClass)
        }
    }

    @Test fun classifyHostSubnets() {
        for ((address, range) in mapOf("172.31.0.1" to AddressRange.PRIVATE, "100.127.1.1" to AddressRange.CGNAT,
            "0.0.0.0" to AddressRange.OTHER, "169.254.1.1" to AddressRange.LINK_LOCAL,
            "127.2.3.4" to AddressRange.LOOPBACK, "239.255.255.255" to AddressRange.MULTICAST,
            "203.0.113.255" to AddressRange.DOCUMENTATION)) {
            assertEquals(range, calculateSubnet("$address/32")?.range)
        }
    }
}
