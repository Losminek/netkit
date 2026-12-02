package cz.netkit.shared.publicip

import kotlin.test.*

class RdapTest {
    @Test fun arinNetworkAndNestedAbuseContact() {
        val text = """{"name":"EXAMPLE","country":"CZ","cidr0_cidrs":[{"v4prefix":"192.0.2.0","length":24}],
            "arin_originas0_originautnums":[64496],"entities":[{"roles":["registrant"],
            "vcardArray":["vcard",[["fn",{},"text","Example Org"]]],"entities":[{"roles":["abuse"],
            "vcardArray":["vcard",[["email",{},"text","abuse@example.test"]]]}]}]}"""
        assertEquals(RdapInfo("192.0.2.0/24", "EXAMPLE", "CZ", "Example Org", "abuse@example.test", "AS64496"), parseRdap(text))
    }

    @Test fun ripeRangeAndAutnumWithoutInventingMissingFields() {
        assertEquals("2001:db8::1/128, 2001:db8::2/127, 2001:db8::4/126",
            parseRdap("""{"startAddress":"2001:db8::1","endAddress":"2001:db8::7"}""")?.network)
        assertEquals("192.0.2.0/24", parseRdap("""{"startAddress":"192.0.2.0","endAddress":"192.0.2.255"}""")?.network)
        assertEquals(RdapInfo(null, null, null, null, null, "AS64496–AS64498"),
            parseRdap("""{"startAutnum":64496,"endAutnum":64498}"""))
        assertEquals(RdapInfo(null, null, null, null, null, null), parseRdap("{}"))
    }

    @Test fun malformedSizeBytesAndDepthCheckedBeforeDecoding() {
        assertNull(parseRdap("{"))
        assertNull(parseRdap("[]"))
        assertNull(parseRdap("""{"x":""" + "[".repeat(16) + "]".repeat(16) + "}"))
        assertNull(parseRdap("""{"x":"""" + "ě".repeat(RDAP_MAX_BYTES / 2) + """"}"""))
        assertNotNull(parseRdap("{}" + " ".repeat(RDAP_MAX_BYTES - 2)))
    }

    @Test fun outboundPolicyIsStricterThanPublicIpFixtures() {
        for (input in listOf("192.0.2.10", "198.51.100.1", "203.0.113.1", "2001:db8::1", "example.test",
            "AS64496", "AS4294967295", "AS-1", "ASas4")) assertNull(rdapPath(input), input)
        assertEquals("autnum/123", rdapPath("As123"))
    }
}
