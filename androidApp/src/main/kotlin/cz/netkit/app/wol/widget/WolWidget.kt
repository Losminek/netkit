package cz.netkit.app.wol.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.glance.Button
import androidx.glance.ButtonDefaults
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.LocalContext
import androidx.glance.LocalGlanceId
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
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
import androidx.glance.material3.ColorProviders
import androidx.glance.state.PreferencesGlanceStateDefinition
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import cz.netkit.app.R
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.ui.theme.netKitMaterialColorScheme
import cz.netkit.app.wol.AndroidNetworkInfoProvider
import cz.netkit.app.wol.AndroidPacketSender
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.nav.isValidAppTargetId
import cz.netkit.shared.nav.isWolDeviceKey
import cz.netkit.shared.wol.WOL_WIDGET_TIMEOUT_MS
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolWidgetState
import cz.netkit.shared.wol.WolWidgetStatus
import cz.netkit.shared.wol.WolWidgetView
import cz.netkit.shared.wol.boundWolDevice
import cz.netkit.shared.wol.completeWolWidgetWake
import cz.netkit.shared.wol.reserveWolWidgetWake
import cz.netkit.shared.wol.wolDeviceKey
import cz.netkit.shared.wol.wolWidgetRemaining
import cz.netkit.shared.wol.wolWidgetSendBudget
import cz.netkit.shared.wol.WOL_WIDGET_WRITE_RESERVE_MS
import cz.netkit.shared.wol.sendWolWake
import cz.netkit.shared.wol.syncWolWidgetState
import cz.netkit.shared.wol.wolWidgetRepeatCount
import cz.netkit.shared.wol.wolWidgetStatus
import cz.netkit.shared.wol.wolWidgetView
import cz.netkit.shared.wol.syncWolMultiState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.glance.action.Action
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetPrimaryButton
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.WidgetTone
import cz.netkit.shared.wol.WolDeviceKind
import cz.netkit.shared.wol.wolDeviceKind
import cz.netkit.shared.wol.wolStatusTone
import android.os.SystemClock
import android.content.BroadcastReceiver
import android.content.ComponentName
import androidx.core.net.toUri
import androidx.glance.appwidget.action.actionSendBroadcast
import cz.netkit.shared.wol.parseWolWidgetWakeData
import cz.netkit.shared.wol.wolWidgetWakeData
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import androidx.glance.appwidget.state.getAppWidgetState
import cz.netkit.shared.wol.WolWidgetStore
import cz.netkit.shared.wol.WolWidgetTap
import cz.netkit.shared.wol.configuredWolWidgetState
import cz.netkit.shared.wol.runWolWidgetWake
import cz.netkit.shared.wol.secureOnPasswordForSend
import java.util.Date
import java.util.UUID
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/*
 * WoL home-screen widget (zadání 36 §2.6, Jetpack Glance; předělání zadání 55): device type icon (guessed from the
 * name), device name, the last attempt in its colour and a prominent "Wake" action, in the style of the widget. No MAC on the home screen, no periodic updates (updatePeriodMillis = 0), no wake probe.
 * The widget redraws only after its own action and after the device list changed in the app.
 */

/** Home-screen widget receiver; not exported, the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class WolWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WolWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

private val KEY_DEVICE = stringPreferencesKey("wol_device_id")
private val KEY_NAME = stringPreferencesKey("wol_device_name")
private val KEY_STATUS = stringPreferencesKey("wol_status")
private val KEY_AT = longPreferencesKey("wol_status_at")
private val KEY_DEVICE_KEY = stringPreferencesKey("wol_device_key")
private val KEY_RESERVATION = stringPreferencesKey("wol_send_reservation")
private val KEY_REVISION = longPreferencesKey("wol_revision")
private val KEY_BINDING = stringPreferencesKey("wol_binding_key")

internal fun Preferences.toWolWidgetState() = WolWidgetState(
    deviceId = this[KEY_DEVICE]?.takeIf(::isValidAppTargetId),
    deviceKey = this[KEY_DEVICE_KEY]?.takeIf(::isWolDeviceKey),
    name = this[KEY_NAME],
    status = this[KEY_STATUS]?.let { name -> WolWidgetStatus.entries.firstOrNull { it.name == name } } ?: WolWidgetStatus.UNCONFIGURED,
    atMillis = this[KEY_AT],
    sendToken = this[KEY_RESERVATION],
    revision = this[KEY_REVISION] ?: 0,
    bindingKey = this[KEY_BINDING]?.takeIf(::isWolDeviceKey),
)

internal fun MutablePreferences.write(state: WolWidgetState) {
    fun <T> put(key: Preferences.Key<T>, value: T?) { if (value == null) remove(key) else this[key] = value }
    put(KEY_DEVICE, state.deviceId)
    put(KEY_DEVICE_KEY, state.deviceKey)
    put(KEY_NAME, state.name)
    put(KEY_STATUS, state.status.name)
    put(KEY_AT, state.atMillis)
    put(KEY_RESERVATION, state.sendToken)
    put(KEY_REVISION, state.revision)
    put(KEY_BINDING, state.bindingKey)
}

/**
 * One transaction over this widget's Glance preferences (DataStore `updateData`, serialized per widget):
 * [change] sees the **current** state, the returned state is stored only if it differs.
 */
