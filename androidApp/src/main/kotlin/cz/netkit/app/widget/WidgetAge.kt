package cz.netkit.app.widget

import android.text.format.DateUtils
import android.widget.RemoteViews
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.glance.LocalContext
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.text.Text
import cz.netkit.app.R
import cz.netkit.app.netstatus.LocalStaticAge
import cz.netkit.app.netstatus.netStatusChronometerBase

/**
 * Live age of one value ("před 12:05"): a RemoteViews Chronometer counting from [atMs] on the home screen without
 * redraws, the same as Stav sítě (layout `netstatus_age`). Previews ([LocalStaticAge]) get a fixed text instead.
 * [format] has one `%s` for the elapsed time. [atMs] is always the time of the shown value itself (review of S1).
 */
@Composable
fun WidgetLiveAge(atMs: Long, nowMs: Long, elapsedNowMs: Long, palette: WidgetPalette, @StringRes format: Int = R.string.netstatus_age_format) {
    val context = LocalContext.current
    val pattern = context.getString(format)
    if (LocalStaticAge.current) {
        Text(String.format(pattern, DateUtils.formatElapsedTime((nowMs - atMs).coerceAtLeast(0) / 1000)),
            style = widgetText(palette.muted, WidgetType.small), maxLines = 1)
        return
    }
    val views = RemoteViews(context.packageName, R.layout.netstatus_age).apply {
        setChronometer(R.id.netstatus_age, netStatusChronometerBase(atMs, nowMs, elapsedNowMs), pattern, true)
        applyMutedTextColor(context, this, R.id.netstatus_age, palette)
    }
    AndroidRemoteViews(views)
}
