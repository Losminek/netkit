package cz.netkit.app.wifi

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import cz.netkit.app.R
import cz.netkit.app.overview.signed
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.theme.NetKitColors
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.wifi.BandSpectrum
import cz.netkit.shared.wifi.ChannelHealth
import cz.netkit.shared.wifi.ChannelHealthEntry
import cz.netkit.shared.wifi.SpectrumAxis
import cz.netkit.shared.wifi.SpectrumTrace
import cz.netkit.shared.wifi.WIFI_CHART_AP_LIMIT
import cz.netkit.shared.wifi.PinnedAccessPoint
import cz.netkit.shared.wifi.spectrumSelection
import kotlin.math.floor

/** Visible dBm range of the spectrum chart; peaks outside are clamped to the edge. */
private const val SPECTRUM_FLOOR_DBM = -95
private const val SPECTRUM_CEILING_DBM = -30
private val SPECTRUM_DBM_TICKS = listOf(-50, -70, -90)

/**
 * Traces drawn with the six-colour palette without pins: the connected AP first (so it always
 * gets the accent colour), then the strongest others up to [WIFI_CHART_AP_LIMIT]. With pins
 * use [spectrumSelection] (connected → pinned → strongest). Colour and marker shape follow the
 * position in this list; the AP list reuses the same colours.
 */
internal fun spectrumDrawnTraces(traces: List<SpectrumTrace>): List<SpectrumTrace> = spectrumSelection(traces).drawn

/** 20 MHz channels of the axis lying fully inside each shape (bonded span), e.g. 36–48 for 80 MHz. */
private fun spannedChannels(trace: SpectrumTrace, axis: SpectrumAxis): List<List<Int>> = trace.shapes.map { shape ->
    axis.ticks.filter { it.frequencyMhz - 10.0 >= shape.lowerMhz - 0.5 && it.frequencyMhz + 10.0 <= shape.upperMhz + 0.5 }
        .map { it.channel }
}

/**
 * Axis label indices to draw from left-aligned [starts] and [widths] (ascending). The first and
 * the last label are always drawn; an inner one is skipped when it would come closer than [gap]
 * to the previous drawn label or to the last one.
 */
internal fun spectrumAxisLabelIndices(starts: List<Float>, widths: List<Float>, gap: Float): List<Int> {
    require(starts.size == widths.size)
    if (starts.size <= 1) return starts.indices.toList()
    val last = starts.lastIndex
    val drawn = mutableListOf(0)
    var end = starts[0] + widths[0]
    for (index in 1 until last) {
        if (starts[index] < end + gap || starts[index] + widths[index] + gap > starts[last]) continue
        drawn += index
        end = starts[index] + widths[index]
    }
    return drawn + last
}

/** "šířka 40 MHz, střed neznámý" for a bonded AP whose shape covers only the primary 20 MHz. */
@Composable internal fun centerUnknownNote(trace: SpectrumTrace): String? = trace.accessPoint.widthMhz
    ?.takeIf { trace.centerUnknown }?.let { stringResource(R.string.wifi_width_center_unknown, it) }

/** Channel summary for screen readers: primary channel, bonded span when wider than 20 MHz, width. */
@Composable private fun spectrumChannelText(trace: SpectrumTrace, axis: SpectrumAxis): String {
    val ap = trace.accessPoint
    val span = spannedChannels(trace, axis).filter { it.size > 1 }.joinToString(" + ") { "${it.first()}–${it.last()}" }
    val width = centerUnknownNote(trace) ?: ap.widthMhz?.let {
        if (ap.is80Plus80) stringResource(R.string.wifi_width_80_plus_80) else stringResource(R.string.wifi_width_mhz, it)
    }
    return listOfNotNull(stringResource(R.string.wifi_spectrum_channel_short, trace.primaryChannel),
        span.ifBlank { null }, width).joinToString(" · ")
}

internal fun BandSpectrum.strongestTrace(): SpectrumTrace? = traces.maxByOrNull { it.accessPoint.rssiDbm }

