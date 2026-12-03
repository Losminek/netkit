package cz.netkit.app.widget

import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import cz.netkit.app.R
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.widget.WIDGET_OPACITY_STEP
import cz.netkit.shared.widget.WidgetStyle
import cz.netkit.shared.widget.WidgetStyleConfig
import kotlinx.coroutines.CancellationException

/**
 * "Vzhled widgetu" for every widget configuration activity (zadání 55, D33 §2): style choice, background opacity
 * (glass only, 0–100 % in steps of 10) and a live preview. The preview is the real widget: [previewWidget] composes
 * the given style with synthetic data through Glance into RemoteViews, applied here over a wallpaper-like gradient
 * from the NetKit tokens (so the glass style shows what it does).
 *
 * Usage: `WidgetStyleSection(style, { style = it }, { NetStatusWidget(previewStyle = it) }, DpSize(300.dp, 150.dp))`;
 * on save `WidgetStyleStore(context).setStyle(appWidgetId, style)` + `WidgetStyles.changed()`.
 */
@Composable
fun WidgetStyleSection(style: WidgetStyleConfig, onChange: (WidgetStyleConfig) -> Unit,
                       previewWidget: (WidgetStyleConfig) -> GlanceAppWidget, previewSize: DpSize) {
    val colors = NetKitTheme.colors
    SectionCard(title = stringResource(R.string.widget_style_title)) {
        WidgetLivePreview(style, previewWidget, previewSize)
        Column(Modifier.selectableGroup()) {
            for (option in WidgetStyle.entries) {
                val (label, detail) = when (option) {
                    WidgetStyle.SYSTEM -> stringResource(R.string.widget_style_system) to stringResource(R.string.widget_style_system_detail)
                    WidgetStyle.DARK -> stringResource(R.string.widget_style_dark) to null
                    WidgetStyle.LIGHT -> stringResource(R.string.widget_style_light) to null
                    WidgetStyle.GLASS -> stringResource(R.string.widget_style_glass) to stringResource(R.string.widget_style_glass_detail)
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected = style.style == option, role = Role.RadioButton, onClick = { onChange(style.copy(style = option)) })
                    .testTag("widget_style_${option.id}"),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    RadioButton(selected = style.style == option, onClick = null,
                        colors = RadioButtonDefaults.colors(selectedColor = colors.accent, unselectedColor = colors.muted))
                    Column(Modifier.weight(1f)) {
                        Text(label, style = NetKitType.body, color = colors.text)
                        detail?.let { Text(it, style = NetKitType.label, color = colors.muted) }
                    }
                }
            }
        }
        if (style.style == WidgetStyle.GLASS) {
            Text(stringResource(R.string.widget_style_opacity, style.opacityPercent), style = NetKitType.label, color = colors.muted)
            Slider(value = style.opacityPercent.toFloat(), onValueChange = { onChange(style.copy(opacityPercent = it.toInt())) },
                valueRange = 0f..100f, steps = 100 / WIDGET_OPACITY_STEP - 1,
                colors = SliderDefaults.colors(thumbColor = colors.accent, activeTrackColor = colors.accent),
                modifier = Modifier.testTag("widget_style_opacity"))
        }
    }
}

/** The real widget in [style] with synthetic data, re-composed on every style change. */
@Composable
fun WidgetLivePreview(style: WidgetStyleConfig, previewWidget: (WidgetStyleConfig) -> GlanceAppWidget, size: DpSize) {
    val context = LocalContext.current
    var views by remember { mutableStateOf<RemoteViews?>(null) }
    LaunchedEffect(style) {
        views = try { previewWidget(style).compose(context, size = size) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val colors = NetKitTheme.colors
    val label = stringResource(R.string.widget_style_preview)
    Box(Modifier.fillMaxWidth().clip(NetKitShape.nested).semantics(mergeDescendants = true) { contentDescription = label }
        .background(Brush.linearGradient(listOf(colors.accent, colors.info, colors.violet)))
        .padding(Spacing.normal), contentAlignment = Alignment.Center) {
        val current = views
        AndroidView(factory = { FrameLayout(it) }, modifier = Modifier.size(size.width, size.height).testTag("widget_style_preview"),
            update = { frame ->
                frame.removeAllViews()
                current?.let { rv -> try { frame.addView(rv.apply(frame.context, frame)) } catch (_: RuntimeException) { } }
            })
    }
}
