package cz.netkit.app.lan

import cz.netkit.shared.lan.Ipv4Subnet
import cz.netkit.shared.lan.LanNetworkIdentity
import cz.netkit.shared.lan.normalizeWifiSsid
import kotlin.test.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

class LanIdentityMatchTest {
    private val known = LanNetworkIdentity("Lab", "192.0.2.1", Ipv4Subnet.parse("192.0.2.0/24")!!)

    @Test fun ssidTimeoutAndRedactionDoNotProveAChange() = runTest {
        val timedOut = withTimeoutOrNull<String>(1_500) { awaitCancellation() }
        val redacted = normalizeWifiSsid("<unknown ssid>")
        for (ssid in listOf(timedOut, redacted)) {
            assertEquals(LanIdentityMatch.UNKNOWN, compareLanIdentity(known, LanDeviceNetworkFacts(known.gateway, ssid)))
        }
    }

    @Test fun failedReadIsUnknownAndCancellationPropagates() {
        val failed = readNetworkFact<String> { throw IllegalStateException("binder") }
        assertEquals(LanIdentityMatch.UNKNOWN, compareLanIdentity(known, LanDeviceNetworkFacts(failed, failed)))
        assertFailsWith<CancellationException> { readNetworkFact { throw CancellationException() } }
    }

    @Test fun eitherKnownConflictIsEnoughEvenWhenOtherFactIsUnavailable() {
        assertEquals(LanIdentityMatch.CHANGED, compareLanIdentity(known, LanDeviceNetworkFacts(null, "Guest")))
        assertEquals(LanIdentityMatch.CHANGED, compareLanIdentity(known, LanDeviceNetworkFacts("192.0.2.2", null)))
    }

    @Test fun returningSsidIsComparedToLastKnownValue() {
        val redacted = known.copy(ssid = null)
        val remembered = redacted.withLastKnownFacts(known)
        assertNull(inventoryKey(redacted, "key"))
        assertEquals(LanIdentityMatch.SAME, compareLanIdentity(remembered, LanDeviceNetworkFacts(known.gateway, "Lab")))
        assertEquals(LanIdentityMatch.CHANGED, compareLanIdentity(remembered, LanDeviceNetworkFacts(known.gateway, "Guest")))
    }
}
