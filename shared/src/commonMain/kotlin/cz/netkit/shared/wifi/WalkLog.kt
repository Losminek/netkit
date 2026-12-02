package cz.netkit.shared.wifi

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/*
 * Zadání 38 §2.4: "Záznam obchůzky" (walk / roaming log) of the Overview screen.
 *
 * While recording, the live telemetry's 1 Hz link reading becomes one [WalkSample] (RSSI, BSSID,
 * channel, link rates and the latest gateway echo). Roaming (from [RoamingDetector]) and channel
 * changes of the same AP become [WalkEvent]s, the user adds text marks of the place. Memory only,
 * at most [WALK_MAX_SAMPLES] samples / [WALK_MAX_DURATION_MS]; the recording stops when the
 * Overview stops sampling (app in background, other tab). Resolution is one second: the length
 * of a hand-over cannot be determined from it.
 */

const val WALK_MAX_SAMPLES = 7_200
const val WALK_MAX_DURATION_MS = 2 * 60 * 60 * 1_000L
const val WALK_MARK_MAX_LENGTH = 40
/** Two link readings closer than this are one sample (1 Hz with jitter). */
const val WALK_MIN_SAMPLE_SPACING_MS = 500L

enum class WalkStatus { IDLE, RECORDING, STOPPED }
enum class WalkStopReason { USER, SAMPLE_LIMIT, DURATION_LIMIT, PAUSED }
enum class WalkEventKind { ROAMING, CHANNEL_CHANGE, MARK }
enum class WalkMarkResult { ADDED, EMPTY, TOO_LONG, NOT_RECORDING }

/**
 * One 1 Hz reading; null = not available at that moment (no Wi-Fi, redacted, no echo yet).
 * [gatewayMs] / [gatewayLost] summarize the gateway echoes that **completed** since the previous
 * sample (by completion time): the newest reply time, and whether at least one echo was lost.
 * An echo that times out after the sample of its second lands on the next sample.
 */
data class WalkSample(
    val elapsedMs: Long,
    val rssiDbm: Int?,
    val bssid: String?,
    val channel: Int?,
    val rxLinkMbps: Int?,
    val txLinkMbps: Int?,
    val gatewayMs: Double?,
    val gatewayLost: Boolean,
)

/** [detail]: "from → to" BSSIDs for roaming, "6 → 11" for a channel change, the text of a mark. */
data class WalkEvent(val elapsedMs: Long, val kind: WalkEventKind, val detail: String)

data class WalkSummary(
    val durationMs: Long,
    val samples: Int,
    val roamings: Int,
    val channelChanges: Int,
    val marks: Int,
    val minRssiDbm: Int?,
    val gatewaySent: Int,
    val gatewayLost: Int,
    val stopReason: WalkStopReason?,
)

/** Immutable copy of a recording for the UI and the export. */
data class WalkLog(
    val status: WalkStatus,
    val startedElapsedMs: Long?,
    val startedEpochMs: Long?,
    val stoppedElapsedMs: Long?,
    val samples: List<WalkSample>,
    val events: List<WalkEvent>,
    val summary: WalkSummary?,
) {
    companion object { val EMPTY = WalkLog(WalkStatus.IDLE, null, null, null, emptyList(), emptyList(), null) }
}

