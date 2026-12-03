package cz.netkit.app.publicip.widget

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
import androidx.glance.appwidget.LocalAppWidgetOptions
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
import cz.netkit.app.netstatus.LocalStaticAge
import cz.netkit.app.netstatus.NET_STATUS_SIZES
import cz.netkit.app.netstatus.isLockscreenHost
import cz.netkit.app.netstatus.netStatusSize
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.app.widget.NetWidgetActionActivity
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
import cz.netkit.app.widget.WidgetType
import cz.netkit.app.widget.widgetPalette
import cz.netkit.app.widget.widgetText
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.nav.AppTarget
import cz.netkit.shared.publicip.IpFamily
import cz.netkit.shared.widget.NetWidgetAction
import cz.netkit.shared.widget.NetWidgetKind
import cz.netkit.shared.widget.PublicIpRow
import cz.netkit.shared.widget.PublicIpWidgetData
import cz.netkit.shared.widget.PublicIpWidgetState
import cz.netkit.shared.widget.PublicIpWidgetView
import cz.netkit.shared.widget.WidgetSizeClass
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.publicIpWidgetData
import cz.netkit.shared.widget.publicIpWidgetView
import cz.netkit.shared.widget.shortenIpv6
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * "Veřejná IP" widget (zadání 55, řez S3, D33 §5–7): public IPv4 / IPv6, provider (AS) and the live age of the lookup.
 * A tap on the widget (and the refresh icon) looks it up again through the transparent [NetWidgetActionActivity] —
 * only with "look up the public IP" on in the app, otherwise the widget says "Zjišťování vypnuto". The copy icon puts
 * the address on the clipboard. On the lock screen (keyguard host) nothing of it is shown. No periodic updates.
 */

/** Not exported; the system delivers the AppWidget broadcasts (docs/bezpecnost.md). */
class PublicIpWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = PublicIpWidget()

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        WidgetStyleStore(context).delete(appWidgetIds)
    }
}

/** Synthetic preview content: documentation addresses only (RFC 5737, RFC 3849) and a private-use ASN. */
internal fun publicIpWidgetPreviewData(nowMs: Long): PublicIpWidgetData =
    publicIpWidgetData(nowMs - 65_000, "203.0.113.7", "2001:db8:85a3::8a2e:370:7334", 64500, "EXAMPLE-AS", NetKind.WIFI)

class PublicIpWidget(private val previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error) {
    override val sizeMode: SizeMode = SizeMode.Responsive(NET_STATUS_SIZES.values.toSet())
    override val previewSizeMode: androidx.glance.appwidget.PreviewSizeMode = SizeMode.Responsive(
        setOf(NET_STATUS_SIZES.getValue(WidgetSizeClass.SMALL), NET_STATUS_SIZES.getValue(WidgetSizeClass.LARGE)))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as NetKitApplication
        if (previewStyle != null) {
            val now = System.currentTimeMillis()
            provideContent { CompositionLocalProvider(LocalStaticAge provides true) { IpDrawing(publicIpWidgetPreviewData(now), true, previewStyle, null, now) } }
            return
        }
        val appWidgetId = try { GlanceAppWidgetManager(context).getAppWidgetId(id) } catch (_: IllegalArgumentException) { null }
        // Every widget update checks the privacy rule first (lookup off = the stored copy is deleted); it also loads
        // the snapshot and the lookup setting into the store's flows the session below collects.
        try { app.publicIpWidget.enforcePrivacy() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
        val lookupAtStart = withContext(Dispatchers.IO) { publicIpLookupEnabled(context) }
        val store = WidgetStyleStore(context)
        provideContent {
            // Review of S3: both values are live state of the running session. Deleted data (null) is never replaced
            // by the snapshot read at the start, and switching the lookup off redraws "Zjišťování vypnuto" at once.
            val data by app.publicIpWidget.data.collectAsState()
            val lookup by app.publicIpWidget.lookupEnabled.collectAsState()
            val styleVersion by WidgetStyles.version.collectAsState()
            val style = remember(styleVersion) { appWidgetId?.let(store::style) ?: WidgetStyleConfig() }
            val enabled = lookup ?: lookupAtStart
            IpDrawing(data.takeIf { enabled }, enabled, style, appWidgetId, System.currentTimeMillis())
        }
    }