/**
 * Spectrum card of one band (prototype `vSpectrum`): AP trapezoids on a real-frequency axis
 * drawn directly on the card, band gaps in `surface2`, `divider` grid, `muted` labels, the
 * connected AP with a bolder outline and fill. Legend = marker swatch + SSID.
 * Visualisation of scan results, not an RF measurement (explained in the screen's InfoNote).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun SpectrumPanel(spectrum: BandSpectrum, bandName: String, drawn: List<SpectrumTrace>,
    pinnedKeys: Set<String> = emptySet(), missingPins: List<PinnedAccessPoint> = emptyList(), onUnpin: ((String) -> Unit)? = null) {
    val colors = NetKitTheme.colors
    val palette = wifiChartPalette(colors)
    val axis = spectrum.axis
    val connectedIndex = drawn.indexOfFirst { it.accessPoint.isCurrent }
    val hidden = spectrum.traces.size - drawn.size
    val hiddenName = stringResource(R.string.wifi_hidden_network)
    val traceLines = drawn.mapIndexed { index, trace ->
        val line = stringResource(R.string.wifi_spectrum_trace_description, index + 1, trace.accessPoint.ssid ?: hiddenName,
            spectrumChannelText(trace, axis), signed(trace.peakDbm))
        val marked = if (trace.key in pinnedKeys) "$line · ${stringResource(R.string.wifi_pinned_tag)}" else line
        if (trace.accessPoint.isCurrent) stringResource(R.string.wifi_spectrum_trace_connected, marked) else marked
    }
    val missingLines = missingPins.map { stringResource(R.string.wifi_pin_missing, it.ssid ?: hiddenName) }
    val outOfBand = if (axis.ticks.any { it.outOfBand && it.channel == 14 }) stringResource(R.string.wifi_spectrum_channel14_out_of_band) else null
    val strongest = spectrum.strongestTrace()?.let { trace ->
        stringResource(R.string.a11y_strongest, trace.accessPoint.ssid ?: hiddenName, trace.primaryChannel, signed(trace.accessPoint.rssiDbm))
    }
    val description = (listOfNotNull(stringResource(R.string.wifi_spectrum_description, bandName, spectrum.traces.size, drawn.size,
        signed(SPECTRUM_FLOOR_DBM), signed(SPECTRUM_CEILING_DBM)), strongest, outOfBand) + traceLines + missingLines).joinToString("\n")
    SectionCard(stringResource(R.string.wifi_spectrum_chart_title),
        meta = stringResource(R.string.wifi_spectrum_chart_meta, spectrum.traces.size)) {
        SpectrumCanvas(axis, drawn, connectedIndex, palette,
            Modifier.fillMaxWidth().height(200.dp).semantics { contentDescription = description })
        if (drawn.isEmpty()) Text(stringResource(R.string.wifi_no_band_data), style = NetKitType.label, color = colors.muted)
        else FlowRow(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            drawn.forEachIndexed { index, trace ->
                SpectrumLegendItem(index, trace, Color(palette.series[index]), hiddenName, pinned = trace.key in pinnedKeys)
            }
            if (hidden > 0) Text(stringResource(R.string.wifi_spectrum_more, hidden), style = NetKitType.label, color = colors.muted)
        }
        // Pinned APs absent from the newest scan: named, no marker (nothing is drawn for them), and
        // unpinnable here — they have no list row, and would otherwise block the limit of 3 pins.
        missingPins.forEachIndexed { index, pin ->
            MissingPinRow(missingLines[index], pin.ssid ?: hiddenName, onUnpin?.let { unpin -> { unpin(pin.bssid) } })
        }
    }
}

@Composable private fun MissingPinRow(text: String, name: String, onUnpin: (() -> Unit)?) {
    val colors = NetKitTheme.colors
    Row(Modifier.fillMaxWidth().testTag("wifi_pin_missing"), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(text, Modifier.weight(1f), style = NetKitType.label, color = colors.muted)
        if (onUnpin != null) {
            val label = stringResource(R.string.wifi_unpin_named, name)
            NeutralButton(stringResource(R.string.wifi_unpin), onUnpin,
                Modifier.testTag("wifi_pin_missing_unpin").semantics { contentDescription = label }, small = true)
        }
    }
}

/**
 * One legend entry: marker + SSID, and under it the "centre unknown" note. The note sits on its
 * own line so a long SSID or a large font scale cannot squeeze it to zero width (Codex review P2);
 * the SSID is one line with an ellipsis. The marker is centred on the SSID line.
 */
