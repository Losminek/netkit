package cz.netkit.app.cellular.widget

import android.content.Context
import android.icu.text.DateFormat
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.TextUnitType
import androidx.compose.ui.unit.dp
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
import cz.netkit.app.overview.radioText
import cz.netkit.app.netstatus.LocalStaticAge
import cz.netkit.app.netstatus.NET_STATUS_SIZES
import cz.netkit.app.netstatus.netStatusSize
import cz.netkit.app.widget.NetWidgetActionActivity
import cz.netkit.app.widget.QualityChip
import cz.netkit.app.widget.WidgetHeader
import cz.netkit.app.widget.WidgetIconButton
import cz.netkit.app.widget.WidgetIconTile
import cz.netkit.app.widget.WidgetLine
import cz.netkit.app.widget.WidgetLiveAge
import cz.netkit.app.widget.WidgetPalette
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.WidgetSurface
import cz.netkit.app.widget.WidgetTheme
import cz.netkit.app.widget.WidgetTile
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.WidgetValue
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.cellular.ServingBand
import cz.netkit.shared.cellular.CellTech
import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.cellular.CellSignalMetric
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.widget.CellWidgetData
import cz.netkit.shared.widget.CellWidgetSim
import cz.netkit.shared.widget.CellWidgetSimView
import cz.netkit.shared.widget.CellWidgetSource
import cz.netkit.shared.widget.CellWidgetState
import cz.netkit.shared.widget.CellWidgetView
import cz.netkit.shared.widget.NetWidgetAction
import cz.netkit.shared.widget.NetWidgetKind
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.cellWidgetTapRefreshes
import cz.netkit.shared.widget.cellWidgetView
import java.util.Date
import java.util.Locale

/*
 * "Mobilní síť" widget (zadání 55, řez S3, D33 §5): operator, standard (4G/4G+/5G NSA/5G SA), RSRP (RSCP/RSSI on
 * 3G/2G) with a quality colour and word, RSRQ, SINR and the live age of the signal report; from 4×2 both SIMs (data
 * SIM marked). Data: the foreground snapshot ([CellWidgetStore]). The refresh icon starts the transparent
 * [NetWidgetActionActivity], which reads the signal once without location. A tap on the body opens Přehled.
 * No periodic updates (updatePeriodMillis 0, no WorkManager).
 */

/** Not exported; the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class CellWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = CellWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

/** Synthetic content of the previews: two SIMs, operator names "Operator" / "Operator 2", no identifiers. */
internal fun cellWidgetPreviewData(nowMs: Long): CellWidgetData = CellWidgetData(
    atMs = nowMs - 65_000, source = CellWidgetSource.FOREGROUND,
    sims = listOf(
        CellWidgetSim(0, true, "Operator", "NR_NSA", false, "NR_NSA", -84, -9, 18, nowMs - 65_000, sinrRat = "LTE",
            band = ServingBand(CellTech.LTE, 3, false), bandAtMs = nowMs - 75_000),
        CellWidgetSim(1, false, "Operator 2", "LTE", true, "LTE", -97, -13, 6, nowMs - 65_000,
            band = ServingBand(CellTech.LTE, 20, false), bandAtMs = nowMs - 70_000),
    ),
)

class CellWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val sizeMode: SizeMode = SizeMode.Responsive(NET_STATUS_SIZES.values.toSet())
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(
        setOf(WidgetSizeClass.SMALL, WidgetSizeClass.WIDE, WidgetSizeClass.LARGE).map(NET_STATUS_SIZES::getValue).toSet())

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NetKitApplication
        if (previewStyle != null) {
            val now = System.currentTimeMillis()
            provideContent { CompositionLocalProvider(LocalStaticAge provides true) { CellDrawing(cellWidgetPreviewData(now), previewStyle, null, now) } }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        // Loads the snapshot into the store's flow; the session draws only that live state (review of S3: never the
        // value read here as a fallback, which would bring back data replaced or deleted meanwhile).
        try { app.cellWidget.load() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
        val store = WidgetStyleStore(context)
        provideContent {
            val data by app.cellWidget.data.collectAsState()
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            CellDrawing(data, style, appWidgetId, System.currentTimeMillis())
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val now = System.currentTimeMillis()
        provideContent { CompositionLocalProvider(LocalStaticAge provides true) { CellDrawing(cellWidgetPreviewData(now), WidgetStyleConfig(), null, now) } }
    }
}

@Composable
private fun CellDrawing(data: CellWidgetData?, style: WidgetStyleConfig, appWidgetId: Int?, nowMs: Long) {
    WidgetTheme(style) {
        // No cell identifiers are ever stored, so the lock screen (keyguard) host gets the same drawing.
        val view = cellWidgetView(data, nowMs, netStatusSize(LocalSize.current))
        CellContent(view, widgetPalette(style), nowMs, SystemClock.elapsedRealtime(), appWidgetId)
    }
}

/** One drawing; [appWidgetId] null = preview without actions. */
@Composable
internal fun CellContent(view: CellWidgetView, palette: WidgetPalette, nowMs: Long, elapsedNowMs: Long, appWidgetId: Int?) {
    val context = LocalContext.current
    val text = CellTexts(context)
    val open = actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Signal))
    val refresh = appWidgetId?.let { actionStartActivity(NetWidgetActionActivity.intent(context, NetWidgetKind.CELL, NetWidgetAction.REFRESH, it)) }
    val ready = view.sims.isNotEmpty() && view.state == CellWidgetState.FRESH
    // Not derived from `ready`: a registered SIM without a value is drawn as a row, yet the 2×1 must refresh.
    val click = if (cellWidgetTapRefreshes(view)) refresh ?: open else open
    WidgetSurface(palette, click, text.summary(view), padding = if (view.size in setOf(WidgetSizeClass.SMALL, WidgetSizeClass.LARGE)) 10.dp else 12.dp,
        verticalPadding = when (view.size) { WidgetSizeClass.SMALL, WidgetSizeClass.WIDE -> 4.dp; WidgetSizeClass.LARGE -> 10.dp; else -> 12.dp }) {
        val t = Ctx(text, palette, nowMs, elapsedNowMs, refresh)
        when {
            !ready -> t.Empty(view)
            view.size == WidgetSizeClass.SMALL -> t.Small(view.sims[0])
            view.size == WidgetSizeClass.WIDE -> t.Wide(view.sims[0])
            view.size == WidgetSizeClass.SQUARE -> t.Square(view.sims[0])
            view.sims.size >= 2 -> t.Dual(view)
            view.size == WidgetSizeClass.LARGE -> t.Large(view, view.sims[0])
            else -> t.Tall(view, view.sims[0])
        }
    }
}

private fun sp(value: Int) = TextUnit(value.toFloat(), TextUnitType.Sp)

/** Drawing context of one composition (texts, palette, clocks, refresh action). */
private class Ctx(val text: CellTexts, val palette: WidgetPalette, val nowMs: Long, val elapsedNowMs: Long, val refresh: Action?) {
    @Composable
    fun Refresh(size: Dp = 44.dp) {
        refresh ?: return
        WidgetIconButton(R.drawable.ic_widget_refresh, text.refreshLabel(), refresh, palette, size = size)
    }

    @Composable
    fun Age(sim: CellWidgetSimView) = WidgetLiveAge(sim.atMs, nowMs, elapsedNowMs, palette)

    @Composable
    fun Value(sim: CellWidgetSimView, size: TextUnit, unit: Boolean = true, metric: Boolean = true) {
        // Zadání 74: a registered SIM without a value says so in the place of the value, in a neutral colour.
        val value = text.value(sim) ?: run {
            Text(text.unavailable(), style = widgetText(palette.muted, WidgetType.small, FontWeight.Bold), maxLines = 1)
            return
        }
        WidgetValue(value, if (!unit) null else if (metric) text.unit(sim) else text.dbm(), palette.tone(sim.tone), palette, size)
    }

