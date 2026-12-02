package cz.netkit.shared.lan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ManagementPortsTest {
    @Test fun presetIncludesLabeledManagementPortsInOrder() {
        assertEquals(commonPorts.distinct().sorted(), commonPorts)
        for (port in listOf(830, 8291, 8728, 8729, 10443)) {
            assertTrue(port in commonPorts && portService(port).isNotBlank())
        }
    }
}