    override suspend fun providePreview(context: Context, widgetCategory: Int) {
        val now = System.currentTimeMillis()
        provideContent { CompositionLocalProvider(LocalStaticAge provides true) { IpDrawing(publicIpWidgetPreviewData(now), true, WidgetStyleConfig(), null, now) } }
    }
}

@Composable
private fun IpDrawing(data: PublicIpWidgetData?, lookupEnabled: Boolean, style: WidgetStyleConfig, appWidgetId: Int?, nowMs: Long) {
    WidgetTheme(style) {
        val view = publicIpWidgetView(data, lookupEnabled, nowMs, netStatusSize(LocalSize.current), isLockscreenHost(LocalAppWidgetOptions.current))
        PublicIpContent(view, widgetPalette(style), nowMs, SystemClock.elapsedRealtime(), appWidgetId)
    }
}

private fun sp(value: Int) = TextUnit(value.toFloat(), TextUnitType.Sp)

/** One drawing; [appWidgetId] null = preview without actions. */
@Composable
internal fun PublicIpContent(view: PublicIpWidgetView, palette: WidgetPalette, nowMs: Long, elapsedNowMs: Long, appWidgetId: Int?) {
    val context = LocalContext.current
    val text = IpTexts(context)
    val refresh = appWidgetId?.let { actionStartActivity(NetWidgetActionActivity.intent(context, NetWidgetKind.PUBLIC_IP, NetWidgetAction.REFRESH, it)) }
    val copy = appWidgetId?.let { actionStartActivity(NetWidgetActionActivity.intent(context, NetWidgetKind.PUBLIC_IP, NetWidgetAction.COPY, it)) }
    // Lookup off and lock screen: a tap opens Přehled (where the lookup is switched on), never a lookup.
    val click = when (view.state) {
        PublicIpWidgetState.LOOKUP_OFF, PublicIpWidgetState.LOCKSCREEN -> actionStartActivity(AppShortcuts.openIntent(context, AppTarget.Signal))
        else -> refresh
    }
    WidgetSurface(palette, click, text.summary(view), padding = when (view.size) { WidgetSizeClass.SMALL -> 8.dp; WidgetSizeClass.WIDE -> 12.dp; else -> 10.dp }) {
        val c = IpCtx(text, palette, nowMs, elapsedNowMs, refresh, copy)
        when {
            view.state != PublicIpWidgetState.READY -> c.Empty(view)
            view.size == WidgetSizeClass.SMALL -> c.Small(view)
            view.size == WidgetSizeClass.WIDE -> c.Wide(view)
            view.size == WidgetSizeClass.SQUARE -> c.Square(view)
            else -> c.Large(view)
        }
    }
}

private class IpCtx(val text: IpTexts, val palette: WidgetPalette, val nowMs: Long, val elapsedNowMs: Long, val refresh: Action?, val copy: Action?) {
    @Composable
    fun Refresh(size: Dp) {
        refresh ?: return
        WidgetIconButton(R.drawable.ic_widget_refresh, text.refreshLabel(), refresh, palette, size = size)
    }

    @Composable
    fun Copy(size: Dp) {
        copy ?: return
        WidgetIconButton(R.drawable.ic_widget_copy, text.copyLabel(), copy, palette, size = size)
    }

    @Composable
    fun Age(view: PublicIpWidgetView) {
        val at = view.atMs ?: return
        WidgetLiveAge(at, nowMs, elapsedNowMs, palette, R.string.ipwidget_age_format)
    }

    private fun valueColor(view: PublicIpWidgetView) = if (view.stale) palette.muted else palette.onBackground

