package cz.netkit.app.netstatus

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.icu.text.DateFormat
import android.os.Bundle
import android.os.SystemClock
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LocalAppWidgetOptions
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.layout.Alignment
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
import cz.netkit.app.nav.AppShortcuts
import cz.netkit.app.widget.QualityChip
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetLine
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetTile
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.WidgetValue
import cz.netkit.app.widget.applyMutedTextColor
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.cellular.CellSignalMetric
import cz.netkit.shared.cellular.cellPrimaryMetric
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.netstatus.NetStatusCell
import cz.netkit.shared.netstatus.NetStatusData
import cz.netkit.shared.netstatus.NetStatusGateway
import cz.netkit.shared.netstatus.NetStatusHint
import cz.netkit.shared.netstatus.NetStatusLabel
import cz.netkit.shared.netstatus.NetStatusPrivacy
import cz.netkit.shared.netstatus.NetStatusRadioSource
import cz.netkit.shared.netstatus.NetStatusRow
import cz.netkit.shared.netstatus.NetStatusSettings
import cz.netkit.shared.netstatus.NetStatusSpeed
import cz.netkit.shared.netstatus.NetStatusState
import cz.netkit.shared.netstatus.NetStatusView
import cz.netkit.shared.netstatus.NetStatusWidth
import cz.netkit.shared.netstatus.netStatusRadio
import cz.netkit.shared.netstatus.netStatusRows
import cz.netkit.shared.netstatus.netStatusView
import cz.netkit.shared.overview.cellRatLabel
import cz.netkit.shared.widget.WIDGET_SIZE_BREAKPOINTS
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.widgetSizeClass
import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.WifiBand
import java.util.Date
import kotlin.math.abs
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Network status widget (zadání 37, předělání zadání 55 / D33 §5). The last foreground measurement with an honest
 * age, now in five responsive layouts (2×1, 4×1, 2×2, 4×2, 4×3) and four styles. Wi-Fi: SSID (option),
 * RSSI with a quality colour and word, band/channel/width, link ↓/↑, gateway RTT, public IP + provider (option),
 * last speed test; without Wi-Fi the data SIM (operator, standard, RSRP). No periodic updates
 * (updatePeriodMillis = 0, no WorkManager). The refresh icon starts a transparent activity
 * ([NetStatusRefreshActivity]); a tap on the body opens Přehled (whitelisted target `signal`).
 * The signal age is a RemoteViews Chronometer, so it keeps counting on the home screen without any redraw.
 */

/** Home-screen widget receiver; not exported, the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class NetStatusWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = NetStatusWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

/** Minimum size of each layout class (Glance picks the largest that fits the placed widget). */
internal val NET_STATUS_SIZES: Map<WidgetSizeClass, DpSize> =
    WIDGET_SIZE_BREAKPOINTS.mapValues { (_, wh) -> DpSize(wh.first.dp, wh.second.dp) }
internal val NET_STATUS_SMALL = NET_STATUS_SIZES.getValue(WidgetSizeClass.SMALL)
internal val NET_STATUS_MEDIUM = NET_STATUS_SIZES.getValue(WidgetSizeClass.LARGE)

internal fun netStatusSize(size: DpSize): WidgetSizeClass = widgetSizeClass(size.width.value, size.height.value)

/** Host category from the widget options: Android 15+ may host the widget on the lock screen (keyguard). */
internal fun isLockscreenHost(options: Bundle?): Boolean =
    options?.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) == AppWidgetProviderInfo.WIDGET_CATEGORY_KEYGUARD

/** Synthetic content of the picker previews and the configuration preview (documentation addresses only). */
internal fun netStatusPreviewData(nowMs: Long): NetStatusData = NetStatusData(
    settings = NetStatusSettings(showSsid = true, showPublicIp = true),
    radio = netStatusRadio(nowMs - 65_000, 5180, -54, 866, 780, NetStatusRadioSource.FOREGROUND),
    width = NetStatusWidth(nowMs - 65_000, 5180, 80),
    gateway = NetStatusGateway(nowMs - 65_000, 2.4),
    speed = NetStatusSpeed(nowMs - 2 * 3_600_000, 412.0, 98.0, 11.0),
    ssid = NetStatusLabel(nowMs - 65_000, "NetKit-5G"),
    publicIp = NetStatusLabel(nowMs - 65_000, "203.0.113.7", "EXAMPLE-AS"),
    cell = NetStatusCell(nowMs - 65_000, "Operator", "LTE", -92, -11, 12),
)

