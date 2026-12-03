package cz.netkit.shared.widget

/*
 * List layout of the action widgets (zadání 55 S4: WoL – více zařízení, SSH, Dostupnost cílů). Their rows are
 * actions (≥ 48 dp touch target) or status lines; how many fit depends on the drawn height. The widgets add a few
 * height steps to [WIDGET_SIZE_BREAKPOINTS] ([WIDGET_LIST_EXTRA_BREAKPOINTS]) so a 2-cell or 3-cell placement gets
 * as many rows as really fit, and the rows share the remaining height by weight (no empty half).
 */

/** Extra Glance breakpoints (width × height dp) of list widgets, between the 2-cell and 3-cell classes. */
val WIDGET_LIST_EXTRA_BREAKPOINTS: List<Pair<Int, Int>> = listOf(100 to 180, 240 to 180, 100 to 250, 240 to 250)

/** All breakpoints of a list widget: the common classes plus [WIDGET_LIST_EXTRA_BREAKPOINTS]. */
val WIDGET_LIST_BREAKPOINTS: List<Pair<Int, Int>> = WIDGET_SIZE_BREAKPOINTS.values.toList() + WIDGET_LIST_EXTRA_BREAKPOINTS

/** Minimum height of one tappable row (Material touch target). */
const val WIDGET_ROW_DP = 48

/** Height of the optional header (icon tile 28 dp + gap). */
const val WIDGET_LIST_HEADER_DP = 34

/**
 * What a list widget of [heightDp] (the drawn breakpoint height) shows for [count] items:
 * [rows] items of at least [rowDp] each, [header] only when it fits after all rows, [overflow] = items left out
 * (the widget then says "+N" and its tap opens the app with the full list).
 */
data class WidgetListLayout(val rows: Int, val header: Boolean, val overflow: Int)

fun widgetListLayout(heightDp: Float, count: Int, paddingDp: Int = 8, rowDp: Int = WIDGET_ROW_DP,
                     headerDp: Int = WIDGET_LIST_HEADER_DP): WidgetListLayout {
    val items = count.coerceAtLeast(0)
    val available = heightDp - 2 * paddingDp
    val fit = (available / rowDp).toInt().coerceAtLeast(1)
    val rows = minOf(items, fit)
    val header = rows == items && available - rows * rowDp >= headerDp
    return WidgetListLayout(rows, header, items - rows)
}
