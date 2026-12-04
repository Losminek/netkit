package cz.netkit.shared.cellular

/*
 * Cell detail of one SIM (zadání 53, D31): serving LTE/NR cells and up to 16 neighbours, from
 * `TelephonyManager.requestCellInfoUpdate` (built by the Android layer). Pure logic, no `android.*`.
 * Cell ID + TAC are a location hint: the result lives only in UI memory, it is never stored,
 * exported, shared or sent (docs/bezpecnost.md § Detail buňky).
 *
 * Value ranges (developer.android.com, verified 2026-12-01):
 * - CellIdentityLte: EARFCN 18 bit (0..262143), PCI 0..503, CI 28 bit (0..268435455), TAC 16 bit
 *   (0..65535), getBandwidth in kHz (no documented range; LTE channels are 1.4..20 MHz, TS 36.101 §5.6),
 *   getBands API 30+.
 * - CellIdentityNr: NR-ARFCN 0..3279165, PCI 0..1007, NCI 36 bit (0..68719476735, unknown
 *   = CellInfo.UNAVAILABLE_LONG), TAC 24 bit (0..16777215), getBands API 30+.
 * - CellSignalStrengthLte.getTimingAdvance 0..1282; CellSignalStrengthNr.getTimingAdvanceMicros
 *   (API 34) raw TS 38.213 §4.2 T_A index 0..3846 despite the name.
 * - CellInfo.CONNECTION_NONE 0, PRIMARY_SERVING 1, SECONDARY_SERVING 2, UNKNOWN Int.MAX_VALUE.
 *
 * Band tables: 3GPP TS 36.101 Table 5.7.3-1 (E-UTRA DL EARFCN: F_DL = F_DL_low + 0.1 (N_DL - N_Offs-DL)),
 * 3GPP TS 38.104 §5.4.2 tables "NR-ARFCN parameters for the global frequency raster" and "Applicable NR-ARFCN per operating band" (FR1, FR2),
 * cross-checked against AOSP `android.telephony.AccessNetworkUtils` / `AccessNetworkConstants`
 * (main, 2026-12-01). LTE SDL bands 29, 32, 67, 69, 75, 76 (only carrier aggregation SCells) are
 * added from TS 36.101; AOSP leaves them out.
 */

/** Mirror of `android.telephony.CellInfo.UNAVAILABLE_LONG` (Long.MAX_VALUE). */
const val CELL_UNAVAILABLE_LONG: Long = Long.MAX_VALUE

/** At most this many neighbour cells are listed (strongest first). */
const val CELL_DETAIL_MAX_NEIGHBORS = 16

/** Shortest interval between two cell info requests of one SIM. */
const val CELL_DETAIL_INTERVAL_MS = 5_000L

/** Mirror of `android.telephony.CellInfo.CONNECTION_*`. */
object CellConnection {
    const val NONE = 0
    const val PRIMARY_SERVING = 1
    const val SECONDARY_SERVING = 2
    const val UNKNOWN = Int.MAX_VALUE
}

/** Radio of a cell with a full detail. */
@kotlinx.serialization.Serializable
enum class CellTech { LTE, NR }

/**
 * Operating band. [derived] = computed from the ARFCN (the modem did not report `getBands`);
 * [ambiguous] = the ARFCN lies in more than one band (NR, e.g. n78 inside n77) and [number] is
 * the preferred one.
 */
data class CellBand(val tech: CellTech, val number: Int, val derived: Boolean = false, val ambiguous: Boolean = false)

// --- Raw readings (mirror of CellInfo* getters, built by the Android layer) --------------------

/** Raw getter values of one `CellInfo`, before validation. */
sealed interface CellInfoReading {
    val registered: Boolean
    val connectionStatus: Int

    data class Lte(
        override val registered: Boolean,
        override val connectionStatus: Int,
        val earfcn: Int,
        val pci: Int,
        val ci: Int,
        val tac: Int,
        val bandwidthKhz: Int,
        val bands: List<Int>,
        val signal: CellStrengthReading.Lte,
        val timingAdvance: Int,
    ) : CellInfoReading

    data class Nr(
        override val registered: Boolean,
        override val connectionStatus: Int,
        val nrarfcn: Int,
        val pci: Int,
        val nci: Long,
        val tac: Int,
        val bands: List<Int>,
        val signal: CellStrengthReading.Nr,
        val timingAdvance: Int,
    ) : CellInfoReading

