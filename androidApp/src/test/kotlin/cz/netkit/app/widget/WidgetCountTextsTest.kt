package cz.netkit.app.widget

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.*

/**
 * Zadání 74 AC-05: count texts of the action widgets. The JVM tests have no Android resources, so this reads the XML
 * and picks the form with the CLDR rules for whole numbers (cs: 1 one, 2–4 few, else other; en: 1 one, else other).
 */
class WidgetCountTextsTest {
    private val res = File(File(".").canonicalFile, "src/main/res")

    private fun entries(dir: String): List<Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File(res, "$dir/widget_actions.xml")).documentElement.childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    private fun plural(dir: String, name: String): Map<String, String> {
        val items = entries(dir).single { it.tagName == "plurals" && it.getAttribute("name") == name }.getElementsByTagName("item")
        return (0 until items.length).associate { (items.item(it) as Element).let { e -> e.getAttribute("quantity") to e.textContent } }
    }

    private fun text(dir: String, name: String, count: Int): String {
        val form = when { count == 1 -> "one"; dir == "values" && count in 2..4 -> "few"; else -> "other" }
        return plural(dir, name).getValue(form).replace("%1\$d", "$count")
    }

    @Test fun czechFormsForOneTwoAndFive() {
        assertEquals(listOf("+1 další v aplikaci", "+2 další v aplikaci", "+5 dalších v aplikaci"),
            listOf(1, 2, 5).map { text("values", "widget_list_more", it) })
        assertEquals(listOf("1 profil", "2 profily", "5 profilů"), listOf(1, 2, 5).map { text("values", "ssh_widget_count", it) })
        assertEquals(listOf("1 zařízení", "2 zařízení", "5 zařízení"), listOf(1, 2, 5).map { text("values", "wol_multi_widget_count", it) })
        assertEquals(listOf("+1 more in the app", "+5 more in the app"), listOf(1, 5).map { text("values-en", "widget_list_more", it) })
    }

    @Test fun everyPluralHasAllFormsOfItsLanguage() {
        for ((dir, forms) in mapOf("values" to setOf("one", "few", "many", "other"), "values-en" to setOf("one", "other"))) {
            val names = entries(dir).filter { it.tagName == "plurals" }.map { it.getAttribute("name") }
            assertEquals(setOf("widget_list_more", "wol_multi_widget_count", "ssh_widget_count"), names.toSet(), dir)
            for (name in names) {
                assertEquals(forms, plural(dir, name).keys, "$dir/$name")
                assertTrue(plural(dir, name).values.all { "%1\$d" in it }, "$dir/$name")
            }
        }
    }
}
