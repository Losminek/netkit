package cz.netkit.shared.diagnose

import java.awt.Font
import java.awt.font.FontRenderContext
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.io.File
import java.text.AttributedString
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.w3c.dom.Element

/** Host-side typography check. Compose rendering and TalkBack are checked on the device. */
class DiagnosisNarrowLayoutTest {
    @Test fun localizedLabelsWrapWithin360DpAtLargeFont() {
        val root = File("../androidApp/src/main/res")
        val typeface = Font.createFont(Font.TRUETYPE_FONT, File(root, "font/manrope.ttf"))
        val mono = Font.createFont(Font.TRUETYPE_FONT, File(root, "font/jetbrains_mono.ttf"))
        val metrics = FontRenderContext(null, true, true)
        val scale = 1.3f
        val cardWidth = 360f - 2 * 16 - 2 * 20 // screen margin, SectionCard padding
        val rowWidth = cardWidth - 20 - 12 // status icon and Spacing.medium
        val bannerWidth = cardWidth - 2 * 14 - 16 - 10
        val headingWidth = 360f - 2 * 16 - 2 * (48 + 12)
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        fun strings(dir: String): Map<String, String> {
            val nodes = parser.parse(File(root, "$dir/vlna7_diagnostika.xml")).getElementsByTagName("string")
            return (0 until nodes.length).associate { i ->
                val el = nodes.item(i) as Element
                el.getAttribute("name").removePrefix("d75_") to el.textContent
            }
        }
        fun checkWrap(text: String, size: Float, width: Float, font: Font = typeface): Int {
            val value = AttributedString(text)
            value.addAttribute(TextAttribute.FONT, font.deriveFont(size * scale))
            val measurer = LineBreakMeasurer(value.iterator, metrics)
            var lines = 0
            while (measurer.position < text.length) {
                val line = measurer.nextLayout(width)
                assertTrue(line.visibleAdvance <= width + 1, text)
                lines++
            }
            return lines
        }
        val cs = strings("values")
        val en = strings("values-en")
        assertEquals(cs.keys, en.keys)
        for (labels in listOf(cs, en)) {
            assertTrue(checkWrap(labels.getValue("title"), 26f, headingWidth) in 1..2)
            for (step in listOf("connection", "address", "gateway", "dns", "internet", "portal"))
                for (status in listOf("ok", "note", "warning", "error", "unknown", "skipped"))
                    assertTrue(checkWrap(labels.getValue(step) + " · " + labels.getValue(status), 15f, rowWidth) in 1..2)
            assertTrue(checkWrap(labels.getValue("private_fault"), 14f, bannerWidth) > 1)
            assertTrue(checkWrap(labels.getValue("validated_without_echo"), 14f, bannerWidth) > 1)
            assertEquals(2, checkWrap("2001:0db8:1111:2222:3333:4444:5555:6666", 13f, rowWidth, mono))
        }
    }
}
