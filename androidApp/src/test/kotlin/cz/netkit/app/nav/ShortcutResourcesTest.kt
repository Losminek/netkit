package cz.netkit.app.nav

import cz.netkit.shared.nav.APP_TARGET_ACTION
import cz.netkit.shared.nav.APP_TARGET_EXTRA
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.nav.AppLanTool
import cz.netkit.shared.nav.parseAppTarget
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.*

/** Static shortcuts (zadání 36 §2.2): whitelist targets only, both languages, dev copy in sync. */
class ShortcutResourcesTest {
    private val module = File(".").canonicalFile
    private val android = "http://schemas.android.com/apk/res/android"

    private fun elements(file: File, tag: String): List<Element> {
        val factory = DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun shortcuts(variant: String) = elements(File(module, "src/$variant/res/xml/shortcuts.xml"), "shortcut")

    @Test fun staticShortcutsOpenOnlyWhitelistedTargets() {
        val main = shortcuts("main")
        assertTrue(main.size <= 4, "launchers show at most 4 static + dynamic shortcuts")
        val targets = main.map { shortcut ->
            val intents = shortcut.getElementsByTagName("intent")
            assertEquals(1, intents.length)
            val intent = intents.item(0) as Element
            assertEquals(APP_TARGET_ACTION, intent.getAttributeNS(android, "action"))
            assertEquals("cz.netkit.app", intent.getAttributeNS(android, "targetPackage"))
            assertEquals("cz.netkit.app.MainActivity", intent.getAttributeNS(android, "targetClass"))
            val extras = intent.getElementsByTagName("extra")
            assertEquals(1, extras.length, "a shortcut intent carries only the target")
            val extra = extras.item(0) as Element
            assertEquals(APP_TARGET_EXTRA, extra.getAttributeNS(android, "name"))
            assertNull(intent.getAttributeNS(android, "data").ifEmpty { null }, "no data URI")
            assertNotNull(parseAppTarget(extra.getAttributeNS(android, "value")))
        }
        assertEquals(listOf(AppTarget.Signal, AppTarget.Spectrum, AppTarget.LanTools(AppLanTool.PING), AppTarget.LanTools(AppLanTool.SUBNET)), targets)
    }

    @Test fun everyWhitelistedLanToolExistsInTheApp() {
        // MainActivity maps the target with LanTool.valueOf; a missing tool would crash navigation.
        AppLanTool.entries.forEach { assertEquals(it.name, cz.netkit.app.lan.LanTool.valueOf(it.name).name) }
    }

    @Test fun devCopyDiffersOnlyInPackage() {
        val main = File(module, "src/main/res/xml/shortcuts.xml").readText().substringAfter("<shortcuts")
        val dev = File(module, "src/dev/res/xml/shortcuts.xml").readText().substringAfter("<shortcuts")
        assertEquals(main.replace("\"cz.netkit.app\"", "\"cz.netkit.app.dev\""), dev)
    }

    @Test fun labelsExistInBothLanguagesAndShortLabelsFit() {
        val names = shortcuts("main").flatMap { listOf(it.getAttributeNS(android, "shortcutShortLabel"), it.getAttributeNS(android, "shortcutLongLabel")) }
            .map { it.removePrefix("@string/") }
        for (folder in listOf("values", "values-en")) {
            val strings = elements(File(module, "src/main/res/$folder/shortcuts.xml"), "string").associate { it.getAttribute("name") to it.textContent }
            names.forEach { name ->
                val text = assertNotNull(strings[name], "$folder/$name")
                if (name.endsWith("_short")) assertTrue(text.length <= 10, "$folder/$name: $text")
                assertTrue(text.length <= 25, "$folder/$name: $text")
            }
            // Quick Settings tile label: at most 18 characters (Android tile label guidance).
            assertTrue(assertNotNull(strings["tile_signal_label"]).length <= 18, folder)
        }
    }
}