internal suspend fun transactWolWidget(context: Context, glanceId: GlanceId, change: (WolWidgetState) -> WolWidgetState): WolWidgetState {
    var result = WolWidgetState()
    updateAppWidgetState(context, PreferencesGlanceStateDefinition, glanceId) { prefs ->
        val before = prefs.toWolWidgetState()
        val after = change(before)
        result = after
        if (after == before) prefs else prefs.toMutablePreferences().apply { write(after) }
    }
    return result
}

/**
 * Responsive classes of the WoL widget: one row (2×1; from 180 dp, i.e. the default 3×1, with the device icon; 4×1)
 * and a block with a big button (2×2 and up).
 */
internal val WOL_SIZES = setOf(DpSize(110.dp, 40.dp), DpSize(180.dp, 40.dp), DpSize(250.dp, 40.dp), DpSize(110.dp, 110.dp),
    DpSize(250.dp, 110.dp))

/** Synthetic state of the picker preview and the configuration preview (no real device). */
internal fun wolPreviewState(nowMillis: Long, sent: Boolean = true) = WolWidgetState(deviceId = "preview", deviceKey = "0123456789abcdef",
    name = "PC", status = if (sent) WolWidgetStatus.SENT else WolWidgetStatus.READY, atMillis = if (sent) nowMillis - 60_000 else null, revision = 1)

/**
 * @param previewStyle non-null = a drawing with synthetic data in this style (configuration preview, no actions).
 */
class WolWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Responsive(WOL_SIZES)
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(setOf(DpSize(250.dp, 40.dp), DpSize(110.dp, 110.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        if (previewStyle != null) {
            val state = wolPreviewState(System.currentTimeMillis())
            provideContent { WolDrawing(state, previewStyle, preview = true) }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        val store = WidgetStyleStore(context)
        provideContent {
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            WolDrawing(currentState<Preferences>().toWolWidgetState(), style, preview = false)
        }
    }

    /** Generated preview for the widget picker (API 35+). */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        // "Ready" rather than a send time: the picker keeps this drawing for a long time.
        val state = wolPreviewState(System.currentTimeMillis(), sent = false)
        provideContent { WolDrawing(state, WidgetStyleConfig(), preview = true) }
    }
}

@Composable
private fun WolDrawing(state: WolWidgetState, style: WidgetStyleConfig, preview: Boolean) {
    WidgetTheme(style) {
        WolWidgetContent(wolWidgetView(state, System.currentTimeMillis()), state, widgetPalette(style), preview)
    }
}

internal fun WolDeviceKind.icon(): Int = when (this) {
    WolDeviceKind.DESKTOP -> R.drawable.ic_widget_desktop
    WolDeviceKind.LAPTOP -> R.drawable.ic_widget_laptop
    WolDeviceKind.SERVER -> R.drawable.ic_widget_server
    WolDeviceKind.NAS -> R.drawable.ic_widget_nas
    WolDeviceKind.TV -> R.drawable.ic_widget_tv
    WolDeviceKind.CONSOLE -> R.drawable.ic_widget_console
    WolDeviceKind.OTHER -> R.drawable.ic_widget_device
}

@Composable
private fun WolWidgetContent(view: WolWidgetView, state: WolWidgetState, palette: WidgetPalette, preview: Boolean) {
    val context = LocalContext.current
    val glanceId = LocalGlanceId.current
    val title = view.title ?: context.getString(R.string.wol_widget_choose)
    val status = wolStatusText(context, view, state)
    val tone = wolViewTone(view)
    val appWidgetId = if (preview) null else try { GlanceAppWidgetManager(context).getAppWidgetId(glanceId) } catch (_: IllegalArgumentException) { null }
    // Title tap: the WoL tab with this device (never a wake), otherwise the configuration to pick one.
    val openTitle = when {
        appWidgetId == null -> null
        view.opensDevice -> actionStartActivity(AppShortcuts.openIntent(context, AppTarget.WolDevice(requireNotNull(state.deviceKey))))
        else -> actionStartActivity(Intent(context, WolWidgetConfigActivity::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
    }
    // No button without a device to wake (unconfigured, deleted): the title then opens the configuration.
    // Always clickable: the receiver decides atomically. The explicit broadcast carries widget ID, device key and
    // revision in its data URI, so each drawing has its own PendingIntent and a stale drawing or a second tap is refused.
    // A running send only gets the muted colours.
    val wake = if (view.opensDevice && appWidgetId != null)
        actionSendBroadcast(WolWidgetWakeReceiver.intent(context, appWidgetId, requireNotNull(view.tap))) else null
    val showWake = view.opensDevice
    val icon = wolDeviceKind(view.title).icon()
    val summary = listOf(context.getString(R.string.wol_widget_label), title, status).joinToString(". ")
    WidgetSurface(palette, openTitle, summary, padding = 10.dp) {
        val size = LocalSize.current
        val wakeLabel = context.getString(R.string.wol_widget_wake)
        val statusStyle = widgetText(palette.tone(tone), WidgetType.label, if (tone == WidgetTone.NEUTRAL) FontWeight.Normal else FontWeight.Bold)
        if (size.height < 100.dp) {
            // Keep the entire width beside the button available for the status and its timestamp.
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (size.width >= 180.dp) {
                            WidgetIconTile(icon, palette.accent, palette, 20.dp)
                            Spacer(GlanceModifier.width(6.dp))
                        }
                        Text(title, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    }
                    Text(status, style = statusStyle, maxLines = 2)
                }
                if (showWake) {
                    Spacer(GlanceModifier.width(8.dp))
                    WakeButton(wake, wakeLabel, palette, view.wakeEnabled, round = true)
                }
            }
        } else {
            // 2×2 and up: icon with the name, the last attempt across the full width, a wide wake button.
            Column(GlanceModifier.fillMaxSize()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    WidgetIconTile(icon, palette.accent, palette, 40.dp)
                    Spacer(GlanceModifier.width(10.dp))
                    Text(title, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 2,
                        modifier = GlanceModifier.defaultWeight())
                }
                Spacer(GlanceModifier.height(6.dp))
                Text(status, style = statusStyle, maxLines = 2)
                Spacer(GlanceModifier.defaultWeight())
                if (showWake) WakeButton(wake, wakeLabel, palette, view.wakeEnabled, round = false)
            }
        }
    }
}

/** Text of the last attempt (shared with the multi-device widget). */
internal fun wolStatusText(context: Context, view: WolWidgetView, state: WolWidgetState): String = when (view.status) {
    WolWidgetStatus.UNCONFIGURED -> context.getString(R.string.wol_widget_unconfigured)
    WolWidgetStatus.READY -> context.getString(R.string.wol_widget_ready)
    WolWidgetStatus.SENDING -> context.getString(R.string.wol_widget_sending)
    WolWidgetStatus.NO_VPN -> context.getString(R.string.wol_no_vpn)
    WolWidgetStatus.NO_VPN_ROUTE -> context.getString(R.string.wol_no_vpn_route)
    WolWidgetStatus.NETWORK_LOST -> context.getString(R.string.send_network_lost)
    WolWidgetStatus.SENT, WolWidgetStatus.SENT_VPN -> if (view.showTime) context.getString(
        if (view.status == WolWidgetStatus.SENT_VPN) R.string.wol_widget_sent_vpn_at else R.string.wol_widget_sent_at,
        DateFormat.getTimeFormat(context).format(Date(requireNotNull(state.atMillis)))) else context.getString(R.string.wol_widget_ready)
    WolWidgetStatus.NO_WIFI -> context.getString(R.string.wol_widget_no_wifi)
    WolWidgetStatus.NO_BROADCAST -> context.getString(R.string.wol_widget_no_broadcast)
    WolWidgetStatus.FAILED -> context.getString(R.string.wol_widget_failed)
    WolWidgetStatus.DELETED -> context.getString(R.string.wol_widget_deleted)
    WolWidgetStatus.SECURE_ON_UNAVAILABLE -> context.getString(R.string.wol_widget_secureon_unavailable)
}

internal fun wolViewTone(view: WolWidgetView): WidgetTone =
    if ((view.status == WolWidgetStatus.SENT || view.status == WolWidgetStatus.SENT_VPN) && !view.showTime) WidgetTone.NEUTRAL else wolStatusTone(view.status)

