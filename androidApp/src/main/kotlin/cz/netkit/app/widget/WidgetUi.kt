package cz.netkit.app.widget

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceModifier
import androidx.glance.GlanceTheme
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.appWidgetBackground
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import android.content.res.Configuration
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.material3.ColorProviders
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontFamily
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import cz.netkit.app.R
import cz.netkit.app.ui.theme.DarkNetKitColors
import cz.netkit.app.ui.theme.LightNetKitColors
import cz.netkit.app.ui.theme.NetKitColors
import cz.netkit.app.ui.theme.netKitMaterialColorScheme
import cz.netkit.shared.widget.WidgetStyle
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.WidgetTone
import androidx.glance.color.ColorProvider as DayNightColorProvider

/*
 * Shared Glance building blocks of every NetKit widget (zadání 55, D33 §2 a §8). A widget:
 *
 *   provideContent { WidgetTheme(style) { val p = widgetPalette(style); WidgetSurface(p, onClick, description) { … } } }
 *
 * and draws with [WidgetHeader], [WidgetValue], [QualityChip], [WidgetLine], [WidgetIconButton] and
 * [WidgetPrimaryButton]. All colours come from the NetKit tokens (Theme.kt) or, for the system style on
 * API 31+, from the launcher's dynamic Material You colours. Glance has no custom fonts: the widgets use
 * the system sans-serif and monospace (docs/design.md §11).
 */

/** Resolved colours of one widget drawing. Tones: [tone]/[toneSoft]. */
class WidgetPalette(
    val style: WidgetStyleConfig,
    val background: ColorProvider,
    val onBackground: ColorProvider,
    val muted: ColorProvider,
    /** Nested tile / chip background. */
    val container: ColorProvider,
    val accent: ColorProvider,
    val onAccent: ColorProvider,
    private val good: ColorProvider, private val fair: ColorProvider, private val poor: ColorProvider, private val error: ColorProvider,
    private val goodSoft: ColorProvider, private val fairSoft: ColorProvider, private val poorSoft: ColorProvider,
    private val errorSoft: ColorProvider, private val accentSoft: ColorProvider,
    /** Muted text colour for RemoteViews outside Glance (the live age Chronometer): day and night ARGB; null = layout default. */
    val mutedArgb: Pair<Int, Int>?,
) {
    fun tone(tone: WidgetTone): ColorProvider = when (tone) {
        WidgetTone.GOOD -> good
        WidgetTone.FAIR -> fair
        WidgetTone.POOR -> poor
        WidgetTone.ERROR -> error
        WidgetTone.ACCENT -> accent
        WidgetTone.NEUTRAL -> muted
    }

    fun toneSoft(tone: WidgetTone): ColorProvider = when (tone) {
        WidgetTone.GOOD -> goodSoft
        WidgetTone.FAIR -> fairSoft
        WidgetTone.POOR -> poorSoft
        WidgetTone.ERROR -> errorSoft
        WidgetTone.ACCENT -> accentSoft
        WidgetTone.NEUTRAL -> container
    }
}

private fun fixed(color: Color): ColorProvider = androidx.glance.unit.ColorProvider(color)
private fun dayNight(day: Color, night: Color): ColorProvider = DayNightColorProvider(day, night)

/** The same token from the light (day) and dark (night) palette. */
private inline fun token(pick: (NetKitColors) -> Color): ColorProvider = dayNight(pick(LightNetKitColors), pick(DarkNetKitColors))

/** Semantic tones never come from the wallpaper: green/amber/red stay recognisable (WCAG checked in Theme.kt). */
private class Tones(val good: ColorProvider, val fair: ColorProvider, val poor: ColorProvider, val error: ColorProvider,
                    val goodSoft: ColorProvider, val fairSoft: ColorProvider, val poorSoft: ColorProvider, val errorSoft: ColorProvider)

