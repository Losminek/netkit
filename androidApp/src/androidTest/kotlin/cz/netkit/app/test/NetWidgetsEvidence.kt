package cz.netkit.app.test

import android.app.Instrumentation
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.net.TrafficStats
import android.os.Bundle
import android.os.Process
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import cz.netkit.app.R
import cz.netkit.app.cellular.widget.CellWidget
import cz.netkit.app.cellular.widget.cellWidgetPreviewData
import cz.netkit.app.netstatus.NET_STATUS_SIZES
import cz.netkit.app.publicip.PublicIpRepository
import cz.netkit.app.publicip.widget.PublicIpWidget
import cz.netkit.app.publicip.widget.publicIpWidgetPreviewData
import cz.netkit.shared.cellular.ServingBand
import cz.netkit.shared.cellular.CellTech
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.widget.CellWidgetData
import cz.netkit.shared.widget.CellWidgetSim
import cz.netkit.shared.widget.CellWidgetSource
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyle
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.publicIpWidgetData
import cz.netkit.shared.widget.publicIpWidgetFailed
import java.io.File
import kotlinx.coroutines.delay

/**
 * Zadání 55, S3 on the emulator (phase `net-widgets`): the real Mobilní síť and Veřejná IP widgets composed by Glance
 * (RemoteViews) in every size class and state, texts checked in the inflated views; the style gallery and the two
 * static picker images (`previewImage`); the mobile refresh read (emulator modem, no location needed) and the public
 * IP refresh with the lookup off (nothing sent, the copy deleted). Synthetic operator names and documentation
 * addresses only.
 */
suspend fun netWidgetsEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    try {
        cellRefreshEvidence(app, marker)
        publicIpOffEvidence(app, marker)
        cellRenderEvidence(test, app, marker)
        publicIpRenderEvidence(test, app, marker)
        netWidgetsGallery(test, app, marker)
    } catch (failure: IllegalStateException) {
        marker("NETWIDGETS:CHECK_FAILED:" + failure.message.orEmpty().replace('\n', ' ').take(600))
        throw failure
    }
}

/** Launcher-like host sizes of the five classes (each above its Glance breakpoint), as in the Stav sítě phase. */
private val HOST = mapOf(WidgetSizeClass.SMALL to DpSize(150.dp, 64.dp), WidgetSizeClass.WIDE to DpSize(320.dp, 72.dp),
    WidgetSizeClass.SQUARE to DpSize(160.dp, 160.dp), WidgetSizeClass.LARGE to DpSize(320.dp, 160.dp),
    WidgetSizeClass.TALL to DpSize(320.dp, 240.dp))
private val SIZE_NAMES = mapOf(WidgetSizeClass.SMALL to "small", WidgetSizeClass.WIDE to "wide", WidgetSizeClass.SQUARE to "square",
    WidgetSizeClass.LARGE to "medium", WidgetSizeClass.TALL to "tall")

private suspend fun cellRefreshEvidence(app: M1TestApplication, marker: (String) -> Unit) {
    app.cellWidget.replaceForEvidence(null)
    val uid = Process.myUid()
    val tx = TrafficStats.getUidTxPackets(uid)
    val data = checkNotNull(app.cellWidget.readNow()) { "cell refresh returned nothing" }
    delay(1_000)
    check(TrafficStats.getUidTxPackets(uid) == tx) { "traffic during the mobile refresh" }
    marker("NETWIDGETS:CELL_REFRESH_NO_TRAFFIC:PASS")
    marker("NETWIDGETS:CELL_REFRESH:sims=${data.sims.size}:airplane=${data.airplane}:noSim=${data.noSim}:" +
        data.sims.joinToString(";") { "${it.rat}/${it.signalRat}/${it.dbm}" })
    check(data.source == CellWidgetSource.WIDGET_REFRESH) { "source ${data.source}" }
    check(data.sims.isNotEmpty() || data.noSim || data.airplane) { "no SIM state" }
    marker("NETWIDGETS:CELL_REFRESH:PASS")
}

