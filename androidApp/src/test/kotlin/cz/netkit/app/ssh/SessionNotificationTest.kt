package cz.netkit.app.ssh

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionNotificationTest {
    @Test fun privateNotificationHidesNumericNamesAndTheConnectedHost() {
        for (name in listOf("192.0.2.1", "2001:db8::1", "[2001:db8::1]", "[fe80::1%wlan0]:22",
                "192.0.2.1:22", "rack-192.0.2.1", "Lab:192.0.2.1", "2001:0db8:0:0:0:0:0:1", "IPv6 [2001:db8::1]:22", "SWITCH.example.org.", "Office (user@switch.example.org:22)", " ")) {
            assertNull(sessionNotificationName(name, "switch.example.org"), name)
        }
    }

    @Test fun friendlyNamesSurviveAndLongNamesAreCheckedBeforeTruncation() {
        assertEquals("Rack A", sessionNotificationName("Rack A", "switch.example.org"))
        assertEquals("USB console", sessionNotificationName("USB console", ""))
        assertEquals("x".repeat(40), sessionNotificationName("x".repeat(50), "switch.example.org"))
        assertNull(sessionNotificationName("A".repeat(39) + " 192.0.2.1", "switch.example.org"))
    }
}
