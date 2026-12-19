package cz.netkit.app.wifi

import androidx.compose.ui.geometry.Rect

internal data class PeakLabel(val key: String, val rssi: Int, val bounds: Rect)

/** Strongest first. The stable AP key also resolves equal RSSI independently of scan order. */
internal fun visiblePeakLabels(candidates: List<PeakLabel>, plot: Rect, gap: Float): List<PeakLabel> {
    val result = mutableListOf<PeakLabel>()
    for (label in candidates.sortedWith(compareByDescending<PeakLabel> { it.rssi }.thenBy { it.key })) {
        val box = label.bounds
        if (box.isEmpty || box.left < plot.left || box.right > plot.right || box.top < plot.top || box.bottom > plot.bottom) continue
        if (result.any { it.bounds.inflate(gap).overlaps(box) }) continue
        result += label
        if (result.size == 3) break
    }
    return result
}
