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
 * WoL home-screen widget (zadání 36 §2.6, Jetpack Glance): device name, "Wake" button and the last
 * result. No MAC on the home screen, no periodic updates (updatePeriodMillis = 0), no wake probe.
 * The widget redraws only after its own action and after the device list changed in the app.
 */

/** Home-screen widget receiver; not exported, the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class WolWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = WolWidget()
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

class WolWidget : GlanceAppWidget() {
    override val stateDefinition = PreferencesGlanceStateDefinition
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val colors = ColorProviders(light = netKitMaterialColorScheme(false), dark = netKitMaterialColorScheme(true))
        provideContent {
            GlanceTheme(colors = colors) {
                WolWidgetContent(wolWidgetView(currentState<Preferences>().toWolWidgetState(), System.currentTimeMillis()),
                    currentState<Preferences>().toWolWidgetState())
            }
        }
    }
}

@Composable
private fun WolWidgetContent(view: WolWidgetView, state: WolWidgetState) {
    val context = LocalContext.current
    val glanceId = LocalGlanceId.current
    val title = view.title ?: context.getString(R.string.wol_widget_choose)
    val status = when (view.status) {
        WolWidgetStatus.UNCONFIGURED -> context.getString(R.string.wol_widget_unconfigured)
        WolWidgetStatus.READY -> context.getString(R.string.wol_widget_ready)
        WolWidgetStatus.SENDING -> context.getString(R.string.wol_widget_sending)
        WolWidgetStatus.SENT -> if (view.showTime) context.getString(R.string.wol_widget_sent_at,
            DateFormat.getTimeFormat(context).format(Date(requireNotNull(state.atMillis)))) else context.getString(R.string.wol_widget_ready)
        WolWidgetStatus.NO_WIFI -> context.getString(R.string.wol_widget_no_wifi)
        WolWidgetStatus.NO_BROADCAST -> context.getString(R.string.wol_widget_no_broadcast)
        WolWidgetStatus.FAILED -> context.getString(R.string.wol_widget_failed)
        WolWidgetStatus.DELETED -> context.getString(R.string.wol_widget_deleted)
        WolWidgetStatus.SECURE_ON_UNAVAILABLE -> context.getString(R.string.wol_widget_secureon_unavailable)
    }
    // Title tap: the WoL tab with this device (never a wake), otherwise the configuration to pick one.
    val openTitle = if (view.opensDevice) actionStartActivity(AppShortcuts.openIntent(context, AppTarget.WolDevice(requireNotNull(state.deviceKey))))
        else actionStartActivity(Intent(context, WolWidgetConfigActivity::class.java)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, GlanceAppWidgetManager(context).getAppWidgetId(glanceId)))
    val colors = GlanceTheme.colors
    // No button without a device to wake (unconfigured, deleted): the title then opens the configuration.
    val showWake = view.opensDevice
    val wakeButton = @Composable { modifier: GlanceModifier ->
        // Always clickable: the receiver decides atomically. The explicit broadcast carries widget ID,
        // device key and revision in its data URI, so each drawing has its own PendingIntent (Glance
        // creates them with FLAG_UPDATE_CURRENT) and a stale drawing or a second tap is refused.
        // A running send only gets the muted colours.
        val tap = requireNotNull(view.tap)
        val wake = WolWidgetWakeReceiver.intent(context, GlanceAppWidgetManager(context).getAppWidgetId(glanceId), tap)
        Button(context.getString(R.string.wol_widget_wake), modifier = modifier,
            onClick = actionSendBroadcast(wake),
            maxLines = 1,
            colors = if (view.wakeEnabled) ButtonDefaults.buttonColors(backgroundColor = colors.primary, contentColor = colors.onPrimary)
                else ButtonDefaults.buttonColors(backgroundColor = colors.surfaceVariant, contentColor = colors.onSurfaceVariant))
    }
    val texts = @Composable { modifier: GlanceModifier ->
        Column(modifier.clickable(openTitle)) {
            Text(title, style = TextStyle(color = colors.onSurface, fontSize = 15.sp, fontWeight = FontWeight.Bold), maxLines = 1)
            Text(status, style = TextStyle(color = if (view.error) colors.error else colors.onSurfaceVariant, fontSize = 12.sp), maxLines = 2)
        }
    }
    val box = GlanceModifier.fillMaxSize().appWidgetBackground().background(colors.surface).cornerRadius(16.dp).padding(12.dp)
    // One cell high: name and status beside the button; taller: the button below.
    if (LocalSize.current.height < 100.dp) {
        Row(box, verticalAlignment = Alignment.CenterVertically) {
            texts(GlanceModifier.defaultWeight())
            if (showWake) {
                Spacer(GlanceModifier.width(8.dp))
                wakeButton(GlanceModifier)
            }
        }
    } else {
        Column(box, verticalAlignment = Alignment.Top) {
            texts(GlanceModifier.fillMaxWidth().defaultWeight())
            if (showWake) {
                Spacer(GlanceModifier.height(8.dp))
                wakeButton(GlanceModifier.fillMaxWidth())
            }
        }
    }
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
