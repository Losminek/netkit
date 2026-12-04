package cz.netkit.shared.widget

import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.cellular.CellSignal
import cz.netkit.shared.cellular.CellSignalMetric
import cz.netkit.shared.cellular.cellPrimaryMetric
import cz.netkit.shared.cellular.CellularState
import cz.netkit.shared.cellular.cellQuality
import cz.netkit.shared.cellular.ServingBand
import cz.netkit.shared.cellular.primaryDbm
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * "Mobilní síť" widget (zadání 55, řez S3, D33 §5). The widget shows the last mobile signal read by the app in the
 * foreground: Přehled (live, throttled) or the widget's own refresh tap, which opens a transparent activity for a
 * moment and reads `SignalStrength` / `TelephonyDisplayInfo` / `ServiceState` without location. Per SIM only the
 * operator name, local slot, standard, serving band and signal values are kept — never a cell ID, TAC, PCI, ARFCN, IMSI or number.
 * Pure model and rules; the Android layer stores [CellWidgetData] in `noBackupFilesDir` and draws [CellWidgetView].
 */

/** Maximum duration of a one-off foreground read, including the first service callback. */
const val CELL_WIDGET_READ_MS = 2_500L
const val CELL_WIDGET_SCHEMA = 1
const val CELL_WIDGET_MAX_BYTES = 8 * 1024
const val CELL_WIDGET_MAX_SIMS = 4
const val CELL_WIDGET_OPERATOR_MAX = 40
/** Throttling of Přehled offers: at most one write per interval unless the structure changed. */
const val CELL_WIDGET_WRITE_INTERVAL_MS = 30_000L
/** Older than this the widget greys out and asks for a refresh (same rule as Stav sítě). */
const val CELL_WIDGET_STALE_AFTER_MS = 24L * 60 * 60 * 1000
private const val FUTURE_TOLERANCE_MS = 5L * 60 * 1000

@Serializable
enum class CellWidgetSource { FOREGROUND, WIDGET_REFRESH }

/**
 * One SIM. [rat] is the shown standard, [signalRat] the radio of the gauge and RSRQ, [sinrRat] the radio of SINR;
 * [dbm] is RSRP (LTE/NR), RSCP (3G) or RSSI (2G) by [signalRat]. [atMs] is the wall-clock time of the signal
 * report itself, so a value kept from an older read keeps its own age.
 */
@Serializable
data class CellWidgetSim(
    val slot: Int,
    val dataSim: Boolean,
    val operator: String? = null,
    val rat: String,
    val carrierAggregation: Boolean = false,
    val signalRat: String? = null,
    val dbm: Int? = null,
    val rsrqDb: Int? = null,
    val sinrDb: Int? = null,
    val atMs: Long,
    /** Schema 1 files without this field took SINR from the gauge. */
    val sinrRat: String? = signalRat,
    val band: ServingBand? = null,
    val bandAtMs: Long? = null,
)

/**
 * Snapshot of the widget. [atMs] = when it was read; [askPhoneState] = the app would show more with
 * `READ_PHONE_STATE` (second SIM, standard on API < 31), as `cellularPermissionNeeded` decides.
 */
@Serializable
data class CellWidgetData(
    val schema: Int = CELL_WIDGET_SCHEMA,
    val atMs: Long,
    val source: CellWidgetSource,
    val sims: List<CellWidgetSim> = emptyList(),
    val noSim: Boolean = false,
    val airplane: Boolean = false,
    val askPhoneState: Boolean = false,
)