private suspend fun publicIpOffEvidence(app: M1TestApplication, marker: (String) -> Unit) {
    val repository = PublicIpRepository(app)
    val before = repository.isLookupEnabled()
    try {
        app.publicIpWidget.replaceForEvidence(publicIpWidgetData(System.currentTimeMillis(), "203.0.113.7", null, 64500, "EXAMPLE-AS", NetKind.WIFI))
        repository.setLookupEnabled(false)
        val uid = Process.myUid()
        val tx = TrafficStats.getUidTxPackets(uid)
        val result = app.publicIpWidget.refreshNow()
        delay(1_000)
        check(result == null) { "lookup off kept $result" }
        check(app.publicIpWidget.load() == null) { "copy not deleted" }
        check(TrafficStats.getUidTxPackets(uid) == tx) { "traffic with the lookup off" }
        check(app.publicIpWidget.lookupEnabled.value == false) { "session state still says lookup on" }
        marker("NETWIDGETS:IP_LOOKUP_OFF_NOTHING_SENT_COPY_DELETED:PASS")
        // Review of S3: switching off in Přehled (clear) empties both values a running widget session collects.
        repository.setLookupEnabled(true)
        app.publicIpWidget.lookupSwitchedOn()
        check(app.publicIpWidget.lookupEnabled.value == true) { "switch on not seen" }
        app.publicIpWidget.replaceForEvidence(publicIpWidgetData(System.currentTimeMillis(), "203.0.113.7", null, 64500, "EXAMPLE-AS", NetKind.WIFI))
        repository.setLookupEnabled(false)
        app.publicIpWidget.clear()
        check(app.publicIpWidget.data.value == null && app.publicIpWidget.lookupEnabled.value == false) { "session would keep the address" }
        marker("NETWIDGETS:IP_SESSION_CLEARED:PASS")
    } finally {
        repository.setLookupEnabled(before)
    }
}

private class Case(val name: String, val size: WidgetSizeClass, val expect: List<String>, val absent: List<String> = emptyList(),
                   val lockscreen: Boolean = false, val checkLayout: Boolean = false, val spoken: List<String> = emptyList())

