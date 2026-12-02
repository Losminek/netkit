package cz.netkit.app.netstatus

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.icu.text.DateFormat
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.material3.ColorProviders
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.ui.theme.netKitMaterialColorScheme
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.netstatus.NET_STATUS_REFRESH_BUDGET_MS
import cz.netkit.shared.netstatus.NetStatusData
import cz.netkit.shared.netstatus.NetStatusState
import cz.netkit.shared.netstatus.NetStatusView
import cz.netkit.shared.netstatus.NetStatusWidgetSize
import cz.netkit.shared.netstatus.netStatusRefreshData
import cz.netkit.shared.netstatus.netStatusView
import cz.netkit.shared.netstatus.parseNetStatusRefreshData
import cz.netkit.shared.wifi.WifiBand
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Network status widget (zadání 37, Jetpack Glance): the last foreground measurement with an honest age,
 * a refresh icon that reads the current radio values without location and without network traffic,
 * and a tap on the body that opens Přehled (whitelisted target `signal`). No periodic updates
 * (updatePeriodMillis = 0, no WorkManager); it redraws after a snapshot write and after a refresh.
 * The signal age is a RemoteViews Chronometer, so it keeps counting on the home screen without any redraw.
 */

/** Home-screen widget receiver; not exported, the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class NetStatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NetStatusWidget()
}

/** Smallest drawing per layout; Glance picks the largest that fits the placed widget. */
internal val NET_STATUS_SMALL = DpSize(100.dp, 40.dp)
internal val NET_STATUS_MEDIUM = DpSize(200.dp, 110.dp)

internal fun netStatusSize(size: DpSize): NetStatusWidgetSize =
    if (size.width >= NET_STATUS_MEDIUM.width && size.height >= NET_STATUS_MEDIUM.height) NetStatusWidgetSize.MEDIUM else NetStatusWidgetSize.SMALL

/** Host category from the widget options: Android 15+ may host the widget on the lock screen (keyguard). */
internal fun isLockscreenHost(options: Bundle?): Boolean =
    options?.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD

class NetStatusWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Responsive(setOf(NET_STATUS_SMALL, NET_STATUS_MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NetKitApplication
        // Every widget update checks the privacy rules first (option off or location revoked = SSID deleted).
        val initial = try { app.netStatus.enforcePrivacy() } catch (e: CancellationException) { throw e } catch (_: Exception) { NetStatusData() }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        val colors = ColorProviders(light = netKitMaterialColorScheme(false), dark = netKitMaterialColorScheme(true))
        provideContent {
            val data by app.netStatus.data.collectAsState()
            GlanceTheme(colors = colors) {
                val size = netStatusSize(LocalSize.current)
                val now = System.currentTimeMillis()
                val view = netStatusView(data ?: initial, now, size, lockscreen = isLockscreenHost(LocalAppWidgetOptions.current))
                NetStatusContent(view, now, SystemClock.elapsedRealtime(), appWidgetId)
            }
        }
    }
}

/**
 * One drawing. [nowMs]/[elapsedNowMs] are the wall and monotonic clocks of this drawing (for the live age);
 * [appWidgetId] `null` = preview/test without a refresh action.
 */
@Composable
internal fun NetStatusContent(view: NetStatusView, nowMs: Long, elapsedNowMs: Long, appWidgetId: Int?) {
    val context = LocalContext.current
    val colors = GlanceTheme.colors
    val grey = view.state != NetStatusState.FRESH
    val open = actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Signal))
    val refresh = appWidgetId?.let { actionSendBroadcast(NetStatusRefreshReceiver.intent(context, it)) }
    val box = GlanceModifier.fillMaxSize().appWidgetBackground().background(if (grey) colors.surfaceVariant else colors.surface)
        .cornerRadius(16.dp).clickable(open)
    val muted = colors.onSurfaceVariant
    val strong = if (grey) colors.onSurfaceVariant else colors.onSurface
    val text = NetStatusTexts(context)
    if (view.size == NetStatusWidgetSize.SMALL) {
        Row(box.padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Text(text.headline(view), style = TextStyle(color = strong, fontSize = 14.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                // Narrow 2×1: the channel sits with the age on the second line, so neither gets cut.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    text.smallChannel(view)?.let { Text(it, style = TextStyle(color = muted, fontSize = 11.sp, fontWeight = FontWeight.Medium), maxLines = 1) }
                    AgeLine(view, text, nowMs, elapsedNowMs, muted, signalPrefix = false)
                }
            }
            refresh?.let { RefreshIcon(it, muted) }
        }
        return
    }
    Column(box.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text.title(view), GlanceModifier.defaultWeight(), style = TextStyle(color = muted, fontSize = 12.sp, fontWeight = FontWeight.Medium), maxLines = 1)
            refresh?.let { RefreshIcon(it, muted) }
        }
        Text(text.headline(view), style = TextStyle(color = strong, fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        if (view.state == NetStatusState.FRESH) {
            text.linkLine(view)?.let { Text(it, style = TextStyle(color = muted, fontSize = 11.sp), maxLines = 1) }
            text.speedLine(view)?.let { Text(it, style = TextStyle(color = muted, fontSize = 11.sp), maxLines = 1) }
            text.publicIpLine(view)?.let { Text(it, style = TextStyle(color = muted, fontSize = 11.sp), maxLines = 1) }
        }
        Spacer(GlanceModifier.defaultWeight())
        AgeLine(view, text, nowMs, elapsedNowMs, muted, signalPrefix = true)
    }
}

