package cz.netkit.app.lan

import android.app.Application
import android.net.Uri
import android.os.SystemClock
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.wifi.ExportNotice
import cz.netkit.app.wifi.ExportSession
import cz.netkit.app.wifi.SmallChip
import cz.netkit.app.wifi.writeExportDocument
import cz.netkit.shared.lan.LanDevice
import cz.netkit.shared.lan.LanExport
import cz.netkit.shared.lan.exportLanDevices
import cz.netkit.shared.wifi.isoUtc
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Zadání 47 §3: export of the device list through SAF. The text is built when the picker opens
 * and exactly that snapshot is written ([ExportSession]); nothing is kept after the write. A
 * separate ViewModel so the discovery ViewModel stays unchanged.
 */
class DevicesExportViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val export = ExportSession<Uri> { uri, text -> writeExportDocument(app, uri, text) }
    val notice: StateFlow<ExportNotice?> = export.notice

    /** [network] is the scanned range label (e.g. `192.168.1.0/24`), never the SSID. */
    fun prepare(devices: List<LanDevice>, format: LanExport, network: String?): Boolean =
        export.prepare(devices.takeIf { it.isNotEmpty() }?.let {
            exportLanDevices(it, format, SystemClock.elapsedRealtime(), isoUtc(System.currentTimeMillis()), network)
        })

    fun launchFailed() = export.launchFailed()
    fun dismiss() = export.dismiss()
    fun save(uri: Uri?) { viewModelScope.launch { export.save(uri) } }
}

private fun LanExport.mime() = when (this) { LanExport.TEXT -> "text/plain"; LanExport.CSV -> "text/csv"; LanExport.JSON -> "application/json" }
private fun LanExport.extension() = when (this) { LanExport.TEXT -> "txt"; LanExport.CSV -> "csv"; LanExport.JSON -> "json" }

/** Three SAF launchers at the caller's scope; returns "open the picker for this format", false on failure. */
@Composable
internal fun rememberDevicesExportLauncher(onResult: (Uri?) -> Unit): (LanExport) -> Boolean {
    val callback by rememberUpdatedState(onResult)
    val launchers = LanExport.entries.associateWith { format ->
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(format.mime())) { callback(it) }
    }
    return { format ->
        try { launchers.getValue(format).launch("netkit-devices.${format.extension()}"); true } catch (_: Exception) { false }
    }
}

/** Warning that the file describes devices of the user's network, and the format choice. */
@Composable
internal fun DevicesExportDialog(onDismiss: () -> Unit, onExport: (LanExport) -> Unit) {
    val colors = NetKitTheme.colors
    var format by rememberSaveable { mutableStateOf(LanExport.CSV) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        modifier = Modifier.testTag("devices_export_dialog").semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        title = { Text(stringResource(R.string.devices_export_title), style = NetKitType.panelTitle, color = colors.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                StatusBanner(stringResource(R.string.devices_export_warning), StatusKind.WARNING)
                Text(stringResource(R.string.devices_export_note), style = NetKitType.label, color = colors.muted)
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    LanExport.entries.forEach { entry ->
                        SmallChip(stringResource(when (entry) {
                            LanExport.TEXT -> R.string.lan_format_text
                            LanExport.CSV -> R.string.lan_format_csv
                            LanExport.JSON -> R.string.lan_format_json
                        }), entry == format, Modifier.testTag("devices_export_format_${entry.extension()}")) { format = entry }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onExport(format); onDismiss() }, Modifier.testTag("devices_export_confirm")) {
                Text(stringResource(R.string.devices_export_confirm), color = colors.accent)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.devices_export_cancel), color = colors.muted) } },
    )
}
