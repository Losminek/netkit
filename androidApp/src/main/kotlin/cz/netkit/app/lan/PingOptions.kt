package cz.netkit.app.lan

import cz.netkit.shared.backup.TOOL_DEFAULT_PING_COUNT
import cz.netkit.shared.backup.TOOL_DEFAULT_PING_PAYLOAD
import cz.netkit.shared.backup.TOOL_DEFAULT_PING_SECONDS
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import kotlin.math.roundToLong

@Serializable
data class PingFields(
    val count: String = TOOL_DEFAULT_PING_COUNT,
    val seconds: String = TOOL_DEFAULT_PING_SECONDS,
    val payload: String = TOOL_DEFAULT_PING_PAYLOAD,
    val df: Boolean = false,
) {
    internal fun options(dfSupported: Boolean): PingOptions? {
        val countLimit = if (count.isBlank()) null else count.toIntOrNull()?.takeIf { it in 1..1000 } ?: return null
        val interval = seconds.replace(',', '.').toDoubleOrNull()?.takeIf { it in 0.2..10.0 } ?: return null
        val bytes = payload.toIntOrNull()?.takeIf { it in 0..1472 } ?: return null
        return PingOptions(countLimit, (interval * 1000).roundToLong(), bytes, df && dfSupported)
    }
}

internal data class PingOptions(val count: Int?, val intervalMs: Long, val payload: Int, val df: Boolean)
internal suspend fun runPingSeries(options: PingOptions, nowMs: () -> Long, probe: suspend () -> Unit) {
    var sent = 0L
    while (options.count == null || sent < options.count) {
        currentCoroutineContext().ensureActive()
        val started = nowMs()
        probe()
        sent++
        if (sent == options.count?.toLong()) break
        delay((options.intervalMs - (nowMs() - started)).coerceAtLeast(0))
    }
}

internal enum class DfProbe { REPLY, TOO_LARGE, NO_REPLY }
internal enum class SweepLimit { SIZE_OR_MAXIMUM, NO_BASELINE, SOFT_TIMEOUT }
internal data class SweepResult(val bestPayload: Int?, val limit: SweepLimit)

internal suspend fun findMtuPayload(probe: suspend (Int) -> DfProbe): SweepResult {
    suspend fun probeWithRetry(size: Int): DfProbe {
        currentCoroutineContext().ensureActive()
        val first = probe(size)
        if (first != DfProbe.NO_REPLY) return first
        currentCoroutineContext().ensureActive()
        return probe(size)
    }

    var best = 548
    when (probeWithRetry(best)) {
        DfProbe.NO_REPLY -> return SweepResult(null, SweepLimit.NO_BASELINE)
        DfProbe.TOO_LARGE -> return SweepResult(null, SweepLimit.SIZE_OR_MAXIMUM)
        DfProbe.REPLY -> Unit
    }

    var high = 1472
    var limit = SweepLimit.SIZE_OR_MAXIMUM
    while (best < high) {
        val payload = (best + high + 1) / 2
        when (probeWithRetry(payload)) {
            DfProbe.REPLY -> best = payload
            DfProbe.TOO_LARGE -> {
                high = payload - 1
                limit = SweepLimit.SIZE_OR_MAXIMUM
            }
            DfProbe.NO_REPLY -> {
                currentCoroutineContext().ensureActive()
                if (probe(best) != DfProbe.REPLY) return SweepResult(null, SweepLimit.NO_BASELINE)
                high = payload - 1
                limit = SweepLimit.SOFT_TIMEOUT
            }
        }
    }
    return SweepResult(best, limit)
}