    /** No data, no SIM, airplane, no network or stale: the reason and (where there is room) refresh. */
    @Composable
    fun Empty(view: CellWidgetView) {
        val headline = text.headline(view)
        val detail = text.emptyDetail(view)
        if (view.size == WidgetSizeClass.SMALL || view.size == WidgetSizeClass.WIDE) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (view.size == WidgetSizeClass.WIDE) { WidgetIconTile(R.drawable.ic_widget_cell, palette.muted, palette, 32.dp); Spacer(GlanceModifier.width(10.dp)) }
                Column(GlanceModifier.defaultWeight()) {
                    Text(headline, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Text(detail, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                }
                if (view.size == WidgetSizeClass.WIDE) Refresh()
            }
            return
        }
        Column(GlanceModifier.fillMaxSize()) {
            WidgetHeader(R.drawable.ic_widget_cell, text.label(), palette, iconTint = palette.muted) { Refresh(40.dp) }
            Spacer(GlanceModifier.defaultWeight())
            Text(headline, style = widgetText(palette.onBackground, WidgetType.value, FontWeight.Bold), maxLines = 2)
            Text(detail, style = widgetText(palette.muted, WidgetType.label), maxLines = 2)
        }
    }

    /** 2×1: value in the quality colour, standard and quality word; operator and live age. */
    @Composable
    fun Small(sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Value(sim, sp(18), unit = false)
                Spacer(GlanceModifier.width(6.dp))
                // Next to "signál nedostupný" there is no room; the standard then stands before the band below.
                sim.standard?.takeIf { sim.dbm != null }?.let { Text(it, style = widgetText(palette.accent, WidgetType.small, FontWeight.Bold), maxLines = 1); Spacer(GlanceModifier.width(6.dp)) }
                text.quality(sim)?.let { Text(it, style = widgetText(palette.tone(sim.tone), WidgetType.small, FontWeight.Bold), maxLines = 1) }
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text.title(sim) + " · ", style = widgetText(palette.muted, WidgetType.small, FontWeight.Medium), maxLines = 1)
                Age(sim)
            }
            val detail = listOfNotNull(sim.standard.takeIf { sim.dbm == null }, text.band(sim), text.fallbackSinr(sim)).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = widgetText(palette.onBackground, WidgetType.small), maxLines = 1)
        }
    }

    @Composable
    fun FallbackSinr(sim: CellWidgetSimView) {
        text.fallbackSinr(sim)?.let {
            Text(it, style = widgetText(palette.onBackground, WidgetType.small), maxLines = 1)
        }
    }

    /** 4×1: operator and dBm above the metrics, quality and live age. */
    @Composable
    fun Wide(sim: CellWidgetSimView) {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Column(GlanceModifier.defaultWeight()) {
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(text.operatorAndRadio(sim), modifier = GlanceModifier.defaultWeight(),
                        style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Value(sim, WidgetType.value, metric = false)
                }
                Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(listOfNotNull(text.detail(sim), text.quality(sim)).joinToString(" · "),
                        style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                    Spacer(GlanceModifier.width(6.dp))
                    Age(sim)
                }
            }
            Spacer(GlanceModifier.width(6.dp))
            Refresh()
        }
    }

    /** 2×2: operator + standard and refresh; value; quality · age; RSRQ · SINR. */
    @Composable
    fun Square(sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(text.title(sim), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Text(text.subtitle(sim), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                }
                Refresh(40.dp)
            }
            Spacer(GlanceModifier.height(4.dp))
            Value(sim, sp(26))
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                text.quality(sim)?.let { Text("● $it · ", style = widgetText(palette.tone(sim.tone), WidgetType.small, FontWeight.Bold), maxLines = 1) }
                Age(sim)
            }
            Spacer(GlanceModifier.defaultWeight())
            text.detail(sim)?.let { Text(it, style = widgetText(palette.onBackground, WidgetType.small), maxLines = 2) }
        }
    }

    /** 4×2 with one SIM: header with chip and refresh; value + age left, RSRQ / SINR (and the second-SIM hint) right. */
    @Composable
    fun Large(view: CellWidgetView, sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxSize()) {
            WidgetHeader(R.drawable.ic_widget_cell, text.title(sim), palette, iconTint = palette.tone(sim.tone), subtitle = text.subtitle(sim)) {
                text.quality(sim)?.let { QualityChip(it, sim.tone, palette); Spacer(GlanceModifier.width(6.dp)) }
                Refresh(36.dp)
            }
            Spacer(GlanceModifier.height(2.dp))
            Row(GlanceModifier.fillMaxWidth().defaultWeight(), verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Value(sim, WidgetType.hero)
                    Age(sim)
                }
                Spacer(GlanceModifier.width(14.dp))
                Column(GlanceModifier.defaultWeight()) {
                    WidgetLine(null, text.rsrqLabel(), text.db(sim.rsrqDb), palette)
                    WidgetLine(null, text.sinrLabel(sim), text.db(sim.sinrDb), palette)
                    if (view.askPhoneState) Text(text.askPhoneState(), style = widgetText(palette.muted, WidgetType.small), maxLines = 2)
                }
            }
        }
    }

    /** 4×3 with one SIM: header, big value, RSRQ / SINR tiles, age (and the second-SIM hint). */
    @Composable
    fun Tall(view: CellWidgetView, sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxSize()) {
            WidgetHeader(R.drawable.ic_widget_cell, text.title(sim), palette, iconTint = palette.tone(sim.tone), subtitle = text.subtitle(sim)) {
                text.quality(sim)?.let { QualityChip(it, sim.tone, palette); Spacer(GlanceModifier.width(6.dp)) }
                Refresh(40.dp)
            }
            Spacer(GlanceModifier.height(6.dp))
            Value(sim, sp(34))
            Spacer(GlanceModifier.height(6.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                WidgetTile(R.drawable.ic_widget_cell, text.rsrqLabel(), text.db(sim.rsrqDb), palette)
                Spacer(GlanceModifier.width(6.dp))
                WidgetTile(R.drawable.ic_widget_cell, text.sinrLabel(sim), text.db(sim.sinrDb), palette)
            }
            Spacer(GlanceModifier.defaultWeight())
            if (view.askPhoneState) Text(text.askPhoneState(), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
            Age(sim)
        }
    }

    /** 4×2 / 4×3 with two SIMs: a title row with refresh, then one block per SIM (data SIM first). */
    @Composable
    fun Dual(view: CellWidgetView) {
        val tall = view.size == WidgetSizeClass.TALL
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WidgetIconTile(R.drawable.ic_widget_cell, palette.accent, palette)
                Spacer(GlanceModifier.width(8.dp))
                // No shared age here: each SIM shows the age of its own report (review of S3), an older value kept for
                // one SIM must not look as fresh as the newest report.
                Text(text.label() + (if (view.moreSims > 0) " · " + text.more(view.moreSims) else ""),
                    style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1,
                    modifier = GlanceModifier.defaultWeight())
                Refresh(if (tall) 40.dp else 36.dp)
            }
            Spacer(GlanceModifier.height(if (tall) 6.dp else 2.dp))
            view.sims.forEachIndexed { index, sim ->
                if (index > 0) Spacer(GlanceModifier.height(if (tall) 8.dp else 4.dp))
                if (tall) SimBlock(sim) else SimRow(sim)
            }
        }
    }

    /**
     * Value and quality share the operator line. The SIM's own age and registration get the full second line.
     */
    @Composable
    fun SimRow(sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxWidth()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(text.title(sim), modifier = GlanceModifier.defaultWeight(),
                    style = widgetText(palette.onBackground, WidgetType.body, FontWeight.Bold), maxLines = 1)
                FallbackSinr(sim)
                Spacer(GlanceModifier.width(6.dp))
                Value(sim, sp(18), unit = false)
                Spacer(GlanceModifier.width(6.dp))
                text.quality(sim)?.let { Text(it, style = widgetText(palette.tone(sim.tone), WidgetType.small, FontWeight.Bold), maxLines = 1) }
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // The native Chronometer can consume the whole row. Reserve a column for each field
                // so a long SIM label may ellipsize without hiding the clock (including hours).
                Text(text.subtitle(sim), modifier = GlanceModifier.defaultWeight(),
                    style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                Spacer(GlanceModifier.width(6.dp))
                Column(GlanceModifier.width(64.dp)) { Age(sim) }
            }
        }
    }

    /** One block per SIM (4×3): operator + standard and value; quality, SIM; RSRQ · SINR and age. */
    @Composable
    fun SimBlock(sim: CellWidgetSimView) {
        Column(GlanceModifier.fillMaxWidth()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(GlanceModifier.defaultWeight()) {
                    Text(text.operatorAndRadio(sim),
                        style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Text(listOfNotNull(text.quality(sim)?.let { "● $it" }, text.simLabel(sim)).joinToString(" · "),
                        style = widgetText(palette.tone(sim.tone), WidgetType.small, FontWeight.Bold), maxLines = 1)
                }
                Value(sim, sp(22))
            }
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                text.detail(sim)?.let { Text("$it · ", style = widgetText(palette.muted, WidgetType.small), maxLines = 1) }
                Age(sim)
            }
        }
    }
}

