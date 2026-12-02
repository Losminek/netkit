package cz.netkit.app.test

import android.Manifest
import android.app.AppOpsManager
import android.app.AsyncNotedAppOp
import android.app.Instrumentation
import android.app.SyncNotedAppOp
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.net.wifi.WifiManager
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.compose
import cz.netkit.app.R
import cz.netkit.app.netstatus.NET_STATUS_MEDIUM
import cz.netkit.app.netstatus.NET_STATUS_SMALL
import cz.netkit.app.netstatus.NetStatusWidget
import cz.netkit.shared.netstatus.NetStatusData
import cz.netkit.shared.netstatus.NetStatusGateway
import cz.netkit.shared.netstatus.NetStatusLabel
import cz.netkit.shared.netstatus.NetStatusRadioSource
import cz.netkit.shared.netstatus.NetStatusRefreshResult
import cz.netkit.shared.netstatus.NetStatusSettings
import cz.netkit.shared.netstatus.NetStatusSpeed
import cz.netkit.shared.netstatus.NetStatusWidth
import cz.netkit.shared.netstatus.netStatusRadio
import java.io.File
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Collections
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Zadání 37 on the emulator (phase `netstatus-widget`).
 *
 * AC-002: the widget refresh path ([cz.netkit.app.netstatus.NetStatusService.refresh], the code the refresh
 * receiver runs) while an [AppOpsManager.OnOpNotedCallback] records every app op noted for this process and the
 * per-UID traffic counters are watched. Positive controls prove both detectors: `WifiManager.connectionInfo`
 * notes the location op, one UDP datagram to the emulator host (10.0.2.2, discard port) moves the counters.
 * The refresh must note no location op, move no packet, finish under 10 s, update RSSI/channel and keep the SSID.
 *
 * AC-003: the real [NetStatusWidget] composed by Glance (RemoteViews) for small and medium sizes and the states
 * fresh, stale (> 24 h), no data, SSID on/off and lock screen; texts are checked in the inflated views and each
 * drawing is saved as a PNG (m1-evidence). Synthetic SSID and documentation addresses only.
 */
suspend fun netStatusWidgetEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    // The location op is only noted (and its absence meaningful) with the permission granted.
    test.uiAutomation.grantRuntimePermission(app.packageName, Manifest.permission.ACCESS_FINE_LOCATION)
    try {
        refreshEvidence(test, app, marker)
        renderEvidence(test, app, marker)
    } catch (failure: IllegalStateException) {
        // Only this file's own check messages (synthetic data, no secrets); one line for the runner log.
        marker("NETSTATUS:CHECK_FAILED:" + failure.message.orEmpty().replace('\n', ' ').take(600))
        throw failure
    }
}

/** FINE/COARSE_LOCATION access and rejection entries of this app (`dumpsys appops`), without the relative age. */
private fun locationOpEvents(test: Instrumentation, app: M1TestApplication): Set<String> {
    val output = test.uiAutomation.executeShellCommand("dumpsys appops --package ${app.packageName}").let { fd ->
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() }
    }
    val events = mutableSetOf<String>()
    var op: String? = null
    val opLine = Regex("""^\s+([A-Z_]+) \((?:allow|ignore|deny|default|foreground)\):""")
    val event = Regex("""(Access|Reject): \[[^]]*][0-9-]+ [0-9:.]+""")
    for (line in output.lineSequence()) {
        opLine.find(line)?.let { op = it.groupValues[1] }
        if (op == "FINE_LOCATION" || op == "COARSE_LOCATION") event.find(line)?.let { events += "$op ${it.value}" }
    }
    return events
}

