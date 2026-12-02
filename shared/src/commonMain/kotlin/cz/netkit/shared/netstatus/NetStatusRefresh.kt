package cz.netkit.shared.netstatus

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Whole refresh tap: read, write and redraw, inside the receiver's ~10 s (zadání 37 §2.2). */
const val NET_STATUS_REFRESH_BUDGET_MS = 8_000L
/** The radio read alone (binder calls); the rest of the budget is for the write and the redraw. */
const val NET_STATUS_REFRESH_READ_MS = 3_000L

/**
 * What the refresh tap may read: radio values only. There is deliberately no SSID/BSSID here — the
 * platform reader runs without location (no `FLAG_INCLUDE_LOCATION_INFO`) and without network traffic.
 */
data class NetStatusRadioReading(val frequencyMhz: Int?, val rssiDbm: Int?, val rxLinkMbps: Int?, val txLinkMbps: Int?)

fun interface NetStatusRadioReader {
    /** The connected Wi-Fi link, or `null` without a Wi-Fi network. Must be cancellable. */
    suspend fun read(): NetStatusRadioReading?
}

enum class NetStatusRefreshResult { UPDATED, NO_WIFI, TIMEOUT, FAILED }

/**
 * The widget's refresh tap: reads the current radio values and stores them as a new
 * [NetStatusRadioSource.WIDGET_REFRESH] radio part; everything else (SSID, gateway, speed test,
 * public IP, width) stays from the snapshot with its own time. No Wi-Fi = a radio part with `wifi=false`.
 * The whole call ends within [budgetMs] even if the reader or the store hangs (then nothing changes).
 */
suspend fun refreshNetStatus(
    reader: NetStatusRadioReader,
    recorder: NetStatusRecorder,
    nowMs: () -> Long,
    budgetMs: Long = NET_STATUS_REFRESH_BUDGET_MS,
    readMs: Long = NET_STATUS_REFRESH_READ_MS,
): NetStatusRefreshResult = withTimeoutOrNull(budgetMs) {
    val reading = try {
        withTimeoutOrNull(minOf(readMs, budgetMs)) { Result.success(reader.read()) }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        Result.failure<NetStatusRadioReading?>(IllegalStateException("read failed"))
    } ?: return@withTimeoutOrNull NetStatusRefreshResult.TIMEOUT
    if (reading.isFailure) return@withTimeoutOrNull NetStatusRefreshResult.FAILED
    val value = reading.getOrNull()
    val at = nowMs()
    val radio = if (value == null) NetStatusRadio(atMs = at, wifi = false, source = NetStatusRadioSource.WIDGET_REFRESH)
        else netStatusRadio(at, value.frequencyMhz, value.rssiDbm, value.rxLinkMbps, value.txLinkMbps, NetStatusRadioSource.WIDGET_REFRESH)
    try {
        recorder.applyNow(NetStatusPatch(radio = radio))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        return@withTimeoutOrNull NetStatusRefreshResult.FAILED
    }
    if (value == null) NetStatusRefreshResult.NO_WIFI else NetStatusRefreshResult.UPDATED
} ?: NetStatusRefreshResult.TIMEOUT

private const val REFRESH_DATA_PREFIX = "netkit-netstatus://refresh/"

/**
 * Data URI of one widget's refresh broadcast: it gives every widget its own PendingIntent identity and
 * carries nothing but the app widget ID.
 */
fun netStatusRefreshData(appWidgetId: Int): String = REFRESH_DATA_PREFIX + appWidgetId

/** The app widget ID of [netStatusRefreshData], or `null` for anything else. */
fun parseNetStatusRefreshData(data: String?): Int? {
    val id = data?.removePrefix(REFRESH_DATA_PREFIX)?.takeIf { it != data } ?: return null
    if (id.isEmpty() || id.length > 10 || !id.all { it in '0'..'9' }) return null
    return id.toIntOrNull()?.takeIf { it > 0 }
}