@Composable
private fun RefreshIcon(action: Action, tint: ColorProvider) {
    val context = LocalContext.current
    Image(ImageProvider(R.drawable.ic_widget_refresh), context.getString(R.string.netstatus_refresh),
        GlanceModifier.size(32.dp).padding(4.dp).clickable(action), colorFilter = ColorFilter.tint(tint))
}

/**
 * The age line: a live Chronometer counting from the signal time ("před 12:05"); without signal values the
 * newest part's absolute time; stale/no data: "Otevři NetKit pro měření" (+ last time).
 */
@Composable
private fun AgeLine(view: NetStatusView, text: NetStatusTexts, nowMs: Long, elapsedNowMs: Long, color: ColorProvider, signalPrefix: Boolean) {
    val style = TextStyle(color = color, fontSize = 11.sp)
    val radioAt = view.radioAtMs
    when {
        view.state != NetStatusState.FRESH -> Text(text.staleLine(view), style = style, maxLines = 2)
        radioAt != null -> {
            val context = LocalContext.current
            val format = context.getString(when {
                !signalPrefix -> R.string.netstatus_age_format
                view.fromRefresh -> R.string.netstatus_refreshed_age_format
                else -> R.string.netstatus_signal_age_format
            })
            val views = RemoteViews(context.packageName, R.layout.netstatus_age).apply {
                setChronometer(R.id.netstatus_age, netStatusChronometerBase(radioAt, nowMs, elapsedNowMs), format, true)
            }
            AndroidRemoteViews(views)
        }
        else -> Text(text.measuredAt(view.lastAtMs), style = style, maxLines = 1)
    }
}

/** Chronometer base (elapsedRealtime) such that it shows `now − measured`; never in the future. */
internal fun netStatusChronometerBase(measuredAtMs: Long, nowMs: Long, elapsedNowMs: Long): Long =
    elapsedNowMs - (nowMs - measuredAtMs).coerceAtLeast(0)

/** Localised widget texts (resources CS/EN; numbers in the current locale). */
internal class NetStatusTexts(private val context: Context) {
    private val locale: Locale = context.resources.configuration.locales[0]
    private val stampFormat = DateFormat.getInstanceForSkeleton("dMjm", locale)

    fun title(view: NetStatusView): String = view.ssid?.let { ssid ->
        ssid.ownTimeMs?.let { context.getString(R.string.netstatus_with_time, ssid.value, stamp(it)) } ?: ssid.value
    } ?: context.getString(R.string.netstatus_title)

    fun headline(view: NetStatusView): String = when {
        view.state == NetStatusState.NO_DATA -> context.getString(R.string.netstatus_no_data)
        view.state == NetStatusState.STALE -> context.getString(R.string.netstatus_open_app)
        view.wifi == false -> context.getString(R.string.netstatus_no_wifi)
        view.wifi == null -> context.getString(R.string.netstatus_no_signal)
        else -> listOfNotNull(
            view.rssiDbm?.let { context.getString(R.string.netstatus_rssi, it) },
            view.channel?.takeIf { view.size == NetStatusWidgetSize.MEDIUM }?.let { context.getString(R.string.netstatus_channel, it) },
            band(view.band).takeIf { view.size == NetStatusWidgetSize.MEDIUM },
            view.widthMhz?.let { context.getString(R.string.netstatus_width, it) },
        ).joinToString(" · ").ifEmpty { context.getString(R.string.netstatus_title) }
    }

