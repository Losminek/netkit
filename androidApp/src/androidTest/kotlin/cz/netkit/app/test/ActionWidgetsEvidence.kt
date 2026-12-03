package cz.netkit.app.test

import android.app.Instrumentation
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import cz.netkit.app.lan.LanBackend
import cz.netkit.app.lan.ToolRoute
import cz.netkit.app.lan.widget.AndroidReachProbe
import cz.netkit.shared.widget.runReachCheck
import cz.netkit.app.lan.widget.ReachWidget
import cz.netkit.app.speed.widget.SpeedWidget
import cz.netkit.app.ssh.widget.SshWidget
import cz.netkit.app.wol.widget.WolMultiWidget
import cz.netkit.shared.widget.ReachStatus
import cz.netkit.shared.widget.ReachTarget
import cz.netkit.shared.widget.WidgetStyle
import cz.netkit.shared.widget.WidgetStyleConfig
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val STYLES = listOf(
    "system" to WidgetStyleConfig(WidgetStyle.SYSTEM), "dark" to WidgetStyleConfig(WidgetStyle.DARK),
    "light" to WidgetStyleConfig(WidgetStyle.LIGHT), "glass40" to WidgetStyleConfig(WidgetStyle.GLASS, 40),
)

/** Launcher-like host sizes (dp) above the Glance breakpoints. */
private val ROW = DpSize(150.dp, 64.dp)
private val WIDE = DpSize(320.dp, 72.dp)
private val SQUARE = DpSize(160.dp, 160.dp)
private val MEDIUM = DpSize(320.dp, 160.dp)
private val LIST3 = DpSize(320.dp, 200.dp)
private val TALL = DpSize(320.dp, 270.dp)

/** Gallery sizes per widget (the WoL list is at least two cells high). */
internal val ACTION_WIDGET_SIZES: Map<String, List<Pair<String, DpSize>>> = linkedMapOf(
    "wolmulti" to listOf("square" to SQUARE, "medium" to MEDIUM, "list3" to LIST3, "tall" to TALL),
    "ssh" to listOf("small" to ROW, "wide" to WIDE, "square" to SQUARE, "medium" to MEDIUM, "tall" to TALL),
    "speed" to listOf("small" to ROW, "wide" to WIDE, "square" to SQUARE, "medium" to MEDIUM, "tall" to TALL),
    "reach" to listOf("small" to ROW, "wide" to WIDE, "square" to SQUARE, "medium" to MEDIUM, "tall" to TALL),
)

private fun widgetFor(name: String, style: WidgetStyleConfig): GlanceAppWidget = when (name) {
    "wolmulti" -> WolMultiWidget(previewStyle = style)
    "ssh" -> SshWidget(previewStyle = style)
    "speed" -> SpeedWidget(previewStyle = style)
    else -> ReachWidget(previewStyle = style)
}

/** Texts every drawing of the widget must show (synthetic data) and texts it must never show. */
private val EXPECT = mapOf("wolmulti" to listOf("PC", "NAS"), "ssh" to listOf("Router"), "speed" to listOf("412"), "reach" to listOf("Router"))
private val NEVER = listOf("192.0.2.", "admin", "NetKit-5G")

/**
 * Zadání 55 S4 (phase `action-widgets`): the four action widgets drawn by the real Glance composition (RemoteViews)
 * in all four styles and their sizes, with text checks; the static picker images (`previewImage`, dark style) for
 * res/drawable-nodpi; and one real reachability check on the emulator against its own address only (a local
 * listening socket = OK, a closed local port = REFUSED, a `.invalid` name = DNS error), within the 8 s budget.
 */