/** Localised texts (resources CS/EN, numbers in the current locale, "−" for negative values). */
internal class CellTexts(private val context: Context) {
    private val locale: Locale = context.resources.configuration.locales[0]

    fun label(): String = context.getString(R.string.cellwidget_title)
    fun refreshLabel(): String = context.getString(R.string.cellwidget_refresh)
    fun rsrqLabel(): String = context.getString(R.string.cellwidget_rsrq)
    fun sinrLabel(sim: CellWidgetSimView): String {
        val label = context.getString(R.string.cellwidget_sinr)
        val radio = sim.sinrRat?.takeIf { sim.sinrDb != null && it != sim.signalRat } ?: return label
        return context.getString(R.string.cellwidget_metric_radio, label, context.getString(radioText(radio)))
    }
    fun askPhoneState(): String = context.getString(R.string.cellwidget_ask_phone_state)
    fun more(count: Int): String = context.getString(R.string.cellwidget_more, count)

    private fun number(value: Int) = String.format(locale, "%d", value).replace('-', '−')

    fun value(sim: CellWidgetSimView): String? = sim.dbm?.let(::number)

    fun unavailable(): String = context.getString(R.string.cellwidget_signal_unavailable)

    /** "dBm RSRP" (LTE/NR), "dBm RSCP" (3G), "dBm RSSI" (2G), "dBm" (unknown). */
    fun unit(sim: CellWidgetSimView): String = context.getString(R.string.netstatus_unit_dbm) + when (sim.metric) {
        CellSignalMetric.RSRP -> " " + context.getString(R.string.cellwidget_rsrp)
        CellSignalMetric.RSCP -> " " + context.getString(R.string.cellwidget_rscp)
        CellSignalMetric.RSSI -> " " + context.getString(R.string.cellwidget_rssi)
        null -> ""
    }