/** Composes [widget] for [case], checks the texts and saves `m1-evidence/<prefix>-<name>.png`. */
private suspend fun render(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit, prefix: String, widget: GlanceAppWidget, case: Case) {
    val options = Bundle().apply {
        putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,
            if (case.lockscreen) AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD else AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
    }
    val views = widget.compose(app, options = options, size = NET_STATUS_SIZES.getValue(case.size))
    val texts = mutableListOf<String>()
    val descriptions = mutableListOf<String>()
    test.runOnMainSync {
        val root = inflate(app, views, HOST.getValue(case.size))
        fun walk(view: View) {
            view.contentDescription?.let { descriptions.add(it.toString()) }
            if (view is TextView && view.visibility == View.VISIBLE && view.text.isNotBlank()) {
                if (case.checkLayout) {
                    val layout = view.layout
                    check(layout != null && layout.lineCount == 1 && layout.getEllipsisCount(0) == 0 &&
                        layout.getLineWidth(0) <= view.width - view.compoundPaddingLeft - view.compoundPaddingRight &&
                        view.height >= layout.height) { "${case.name}: clipped '${view.text}' in ${view.width}×${view.height}" }
                }
                texts.add(view.text.toString())
            }
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(root)
        saveWidgetPng(app, root, File(app.filesDir, "m1-evidence/$prefix-${case.name}.png"), wallpaper = false)
    }
    for (phrase in case.spoken) {
        val description = checkNotNull(descriptions.find { phrase in it }) { "${case.name}: missing description '$phrase'" }
        marker("NETWIDGETS:ACCESSIBILITY:${case.name}:$description")
    }
    val joined = texts.joinToString(" | ")
    marker("NETWIDGETS:RENDER:$prefix-${case.name}:TEXTS:${joined.replace('\n', ' ')}")
    for (e in case.expect) check(joined.contains(e)) { "$prefix-${case.name}: missing '$e' in $joined" }
    for (a in case.absent) check(!joined.contains(a)) { "$prefix-${case.name}: unexpected '$a'" }
    marker("NETWIDGETS:RENDER:$prefix-${case.name}:PASS")
    marker("SCREENSHOT:files/m1-data/${M1TestApplication.runId}/m1-evidence/$prefix-${case.name}.png")
}

private suspend fun cellRenderEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val now = System.currentTimeMillis()
    val minus = "−"
    val two = cellWidgetPreviewData(now)
    val one = two.copy(sims = two.sims.take(1), askPhoneState = true)
    val gsm = CellWidgetData(atMs = now, source = CellWidgetSource.FOREGROUND,
        sims = listOf(CellWidgetSim(0, true, "Operator", "GSM", false, "GSM", -85, null, null, now - 30_000)))
    // Zadání 74: the data SIM is registered without a signal value, the second SIM has one.
    val unavailable = two.copy(sims = listOf(two.sims[0].copy(signalRat = null, dbm = null, rsrqDb = null, sinrDb = null, sinrRat = null), two.sims[1]))
    val s = { id: Int -> app.getString(id) }
    val cases = listOf(
        Case("unavailable-small", WidgetSizeClass.SMALL, listOf(s(R.string.cellwidget_signal_unavailable), "5G NSA", "Operator"),
            absent = listOf("${minus}97", "Operator 2"), checkLayout = true, spoken = listOf(s(R.string.cellwidget_signal_unavailable), s(R.string.cellwidget_tap_refreshes))) to unavailable,
        Case("unavailable-wide", WidgetSizeClass.WIDE, listOf(s(R.string.cellwidget_signal_unavailable), "5G NSA"), absent = listOf("${minus}97")) to unavailable,
        Case("unavailable-square", WidgetSizeClass.SQUARE, listOf(s(R.string.cellwidget_signal_unavailable), "5G NSA")) to unavailable,
        Case("unavailable-medium", WidgetSizeClass.LARGE, listOf(s(R.string.cellwidget_signal_unavailable), "5G NSA", "${minus}97", "Operator 2"),
            checkLayout = true) to unavailable,
        Case("unavailable-tall", WidgetSizeClass.TALL, listOf(s(R.string.cellwidget_signal_unavailable), "${minus}97")) to unavailable,
        Case("fresh-small", WidgetSizeClass.SMALL, listOf("${minus}84", "5G NSA", "Operator", "B3", "SINR LTE"), checkLayout = true) to two,
        Case("fresh-wide", WidgetSizeClass.WIDE, listOf("${minus}84", "5G NSA · B3 · Operator", "SINR LTE", "RSRQ", s(R.string.netstatus_quality_good)),
            absent = listOf("RSRP"), checkLayout = true) to two,
        Case("fresh-square", WidgetSizeClass.SQUARE, listOf("${minus}84", "Operator", "SINR")) to one,
        Case("single-medium", WidgetSizeClass.LARGE, listOf("${minus}84", "RSRQ", "SINR", s(R.string.cellwidget_ask_phone_state))) to one,
        Case("single-tall", WidgetSizeClass.TALL, listOf("${minus}84", "RSRQ", "SINR")) to one,
        Case("dual-medium", WidgetSizeClass.LARGE, listOf("${minus}84", "${minus}97", "4G+", "5G NSA", "Operator 2", app.getString(R.string.cellwidget_sim, 1), app.getString(R.string.cellwidget_sim, 2), "SINR LTE", "B3", "B20"),
            checkLayout = true, spoken = listOf(app.getString(R.string.cellwidget_band, "B3"))) to two,
        Case("estimated-medium", WidgetSizeClass.LARGE, listOf("B3", "n78?"), checkLayout = true,
            spoken = listOf(app.getString(R.string.cellwidget_band_estimate, "n78"))) to
            two.copy(sims = listOf(two.sims[0], two.sims[1].copy(rat = "NR_SA", signalRat = "NR_SA", sinrRat = "NR_SA",
                carrierAggregation = false, band = ServingBand(CellTech.NR, 78, true)))),
        Case("dual-tall", WidgetSizeClass.TALL, listOf("${minus}84", "${minus}97", "4G+", "RSRQ", "Operator 2")) to two,
        // Review of S3: SIM 2 kept from an hour-old report shows its own age on 4×2, not the data SIM's 01:05.
        Case("dual-mixed-medium", WidgetSizeClass.LARGE, listOf("${minus}84", "${minus}97", "Operator 2", "1:00:"), checkLayout = true) to
            two.copy(sims = listOf(two.sims[0], two.sims[1].copy(atMs = now - 3_600_000L - 5_000L))),
        // Review of S1: RSSI on 2G, never "RSRP".
        Case("gsm-square", WidgetSizeClass.SQUARE, listOf("${minus}85", s(R.string.cellwidget_rssi), "2G"), absent = listOf("RSRP")) to gsm,
        // No identifiers are stored, so the lock screen draws the same (operator is the public network name).
        Case("lockscreen-medium", WidgetSizeClass.LARGE, listOf("${minus}84"), lockscreen = true) to two,
        Case("airplane-medium", WidgetSizeClass.LARGE, listOf(s(R.string.cellwidget_airplane))) to CellWidgetData(atMs = now, source = CellWidgetSource.FOREGROUND, airplane = true),
        Case("nosim-wide", WidgetSizeClass.WIDE, listOf(s(R.string.cellwidget_no_sim))) to CellWidgetData(atMs = now, source = CellWidgetSource.FOREGROUND, noSim = true),
        Case("nodata-small", WidgetSizeClass.SMALL, listOf(s(R.string.cellwidget_no_data))) to null,
        Case("stale-square", WidgetSizeClass.SQUARE, listOf(s(R.string.cellwidget_stale)), absent = listOf("${minus}84")) to
            two.copy(sims = two.sims.map { it.copy(atMs = now - 26 * 3_600_000L) }),
    )
    for ((case, data) in cases) {
        app.cellWidget.replaceForEvidence(data)
        render(test, app, marker, "cell", CellWidget(), case)
    }
    app.cellWidget.replaceForEvidence(two)
}