    @Composable
    fun Empty(view: PublicIpWidgetView) {
        val headline = text.headline(view)
        val detail = text.emptyDetail(view)
        if (view.size == WidgetSizeClass.SMALL || view.size == WidgetSizeClass.WIDE) {
            Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                if (view.size == WidgetSizeClass.WIDE) { WidgetIconTile(R.drawable.ic_widget_globe, palette.muted, palette, 32.dp); Spacer(GlanceModifier.width(10.dp)) }
                Column(GlanceModifier.defaultWeight()) {
                    Text(headline, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Text(detail, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
                }
            }
            return
        }
        Column(GlanceModifier.fillMaxSize()) {
            WidgetHeader(R.drawable.ic_widget_globe, text.label(), palette, iconTint = palette.muted)
            Spacer(GlanceModifier.defaultWeight())
            Text(headline, style = widgetText(palette.onBackground, WidgetType.value, FontWeight.Bold), maxLines = 2)
            Text(detail, style = widgetText(palette.muted, WidgetType.label), maxLines = 2)
        }
    }

    /** 2×1: the address (monospace) and its live age; the whole widget refreshes. */
    @Composable
    fun Small(view: PublicIpWidgetView) {
        Column(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            Text(text.primary(view, 18), style = widgetText(valueColor(view), sp(16), FontWeight.Bold, mono = true), maxLines = 1)
            Age(view)
        }
    }

    /** 4×1: globe │ address + provider · age │ copy │ refresh. */
    @Composable
    fun Wide(view: PublicIpWidgetView) {
        Row(GlanceModifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            WidgetIconTile(R.drawable.ic_widget_globe, palette.accent, palette, 32.dp)
            Spacer(GlanceModifier.width(10.dp))
            Column(GlanceModifier.defaultWeight()) {
                Text(text.primary(view, 26), style = widgetText(valueColor(view), WidgetType.title, FontWeight.Bold, mono = true), maxLines = 1)
                // Age first: a long provider is cut, the age (a Chronometer after it) would be pushed out.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Age(view)
                    view.rows.firstOrNull()?.let { Text(" · " + text.rowValue(view, it), style = widgetText(palette.muted, WidgetType.small), maxLines = 1) }
                }
            }
            Copy(40.dp)
            Refresh(40.dp)
        }
    }

    /** 2×2: title with copy; address; provider; age (a tap anywhere else refreshes). */
    @Composable
    fun Square(view: PublicIpWidgetView) {
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WidgetIconTile(R.drawable.ic_widget_globe, palette.accent, palette)
                Spacer(GlanceModifier.width(8.dp))
                Text(text.familyLabel(view), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1,
                    modifier = GlanceModifier.defaultWeight())
                Copy(36.dp)
            }
            Spacer(GlanceModifier.height(2.dp))
            Text(text.primary(view, 18), style = widgetText(valueColor(view), sp(17), FontWeight.Bold, mono = true), maxLines = 1)
            for (row in view.rows) Text(text.rowValue(view, row), style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
            Spacer(GlanceModifier.defaultWeight())
            Age(view)
        }
    }

    /** 4×2 and 4×3: title + age with copy and refresh; address; IPv6 / provider (/ network) rows; a failed refresh. */
    @Composable
    fun Large(view: PublicIpWidgetView) {
        val tall = view.size == WidgetSizeClass.TALL
        Column(GlanceModifier.fillMaxSize()) {
            Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                WidgetIconTile(R.drawable.ic_widget_globe, palette.accent, palette)
                Spacer(GlanceModifier.width(8.dp))
                Column(GlanceModifier.defaultWeight()) {
                    Text(text.label(), style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
                    Age(view)
                }
                Copy(if (tall) 40.dp else 36.dp)
                Refresh(if (tall) 40.dp else 36.dp)
            }
            if (tall) Spacer(GlanceModifier.height(6.dp))
            Text(text.primary(view, 40), style = widgetText(valueColor(view), sp(if (tall) 26 else 20), FontWeight.Bold, mono = true), maxLines = 1)
            if (tall) Spacer(GlanceModifier.height(4.dp))
            for (row in view.rows) WidgetLine(text.rowIcon(row), text.rowLabel(row), text.rowValue(view, row), palette, mono = row == PublicIpRow.IPV6)
            if (tall) {
                Spacer(GlanceModifier.defaultWeight())
                view.failedAtMs?.let { Text(text.failedAt(it), style = widgetText(palette.tone(cz.netkit.shared.widget.WidgetTone.ERROR), WidgetType.small), maxLines = 1) }
            }
        }
    }
}

