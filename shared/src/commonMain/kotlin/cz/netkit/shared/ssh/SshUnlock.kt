package cz.netkit.shared.ssh

/** In-memory grant. Zero authorizes the current view, but never a subsequent protected action. */
data class SshUnlock(val enabled: Boolean = false, val minutes: Int = 5, val authenticatedAt: Long? = null) {
    init { require(minutes in 0..15) }

    fun remaining(now: Long): Long {
        val start = authenticatedAt ?: return 0
        if (now < start) return 0
        return (minutes * 60_000L - (now - start)).coerceAtLeast(0)
    }

    fun canReuse(now: Long) = !enabled || remaining(now) > 0
    fun canView(now: Long) = canReuse(now) || (minutes == 0 && authenticatedAt != null && now >= authenticatedAt)

    /**
     * Settings changed while this grant is held. The authentication is kept and judged by the new
     * limit: a shorter limit that has already passed locks now; zero keeps the current view and
     * only the next protected action asks again.
     */
    fun reconfigure(enabled: Boolean, minutes: Int, now: Long): SshUnlock {
        val next = copy(enabled = enabled, minutes = minutes)
        return if (next.authenticatedAt != null && !next.canView(now)) next.copy(authenticatedAt = null) else next
    }

    /** Delay until the view locks, or null when no timer is needed (disabled, not authenticated, zero minutes). */
    fun expiresIn(now: Long): Long? = if (!enabled || minutes == 0 || authenticatedAt == null) null else remaining(now)
}