private fun tonesOf(colors: NetKitColors?) = if (colors != null) Tones(
    fixed(colors.ok), fixed(colors.warn), fixed(colors.err), fixed(colors.err),
    fixed(colors.okSoft), fixed(colors.warnSoft), fixed(colors.errSoft), fixed(colors.errSoft),
) else Tones(
    token { it.ok }, token { it.warn }, token { it.err }, token { it.err },
    token { it.okSoft }, token { it.warnSoft }, token { it.errSoft }, token { it.errSoft },
)

/** Glance theme for [style]: system = the launcher's dynamic colours on API 31+ (NetKit palette below 31). */
@Composable
fun WidgetTheme(style: WidgetStyleConfig, content: @Composable () -> Unit) {
    if (style.style == WidgetStyle.SYSTEM && Build.VERSION.SDK_INT >= 31) GlanceTheme(content = content)
    else GlanceTheme(colors = ColorProviders(light = netKitMaterialColorScheme(false), dark = netKitMaterialColorScheme(true)), content = content)
}

/** Colours of [style] (call inside [WidgetTheme]). */
@Composable
fun widgetPalette(style: WidgetStyleConfig): WidgetPalette = when (style.style) {
    WidgetStyle.SYSTEM -> {
        val c = GlanceTheme.colors
        val t = tonesOf(null)
        WidgetPalette(style, c.widgetBackground, c.onSurface, c.onSurfaceVariant, c.secondaryContainer, c.primary, c.onPrimary,
            t.good, t.fair, t.poor, t.error, t.goodSoft, t.fairSoft, t.poorSoft, t.errorSoft, c.primaryContainer, mutedArgb = null)
    }
    WidgetStyle.DARK, WidgetStyle.LIGHT -> {
        val k = if (style.style == WidgetStyle.DARK) DarkNetKitColors else LightNetKitColors
        val t = tonesOf(k)
        WidgetPalette(style, fixed(k.surface), fixed(k.text), fixed(k.muted), fixed(if (k.isDark) k.surface3 else k.surface2),
            fixed(k.accent), fixed(k.accentInk), t.good, t.fair, t.poor, t.error, t.goodSoft, t.fairSoft, t.poorSoft, t.errorSoft,
            fixed(k.accentSoft), mutedArgb = k.muted.toArgb() to k.muted.toArgb())
    }
    WidgetStyle.GLASS -> {
        // Dark glass with light text in both system modes (like the launcher's own labels over the wallpaper):
        // a glass that followed the system mode put dark text on a dark wallpaper in day mode (emulator, zadání 55).
        val k = DarkNetKitColors
        val t = tonesOf(k)
        WidgetPalette(style,
            background = fixed(k.surface.copy(alpha = style.backgroundAlpha)), onBackground = fixed(k.text), muted = fixed(k.muted),
            // A light veil reads on any wallpaper, also at 0 % background.
            container = fixed(k.text.copy(alpha = 0.14f)),
            accent = fixed(k.accent), onAccent = fixed(k.accentInk),
            good = t.good, fair = t.fair, poor = t.poor, error = t.error,
            goodSoft = t.goodSoft, fairSoft = t.fairSoft, poorSoft = t.poorSoft, errorSoft = t.errorSoft, accentSoft = fixed(k.accentSoft),
            mutedArgb = k.muted.toArgb() to k.muted.toArgb())
    }
}

/** Applies [WidgetPalette.mutedArgb] to a TextView of hand-made [views] (Chronometer); system style keeps the layout colour. */
fun applyMutedTextColor(context: Context, views: RemoteViews, viewId: Int, palette: WidgetPalette) {
    val (day, night) = palette.mutedArgb ?: return
    if (Build.VERSION.SDK_INT >= 31) views.setColorInt(viewId, "setTextColor", day, night)
    else views.setTextColor(viewId, if ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) night else day)
}

/** Type scale of the widgets (design.md §11): system sans-serif, tabular figures are not available in RemoteViews. */
object WidgetType {
    val hero = 30.sp
    val value = 20.sp
    val title = 14.sp
    val body = 13.sp
    val label = 12.sp
    val small = 11.sp
}

fun widgetText(color: ColorProvider, size: TextUnit, weight: FontWeight = FontWeight.Normal, mono: Boolean = false) =
    TextStyle(color = color, fontSize = size, fontWeight = weight, fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif)