/** Converts a monitor state; [elapsedNowMs] is the monotonic clock of [nowMs] (the SIM times are elapsedRealtime). */
fun cellWidgetData(state: CellularState, nowMs: Long, elapsedNowMs: Long, source: CellWidgetSource, askPhoneState: Boolean): CellWidgetData =
    CellWidgetData(
        atMs = nowMs, source = source, noSim = state.noSim, airplane = state.airplaneMode, askPhoneState = askPhoneState,
        sims = state.sims.take(CELL_WIDGET_MAX_SIMS).map { sim ->
            val signal = sim.signal
            val sinrSignal = when {
                signal?.sinrDb != null -> signal
                signal?.source == CellRat.NR_NSA || signal?.source == CellRat.NR_SA -> sim.legs.lte
                else -> null
            }
            val service = sim.service?.takeIf { !state.airplaneMode && it.band?.matches(sim.rat) == true }
            CellWidgetSim(
                slot = sim.slotIndex.coerceIn(-1, 15), dataSim = sim.isDataSim,
                operator = sim.operatorName?.trim()?.take(CELL_WIDGET_OPERATOR_MAX)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) },
                rat = sim.rat.name, carrierAggregation = sim.carrierAggregation,
                signalRat = signal?.source?.name, dbm = primaryDbm(signal)?.takeIf { it in DBM_RANGE },
                rsrqDb = signal?.rsrqDb?.takeIf { it in RSRQ_RANGE },
                sinrDb = sinrSignal?.sinrDb?.takeIf { it in SINR_RANGE },
                sinrRat = sinrSignal?.takeIf { it.sinrDb != null }?.source?.name,
                band = service?.band,
                bandAtMs = service?.let { (nowMs - (elapsedNowMs - it.elapsedMs).coerceAtLeast(0)).coerceAtLeast(1) },
                atMs = (nowMs - (elapsedNowMs - sim.elapsedMs).coerceAtLeast(0)).coerceAtLeast(1),
            )
        },
    )

/**
 * A new read keeps the signal of the previous one for a SIM that has no report yet (registration without a
 * signal callback), with the previous time: never a value without its own age.
 */
fun mergeCellWidget(previous: CellWidgetData?, next: CellWidgetData): CellWidgetData {
    if (previous == null) return next
    return next.copy(sims = next.sims.map { sim ->
        val old = previous.sims.firstOrNull { it.slot == sim.slot && it.operator == sim.operator }
        if (sim.dbm == null && sim.band == null && old?.dbm != null && old.atMs <= sim.atMs &&
            sim.rat == old.rat && sim.carrierAggregation == old.carrierAggregation)
            sim.copy(signalRat = old.signalRat, dbm = old.dbm, rsrqDb = old.rsrqDb, sinrDb = old.sinrDb, sinrRat = old.sinrRat, atMs = old.atMs)
        else sim
    })
}

/** What makes a Přehled offer worth an immediate write (not only a value change). */
private fun structure(d: CellWidgetData) = listOf(d.noSim, d.airplane, d.askPhoneState) +
    d.sims.map { sim -> listOf(sim.slot, sim.dataSim, sim.operator, sim.rat, sim.carrierAggregation,
        sim.signalRat, sim.sinrRat.takeIf { sim.sinrDb != null }, sim.dbm == null, sim.band) }

/** True = write [next] now; false = keep it pending until the interval passes (or Přehled leaves: flush). */
fun cellWidgetWriteNow(written: CellWidgetData?, writtenAtElapsedMs: Long?, next: CellWidgetData, nowElapsedMs: Long): Boolean =
    written == null || writtenAtElapsedMs == null || structure(written) != structure(next) ||
        nowElapsedMs - writtenAtElapsedMs >= CELL_WIDGET_WRITE_INTERVAL_MS || nowElapsedMs < writtenAtElapsedMs

private val DBM_RANGE = -160..-20
private val RSRQ_RANGE = -45..20
private val SINR_RANGE = -30..50

private fun validBand(sim: CellWidgetSim): Boolean {
    val band = sim.band ?: return sim.bandAtMs == null
    val standard = CellRat.entries.find { it.name == sim.rat } ?: return false
    return sim.bandAtMs != null && sim.bandAtMs > 0 && band.isValid() && band.matches(standard)
}

