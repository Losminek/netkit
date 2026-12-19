package cz.netkit.shared.lan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Interleavings of a network load (onWifi → load → publish) with "forget all consents" (revize kolo 2).
 * The load read ALLOWED from the store each time; only a load that did not overlap a reset keeps it.
 */
class ConsentResetGateTest {
    private val allowed = DiscoveryConsent.ALLOWED
    private val unknown = DiscoveryConsent.UNKNOWN

    @Test fun loadStartedBeforeResetAndPublishedDuringIt() {
        val gate = ConsentResetGate()
        val stamp = gate.loadStarted()
        gate.begin()
        assertEquals(unknown, gate.publishable(stamp, allowed))
        gate.end()
    }

    @Test fun loadStartedBeforeResetAndPublishedAfterIt() {
        // The reported race: load read ALLOWED, the reset ran while `current` was null, then the load published.
        val gate = ConsentResetGate()
        val stamp = gate.loadStarted()
        gate.begin(); gate.end()
        assertEquals(unknown, gate.publishable(stamp, allowed))
    }

    @Test fun loadStartedDuringResetIsDiscardedEvenAfterIt() {
        // It may have read the store before the write was committed.
        val gate = ConsentResetGate()
        gate.begin()
        val stamp = gate.loadStarted()
        assertEquals(unknown, gate.publishable(stamp, allowed))
        gate.end()
        assertEquals(unknown, gate.publishable(stamp, allowed))
    }

    @Test fun loadAfterResetPublishesWhatItRead() {
        val gate = ConsentResetGate()
        gate.begin(); gate.end()
        val stamp = gate.loadStarted()
        assertEquals(allowed, gate.publishable(stamp, allowed))
        assertEquals(DiscoveryConsent.DENIED, gate.publishable(stamp, DiscoveryConsent.DENIED))
    }

    @Test fun withoutResetNothingChanges() {
        val gate = ConsentResetGate()
        assertEquals(allowed, gate.publishable(gate.loadStarted(), allowed))
    }

    @Test fun userChoiceDuringLoadWinsOverTheStoredAnswer() {
        val gate = ConsentResetGate()
        val beforeDeny = gate.loadStarted()
        gate.choose(DiscoveryConsent.DENIED)
        assertEquals(DiscoveryConsent.DENIED, gate.publishable(beforeDeny, allowed))
        val beforeAllow = gate.loadStarted()
        gate.choose(allowed)
        assertEquals(allowed, gate.publishable(beforeAllow, DiscoveryConsent.DENIED))
    }

    @Test fun denialOnPartialIdentitySurvivesFullKeyReturningAndForget() {
        val gate = ConsentResetGate()
        assertEquals(allowed, gate.publishable(gate.loadStarted(), allowed))
        gate.choose(DiscoveryConsent.DENIED) // SSID or gateway unavailable
        assertEquals(DiscoveryConsent.DENIED, gate.publishable(gate.loadStarted(), allowed))
        gate.begin()
        gate.choose(unknown)
        gate.end()
        assertEquals(unknown, gate.publishable(gate.loadStarted(), allowed))
        gate.choose(allowed)
        assertEquals(allowed, gate.publishable(gate.loadStarted(), unknown))
        gate.connectionChanged()
        assertEquals(unknown, gate.publishable(gate.loadStarted(), unknown))
    }

    @Test fun overlappingResets() {
        val gate = ConsentResetGate()
        gate.begin()
        gate.begin()
        gate.end()
        val during = gate.loadStarted()
        assertEquals(unknown, gate.publishable(during, allowed), "one reset still running")
        gate.end()
        assertEquals(allowed, gate.publishable(gate.loadStarted(), allowed))
        assertFailsWith<IllegalStateException> { gate.end() }
    }
}
