package cz.netkit.app.test

import android.app.Instrumentation
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.compose
import cz.netkit.app.netstatus.NetStatusWidget
import cz.netkit.app.wol.widget.WolWidget
import cz.netkit.shared.widget.WidgetStyle
import cz.netkit.shared.widget.WidgetStyleConfig
import java.io.File

/** Gallery styles of zadání 55: the four styles, glass at 40 % (and its extremes 0 % / 100 % on one size). */
private val GALLERY_STYLES = listOf(
    "system" to WidgetStyleConfig(WidgetStyle.SYSTEM), "dark" to WidgetStyleConfig(WidgetStyle.DARK),
    "light" to WidgetStyleConfig(WidgetStyle.LIGHT), "glass40" to WidgetStyleConfig(WidgetStyle.GLASS, 40),
)

/** Host sizes (dp) of the gallery; each lies above its Glance breakpoint, like a placed widget. */
private val NETSTATUS_GALLERY_SIZES = listOf("small" to DpSize(150.dp, 64.dp), "wide" to DpSize(320.dp, 72.dp),
    "square" to DpSize(160.dp, 160.dp), "medium" to DpSize(320.dp, 160.dp), "tall" to DpSize(320.dp, 240.dp))
private val WOL_GALLERY_SIZES = listOf("row" to DpSize(260.dp, 64.dp), "small" to DpSize(150.dp, 64.dp), "block" to DpSize(160.dp, 160.dp))

/**
 * Zadání 55 (AC-3): every style of both widgets at their main sizes, drawn by the real Glance composition over a
 * wallpaper-like gradient (so the glass style shows its transparency), plus the two static picker images
 * (`previewImage`, dark style, transparent corners) for res/drawable-nodpi.
 */
internal suspend fun widgetGalleryEvidence(test: Instrumentation, app: M1TestApplication, marker: (String) -> Unit) {
    suspend fun shot(name: String, widget: GlanceAppWidget, size: DpSize, wallpaper: Boolean = true) {
        val views = widget.compose(app, size = size)
        val file = File(app.filesDir, "m1-evidence/$name.png")
        var chronometers = 0
        test.runOnMainSync {
            val root = inflate(app, views, size)
            fun walk(view: View) {
                if (view is Chronometer) chronometers++
                if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
            walk(root)
            saveWidgetPng(app, root, file, wallpaper)
        }
        // Previews (picker, configuration) keep the drawing for a long time: a fixed age, never a running Chronometer.
        check(chronometers == 0) { "$name: preview has a running Chronometer" }
        marker("WIDGET:GALLERY:$name:PASS")
        marker("SCREENSHOT:files/m1-data/${M1TestApplication.runId}/m1-evidence/$name.png")
    }
    for ((styleName, style) in GALLERY_STYLES) {
        for ((sizeName, size) in NETSTATUS_GALLERY_SIZES) shot("widget-netstatus-$styleName-$sizeName", NetStatusWidget(previewStyle = style), size)
        for ((sizeName, size) in WOL_GALLERY_SIZES) shot("widget-wol-$styleName-$sizeName", WolWidget(previewStyle = style), size)
    }
    for (opacity in listOf(0, 100)) shot("widget-netstatus-glass$opacity-medium", NetStatusWidget(previewStyle = WidgetStyleConfig(WidgetStyle.GLASS, opacity)),
        DpSize(320.dp, 160.dp))
    shot("widget-preview-netstatus", NetStatusWidget(previewStyle = WidgetStyleConfig(WidgetStyle.DARK)), DpSize(300.dp, 160.dp), wallpaper = false)
    shot("widget-preview-wol", WolWidget(previewStyle = WidgetStyleConfig(WidgetStyle.DARK)), DpSize(250.dp, 64.dp), wallpaper = false)
    marker("WIDGET:GALLERY:PASS")
}

/**
 * Draws the laid-out [root] into a PNG. Software drawing ignores the outline clip of the widget background, so the
 * launcher's rounded corners (system_app_widget_background_radius) are applied by a clip path here. [wallpaper] puts
 * a gradient behind the widget with a margin; otherwise the corners stay transparent.
 */
internal fun saveWidgetPng(app: M1TestApplication, root: View, file: File, wallpaper: Boolean) {
    check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
    root.measure(View.MeasureSpec.makeMeasureSpec(root.width, View.MeasureSpec.EXACTLY),
        View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.EXACTLY))
    root.layout(0, 0, root.measuredWidth, root.measuredHeight)
    val margin = if (wallpaper) (16 * app.resources.displayMetrics.density).toInt() else 0
    val bitmap = Bitmap.createBitmap(root.width + 2 * margin, root.height + 2 * margin, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    if (wallpaper) {
        val paint = Paint().apply {
            shader = LinearGradient(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(),
                intArrayOf(0xFF2D6CDF.toInt(), 0xFF7A4FD6.toInt(), 0xFFE0A33A.toInt()), null, Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, bitmap.width.toFloat(), bitmap.height.toFloat(), paint)
    }
    val radius = app.resources.getDimension(android.R.dimen.system_app_widget_background_radius)
    canvas.save()
    canvas.translate(margin.toFloat(), margin.toFloat())
    canvas.clipPath(Path().apply { addRoundRect(RectF(0f, 0f, root.width.toFloat(), root.height.toFloat()), radius, radius, Path.Direction.CW) })
    root.draw(canvas)
    canvas.restore()
    file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    bitmap.recycle()
}
