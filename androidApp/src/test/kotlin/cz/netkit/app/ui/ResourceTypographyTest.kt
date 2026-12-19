package cz.netkit.app.ui

import cz.netkit.app.ui.chart.chartReading
import cz.netkit.app.overview.signed
import java.io.File
import java.text.NumberFormat
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Covers format arguments as well as literal readings in both strings and plural items. */
class ResourceTypographyTest {
    private val number = """(?:\d+(?:[.,]\d+)*|%(?:\d+\$)?(?:\.\d+)?[dfs])"""
    private val units = """MHz|GHz|kHz|Hz|Mbit/s|Gbit/s|kbit/s|Mb/s|Mbps|Gb/s|KiB|MiB|GiB|Ki|MB|GB|KB|B|mW|dBm|dB|Bd|px|dp|sp|ms|min|h|s|d|bytes?|bits?|bajt(?:ů|y)?|bitů|seconds?|minutes?|hours?|sekund(?:y|ách)?|minut(?:y)?|hodin(?:y)?|milisekund|milliseconds|megabitů|megabits|APs?"""
    private val labels = """kanál(?:y)?|channel(?:s)?|ch\.?|k\.|SIM|Linka|Link|šířka|width|RSRP|RSRQ|SINR|RSSI|PCI|ARFCN|VLAN|RCODE|TTL|MTU|HTTP|TCP|UDP|TLS|TTFB|RFC|port(?:y|s)?|prefix|payload|stratum|error-status|Android(?:u)?|Wi-Fi|RSA|ID|počet|count|vzorek|sample|pásmu|grafu|vytížení|utilization|loss|ztráta|timeout|ping|download|upload|odesláno|přijato|sent|received|DNS|packet|paket|hops?|skoky|open|otevřeno|range|rozsah|limit|band|pásmo|last|posledních"""
    private val rules = listOf(
        Regex("""(?U)($number) (?=(?:$units)(?!\w)|%%?(?!\w|\d*\$))"""),
        Regex("""(?U)(\b(?:$labels)\.?:?) (?=[−-]?$number)""", RegexOption.IGNORE_CASE),
        Regex("""(?U)(\p{L}[\p{L}.:-]*) (?=[−-]?%(?:\d+\$)?(?:\.\d+)?[df])"""),
        Regex("""(?U)(:) (?=[−-]?(?:\d|%(?:\d+\$)?[df]))"""),
    )

    @Test fun detectsLiteralAndFormattedRegressionsInBothLanguages() {
        for (pair in listOf("kanál 6", "Channel %1\$d", "−67 dBm", "%2\$.2f ms", "Limit: 4")) {
            assertTrue(rules.any { it.containsMatchIn(pair) }, pair)
            assertTrue(rules.none { it.containsMatchIn(pair.replace(' ', ' ')) }, pair)
        }
    }

    @Test fun signedReadingsInDiagnosisSpectrumAndChartKeepIdentifiersAndLocale() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        for ((folder, locale) in listOf("values" to Locale.forLanguageTag("cs-CZ"), "values-en" to Locale.US)) {
            fun render(file: String, id: String, vararg args: Any): String {
                val strings = parser.parse(File("src/main/res/$folder/$file.xml")).getElementsByTagName("string")
                val template = (0 until strings.length).map { strings.item(it) as Element }.single { it.getAttribute("name") == id }
                return String.format(locale, template.textContent, *args)
            }
            val signal = signed(-50)
            assertEquals("−50 dBm", render("strings_wifi", "wifi_dbm_value", signal))
            assertTrue(render("vlna7_diagnostika", "d75_rssi", signal).endsWith("−50 dBm"))
            val legend = render("wifi_spectrum", "wifi_spectrum_trace_description", 1, "AP-50", "36", signal)
            assertTrue("AP-50" in legend && legend.endsWith("−50 dBm"))
            val format = NumberFormat.getNumberInstance(locale)
            assertEquals(if (folder == "values") "−50,5" else "−50.5", format.chartReading(-50.5))
            assertEquals("0", format.chartReading(0))
        }
    }

    @Test fun noBreakableSpacesInReadingsOrNumericLabels() {
        val parser = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val files = File("src").walkTopDown().filter { it.extension == "xml" &&
            it.parentFile?.name?.startsWith("values") == true && it.parentFile?.parentFile?.name == "res" }.toList()
        assertTrue(files.isNotEmpty(), "No Android value resources found")
        val errors = mutableListOf<String>()
        for (file in files) {
            val root = parser.parse(file).documentElement
            for (tag in listOf("string", "item")) {
                val nodes = root.getElementsByTagName(tag)
                for (i in 0 until nodes.length) {
                    val node = nodes.item(i) as Element
                    if (tag == "item" && node.parentNode.nodeName !in listOf("plurals", "string-array")) continue
                    val value = node.textContent
                    if (rules.any { it.containsMatchIn(value) }) errors += "$file: $value"
                }
            }
        }
        assertTrue(errors.isEmpty(), errors.joinToString("\n"))
    }
}
