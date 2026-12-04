package cz.netkit.app.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.cellular.cellularPermissionNeeded
import cz.netkit.app.cellular.widget.CellWidget
import cz.netkit.app.cellular.widget.CellWidgetReceiver
import cz.netkit.app.cellular.widget.CellWidgets
import cz.netkit.app.publicip.publicIpLookupEnabled
import cz.netkit.app.publicip.widget.PublicIpWidget
import cz.netkit.app.publicip.widget.PublicIpWidgetReceiver
import cz.netkit.app.publicip.widget.PublicIpWidgets
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.ScreenHeader
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.settings.SettingsHost
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.wol.NetKitApplication
import cz.netkit.shared.widget.NetWidgetKind
import cz.netkit.shared.widget.WidgetStyleConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Longest wait on Save for the mobile signal read (the public IP lookup continues in the process scope). */
private const val NET_WIDGET_CAPTURE_MS = 3_000L

/**
 * Configuration of the Mobilní síť and Veřejná IP widgets (zadání 55, S3): the widget style ([WidgetStyleSection] with
 * a live preview) and why a value may be missing (phone permission, lookup off). Exported only because the launcher
 * starts it through `APPWIDGET_CONFIGURE`; the provider of the app widget ID decides which widget it configures, an ID
 * of any other provider closes it. Save stores the style and, in the foreground, reads the signal / looks the IP up
 * (only with the lookup enabled), so a new widget shows values at once.
 */
class NetWidgetConfigActivity : ComponentActivity() {
    private data class Form(val kind: NetWidgetKind, val style: WidgetStyleConfig, val askPhoneState: Boolean, val lookupEnabled: Boolean)

    private val form = mutableStateOf<Form?>(null)
    private val failed = mutableStateOf(false)
    private val reading = mutableStateOf(false)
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
        val kind = when (provider) {
            ComponentName(this, CellWidgetReceiver::class.java) -> NetWidgetKind.CELL
            ComponentName(this, PublicIpWidgetReceiver::class.java) -> NetWidgetKind.PUBLIC_IP
            else -> null
        }
        if (kind == null) { finish(); return }
        enableEdgeToEdge()
        val app = application as NetKitApplication
        lifecycleScope.launch {
            val style = withContext(Dispatchers.IO) { WidgetStyleStore(app).style(appWidgetId) }
            val ask = kind == NetWidgetKind.CELL && withContext(Dispatchers.IO) { cellularPermissionNeeded(app) }
            val lookup = withContext(Dispatchers.IO) { publicIpLookupEnabled(app) }
            form.value = Form(kind, style, ask, lookup)
        }
        setContent {
            SettingsHost(this) {
                Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = BuildConfig.DEBUG }, color = NetKitTheme.colors.background) {
                    Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(Spacing.normal),
                        verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
                        val cell = kind == NetWidgetKind.CELL
                        ScreenHeader(stringResource(if (cell) R.string.cellwidget_config_title else R.string.ipwidget_config_title),
                            stringResource(if (cell) R.string.cellwidget_config_subtitle else R.string.ipwidget_config_subtitle))
                        when (val current = form.value) {
                            null -> CircularProgressIndicator(color = NetKitTheme.colors.accent)
                            else -> Options(current)
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun Options(current: Form) {
        val cell = current.kind == NetWidgetKind.CELL
        Text(stringResource(if (cell) R.string.cellwidget_config_info else R.string.ipwidget_config_info),
            style = NetKitType.body, color = NetKitTheme.colors.muted)
        if (cell && current.askPhoneState) StatusBanner(stringResource(R.string.cellwidget_config_phone_state), StatusKind.INFO)
        if (!cell && !current.lookupEnabled) StatusBanner(stringResource(R.string.ipwidget_config_lookup_off), StatusKind.WARNING)
        WidgetStyleSection(current.style, { form.value = current.copy(style = it) },
            { if (cell) CellWidget(previewStyle = it) else PublicIpWidget(previewStyle = it) }, DpSize(300.dp, 150.dp))
        if (failed.value) StatusBanner(stringResource(R.string.netstatus_config_failed), StatusKind.ERROR)
        if (reading.value) StatusBanner(stringResource(if (cell) R.string.cellwidget_config_reading else R.string.ipwidget_config_reading), StatusKind.INFO)
        PrimaryButton(stringResource(R.string.netstatus_config_save), { save(current) }, Modifier.fillMaxWidth().testTag("net_widget_config_save"))
    }

    private fun save(current: Form) {
        if (saving) return
        saving = true
        val app = application as NetKitApplication
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) { WidgetStyleStore(app).setStyle(appWidgetId, current.style) }
                WidgetStyles.changed()
                reading.value = true
                when (current.kind) {
                    // In the foreground now: one signal read without location, so the new widget is not empty.
                    NetWidgetKind.CELL -> withTimeoutOrNull(NET_WIDGET_CAPTURE_MS) { app.cellWidget.readNow() }
                    // Only with the lookup on; the lookup may outlive this activity (process scope, 12 s limit).
                    NetWidgetKind.PUBLIC_IP -> if (current.lookupEnabled) app.appScope.launch {
                        try { app.publicIpWidget.refreshNow() } catch (e: CancellationException) { throw e } catch (_: Exception) { }
                    }
                }
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
                if (current.kind == NetWidgetKind.CELL) CellWidgets.redraw(app) else PublicIpWidgets.redraw(app)
                finish()
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) {
                failed.value = true
                reading.value = false
                saving = false
            }
        }
    }
}