    fun dbm(): String = context.getString(R.string.netstatus_unit_dbm)

    fun db(value: Int?): String = value?.let { context.getString(R.string.cellwidget_db, number(it)) } ?: "–"

    fun quality(sim: CellWidgetSimView): String? = when (sim.quality) {
        CellQuality.EXCELLENT -> R.string.netstatus_quality_excellent
        CellQuality.GOOD -> R.string.netstatus_quality_good
        CellQuality.FAIR -> R.string.netstatus_quality_fair
        CellQuality.POOR -> R.string.netstatus_quality_poor
        CellQuality.NONE -> null
    }?.let(context::getString)

    fun title(sim: CellWidgetSimView): String = sim.operator ?: label()

    fun simLabel(sim: CellWidgetSimView): String {
        val slot = if (sim.slot >= 0) context.getString(R.string.cellwidget_sim, sim.slot + 1) else null
        val data = if (sim.dataSim) context.getString(R.string.cellwidget_data) else null
        return listOfNotNull(slot, data).joinToString(" · ")
    }

    fun band(sim: CellWidgetSimView) = sim.band?.let { it.label + if (it.ambiguous) "?" else "" }

    fun fallbackSinr(sim: CellWidgetSimView): String? =
        sim.sinrDb?.takeIf { sim.sinrRat != null && sim.sinrRat != sim.signalRat }?.let { sinrLabel(sim) + " " + db(it) }

