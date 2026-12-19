package cz.netkit.app.wol.widget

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
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.clickable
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
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.width
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.widget.WIDGET_INNER_RADIUS
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.widgetListMore
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.app.wol.AndroidNetworkInfoProvider
import cz.netkit.app.wol.AndroidPacketSender
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.nav.isValidAppTargetId
import cz.netkit.shared.nav.isWolDeviceKey
import cz.netkit.shared.widget.WIDGET_LIST_BREAKPOINTS
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.WidgetTone
import cz.netkit.shared.widget.widgetListLayout
import cz.netkit.shared.wol.WOL_MULTI_MAX
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolWidgetState
import cz.netkit.shared.wol.WolWidgetStatus
import cz.netkit.shared.wol.WolWidgetStore
import cz.netkit.shared.wol.configuredWolMultiState
import cz.netkit.shared.wol.nextWolMultiRecords
import cz.netkit.shared.wol.parseWolMultiWakeData
import cz.netkit.shared.wol.runWolWidgetWake
import cz.netkit.shared.wol.secureOnPasswordForSend
import cz.netkit.shared.wol.wolDeviceKind
import cz.netkit.shared.wol.wolMultiNeedsReconfiguration
import cz.netkit.shared.wol.wolMultiWakeData
import cz.netkit.shared.wol.wolWidgetView
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/*
 * "WoL – více zařízení" (zadání 55 S4): 2–4 devices of the WoL list, one row each (≥ 48 dp: device type icon, name,
 * last attempt, round ⏻). Each row is an independent single-device state ([WolWidgetState] per slot) and wakes
 * through the same sequence as the single-device widget ([runWolWidgetWake]: reservation, revision, binding key,
 * SecureOn fail-closed). No MAC on the home screen, no periodic updates, no wake probe.
 */

/** Home-screen widget receiver; not exported, the system delivers the AppWidget broadcasts. */
class WolMultiWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WolMultiWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

private val KEY_COUNT = intPreferencesKey("wolm_count")
private fun sKey(slot: Int, name: String) = stringPreferencesKey("wolm_${slot}_$name")
private fun lKey(slot: Int, name: String) = longPreferencesKey("wolm_${slot}_$name")

private fun Preferences.slot(slot: Int) = WolWidgetState(
    deviceId = this[sKey(slot, "device")]?.takeIf(::isValidAppTargetId),
    deviceKey = this[sKey(slot, "key")]?.takeIf(::isWolDeviceKey),
    name = this[sKey(slot, "name")],
    status = this[sKey(slot, "status")]?.let { n -> WolWidgetStatus.entries.firstOrNull { it.name == n } } ?: WolWidgetStatus.UNCONFIGURED,
    atMillis = this[lKey(slot, "at")],
    sendToken = this[sKey(slot, "reservation")],
    revision = this[lKey(slot, "revision")] ?: 0,
    bindingKey = this[sKey(slot, "binding")]?.takeIf(::isWolDeviceKey),
)

internal fun Preferences.toWolMultiState(): List<WolWidgetState> =
    (0 until (this[KEY_COUNT] ?: 0).coerceIn(0, WOL_MULTI_MAX)).map { slot(it) }

/** Records of all slots, including cleared ones beyond the count (they keep their revision; revize S4). */
internal fun Preferences.allWolMultiSlots(): List<WolWidgetState> = (0 until WOL_MULTI_MAX).map { slot(it) }

/** A new configuration in one preferences transaction; revisions continue from every stored slot (revize S4). */
internal fun MutablePreferences.configureWolMultiSlots(devices: List<WolDevice>) =
    writeAll(configuredWolMultiState(devices, allWolMultiSlots()))

private fun MutablePreferences.writeSlot(slot: Int, state: WolWidgetState) {
    fun <T> put(key: Preferences.Key<T>, value: T?) { if (value == null) remove(key) else this[key] = value }
    put(sKey(slot, "device"), state.deviceId)
    put(sKey(slot, "key"), state.deviceKey)
    put(sKey(slot, "name"), state.name)
    put(sKey(slot, "status"), state.status.name)
    put(lKey(slot, "at"), state.atMillis)
    put(sKey(slot, "reservation"), state.sendToken)
    put(lKey(slot, "revision"), state.revision)
    put(sKey(slot, "binding"), state.bindingKey)
}

private fun MutablePreferences.writeAll(slots: List<WolWidgetState>) {
    val old = (this[KEY_COUNT] ?: 0).coerceIn(0, WOL_MULTI_MAX)
    // Slots beyond the new count are cleared, but keep their revision so a stale drawing never matches again.
    nextWolMultiRecords(allWolMultiSlots(), old, slots).forEachIndexed { index, state ->
        if (index < maxOf(old, slots.size)) writeSlot(index, state)
    }
    this[KEY_COUNT] = slots.size
}

