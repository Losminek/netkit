package cz.netkit.app.lan.widget

import cz.netkit.app.widget.widgetStamp
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.glance.appwidget.state.updateAppWidgetState
import androidx.glance.background
import androidx.glance.currentState
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import cz.netkit.app.R
import cz.netkit.app.lan.DnsFailure
import cz.netkit.app.lan.LanBackend
import cz.netkit.app.lan.ToolRoute
import cz.netkit.app.widget.WIDGET_INNER_RADIUS
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.shared.lan.ProbeStatus
import cz.netkit.shared.widget.REACH_MAX_TARGETS
import cz.netkit.shared.widget.ReachProbe
import cz.netkit.shared.widget.ReachResult
import cz.netkit.shared.widget.ReachStatus
import cz.netkit.shared.widget.ReachTarget
import cz.netkit.shared.widget.WIDGET_SIZE_BREAKPOINTS
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.WidgetTone
import cz.netkit.shared.widget.decodeReachResults
import cz.netkit.shared.widget.decodeReachTargets
import cz.netkit.shared.widget.encodeReachResults
import cz.netkit.shared.widget.encodeReachTargets
import cz.netkit.shared.widget.reachCheckRunning
import cz.netkit.shared.widget.reachOverallTone
import cz.netkit.shared.widget.reachPeriodicDue
import cz.netkit.shared.widget.reachTone
import cz.netkit.shared.widget.reachVisibleTargets
import cz.netkit.shared.widget.runReachCheck
import cz.netkit.shared.widget.widgetSizeClass
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * "Dostupnost cílů" (zadání 55 S4): 1–4 targets of the user's own network (ICMP echo or TCP port with the Tools probes,
 * bound to the active network) with status, latency and the time of the check. A tap on the widget runs one check
 * (non-exported receiver, goAsync, ≤ 8 s, ≤ 4 probes at once, ~2 s each). With the instance option "periodic" the
 * provider's update (updatePeriodMillis = 30 min, for all instances) runs a check from provideGlance, only for
 * instances that opted in and whose last check is older than 25 min. No WorkManager of our own, no new permission.
 */

class ReachWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = ReachWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

private val KEY_TARGETS = stringPreferencesKey("reach_targets")
private val KEY_PERIODIC = booleanPreferencesKey("reach_periodic")
private val KEY_RESULTS = stringPreferencesKey("reach_results")
private val KEY_CHECKED = longPreferencesKey("reach_checked_at")
private val KEY_CHECKING = longPreferencesKey("reach_checking_since")

/** Everything one drawing needs. */
internal data class ReachState(val targets: List<ReachTarget>, val periodic: Boolean, val results: List<ReachResult>,
                               val checkedAt: Long?, val checkingSince: Long?)

private fun Preferences.reachState(): ReachState {
    val targets = decodeReachTargets(this[KEY_TARGETS])
    return ReachState(targets, this[KEY_PERIODIC] == true, decodeReachResults(this[KEY_RESULTS], targets.size), this[KEY_CHECKED],
        this[KEY_CHECKING])
}

internal val REACH_SIZES: Set<DpSize> = WIDGET_SIZE_BREAKPOINTS.values.map { DpSize(it.first.dp, it.second.dp) }.toSet()

internal fun reachPreviewState(nowMs: Long) = ReachState(
    listOf(ReachTarget("192.168.1.1", null, "Router"), ReachTarget("nas.local", 445, "NAS"),
        ReachTarget("192.168.1.20", 22, "Server"), ReachTarget("printer.local", null, "")),
    periodic = false,
    listOf(ReachResult(ReachStatus.OK, 1.8), ReachResult(ReachStatus.OK, 4.2), ReachResult(ReachStatus.REFUSED, 2.1), ReachResult(ReachStatus.TIMEOUT)),
    checkedAt = nowMs - 4 * 60_000, checkingSince = null,
)

class ReachWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(REACH_SIZES)
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(240.dp, 40.dp), DpSize(240.dp, 130.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (previewStyle != null) {
            val state = reachPreviewState(System.currentTimeMillis())
            provideContent { ReachDrawing(state, previewStyle, null) }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        // Periodic update of the provider (D33 §6): only this instance's opt-in, only when the last check is old enough.
        val stored = getAppWidgetState(context, PreferencesGlanceStateDefinition, id).reachState()
        val now = System.currentTimeMillis()
        if (reachPeriodicDue(stored.periodic, stored.checkedAt, now, stored.targets.size) && !reachCheckRunning(stored.checkingSince, now)) {
            try { ReachWidgets.check(context, id, redraw = false) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        }
        val store = WidgetStyleStore(context)
        provideContent {
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            ReachDrawing(currentState<Preferences>().reachState(), style, appWidgetId)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val state = reachPreviewState(System.currentTimeMillis())
        provideContent { ReachDrawing(state, WidgetStyleConfig(), null) }
    }
}

@Composable
private fun ReachDrawing(state: ReachState, style: WidgetStyleConfig, appWidgetId: Int?) {
    WidgetTheme(style) { ReachContent(state, widgetPalette(style), appWidgetId) }
}

private fun Context.statusText(result: ReachResult): String {
    val ms = result.latencyMs?.let { if (it < 10) "%.1f".format(it) else it.roundToInt().toString() }
    return when (result.status) {
        ReachStatus.OK -> ms?.let { getString(R.string.reach_widget_ms, it) } ?: getString(R.string.reach_widget_ok)
        ReachStatus.REFUSED -> getString(R.string.reach_widget_refused)
        ReachStatus.TIMEOUT -> getString(R.string.reach_widget_timeout)
        ReachStatus.DNS_ERROR -> getString(R.string.reach_widget_dns)
        ReachStatus.NO_NETWORK -> getString(R.string.reach_widget_no_network)
        ReachStatus.ERROR -> getString(R.string.reach_widget_error)
        ReachStatus.UNKNOWN -> getString(R.string.reach_widget_unknown)
    }
}

/** Word of the status for TalkBack and the large rows (colour is never the only cue). */
private fun Context.statusWord(status: ReachStatus): String = getString(when (status) {
    ReachStatus.OK -> R.string.reach_widget_ok
    ReachStatus.REFUSED -> R.string.reach_widget_refused
    ReachStatus.TIMEOUT -> R.string.reach_widget_timeout
    ReachStatus.DNS_ERROR -> R.string.reach_widget_dns
    ReachStatus.NO_NETWORK -> R.string.reach_widget_no_network
    ReachStatus.ERROR -> R.string.reach_widget_error
    ReachStatus.UNKNOWN -> R.string.reach_widget_unknown
})

@Composable
private fun ReachContent(state: ReachState, palette: WidgetPalette, appWidgetId: Int?) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val checking = reachCheckRunning(state.checkingSince, now)
    val configure = appWidgetId?.let {
        actionStartActivity(Intent(context, ReachWidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, it))
    }
    val refresh = appWidgetId?.let { actionSendBroadcast(ReachWidgetRefreshReceiver.intent(context, it)) }
    val title = context.getString(R.string.reach_widget_label)
    val time = when {
        checking -> context.getString(R.string.reach_widget_checking)
        // Date and time (revize S4): without the periodic check the widget may show a result from another day.
        state.checkedAt != null -> context.getString(R.string.reach_widget_checked_at, widgetStamp(context, state.checkedAt))
        else -> context.getString(R.string.reach_widget_tap_to_check)
    }
    val summary = buildList {
        add(title)
        if (state.targets.isEmpty()) add(context.getString(R.string.reach_widget_unconfigured))
        state.targets.forEachIndexed { i, t -> add("${t.title}: ${context.statusWord(state.results[i].status)}" +
            (state.results[i].latencyMs?.let { ", ${it.roundToInt()} ms" } ?: "")) }
        add(time)
        if (state.targets.isNotEmpty()) add(context.getString(R.string.reach_widget_tap_hint))
    }.joinToString(". ")
    WidgetSurface(palette, if (state.targets.isEmpty()) configure else refresh, summary, padding = 8.dp) {
        val size = LocalSize.current
        val sizeClass = widgetSizeClass(size.width.value, size.height.value)
        if (state.targets.isEmpty()) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                WidgetHeader(R.drawable.ic_widget_target, title, palette, subtitle = context.getString(R.string.reach_widget_unconfigured))
            }
            return@WidgetSurface
        }
        val visible = reachVisibleTargets(sizeClass, state.targets.size)
        val items = state.targets.take(visible).zip(state.results)
        when (sizeClass) {
            WidgetSizeClass.SMALL -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                val (target, result) = items.first()
                StatusDot(reachTone(result.status), palette, 10.dp)
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(target.title, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Text(if (checking) time else context.statusText(result), maxLines = 1,
                        style = widgetText(palette.tone(reachTone(result.status)), WidgetType.label, FontWeight.Bold))
                }
                if (state.targets.size > 1) Text("+${state.targets.size - 1}", style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
            }
            WidgetSizeClass.WIDE -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                items.forEachIndexed { index, (target, result) ->
                    if (index > 0) Spacer(GlanceModifier.width(4.dp))
                    Column(GlanceModifier.defaultWeight().fillMaxHeight().background(palette.container).cornerRadius(WIDGET_INNER_RADIUS)
                        .padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusDot(reachTone(result.status), palette, 8.dp)
                            Spacer(GlanceModifier.width(4.dp))
                            Text(target.title, style = widgetText(palette.onBackground, WidgetType.small, FontWeight.Bold), maxLines = 1)
                        }
                        Text(context.statusText(result), style = widgetText(palette.tone(reachTone(result.status)), WidgetType.small, FontWeight.Bold), maxLines = 1)
                    }
                }
            }
            else -> Column(GlanceModifier.fillMaxSize()) {
                if (sizeClass == WidgetSizeClass.TALL) {
                    WidgetHeader(R.drawable.ic_widget_target, title, palette, iconTint = palette.tone(reachOverallTone(state.results)), subtitle = time) {
                        WidgetIconButton(R.drawable.ic_widget_refresh, context.getString(R.string.reach_widget_refresh), refresh, palette, size = 36.dp)
                    }
                    Spacer(GlanceModifier.height(4.dp))
                } else {
                    Row(GlanceModifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = widgetText(palette.onBackground, WidgetType.label, FontWeight.Bold), maxLines = 1,
                            modifier = GlanceModifier.defaultWeight())
                        Text(time, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                    }
                    Spacer(GlanceModifier.height(2.dp))
                }
                // The address line only when a row has room for two lines (else it is clipped by the next row).
                val headerDp = if (sizeClass == WidgetSizeClass.TALL) 48f else 20f
                val rowDp = (LocalSize.current.height.value - 24f - headerDp - 3f * (items.size - 1)) / items.size.coerceAtLeast(1)
                val wide = sizeClass != WidgetSizeClass.SQUARE && rowDp >= 38f
                items.forEachIndexed { index, (target, result) ->
                    if (index > 0) Spacer(GlanceModifier.height(3.dp))
                    ReachRow(target, result, palette, wide, GlanceModifier.fillMaxWidth().defaultWeight())
                }
            }
        }
    }
}

