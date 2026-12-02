package cz.netkit.shared.lan

import kotlin.test.*

class DnsRcodeTest {
    @Test fun assignedAndUnknownCodes() {
        assertEquals("NOERROR", dnsRcodeName(0))
        assertEquals("SERVFAIL", dnsRcodeName(2))
        assertEquals("NXDOMAIN", dnsRcodeName(3))
        assertEquals("REFUSED", dnsRcodeName(5))
        assertNull(dnsRcodeName(4094))
    }
}