/** One transaction over all slots (DataStore `updateData`, serialized per widget). */
internal suspend fun transactWolMulti(context: Context, glanceId: GlanceId, change: (List<WolWidgetState>) -> List<WolWidgetState>): List<WolWidgetState> {
    var result = emptyList<WolWidgetState>()
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
        val before = prefs.toWolMultiState()
        val after = change(before)
        result = after
        if (after == before) prefs else prefs.toMutablePreferences().apply { writeAll(after) }
    }
    return result
}

/** One transaction over a single slot; a slot outside the configuration stays empty (the tap is then refused). */
private suspend fun transactWolMultiSlot(context: Context, glanceId: GlanceId, slot: Int, change: (WolWidgetState) -> WolWidgetState): WolWidgetState {
    var result = WolWidgetState()
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
        val count = (prefs[KEY_COUNT] ?: 0).coerceIn(0, WOL_MULTI_MAX)
        if (slot >= count) return@updateAppWidgetState prefs
        val before = prefs.slot(slot)
        val after = change(before)
        result = after
        if (after == before) prefs else prefs.toMutablePreferences().apply { writeSlot(slot, after) }
    }
    return result
}

/** Breakpoints: the common classes from 2 cells high plus the list heights (WIDGET_LIST_BREAKPOINTS). */
internal val WOL_MULTI_SIZES: Set<DpSize> = WIDGET_LIST_BREAKPOINTS.filter { it.second >= 110 }.map { DpSize(it.first.dp, it.second.dp) }.toSet() +
    DpSize(100.dp, 110.dp)

/** Synthetic slots of the picker and configuration previews. */
internal fun wolMultiPreviewState(): List<WolWidgetState> = listOf(
    WolWidgetState("p1", "0123456789abcdef", "PC", WolWidgetStatus.READY, revision = 1),
    WolWidgetState("p2", "0123456789abcde0", "NAS", WolWidgetStatus.READY, revision = 1),
    WolWidgetState("p3", "0123456789abcde1", "Server", WolWidgetStatus.READY, revision = 1),
)

class WolMultiWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(WOL_MULTI_SIZES)
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(240.dp, 180.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (previewStyle != null) {
            provideContent { WolMultiDrawing(wolMultiPreviewState(), previewStyle, null) }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        val store = WidgetStyleStore(context)
        provideContent {
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            WolMultiDrawing(currentState<Preferences>().toWolMultiState(), style, appWidgetId)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        provideContent { WolMultiDrawing(wolMultiPreviewState(), WidgetStyleConfig(), null) }
    }
}

@Composable
private fun WolMultiDrawing(slots: List<WolWidgetState>, style: WidgetStyleConfig, appWidgetId: Int?) {
    WidgetTheme(style) { WolMultiContent(slots, widgetPalette(style), appWidgetId) }
}

@Composable
private fun WolMultiContent(slots: List<WolWidgetState>, palette: WidgetPalette, appWidgetId: Int?) {
    val context = LocalContext.current
    val now = System.currentTimeMillis()
    val configure = appWidgetId?.let {
        actionStartActivity(Intent(context, WolMultiWidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, it))
    }
    // "+N": the WoL tab (highlighting the first device of the widget), where the whole list is.
    val openList = if (appWidgetId == null) null else slots.firstNotNullOfOrNull { it.deviceKey }?.let {
        actionStartActivity(AppShortcuts.openIntent(context, AppTarget.WolDevice(it)))
    }
    val reconfigure = wolMultiNeedsReconfiguration(slots, now)
    val summary = buildList {
        add(context.getString(R.string.wol_multi_widget_label))
        slots.forEach { s -> val v = wolWidgetView(s, now); add("${v.title ?: context.getString(R.string.wol_widget_choose)}: ${wolStatusText(context, v, s)}") }
        if (reconfigure) add(context.getString(R.string.wol_multi_widget_reconfigure))
    }.joinToString(". ")
    WidgetSurface(palette, if (slots.isEmpty()) configure else null, summary, padding = 8.dp) {
        val size = LocalSize.current
        if (slots.isEmpty()) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                WidgetHeader(R.drawable.ic_widget_power, context.getString(R.string.wol_multi_widget_label), palette,
                    subtitle = context.getString(R.string.wol_multi_widget_unconfigured))
            }
            return@WidgetSurface
        }
        val layout = widgetListLayout(size.height.value, slots.size, rowDp = 50)
        Column(GlanceModifier.fillMaxSize()) {
            if (layout.header) {
                WidgetHeader(R.drawable.ic_widget_power, context.getString(R.string.wol_multi_widget_label), palette,
                    subtitle = context.resources.getQuantityString(R.plurals.wol_multi_widget_count, slots.size, slots.size))
                Spacer(GlanceModifier.height(6.dp))
            }
            slots.take(layout.rows).forEachIndexed { index, state ->
                if (index > 0) Spacer(GlanceModifier.height(2.dp))
                WolMultiRow(index, state, palette, appWidgetId, configure, wide = size.width >= 180.dp, now = now,
                    modifier = GlanceModifier.fillMaxWidth().defaultWeight())
            }
            val left = size.height.value - 16 - layout.rows * 50 - (if (layout.header) 40 else 0)
            if (layout.overflow > 0 && left >= 14) {
                Text(widgetListMore(context, layout.overflow), maxLines = 1,
                    style = widgetText(palette.muted, WidgetType.small, FontWeight.Medium),
                    modifier = GlanceModifier.fillMaxWidth().padding(start = 4.dp).let { m -> openList?.let { m.clickable(it) } ?: m })
            }
        }
    }
}

