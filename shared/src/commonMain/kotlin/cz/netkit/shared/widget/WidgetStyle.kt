package cz.netkit.shared.widget

import cz.netkit.shared.cellular.CellQuality
import cz.netkit.shared.wifi.SignalQuality

/*
 * Common base of all NetKit home-screen widgets (zadání 55, D33 §2 a §8). Pure model: the Android layer
 * stores [WidgetStyleConfig] per appWidgetId, resolves its colours from the theme tokens and picks the
 * layout by [widgetSizeClass]. Nothing here knows Glance or Android.
 */

/** Widget style (D33 §2). [id] is the stored form; never rename it. */
enum class WidgetStyle(val id: String) {
    /** Material You (dynamic colours from the wallpaper) where the launcher supports them (API 31+), else the NetKit palette by day/night. */
    SYSTEM("system"),
    /** Dark NetKit palette regardless of the system mode. */
    DARK("dark"),
    /** Light NetKit palette regardless of the system mode. */
    LIGHT("light"),
    /** "Glass": the day/night surface at [WidgetStyleConfig.opacityPercent] over the wallpaper. */
    GLASS("glass"),
}

const val WIDGET_OPACITY_STEP = 10
const val WIDGET_OPACITY_DEFAULT = 60

/** Opacity rounded to the nearest step of [WIDGET_OPACITY_STEP] inside 0–100 %. */
fun normalizedWidgetOpacity(percent: Int): Int =
    ((percent.coerceIn(0, 100) + WIDGET_OPACITY_STEP / 2) / WIDGET_OPACITY_STEP) * WIDGET_OPACITY_STEP

/** Style of one widget. [opacityPercent] only matters for [WidgetStyle.GLASS]; it is always normalised. */
class WidgetStyleConfig(style: WidgetStyle = WidgetStyle.SYSTEM, opacityPercent: Int = WIDGET_OPACITY_DEFAULT) {
    val style: WidgetStyle = style
    val opacityPercent: Int = normalizedWidgetOpacity(opacityPercent)

    /** Alpha of the widget background: 1 for opaque styles, opacity/100 for glass. */
    val backgroundAlpha: Float get() = if (style == WidgetStyle.GLASS) opacityPercent / 100f else 1f

    fun copy(style: WidgetStyle = this.style, opacityPercent: Int = this.opacityPercent) = WidgetStyleConfig(style, opacityPercent)

    override fun equals(other: Any?) = other is WidgetStyleConfig && other.style == style && other.opacityPercent == opacityPercent
    override fun hashCode() = style.hashCode() * 31 + opacityPercent
    override fun toString() = "WidgetStyleConfig($style, $opacityPercent %)"
}

/** Stored form "style:opacity", e.g. `glass:60`. */
fun encodeWidgetStyle(config: WidgetStyleConfig): String = "${config.style.id}:${config.opacityPercent}"

/** Strict decode of [encodeWidgetStyle]; anything else (missing, foreign, damaged) is the default style. */
fun decodeWidgetStyle(text: String?): WidgetStyleConfig {
    if (text == null || text.length > 16) return WidgetStyleConfig()
    val parts = text.split(':')
    if (parts.size != 2) return WidgetStyleConfig()
    val style = WidgetStyle.entries.firstOrNull { it.id == parts[0] } ?: return WidgetStyleConfig()
    val opacity = parts[1].takeIf { p -> p.isNotEmpty() && p.length <= 3 && p.all { it in '0'..'9' } }?.toInt()
        ?.takeIf { it in 0..100 } ?: return WidgetStyleConfig()
    return WidgetStyleConfig(style, opacity)
}

/** Semantic colour of a value or a chip; the Android layer maps it to the style's tokens (ok/warn/err/accent). */
enum class WidgetTone { GOOD, FAIR, POOR, NEUTRAL, ACCENT, ERROR }

/** Wi-Fi RSSI quality → tone (excellent and good share the green). */
fun widgetTone(quality: SignalQuality): WidgetTone = when (quality) {
    SignalQuality.EXCELLENT, SignalQuality.GOOD -> WidgetTone.GOOD
    SignalQuality.FAIR -> WidgetTone.FAIR
    SignalQuality.POOR -> WidgetTone.POOR
    SignalQuality.UNKNOWN -> WidgetTone.NEUTRAL
}

/** Mobile signal quality → tone. */
fun widgetTone(quality: CellQuality): WidgetTone = when (quality) {
    CellQuality.EXCELLENT, CellQuality.GOOD -> WidgetTone.GOOD
    CellQuality.FAIR -> WidgetTone.FAIR
    CellQuality.POOR -> WidgetTone.POOR
    CellQuality.NONE -> WidgetTone.NEUTRAL
}

/**
 * Layout classes by the placed size (launcher cells, D33 §5). Each class is drawn for its own minimum size
 * ([WIDGET_SIZE_BREAKPOINTS]) and must fill it without an empty half.
 */
enum class WidgetSizeClass { SMALL, WIDE, SQUARE, LARGE, TALL }

/**
 * Minimum size in dp of each class: 2×1, 4×1, 2×2, 4×2, 4×3 on a typical launcher grid (2 cells ≈ 130 dp
 * high, 3 cells ≈ 200 dp). A layout is designed to fit its own minimum completely.
 */
val WIDGET_SIZE_BREAKPOINTS: Map<WidgetSizeClass, Pair<Int, Int>> = linkedMapOf(
    WidgetSizeClass.SMALL to (100 to 40),
    WidgetSizeClass.WIDE to (240 to 40),
    WidgetSizeClass.SQUARE to (100 to 130),
    WidgetSizeClass.LARGE to (240 to 130),
    WidgetSizeClass.TALL to (240 to 200),
)

/** Class of a placed widget of [widthDp] × [heightDp]: the largest class whose minimum fits (narrow and tall stays square). */
fun widgetSizeClass(widthDp: Float, heightDp: Float): WidgetSizeClass {
    fun fits(c: WidgetSizeClass) = WIDGET_SIZE_BREAKPOINTS.getValue(c).let { (w, h) -> widthDp >= w && heightDp >= h }
    return listOf(WidgetSizeClass.TALL, WidgetSizeClass.LARGE, WidgetSizeClass.SQUARE, WidgetSizeClass.WIDE)
        .firstOrNull(::fits) ?: WidgetSizeClass.SMALL
}

/** How many secondary rows a layout class has room for (below the header and the main value; 4×1 inline in its second line). */
fun widgetSecondaryRows(size: WidgetSizeClass): Int = when (size) {
    WidgetSizeClass.SMALL -> 0
    WidgetSizeClass.WIDE -> 2
    WidgetSizeClass.SQUARE -> 1
    WidgetSizeClass.LARGE -> 3
    WidgetSizeClass.TALL -> 4
}
