package cz.netkit.app.wol.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.ui.EmptyState
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.ScreenHeader
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.isValidAppTargetId
import cz.netkit.shared.wol.WolDevice
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import cz.netkit.app.widget.WidgetStyleSection
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.shared.widget.WidgetStyleConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

/**
 * Picks the device of a newly placed WoL widget (zadání 36 §2.6). Exported only because the launcher
 * starts it through `APPWIDGET_CONFIGURE`; an app widget ID that does not belong to [WolWidgetReceiver]
 * closes it at once, and the user still has to pick the device (docs/bezpecnost.md).
 */
class WolWidgetConfigActivity : ComponentActivity() {
    private sealed interface Load { data object Loading : Load; data object Failed : Load; data class Done(val devices: List<WolDevice>) : Load }
    private val load = mutableStateOf<Load>(Load.Loading)
    private val style = mutableStateOf(WidgetStyleConfig())
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var saving = false

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Backing out leaves the widget unplaced (launcher contract).
        setResult(RESULT_CANCELED)
        appWidgetId = try { intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }
            catch (_: RuntimeException) { null } ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val provider = if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) null
            else AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider
        if (provider != ComponentName(this, WolWidgetReceiver::class.java)) { finish(); return }
        enableEdgeToEdge()
        lifecycleScope.launch {
            style.value = withContext(Dispatchers.IO) { WidgetStyleStore(application).style(appWidgetId) }
            load.value = try { Load.Done((application as NetKitApplication).devices.load().filter { isValidAppTargetId(it.id) }) }
                catch (e: CancellationException) { throw e } catch (_: Exception) { Load.Failed }
        }
        setContent {
            SettingsHost(this) {
                Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = BuildConfig.DEBUG }, color = NetKitTheme.colors.background) {
                    Column(Modifier.safeDrawingPadding()) {
                        Box(Modifier.padding(Spacing.normal)) {
                            ScreenHeader(stringResource(R.string.wol_widget_config_title), stringResource(R.string.wol_widget_config_subtitle))
                        }
                        when (val state = load.value) {
                            Load.Loading -> Box(Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(color = NetKitTheme.colors.accent)
                            }
                            Load.Failed -> Box(Modifier.padding(Spacing.normal)) { StatusBanner(stringResource(R.string.wol_widget_config_failed), StatusKind.ERROR) }
                            is Load.Done -> if (state.devices.isEmpty()) Box(Modifier.padding(Spacing.normal)) {
                                Panel { EmptyState(stringResource(R.string.wol_widget_config_empty), NetKitIcons.Power) }
                            } else LazyColumn(contentPadding = PaddingValues(Spacing.normal), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                // Zadání 55: style of this widget with a live preview; picking a device saves both.
                                item(key = "style") {
                                    WidgetStyleSection(style.value, { style.value = it }, { WolWidget(previewStyle = it) }, DpSize(260.dp, 72.dp))
                                }
                                items(state.devices, key = { it.id }) { device ->
                                    Panel(Modifier.testTag("wol_widget_pick_${device.id}"), onClick = { pick(device) }) {
                                        Text(device.name, style = NetKitType.panelTitle, color = NetKitTheme.colors.text, maxLines = 2)
                                        device.note?.let { Text(it, style = NetKitType.label, color = NetKitTheme.colors.muted, maxLines = 1) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pick(device: WolDevice) {
        if (saving) return
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(application).setStyle(appWidgetId, style.value) }
                WidgetStyles.changed()
                WolWidgets.configure(this@WolWidgetConfigActivity, appWidgetId, device)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                // Leave RESULT_CANCELED: the launcher drops the half-configured widget.
            }
            finish()
        }
    }
}
