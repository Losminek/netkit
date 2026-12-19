package cz.netkit.app.nav

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element
import kotlin.test.*

/**
 * Exported components, their protection and the final permissions (zadání 36 §2.9, docs/bezpecnost.md).
 * Checks the **merged** manifests (library components included) that Gradle declares as inputs of
 * every unit test task: debug and dev always, release with `-PnetkitRequireReleaseManifest=true`. A new exported component, a weakened protection or
 * a new permission fails here until the table and the docs change.
 */
class ManifestExportsTest {
    private val android = "http://schemas.android.com/apk/res/android"
    private val tools = "http://schemas.android.com/tools"

    private fun parse(file: File): Element = DocumentBuilderFactory.newInstance().apply {
        isNamespaceAware = true
        setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
    }.newDocumentBuilder().parse(file).documentElement

    /** variant → merged manifest file, from the Gradle test configuration. */
    private val merged: Map<String, File> by lazy {
        val property = assertNotNull(System.getProperty("netkit.mergedManifests"), "Gradle passes netkit.mergedManifests")
        property.split(',').associate { entry -> entry.substringBefore('=') to File(entry.substringAfter('=')) }
    }

    /** Every manifest Gradle declared must exist; nothing is filtered out silently. */
    private fun required(): List<Pair<String, Element>> {
        for ((variant, file) in merged) assertTrue(file.isFile, "merged manifest of $variant at $file")
        assertTrue("debug" in merged && "dev" in merged, "debug and dev are always checked: ${merged.keys}")
        if (System.getProperty("netkit.requireReleaseManifest") == "true") assertTrue("release" in merged, "release manifest required")
        return merged.map { (variant, file) -> variant to parse(file) }
    }

    private fun Element.children(tag: String): List<Element> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    private fun Element.attr(name: String): String = getAttributeNS(android, name)
    private fun Element.actions(): Set<String> = children("action").map { it.attr("name") }.toSet()
    /** Explicit `exported`, else the platform default: exported when it has an intent filter. */
    private fun Element.exported(): Boolean = attr("exported").ifEmpty { null }?.toBoolean() ?: children("intent-filter").isNotEmpty()