@Composable
private fun WolMultiRow(slot: Int, state: WolWidgetState, palette: WidgetPalette, appWidgetId: Int?, configure: Action?, wide: Boolean,
                        now: Long, modifier: GlanceModifier) {
    val context = LocalContext.current
    val view = wolWidgetView(state, now)
    val title = view.title ?: context.getString(R.string.wol_widget_choose)
    val status = wolStatusText(context, view, state)
    val tone = wolViewTone(view)
    // Name tap: the WoL tab with this device (never a wake); a deleted device asks for a new configuration.
    val open = when {
        appWidgetId == null -> null
        view.opensDevice -> actionStartActivity(AppShortcuts.openIntent(context, AppTarget.WolDevice(requireNotNull(state.deviceKey))))
        else -> configure
    }
    val wake = if (view.opensDevice && appWidgetId != null)
        actionSendBroadcast(WolMultiWakeReceiver.intent(context, appWidgetId, slot, requireNotNull(view.tap))) else null
    var rowModifier = modifier.background(palette.container).cornerRadius(WIDGET_INNER_RADIUS).padding(start = 8.dp)
    if (open != null) rowModifier = rowModifier.clickable(open)
    Row(rowModifier, verticalAlignment = Alignment.CenterVertically) {
        if (wide) {
            WidgetIconTile(wolDeviceKind(view.title).icon(), palette.accent, palette, 30.dp)
            Spacer(GlanceModifier.width(8.dp))
        }
        Column(GlanceModifier.defaultWeight()) {
            Text(title, style = widgetText(palette.onBackground, WidgetType.body, FontWeight.Bold), maxLines = 1)
            Text(status, style = widgetText(palette.tone(tone), WidgetType.small, if (tone == WidgetTone.NEUTRAL) FontWeight.Normal else FontWeight.Bold),
                maxLines = 1)
        }
        if (view.opensDevice) WidgetIconButton(R.drawable.ic_widget_power, context.getString(R.string.wol_multi_widget_wake, title), wake, palette,
            filled = view.wakeEnabled, size = 36.dp)
        else Spacer(GlanceModifier.width(8.dp))
    }
}

private val wakeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * "Wake" of one slot: explicit broadcast from the widget's own PendingIntent (data URI with widget ID, slot,
 * device key and revision; [wolMultiWakeData]). Not exported, no intent filter. Same sequence as the single widget.
 */
class WolMultiWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val started = SystemClock.elapsedRealtime()
        val (appWidgetId, slot, tap) = parseWolMultiWakeData(intent.dataString) ?: return
        if (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider !=
            ComponentName(context, WolMultiWidgetReceiver::class.java)) return
        val app = context.applicationContext as NetKitApplication
        val pending = goAsync()
        wakeScope.launch {
            try {
                val widget = WolMultiWidget()
                val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
                runWolWidgetWake(
                    tap = tap,
                    reservation = UUID.randomUUID().toString(),
                    store = object : WolWidgetStore {
                        override suspend fun transact(change: (WolWidgetState) -> WolWidgetState) = transactWolMultiSlot(app, glanceId, slot, change)
                        override suspend fun read() = widget.getAppWidgetState<Preferences>(app, glanceId).toWolMultiState().getOrNull(slot) ?: WolWidgetState()
                    },
                    loadDevices = { app.devices.load() },
                    networkInfo = AndroidNetworkInfoProvider(app),
                    sender = AndroidPacketSender(app),
                    nowMillis = System::currentTimeMillis,
                    elapsedMillis = { SystemClock.elapsedRealtime() - started },
                    redraw = { widget.update(app, glanceId) },
                    secureOnPassword = { device -> secureOnPasswordForSend(device, app.wolVault()) },
                )
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                // Unknown widget ID or store failure: nothing was reserved, nothing to report.
            } finally { pending.finish() }
        }
    }

    companion object {
        fun intent(context: Context, appWidgetId: Int, slot: Int, tap: cz.netkit.shared.wol.WolWidgetTap): Intent =
            Intent(context, WolMultiWakeReceiver::class.java).setData(wolMultiWakeData(appWidgetId, slot, tap).toUri())
    }
}

/** Configuration of a multi-device widget (called by [WolMultiWidgetConfigActivity]). */
internal suspend fun configureWolMulti(context: Context, appWidgetId: Int, devices: List<WolDevice>) {
    val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, id) { prefs ->
        prefs.toMutablePreferences().apply { configureWolMultiSlots(devices) }
    }
    WolMultiWidget().update(context, id)
}