    /** 2G / 3G cell: only its standard is shown (the detail covers LTE and NR). */
    data class Other(override val registered: Boolean, override val connectionStatus: Int, val rat: CellRat) : CellInfoReading
}

// --- Validated detail ---------------------------------------------------------------------------

/**
 * One serving cell. [primary] = registered / PRIMARY_SERVING (LTE anchor in NSA), otherwise a
 * SECONDARY_SERVING cell (NR leg in NSA, LTE carrier aggregation). [downlinkKhz] is the DL centre
 * frequency of the ARFCN; [cellId] is the ECI (LTE) or NCI (NR); [timingAdvance] the raw TA
 * (LTE 0..1282, NR T_A index 0..3846).
 */
data class ServingCell(
    val tech: CellTech,
    val primary: Boolean,
    val band: CellBand?,
    val arfcn: Int?,
    val downlinkKhz: Int?,
    val pci: Int?,
    val cellId: Long?,
    val tac: Int?,
    val bandwidthKhz: Int?,
    val timingAdvance: Int?,
    val rsrpDbm: Int?,
    val rsrqDb: Int?,
    val sinrDb: Int?,
)

data class NeighborCell(val tech: CellTech, val pci: Int?, val arfcn: Int?, val band: CellBand?, val rsrpDbm: Int?)

/**
 * Detail of one SIM. [otherRat] is set when the registered cell is 2G/3G (no LTE/NR serving cell).
 * [neighbors] are sorted strongest first, unique per (tech, ARFCN, PCI), at most [CELL_DETAIL_MAX_NEIGHBORS].
 */
data class CellDetail(
    val serving: List<ServingCell>,
    val neighbors: List<NeighborCell>,
    val otherRat: CellRat?,
    val unidentifiedNr: CellSignal? = null,
) {
    val isEmpty: Boolean get() = serving.isEmpty() && neighbors.isEmpty() && otherRat == null && unidentifiedNr == null
}

// Documented ranges (see file header).
private val LTE_EARFCN = 0..262_143
private val LTE_PCI = 0..503
private val LTE_CI = 0..268_435_455
private val LTE_TAC = 0..65_535
private val LTE_BANDWIDTH_KHZ = 1_400..20_000
private val LTE_TA = 0..1_282
private val NR_ARFCN = 0..3_279_165
private val NR_PCI = 0..1_007
private val NR_NCI = 0L..68_719_476_735L
private val NR_TAC = 0..16_777_215
private val NR_TA = 0..3_846

private fun cellLong(raw: Long, range: LongRange): Long? = raw.takeIf { it != CELL_UNAVAILABLE_LONG && it in range }

// --- Band tables -------------------------------------------------------------------------------

/** One E-UTRA band row of TS 36.101 Table 5.7.3-1: DL low edge (kHz) and the DL EARFCN range. */
private class LteBandRow(val band: Int, val downlinkLowKhz: Int, val first: Int, val last: Int)

