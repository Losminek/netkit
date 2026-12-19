package cz.netkit.app.wifi

import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertEquals

class SpectrumPeakLabelsTest {
    @Test fun strongestFittingLabelsWinWithStableTiesAndClearance() {
        val plot = Rect(0f, 0f, 100f, 40f)
        fun candidate(key: String, rssi: Int, x: Float, y: Float) = PeakLabel(key, rssi, Rect(x, y, x + 20, y + 10))
        val labels = listOf(candidate("outside", -30, -1f, 0f), candidate("a", -40, 0f, 5f),
            candidate("b", -40, 2f, 4f), candidate("near", -43, 21f, 6f), candidate("below", -48, 0f, 18f),
            candidate("edge", -50, 80f, 30f), candidate("fourth", -58, 50f, 20f))
        val expected = listOf("a", "below", "edge")
        assertEquals(expected, visiblePeakLabels(labels, plot, 2f).map { it.key })
        assertEquals(expected, visiblePeakLabels(labels.reversed(), plot, 2f).map { it.key })
    }
}
