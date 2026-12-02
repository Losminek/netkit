package cz.netkit.shared.ssh

import kotlin.test.*

class SshBackgroundPolicyTest {
    @Test fun foregroundBeforeDeadlineKeepsSessionAndResetsNextGracePeriod() {
        var now = 1000L
        val policy = SshBackgroundPolicy { now }
        assertFalse(policy.expired())
        policy.background()
        now += 299999
        assertFalse(policy.foreground())
        assertNull(policy.remainingMillis())
        policy.background()
        assertEquals(300000L, policy.remainingMillis())
    }
    @Test fun deadlineIncludesSuspendAndCannotBeExtendedByRepeatedStops() {
        var now = 0L
        val policy = SshBackgroundPolicy { now }
        policy.background()
        now = 200000
        policy.background()
        assertEquals(100000L, policy.remainingMillis())
        now = 300000
        assertTrue(policy.expired())
        assertTrue(policy.foreground())
        assertFalse(policy.expired())
    }
}

class SshKeepAliveTest {
    @Test fun serviceOnlyWithLiveSessionAndNotifications() {
        assertFalse(sshServiceWanted(0, true), "no session → no service")
        assertFalse(sshServiceWanted(2, false), "notifications denied → 5-minute fallback, no service")
        assertTrue(sshServiceWanted(1, true))
    }
    @Test fun serviceKeepsSessionsPastTheDeadline() {
        assertTrue(sshBackgroundCloses(expired = true, serviceForeground = false))
        assertFalse(sshBackgroundCloses(expired = true, serviceForeground = true))
        assertFalse(sshBackgroundCloses(expired = false, serviceForeground = false))
    }
    /** iOS calls `SshBackgroundPolicy(nowMillis)` with a function value (not a trailing lambda): keep that form. */
    @Test fun positionalClockKeepsTheFiveMinuteDefault() {
        var now = 0L
        val clock: () -> Long = { now }
        val policy = SshBackgroundPolicy(clock)
        policy.background()
        assertEquals(SshBackgroundPolicy.BACKGROUND_GRACE_MILLIS, policy.remainingMillis())
        now = SshBackgroundPolicy.BACKGROUND_GRACE_MILLIS
        assertTrue(policy.expired())
    }
    @Test fun shortenedGraceForInstrumentation() {
        var now = 0L
        val policy = SshBackgroundPolicy(graceMillis = 3000) { now }
        policy.background()
        assertEquals(3000L, policy.remainingMillis())
        now = 3000
        assertTrue(policy.expired())
        assertFailsWith<IllegalArgumentException> { SshBackgroundPolicy(graceMillis = 0) { 0L } }
    }
}