private val LTE_BANDS = listOf(
    LteBandRow(1, 2_110_000, 0, 599), LteBandRow(2, 1_930_000, 600, 1_199),
    LteBandRow(3, 1_805_000, 1_200, 1_949), LteBandRow(4, 2_110_000, 1_950, 2_399),
    LteBandRow(5, 869_000, 2_400, 2_649), LteBandRow(6, 875_000, 2_650, 2_749),
    LteBandRow(7, 2_620_000, 2_750, 3_449), LteBandRow(8, 925_000, 3_450, 3_799),
    LteBandRow(9, 1_844_900, 3_800, 4_149), LteBandRow(10, 2_110_000, 4_150, 4_749),
    LteBandRow(11, 1_475_900, 4_750, 4_949), LteBandRow(12, 729_000, 5_010, 5_179),
    LteBandRow(13, 746_000, 5_180, 5_279), LteBandRow(14, 758_000, 5_280, 5_379),
    LteBandRow(17, 734_000, 5_730, 5_849), LteBandRow(18, 860_000, 5_850, 5_999),
    LteBandRow(19, 875_000, 6_000, 6_149), LteBandRow(20, 791_000, 6_150, 6_449),
    LteBandRow(21, 1_495_900, 6_450, 6_599), LteBandRow(22, 3_510_000, 6_600, 7_399),
    LteBandRow(23, 2_180_000, 7_500, 7_699), LteBandRow(24, 1_525_000, 7_700, 8_039),
    LteBandRow(25, 1_930_000, 8_040, 8_689), LteBandRow(26, 859_000, 8_690, 9_039),
    LteBandRow(27, 852_000, 9_040, 9_209), LteBandRow(28, 758_000, 9_210, 9_659),
    LteBandRow(29, 717_000, 9_660, 9_769), LteBandRow(30, 2_350_000, 9_770, 9_869),
    LteBandRow(31, 462_500, 9_870, 9_919), LteBandRow(32, 1_452_000, 9_920, 10_359),
    LteBandRow(33, 1_900_000, 36_000, 36_199), LteBandRow(34, 2_010_000, 36_200, 36_349),
    LteBandRow(35, 1_850_000, 36_350, 36_949), LteBandRow(36, 1_930_000, 36_950, 37_549),
    LteBandRow(37, 1_910_000, 37_550, 37_749), LteBandRow(38, 2_570_000, 37_750, 38_249),
    LteBandRow(39, 1_880_000, 38_250, 38_649), LteBandRow(40, 2_300_000, 38_650, 39_649),
    LteBandRow(41, 2_496_000, 39_650, 41_589), LteBandRow(42, 3_400_000, 41_590, 43_589),
    LteBandRow(43, 3_600_000, 43_590, 45_589), LteBandRow(44, 703_000, 45_590, 46_589),
    LteBandRow(45, 1_447_000, 46_590, 46_789), LteBandRow(46, 5_150_000, 46_790, 54_539),
    LteBandRow(47, 5_855_000, 54_540, 55_239), LteBandRow(48, 3_550_000, 55_240, 56_739),
    LteBandRow(49, 3_550_000, 56_740, 58_239), LteBandRow(50, 1_432_000, 58_240, 59_089),
    LteBandRow(51, 1_427_000, 59_090, 59_139), LteBandRow(52, 3_300_000, 59_140, 60_139),
    LteBandRow(53, 2_483_500, 60_140, 60_254), LteBandRow(65, 2_110_000, 65_536, 66_435),
    LteBandRow(66, 2_110_000, 66_436, 67_335), LteBandRow(67, 738_000, 67_336, 67_535),
    LteBandRow(68, 753_000, 67_536, 67_835), LteBandRow(69, 2_570_000, 67_836, 68_335),
    LteBandRow(70, 1_995_000, 68_336, 68_585), LteBandRow(71, 617_000, 68_586, 68_935),
    LteBandRow(72, 461_000, 68_936, 68_985), LteBandRow(73, 460_000, 68_986, 69_035),
    LteBandRow(74, 1_475_000, 69_036, 69_465), LteBandRow(75, 1_432_000, 69_466, 70_315),
    LteBandRow(76, 1_427_000, 70_316, 70_365), LteBandRow(85, 728_000, 70_366, 70_545),
    LteBandRow(87, 420_000, 70_546, 70_595), LteBandRow(88, 422_000, 70_596, 70_645),
)

/** E-UTRA band of a downlink EARFCN (TS 36.101 Table 5.7.3-1); null outside every DL range. */
fun lteBandForEarfcn(earfcn: Int): Int? = LTE_BANDS.firstOrNull { earfcn in it.first..it.last }?.band

/** DL centre frequency in kHz: F_DL = F_DL_low + 0.1 MHz × (N_DL − N_Offs-DL); null for no band. */
fun lteDownlinkKhz(earfcn: Int): Int? =
    LTE_BANDS.firstOrNull { earfcn in it.first..it.last }?.let { it.downlinkLowKhz + 100 * (earfcn - it.first) }

/**
 * NR DL NR-ARFCN ranges of TS 38.104 §5.4.2 ("Applicable NR-ARFCN per operating band", FR1 and FR2), in PREFERENCE order:
 * where bands overlap, the first row wins (European use first: n1 before n65/n66, n20 before
 * n28 before n14, n7/n38 before n41/n90, n75/n76 before n50/n51/n74/n91–n94, n78 before n77/n48).
 */