    @Test fun exportedComponentsAreKnownAndProtected() {
        for ((variant, manifest) in required()) {
            val components = listOf("activity", "activity-alias", "service", "receiver", "provider").flatMap { manifest.children(it) }
            val exported = components.filter { it.exported() }.associate { it.attr("name") to it }
            assertEquals(setOf(
                "cz.netkit.app.MainActivity",
                "cz.netkit.app.tile.SignalTileService",
                "cz.netkit.app.wol.widget.WolWidgetConfigActivity",
                "cz.netkit.app.netstatus.NetStatusWidgetConfigActivity",
                "cz.netkit.app.widget.NetWidgetConfigActivity",
                // Zadání 55 S4: configuration of the action widgets (APPWIDGET_CONFIGURE only).
                "cz.netkit.app.wol.widget.WolMultiWidgetConfigActivity",
                "cz.netkit.app.ssh.widget.SshWidgetConfigActivity",
                "cz.netkit.app.speed.widget.SpeedWidgetConfigActivity",
                "cz.netkit.app.lan.widget.ReachWidgetConfigActivity",
                "androidx.glance.appwidget.GlanceRemoteViewsService",
                "androidx.work.impl.background.systemjob.SystemJobService",
            ), exported.keys, variant)
            assertTrue(manifest.children("activity-alias").isEmpty(), "$variant: no activity-alias")
            // Launcher only; external navigation is an explicit intent with the whitelisted target (no extra filter).
            assertEquals(setOf("android.intent.action.MAIN"), exported.getValue("cz.netkit.app.MainActivity").actions(), variant)
            exported.getValue("cz.netkit.app.tile.SignalTileService").let {
                assertEquals("android.permission.BIND_QUICK_SETTINGS_TILE", it.attr("permission"), variant)
                assertEquals(setOf("android.service.quicksettings.action.QS_TILE"), it.actions(), variant)
            }
            assertEquals(setOf("android.appwidget.action.APPWIDGET_CONFIGURE"),
                exported.getValue("cz.netkit.app.wol.widget.WolWidgetConfigActivity").actions(), variant)
            assertEquals(setOf("android.appwidget.action.APPWIDGET_CONFIGURE"),
                exported.getValue("cz.netkit.app.netstatus.NetStatusWidgetConfigActivity").actions(), variant)
            assertEquals(setOf("android.appwidget.action.APPWIDGET_CONFIGURE"),
                exported.getValue("cz.netkit.app.widget.NetWidgetConfigActivity").actions(), variant)
            assertEquals("android.permission.BIND_REMOTEVIEWS", exported.getValue("androidx.glance.appwidget.GlanceRemoteViewsService").attr("permission"))
            assertEquals("android.permission.BIND_JOB_SERVICE",
                exported.getValue("androidx.work.impl.background.systemjob.SystemJobService").attr("permission"))
            val byName = components.associateBy { it.attr("name") }
            val locale = assertNotNull(byName["cz.netkit.app.settings.AppLocaleReceiver"], variant)
            assertFalse(locale.exported(), variant)
            assertEquals(setOf("android.intent.action.LOCALE_CHANGED"), locale.actions(), variant)
            // The widget receiver gets AppWidget broadcasts from the system only (revize kolo 1, bod 1).
            val receiver = assertNotNull(byName["cz.netkit.app.wol.widget.WolWidgetReceiver"], variant)
            assertFalse(receiver.exported(), "$variant: widget receiver not exported")
            assertEquals(setOf("android.appwidget.action.APPWIDGET_UPDATE"), receiver.actions())
            // Waking goes only through the app's own non-exported receiver (explicit broadcast, no filter).
            val wake = assertNotNull(byName["cz.netkit.app.wol.widget.WolWidgetWakeReceiver"], variant)
            assertFalse(wake.exported(), "$variant: wake receiver not exported")
            assertTrue(wake.children("intent-filter").isEmpty(), "$variant: wake receiver has no intent filter")
            // Network status widget (zadání 37, 55): receiver from the system only, refresh only by its own explicit activity intent.
            val status = assertNotNull(byName["cz.netkit.app.netstatus.NetStatusWidgetReceiver"], variant)
            assertFalse(status.exported(), "$variant: status widget receiver not exported")
            assertEquals(setOf("android.appwidget.action.APPWIDGET_UPDATE"), status.actions())
            assertNull(byName["cz.netkit.app.netstatus.NetStatusRefreshReceiver"], "$variant: the 2.0 refresh broadcast is gone")
            val refresh = assertNotNull(byName["cz.netkit.app.netstatus.NetStatusRefreshActivity"], variant)
            assertFalse(refresh.exported(), "$variant: refresh activity not exported")
            assertTrue(refresh.children("intent-filter").isEmpty(), "$variant: refresh activity has no intent filter")
            // Zadání 55, S3: Mobilní síť and Veřejná IP receivers from the system only; taps by their own explicit activity intent.
            for (name in listOf("cz.netkit.app.cellular.widget.CellWidgetReceiver", "cz.netkit.app.publicip.widget.PublicIpWidgetReceiver")) {
                val widget = assertNotNull(byName[name], "$variant: $name")
                assertFalse(widget.exported(), "$variant: $name not exported")
                assertEquals(setOf("android.appwidget.action.APPWIDGET_UPDATE"), widget.actions(), name)
            }
            val action = assertNotNull(byName["cz.netkit.app.widget.NetWidgetActionActivity"], variant)
            assertFalse(action.exported(), "$variant: widget action activity not exported")
            assertTrue(action.children("intent-filter").isEmpty(), "$variant: widget action activity has no intent filter")
            // Zadání 55 S4: action widgets. Receivers only from the system; actions only through own explicit components.
            for (config in listOf("wol.widget.WolMultiWidgetConfigActivity", "ssh.widget.SshWidgetConfigActivity",
                    "speed.widget.SpeedWidgetConfigActivity", "lan.widget.ReachWidgetConfigActivity"))
                assertEquals(setOf("android.appwidget.action.APPWIDGET_CONFIGURE"), exported.getValue("cz.netkit.app.$config").actions(), variant)
            for (widget in listOf("wol.widget.WolMultiWidgetReceiver", "ssh.widget.SshWidgetReceiver", "speed.widget.SpeedWidgetReceiver",
                    "lan.widget.ReachWidgetReceiver")) {
                val element = assertNotNull(byName["cz.netkit.app.$widget"], "$variant: $widget")
                assertFalse(element.exported(), "$variant: $widget not exported")
                assertEquals(setOf("android.appwidget.action.APPWIDGET_UPDATE"), element.actions(), "$variant: $widget")
            }
            for (action in listOf("wol.widget.WolMultiWakeReceiver", "lan.widget.ReachWidgetRefreshReceiver", "speed.widget.SpeedWidgetLaunchActivity")) {
                val element = assertNotNull(byName["cz.netkit.app.$action"], "$variant: $action")
                assertFalse(element.exported(), "$variant: $action not exported")
                assertTrue(element.children("intent-filter").isEmpty(), "$variant: $action has no intent filter")
            }
            assertFalse(assertNotNull(byName["androidx.glance.appwidget.action.ActionCallbackBroadcastReceiver"], variant).exported())
            assertNull(byName["androidx.work.impl.diagnostics.DiagnosticsReceiver"], "$variant: DiagnosticsReceiver removed")
        }
    }