/** Not thread-safe: confine to one thread (the ViewModel's main dispatcher). */
class WalkRecorder(
    val maxSamples: Int = WALK_MAX_SAMPLES,
    val maxDurationMs: Long = WALK_MAX_DURATION_MS,
) {
    init { require(maxSamples > 0 && maxDurationMs > 0) }

    var status: WalkStatus = WalkStatus.IDLE
        private set
    var stopReason: WalkStopReason? = null
        private set
    private var startedElapsedMs: Long? = null
    private var startedEpochMs: Long? = null
    private var stoppedElapsedMs: Long? = null
    private val samples = ArrayList<WalkSample>()
    private val events = ArrayList<WalkEvent>()
    private var gatewaySent = 0
    private var gatewayLost = 0
    /** Completed echoes (completion time, reply ms or null = lost) not yet attached to a sample. */
    private val pendingGateway = ArrayList<Pair<Long, Double?>>()
    private var lastBssid: String? = null
    private var lastChannel: Int? = null
    /** Bumped on every change; lets the UI layer skip rebuilding an unchanged [snapshot]. */
    var revision: Long = 0
        private set

    val sampleCount: Int get() = samples.size

    /** Starts a new recording, discarding any previous one. */
    fun start(elapsedMs: Long, epochMs: Long) {
        clear()
        status = WalkStatus.RECORDING
        startedElapsedMs = elapsedMs
        startedEpochMs = epochMs
        revision++
    }

    /**
     * Result of one gateway echo (only OK or lost, not "no Wi-Fi"), counted while recording.
     * [completedElapsedMs] is when the result became known (a timeout ends ~1 s after the probe
     * started); the result waits for the first sample at or after that time, however late.
     */
    fun observeGateway(completedElapsedMs: Long, milliseconds: Double?, lost: Boolean) {
        if (status != WalkStatus.RECORDING || !withinStart(completedElapsedMs)) return
        gatewaySent++
        if (lost) gatewayLost++
        pendingGateway += completedElapsedMs to (if (lost) null else milliseconds)
        revision++
    }

    /** Removes and summarizes the pending echoes completed at or before [elapsedMs]. */
    private fun takeGateway(elapsedMs: Long?): Pair<Double?, Boolean> {
        val taken = pendingGateway.filter { elapsedMs == null || it.first <= elapsedMs }
        if (taken.isEmpty()) return null to false
        pendingGateway.removeAll(taken.toSet())
        val newestReply = taken.filter { it.second != null }.maxByOrNull { it.first }?.second
        return newestReply to taken.any { it.second == null }
    }

    /**
     * One link reading. Returns `true` when it became a sample. Readings closer than
     * [WALK_MIN_SAMPLE_SPACING_MS] to the previous sample are dropped; the duration and sample
     * limits stop the recording ([WalkStopReason.DURATION_LIMIT], [WalkStopReason.SAMPLE_LIMIT]).
     */
    fun sample(elapsedMs: Long, rssiDbm: Int?, bssid: String?, channel: Int?, rxLinkMbps: Int?, txLinkMbps: Int?,
               roam: RoamingEvent? = null): Boolean {
        if (status != WalkStatus.RECORDING) return false
        val start = startedElapsedMs ?: return false
        if (elapsedMs < start) return false
        if (elapsedMs - start >= maxDurationMs) { stop(start + maxDurationMs, WalkStopReason.DURATION_LIMIT); return false }
        samples.lastOrNull()?.let { if (elapsedMs - it.elapsedMs < WALK_MIN_SAMPLE_SPACING_MS) return false }
        // Every completed echo lands on exactly one sample (the first one after its completion).
        val (gatewayMs, gatewayLostHere) = takeGateway(elapsedMs)
        val current = usableBssid(bssid)
        samples += WalkSample(elapsedMs, rssiDbm, current, channel, rxLinkMbps, txLinkMbps, gatewayMs, gatewayLostHere)
        if (roam != null) {
            events += WalkEvent(elapsedMs, WalkEventKind.ROAMING, "${roam.fromBssid} → ${roam.toBssid}")
        } else if (channel != null) {
            val previous = lastChannel
            val sameAp = current == null || lastBssid == null || current == lastBssid
            if (previous != null && previous != channel && sameAp)
                events += WalkEvent(elapsedMs, WalkEventKind.CHANNEL_CHANGE, "$previous → $channel")
        }
        if (channel != null) lastChannel = channel
        if (current != null) lastBssid = current
        revision++
        if (samples.size >= maxSamples) stop(elapsedMs, WalkStopReason.SAMPLE_LIMIT)
        return true
    }

    /** Adds a mark of the place (trimmed, control characters → space, 1..[WALK_MARK_MAX_LENGTH] characters). */
    fun mark(elapsedMs: Long, text: String): WalkMarkResult {
        if (status != WalkStatus.RECORDING || !withinStart(elapsedMs)) return WalkMarkResult.NOT_RECORDING
        val clean = sanitizeWalkMark(text)
        if (clean.isEmpty()) return WalkMarkResult.EMPTY
        if (clean.length > WALK_MARK_MAX_LENGTH) return WalkMarkResult.TOO_LONG
        events += WalkEvent(elapsedMs, WalkEventKind.MARK, clean)
        revision++
        return WalkMarkResult.ADDED
    }

    /** Ends the recording; data stays until [start] or [clear]. No effect unless recording. */
    fun stop(elapsedMs: Long, reason: WalkStopReason) {
        if (status != WalkStatus.RECORDING) return
        status = WalkStatus.STOPPED
        stopReason = reason
        // Echoes completed after the last sample still belong to the recording: attach them to it,
        // so a final loss counted in the summary is also visible in the samples.
        samples.lastOrNull()?.let { last ->
            val (gatewayMs, lost) = takeGateway(null)
            samples[samples.lastIndex] = last.copy(gatewayMs = gatewayMs ?: last.gatewayMs, gatewayLost = last.gatewayLost || lost)
        }
        pendingGateway.clear()
        stoppedElapsedMs = maxOf(elapsedMs, startedElapsedMs ?: elapsedMs)
        revision++
    }

    fun clear() {
        status = WalkStatus.IDLE
        stopReason = null
        startedElapsedMs = null
        startedEpochMs = null
        stoppedElapsedMs = null
        samples.clear()
        events.clear()
        gatewaySent = 0
        gatewayLost = 0
        pendingGateway.clear()
        lastBssid = null
        lastChannel = null
        revision++
    }

    /** Summary up to [nowElapsedMs] while recording, or up to the stop. Null when idle. */
    fun summary(nowElapsedMs: Long): WalkSummary? {
        val start = startedElapsedMs ?: return null
        val end = stoppedElapsedMs ?: nowElapsedMs
        return WalkSummary(
            durationMs = (end - start).coerceIn(0, maxDurationMs),
            samples = samples.size,
            roamings = events.count { it.kind == WalkEventKind.ROAMING },
            channelChanges = events.count { it.kind == WalkEventKind.CHANNEL_CHANGE },
            marks = events.count { it.kind == WalkEventKind.MARK },
            minRssiDbm = samples.mapNotNull { it.rssiDbm }.minOrNull(),
            gatewaySent = gatewaySent,
            gatewayLost = gatewayLost,
            stopReason = stopReason,
        )
    }

    fun snapshot(nowElapsedMs: Long): WalkLog = WalkLog(status, startedElapsedMs, startedEpochMs, stoppedElapsedMs,
        samples.toList(), events.toList(), summary(nowElapsedMs))

    private fun withinStart(elapsedMs: Long): Boolean = startedElapsedMs?.let { elapsedMs >= it } == true
}