/** Outer padding of every widget; inner tiles use [WIDGET_INNER_RADIUS] (system radius − padding on a typical launcher). */
val WIDGET_PADDING: Dp = 12.dp
val WIDGET_INNER_RADIUS: Dp = 10.dp
/** Minimum touch target (TalkBack, Material). */
val WIDGET_TOUCH: Dp = 48.dp

/**
 * Root of a widget: background of the style, the system widget corner radius (API 31+), click on the body and
 * one TalkBack summary for the whole widget.
 */
@SuppressLint("InlinedApi") // system_app_widget_background_radius exists from API 31; Glance ignores the radius below.
@Composable
fun WidgetSurface(palette: WidgetPalette, onClick: Action?, description: String, padding: Dp = WIDGET_PADDING,
                  verticalPadding: Dp = padding,
                  content: @Composable () -> Unit) {
    var modifier = GlanceModifier.fillMaxSize().appWidgetBackground().background(palette.background)
        .cornerRadius(android.R.dimen.system_app_widget_background_radius)
        .semantics { contentDescription = description }
    if (onClick != null) modifier = modifier.clickable(onClick)
    Box(modifier.padding(horizontal = padding, vertical = verticalPadding)) { content() }
}

/** Icon tile + title (+ subtitle) + optional trailing action. */
@Composable
fun WidgetHeader(@DrawableRes icon: Int, title: String, palette: WidgetPalette, iconTint: ColorProvider = palette.accent,
                 subtitle: String? = null, trailing: (@Composable () -> Unit)? = null) {
    Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        WidgetIconTile(icon, iconTint, palette)
        Spacer(GlanceModifier.width(8.dp))
        Column(GlanceModifier.defaultWeight()) {
            Text(title, style = widgetText(palette.onBackground, WidgetType.title, FontWeight.Bold), maxLines = 1)
            subtitle?.let { Text(it, style = widgetText(palette.muted, WidgetType.small), maxLines = 1) }
        }
        trailing?.invoke()
    }
}

/** 28 dp rounded tile with a tinted glyph (header, rows of the large layouts). */
@Composable
fun WidgetIconTile(@DrawableRes icon: Int, tint: ColorProvider, palette: WidgetPalette, size: Dp = 28.dp) {
    Box(GlanceModifier.size(size).background(palette.container).cornerRadius(WIDGET_INNER_RADIUS), contentAlignment = Alignment.Center) {
        Image(ImageProvider(icon), contentDescription = null, modifier = GlanceModifier.size(size * 0.6f), colorFilter = ColorFilter.tint(tint))
    }
}

/** The main value (e.g. "−58" + "dBm") in the tone colour. */
@Composable
fun WidgetValue(value: String, unit: String?, color: ColorProvider, palette: WidgetPalette, size: TextUnit = WidgetType.hero) {
    Row(verticalAlignment = Alignment.Bottom) {
        Text(value, style = widgetText(color, size, FontWeight.Bold), maxLines = 1)
        unit?.let {
            Spacer(GlanceModifier.width(3.dp))
            Text(it, style = widgetText(palette.muted, WidgetType.label, FontWeight.Medium), maxLines = 1,
                modifier = GlanceModifier.padding(bottom = if (size >= WidgetType.hero) 5.dp else 2.dp))
        }
    }
}

/** Quality chip: colour AND text (never colour alone). */
@Composable
fun QualityChip(text: String, tone: WidgetTone, palette: WidgetPalette) {
    Row(GlanceModifier.background(palette.toneSoft(tone)).cornerRadius(8.dp).padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Image(ImageProvider(cz.netkit.app.R.drawable.ic_widget_dot), contentDescription = null, modifier = GlanceModifier.size(8.dp),
            colorFilter = ColorFilter.tint(palette.tone(tone)))
        Spacer(GlanceModifier.width(4.dp))
        Text(text, style = widgetText(palette.tone(tone), WidgetType.small, FontWeight.Bold), maxLines = 1)
    }
}