private suspend fun publicIpRenderEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val repository = PublicIpRepository(app)
    val before = repository.isLookupEnabled()
    val now = System.currentTimeMillis()
    val full = publicIpWidgetPreviewData(now)
    val s = { id: Int -> app.getString(id) }
    val v6 = "2001:db8:85a3::8a2e:370:7334"
    val cases = listOf(
        Case("fresh-small", WidgetSizeClass.SMALL, listOf("203.0.113.7")) to full,
        Case("fresh-wide", WidgetSizeClass.WIDE, listOf("203.0.113.7", "AS64500 · EXAMPLE-AS"), checkLayout = true) to full,
        Case("fresh-square", WidgetSizeClass.SQUARE, listOf("203.0.113.7", "IPv4", "EXAMPLE-AS")) to full,
        Case("fresh-medium", WidgetSizeClass.LARGE, listOf("203.0.113.7", v6, "EXAMPLE-AS")) to full,
        Case("fresh-tall", WidgetSizeClass.TALL, listOf("203.0.113.7", v6, "EXAMPLE-AS", s(R.string.ipwidget_net_wifi))) to full,
        Case("v6only-square", WidgetSizeClass.SQUARE, listOf("IPv6", "2001:db8:85a3")) to publicIpWidgetData(now, null, v6, null, null, NetKind.CELLULAR),
        Case("failed-tall", WidgetSizeClass.TALL, listOf("203.0.113.7", "EXAMPLE-AS")) to publicIpWidgetFailed(full, now),
        Case("lockscreen-medium", WidgetSizeClass.LARGE, listOf(s(R.string.ipwidget_locked)), absent = listOf("203.0.113.7", "EXAMPLE-AS", v6),
            lockscreen = true) to full,
        Case("nodata-wide", WidgetSizeClass.WIDE, listOf(s(R.string.ipwidget_no_data))) to null,
        Case("failed-only-square", WidgetSizeClass.SQUARE, listOf(s(R.string.ipwidget_failed))) to publicIpWidgetFailed(null, now),
    )
    try {
        repository.setLookupEnabled(true)
        for ((case, data) in cases) {
            app.publicIpWidget.replaceForEvidence(data)
            render(test, app, marker, "ip", PublicIpWidget(), case)
        }
        // Lookup off: the widget says so and shows nothing of the stored copy.
        repository.setLookupEnabled(false)
        app.publicIpWidget.replaceForEvidence(full)
        render(test, app, marker, "ip", PublicIpWidget(), Case("off-medium", WidgetSizeClass.LARGE, listOf(s(R.string.ipwidget_off)),
            absent = listOf("203.0.113.7", "EXAMPLE-AS")))
    } finally {
        repository.setLookupEnabled(before)
    }
    app.publicIpWidget.replaceForEvidence(if (before) full else null)
}

/** Styles × sizes of both widgets over a wallpaper gradient, and the two `previewImage` PNGs (dark, transparent corners). */
private suspend fun netWidgetsGallery(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val styles = listOf("system" to WidgetStyleConfig(WidgetStyle.SYSTEM), "dark" to WidgetStyleConfig(WidgetStyle.DARK),
        "light" to WidgetStyleConfig(WidgetStyle.LIGHT), "glass40" to WidgetStyleConfig(WidgetStyle.GLASS, 40))
    suspend fun shot(name: String, widget: GlanceAppWidget, size: DpSize, wallpaper: Boolean = true) {
        val views = widget.compose(app, size = size)
        test.runOnMainSync { saveWidgetPng(app, inflate(app, views, size), File(app.filesDir, "m1-evidence/$name.png"), wallpaper) }
        marker("WIDGET:GALLERY:$name:PASS")
        marker("SCREENSHOT:files/m1-data/${M1TestApplication.runId}/m1-evidence/$name.png")
    }
    for ((styleName, style) in styles) for ((size, sizeName) in SIZE_NAMES) {
        shot("widget-cell-$styleName-$sizeName", CellWidget(previewStyle = style), HOST.getValue(size))
        shot("widget-publicip-$styleName-$sizeName", PublicIpWidget(previewStyle = style), HOST.getValue(size))
    }
    shot("widget-preview-cell", CellWidget(previewStyle = WidgetStyleConfig(WidgetStyle.DARK)), DpSize(300.dp, 160.dp), wallpaper = false)
    shot("widget-preview-publicip", PublicIpWidget(previewStyle = WidgetStyleConfig(WidgetStyle.DARK)), DpSize(300.dp, 72.dp), wallpaper = false)
    marker("NETWIDGETS:GALLERY:PASS")
}