fun sanitizeWalkMark(text: String): String =
    text.map { if (it.isISOControl() || it == ' ' || it == ' ') ' ' else it }.joinToString("").trim()

// --- Export ----------------------------------------------------------------------------------

const val WALK_EXPORT_FORMAT = "netkit-wifi-walk"

@Serializable
data class WalkExportSample(
    val time: String, val offsetS: Double, val rssiDbm: Int?, val bssid: String?, val channel: Int?,
    val rxLinkMbps: Int?, val txLinkMbps: Int?, val gatewayMs: Double?, val gatewayLost: Boolean,
)

@Serializable
data class WalkExportEvent(val time: String, val offsetS: Double, val kind: String, val detail: String)

@Serializable
data class WalkExportSummary(
    val durationS: Double, val samples: Int, val roamings: Int, val channelChanges: Int, val marks: Int,
    val minRssiDbm: Int?, val gatewaySent: Int, val gatewayLost: Int, val stopReason: String?,
)

@Serializable
data class WalkExportDocument(
    val format: String = WALK_EXPORT_FORMAT,
    val version: Int = WIFI_EXPORT_VERSION,
    val startedAt: String,
    /** The resolution of every time below. */
    val sampleIntervalS: Int = 1,
    val summary: WalkExportSummary,
    val samples: List<WalkExportSample>,
    val events: List<WalkExportEvent>,
)