/** Localised texts (resources CS/EN). */
internal class IpTexts(private val context: Context) {
    private val locale: Locale = context.resources.configuration.locales[0]

    fun label(): String = context.getString(R.string.ipwidget_title)
    fun refreshLabel(): String = context.getString(R.string.ipwidget_refresh)
    fun copyLabel(): String = context.getString(R.string.ipwidget_copy)

    /** "IPv4" / "IPv6" heading of the 2×2 layout. */
    fun familyLabel(view: PublicIpWidgetView): String = if (view.primaryFamily == IpFamily.V6) "IPv6" else "IPv4"

    /** The main address; an IPv6 is shortened to [maxChars] in narrow layouts (full in TalkBack and on copy). */
    fun primary(view: PublicIpWidgetView, maxChars: Int): String {
        val address = view.primary ?: return "–"
        return if (view.primaryFamily == IpFamily.V6) shortenIpv6(address, maxChars) else address
    }

    fun rowIcon(row: PublicIpRow): Int = when (row) {
        PublicIpRow.PROVIDER -> R.drawable.ic_widget_router
        PublicIpRow.IPV6 -> R.drawable.ic_widget_globe
        PublicIpRow.NETWORK -> R.drawable.ic_widget_link
    }

    fun rowLabel(row: PublicIpRow): String = context.getString(when (row) {
        PublicIpRow.PROVIDER -> R.string.ipwidget_row_provider
        PublicIpRow.IPV6 -> R.string.ipwidget_row_v6
        PublicIpRow.NETWORK -> R.string.ipwidget_row_network
    })

    fun rowValue(view: PublicIpWidgetView, row: PublicIpRow): String = when (row) {
        PublicIpRow.PROVIDER -> listOfNotNull(view.asn?.let { context.getString(R.string.ipwidget_asn, it.toString()) }, view.provider).joinToString(" · ")
        PublicIpRow.IPV6 -> view.v6 ?: "–"
        PublicIpRow.NETWORK -> network(view.network)
    }

    private fun network(kind: NetKind?): String = context.getString(when (kind) {
        NetKind.WIFI -> R.string.ipwidget_net_wifi
        NetKind.CELLULAR -> R.string.ipwidget_net_cellular
        NetKind.ETHERNET -> R.string.ipwidget_net_ethernet
        NetKind.VPN -> R.string.ipwidget_net_vpn
        NetKind.OTHER, null -> R.string.ipwidget_net_other
    })

    fun headline(view: PublicIpWidgetView): String = context.getString(when (view.state) {
        PublicIpWidgetState.LOOKUP_OFF -> R.string.ipwidget_off
        PublicIpWidgetState.LOCKSCREEN -> R.string.ipwidget_title
        PublicIpWidgetState.NO_DATA -> R.string.ipwidget_no_data
        PublicIpWidgetState.FAILED -> R.string.ipwidget_failed
        PublicIpWidgetState.READY -> R.string.ipwidget_title
    })

    fun emptyDetail(view: PublicIpWidgetView): String = when (view.state) {
        PublicIpWidgetState.LOOKUP_OFF -> context.getString(R.string.ipwidget_off_detail)
        PublicIpWidgetState.LOCKSCREEN -> context.getString(R.string.ipwidget_locked)
        PublicIpWidgetState.FAILED -> view.failedAtMs?.let(::failedAt) ?: context.getString(R.string.ipwidget_tap)
        else -> context.getString(R.string.ipwidget_tap)
    }

    fun failedAt(atMs: Long): String = context.getString(R.string.ipwidget_failed_at, DateFormat.getInstanceForSkeleton("jm", locale).format(Date(atMs)))

    /** One TalkBack sentence: full addresses, provider, network; nothing on the lock screen. */
    fun summary(view: PublicIpWidgetView): String {
        if (view.state != PublicIpWidgetState.READY) return context.getString(R.string.ipwidget_summary, headline(view) + ". " + emptyDetail(view))
        val parts = listOfNotNull(view.primary, view.v6, rowValue(view, PublicIpRow.PROVIDER).ifEmpty { null },
            view.network?.let(::network), view.failedAtMs?.let(::failedAt))
        return context.getString(R.string.ipwidget_summary, parts.joinToString(". "))
    }
}
