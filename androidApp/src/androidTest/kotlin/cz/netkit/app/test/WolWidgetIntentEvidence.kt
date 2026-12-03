package cz.netkit.app.test

import android.app.Instrumentation
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.Preferences
import androidx.glance.appwidget.compose
import androidx.glance.appwidget.state.getAppWidgetState
import cz.netkit.app.R
import cz.netkit.app.wol.widget.WolWidget
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import cz.netkit.app.wol.widget.WolWidgetReceiver
import cz.netkit.app.wol.widget.WolWidgets
import cz.netkit.app.wol.widget.transactWolWidget
import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolWidgetStatus
import androidx.glance.appwidget.GlanceAppWidgetManager
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.SocketTimeoutException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Revize kolo 3–4 (zadání 36): the widget is rendered by Glance (RemoteViews with the real PendingIntents)
 * for device A and held; after the widget was redrawn for device B, tapping "Wake" in the held drawing
 * must send nothing, while the current drawing for B sends B's series.
 * Precondition: one WoL widget placed on the emulator home screen (any state). Devices use synthetic
 * locally administered MACs and target the emulator's own Wi-Fi address, where this test listens.
 * The app's stores are the isolated M1 test stores, so the user's widget state is not touched
 * (the home-screen widget is only redrawn from them).
 */
suspend fun wolWidgetIntentEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    val manager = AppWidgetManager.getInstance(app)
    val appWidgetId = manager.getAppWidgetIds(ComponentName(app, WolWidgetReceiver::class.java)).firstOrNull()
        ?: error("No WoL widget placed on the home screen")
    marker("WOL_WIDGET:PLACED_WIDGET:PASS")
    val connectivity = app.getSystemService(ConnectivityManager::class.java)
    val wifi = connectivity.allNetworks.firstOrNull { connectivity.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        ?: error("No Wi-Fi network")
    val own = connectivity.getLinkProperties(wifi)?.linkAddresses?.map { it.address }?.firstOrNull { it is Inet4Address }
        ?: error("No IPv4 on Wi-Fi")
    DatagramSocket(0, InetAddress.getByName("0.0.0.0")).use { socketA ->
        DatagramSocket(0, InetAddress.getByName("0.0.0.0")).use { socketB ->
            val a = WolDevice("intent-a", "Intent A", "02:00:5E:36:00:0A", TargetMode.CUSTOM, own.hostAddress, socketA.localPort,
                createdAt = 1, updatedAt = 1, repeatCount = 3, repeatIntervalMs = 100)
            val b = WolDevice("intent-b", "Intent B", "02:00:5E:36:00:0B", TargetMode.CUSTOM, own.hostAddress, socketB.localPort,
                createdAt = 2, updatedAt = 2, repeatCount = 3, repeatIntervalMs = 100)
            app.devices.save(listOf(a, b))
            val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
            WolWidgets.configure(app, appWidgetId, a)
            // The real Glance rendering of the widget for A (RemoteViews with its PendingIntents), held.
            val drawnA = render(app, glanceId)
            WolWidgets.configure(app, appWidgetId, b)
            val stateB = transactWolWidget(app, glanceId) { it }
            check(stateB.deviceId == "intent-b")
            val drawnB = render(app, glanceId)
            // Tapping "Wake" on the old drawing for A after the widget was redrawn for B must not wake anything.
            clickWake(test, app, drawnA)
            val staleA = receive(socketA, 4_000); val staleB = receive(socketB, 100)
            val afterStale = transactWolWidget(app, glanceId) { it }
            check(staleA.isEmpty() && staleB.isEmpty()) { "stale intent sent ${staleA.size}+${staleB.size} packets" }
            check(afterStale == stateB) { "stale intent changed the widget state" }
            marker("WOL_WIDGET:STALE_INTENT_REFUSED:PASS")
            // Positive control: the current drawing for B wakes B (and only B) over the same path.
            clickWake(test, app, drawnB)
            val currentB = receive(socketB, 6_000, expected = 3); val currentA = receive(socketA, 100)
            check(currentB.size == 3 && currentA.isEmpty()) { "current intent: B=${currentB.size} A=${currentA.size}" }
            check(currentB.all { it.copyOfRange(6, 12).contentEquals(byteArrayOf(2, 0, 0x5E, 0x36, 0, 0x0B)) }) { "wrong MAC" }
            var final = afterStale
            repeat(30) { if (final.status != WolWidgetStatus.SENT) { delay(100); final = transactWolWidget(app, glanceId) { it } } }
            check(final.status == WolWidgetStatus.SENT && final.deviceId == "intent-b") { "state ${final.status}" }
            marker("WOL_WIDGET:CURRENT_INTENT_SENT:PASS")
        }
    }
}

/** What the launcher would show: Glance composes the widget's RemoteViews from its current state. */
private suspend fun render(app: M1TestApplication, glanceId: androidx.glance.GlanceId): RemoteViews {
    val widget = WolWidget()
    return widget.compose(app, glanceId, size = DpSize(300.dp, 80.dp), state = widget.getAppWidgetState<Preferences>(app, glanceId))
}

/** Inflates [views] like a host and clicks the "Wake" button, which sends its PendingIntent. */
private fun clickWake(test: Instrumentation, app: M1TestApplication, views: RemoteViews) {
    val label = app.getString(R.string.wol_widget_wake)
    var clicked = false
    test.runOnMainSync {
        val parent = FrameLayout(app)
        val root = views.apply(app, parent)
        parent.addView(root)
        // Zadání 55: the one-row widget has a round ⏻ button labelled by its content description, larger sizes a
        // text button "Probudit"; either is the wake action.
        fun find(view: View): View? = when {
            view is TextView && view.text?.toString() == label -> view
            view.contentDescription?.toString() == label -> view
            view is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { find(view.getChildAt(it)) }
            else -> null
        }
        var target: View? = find(root)
        while (target != null && !target.hasOnClickListeners()) target = target.parent as? View
        clicked = target?.performClick() == true
    }
    check(clicked) { "Wake button not found or not clickable in the rendered widget" }
}

private suspend fun receive(socket: DatagramSocket, windowMillis: Long, expected: Int = Int.MAX_VALUE): List<ByteArray> =
    withContext(Dispatchers.IO) {
        val packets = mutableListOf<ByteArray>()
        val end = System.currentTimeMillis() + windowMillis
        while (packets.size < expected) {
            val left = end - System.currentTimeMillis()
            if (left <= 0) break
            socket.soTimeout = left.toInt().coerceAtLeast(1)
            val buffer = ByteArray(256)
            val packet = DatagramPacket(buffer, buffer.size)
            try { socket.receive(packet) } catch (_: SocketTimeoutException) { break }
            packets += buffer.copyOf(packet.length)
        }
        packets
    }