internal suspend fun actionWidgetsEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    suspend fun shot(name: String, widget: GlanceAppWidget, size: DpSize, wallpaper: Boolean, expect: List<String>) {
        val views = widget.compose(app, size = size)
        val file = File(app.filesDir, "m1-evidence/$name.png")
        val texts = mutableListOf<String>()
        var chronometers = 0
        test.runOnMainSync {
            val root = inflate(app, views, size)
            fun walk(view: View) {
                if (view is Chronometer) chronometers++
                if (view is TextView && view.visibility == View.VISIBLE) view.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(root)
            saveWidgetPng(app, root, file, wallpaper)
        }
        val joined = texts.joinToString(" | ")
        marker("ACTION_WIDGET:TEXTS:$name:${joined.replace('\n', ' ').take(300)}")
        check(chronometers == 0) { "$name: running Chronometer" }
        for (e in expect) check(joined.contains(e)) { "$name: missing '$e' in $joined" }
        for (n in NEVER) check(!joined.contains(n)) { "$name: unexpected '$n'" }
        marker("ACTION_WIDGET:GALLERY:$name:PASS")
        marker("SCREENSHOT:files/m1-data/${M1TestApplication.runId}/m1-evidence/$name.png")
    }
    try {
        for ((widget, sizes) in ACTION_WIDGET_SIZES) for ((styleName, style) in STYLES) for ((sizeName, size) in sizes)
            shot("widget-$widget-$styleName-$sizeName", widgetFor(widget, style), size, wallpaper = true,
                expect = if (sizeName == "small" && widget == "speed") listOf("412") else EXPECT.getValue(widget))
        val dark = WidgetStyleConfig(WidgetStyle.DARK)
        shot("widget-preview-wol_multi", WolMultiWidget(dark), DpSize(260.dp, 180.dp), false, EXPECT.getValue("wolmulti"))
        shot("widget-preview-ssh", SshWidget(dark), DpSize(260.dp, 180.dp), false, EXPECT.getValue("ssh"))
        shot("widget-preview-speed", SpeedWidget(dark), DpSize(260.dp, 72.dp), false, EXPECT.getValue("speed"))
        shot("widget-preview-reach", ReachWidget(dark), DpSize(260.dp, 160.dp), false, EXPECT.getValue("reach"))
        marker("ACTION_WIDGET:GALLERY:PASS")
        reachEvidence(app, marker)
    } catch (failure: IllegalStateException) {
        marker("ACTION_WIDGET:CHECK_FAILED:" + failure.message.orEmpty().replace('\n', ' ').take(600))
        throw failure
    }
}

private suspend fun reachEvidence(app: M1TestApplication, marker: (String) -> Unit) = withContext(Dispatchers.IO) {
    // The same route as the widget: the active network (emulator Wi-Fi), its own IPv4 address as the only target.
    val backend = LanBackend(app)
    val route = ToolRoute.active(checkNotNull(backend.activeNetwork()) { "no active network" }, backend.wifi())
    val own = checkNotNull(route.localAddress) { "no own address" }
    ServerSocket(0, 4, InetAddress.getByName(own)).use { open ->
        // A port that was just free on the own address: nothing listens there now.
        val closed = ServerSocket(0, 1, InetAddress.getByName(own)).use { it.localPort }
        val targets = listOf(ReachTarget(own, open.localPort, "open"), ReachTarget(own, closed, "closed"),
            ReachTarget("netkit-widget-test.invalid", 80, "dns"), ReachTarget(own, null, "icmp"))
        val started = System.nanoTime()
        val results = runReachCheck(targets, true, AndroidReachProbe(backend, route))
        val ms = (System.nanoTime() - started) / 1_000_000
        marker("ACTION_WIDGET:REACH:ms=$ms:${results.joinToString(",") { "${it.status}/${it.latencyMs?.toInt()}" }}")
        check(results[0].status == ReachStatus.OK && results[0].latencyMs != null) { "open port ${results[0]}" }
        check(results[1].status == ReachStatus.REFUSED) { "closed port ${results[1]}" }
        check(results[2].status == ReachStatus.DNS_ERROR) { "dns ${results[2]}" }
        check(results[3].status in setOf(ReachStatus.OK, ReachStatus.TIMEOUT, ReachStatus.ERROR)) { "icmp ${results[3]}" }
        check(ms <= 8_500) { "budget $ms" }
        marker("ACTION_WIDGET:REACH_OPEN_REFUSED_DNS:PASS")
        marker("ACTION_WIDGET:REACH_BUDGET:PASS")
    }
}
