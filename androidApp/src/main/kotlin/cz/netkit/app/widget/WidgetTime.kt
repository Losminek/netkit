package cz.netkit.app.widget

import android.content.Context
import android.text.format.DateUtils

/**
 * Absolute date and time of a value shown in a widget without periodic updates (zadání 55 S4, revize): a relative
 * age ("5 min ago") is turned into text only when the widget is drawn and would stay there unchanged, possibly for
 * days. Numeric date without the year plus time in the user's locale and 12/24 h setting, e.g. "2. 12. 14:05".
 */
internal fun widgetStamp(context: Context, timeMs: Long): String = DateUtils.formatDateTime(context, timeMs,
    DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_NUMERIC_DATE or DateUtils.FORMAT_NO_YEAR)