/**
 * @param previewStyle non-null = a drawing with synthetic data in this style (configuration preview); the placed
 * widget reads its own style from [WidgetStyleStore].
 */
class NetStatusWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val sizeMode: SizeMode = SizeMode.Responsive(NET_STATUS_SIZES.values.toSet())
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(setOf(NET_STATUS_SMALL, NET_STATUS_MEDIUM))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NetKitApplication
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        if (previewStyle != null) {
            val now = System.currentTimeMillis()
            provideContent { CompositionLocalProvider(LocalStaticAge provides true) { NetStatusDrawing(netStatusPreviewData(now), previewStyle, null, null, now) } }
            return
        }
        // Every widget update checks the privacy rules first (option off or location revoked = SSID deleted).
        val initial = try { app.netStatus.enforcePrivacy() } catch (e: CancellationException) { throw e } catch (_: Exception) { NetStatusData() }
        val store = WidgetStyleStore(context)
        val privacy = withContext(Dispatchers.IO) { netStatusPrivacy(context) }
        provideContent {
            val data by app.netStatus.data.collectAsState()
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            NetStatusDrawing(data ?: initial, style, appWidgetId, privacy, System.currentTimeMillis())
        }
    }

    /** Generated preview for the widget picker (API 35+, [cz.netkit.app.widget.WidgetPreviews]). */
    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val now = System.currentTimeMillis()
        // The picker keeps this drawing for a long time: a static age instead of a running Chronometer.
        provideContent { CompositionLocalProvider(LocalStaticAge provides true) { NetStatusDrawing(netStatusPreviewData(now), WidgetStyleConfig(), null, null, now) } }
    }

    override fun onCompositionError(context: Context, glanceId: GlanceId, appWidgetId: Int, throwable: Throwable) {
        // Glance draws [errorUiLayout]; nothing secret in the throwable, but no log either (release has no logging).
        super.onCompositionError(context, glanceId, appWidgetId, throwable)
    }
}

@Composable
private fun NetStatusDrawing(data: NetStatusData, style: WidgetStyleConfig, appWidgetId: Int?, privacy: NetStatusPrivacy?, nowMs: Long) {
    WidgetTheme(style) {
        val size = netStatusSize(LocalSize.current)
        val view = netStatusView(data, nowMs, size, lockscreen = isLockscreenHost(LocalAppWidgetOptions.current), privacy = privacy)
        NetStatusContent(view, widgetPalette(style), nowMs, SystemClock.elapsedRealtime(), appWidgetId)
    }
}

/**
 * One drawing. [nowMs]/[elapsedNowMs] are the wall and monotonic clocks of this drawing (for the live age);
 * [appWidgetId] `null` = preview/test without a refresh action.
 */
@Composable
internal fun NetStatusContent(view: NetStatusView, palette: WidgetPalette, nowMs: Long, elapsedNowMs: Long, appWidgetId: Int?) {
    val context = LocalContext.current
    val text = NetStatusTexts(context)
    val open = actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Signal))
    val refresh = appWidgetId?.let { actionStartActivity(NetStatusRefreshActivity.intent(context, it)) }
    WidgetSurface(palette, open, text.summary(view), padding = when (view.size) { WidgetSizeClass.SMALL -> 8.dp; WidgetSizeClass.LARGE -> 10.dp; else -> 12.dp }) {
        when {
            view.state != NetStatusState.FRESH -> NoMeasurement(view, palette, text, refresh)
            view.size == WidgetSizeClass.SMALL -> Small(view, palette, text, nowMs, elapsedNowMs)
            view.size == WidgetSizeClass.WIDE -> Wide(view, palette, text, nowMs, elapsedNowMs, refresh)
            view.size == WidgetSizeClass.SQUARE -> Square(view, palette, text, nowMs, elapsedNowMs, refresh)
            else -> Large(view, palette, text, nowMs, elapsedNowMs, refresh)
        }
    }
}