    /** Zadání 44: USB host optional, USB permission receiver private, no USB attach filter. */
    @Test fun usbHostIsOptionalAndPermissionReceiverIsPrivate() {
        for ((variant, manifest) in required()) {
            val feature = manifest.children("uses-feature").single { it.attr("name") == "android.hardware.usb.host" }
            assertEquals("false", feature.attr("required"), variant)
            val receiver = manifest.children("receiver").single { it.attr("name") == "cz.netkit.app.ssh.ConsoleUsbPermissionReceiver" }
            assertEquals("false", receiver.attr("exported"), variant)
            assertTrue(receiver.children("intent-filter").isEmpty(), variant)
            assertFalse("android.hardware.usb.action.USB_DEVICE_ATTACHED" in manifest.actions(), variant)
        }
    }

    /** The exact permission set; zadání 42 added the SSH session service trio (docs/bezpecnost.md § SSH na pozadí). */
    @Test fun noNewPermissions() {
        for ((variant, manifest) in required()) {
            val requested = manifest.children("uses-permission").map { it.attr("name") }.toSet()
            val appId = manifest.getAttribute("package")
            assertEquals(setOf("INTERNET", "ACCESS_NETWORK_STATE", "ACCESS_WIFI_STATE", "CHANGE_WIFI_STATE", "CHANGE_WIFI_MULTICAST_STATE", "ACCESS_FINE_LOCATION",
                "ACCESS_COARSE_LOCATION", "READ_PHONE_STATE", "READ_BASIC_PHONE_STATE", "USE_BIOMETRIC",
                "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_SPECIAL_USE", "POST_NOTIFICATIONS").map { "android.permission.$it" }.toSet() +
                // Signature permission of androidx.core for ContextCompat.registerReceiver (present before zadání 36).
                "$appId.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION", requested, variant)
            assertFalse("android.permission.ACCESS_BACKGROUND_LOCATION" in requested)
            assertFalse("android.permission.WAKE_LOCK" in requested, "$variant: no wake lock")
            assertFalse("android.permission.RECEIVE_BOOT_COMPLETED" in requested, "$variant: no boot start")
        }
    }

