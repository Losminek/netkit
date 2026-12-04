package cz.netkit.app.speed.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.R
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.widget.ActionWidgetConfigScreen
import cz.netkit.app.widget.WidgetStyleSection
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.finishConfigured
import cz.netkit.app.widget.ownWidgetId
import cz.netkit.shared.widget.WidgetStyleConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Style of a Speed widget (zadání 55 S4). Optional (`configuration_optional`): the widget is placed with the last
 * used style; the launcher's pencil opens this. Exported only for `APPWIDGET_CONFIGURE`; IDs of other providers close it.
 */
class SpeedWidgetConfigActivity : ComponentActivity() {
    private val style = mutableStateOf(WidgetStyleConfig())
    private var appWidgetId = 0
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId = ownWidgetId(SpeedWidgetReceiver::class.java) ?: run { finish(); return }
        enableEdgeToEdge()
        lifecycleScope.launch { style.value = withContext(Dispatchers.IO) { WidgetStyleStore(application).style(appWidgetId) } }
        setContent {
            SettingsHost(this) {
                ActionWidgetConfigScreen(stringResource(R.string.speed_widget_config_title), stringResource(R.string.speed_widget_config_subtitle),
                    stringResource(R.string.widget_config_save), canSave = true, onSave = ::save) {
                    item(key = "style") {
                        WidgetStyleSection(style.value, { style.value = it }, { SpeedWidget(previewStyle = it) }, DpSize(260.dp, 130.dp))
                    }
                    item(key = "hint") { StatusBanner(stringResource(R.string.speed_widget_config_hint)) }
                }
            }
        }
    }

    private fun save() {
        if (saving) return
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(application).setStyle(appWidgetId, style.value) }
                WidgetStyles.changed()
                SpeedWidget().update(this@SpeedWidgetConfigActivity, GlanceAppWidgetManager(application).getGlanceIdBy(appWidgetId))
                finishConfigured(appWidgetId)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { finish() }
        }
    }
}