@Composable
private fun RefreshButton(action: Action?, palette: WidgetPalette, size: androidx.compose.ui.unit.Dp = 44.dp) {
    action ?: return
    WidgetIconButton(R.drawable.ic_widget_refresh, LocalContext.current.getString(R.string.netstatus_refresh), action, palette, size = size)
}

private fun NetStatusView.icon(): Int = if (wifi != true && cell != null) R.drawable.ic_widget_cell else R.drawable.ic_widget_wifi

/** No or stale data: title, the reason and (where there is room) the refresh action. */
@Composable
private fun NoMeasurement(view: NetStatusView, palette: WidgetPalette, text: NetStatusTexts, refresh: Action?) {
    val headline = text.headline(view)
    val detail = text.staleLine(view)
    if (view.size == WidgetSizeClass.SMALL || view.size == WidgetSizeClass.WIDE) {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            if (view.size == WidgetSizeClass.WIDE) { WidgetIconTile(R.drawable.ic_widget_wifi, palette.muted, palette, 32.dp); Spacer(GlanceModifier.width(10.dp)) }
            Column(GlanceModifier.defaultWeight()) {
                Text(headline, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                Text(detail, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
            }
            if (view.size == WidgetSizeClass.WIDE) RefreshButton(refresh, palette)
        }
        return
    }
    Column(GlanceModifier.fillMaxSize()) {
        WidgetHeader(R.drawable.ic_widget_wifi, text.label(), palette, iconTint = palette.muted) { RefreshButton(refresh, palette, 40.dp) }
        Spacer(GlanceModifier.defaultWeight())
        Text(headline, style = widgetText(palette.onBackground, WidgetType.value, FontWeight.Bold), maxLines = 2)
        Text(detail, style = widgetText(palette.muted, WidgetType.label), maxLines = 2)
    }
}

/** 2×1: big value with the quality dot, SSID or band line, live age. */
@Composable
private fun Small(view: NetStatusView, palette: WidgetPalette, text: NetStatusTexts, nowMs: Long, elapsedNowMs: Long) {
    Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val value = text.mainValue(view)
            if (value != null) WidgetValue(value, text.mainUnit(view), palette.tone(view.tone), palette, 18.sp())
            else Text(text.title(view), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
            Spacer(GlanceModifier.width(6.dp))
            text.qualityWord(view)?.let { Text(it, style = widgetText(palette.tone(view.tone), WidgetType.small, FontWeight.Bold), maxLines = 1) }
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text((text.ssidShort(view) ?: text.bandShort(view) ?: text.title(view)) + " · ",
                style = widgetText(palette.muted, WidgetType.small, FontWeight.Medium), maxLines = 1)
            AgeLine(view, palette, nowMs, elapsedNowMs, short = true)
        }
    }
}