private val NR_BANDS: List<Pair<Int, IntRange>> = listOf(
    1 to 422_000..434_000, 3 to 361_000..376_000, 7 to 524_000..538_000, 8 to 185_000..192_000,
    20 to 158_200..164_200, 28 to 151_600..160_600, 38 to 514_000..524_000, 40 to 460_000..480_000,
    75 to 286_400..303_400, 76 to 285_400..286_400, 78 to 620_000..653_333, 77 to 620_000..680_000,
    79 to 693_334..733_333, 2 to 386_000..398_000, 25 to 386_000..399_000, 5 to 173_800..178_800,
    18 to 172_000..175_000, 26 to 171_800..178_800, 12 to 145_800..149_200, 14 to 151_600..153_600,
    29 to 143_400..145_600, 30 to 470_000..472_000, 34 to 402_000..405_000, 39 to 376_000..384_000,
    41 to 499_200..537_999, 46 to 743_334..795_000, 48 to 636_667..646_666, 50 to 286_400..303_400,
    51 to 285_400..286_400, 53 to 496_700..499_000, 65 to 422_000..440_000, 66 to 422_000..440_000,
    70 to 399_000..404_000, 71 to 123_400..130_400, 74 to 295_000..303_600, 90 to 499_200..538_000,
    91 to 285_400..286_400, 92 to 286_400..303_400, 93 to 285_400..286_400, 94 to 286_400..303_400,
    96 to 795_000..875_000,
    258 to 2_016_667..2_070_832, 257 to 2_054_166..2_104_165, 261 to 2_070_833..2_084_999,
    260 to 2_229_166..2_279_165,
)

/** Every NR band whose DL NR-ARFCN range contains [nrarfcn], preferred band first (see [NR_BANDS]). */
fun nrBandsForArfcn(nrarfcn: Int): List<Int> = NR_BANDS.filter { nrarfcn in it.second }.map { it.first }

/**
 * NR-ARFCN → frequency in kHz on the global raster (TS 38.104 §5.4.2, "NR-ARFCN parameters for the global frequency raster"):
 * F_REF = F_REF-Offs + ΔF_Global × (N_REF − N_REF-Offs); 0..599999: 5 kHz from 0 MHz,
 * 600000..2016666: 15 kHz from 3000 MHz, 2016667..3279165: 60 kHz from 24250.08 MHz.
 */
fun nrFrequencyKhz(nrarfcn: Int): Int? = when (nrarfcn) {
    in 0..599_999 -> 5 * nrarfcn
    in 600_000..2_016_666 -> 3_000_000 + 15 * (nrarfcn - 600_000)
    in 2_016_667..3_279_165 -> 24_250_080 + 60 * (nrarfcn - 2_016_667)
    else -> null
}

/** Band of a cell: the first plausible band the modem reported, otherwise derived from the ARFCN. */
fun cellBand(tech: CellTech, reported: List<Int>, arfcn: Int?): CellBand? {
    val valid = if (tech == CellTech.LTE) 1..88 else 1..1_024
    reported.firstOrNull { it in valid }?.let { return CellBand(tech, it) }
    arfcn ?: return null
    return when (tech) {
        CellTech.LTE -> lteBandForEarfcn(arfcn)?.let { CellBand(tech, it, derived = true) }
        CellTech.NR -> nrBandsForArfcn(arfcn).let { bands ->
            bands.firstOrNull()?.let { CellBand(tech, it, derived = true, ambiguous = bands.size > 1) }
        }
    }
}

/** Only this channel-derived identifier and its sample time can enter the widget file. */
@kotlinx.serialization.Serializable
data class ServingBand(val tech: CellTech, val number: Int, val ambiguous: Boolean) {
    fun isValid(): Boolean = when (tech) {
        CellTech.LTE -> !ambiguous && LTE_BANDS.any { it.band == number }
        CellTech.NR -> NR_BANDS.any { it.first == number }
    }

    fun matches(rat: CellRat): Boolean = when (tech) {
        CellTech.LTE -> rat == CellRat.LTE || rat == CellRat.NR_NSA
        CellTech.NR -> rat == CellRat.NR_SA
    }

    val label: String get() = (if (tech == CellTech.LTE) "B" else "n") + number
}

/** Both registration types and the primary channel must come from the same ServiceState.
 * Voice and data polls can both set that single channel. With different radios it has no proven owner.
 */
fun servingBand(dataType: Int?, voiceType: Int?, channel: Int): ServingBand? {
    fun radio(type: Int?) = when (type) {
        CellNetworkType.LTE, CellNetworkType.LTE_CA -> CellTech.LTE
        CellNetworkType.NR -> CellTech.NR
        else -> null
    }
    val tech = radio(dataType ?: voiceType) ?: return null
    if (voiceType != null && radio(voiceType) != tech) return null
    return cellBand(tech, emptyList(), channel)?.let { ServingBand(it.tech, it.number, it.ambiguous) }
}