private val walkJson = Json { prettyPrint = true; encodeDefaults = true }

private const val WALK_CSV_HEADER = "type,time,offset_s,rssi_dbm,bssid,channel,rx_link_mbps,tx_link_mbps,gateway_ms,gateway_lost,detail"

/** Export text of a finished recording; null while idle or still recording (the UI exports only after stop). */
fun walkExportText(log: WalkLog, format: WifiExportFormat): String? =
    if (log.status == WalkStatus.STOPPED) exportWalkLog(log, format) else null

/**
 * Serializes a recording. CSV is one table ordered by time: `sample` rows and `roaming`,
 * `channel_change` and `mark` rows (text in `detail`); the summary is only in JSON.
 * Null when the log was never started.
 */
fun exportWalkLog(log: WalkLog, format: WifiExportFormat): String? {
    val start = log.startedElapsedMs ?: return null
    val startEpoch = log.startedEpochMs ?: return null
    val summary = log.summary ?: return null
    fun time(elapsed: Long) = isoUtc(startEpoch + (elapsed - start))
    fun offset(elapsed: Long) = (elapsed - start) / 1000.0
    fun kind(kind: WalkEventKind) = when (kind) {
        WalkEventKind.ROAMING -> "roaming"
        WalkEventKind.CHANNEL_CHANGE -> "channel_change"
        WalkEventKind.MARK -> "mark"
    }
    fun gateway(ms: Double?) = ms?.let { kotlin.math.round(it * 1000.0) / 1000.0 }
    return when (format) {
        WifiExportFormat.JSON -> walkJson.encodeToString(WalkExportDocument(
            startedAt = isoUtc(startEpoch),
            summary = WalkExportSummary(summary.durationMs / 1000.0, summary.samples, summary.roamings, summary.channelChanges,
                summary.marks, summary.minRssiDbm, summary.gatewaySent, summary.gatewayLost, summary.stopReason?.name),
            samples = log.samples.map {
                WalkExportSample(time(it.elapsedMs), offset(it.elapsedMs), it.rssiDbm, it.bssid, it.channel, it.rxLinkMbps,
                    it.txLinkMbps, gateway(it.gatewayMs), it.gatewayLost)
            },
            events = log.events.map { WalkExportEvent(time(it.elapsedMs), offset(it.elapsedMs), kind(it.kind), it.detail) },
        )) + "\n"
        WifiExportFormat.CSV -> buildString {
            append(WALK_CSV_HEADER).append('\n')
            // Stable merge: a sample comes before the events of the same instant.
            val rows = log.samples.map {
                WalkCsvRow(it.elapsedMs, 0, listOf("sample", csvText(time(it.elapsedMs)), offset(it.elapsedMs).toString(),
                    csvNumber(it.rssiDbm), csvText(it.bssid), csvNumber(it.channel), csvNumber(it.rxLinkMbps),
                    csvNumber(it.txLinkMbps), csvNumber(gateway(it.gatewayMs)), it.gatewayLost.toString(), ""))
            } + log.events.map {
                WalkCsvRow(it.elapsedMs, 1, listOf(kind(it.kind), csvText(time(it.elapsedMs)), offset(it.elapsedMs).toString(),
                    "", "", "", "", "", "", "", csvText(it.detail)))
            }
            rows.sortedWith(compareBy<WalkCsvRow> { it.elapsedMs }.thenBy { it.order })
                .forEach { append(it.cells.joinToString(",")).append('\n') }
        }
    }
}

private class WalkCsvRow(val elapsedMs: Long, val order: Int, val cells: List<String>)
