package cz.netkit.shared.widget

import cz.netkit.shared.lan.LanNumericAddress
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.lan.lanNumericAddress
import cz.netkit.shared.lan.sanitizeLanText
import cz.netkit.shared.lan.validLanTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/*
 * "Dostupnost cílů" widget (zadání 55 S4): 1–4 targets of the user's own network (ICMP echo or a TCP port, the same
 * probes as Nástroje) with status, latency and the time of the check. A check runs only after a tap on the widget or,
 * when the instance opted in, at the provider's periodic update (updatePeriodMillis, ≥ 30 min); never in a loop.
 * One check: all targets on the active network, at most [REACH_CONCURRENCY] at once, each probe within
 * [REACH_PROBE_TIMEOUT_MS] (DNS included), the whole check within [REACH_BUDGET_MS].
 */

const val REACH_MAX_TARGETS = 4
const val REACH_LABEL_MAX = 24
const val REACH_BUDGET_MS = 8_000L
const val REACH_CONCURRENCY = 4
const val REACH_PROBE_TIMEOUT_MS = 2_000
/** Periodic checks run only if the last one is at least this old (the provider period is 30 min). */
const val REACH_PERIODIC_MIN_AGE_MS = 25 * 60_000L
/** A "checking" mark older than this is a check interrupted by process death. */
const val REACH_STALE_CHECK_MS = 15_000L

/** [port] null = ICMP echo, otherwise TCP connect to the port. */
data class ReachTarget(val host: String, val port: Int?, val label: String = "") {
    val title: String get() = label.ifEmpty { display }
    /** `host`, `host:port` or `[v6]:port`. */
    val display: String get() = when {
        port == null -> host
        ':' in host -> "[$host]:$port"
        else -> "$host:$port"
    }
}

/**
 * Parses the user's input `host`, `host:port`, `[ipv6]:port` or a bare IPv6 address (ICMP). Hostnames and
 * addresses follow the Tools rules ([validLanTarget]); IPv4 broadcast, multicast and 0.0.0.0 are refused (never a
 * single own device). Returns null for anything else.
 */
fun parseReachTarget(input: String, label: String = ""): ReachTarget? {
    val text = input.trim()
    if (text.isEmpty() || text.length > 260 || text.any { it.isWhitespace() }) return null
    var host = text
    var port: Int? = null
    if (text.startsWith("[")) {
        val end = text.indexOf(']')
        if (end < 0) return null
        host = text.substring(1, end)
        val rest = text.substring(end + 1)
        if (rest.isNotEmpty()) {
            if (!rest.startsWith(":")) return null
            port = parsePort(rest.substring(1)) ?: return null
        }
        if (lanNumericAddress(host) !is LanNumericAddress.V6) return null
    } else if (text.count { it == ':' } == 1) {
        host = text.substringBefore(':')
        port = parsePort(text.substringAfter(':')) ?: return null
    }
    if (!validLanTarget(host)) return null
    ipv4Number(host)?.let { value ->
        val first = (value ushr 24).toInt() and 0xff
        if (value == 0L || value == 0xffffffffL || first in 224..239) return null
    }
    return ReachTarget(host.lowercase(), port, cleanReachLabel(label))
}

private fun parsePort(text: String): Int? = text.takeIf { it.length in 1..5 && it.all { c -> c in '0'..'9' } }?.toInt()?.takeIf { it in 1..65535 }

fun cleanReachLabel(label: String): String =
    sanitizeLanText(label.trim(), REACH_LABEL_MAX).filterNot { it == '|' || it == '\n' }.trim()

/** Stored form: `host|port|label` per line (port empty for ICMP). */
fun encodeReachTargets(targets: List<ReachTarget>): String =
    targets.take(REACH_MAX_TARGETS).joinToString("\n") { "${it.host}|${it.port ?: ""}|${cleanReachLabel(it.label)}" }

/** Strict decode: every line is parsed again with [parseReachTarget]; invalid lines are dropped. */
fun decodeReachTargets(text: String?): List<ReachTarget> {
    if (text.isNullOrEmpty() || text.length > 2048) return emptyList()
    return text.split('\n').mapNotNull { line ->
        val parts = line.split('|')
        if (parts.size != 3) return@mapNotNull null
        val host = parts[0]
        val input = when {
            parts[1].isEmpty() -> host
            ':' in host -> "[$host]:${parts[1]}"
            else -> "$host:${parts[1]}"
        }
        parseReachTarget(input, parts[2])
    }.distinctBy { it.host to it.port }.take(REACH_MAX_TARGETS)
}

/** Result kinds shown by the widget (colour **and** word). REFUSED = the host answered with a TCP reset: it is up. */
enum class ReachStatus(val code: Char) { OK('o'), REFUSED('r'), TIMEOUT('t'), DNS_ERROR('d'), NO_NETWORK('n'), ERROR('e'), UNKNOWN('u') }

data class ReachResult(val status: ReachStatus, val latencyMs: Double? = null)