@Composable internal fun SpectrumLegendItem(index: Int, trace: SpectrumTrace, color: Color, hiddenName: String, pinned: Boolean = false) {
    val colors = NetKitTheme.colors
    val connected = trace.accessPoint.isCurrent
    val name = trace.accessPoint.ssid ?: hiddenName
    val lineHeight = with(LocalDensity.current) { NetKitType.label.lineHeight.toDp() }
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.height(lineHeight), contentAlignment = Alignment.Center) { MarkerGlyph(index, color) }
        Column {
            Text(if (connected) stringResource(R.string.wifi_spectrum_trace_connected, name) else name,
                style = if (connected) NetKitType.label.copy(fontWeight = FontWeight.SemiBold) else NetKitType.label,
                color = if (connected) colors.text else colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            centerUnknownNote(trace)?.let { Text(it, style = NetKitType.label, color = colors.muted) }
            if (pinned) Text(stringResource(R.string.wifi_pinned_tag), Modifier.testTag("wifi_legend_pinned"),
                style = NetKitType.label, color = colors.accent)
        }
    }
}

/** Marker of trace [index] (legend, and vlna 6 V3 the AP row), the same shape as on the chart peak. */
@Composable internal fun MarkerGlyph(index: Int, color: Color) {
    Canvas(Modifier.size(12.dp)) { drawWifiMarker(index, color, Offset(size.width / 2, size.height / 2), 4.dp.toPx()) }
}

