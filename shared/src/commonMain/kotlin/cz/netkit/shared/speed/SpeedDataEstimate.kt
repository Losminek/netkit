package cz.netkit.shared.speed

import cz.netkit.shared.net.NetKind
import kotlin.math.ceil

/** Estimate when no earlier result on the same network type exists (O-3, conservative). */
const val SPEED_DATA_FALLBACK_MB = 200
/** Protocol overhead, warm-up variance and the latency phase on top of the payload. */
private const val SPEED_DATA_MARGIN = 1.2
private const val SPEED_DATA_STEP_MB = 10

/** Information shown before starting a test on a metered network. */
sealed interface SpeedDataEstimate {
    data class Approximate(val megabytes: Int, val fromHistory: Boolean) : SpeedDataEstimate
    data class PayloadUpperBound(val megabytes: Int) : SpeedDataEstimate
    data object Unlimited : SpeedDataEstimate
}

/**
 * iperf3 runs in one direction with an optional per-stream limit. For LibreSpeed and NDT7,
 * estimate both phases from the newest usable internet result on [kind] (history is newest first).
 */
fun estimateSpeedTestData(engine: SpeedEngine, history: List<SpeedRecord>, kind: NetKind,
    iperf: Iperf3Options = Iperf3Options()): SpeedDataEstimate {
    if (engine == SpeedEngine.IPERF3) {
        val bytes = iperf.payloadLimitBytes ?: return SpeedDataEstimate.Unlimited
        val bytesPerMB = 1_000_000L
        return SpeedDataEstimate.PayloadUpperBound(((bytes + bytesPerMB - 1) / bytesPerMB).toInt())
    }
    // A private server (possibly paced with -b) does not measure internet access capacity.
    val internetHistory = history.asSequence().filter { it.engine != SpeedEngine.IPERF3 && it.measuredKind == kind }
    val last = internetHistory.firstOrNull { it.downloadMbps?.let { v -> v.isFinite() && v > 0.0 } == true }
        ?: return SpeedDataEstimate.Approximate(SPEED_DATA_FALLBACK_MB, fromHistory = false)
    val down = last.downloadMbps!!
    val up = last.uploadMbps?.takeIf { it.isFinite() && it >= 0.0 } ?: down
    val (downMs, upMs) = when (engine) {
        SpeedEngine.LIBRESPEED -> SPEED_PHASE_MS to SPEED_PHASE_MS
        else -> Ndt7Protocol.HARD_CAP_MS to Ndt7Protocol.UPLOAD_SEND_MS
    }
    // Mbit/s × s / 8 = MB (decimal megabytes). The epsilon keeps an exact 180.0000001 at 180.
    val megabytes = (down * downMs + up * upMs) / 1000.0 / 8.0 * SPEED_DATA_MARGIN
    val rounded = (ceil(megabytes / SPEED_DATA_STEP_MB - 1e-9) * SPEED_DATA_STEP_MB).coerceIn(SPEED_DATA_STEP_MB.toDouble(), 100_000.0)
    return SpeedDataEstimate.Approximate(rounded.toInt(), fromHistory = true)
}