@Composable
private fun StatusDot(tone: WidgetTone, palette: WidgetPalette, size: androidx.compose.ui.unit.Dp) {
    Image(ImageProvider(R.drawable.ic_widget_dot), contentDescription = null, modifier = GlanceModifier.size(size),
        colorFilter = ColorFilter.tint(palette.tone(tone)))
}

@Composable
private fun ReachRow(target: ReachTarget, result: ReachResult, palette: WidgetPalette, wide: Boolean, modifier: GlanceModifier) {
    val context = LocalContext.current
    val tone = reachTone(result.status)
    Row(modifier.background(palette.container).cornerRadius(WIDGET_INNER_RADIUS).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        StatusDot(tone, palette, 8.dp)
        Spacer(GlanceModifier.width(6.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(target.title, style = widgetText(palette.onBackground, WidgetType.label, FontWeight.Bold), maxLines = 1)
            if (wide && target.label.isNotEmpty()) Text(target.display, style = widgetText(palette.muted, WidgetType.small, mono = true), maxLines = 1)
        }
        Spacer(GlanceModifier.width(6.dp))
        Text(context.statusText(result), style = widgetText(palette.tone(tone), WidgetType.label, FontWeight.Bold), maxLines = 1)
    }
}

/** Probes of one check on [route] (the active network), the same as Nástroje: bound DNS, ICMP echo socket, TCP connect. */
internal class AndroidReachProbe(private val backend: LanBackend, private val route: ToolRoute) : ReachProbe {
    override suspend fun probe(target: ReachTarget, timeoutMs: Int): ReachResult {
        val started = SystemClock.elapsedRealtime()
        val address = try {
            withTimeoutOrNull(timeoutMs.toLong()) { backend.resolve(route, target.host).firstOrNull()?.hostAddress }
                ?: return ReachResult(ReachStatus.DNS_ERROR)
        } catch (e: CancellationException) { throw e
        } catch (_: DnsFailure) { return ReachResult(ReachStatus.DNS_ERROR)
        } catch (_: IllegalArgumentException) { return ReachResult(ReachStatus.DNS_ERROR)
        } catch (e: IOException) { return ReachResult(if (e.message == "NETWORK_LOST" || e.message == "WIFI_LOST") ReachStatus.NO_NETWORK else ReachStatus.DNS_ERROR) }
        val left = (timeoutMs - (SystemClock.elapsedRealtime() - started)).toInt().coerceIn(300, timeoutMs)
        return try {
            val port = target.port
            if (port == null) {
                val reply = backend.pingWithOptions(route, address, left, 16, false)
                reply.milliseconds?.let { ReachResult(ReachStatus.OK, it) } ?: ReachResult(ReachStatus.TIMEOUT)
            } else {
                val probeStart = System.nanoTime()
                val result = backend.tcpProbe(route, address, port, left)
                val elapsed = (System.nanoTime() - probeStart) / 1_000_000.0
                when (result.status) {
                    ProbeStatus.OPEN -> ReachResult(ReachStatus.OK, result.result?.milliseconds ?: elapsed)
                    ProbeStatus.REFUSED -> ReachResult(ReachStatus.REFUSED, elapsed)
                    ProbeStatus.TIMEOUT -> ReachResult(ReachStatus.TIMEOUT)
                    ProbeStatus.ERROR -> ReachResult(ReachStatus.ERROR)
                }
            }
        } catch (e: CancellationException) { throw e
        } catch (e: IOException) {
            ReachResult(if (e.message == "NETWORK_LOST" || e.message == "WIFI_LOST") ReachStatus.NO_NETWORK else ReachStatus.ERROR)
        }
    }
}

private val checkScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/** Tap on the widget: one check of this instance. Explicit broadcast from the widget's own PendingIntent; not exported. */
class ReachWidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val appWidgetId = intent.dataString?.takeIf { it.startsWith("$SCHEME://check/") }?.substringAfterLast('/')
            ?.takeIf { it.length in 1..10 && it.all(Char::isDigit) }?.toIntOrNull() ?: return
        if (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider != ComponentName(context, ReachWidgetReceiver::class.java)) return
        val app = context.applicationContext
        val pending = goAsync()
        checkScope.launch {
            try {
                ReachWidgets.check(app, GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId), redraw = true)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
            } finally { pending.finish() }
        }
    }

    companion object {
        const val SCHEME = "netkit-reach-widget"
        fun intent(context: Context, appWidgetId: Int): Intent =
            Intent(context, ReachWidgetRefreshReceiver::class.java).setData("$SCHEME://check/$appWidgetId".toUri())
    }
}

