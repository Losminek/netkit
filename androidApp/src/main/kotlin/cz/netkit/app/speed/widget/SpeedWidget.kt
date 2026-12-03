package cz.netkit.app.speed.widget

import cz.netkit.app.widget.widgetStamp
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import cz.netkit.app.R
import cz.netkit.app.backup.ConfigFile
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.net.netKindLabel
import cz.netkit.app.speed.SpeedStore
import cz.netkit.app.speed.mbpsText
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetLine
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetPrimaryButton
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetTile
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.WidgetValue
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.widget.SpeedAutostartTokens
import cz.netkit.shared.widget.SpeedWidgetView
import cz.netkit.shared.widget.WIDGET_SIZE_BREAKPOINTS
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.speedWidgetView
import cz.netkit.shared.widget.widgetSizeClass
import java.security.SecureRandom
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

/*
 * Speed widget (zadání 55 S4): the last result of the local speed-test history (↓/↑/ping, server, network kind, age)
 * and "Spustit test". The body opens Přehled → Rychlost; the button starts [SpeedWidgetLaunchActivity] (not exported),
 * which hands MainActivity a one-time token so the test starts there through the normal path (NDT7 notice, data
 * confirmation on a metered network). No SSID, no network traffic of its own, no periodic updates.
 */

class SpeedWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = SpeedWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

internal val SPEED_WIDGET_SIZES: Set<DpSize> = WIDGET_SIZE_BREAKPOINTS.values.map { DpSize(it.first.dp, it.second.dp) }.toSet()

internal fun speedPreviewRecords(nowMs: Long): List<SpeedRecord> = listOf(
    SpeedRecord(nowMs - 2 * 3_600_000, SpeedEngine.LIBRESPEED, "Example server", downloadMbps = 412.0, uploadMbps = 98.4, idleLatencyMs = 11.0,
        networkKind = NetKind.WIFI),
    SpeedRecord(nowMs - 26 * 3_600_000, SpeedEngine.NDT7, "M-Lab", downloadMbps = 388.0, uploadMbps = 91.0, idleLatencyMs = 13.0,
        networkKind = NetKind.WIFI),
    SpeedRecord(nowMs - 3 * 86_400_000L, SpeedEngine.LIBRESPEED, "Example server", downloadMbps = 74.5, uploadMbps = 21.0, idleLatencyMs = 34.0,
        networkKind = NetKind.CELLULAR),
    SpeedRecord(nowMs - 5 * 86_400_000L, SpeedEngine.LIBRESPEED, "Example server", downloadMbps = 405.0, uploadMbps = 97.2, idleLatencyMs = 12.0,
        networkKind = NetKind.WIFI),
)

class SpeedWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val sizeMode: SizeMode = SizeMode.Responsive(SPEED_WIDGET_SIZES)
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode =
        SizeMode.Responsive(setOf(DpSize(100.dp, 40.dp), DpSize(240.dp, 130.dp)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val now = System.currentTimeMillis()
        if (previewStyle != null) {
            provideContent { SpeedDrawing(speedPreviewRecords(now), previewStyle, null) }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        val file = ConfigFile.SPEED.resolve(context)
        val initial = readSpeedRecords(file)
        val store = WidgetStyleStore(context)
        provideContent {
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            // A running Glance session does not call provideGlance again on updateAll() (revize S4): new or deleted
            // results arrive through the data version and are read again here.
            val dataVersion by SpeedWidgets.version.collectAsState()
            var records by remember { mutableStateOf(initial) }
            LaunchedEffect(dataVersion) { records = readSpeedRecords(file) }
            SpeedDrawing(records, style, appWidgetId)
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val now = System.currentTimeMillis()
        provideContent { SpeedDrawing(speedPreviewRecords(now), WidgetStyleConfig(), null) }
    }
}

@Composable
private fun SpeedDrawing(records: List<SpeedRecord>, style: WidgetStyleConfig, appWidgetId: Int?) {
    WidgetTheme(style) {
        val size = LocalSize.current
        val sizeClass = widgetSizeClass(size.width.value, size.height.value)
        SpeedContent(speedWidgetView(records, sizeClass), sizeClass, widgetPalette(style), appWidgetId)
    }
}

/** Read only; the app writes the file atomically (temp + move), so a parallel read sees old or new data. */
private suspend fun readSpeedRecords(file: java.io.File): List<SpeedRecord> =
    try { SpeedStore(file).read().data.records } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }

private fun ms(value: Double?): String? = value?.takeIf { it.isFinite() }?.roundToInt()?.toString()

@Composable
private fun SpeedContent(view: SpeedWidgetView, size: WidgetSizeClass, palette: WidgetPalette, appWidgetId: Int?) {
    val context = LocalContext.current
    val dash = context.getString(R.string.speed_no_value)
    val unit = context.getString(R.string.speed_widget_unit)
    val last = view.last
    val down = last?.downloadMbps?.let(::mbpsText) ?: dash
    val up = last?.uploadMbps?.let(::mbpsText) ?: dash
    val ping = ms(last?.idleLatencyMs)
    val age = view.measuredAtMs?.let { widgetStamp(context, it) }
    val network = view.network?.let { context.getString(netKindLabel(it)) }
    val meta = listOfNotNull(network, age, last?.serverName?.take(40)).joinToString(" · ")
    val open = actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Speed))
    val start: Action? = appWidgetId?.let { actionStartActivity(SpeedWidgetLaunchActivity.intent(context, it)) }
    val startLabel = context.getString(R.string.speed_widget_start)
    val title = context.getString(R.string.speed_widget_label)
    val summary = if (last == null) "$title. ${context.getString(R.string.speed_widget_empty)}"
        else listOfNotNull(title, context.getString(R.string.speed_widget_summary, down, up, ping ?: dash), meta,
            context.getString(R.string.speed_widget_partial).takeIf { view.partial }).joinToString(". ")
    WidgetSurface(palette, open, summary, padding = if (size == WidgetSizeClass.SMALL) 8.dp else 12.dp) {
        if (last == null) {
            Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (size == WidgetSizeClass.SMALL || size == WidgetSizeClass.WIDE) {
                    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(GlanceModifier.defaultWeight()) {
                            Text(title, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                            Text(context.getString(R.string.speed_widget_empty), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                        }
                        WidgetIconButton(R.drawable.ic_widget_play, startLabel, start, palette, filled = true, size = 40.dp)
                    }
                } else {
                    WidgetHeader(R.drawable.ic_widget_speed, title, palette, subtitle = context.getString(R.string.speed_widget_empty))
                    Spacer(GlanceModifier.defaultWeight())
                    WidgetPrimaryButton(startLabel, R.drawable.ic_widget_play, start, palette, modifier = GlanceModifier.fillMaxWidth())
                }
            }
            return@WidgetSurface
        }
        val downColor = palette.accent
        when (size) {
            WidgetSizeClass.SMALL -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    // No unit after the main value (it would cut the number at 2×1); the age is in the TalkBack summary.
                    WidgetValue("↓$down", null, downColor, palette, WidgetType.value)
                    Text("↑$up $unit", style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                }
                WidgetIconButton(R.drawable.ic_widget_play, startLabel, start, palette, filled = true, size = 36.dp)
            }
            WidgetSizeClass.WIDE -> Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                WidgetIconTile(R.drawable.ic_widget_speed, palette.accent, palette, 36.dp)
                Spacer(GlanceModifier.width(10.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        WidgetValue("↓$down", null, downColor, palette, WidgetType.value)
                        Spacer(GlanceModifier.width(8.dp))
                        WidgetValue("↑$up", unit, palette.onBackground, palette, WidgetType.title)
                        ping?.let {
                            Spacer(GlanceModifier.width(8.dp))
                            Text(context.getString(R.string.speed_widget_ping, it), style = widgetText(palette.muted, WidgetType.label), maxLines = 1)
                        }
                    }
                    Text(meta, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                }
                WidgetIconButton(R.drawable.ic_widget_play, startLabel, start, palette, filled = true, size = 40.dp)
            }
            WidgetSizeClass.SQUARE -> Column(GlanceModifier.fillMaxSize()) {
                // One-line title instead of the header: a 2×2 cell must fit the value, the ↑/ping line and the button.
                // Date and time of the measurement only (with the title it was cut at 2×2); the title is in the TalkBack summary.
                Text(age ?: title, style = widgetText(palette.muted, WidgetType.small, FontWeight.Bold), maxLines = 1)
                WidgetValue("↓$down", unit, downColor, palette, WidgetType.value)
                Text("↑$up${ping?.let { " · " + context.getString(R.string.speed_widget_ping, it) }.orEmpty()}",
                    style = widgetText(palette.onBackground, WidgetType.label, FontWeight.Medium), maxLines = 1)
                Spacer(GlanceModifier.defaultWeight())
                WidgetPrimaryButton(startLabel, R.drawable.ic_widget_play, start, palette, modifier = GlanceModifier.fillMaxWidth())
            }
            else -> Column(GlanceModifier.fillMaxSize()) {
                WidgetHeader(R.drawable.ic_widget_speed, title, palette, subtitle = meta) {
                    WidgetIconButton(R.drawable.ic_widget_play, startLabel, start, palette, filled = true, size = 40.dp)
                }
                Spacer(GlanceModifier.height(6.dp))
                Row(GlanceModifier.fillMaxWidth()) {
                    WidgetTile(R.drawable.ic_widget_link, context.getString(R.string.speed_widget_down), "$down $unit", palette, valueColor = downColor)
                    Spacer(GlanceModifier.width(6.dp))
                    WidgetTile(R.drawable.ic_widget_link, context.getString(R.string.speed_widget_up), "$up $unit", palette)
                    Spacer(GlanceModifier.width(6.dp))
                    WidgetTile(R.drawable.ic_widget_speed, context.getString(R.string.speed_widget_ping_label), ping?.let { "$it ms" } ?: dash, palette)
                }
                if (view.partial) WidgetLine(null, null, context.getString(R.string.speed_widget_partial), palette, valueColor = palette.muted)
                if (size == WidgetSizeClass.TALL && view.history.isNotEmpty()) {
                    Spacer(GlanceModifier.height(6.dp))
                    Text(context.getString(R.string.speed_widget_history), style = widgetText(palette.muted, WidgetType.small, FontWeight.Bold), maxLines = 1)
                    // The rows share the rest of the height (no empty bottom half at 4×3).
                    view.history.forEach { record ->
                        val line = "↓${record.downloadMbps?.let(::mbpsText) ?: dash}  ↑${record.uploadMbps?.let(::mbpsText) ?: dash}" +
                            (ms(record.idleLatencyMs)?.let { "  ${it} ms" } ?: "")
                        Box(GlanceModifier.fillMaxWidth().defaultWeight(), contentAlignment = Alignment.CenterStart) {
                            WidgetLine(null, widgetStamp(context, record.timestampMs), line, palette)
                        }
                    }
                } else Spacer(GlanceModifier.defaultWeight())
            }
        }
    }
}