/** 4×1: icon │ title + band/gateway/IP │ value + age │ refresh. */
@Composable
private fun Wide(view: NetStatusView, palette: WidgetPalette, text: NetStatusTexts, nowMs: Long, elapsedNowMs: Long, refresh: Action?) {
    Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
        WidgetIconTile(view.icon(), palette.tone(view.tone), palette, 32.dp)
        Spacer(GlanceModifier.width(10.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(text.title(view), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
            val rows = netStatusRows(view).map { text.rowInline(view, it) }
            Text((listOfNotNull(text.hintLine(view), text.ssidNote(view), text.bandShort(view)) + rows).joinToString(" · "),
                style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        }
        Spacer(GlanceModifier.width(8.dp))
        Column(horizontalAlignment = Alignment.End) {
            text.mainValue(view)?.let { WidgetValue(it, text.mainUnit(view), palette.tone(view.tone), palette, WidgetType.value) }
            AgeLine(view, palette, nowMs, elapsedNowMs, short = true)
        }
        Spacer(GlanceModifier.width(6.dp))
        RefreshButton(refresh, palette)
    }
}

/** 2×2: header with refresh, value + quality chip, one row, age. */
@Composable
private fun Square(view: NetStatusView, palette: WidgetPalette, text: NetStatusTexts, nowMs: Long, elapsedNowMs: Long, refresh: Action?) {
    Column(GlanceModifier.fillMaxSize()) {
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Text(text.title(view), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                Text(text.subtitle(view), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
            }
            RefreshButton(refresh, palette, 40.dp)
        }
        Spacer(GlanceModifier.height(4.dp))
        text.mainValue(view)?.let { WidgetValue(it, text.mainUnit(view), palette.tone(view.tone), palette, 26.sp()) }
        // Quality as colour AND word, then the live age on the same line (room for one row below).
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            text.qualityWord(view)?.let {
                Text("● $it · ", style = widgetText(palette.tone(view.tone), WidgetType.small, FontWeight.Bold), maxLines = 1)
            }
            AgeLine(view, palette, nowMs, elapsedNowMs, short = true)
        }
        Spacer(GlanceModifier.defaultWeight())
        for (row in netStatusRows(view)) RowLine(view, row, palette, text)
    }
}

/** 4×2 and 4×3: header with chip and refresh, value beside the rows (4×2) or a tile grid under it (4×3), age. */
@Composable
private fun Large(view: NetStatusView, palette: WidgetPalette, text: NetStatusTexts, nowMs: Long, elapsedNowMs: Long, refresh: Action?) {
    val rows = netStatusRows(view)
    Column(GlanceModifier.fillMaxSize()) {
        WidgetHeader(view.icon(), text.title(view), palette, iconTint = palette.tone(view.tone), subtitle = text.subtitle(view)) {
            text.qualityWord(view)?.let { QualityChip(it, view.tone, palette); Spacer(GlanceModifier.width(6.dp)) }
            // 4×2 is often only ~140 dp high: a slightly smaller refresh (still a 36 dp target inside the 48 dp row).
            RefreshButton(refresh, palette, if (view.size == WidgetSizeClass.TALL) 40.dp else 36.dp)
        }
        Spacer(GlanceModifier.height(if (view.size == WidgetSizeClass.TALL) 6.dp else 2.dp))
        if (view.size == WidgetSizeClass.TALL) {
            text.mainValue(view)?.let { WidgetValue(it, text.mainUnit(view), palette.tone(view.tone), palette, 34.sp()) }
            Spacer(GlanceModifier.height(6.dp))
            rows.chunked(2).forEachIndexed { index, pair ->
                if (index > 0) Spacer(GlanceModifier.height(6.dp))
                Row(GlanceModifier.fillMaxWidth()) {
                    pair.forEachIndexed { i, row ->
                        if (i > 0) Spacer(GlanceModifier.width(6.dp))
                        WidgetTile(text.rowIcon(row), text.rowLabel(view, row), text.rowValue(view, row), palette, mono = row == NetStatusRow.PUBLIC_IP,
                            valueColor = if (text.rowIsHint(view, row)) palette.muted else palette.onBackground)
                    }
                    if (pair.size == 1) { Spacer(GlanceModifier.width(6.dp)); Spacer(GlanceModifier.defaultWeight()) }
                }
            }
        } else {
            // The value block fills the rest of the height and is centred in it: with fewer rows (options off,
            // no speedtest) a tall 4×2 has no empty bottom half (emulator, zadání 55).
            Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    text.mainValue(view)?.let { WidgetValue(it, text.mainUnit(view), palette.tone(view.tone), palette) }
                    // 4×2: the live age sits under the value, so the rows keep the full height.
                    AgeLine(view, palette, nowMs, elapsedNowMs, short = true)
                }
                Spacer(GlanceModifier.width(14.dp))
                Column(GlanceModifier.defaultWeight()) { for (row in rows) RowLine(view, row, palette, text) }
            }
        }
        if (view.size == WidgetSizeClass.TALL) {
            Spacer(GlanceModifier.defaultWeight())
            AgeLine(view, palette, nowMs, elapsedNowMs, short = false)
        }
    }
}

private fun Int.sp() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)

@Composable
private fun RowLine(view: NetStatusView, row: NetStatusRow, palette: WidgetPalette, text: NetStatusTexts) {
    WidgetLine(text.rowIcon(row), text.rowLabel(view, row), text.rowValue(view, row), palette, mono = row == NetStatusRow.PUBLIC_IP && !text.rowIsHint(view, row),
        valueColor = if (text.rowIsHint(view, row)) palette.muted else palette.onBackground)
}