fun reachTone(status: ReachStatus): WidgetTone = when (status) {
    ReachStatus.OK -> WidgetTone.GOOD
    ReachStatus.REFUSED -> WidgetTone.FAIR
    ReachStatus.TIMEOUT, ReachStatus.DNS_ERROR, ReachStatus.ERROR -> WidgetTone.ERROR
    ReachStatus.NO_NETWORK, ReachStatus.UNKNOWN -> WidgetTone.NEUTRAL
}

/** Stored results: `<code>` or `<code>:<latency ms with one decimal>` per target, `;`-separated. */
fun encodeReachResults(results: List<ReachResult>): String = results.take(REACH_MAX_TARGETS).joinToString(";") { result ->
    val ms = result.latencyMs?.takeIf { it.isFinite() && it >= 0 }?.let { ((it * 10).toLong() / 10.0).toString() }
    if (ms == null) "${result.status.code}" else "${result.status.code}:$ms"
}

fun decodeReachResults(text: String?, count: Int): List<ReachResult> {
    val parts = if (text.isNullOrEmpty() || text.length > 256) emptyList() else text.split(';')
    return (0 until count).map { index ->
        val part = parts.getOrNull(index) ?: return@map ReachResult(ReachStatus.UNKNOWN)
        val status = ReachStatus.entries.firstOrNull { it.code == part.firstOrNull() } ?: return@map ReachResult(ReachStatus.UNKNOWN)
        val ms = if (part.length > 2 && part[1] == ':') part.substring(2).toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..60_000.0 } else null
        ReachResult(status, if (status == ReachStatus.OK || status == ReachStatus.REFUSED) ms else null)
    }
}

/** Platform probe of one target on the network chosen for the whole check (bound sockets, bound DNS). */
fun interface ReachProbe {
    suspend fun probe(target: ReachTarget, timeoutMs: Int): ReachResult
}

/**
 * One check of [targets]. [networkAvailable] false = every target is NO_NETWORK and nothing is sent. Each probe
 * gets [probeTimeoutMs] (a hanging probe becomes TIMEOUT), at most [concurrency] run at once and the whole check ends
 * within [budgetMs]: targets still waiting then become TIMEOUT. A probe failure becomes ERROR, never a crash.
 */
suspend fun runReachCheck(
    targets: List<ReachTarget>,
    networkAvailable: Boolean,
    probe: ReachProbe,
    budgetMs: Long = REACH_BUDGET_MS,
    concurrency: Int = REACH_CONCURRENCY,
    probeTimeoutMs: Int = REACH_PROBE_TIMEOUT_MS,
): List<ReachResult> {
    if (!networkAvailable) return targets.map { ReachResult(ReachStatus.NO_NETWORK) }
    val results = arrayOfNulls<ReachResult>(targets.size)
    val gate = Semaphore(concurrency.coerceIn(1, REACH_CONCURRENCY))
    withTimeoutOrNull(budgetMs) {
        coroutineScope {
            targets.mapIndexed { index, target ->
                async {
                    gate.withPermit {
                        results[index] = withTimeoutOrNull(probeTimeoutMs.toLong() + 250) {
                            try { probe.probe(target, probeTimeoutMs) } catch (e: CancellationException) { throw e } catch (_: Exception) { ReachResult(ReachStatus.ERROR) }
                        } ?: ReachResult(ReachStatus.TIMEOUT)
                    }
                }
            }.awaitAll()
        }
    }
    return results.map { it ?: ReachResult(ReachStatus.TIMEOUT) }
}

/** Whether the provider's periodic update should run a check for this instance. */
fun reachPeriodicDue(periodic: Boolean, lastCheckMs: Long?, nowMs: Long, targetCount: Int): Boolean =
    periodic && targetCount > 0 && (lastCheckMs == null || nowMs - lastCheckMs !in 0 until REACH_PERIODIC_MIN_AGE_MS)

/** A tap is ignored while a (non-stale) check of the same instance runs. */
fun reachCheckRunning(checkingSinceMs: Long?, nowMs: Long): Boolean =
    checkingSinceMs != null && nowMs - checkingSinceMs in 0 until REACH_STALE_CHECK_MS

/** Visible targets of one widget drawing by layout class (the rest is summarized as "+N"). */
fun reachVisibleTargets(size: WidgetSizeClass, count: Int): Int = when (size) {
    WidgetSizeClass.SMALL -> minOf(count, 1)
    WidgetSizeClass.WIDE -> minOf(count, REACH_MAX_TARGETS)
    else -> minOf(count, REACH_MAX_TARGETS)
}

/** Overall tone of a check: the worst target. */
fun reachOverallTone(results: List<ReachResult>): WidgetTone {
    val tones = results.map { reachTone(it.status) }
    return when {
        WidgetTone.ERROR in tones -> WidgetTone.ERROR
        WidgetTone.FAIR in tones -> WidgetTone.FAIR
        tones.isNotEmpty() && tones.all { it == WidgetTone.GOOD } -> WidgetTone.GOOD
        else -> WidgetTone.NEUTRAL
    }
}