private fun validSim(s: CellWidgetSim) = s.atMs > 0 && s.slot in -1..15 && validBand(s) &&
    (s.operator == null || (s.operator.isNotBlank() && s.operator.length <= CELL_WIDGET_OPERATOR_MAX && s.operator.none(Char::isISOControl))) &&
    CellRat.entries.any { it.name == s.rat } && (s.signalRat == null || CellRat.entries.any { it.name == s.signalRat }) &&
    (s.sinrRat == null || CellRat.entries.any { it.name == s.sinrRat }) &&
    (s.dbm == null || s.dbm in DBM_RANGE) && (s.rsrqDb == null || s.rsrqDb in RSRQ_RANGE) && (s.sinrDb == null || s.sinrDb in SINR_RANGE)

fun validCellWidget(d: CellWidgetData) = d.schema == CELL_WIDGET_SCHEMA && d.atMs > 0 && d.sims.size <= CELL_WIDGET_MAX_SIMS && d.sims.all(::validSim)

/** Strict codec of the snapshot file; [decode] returns null for anything not written by [encode]. */
object CellWidgetCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(data: CellWidgetData): String {
        require(validCellWidget(data)) { "invalid cell widget data" }
        return json.encodeToString(CellWidgetData.serializer(), data).also { require(it.length <= CELL_WIDGET_MAX_BYTES) }
    }

    fun decode(text: String): CellWidgetData? {
        if (text.length > CELL_WIDGET_MAX_BYTES) return null
        return try {
            if (json.parseToJsonElement(text).jsonObject["schema"]?.jsonPrimitive?.intOrNull != CELL_WIDGET_SCHEMA) return null
            json.decodeFromString(CellWidgetData.serializer(), text).takeIf(::validCellWidget)
        } catch (_: SerializationException) { null } catch (_: IllegalArgumentException) { null }
    }
}

// --- View ---------------------------------------------------------------------------------------

enum class CellWidgetState {
    /** Nothing read yet: "tap to load". */
    NO_DATA,
    /** Airplane mode at the last read. */
    AIRPLANE,
    /** No active SIM (or no telephony). */
    NO_SIM,
    /** A SIM, but no SIM with a report (no service). */
    NO_SIGNAL,
    FRESH,
    /** The newest signal is older than [CELL_WIDGET_STALE_AFTER_MS] (or in the future): greyed, asks for a refresh. */
    STALE,
}

/**
 * Whether a one-off read (widget refresh) may stop early: airplane mode, no SIM, or every SIM has a signal, a known
 * standard, a service callback (including an unavailable channel) and — where the platform delivers it ([displayInfoExpected]: API 31+, or API 30 with READ_PHONE_STATE) —
 * its `TelephonyDisplayInfo`. Without the last condition a signal arriving first would store LTE ("4G") instead of
 * 4G+ / 5G NSA (review of S3). Otherwise the read takes the last state at its time limit.
 */
fun cellReadComplete(state: CellularState, displayInfoExpected: Boolean): Boolean =
    state.airplaneMode || state.noSim ||
        (state.sims.isNotEmpty() && state.sims.all { it.service != null && it.signal != null && it.rat != CellRat.UNKNOWN && (it.displayInfo || !displayInfoExpected) })

/** Widget label of the standard: 4G, 4G+ (carrier aggregation), 5G NSA, 5G SA, 3G, 2G; null = unknown. */
fun cellStandardLabel(rat: CellRat, carrierAggregation: Boolean): String? = when (rat) {
    CellRat.LTE -> if (carrierAggregation) "4G+" else "4G"
    CellRat.NR_NSA -> "5G NSA"
    CellRat.NR_SA -> "5G SA"
    CellRat.UMTS -> "3G"
    CellRat.GSM -> "2G"
    CellRat.UNKNOWN -> null
}

