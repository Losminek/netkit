package cz.netkit.app.wol.widget

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.R
import cz.netkit.app.ui.EmptyState
import cz.netkit.app.ui.NetKitIcons
import cz.netkit.app.ui.Panel
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.widget.ActionWidgetConfigScreen
import cz.netkit.app.widget.WidgetPickRow
import cz.netkit.app.widget.WidgetStyleSection
import cz.netkit.app.widget.WidgetStyleStore
import cz.netkit.app.widget.WidgetStyles
import cz.netkit.app.widget.finishConfigured
import cz.netkit.app.widget.ownWidgetId
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.nav.isValidAppTargetId
import cz.netkit.shared.widget.WidgetStyleConfig
import cz.netkit.shared.wol.WOL_MULTI_MAX
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.boundWolDevice
import cz.netkit.shared.wol.canSaveWolMulti
import cz.netkit.shared.wol.toggleWolMultiPick
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.state.getAppWidgetState
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Picks 2–4 devices and the style of a "WoL – více zařízení" widget (zadání 55 S4). Exported only for
 * `APPWIDGET_CONFIGURE`; IDs of other providers close it at once. Reconfiguration (the launcher's pencil, a deleted
 * device) starts with the current picks.
 */
class WolMultiWidgetConfigActivity : ComponentActivity() {
    private sealed interface Load { data object Loading : Load; data object Failed : Load; data class Done(val devices: List<WolDevice>) : Load }
    private val load = mutableStateOf<Load>(Load.Loading)
    private val style = mutableStateOf(WidgetStyleConfig())
    private val picked = mutableStateOf<List<String>>(emptyList())
    private var appWidgetId = 0
    private var saving = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(RESULT_CANCELED)
        appWidgetId = ownWidgetId(WolMultiWidgetReceiver::class.java) ?: run { finish(); return }
        enableEdgeToEdge()
        lifecycleScope.launch {
            style.value = withContext(Dispatchers.IO) { WidgetStyleStore(application).style(appWidgetId) }
            load.value = try {
                val devices = (application as NetKitApplication).devices.load().filter { isValidAppTargetId(it.id) }
                // Current picks of a placed widget, only devices that still exist (a deleted one must be replaced).
                val slots = try {
                    val glanceId = GlanceAppWidgetManager(application).getGlanceIdBy(appWidgetId)
                    WolMultiWidget().getAppWidgetState<Preferences>(application, glanceId).toWolMultiState()
                } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                picked.value = slots.mapNotNull { boundWolDevice(it, devices)?.id }
                Load.Done(devices)
            } catch (e: CancellationException) { throw e } catch (_: Exception) { Load.Failed }
        }
        setContent {
            SettingsHost(this) {
                val state = load.value
                ActionWidgetConfigScreen(stringResource(R.string.wol_multi_widget_config_title),
                    stringResource(R.string.wol_multi_widget_config_subtitle, WOL_MULTI_MAX), stringResource(R.string.widget_config_save),
                    canSave = state is Load.Done && canSaveWolMulti(picked.value), onSave = { save((state as? Load.Done)?.devices.orEmpty()) }) {
                    item(key = "style") {
                        WidgetStyleSection(style.value, { style.value = it }, { WolMultiWidget(previewStyle = it) }, DpSize(260.dp, 180.dp))
                    }
                    when (state) {
                        Load.Loading -> item { Box(Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = NetKitTheme.colors.accent) } }
                        Load.Failed -> item { StatusBanner(stringResource(R.string.wol_widget_config_failed), StatusKind.ERROR) }
                        is Load.Done -> if (state.devices.size < 2) item {
                            Panel { EmptyState(stringResource(R.string.wol_multi_widget_config_empty), NetKitIcons.Power) }
                        } else {
                            item { StatusBanner(stringResource(R.string.wol_multi_widget_config_hint, picked.value.size, WOL_MULTI_MAX)) }
                            items(state.devices, key = { it.id }) { device ->
                                val index = picked.value.indexOf(device.id)
                                WidgetPickRow(device.name, device.note, index >= 0, (index + 1).takeIf { index >= 0 },
                                    enabled = index >= 0 || picked.value.size < WOL_MULTI_MAX,
                                    onToggle = { picked.value = toggleWolMultiPick(picked.value, device.id) }, tag = "wol_multi_pick_${device.id}")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun save(devices: List<WolDevice>) {
        if (saving) return
        val chosen = picked.value.mapNotNull { id -> devices.firstOrNull { it.id == id } }
        if (!canSaveWolMulti(chosen.map { it.id })) return
        saving = true
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(application).setStyle(appWidgetId, style.value) }
                WidgetStyles.changed()
                configureWolMulti(this@WolMultiWidgetConfigActivity, appWidgetId, chosen)
                finishConfigured(appWidgetId)
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { finish() }
        }
    }
}