/** Secondary row: glyph, muted label, value (optionally monospace for addresses). */
@Composable
fun WidgetLine(@DrawableRes icon: Int?, label: String?, value: String, palette: WidgetPalette, mono: Boolean = false,
               valueColor: ColorProvider = palette.onBackground, modifier: GlanceModifier = GlanceModifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        icon?.let {
            Image(ImageProvider(it), contentDescription = null, modifier = GlanceModifier.size(14.dp), colorFilter = ColorFilter.tint(palette.muted))
            Spacer(GlanceModifier.width(6.dp))
        }
        label?.let {
            Text(it, style = widgetText(palette.muted, WidgetType.label), maxLines = 1)
            Spacer(GlanceModifier.width(6.dp))
        }
        Text(value, style = widgetText(valueColor, WidgetType.body, FontWeight.Medium, mono), maxLines = 1)
    }
}

/** A tile of the 2-column grid (4×2, 4×3): label above value, rounded container. */
@Composable
fun RowScope.WidgetTile(@DrawableRes icon: Int, label: String, value: String, palette: WidgetPalette, mono: Boolean = false,
                        valueColor: ColorProvider = palette.onBackground) {
    Column(GlanceModifier.defaultWeight().background(palette.container).cornerRadius(WIDGET_INNER_RADIUS).padding(horizontal = 8.dp, vertical = 5.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(ImageProvider(icon), contentDescription = null, modifier = GlanceModifier.size(12.dp), colorFilter = ColorFilter.tint(palette.muted))
            Spacer(GlanceModifier.width(4.dp))
            Text(label, style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        }
        Text(value, style = widgetText(valueColor, WidgetType.body, FontWeight.Bold, mono), maxLines = 1)
    }
}

/**
 * Round icon action. [size] is the drawn circle; the clickable area around it is always at least 48 dp
 * ([WIDGET_TOUCH]), so a smaller circle in a tight header keeps the touch target.
 */
@Composable
fun WidgetIconButton(@DrawableRes icon: Int, description: String, action: Action?, palette: WidgetPalette, filled: Boolean = false,
                     size: Dp = WIDGET_TOUCH) {
    val bg = if (filled) palette.accent else palette.container
    val fg = if (filled) palette.onAccent else palette.onBackground
    var touch = GlanceModifier.size(if (size < WIDGET_TOUCH) WIDGET_TOUCH else size).semantics { contentDescription = description }
    if (action != null) touch = touch.clickable(action)
    Box(touch, contentAlignment = Alignment.Center) {
        // Draw the oval itself: RemoteViews preview hosts may ignore clipping on a solid background.
        Image(ImageProvider(cz.netkit.app.R.drawable.widget_preview_power), contentDescription = null,
            modifier = GlanceModifier.size(size), colorFilter = ColorFilter.tint(bg))
        Image(ImageProvider(icon), contentDescription = null, modifier = GlanceModifier.size(size * 0.46f), colorFilter = ColorFilter.tint(fg))
    }
}

/** Prominent action ("Probudit"): accent pill with a glyph, at least 48 dp high. */
@Composable
fun WidgetPrimaryButton(text: String, @DrawableRes icon: Int, action: Action?, palette: WidgetPalette, enabled: Boolean = true,
                        modifier: GlanceModifier = GlanceModifier) {
    val bg = if (enabled) palette.accent else palette.container
    val fg = if (enabled) palette.onAccent else palette.muted
    var base = modifier.height(WIDGET_TOUCH).cornerRadius(WIDGET_TOUCH / 2).background(bg)
    if (action != null) base = base.clickable(action)
    Row(base.padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalAlignment = Alignment.CenterHorizontally) {
        Image(ImageProvider(icon), contentDescription = null, modifier = GlanceModifier.size(18.dp), colorFilter = ColorFilter.tint(fg))
        Spacer(GlanceModifier.width(8.dp))
        Text(text, style = widgetText(fg, WidgetType.title, FontWeight.Bold), maxLines = 1)
    }
}

/** "+N další v aplikaci" under a list that did not fit (WoL, SSH). */
fun widgetListMore(context: Context, count: Int): String =
    context.resources.getQuantityString(R.plurals.widget_list_more, count, count)
