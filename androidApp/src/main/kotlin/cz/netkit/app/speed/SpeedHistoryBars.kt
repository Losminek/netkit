package cz.netkit.app.speed

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import cz.netkit.app.R
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.chart.niceMax
import cz.netkit.shared.speed.SpeedRecord
import kotlin.math.roundToInt

internal fun List<SpeedRecord>.firstSpeedReading() = firstOrNull { it.downloadMbps != null || it.uploadMbps != null }

internal data class HistoryBars(val download: Double?, val upload: Double?)

/** At most one pair per time interval. Missing directions stay absent even in a partial run. */
internal fun historyBars(history: List<SpeedRecord>): List<HistoryBars?> {
    if (history.isEmpty()) return emptyList()
    val start = history.minOf { it.timestampMs }
    val span = history.maxOf { it.timestampMs } - start
    val slots = if (span == 0L) 1 else history.size
    val groups = history.groupBy {
        if (span == 0L) 0 else ((it.timestampMs - start).toDouble() / span * (slots - 1)).roundToInt()
    }
    return List(slots) { index ->
        groups[index]?.let { records ->
            HistoryBars(records.mapNotNull { it.downloadMbps }.maxOrNull(), records.mapNotNull { it.uploadMbps }.maxOrNull())
        }
    }
}

@Composable
internal fun SpeedHistoryBars(history: List<SpeedRecord>) {
    val colors = NetKitTheme.colors
    val bars = remember(history) { historyBars(history) }
    val peak = bars.filterNotNull().maxOfOrNull { maxOf(it.download ?: 0.0, it.upload ?: 0.0) } ?: return
    val axisMax = niceMax((peak * 1.15).toFloat())
    Text(stringResource(R.string.visual_history_axis), style = NetKitType.label, color = colors.muted)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Column(Modifier.height(84.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(mbpsText(axisMax.toDouble()), style = NetKitType.label, color = colors.muted)
            Text("0", style = NetKitType.label, color = colors.muted)
        }
        Canvas(Modifier.weight(1f).height(84.dp)) {
            val slot = size.width / bars.size
            val width = (slot * .32f).coerceAtMost(18.dp.toPx())
            for (y in listOf(0f, size.height / 2, size.height)) {
                drawLine(colors.divider, Offset(0f, y), Offset(size.width, y))
            }
            bars.forEachIndexed { index, pair ->
                val center = (index + .5f) * slot
                pair?.download?.let {
                    val height = it.toFloat() / axisMax * size.height
                    drawRect(colors.info, Offset(center - width, size.height - height), Size(width, height))
                }
                pair?.upload?.let {
                    val height = it.toFloat() / axisMax * size.height
                    if (height > 0f) drawRect(colors.violet, Offset(center + 1.dp.toPx(), size.height - height),
                        Size(width, height), style = Stroke(width = 1.dp.toPx()))
                }
            }
        }
    }
    val start = history.minOf { it.timestampMs }
    val end = history.maxOf { it.timestampMs }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(historyTime(start), Modifier.weight(1f), style = NetKitType.label, color = colors.muted)
        if (start != end) Text(historyTime(end), Modifier.weight(1f), style = NetKitType.label, color = colors.muted,
            textAlign = androidx.compose.ui.text.style.TextAlign.End)
    }
}