@Composable
private fun WakeButton(action: Action?, label: String, palette: WidgetPalette, enabled: Boolean, round: Boolean) {
    if (round) WidgetIconButton(R.drawable.ic_widget_power, label, action, palette, filled = enabled)
    else WidgetPrimaryButton(label, R.drawable.ic_widget_power, action, palette, enabled, GlanceModifier.fillMaxWidth())
}

private val wakeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * "Wake" tap (revize kolo 3): an explicit broadcast from the widget's own PendingIntent to this
 * non-exported receiver. The data URI ([wolWidgetWakeData]) carries widget ID, device key and revision;
 * the sequence, deadline and reservation rules live in the common [runWolWidgetWake], within the
 * receiver's ~10 s budget (goAsync). No wake probe here.
 */
class WolWidgetWakeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val started = SystemClock.elapsedRealtime()
        val (appWidgetId, tap) = parseWolWidgetWakeData(intent.dataString) ?: return
        // Only a placed widget of this app's provider.
        if (AppWidgetManager.getInstance(context).getAppWidgetInfo(appWidgetId)?.provider !=
            ComponentName(context, WolWidgetReceiver::class.java)) return
        val app = context.applicationContext as NetKitApplication
        val pending = goAsync()
        wakeScope.launch {
            try {
                val widget = WolWidget()
                val glanceId = GlanceAppWidgetManager(app).getGlanceIdBy(appWidgetId)
                runWolWidgetWake(
                    tap = tap,
                    reservation = UUID.randomUUID().toString(),
                    store = object : WolWidgetStore {
                        override suspend fun transact(change: (WolWidgetState) -> WolWidgetState) = transactWolWidget(app, glanceId, change)
                        override suspend fun read() = widget.getAppWidgetState<Preferences>(app, glanceId).toWolWidgetState()
                    },
                    loadDevices = { app.devices.load() },
                    networkInfo = AndroidNetworkInfoProvider(app),
                    sender = AndroidPacketSender(app),
                    nowMillis = System::currentTimeMillis,
                    elapsedMillis = { SystemClock.elapsedRealtime() - started },
                    redraw = { widget.update(app, glanceId) },
                    // SecureOn (zadání 39): same encrypted store and fail-closed rule as the app.
                    // Fail-closed by the device's persistent secureOnRequired flag (revize 39/4).
                    secureOnPassword = { device -> secureOnPasswordForSend(device, app.wolVault()) },
                )
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                // Unknown widget ID or store failure: nothing was reserved, nothing to report.
            } finally { pending.finish() }
        }
    }

    companion object {
        /** The explicit broadcast of one drawing; also used by the instrumentation to hold an old drawing. */
        fun intent(context: Context, appWidgetId: Int, tap: WolWidgetTap): Intent =
            Intent(context, WolWidgetWakeReceiver::class.java).setData(wolWidgetWakeData(appWidgetId, tap).toUri())
    }
}

/** Keeps every placed WoL widget in step with a successfully loaded device list (rename, deletion). */
object WolWidgets {
    suspend fun sync(context: Context, devices: List<WolDevice>) {
        val widget = WolWidget()
        val ids = try { GlanceAppWidgetManager(context).getGlanceIds(WolWidget::class.java) } catch (_: IllegalStateException) { return }
        for (id in ids) {
            var changed = false
            // Derived from the current state inside the transaction, so a running send is merged, not overwritten.
            transactWolWidget(context, id) { current -> syncWolWidgetState(current, devices).also { changed = it != current } }
            if (changed) widget.update(context, id)
        }
        syncMulti(context, devices)
    }

    /** Same for every "WoL – více zařízení" widget, slot by slot (zadání 55 S4). */
    internal suspend fun syncMulti(context: Context, devices: List<WolDevice>) {
        val widget = WolMultiWidget()
        val ids = try { GlanceAppWidgetManager(context).getGlanceIds(WolMultiWidget::class.java) } catch (_: IllegalStateException) { return }
        for (id in ids) {
            var changed = false
            transactWolMulti(context, id) { current -> syncWolMultiState(current, devices).also { changed = it != current } }
            if (changed) widget.update(context, id)
        }
    }

    /** Called by the configuration activity after the user picked [device]. */
    suspend fun configure(context: Context, appWidgetId: Int, device: WolDevice) {
        val id = GlanceAppWidgetManager(context).getGlanceIdBy(appWidgetId)
        // Replaces the binding, drops any running reservation and bumps the revision: an old send cannot
        // bind back and a Wake drawn for the previous device is refused.
        transactWolWidget(context, id) { current -> configuredWolWidgetState(device, current) }
        WolWidget().update(context, id)
    }
}
