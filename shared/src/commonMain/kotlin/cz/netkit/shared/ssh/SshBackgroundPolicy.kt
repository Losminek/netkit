package cz.netkit.shared.ssh

/**
 * Monotonic clock, including device sleep. Re-entering the foreground also checks an expired deadline.
 * [graceMillis] is [BACKGROUND_GRACE_MILLIS] in the app; instrumentation shortens it (zadání 42 AC-001).
 */
class SshBackgroundPolicy(private val graceMillis: Long, private val nowMillis: () -> Long) {
    /** The pre-42 signature, `SshBackgroundPolicy(nowMillis)`, used by iOS (`IosSshLifecycle`) and tests. */
    constructor(nowMillis: () -> Long) : this(BACKGROUND_GRACE_MILLIS, nowMillis)
    init { require(graceMillis > 0) }
    private var deadline: Long? = null
    fun background() { if (deadline == null) deadline = nowMillis() + graceMillis }
    fun remainingMillis(): Long? = deadline?.let { (it - nowMillis()).coerceAtLeast(0L) }
    fun expired(): Boolean = remainingMillis() == 0L
    fun foreground(): Boolean = expired().also { deadline = null }
    companion object { const val BACKGROUND_GRACE_MILLIS = 5 * 60 * 1000L }
}

/**
 * Zadání 42: the foreground service runs for the whole time at least one session is live (connecting or
 * connected), never without one, and only when the user allows notifications. Without it the sessions
 * keep the 5-minute background limit of [SshBackgroundPolicy].
 */
fun sshServiceWanted(liveSessions: Int, notificationsAllowed: Boolean): Boolean = liveSessions > 0 && notificationsAllowed

/** An expired background deadline closes sessions only when the foreground service does not keep them. */
fun sshBackgroundCloses(expired: Boolean, serviceForeground: Boolean): Boolean = expired && !serviceForeground