    /** Small layout, second line before the age: "k. 36 · ". */
    fun smallChannel(view: NetStatusView): String? = view.channel?.takeIf { view.state == NetStatusState.FRESH && view.wifi == true }
        ?.let { context.getString(R.string.netstatus_channel_short, it) + " · " }

    private fun band(band: WifiBand): String? = when (band) {
        WifiBand.GHZ_2_4 -> context.getString(R.string.netstatus_band_24)
        WifiBand.GHZ_5 -> context.getString(R.string.netstatus_band_5)
        WifiBand.GHZ_6 -> context.getString(R.string.netstatus_band_6)
        WifiBand.UNKNOWN -> null
    }

    fun linkLine(view: NetStatusView): String? {
        val link = if (view.rxLinkMbps != null || view.txLinkMbps != null)
            context.getString(R.string.netstatus_link, view.rxLinkMbps?.toString() ?: "–", view.txLinkMbps?.toString() ?: "–") else null
        val gateway = view.gatewayMs?.let { g ->
            val value = context.getString(R.string.netstatus_gateway, ms(g.value))
            g.ownTimeMs?.let { context.getString(R.string.netstatus_with_time, value, stamp(it)) } ?: value
        }
        return listOfNotNull(link, gateway).joinToString(" · ").ifEmpty { null }
    }

    fun speedLine(view: NetStatusView): String? = view.speed?.let { s ->
        val rates = context.getString(R.string.netstatus_speed, s.downloadMbps?.let(::mbps) ?: "–", s.uploadMbps?.let(::mbps) ?: "–")
        val ping = s.pingMs?.let { context.getString(R.string.netstatus_ms, ms(it)) }
        listOfNotNull(rates, ping, stamp(s.atMs)).joinToString(" · ")
    }

    fun publicIpLine(view: NetStatusView): String? = view.publicIp?.let { ip ->
        val value = context.getString(R.string.netstatus_public_ip, ip.value)
        ip.ownTimeMs?.let { context.getString(R.string.netstatus_with_time, value, stamp(it)) } ?: value
    }

    fun staleLine(view: NetStatusView): String = view.lastAtMs?.let { context.getString(R.string.netstatus_last, stamp(it)) }
        ?: context.getString(R.string.netstatus_open_app)

    fun measuredAt(atMs: Long?): String = atMs?.let { context.getString(R.string.netstatus_measured_at, stamp(it)) } ?: ""

    /** Absolute day and time ("1. 12. 14:32"): true without redraws, unlike a relative text. */
    fun stamp(atMs: Long): String = stampFormat.format(Date(atMs))

    private fun mbps(value: Double) = String.format(locale, if (value >= 100) "%.0f" else "%.1f", value)
    private fun ms(value: Double) = String.format(locale, if (value >= 10) "%.0f" else "%.1f", value)
}

private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * The refresh icon (zadání 37 §2.2): an explicit broadcast from the widget's own PendingIntent to this
 * non-exported receiver; the data URI carries only the app widget ID ([netStatusRefreshData]). Reads the
 * radio values without location and without network traffic and redraws, all within
 * [NET_STATUS_REFRESH_BUDGET_MS] from entry (receiver limit ~10 s, goAsync). No activity is started.
 */
class NetStatusRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val started = SystemClock.elapsedRealtime()
        val appWidgetId = parseNetStatusRefreshData(intent.dataString) ?: return
        // Only a placed widget of this app's status provider.
        if (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider !=
            ComponentName(context, NetStatusWidgetReceiver::class.java)) return
        val app = context.applicationContext as NetKitApplication
        val pending = goAsync()
        refreshScope.launch {
            try {
                withTimeoutOrNull(NET_STATUS_REFRESH_BUDGET_MS - (SystemClock.elapsedRealtime() - started)) { app.netStatus.refresh() }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                // Store failure: nothing changed, nothing to report.
            } finally { pending.finish() }
        }
    }

    companion object {
        fun intent(context: Context, appWidgetId: Int): Intent =
            Intent(context, NetStatusRefreshReceiver::class.java).setData(netStatusRefreshData(appWidgetId).toUri())
    }
}

/** Redraws every placed status widget (after a snapshot change). */
object NetStatusWidgets {
    suspend fun redraw(context: Context) {
        try { NetStatusWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
    }
}