object ReachWidgets {
    /**
     * One check of the widget [id]: marks it as running (a second tap meanwhile is ignored), probes on the active
     * network within the shared budget and stores results and time. [redraw] false inside provideGlance (it draws next).
     */
    internal suspend fun check(context: Context, id: GlanceId, redraw: Boolean) {
        val widget = ReachWidget()
        val now = System.currentTimeMillis()
        var targets: List<ReachTarget>? = null
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            val state = prefs.reachState()
            if (state.targets.isEmpty() || reachCheckRunning(state.checkingSince, now)) return@updateAppWidgetState prefs
            targets = state.targets
            prefs.toMutablePreferences().apply { this[KEY_CHECKING] = now }
        }
        val chosen = targets ?: return
        if (redraw) widget.update(context, id)
        val results = try {
            withContext(Dispatchers.IO) {
                val backend = LanBackend(context)
                val active = backend.activeNetwork()
                val route = active?.let { ToolRoute.active(it, backend.wifi()) }
                runReachCheck(chosen, route != null, probe = if (route != null) AndroidReachProbe(backend, route) else ReachProbe { _, _ -> ReachResult(ReachStatus.NO_NETWORK) })
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { chosen.map { ReachResult(ReachStatus.ERROR) } }
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply {
                // Only if the targets did not change meanwhile (a new configuration wins).
                if (decodeReachTargets(this[KEY_TARGETS]) == chosen) {
                    this[KEY_RESULTS] = encodeReachResults(results)
                    this[KEY_CHECKED] = System.currentTimeMillis()
                }
                remove(KEY_CHECKING)
            }
        }
        if (redraw) widget.update(context, id)
    }

    internal suspend fun configure(context: Context, appWidgetId: Int, targets: List<ReachTarget>, periodic: Boolean) {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
            prefs.toMutablePreferences().apply {
                val old = decodeReachTargets(this[KEY_TARGETS])
                val chosen = targets.take(REACH_MAX_TARGETS)
                this[KEY_TARGETS] = encodeReachTargets(chosen)
                this[KEY_PERIODIC] = periodic
                if (old != chosen) { remove(KEY_RESULTS); remove(KEY_CHECKED) }
                remove(KEY_CHECKING)
            }
        }
        ReachWidget().update(context, id)
    }

    internal suspend fun stored(context: Context, appWidgetId: Int): Pair<List<ReachTarget>, Boolean> {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        val state = getAppWidgetState(context, PreferencesGlanceStateDefinition, id).reachState()
        return state.targets to state.periodic
    }
}