    /** Every requested permission has an "added" row in the docs/bezpecnost.md §2 table and vice versa. */
    @Test fun permissionsMatchSecurityDoc() {
        val doc = File(File(".").canonicalFile.parentFile, "docs/bezpecnost.md").readLines()
        val start = doc.indexOfFirst { it.startsWith("## 2. ") }
        val table = doc.drop(start + 1).takeWhile { !it.startsWith("## ") }.filter { it.startsWith("| `") }
        val documented = table.mapNotNull { row ->
            val cells = row.trim('|').split(" | ")
            val state = cells.last()
            if ("nepřidáno" in state || !("přidáno" in state || "vráceno" in state)) null
            else Regex("`([A-Za-z0-9_.]+)`").findAll(cells.first()).map { it.groupValues[1] }.toList()
        }.flatten().toSet()
        for ((variant, manifest) in required()) {
            val appId = manifest.getAttribute("package")
            val requested = manifest.children("uses-permission").map { it.attr("name") }
                .map { it.removePrefix("android.permission.").replace("$appId.", "cz.netkit.app.") }.toSet()
            assertEquals(documented, requested, "$variant: manifest vs docs/bezpecnost.md §2")
        }
    }

    /** Zadání 42/44: the terminal session service is private, typed specialUse with its Play subtype, no filter. */
    @Test fun sshSessionServiceIsPrivateSpecialUse() {
        for ((variant, manifest) in required()) {
            val service = assertNotNull(manifest.children("service").singleOrNull { it.attr("name") == "cz.netkit.app.ssh.SshSessionService" }, variant)
            assertFalse(service.exported(), "$variant: not exported")
            assertEquals("false", service.attr("exported"), "$variant: explicit exported=false")
            assertTrue(service.children("intent-filter").isEmpty(), "$variant: no intent filter")
            assertEquals("specialUse", service.attr("foregroundServiceType"), variant)
            val subtype = service.children("property").singleOrNull { it.attr("name") == "android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" }
            // One service for every terminal transport (zadání 42 + 44): the Play subtype names all of them.
            val value = assertNotNull(subtype, variant).attr("value")
            for (transport in listOf("SSH", "SFTP", "Telnet", "USB serial")) assertTrue(transport in value, "$variant: subtype names $transport")
            // Only the app's own services may run in the foreground; WorkManager's stays unused (no ForegroundInfo).
            val typed = manifest.children("service").filter { it.attr("foregroundServiceType").isNotEmpty() }.map { it.attr("name") }
            assertEquals(listOf("cz.netkit.app.ssh.SshSessionService"), typed, variant)
        }
    }

    /** Zadání 46: predictive back opt-in and the AGP-generated per-app language list (cs, en) in every variant. */
    @Test fun predictiveBackAndLocaleConfig() {
        for ((variant, manifest) in required()) {
            val application = manifest.children("application").single()
            assertEquals("true", application.attr("enableOnBackInvokedCallback"), variant)
            assertEquals("@xml/_generated_res_locale_config", application.attr("localeConfig"), variant)
        }
        val generated = File(File(".").canonicalFile, "build/generated/res/localeConfig/debug/xml/_generated_res_locale_config.xml")
        assertTrue(generated.isFile, "generated LocaleConfig at $generated")
        val config = parse(generated)
        assertEquals("cs", config.attr("defaultLocale"))
        assertEquals(listOf("cs", "en"), config.children("locale").map { it.attr("name") })
    }

    @Test fun sourceManifestRemovesWorkManagerExtras() {
        val source = parse(File(File(".").canonicalFile, "src/main/AndroidManifest.xml"))
        val removed = source.children("uses-permission").filter { it.getAttributeNS(tools, "node") == "remove" }.map { it.attr("name") }.toSet()
        // Zadání 42: FOREGROUND_SERVICE is the app's own again (SSH session service); the legacy fingerprint permission is removed at minSdk 29.
        assertEquals(setOf("WAKE_LOCK", "RECEIVE_BOOT_COMPLETED", "USE_FINGERPRINT").map { "android.permission.$it" }.toSet(), removed)
    }
}