/** LTE ECI = eNB ID (20 bit) × 256 + local cell ID (8 bit). */
fun lteEnodeb(eci: Long): Long = eci shr 8

fun lteLocalCellId(eci: Long): Int = (eci and 0xFF).toInt()

// --- Building the detail -----------------------------------------------------------------------

private fun CellInfoReading.isPrimary(): Boolean = registered || connectionStatus == CellConnection.PRIMARY_SERVING

private fun CellInfoReading.isServing(): Boolean = isPrimary() || connectionStatus == CellConnection.SECONDARY_SERVING

private fun servingOf(reading: CellInfoReading): ServingCell? = when (reading) {
    is CellInfoReading.Lte -> {
        val arfcn = cellValue(reading.earfcn, LTE_EARFCN)
        val signal = cellSignalOf(reading.signal)
        ServingCell(
            tech = CellTech.LTE, primary = reading.isPrimary(),
            band = cellBand(CellTech.LTE, reading.bands, arfcn), arfcn = arfcn, downlinkKhz = arfcn?.let(::lteDownlinkKhz),
            pci = cellValue(reading.pci, LTE_PCI), cellId = cellValue(reading.ci, LTE_CI)?.toLong(),
            tac = cellValue(reading.tac, LTE_TAC), bandwidthKhz = cellValue(reading.bandwidthKhz, LTE_BANDWIDTH_KHZ),
            timingAdvance = cellValue(reading.timingAdvance, LTE_TA),
            rsrpDbm = signal?.rsrpDbm, rsrqDb = signal?.rsrqDb, sinrDb = signal?.sinrDb,
        )
    }
    is CellInfoReading.Nr -> {
        val arfcn = cellValue(reading.nrarfcn, NR_ARFCN)
        val signal = cellSignalOf(reading.signal)
        ServingCell(
            tech = CellTech.NR, primary = reading.isPrimary(),
            band = cellBand(CellTech.NR, reading.bands, arfcn), arfcn = arfcn, downlinkKhz = arfcn?.let(::nrFrequencyKhz),
            pci = cellValue(reading.pci, NR_PCI), cellId = cellLong(reading.nci, NR_NCI),
            tac = cellValue(reading.tac, NR_TAC), bandwidthKhz = null,
            timingAdvance = cellValue(reading.timingAdvance, NR_TA),
            rsrpDbm = signal?.rsrpDbm, rsrqDb = signal?.rsrqDb, sinrDb = signal?.sinrDb,
        )
    }
    is CellInfoReading.Other -> null
}

private fun neighborOf(reading: CellInfoReading): NeighborCell? {
    val cell = when (reading) {
        is CellInfoReading.Lte -> cellValue(reading.earfcn, LTE_EARFCN).let { arfcn ->
            NeighborCell(CellTech.LTE, cellValue(reading.pci, LTE_PCI), arfcn, cellBand(CellTech.LTE, reading.bands, arfcn),
                cellSignalOf(reading.signal)?.rsrpDbm)
        }
        is CellInfoReading.Nr -> cellValue(reading.nrarfcn, NR_ARFCN).let { arfcn ->
            NeighborCell(CellTech.NR, cellValue(reading.pci, NR_PCI), arfcn, cellBand(CellTech.NR, reading.bands, arfcn),
                cellSignalOf(reading.signal)?.rsrpDbm)
        }
        is CellInfoReading.Other -> return null
    }
    // A neighbour without PCI and ARFCN identifies nothing.
    return cell.takeIf { it.pci != null || it.arfcn != null }
}

/** Strongest first (no RSRP last), then LTE before NR, ARFCN and PCI; duplicates keep the strongest. */
fun sortNeighbors(cells: List<NeighborCell>, limit: Int = CELL_DETAIL_MAX_NEIGHBORS): List<NeighborCell> =
    cells.sortedWith(
        compareBy<NeighborCell> { it.rsrpDbm == null }
            .thenByDescending { it.rsrpDbm ?: Int.MIN_VALUE }
            .thenBy { it.tech }
            .thenBy { it.arfcn ?: Int.MAX_VALUE }
            .thenBy { it.pci ?: Int.MAX_VALUE },
    ).distinctBy { Triple(it.tech, it.arfcn, it.pci) }.take(limit.coerceAtLeast(0))

