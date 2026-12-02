package cz.netkit.shared.wifi

/*
 * Zadání 38 §2.1: APs pinned into the spectrum chart.
 *
 * A pin is a BSSID (never an SSID: one ESS has many radios). It survives a new scan because it
 * is matched by BSSID, but it lives only in memory (the ViewModel), not across an app restart.
 * The last observed SSID and band are kept so the legend can name a pinned AP that is missing
 * from the newest scan.
 */

/** Maximum number of pinned APs; with the connected AP that is 4 of [WIFI_CHART_AP_LIMIT] traces. */
const val WIFI_PIN_LIMIT = 3

/** Pinned AP: normalized [bssid] ([normalizeBssid]) and its last observed [ssid] and [band]. */
data class PinnedAccessPoint(val bssid: String, val ssid: String?, val band: WifiBand)

enum class PinChange { PINNED, UNPINNED, LIMIT_REACHED, NO_BSSID }

data class PinUpdate(val pins: List<PinnedAccessPoint>, val change: PinChange)

/**
 * Pins [point] or unpins it when already pinned. A fourth pin is refused ([PinChange.LIMIT_REACHED],
 * pins unchanged) instead of silently dropping an older one; an anonymous observation without a
 * BSSID cannot be pinned ([PinChange.NO_BSSID]). Order of [PinUpdate.pins] = order of pinning.
 */
fun togglePinnedAccessPoint(pins: List<PinnedAccessPoint>, point: AccessPoint): PinUpdate {
    val bssid = normalizeBssid(point.bssid) ?: return PinUpdate(pins, PinChange.NO_BSSID)
    if (pins.any { it.bssid == bssid }) return PinUpdate(pins.filterNot { it.bssid == bssid }, PinChange.UNPINNED)
    if (pins.size >= WIFI_PIN_LIMIT) return PinUpdate(pins, PinChange.LIMIT_REACHED)
    return PinUpdate(pins + PinnedAccessPoint(bssid, point.ssid, point.band), PinChange.PINNED)
}

/** Removes the pin of [bssid] (any case); unknown BSSID → pins unchanged. */
fun unpinAccessPoint(pins: List<PinnedAccessPoint>, bssid: String): List<PinnedAccessPoint> {
    val normalized = normalizeBssid(bssid) ?: return pins
    return pins.filterNot { it.bssid == normalized }
}

fun isPinned(pins: List<PinnedAccessPoint>, point: AccessPoint): Boolean =
    normalizeBssid(point.bssid)?.let { bssid -> pins.any { it.bssid == bssid } } == true

/** After a new scan: pins seen again take the new SSID/band; pins missing from it stay unchanged. */
fun refreshPinnedAccessPoints(pins: List<PinnedAccessPoint>, points: List<AccessPoint>): List<PinnedAccessPoint> {
    if (pins.isEmpty()) return pins
    val byBssid = points.mapNotNull { point -> normalizeBssid(point.bssid)?.let { it to point } }.toMap()
    return pins.map { pin -> byBssid[pin.bssid]?.let { pin.copy(ssid = it.ssid, band = it.band) } ?: pin }
}

/**
 * What the spectrum card draws for one band.
 *
 * @property drawn traces in palette order: the connected AP, then the pinned ones (in pin order),
 *   then the strongest others, at most [WIFI_CHART_AP_LIMIT].
 * @property pinnedKeys [SpectrumTrace.key] of the drawn pinned traces (legend marks them).
 * @property missingPins pins of this band (by their last observed band) whose BSSID is absent
 *   from the whole last scan; the legend says "not found in the last scan".
 */
data class SpectrumSelection(
    val drawn: List<SpectrumTrace>,
    val pinnedKeys: Set<String>,
    val missingPins: List<PinnedAccessPoint>,
)

/**
 * Picks the drawn traces of one band. [traces] are the band's traces strongest first
 * ([spectrumTraces]); [allPoints] is the whole scan (all bands), used to tell a pin that moved to
 * another band (present, simply not in this chart) from one that is gone.
 */
fun spectrumSelection(
    traces: List<SpectrumTrace>,
    pins: List<PinnedAccessPoint> = emptyList(),
    band: WifiBand? = null,
    allPoints: List<AccessPoint> = emptyList(),
): SpectrumSelection {
    val connected = traces.firstOrNull { it.accessPoint.isCurrent }
    val byBssid = traces.mapNotNull { trace -> normalizeBssid(trace.accessPoint.bssid)?.let { it to trace } }.toMap()
    val pinned = pins.mapNotNull { byBssid[it.bssid] }.filterNot { it === connected }
    val head = listOfNotNull(connected) + pinned
    val drawn = (head + traces.filterNot { trace -> head.any { it === trace } }).take(WIFI_CHART_AP_LIMIT)
    val present = allPoints.mapNotNull { normalizeBssid(it.bssid) }.toSet() + byBssid.keys
    val missing = pins.filter { it.bssid !in present && (band == null || it.band == band) }
    val pinnedKeys = drawn.filter { trace -> pins.any { it.bssid == normalizeBssid(trace.accessPoint.bssid) } }
        .map { it.key }.toSet()
    return SpectrumSelection(drawn, pinnedKeys, missing)
}