/** Process-wide one-time tokens of "Spustit test" (zadání 55 S4); used on the main thread only. */
object SpeedAutostart {
    const val EXTRA = "cz.netkit.app.extra.SPEED_AUTOSTART"
    private val tokens = SpeedAutostartTokens()
    private val random = SecureRandom()

    fun issue(nowMs: Long): String {
        val bytes = ByteArray(24).also(random::nextBytes)
        return tokens.issue(bytes.joinToString("") { "%02x".format(it) }, nowMs)
    }

    fun consume(token: String?, nowMs: Long): Boolean = token != null && tokens.consume(token, nowMs)
}

private const val LAUNCH_SCHEME = "netkit-speed-widget"

/**
 * "Spustit test" of the Speed widget: started directly by the widget's own PendingIntent (no trampoline through a
 * receiver). Not exported, no filter, no UI: it checks the widget ID belongs to [SpeedWidgetReceiver], issues a
 * one-time token and opens MainActivity on Rychlost with it; MainActivity starts the test only with a valid token.
 */
class SpeedWidgetLaunchActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.dataString
        val appWidgetId = data?.takeIf { it.startsWith("$LAUNCH_SCHEME://start/") }?.substringAfterLast('/')
            ?.takeIf { it.length in 1..10 && it.all(Char::isDigit) }?.toIntOrNull()
        val ours = appWidgetId != null && AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider ==
            ComponentName(this, SpeedWidgetReceiver::class.java)
        if (ours && savedInstanceState == null) {
            val oneTime = SpeedAutostart.issue(System.currentTimeMillis())
            startActivity(AppShortcuts.openIntent(this, AppTarget.Speed).putExtra(SpeedAutostart.EXTRA, oneTime)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
        }
        finish()
    }

    companion object {
        fun intent(context: Context, appWidgetId: Int): Intent = Intent(context, SpeedWidgetLaunchActivity::class.java)
            .setData("$LAUNCH_SCHEME://start/$appWidgetId".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
    }
}

/** Redraws placed Speed widgets after the history changed (new result, cleared history). */
object SpeedWidgets {
    /** Bumped on every history change; running sessions read the history again (revize S4). */
    internal val version = MutableStateFlow(0L)

    suspend fun refresh(context: Context) {
        version.update { it + 1 }
        try { SpeedWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
}