private suspend fun refreshEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val connectivity = app.getSystemService(ConnectivityManager::class.java)
    @Suppress("DEPRECATION")
    check(connectivity.allNetworks.any { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }) { "No Wi-Fi" }
    val old = System.currentTimeMillis() - 3_600_000
    app.netStatus.replaceForEvidence(NetStatusData(
        settings = NetStatusSettings(showSsid = true),
        radio = netStatusRadio(old, 5180, -90, 6, 6, NetStatusRadioSource.FOREGROUND),
        ssid = NetStatusLabel(old, "EvidenceNet"),
    ))
    check(app.netStatus.load().ssid?.value == "EvidenceNet") { "seed" }

    val ops = Collections.synchronizedList(mutableListOf<String>())
    val appOps = app.getSystemService(AppOpsManager::class.java)
    appOps.setOnOpNotedCallback(Executor { it.run() }, object : AppOpsManager.OnOpNotedCallback() {
        override fun onNoted(op: SyncNotedAppOp) { ops += op.op }
        override fun onSelfNoted(op: SyncNotedAppOp) { ops += op.op }
        override fun onAsyncNoted(op: AsyncNotedAppOp) { ops += op.op }
    })
    try {
        // Positive control 1: the legacy Wi-Fi read runs the system's location check for this app. Without a visible
        // activity the check is rejected (mode "foreground"), so it is not a noted op but an AppOps "Reject" entry;
        // both an access and a rejection count as a location check.
        val beforeControl = locationOpEvents(test, app)
        withContext(Dispatchers.IO) {
            @Suppress("DEPRECATION") app.getSystemService(WifiManager::class.java).connectionInfo
        }
        delay(300)
        val control = (locationOpEvents(test, app) - beforeControl) + ops.filter { it.contains("location") }
        check(control.isNotEmpty()) { "location control not recorded" }
        marker("NETSTATUS:LOCATION_CONTROL_EVENTS:${control.joinToString(";")}")
        marker("NETSTATUS:LOCATION_CONTROL_NOTED:PASS")
        ops.clear()
        val beforeRefresh = locationOpEvents(test, app)

        val uid = Process.myUid()
        val txBefore = TrafficStats.getUidTxPackets(uid)
        val rxBefore = TrafficStats.getUidRxPackets(uid)
        val started = SystemClock.elapsedRealtime()
        val result = app.netStatus.refresh()
        val took = SystemClock.elapsedRealtime() - started
        delay(1_500)
        val txAfter = TrafficStats.getUidTxPackets(uid)
        val rxAfter = TrafficStats.getUidRxPackets(uid)
        marker("NETSTATUS:REFRESH:result=$result:ms=$took:tx=${txAfter - txBefore}:rx=${rxAfter - rxBefore}:ops=${ops.toList()}")
        check(result == NetStatusRefreshResult.UPDATED) { "refresh $result" }
        check(took < 10_000) { "refresh took $took ms" }
        marker("NETSTATUS:REFRESH_UNDER_10S:PASS")
        val refreshChecks = (locationOpEvents(test, app) - beforeRefresh) + ops.filter { it.contains("location") }
        check(refreshChecks.isEmpty()) { "refresh ran a location check: $refreshChecks" }
        marker("NETSTATUS:REFRESH_NO_LOCATION_OP:PASS")
        check(txBefore >= 0 && txAfter == txBefore && rxAfter == rxBefore) { "traffic during refresh" }
        marker("NETSTATUS:REFRESH_NO_TRAFFIC:PASS")

        // Positive control 2: one datagram to the emulator host moves the same counters.
        withContext(Dispatchers.IO) {
            DatagramSocket().use { it.send(DatagramPacket(ByteArray(1), 1, InetAddress.getByName("10.0.2.2"), 9)) }
        }
        var moved = false
        repeat(20) { if (!moved) { delay(100); moved = TrafficStats.getUidTxPackets(uid) > txAfter } }
        check(moved) { "traffic control not counted" }
        marker("NETSTATUS:TRAFFIC_CONTROL_COUNTED:PASS")

        val after = app.netStatus.load()
        val radio = checkNotNull(after.radio)
        check(radio.source == NetStatusRadioSource.WIDGET_REFRESH && radio.atMs > old && radio.rssiDbm != null && radio.rssiDbm != -90) { "radio $radio" }
        check(radio.frequencyMhz != null && radio.frequencyMhz != 5180) { "channel not updated: $radio" }
        check(after.ssid == NetStatusLabel(old, "EvidenceNet")) { "SSID changed: ${after.ssid}" }
        marker("NETSTATUS:REFRESH_RADIO_UPDATED_SSID_KEPT:PASS")
    } finally {
        appOps.setOnOpNotedCallback(null, null)
    }
}

private data class RenderCase(val name: String, val size: DpSize, val host: DpSize, val data: NetStatusData, val lockscreen: Boolean = false,
                              val expect: List<String>, val absent: List<String> = emptyList())