data class CellWidgetSimView(
    val slot: Int,
    val dataSim: Boolean,
    val operator: String?,
    val standard: String?,
    /** What [dbm] measures, by the RAT of the measurement ([cellPrimaryMetric]); null = plain dBm. */
    val metric: CellSignalMetric?,
    val dbm: Int?,
    val rsrqDb: Int?,
    val sinrDb: Int?,
    val quality: CellQuality,
    val tone: WidgetTone,
    val atMs: Long,
    val signalRat: CellRat?,
    val sinrRat: CellRat?,
    val band: ServingBand?,
)

/**
 * [sims]: data SIM first, as many as the size has room for (1, from 4×2 two); [moreSims] SIMs that did not fit.
 * [askPhoneState]: room for a second SIM, but the permission is missing (a hint opens Přehled, where the card asks).
 */
data class CellWidgetView(
    val state: CellWidgetState,
    val size: WidgetSizeClass,
    val sims: List<CellWidgetSimView>,
    val moreSims: Int,
    val askPhoneState: Boolean,
    val atMs: Long?,
)

/** How many SIMs a layout shows. */
fun cellWidgetSimSlots(size: WidgetSizeClass): Int = when (size) {
    WidgetSizeClass.LARGE, WidgetSizeClass.TALL -> 2
    else -> 1
}

fun cellWidgetView(data: CellWidgetData?, nowMs: Long, size: WidgetSizeClass): CellWidgetView {
    if (data == null) return CellWidgetView(CellWidgetState.NO_DATA, size, emptyList(), 0, false, null)
    val ordered = data.sims.sortedWith(compareBy({ !it.dataSim }, { if (it.slot < 0) Int.MAX_VALUE else it.slot }))
    val withSignal = ordered.filter { it.dbm != null }
    val slots = cellWidgetSimSlots(size)
    val shown = (withSignal.ifEmpty { ordered }).take(slots).map { sim ->
        val rat = CellRat.valueOf(sim.rat)
        val signalRat = sim.signalRat?.let(CellRat::valueOf)
        val quality = signalRat?.let { source ->
            cellQuality(CellSignal(rsrpDbm = sim.dbm.takeIf { cellPrimaryMetric(source).let { it == null || it == CellSignalMetric.RSRP } },
                rsrqDb = sim.rsrqDb, sinrDb = sim.sinrDb,
                rssiDbm = sim.dbm.takeIf { cellPrimaryMetric(source).let { it != null && it != CellSignalMetric.RSRP } }, level = null, source = source))
        } ?: CellQuality.NONE
        CellWidgetSimView(sim.slot, sim.dataSim, sim.operator, cellStandardLabel(rat, sim.carrierAggregation), signalRat?.let(::cellPrimaryMetric),
            sim.dbm, sim.rsrqDb, sim.sinrDb, quality, widgetTone(quality), sim.atMs, signalRat, sim.sinrRat?.let(CellRat::valueOf),
            sim.band?.takeIf { sim.bandAtMs != null && sim.bandAtMs in (nowMs - CELL_WIDGET_STALE_AFTER_MS)..(nowMs + FUTURE_TOLERANCE_MS) })
    }
    val newest = withSignal.maxOfOrNull { it.atMs }
    val state = when {
        data.airplane -> CellWidgetState.AIRPLANE
        data.sims.isEmpty() && data.noSim -> CellWidgetState.NO_SIM
        newest == null -> CellWidgetState.NO_SIGNAL
        newest > nowMs + FUTURE_TOLERANCE_MS || nowMs - newest > CELL_WIDGET_STALE_AFTER_MS -> CellWidgetState.STALE
        else -> CellWidgetState.FRESH
    }
    val visible = if (state == CellWidgetState.FRESH || state == CellWidgetState.STALE) shown else emptyList()
    return CellWidgetView(state, size, visible, (withSignal.size - visible.size).coerceAtLeast(0),
        askPhoneState = data.askPhoneState && slots >= 2 && data.sims.size < 2, atMs = newest ?: data.atMs)
}