    /** Keep the radio label visible if a long operator name is ellipsized. */
    fun operatorAndRadio(sim: CellWidgetSimView): String =
        if (sim.band == null) listOfNotNull(title(sim), sim.standard).joinToString(" · ")
        else listOfNotNull(sim.standard, band(sim), title(sim)).joinToString(" · ")

    fun subtitle(sim: CellWidgetSimView): String = listOfNotNull(sim.standard, band(sim), simLabel(sim).ifEmpty { null }).joinToString(" · ")

    /** Available metrics with their units and, for a different SINR source, its radio. */
    fun detail(sim: CellWidgetSimView): String? = listOfNotNull(
        sim.sinrDb?.let { sinrLabel(sim) + " " + db(it) }, sim.rsrqDb?.let { rsrqLabel() + " " + db(it) },
    ).takeIf { it.isNotEmpty() }?.joinToString(" · ")

    fun headline(view: CellWidgetView): String = context.getString(when (view.state) {
        CellWidgetState.NO_DATA -> R.string.cellwidget_no_data
        CellWidgetState.AIRPLANE -> R.string.cellwidget_airplane
        CellWidgetState.NO_SIM -> R.string.cellwidget_no_sim
        CellWidgetState.NO_SIGNAL -> R.string.cellwidget_no_signal
        CellWidgetState.STALE -> R.string.cellwidget_stale
        CellWidgetState.FRESH -> R.string.cellwidget_title
    })

    fun emptyDetail(view: CellWidgetView): String = when (view.state) {
        CellWidgetState.AIRPLANE -> context.getString(R.string.cellwidget_airplane_detail)
        CellWidgetState.NO_SIM -> context.getString(R.string.cellwidget_no_sim_detail)
        CellWidgetState.NO_SIGNAL -> context.getString(R.string.cellwidget_no_signal_detail)
        CellWidgetState.STALE -> view.atMs?.let { context.getString(R.string.netstatus_last, stamp(it)) } ?: context.getString(R.string.cellwidget_tap_refresh)
        else -> context.getString(R.string.cellwidget_tap_refresh)
    }

    /** One TalkBack sentence for the whole widget. */
    fun summary(view: CellWidgetView): String {
        if (view.sims.isEmpty() || view.state != CellWidgetState.FRESH)
            return context.getString(R.string.cellwidget_summary, headline(view) + ". " + emptyDetail(view))
        val parts = view.sims.map { sim ->
            listOfNotNull(title(sim), sim.standard, simLabel(sim).ifEmpty { null },
                sim.band?.let { context.getString(if (it.ambiguous) R.string.cellwidget_band_estimate else R.string.cellwidget_band, it.label) },
                value(sim)?.let { "$it ${unit(sim)}" + (quality(sim)?.let { q -> ", $q" } ?: "") } ?: unavailable(), detail(sim)).joinToString(", ")
        } + listOfNotNull(if (view.askPhoneState) askPhoneState() else null,
            if (cellWidgetTapRefreshes(view)) context.getString(R.string.cellwidget_tap_refreshes) else null)
        return context.getString(R.string.cellwidget_summary, parts.joinToString(". "))
    }

    private fun stamp(atMs: Long): String = DateFormat.getInstanceForSkeleton("dMjm", locale).format(Date(atMs))
}
