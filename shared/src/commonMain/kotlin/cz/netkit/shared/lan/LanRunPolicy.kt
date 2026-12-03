package cz.netkit.shared.lan

import kotlin.math.roundToInt

/*
 * Vlna 6 F4: a ping or TCP ping in Nástroje keeps running when the user switches tab or segment inside
 * the app, and a small chip in the top bar shows it with Stop. Leaving the app (Activity.onStop) still
 * stops every run (D29: nothing runs in the background). Scans and other tools stop on navigation as before.
 */

enum class LanRunKind { PING, TCP_PING, MTU_SWEEP, OTHER }

/** True for a run that survives a tab or segment switch inside the visible app. */
fun lanRunSurvivesNavigation(kind: LanRunKind): Boolean = kind == LanRunKind.PING || kind == LanRunKind.TCP_PING

/** Content of the top-bar chip: target (with port for TCP ping), last RTT, loss over the whole run. */
data class PingChip(val tcp: Boolean, val target: String, val lastRttMs: Double?, val lossPercent: Int?)

/**
 * Chip for a running ping-like tool, null for any other run. [lastRttMs] is the latest sample (null = the
 * last probe was lost or none yet); [lossPercent] counts every sent probe, not only the visible window.
 */
fun pingChip(kind: LanRunKind, target: String, port: Int?, samples: List<Double?>, sent: Int, received: Int): PingChip? {
    if (!lanRunSurvivesNavigation(kind) || target.isBlank()) return null
    val tcp = kind == LanRunKind.TCP_PING
    val host = target.trim().let { if (':' in it) "[$it]" else it }
    val shown = if (tcp && port != null) "$host:$port" else target.trim()
    val loss = if (sent <= 0) null else (100.0 * (sent - received.coerceIn(0, sent)) / sent).roundToInt()
    return PingChip(tcp, shown, samples.lastOrNull(), loss)
}
