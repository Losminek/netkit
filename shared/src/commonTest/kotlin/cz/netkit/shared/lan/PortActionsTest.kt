package cz.netkit.shared.lan

import kotlin.test.*

class PortActionsTest {
    @Test fun actionsFollowThePortNumber() {
        val tools = listOf(PortAction.TCP_PING, PortAction.WEB_TLS)
        assertEquals(listOf(PortAction.OPEN_HTTP) + tools, portActions(80))
        assertEquals(listOf(PortAction.OPEN_HTTP) + tools, portActions(8080))
        assertEquals(listOf(PortAction.OPEN_HTTPS) + tools, portActions(443))
        assertEquals(listOf(PortAction.OPEN_HTTPS) + tools, portActions(8443))
        assertEquals(listOf(PortAction.SSH) + tools, portActions(22))
        assertEquals(listOf(PortAction.TELNET) + tools, portActions(23))
        assertEquals(tools, portActions(3389))
        assertEquals(tools, portActions(65535))
        assertTrue(portActions(0).isEmpty())
        assertTrue(portActions(65536).isEmpty())
        assertTrue(portActions(-1).isEmpty())
    }

    @Test fun urlsUseSchemeDefaultPortAndBracketIpv6() {
        assertEquals("http://192.168.1.1/", portUrl("192.168.1.1", 80))
        assertEquals("http://192.168.1.1:8080/", portUrl("192.168.1.1", 8080))
        assertEquals("https://192.168.1.1/", portUrl("192.168.1.1", 443))
        assertEquals("https://192.168.1.1:8443/", portUrl("192.168.1.1", 8443))
        // Web/TLS for a non-web port checks TLS on that port.
        assertEquals("https://10.0.0.5:22/", portUrl("10.0.0.5", 22))
        assertEquals("https://[fd00::1]:8443/", portUrl("fd00::1", 8443))
        assertEquals("http://router.lan/", portUrl(" router.lan ", 80))
        assertNull(portUrl("", 80))
        assertNull(portUrl("a b", 80))
        assertNull(portUrl("host/path", 80))
        assertNull(portUrl("user@host", 80))
        assertNull(portUrl("host", 0))
        assertTrue(portUsesPlainHttp(8080))
        assertFalse(portUsesPlainHttp(443))
    }
}
