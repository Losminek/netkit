package cz.netkit.app.widget

import androidx.core.content.edit
import android.content.Context
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.widget.decodeWidgetStyle
import cz.netkit.shared.widget.encodeWidgetStyle

/**
 * Style of every placed NetKit widget, per appWidgetId (zadání 55, D33 §2). App-private SharedPreferences
 * file `widget_styles` (no secrets, `allowBackup=false`). The configuration backup (zadání 51) does not carry it:
 * appWidgetIds change after a restore, so a map by ID would not mean anything there (see docs/funkce/widgety.md).
 * [defaultStyle] is the style last saved in any widget configuration; a new widget starts with it.
 */
class WidgetStyleStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /**
     * Style of [appWidgetId]. A widget never configured (placed without its optional configuration) gets
     * [defaultStyle], which is stored for it at once (revize 69 V11). Saving another widget's style later moves the
     * default, but must not restyle a widget that is already on the home screen. Disk read; `apply()` write.
     */
    fun style(appWidgetId: Int): WidgetStyleConfig {
        prefs.getString(key(appWidgetId), null)?.let { return decodeWidgetStyle(it) }
        val fallback = defaultStyle()
        prefs.edit { putString(key(appWidgetId), encodeWidgetStyle(fallback)) }
        return fallback
    }

    fun defaultStyle(): WidgetStyleConfig = decodeWidgetStyle(prefs.getString(KEY_DEFAULT, null))

    /** Stores [config] for [appWidgetId] and as the default for the next new widget. */
    fun setStyle(appWidgetId: Int, config: WidgetStyleConfig) {
        val text = encodeWidgetStyle(config)
        prefs.edit { putString(key(appWidgetId), text); putString(KEY_DEFAULT, text) }
    }

    /** The launcher removed these widgets (`onDeleted`): forget their style. */
    fun delete(appWidgetIds: IntArray) {
        prefs.edit { appWidgetIds.forEach { remove(key(it)) } }
    }

    private fun key(appWidgetId: Int) = "style.$appWidgetId"

    private companion object {
        const val FILE = "widget_styles"
        const val KEY_DEFAULT = "style.default"
    }
}