@Composable private fun SpectrumCanvas(
    axis: SpectrumAxis, traces: List<SpectrumTrace>, connectedIndex: Int, palette: WifiChartPalette, modifier: Modifier,
) {
    val colors = NetKitTheme.colors
    val measurer = rememberTextMeasurer()
    // docs/design.md §6: axis labels `muted` 11.
    val labelStyle = NetKitType.label.copy(fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = colors.muted)
    // Out-of-band channel (2.4 GHz channel 14): same label, muted further.
    val peakStyle = NetKitType.label.copy(color = colors.text)
    val outOfBandLabelStyle = labelStyle.copy(color = colors.dim)
    val tickColor = Color(palette.axis)
    Canvas(modifier) {
        val yLabels = SPECTRUM_DBM_TICKS.associateWith { measurer.measure(signed(it), labelStyle) }
        val sample = measurer.measure("000", labelStyle)
        val left = (yLabels.values.maxOf { it.size.width }).toFloat() + 8.dp.toPx()
        val top = 8.dp.toPx() + measurer.measure("M", peakStyle).size.height
        val right = size.width
        val bottom = size.height - sample.size.height - 8.dp.toPx()
        val plotWidth = (right - left).coerceAtLeast(1f)
        val plotHeight = (bottom - top).coerceAtLeast(1f)
        fun x(mhz: Double) = left + (axis.fraction(mhz) * plotWidth).toFloat()
        fun y(dbm: Int) = top + (SPECTRUM_CEILING_DBM - dbm.coerceIn(SPECTRUM_FLOOR_DBM, SPECTRUM_CEILING_DBM)).toFloat() /
            (SPECTRUM_CEILING_DBM - SPECTRUM_FLOOR_DBM) * plotHeight

        // Frequency ranges without any listed channel keep their real width and are shaded,
        // and so is the range outside the permitted band (2.4 GHz above 2483.5 MHz).
        (axis.gaps + axis.outOfBand).forEach { gap ->
            drawRect(colors.surface2, Offset(x(gap.lowerMhz), top), Size(x(gap.upperMhz) - x(gap.lowerMhz), plotHeight))
        }
        SPECTRUM_DBM_TICKS.forEach { dbm ->
            val ty = y(dbm)
            drawLine(colors.divider, Offset(left, ty), Offset(right, ty), 1.dp.toPx())
            val label = yLabels.getValue(dbm)
            drawText(label, topLeft = Offset(left - 8.dp.toPx() - label.size.width, ty - label.size.height / 2f))
        }
        drawLine(colors.divider, Offset(left, bottom), Offset(right, bottom), 1.dp.toPx())

        clipRect(left, top, right, bottom) {
            // Weakest first so stronger traces stay on top; the connected AP is drawn last.
            traces.indices.sortedWith(compareBy<Int> { it == connectedIndex }.thenBy { traces[it].peakDbm }).forEach { index ->
                val trace = traces[index]
                val color = Color(palette.series[index])
                val connected = index == connectedIndex
                val peak = y(trace.peakDbm)
                val floor = bottom + 1.dp.toPx()
                trace.shapes.forEach { shape ->
                    fun Path.trapezoid() = apply {
                        moveTo(x(shape.lowerMhz), floor)
                        lineTo(x(shape.plateauLowerMhz), peak)
                        lineTo(x(shape.plateauUpperMhz), peak)
                        lineTo(x(shape.upperMhz), floor)
                    }
                    drawPath(Path().trapezoid().apply { close() }, color.copy(alpha = if (connected) .22f else .13f))
                    drawPath(Path().trapezoid(), color,
                        style = Stroke(if (connected) 2.6.dp.toPx() else 1.5.dp.toPx(), join = StrokeJoin.Round))
                    drawWifiMarker(index, color, Offset(x(shape.centerMhz), peak), if (connected) 4.dp.toPx() else 3.dp.toPx())
                }
            }
        }

        val labelsByKey = traces.mapNotNull { trace ->
            val ssid = trace.accessPoint.ssid?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return@mapNotNull null
            trace.key to measurer.measure(ssid, peakStyle, maxLines = 1, softWrap = false)
        }.toMap()
        val candidates = traces.mapNotNull { trace ->
            val layout = labelsByKey[trace.key] ?: return@mapNotNull null
            val peak = trace.shapes.firstOrNull() ?: return@mapNotNull null
            val labelX = x(peak.centerMhz) - layout.size.width / 2f
            val labelBottom = y(trace.peakDbm) - 5.dp.toPx()
            PeakLabel(trace.key, trace.accessPoint.rssiDbm, Rect(labelX, labelBottom - layout.size.height,
                labelX + layout.size.width, labelBottom))
        }
        visiblePeakLabels(candidates, Rect(left, 0f, right, bottom), 3.dp.toPx()).forEach { label ->
            drawRect(colors.surface, label.bounds.topLeft, label.bounds.size)
            drawText(labelsByKey.getValue(label.key), topLeft = label.bounds.topLeft)
        }

        axis.ticks.forEach { tick ->
            val tx = x(tick.frequencyMhz)
            drawLine(tickColor, Offset(tx, bottom), Offset(tx, bottom + (if (tick.labelled) 4 else 2).dp.toPx()), 1.dp.toPx())
        }
        val labelled = axis.ticks.filter { it.labelled }
        val labels = labelled.map { measurer.measure(it.channel.toString(), if (it.outOfBand) outOfBandLabelStyle else labelStyle) }
        val starts = labelled.zip(labels) { tick, label ->
            (x(tick.frequencyMhz) - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
        }
        // 2 dp like the heat strip: with the 2.4 GHz margin a 5 MHz step is ~15 dp on a 411 dp phone and a
        // two-digit label ~11.5 dp, so a 4 dp gap would drop 11 and 13 (emulator evidence, zadání 34).
        spectrumAxisLabelIndices(starts, labels.map { it.size.width.toFloat() }, 2.dp.toPx()).forEach { index ->
            drawText(labels[index], topLeft = Offset(starts[index], bottom + 6.dp.toPx()))
        }
    }
}

/** The shape accompanies each colour so identity never relies on hue alone. */
internal fun DrawScope.drawWifiMarker(index: Int, color: Color, center: Offset, radius: Float) {
    val left = center.x - radius
    val right = center.x + radius
    val top = center.y - radius
    val bottom = center.y + radius
    when (index) {
        0 -> drawCircle(color, radius, center)
        1 -> drawRect(color, Offset(left, top), Size(2 * radius, 2 * radius))
        2 -> drawPath(Path().apply { moveTo(center.x, top); lineTo(right, bottom); lineTo(left, bottom); close() }, color)
        3 -> drawPath(Path().apply { moveTo(center.x, top); lineTo(right, center.y); lineTo(center.x, bottom); lineTo(left, center.y); close() }, color)
        4 -> { drawLine(color, Offset(left, center.y), Offset(right, center.y), 2.5.dp.toPx())
            drawLine(color, Offset(center.x, top), Offset(center.x, bottom), 2.5.dp.toPx()) }
        else -> { drawLine(color, Offset(left, top), Offset(right, bottom), 2.5.dp.toPx())
            drawLine(color, Offset(left, bottom), Offset(right, top), 2.5.dp.toPx()) }
    }
}

// --- Channel health heat strip (docs/design.md §5) ----------------------------------------------

private val HEAT_CELL_HEIGHT = 44.dp
private val HEAT_CELL_GAP = 3.dp
private val HEAT_CELL_MIN_WIDTH = 8.dp
/** Room above the cells for the connected-channel dot and the selection outline. */
private val HEAT_TOP = 8.dp

/** Cell colour on the ok → warn → err scale; GOOD sits between ok and warn. */
internal fun heatColor(colors: NetKitColors, health: ChannelHealth): Color = when (health) {
    ChannelHealth.EXCELLENT -> colors.ok
    ChannelHealth.GOOD -> lerp(colors.ok, colors.warn, .45f)
    ChannelHealth.FAIR -> colors.warn
    ChannelHealth.POOR -> colors.err
}

internal fun healthTone(health: ChannelHealth): Tone = when (health) {
    ChannelHealth.EXCELLENT, ChannelHealth.GOOD -> Tone.OK
    ChannelHealth.FAIR -> Tone.WARN
    ChannelHealth.POOR -> Tone.ERR
}

@Composable internal fun healthLabel(health: ChannelHealth): String = stringResource(when (health) {
    ChannelHealth.EXCELLENT -> R.string.wifi_health_excellent
    ChannelHealth.GOOD -> R.string.wifi_health_good
    ChannelHealth.FAIR -> R.string.wifi_health_fair
    ChannelHealth.POOR -> R.string.wifi_health_poor
})

/** Channel entries in axis order with `null` for a band gap (> 20 MHz between neighbouring channels). */
internal fun heatCells(channels: List<ChannelHealthEntry>): List<ChannelHealthEntry?> = buildList {
    channels.forEachIndexed { index, entry ->
        if (index > 0 && entry.centerFrequencyMhz - channels[index - 1].centerFrequencyMhz > 20.5) add(null)
        add(entry)
    }
}

/**
 * Heat strip: one cell per 20 MHz channel (height 44, radius 6, gap 3) coloured by health,
 * band gaps as dashed outlines, a dot above the connected channel and a `text` outline around
 * the selected one. Tap or drag selects a channel; each cell is also a selectable node for
 * screen readers. Below it the [labelled] channel numbers. Scrolls horizontally with a fade
 * when the cells would be narrower than 8 dp.
 */
@Composable internal fun HeatStrip(cells: List<ChannelHealthEntry?>, labelled: Set<Int>, selectedChannel: Int?, onSelect: (Int) -> Unit) {
    val colors = NetKitTheme.colors
    val select by rememberUpdatedState(onSelect)
    val measurer = rememberTextMeasurer()
    val labelStyle = NetKitType.label.copy(fontSize = 10.5.sp, color = colors.muted)
    val selectLabel = stringResource(R.string.wifi_spectrum_health_details)
    val cellDescriptions = cells.map { entry ->
        entry?.let {
            val text = stringResource(R.string.wifi_health_channel, it.channel, healthLabel(it.health))
            if (it.connectedHere) stringResource(R.string.wifi_spectrum_trace_connected, text) else text
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val n = cells.size.coerceAtLeast(1)
        // Row rounds each gap separately. Reserve the same pixels for drawing and hit testing.
        val needed = with(LocalDensity.current) {
            (HEAT_CELL_MIN_WIDTH.roundToPx() * n + HEAT_CELL_GAP.roundToPx() * (n - 1)).toDp()
        }
        val scrolls = needed > maxWidth
        val stripWidth = if (scrolls) needed else maxWidth
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.then(if (scrolls) Modifier.horizontalScroll(scroll) else Modifier).width(stripWidth)) {
                Box(Modifier.fillMaxWidth().height(HEAT_TOP + HEAT_CELL_HEIGHT + 2.dp)
                    .pointerInput(cells) {
                        val gap = HEAT_CELL_GAP.roundToPx().toFloat()
                        fun pick(x: Float) {
                            val cell = (size.width - gap * (cells.size - 1)) / cells.size
                            val index = floor(x / (cell + gap)).toInt().coerceIn(0, cells.lastIndex)
                            cells[index]?.let { select(it.channel) }
                        }
                        detectTapGestures { pick(it.x) }
                    }
                    .then(if (scrolls) Modifier else Modifier.pointerInput(cells) {
                        val gap = HEAT_CELL_GAP.roundToPx().toFloat()
                        detectHorizontalDragGestures { change, _ ->
                            val cell = (size.width - gap * (cells.size - 1)) / cells.size
                            val index = floor(change.position.x / (cell + gap)).toInt().coerceIn(0, cells.lastIndex)
                            cells[index]?.let { select(it.channel) }
                        }
                    })) {
                    Canvas(Modifier.matchParentSize()) {
                        val gap = HEAT_CELL_GAP.roundToPx().toFloat()
                        val cell = (size.width - gap * (cells.size - 1)) / cells.size
                        val top = HEAT_TOP.toPx()
                        val height = HEAT_CELL_HEIGHT.toPx()
                        val radius = CornerRadius(minOf(6.dp.toPx(), cell / 2))
                        val dash = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx()))
                        cells.forEachIndexed { index, entry ->
                            val x = index * (cell + gap)
                            if (entry == null) {
                                val inset = .5.dp.toPx()
                                drawRoundRect(colors.border, Offset(x + inset, top + inset), Size(cell - 2 * inset, height - 2 * inset),
                                    radius, style = Stroke(1.dp.toPx(), pathEffect = dash))
                            } else {
                                drawRoundRect(heatColor(colors, entry.health).copy(alpha = .9f), Offset(x, top), Size(cell, height), radius)
                                if (entry.connectedHere) drawCircle(colors.accent, 2.5.dp.toPx(), Offset(x + cell / 2, top - 5.dp.toPx()))
                            }
                        }
                        val chosen = cells.indexOfFirst { it != null && it.channel == selectedChannel }
                        if (chosen >= 0) {
                            val x = chosen * (cell + gap)
                            val out = 2.dp.toPx()
                            drawRoundRect(colors.text, Offset(x - out, top - out), Size(cell + 2 * out, height + 2 * out),
                                CornerRadius(radius.x + out), style = Stroke(2.dp.toPx()))
                        }
                    }
                    // Accessibility layer only; touches go to the strip's pointer handlers above.
                    Row(Modifier.matchParentSize().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(HEAT_CELL_GAP)) {
                        cells.forEachIndexed { index, entry ->
                            val description = cellDescriptions[index]
                            Spacer(Modifier.weight(1f).fillMaxHeight().then(
                                if (entry == null || description == null) Modifier.clearAndSetSemantics { }
                                else Modifier.semantics {
                                    contentDescription = description
                                    role = Role.Tab
                                    selected = entry.channel == selectedChannel
                                    onClick(selectLabel) { select(entry.channel); true }
                                }))
                        }
                    }
                }
                Canvas(Modifier.fillMaxWidth().height(16.dp).clearAndSetSemantics { }) {
                    val gap = HEAT_CELL_GAP.roundToPx().toFloat()
                    val cell = (size.width - gap * (cells.size - 1)) / cells.size
                    var lastEnd = Float.NEGATIVE_INFINITY
                    cells.forEachIndexed { index, entry ->
                        if (entry == null || entry.channel !in labelled) return@forEachIndexed
                        val label = measurer.measure(entry.channel.toString(), labelStyle)
                        val center = index * (cell + gap) + cell / 2
                        val lx = (center - label.size.width / 2f).coerceIn(0f, (size.width - label.size.width).coerceAtLeast(0f))
                        if (lx < lastEnd + 2.dp.toPx()) return@forEachIndexed
                        drawText(label, topLeft = Offset(lx, 2.dp.toPx()))
                        lastEnd = lx + label.size.width
                    }
                }
            }
            if (scrolls) ScrollFade(scroll, colors.surface)
        }
    }
}

/** Scale "volný → rušený" under the heat strip. */
@Composable internal fun HeatScale() {
    val colors = NetKitTheme.colors
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { }, verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(stringResource(R.string.wifi_health_scale_free), style = NetKitType.label, color = colors.muted)
        Box(Modifier.weight(1f).height(6.dp).background(Brush.horizontalGradient(listOf(colors.ok, colors.warn, colors.err)),
            RoundedCornerShape(3.dp)))
        Text(stringResource(R.string.wifi_health_scale_busy), style = NetKitType.label, color = colors.muted)
    }
}

/** Edge fades over a horizontally scrolling row, shown only where more content is hidden. */
@Composable internal fun BoxScope.ScrollFade(scroll: ScrollState, background: Color, width: Dp = 24.dp) {
    Box(Modifier.matchParentSize()) {
        if (scroll.canScrollBackward) Box(Modifier.align(Alignment.CenterStart).fillMaxHeight().width(width)
            .background(Brush.horizontalGradient(listOf(background, background.copy(alpha = 0f)))))
        if (scroll.canScrollForward) Box(Modifier.align(Alignment.CenterEnd).fillMaxHeight().width(width)
            .background(Brush.horizontalGradient(listOf(background.copy(alpha = 0f), background))))
    }
}