private suspend fun renderEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val now = System.currentTimeMillis()
    val minute = 60_000L
    val fresh = NetStatusData(
        settings = NetStatusSettings(showSsid = true, showPublicIp = true),
        radio = netStatusRadio(now - 12 * minute, 5180, -58, 866, 780, NetStatusRadioSource.FOREGROUND),
        width = NetStatusWidth(now - 13 * minute, 5180, 80),
        gateway = NetStatusGateway(now - 12 * minute, 2.4),
        speed = NetStatusSpeed(now - 120 * minute, 412.0, 98.0, 11.0),
        ssid = NetStatusLabel(now - 12 * minute, "TestNet-5G"),
        publicIp = NetStatusLabel(now - 12 * minute, "203.0.113.7"),
    )
    val s = { id: Int -> app.getString(id) }
    val small = DpSize(150.dp, 64.dp)
    val medium = DpSize(300.dp, 150.dp)
    val cases = listOf(
        RenderCase("fresh-small", NET_STATUS_SMALL, small, fresh, expect = listOf("-58 dBm", app.getString(R.string.netstatus_channel_short, 36) + " ·", age(app, R.string.netstatus_age_format))),
        RenderCase("fresh-medium-ssid", NET_STATUS_MEDIUM, medium, fresh, expect = listOf("TestNet-5G", "-58 dBm", app.getString(R.string.netstatus_channel, 36),
            "80 MHz", "866", "412", "203.0.113.7", age(app, R.string.netstatus_signal_age_format))),
        RenderCase("fresh-medium-no-ssid", NET_STATUS_MEDIUM, medium, fresh.copy(settings = NetStatusSettings()),
            expect = listOf(s(R.string.netstatus_title), "-58 dBm"), absent = listOf("TestNet-5G", "203.0.113.7")),
        RenderCase("lockscreen-medium", NET_STATUS_MEDIUM, medium, fresh, lockscreen = true, expect = listOf("-58 dBm"), absent = listOf("TestNet-5G", "203.0.113.7")),
        RenderCase("stale-small", NET_STATUS_SMALL, small, fresh.copy(radio = fresh.radio!!.copy(atMs = now - 26 * 60 * minute),
            gateway = null, speed = fresh.speed!!.copy(atMs = now - 27 * 60 * minute)), expect = listOf(s(R.string.netstatus_open_app)), absent = listOf("-58 dBm")),
        RenderCase("stale-medium", NET_STATUS_MEDIUM, medium, fresh.copy(radio = fresh.radio!!.copy(atMs = now - 26 * 60 * minute),
            gateway = null, speed = fresh.speed!!.copy(atMs = now - 27 * 60 * minute)),
            expect = listOf(s(R.string.netstatus_open_app)), absent = listOf("-58 dBm", "TestNet-5G", "412")),
        RenderCase("nodata-small", NET_STATUS_SMALL, small, NetStatusData(), expect = listOf(s(R.string.netstatus_no_data))),
        RenderCase("nodata-medium", NET_STATUS_MEDIUM, medium, NetStatusData(), expect = listOf(s(R.string.netstatus_no_data), s(R.string.netstatus_open_app))),
    )
    for (case in cases) {
        app.netStatus.replaceForEvidence(case.data)
        val options = Bundle().apply {
            putInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY,
                if (case.lockscreen) AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD else AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN)
        }
        val views = NetStatusWidget().compose(app, options = options, size = case.size)
        val texts = mutableListOf<String>()
        var chronometers = 0
        val file = File(app.filesDir, "m1-evidence/netstatus-${case.name}.png")
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        test.runOnMainSync {
            val root = inflate(app, views, case.host)
            fun walk(view: View) {
                if (view is Chronometer) {
                    chronometers++
                    // Detached from a window the Chronometer has not ticked yet: its text lacks the format that the
                    // launcher shows from the first tick on. Apply the format once, as that tick would.
                    view.format?.let { format -> view.text = String.format(format, view.text) }
                }
                if (view is TextView && view.visibility == View.VISIBLE) view.text?.toString()?.takeIf { it.isNotBlank() }?.let(texts::add)
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(root)
            // Lay out again with the formatted Chronometer text, as the launcher does after the first tick.
            root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, root.measuredWidth, root.measuredHeight)
            val bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
        }
        val joined = texts.joinToString(" | ")
        marker("NETSTATUS:RENDER:${case.name}:TEXTS:${joined.replace('\n', ' ')}")
        for (expected in case.expect) check(joined.contains(expected) || (expected.startsWith(AGE) && Regex(expected.removePrefix(AGE)).containsMatchIn(joined))) {
            "${case.name}: missing '$expected' in $joined" }
        for (absent in case.absent) check(!joined.contains(absent)) { "${case.name}: unexpected '$absent'" }
        if (case.name.startsWith("fresh")) check(chronometers == 1) { "${case.name}: live age missing" }
        marker("NETSTATUS:RENDER:${case.name}:PASS")
        marker("SCREENSHOT:files/m1-data/${M1TestApplication.runId}/m1-evidence/netstatus-${case.name}.png")
    }
    // Leave an honest state for a widget placed on the emulator: the last refresh-free snapshot.
    app.netStatus.replaceForEvidence(fresh)
}

/** Marks an expectation that is a regex: the age format of [id] (any locale) around "12:0x" (12 min, maybe a tick later). */
private const val AGE = "regex:"
private fun age(app: M1TestApplication, id: Int): String {
    val format = app.getString(id)
    return AGE + Regex.escape(format.substringBefore("%s")) + "12:0\\d" + Regex.escape(format.substringAfter("%s"))
}

/** Inflates [views] like a launcher at [size] (dp) and lays it out. */
private fun inflate(app: M1TestApplication, views: RemoteViews, size: DpSize): View {
    val density = app.resources.displayMetrics.density
    val width = (size.width.value * density).toInt()
    val height = (size.height.value * density).toInt()
    val parent = FrameLayout(app)
    val root = views.apply(app, parent)
    parent.addView(root, FrameLayout.LayoutParams(width, height))
    parent.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
    parent.layout(0, 0, width, height)
    return parent
}
