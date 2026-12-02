package cz.netkit.app.lan

import cz.netkit.shared.lan.PingReply
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** One cancellable sequence. The caller captures its confirmed route and target once. */
internal suspend fun tracePath(
    target: String,
    localAddress: String?,
    probe: suspend (Int) -> PingReply,
    record: suspend (Int, String, PingReply) -> Unit,
    awaitContinue: suspend () -> Unit,
): Boolean {
    var knownHop = false
    for (ttl in 1..30) {
        currentCoroutineContext().ensureActive()
        val reply = probe(ttl)
        currentCoroutineContext().ensureActive()
        val reached = reply.milliseconds != null
        val address = if (reached) target else reply.hop?.takeUnless { it == localAddress }.orEmpty()
        if (address.isNotEmpty()) knownHop = true
        record(ttl, address, reply)
        if (reached) return true
        if (ttl == 5 && !knownHop) awaitContinue()
    }
    return false
}
