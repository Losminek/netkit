package cz.netkit.shared.lan

/**
 * Resolves asynchronous consent reads on the current Wi-Fi connection. An explicit [choose]
 * wins over all fingerprint reads until [connectionChanged]. A reset also invalidates reads
 * that overlapped the deletion, including when a new connection had no choice of its own.
 *
 * Not thread-safe: the owner (LanDevicesViewModel) uses it on the main thread only.
 */
class ConsentResetGate {
    private var epoch = 0
    private var running = 0

    // An explicit choice belongs to the connection, whose fingerprint may temporarily change.
    private var choice: DiscoveryConsent? = null

    fun choose(consent: DiscoveryConsent) {
        choice = consent
    }

    fun connectionChanged() {
        choice = null
    }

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
        choice ?: if (stamp != epoch || running > 0) DiscoveryConsent.UNKNOWN else loaded
}