/**
 * The age line: a live Chronometer counting from the time of the main value ([NetStatusView.mainAtMs]: the mobile
 * measurement when it stands in, else the radio part — "Signál před 12:05"); without it the newest part's time.
 */
@Composable
private fun AgeLine(view: NetStatusView, palette: WidgetPalette, nowMs: Long, elapsedNowMs: Long, short: Boolean) {
    val context = LocalContext.current
    val at = view.mainAtMs
    if (at == null) {
        Text(NetStatusTexts(context).measuredAt(view.lastAtMs), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        return
    }
    val format = context.getString(when {
        short -> R.string.netstatus_age_format
        view.fromRefresh -> R.string.netstatus_refreshed_age_format
        else -> R.string.netstatus_signal_age_format
    })
    if (LocalStaticAge.current) {
        val elapsed = android.text.format.DateUtils.formatElapsedTime(((nowMs - at).coerceAtLeast(0)) / 1000)
        Text(String.format(format, elapsed), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        return
    }
    val views = RemoteViews(context.packageName, R.layout.netstatus_age).apply {
        setChronometer(R.id.netstatus_age, netStatusChronometerBase(at, nowMs, elapsedNowMs), format, true)
        applyMutedTextColor(context, this, R.id.netstatus_age, palette)
    }
    AndroidRemoteViews(views)
}

/** true = previews (picker, configuration): the age is fixed text, a Chronometer there would count up forever. */
internal val LocalStaticAge = staticCompositionLocalOf { false }

/** Chronometer base (elapsedRealtime) such that it shows `now − measured`; never in the future. */
internal fun netStatusChronometerBase(measuredAtMs: Long, nowMs: Long, elapsedNowMs: Long): Long =
    elapsedNowMs - (nowMs - measuredAtMs).coerceAtLeast(0)

/** Localised widget texts (resources CS/EN; numbers in the current locale). */
internal class NetStatusTexts(private val context: Context) {
    private val locale: Locale = context.resources.configuration.locales[0]
    private val stampFormat = DateFormat.getInstanceForSkeleton("dMjm", locale)
    private val timeFormat = DateFormat.getInstanceForSkeleton("jm", locale)

    fun label(): String = context.getString(R.string.netstatus_widget_label)

    /** SSID / operator / "Wi-Fi" / "Mobilní data" / "Bez Wi-Fi". */
    fun title(view: NetStatusView): String = when {
        view.wifi == true -> view.ssid?.value ?: context.getString(R.string.netstatus_title)
        view.cell != null -> view.cell!!.operator ?: context.getString(R.string.netstatus_mobile)
        view.wifi == false -> context.getString(R.string.netstatus_no_wifi)
        else -> label()
    }

    fun headline(view: NetStatusView): String = when (view.state) {
        NetStatusState.NO_DATA -> context.getString(R.string.netstatus_no_data)
        NetStatusState.STALE -> context.getString(R.string.netstatus_open_app)
        NetStatusState.FRESH -> title(view)
    }

    fun staleLine(view: NetStatusView): String = view.lastAtMs?.let { context.getString(R.string.netstatus_last, stamp(it)) }
        ?: context.getString(R.string.netstatus_open_app)

    fun mainValue(view: NetStatusView): String? = (if (view.wifi == true) view.rssiDbm else view.cell?.dbm)
        ?.let { String.format(locale, "%d", it).replace('-', '−') }

    /** "dBm", for the mobile value with what it measures by standard: RSRP (LTE/NR), RSCP (3G), RSSI (2G). */
    fun mainUnit(view: NetStatusView): String {
        val dbm = context.getString(R.string.netstatus_unit_dbm)
        val cell = view.cell?.takeIf { view.wifi != true } ?: return dbm
        val metric = cellPrimaryMetric(cell.rat) ?: return dbm
        return dbm + " " + context.getString(when (metric) {
            CellSignalMetric.RSRP -> R.string.netstatus_rsrp
            CellSignalMetric.RSCP -> R.string.netstatus_rscp
            CellSignalMetric.RSSI -> R.string.netstatus_rssi
        })
    }

    fun qualityWord(view: NetStatusView): String? {
        val cell = view.cell
        val id = if (view.wifi != true && cell != null) when (cell.quality) {
            CellQuality.EXCELLENT -> R.string.netstatus_quality_excellent
            CellQuality.GOOD -> R.string.netstatus_quality_good
            CellQuality.FAIR -> R.string.netstatus_quality_fair
            CellQuality.POOR -> R.string.netstatus_quality_poor
            CellQuality.NONE -> null
        } else when (view.quality) {
            SignalQuality.EXCELLENT -> R.string.netstatus_quality_excellent
            SignalQuality.GOOD -> R.string.netstatus_quality_good
            SignalQuality.FAIR -> R.string.netstatus_quality_fair
            SignalQuality.POOR -> R.string.netstatus_quality_poor
            SignalQuality.UNKNOWN -> null
        }
        return id?.let(context::getString)
    }

    private fun band(band: WifiBand): String? = when (band) {
        WifiBand.GHZ_2_4 -> context.getString(R.string.netstatus_band_24)
        WifiBand.GHZ_5 -> context.getString(R.string.netstatus_band_5)
        WifiBand.GHZ_6 -> context.getString(R.string.netstatus_band_6)
        WifiBand.UNKNOWN -> null
    }

    /** "5 GHz · k. 36 · 80 MHz" (Wi-Fi) or "5G NSA" (mobile). */
    fun bandShort(view: NetStatusView): String? {
        if (view.wifi != true) return view.cell?.let { cellRatLabel(it.rat) }
        return listOfNotNull(band(view.band), view.channel?.let { context.getString(R.string.netstatus_channel_short, it) },
            view.widthMhz?.let { context.getString(R.string.netstatus_width, it) }).joinToString(" · ").ifEmpty { null }
    }

    /** Why an enabled SSID is missing (SSID hints only; the IP hint sits in its row). */
    fun hintLine(view: NetStatusView): String? = view.hints.firstOrNull { it == NetStatusHint.SSID_NEEDS_LOCATION || it == NetStatusHint.SSID_NOT_YET }
        ?.let { context.getString(if (it == NetStatusHint.SSID_NEEDS_LOCATION) R.string.netstatus_hint_ssid_location else R.string.netstatus_hint_ssid_not_yet) }

    /**
     * Own time of an SSID / public IP older than the signal (the refresh kept the stored value when the new read
     * failed or was redacted): the time alone within 12 h of the newest part, else date and time.
     */
    fun ownStamp(view: NetStatusView, atMs: Long): String =
        if (abs((view.lastAtMs ?: atMs) - atMs) < 12 * 3_600_000L) timeFormat.format(Date(atMs)) else stamp(atMs)

    /** "SSID z 11:05" when the SSID was not read with the signal; first in the subtitle so it is never cut off. */
    fun ssidNote(view: NetStatusView): String? =
        view.ssid?.ownTimeMs?.let { context.getString(R.string.netstatus_ssid_from, ownStamp(view, it)) }

    /** The SSID for the one-line 2×1 layout, with its own time when it is older. */
    fun ssidShort(view: NetStatusView): String? = view.ssid?.let { s ->
        s.ownTimeMs?.let { context.getString(R.string.netstatus_with_time, s.value, ownStamp(view, it)) } ?: s.value
    }

    fun subtitle(view: NetStatusView): String = listOfNotNull(hintLine(view), ssidNote(view), bandShort(view)).joinToString(" · ")

    fun rowIcon(row: NetStatusRow): Int = when (row) {
        NetStatusRow.LINK -> R.drawable.ic_widget_link
        NetStatusRow.GATEWAY -> R.drawable.ic_widget_router
        NetStatusRow.PUBLIC_IP -> R.drawable.ic_widget_globe
        NetStatusRow.SPEED -> R.drawable.ic_widget_speed
        NetStatusRow.CELL_DETAIL -> R.drawable.ic_widget_cell
    }

    fun rowLabel(row: NetStatusRow): String = context.getString(when (row) {
        NetStatusRow.LINK -> R.string.netstatus_row_link
        NetStatusRow.GATEWAY -> R.string.netstatus_row_gateway
        NetStatusRow.PUBLIC_IP -> R.string.netstatus_row_ip
        NetStatusRow.SPEED -> R.string.netstatus_row_speed
        NetStatusRow.CELL_DETAIL -> R.string.netstatus_row_cell
    })

    /** The row label; an older public IP says when it was found ("IP z 11:05"), in front of the cut-off value. */
    fun rowLabel(view: NetStatusView, row: NetStatusRow): String {
        val own = view.publicIp?.ownTimeMs.takeIf { row == NetStatusRow.PUBLIC_IP } ?: return rowLabel(row)
        return context.getString(R.string.netstatus_ip_from, ownStamp(view, own))
    }

    fun rowIsHint(view: NetStatusView, row: NetStatusRow) = row == NetStatusRow.PUBLIC_IP && view.publicIp == null

    fun rowValue(view: NetStatusView, row: NetStatusRow): String = when (row) {
        NetStatusRow.LINK -> context.getString(R.string.netstatus_rates, view.rxLinkMbps?.toString() ?: "–", view.txLinkMbps?.toString() ?: "–")
        NetStatusRow.GATEWAY -> view.gatewayMs?.let { g ->
            val value = context.getString(R.string.netstatus_ms, ms(g.value))
            g.ownTimeMs?.let { context.getString(R.string.netstatus_with_time, value, stamp(it)) } ?: value
        } ?: "–"
        NetStatusRow.PUBLIC_IP -> view.publicIp?.let { ip -> listOfNotNull(ip.value, view.provider).joinToString(" · ") }
            ?: ipHint(view)
        NetStatusRow.SPEED -> view.speed?.let { s ->
            listOfNotNull(context.getString(R.string.netstatus_rates, s.downloadMbps?.let(::mbps) ?: "–", s.uploadMbps?.let(::mbps) ?: "–"),
                stamp(s.atMs)).joinToString(" · ")
        } ?: "–"
        NetStatusRow.CELL_DETAIL -> context.getString(R.string.netstatus_cell_detail,
            view.cell?.rsrqDb?.toString()?.replace('-', '−') ?: "–", view.cell?.sinrDb?.toString()?.replace('-', '−') ?: "–")
    }

    /** Compact form for the one-line 4×1 layout. */
    fun rowInline(view: NetStatusView, row: NetStatusRow): String = when (row) {
        NetStatusRow.PUBLIC_IP -> view.publicIp?.let { ip -> if (ip.ownTimeMs != null) rowLabel(view, row) + " " + ip.value else ip.value }
            ?: (rowLabel(row) + " " + ipHint(view))
        else -> rowLabel(row) + " " + rowValue(view, row)
    }

    private fun ipHint(view: NetStatusView): String = context.getString(when {
        NetStatusHint.HIDDEN_ON_LOCKSCREEN in view.hints -> R.string.netstatus_hint_lockscreen
        NetStatusHint.IP_LOOKUP_OFF in view.hints -> R.string.netstatus_hint_ip_off
        else -> R.string.netstatus_hint_ip_not_yet
    })

    /** One TalkBack sentence for the whole widget. */
    fun summary(view: NetStatusView): String {
        if (view.state != NetStatusState.FRESH) return context.getString(R.string.netstatus_summary, headline(view) + ". " + staleLine(view))
        val parts = listOfNotNull(title(view),
            mainValue(view)?.let { "$it ${mainUnit(view)}" + (qualityWord(view)?.let { q -> ", $q" } ?: "") },
            subtitle(view).ifEmpty { null }) + netStatusRows(view).map { rowLabel(view, it) + " " + rowValue(view, it) }
        return context.getString(R.string.netstatus_summary, parts.joinToString(". "))
    }

    fun measuredAt(atMs: Long?): String = atMs?.let { context.getString(R.string.netstatus_measured_at, stamp(it)) } ?: ""

    /** Absolute day and time ("1. 12. 14:32"): true without redraws, unlike a relative text. */
    fun stamp(atMs: Long): String = stampFormat.format(Date(atMs))

    private fun mbps(value: Double) = String.format(locale, if (value >= 100) "%.0f" else "%.1f", value)
    private fun ms(value: Double) = String.format(locale, if (value >= 10) "%.0f" else "%.1f", value)
}

/** Redraws every placed status widget (after a snapshot change). */
object NetStatusWidgets {
    suspend fun redraw(context: Context) {
        try { NetStatusWidget().updateAll(context) } catch (e: CancellationException) { throw e } catch (_: IllegalStateException) { }
    }
}
