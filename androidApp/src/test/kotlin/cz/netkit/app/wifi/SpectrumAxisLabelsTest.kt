package cz.netkit.app.wifi

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Zadání 34: axis labels (bod 6) and the CS/EN texts of the out-of-band and centre-unknown notes. */
class SpectrumAxisLabelsTest {
    @Test fun firstAndLastLabelAlwaysDrawnInnerOnesSkippedOnCollision() {
        // Plenty of room: everything is drawn.
        assertEquals(listOf(0, 1, 2, 3), spectrumAxisLabelIndices(listOf(0f, 20f, 40f, 60f), List(4) { 10f }, 4f))
        // Narrow chart: labels 10 wide every 12 px with a 4 px gap → every second inner one drops,
        // and the inner label that would touch the last one is skipped too; the last is kept.
        assertEquals(listOf(0, 2, 4, 7), spectrumAxisLabelIndices((0 until 8).map { it * 12f }, List(8) { 10f }, 4f))
        // Even when the last collides with the first, both edge labels stay.
        assertEquals(listOf(0, 2), spectrumAxisLabelIndices(listOf(0f, 3f, 6f), List(3) { 10f }, 4f))
        assertEquals(listOf(0), spectrumAxisLabelIndices(listOf(5f), listOf(10f), 4f))
        assertEquals(emptyList(), spectrumAxisLabelIndices(emptyList(), emptyList(), 4f))
    }

    @Test fun axisLabels24OnPhoneWidthKeep1And14() {
        // 2.4 GHz axis 2397–2499 MHz on a 300 px plot, 1–2 digit labels 14 px wide: 1 and 14 are drawn.
        val centers = (1..13).map { 2407.0 + it * 5 } + 2484.0
        val starts = centers.map { ((it - 2397.0) / 102.0 * 300.0 - 7.0).toFloat().coerceIn(0f, 286f) }
        val drawn = spectrumAxisLabelIndices(starts, List(starts.size) { 14f }, 4f)
        assertEquals(0, drawn.first())
        assertEquals(13, drawn.last())
        assertTrue(drawn.zipWithNext().all { (a, b) -> starts[b] >= starts[a] + 14f + 4f || b == 13 })
    }

    @Test fun notesExistInCzechAndEnglish() {
        val module = File(".").canonicalFile
        val expected = mapOf(
            "values" to mapOf(
                "wifi_width_center_unknown" to "šířka %1\$d MHz, střed neznámý",
                "wifi_spectrum_channel14_out_of_band" to "Kanál 14 je mimo pásmo povolené v EU.",
            ),
            "values-en" to mapOf(
                "wifi_width_center_unknown" to "width %1\$d MHz, centre unknown",
                "wifi_spectrum_channel14_out_of_band" to "Channel 14 is outside the band permitted in the EU.",
            ),
        )
        for ((folder, strings) in expected) {
            val xml = File(module, "src/main/res/$folder/wifi_spectrum.xml").readText()
            for ((name, value) in strings) assertTrue("<string name=\"$name\">$value</string>" in xml, "$folder/$name")
            assertTrue("<string name=\"wifi_width_center_unknown_detail\">" in xml, "$folder/wifi_width_center_unknown_detail")
        }
    }
}
