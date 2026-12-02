package cz.netkit.app.netstatus

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.app.ssh.netKitSwitchColors
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.ScreenHeader
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.netstatus.NetStatusSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Options of the network status widget (zadání 37 §2.4–2.5): SSID and public IP, both off by default.
 * Exported only because the launcher starts it through `APPWIDGET_CONFIGURE`; an app widget ID that does
 * not belong to [NetStatusWidgetReceiver] closes it at once. Saving an option as off deletes the stored value.
 */
class NetStatusWidgetConfigActivity : ComponentActivity() {
    private data class Form(val settings: NetStatusSettings, val locationGranted: Boolean, val lookupEnabled: Boolean)
    private val form = mutableStateOf<Form?>(null)
    private val failed = mutableStateOf(false)
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var saving = false

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Backing out leaves a new widget unplaced (launcher contract).
        setResult(RESULT_CANCELED)
        appWidgetId = try { intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID) }
            catch (_: RuntimeException) { null } ?: AppWidgetManager.INVALID_APPWIDGET_ID
        val provider = if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) null
            else AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider
        if (provider != ComponentName(this, NetStatusWidgetReceiver::class.java)) { finish(); return }
        enableEdgeToEdge()
        val app = application as NetKitApplication
        lifecycleScope.launch {
            val settings = try { app.netStatus.load().settings } catch (e: CancellationException) { throw e } catch (_: Exception) { NetStatusSettings() }
            val lookup = withContext(Dispatchers.IO) { publicIpLookupEnabled(app) }
            form.value = Form(settings, hasFineLocation(), lookup)
        }
        setContent {
            NetKitTheme {
                Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = BuildConfig.DEBUG }, color = NetKitTheme.colors.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal),
                        verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
                        ScreenHeader(stringResource(R.string.netstatus_config_title), stringResource(R.string.netstatus_config_subtitle))
                        when (val current = form.value) {
                            null -> CircularProgressIndicator(color = NetKitTheme.colors.accent)
                            else -> Options(current)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // The location permission may have changed in the system settings meanwhile.
        form.value?.let { form.value = it.copy(locationGranted = hasFineLocation()) }
    }

    private fun hasFineLocation() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun Options(current: Form) {
        Text(stringResource(R.string.netstatus_config_info), style = NetKitType.body, color = NetKitTheme.colors.muted)
        SectionCard {
            OptionRow(stringResource(R.string.netstatus_config_ssid), stringResource(R.string.netstatus_config_ssid_detail),
                current.settings.showSsid, "netstatus_config_ssid") { form.value = current.copy(settings = current.settings.copy(showSsid = it)) }
            if (current.settings.showSsid && !current.locationGranted)
                StatusBanner(stringResource(R.string.netstatus_config_ssid_no_location), StatusKind.WARNING)
            OptionRow(stringResource(R.string.netstatus_config_ip), stringResource(R.string.netstatus_config_ip_detail),
                current.settings.showPublicIp, "netstatus_config_ip") { form.value = current.copy(settings = current.settings.copy(showPublicIp = it)) }
            if (current.settings.showPublicIp && !current.lookupEnabled)
                StatusBanner(stringResource(R.string.netstatus_config_ip_lookup_off), StatusKind.WARNING)
        }
        if (failed.value) StatusBanner(stringResource(R.string.netstatus_config_failed), StatusKind.ERROR)
        PrimaryButton(stringResource(R.string.netstatus_config_save), { save(current.settings) }, Modifier.fillMaxWidth().testTag("netstatus_config_save"))
    }

    @Composable
    private fun OptionRow(title: String, detail: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
        val colors = NetKitTheme.colors
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(value = checked, role = Role.Switch, onValueChange = onChange).testTag(tag),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = NetKitType.body, color = colors.text)
                Text(detail, style = NetKitType.label, color = colors.muted)
            }
            Switch(checked = checked, onCheckedChange = null, colors = netKitSwitchColors())
        }
    }

    private fun save(settings: NetStatusSettings) {
        if (saving) return
        saving = true
        val app = application as NetKitApplication
        lifecycleScope.launch {
            try {
                // An option switched off deletes the stored SSID / public IP in the same write.
                app.netStatus.setSettings(settings)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                NetStatusWidgets.redraw(app)
                finish()
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                failed.value = true
                saving = false
            }
        }
    }
}
