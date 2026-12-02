package cz.netkit.shared.lan

/**
 * Guards the auto-discovery consent read while a network loads against "forget all consents"
 * (zadání 46, revize kolo 2). A load can read the old ALLOWED before the reset deletes it and
 * publish it afterwards; the reset itself cannot fix a network that was still loading. Every load
 * takes a [loadStarted] stamp; [begin] and [end] of a reset both advance the epoch, so a load that
 * overlapped a reset in any way (started before, or started during it) publishes UNKNOWN, which is
 * the value the reset leaves anyway. Loads started after the reset publish what they read.
 *
 * Not thread-safe: the owner (LanDevicesViewModel) uses it on the main thread only.
 */
class ConsentResetGate {
    private var epoch = 0
    private var running = 0

    /** Token for a network load starting now. */
    fun loadStarted(): Int = epoch

    /** A reset starts; call [end] when it finished (also when it failed or was cancelled). */
    fun begin() {
        epoch++
        running++
    }

    fun end() {
        check(running > 0) { "end() without begin()" }
        epoch++
        running--
    }

    /** The consent a load with [stamp] may publish. */
    fun publishable(stamp: Int, loaded: DiscoveryConsent): DiscoveryConsent =
        if (stamp != epoch || running > 0) DiscoveryConsent.UNKNOWN else loaded
}