/**
 * Detail of one `requestCellInfoUpdate` answer: serving cells (primary first, then LTE before NR,
 * then by ARFCN), neighbours ([sortNeighbors]) and, without an LTE/NR serving cell, the standard
 * of a registered 2G/3G cell. Optional signal readings must come from the same subscription.
 */
fun cellDetailOf(readings: List<CellInfoReading>, signalReadings: List<CellStrengthReading> = emptyList()): CellDetail {
    val servingReadings = readings.filter { it.isServing() }
    // SignalStrength has no cell identity. Only the LTE PCell and a sole serving NR cell can match.
    val primaryLte = servingReadings.singleOrNull {
        it is CellInfoReading.Lte && it.connectionStatus != CellConnection.SECONDARY_SERVING
    }
    val soleNr = servingReadings.singleOrNull { it is CellInfoReading.Nr }
    val serving = servingReadings.mapNotNull { reading ->
        val cell = servingOf(reading) ?: return@mapNotNull null
        if (cell.sinrDb != null) return@mapNotNull cell
        val fallback = when {
            reading === primaryLte -> signalReadings.singleOrNull { it is CellStrengthReading.Lte }
            reading === soleNr -> signalReadings.singleOrNull { it is CellStrengthReading.Nr }
            else -> null
        }
        val sinr = fallback?.let { cellSignalOf(it)?.sinrDb }
        if (sinr == null) cell else cell.copy(sinrDb = sinr)
    }.sortedWith(compareBy<ServingCell> { !it.primary }.thenBy { it.tech }.thenBy { it.arfcn ?: Int.MAX_VALUE })
    val neighbors = sortNeighbors(readings.filterNot { it.isServing() }.mapNotNull(::neighborOf))
    val otherRat = if (serving.isEmpty()) {
        readings.filterIsInstance<CellInfoReading.Other>().firstOrNull { it.isPrimary() }?.rat
    } else null
    val unidentifiedNr = if (serving.none { it.tech == CellTech.NR }) {
        signalReadings.singleOrNull { it is CellStrengthReading.Nr }?.let { cellSignalOf(it) }
    } else null
    return CellDetail(serving, neighbors, otherRat, unidentifiedNr)
}

/**
 * Throttle of the refresh loop: which of the [visible] SIMs are due now (last request at least
 * [intervalMs] ago, or never) and how long to wait for the next one (≥ 0; [intervalMs] when
 * nothing is visible). [lastRequestMs] maps subscription id → time of its last request.
 */
fun cellDetailSchedule(visible: Set<Int>, lastRequestMs: Map<Int, Long>, nowMs: Long,
    intervalMs: Long = CELL_DETAIL_INTERVAL_MS): Pair<List<Int>, Long> {
    if (visible.isEmpty()) return emptyList<Int>() to intervalMs
    val due = visible.filter { id -> lastRequestMs[id]?.let { nowMs - it >= intervalMs || nowMs < it } ?: true }.sorted()
    val next = visible.minOf { id ->
        if (id in due) intervalMs else (lastRequestMs.getValue(id) + intervalMs - nowMs).coerceIn(0, intervalMs)
    }
    return due to next
}

/**
 * One refresh pass of the loop: requests every due SIM of [visible] in order. The time of each
 * request is read from [clock] right before THAT request (an earlier read of the same pass may
 * take seconds), so a SIM read late in the pass is not credited with the pass start time and its
 * next request still waits a full [intervalMs] (revize kolo 1). Returns how long to wait for the
 * next due SIM (0 when one is already due, [intervalMs] when nothing is visible).
 */
suspend fun cellDetailRefreshPass(
    visible: () -> Set<Int>,
    lastRequestMs: MutableMap<Int, Long>,
    clock: () -> Long,
    intervalMs: Long = CELL_DETAIL_INTERVAL_MS,
    request: suspend (Int) -> Unit,
): Long {
    val (due, _) = cellDetailSchedule(visible(), lastRequestMs, clock(), intervalMs)
    for (id in due) {
        if (id !in visible()) continue
        val now = clock()
        val last = lastRequestMs[id]
        if (last != null && now >= last && now - last < intervalMs) continue
        lastRequestMs[id] = now
        request(id)
    }
    val now = clock()
    val shown = visible()
    if (shown.isEmpty()) return intervalMs
    return shown.minOf { id ->
        lastRequestMs[id]?.let { last -> if (now < last) 0L else (last + intervalMs - now).coerceIn(0, intervalMs) } ?: 0L
    }
}
