package cz.netkit.app.wifi

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.DocumentsContract
import android.telephony.TelephonyManager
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
import cz.netkit.app.R
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.lanExportFileBytes
import cz.netkit.shared.wifi.WifiExportFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/*
 * Zadání 38: shared plumbing of the Wi-Fi scan export and the walk log export. Files go only to
 * a document the user creates through the system picker (SAF, ACTION_CREATE_DOCUMENT); no
 * storage permission, nothing leaves the phone by itself.
 */

/**
 * Writes [text] (UTF-8, at most the LAN export limit of 8 MiB) to [uri], truncating it. On a
 * failure the document — just created by the picker — is deleted (best effort) and `false` is
 * returned; a cancellation also deletes it and is rethrown.
 */
suspend fun writeExportDocument(context: Context, uri: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
    var saved = false
    try {
        val bytes = lanExportFileBytes(text)
        runInterruptible {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("Export output unavailable")
        }
        saved = true
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        saved = false
    } finally {
        if (!saved) withContext(NonCancellable) {
            // The URI was just created by CreateDocument; never delete an existing user document.
            try { DocumentsContract.deleteDocument(context.contentResolver, uri) } catch (_: Exception) { }
        }
    }
    saved
}

/**
 * Two SAF "create document" launchers (CSV, JSON) registered at the caller's scope; returns a
 * function that opens the picker with a suggested file name and reports whether it could start.
 */
@Composable
fun rememberExportLauncher(onResult: (Uri?) -> Unit): (WifiExportFormat, String) -> Boolean {
    val callback by rememberUpdatedState(onResult)
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(WifiExportFormat.CSV.mimeType)) { callback(it) }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(WifiExportFormat.JSON.mimeType)) { callback(it) }
    return { format, baseName ->
        try {
            when (format) {
                WifiExportFormat.CSV -> csv.launch("$baseName.csv")
                WifiExportFormat.JSON -> json.launch("$baseName.json")
            }
            true
        } catch (_: Exception) { false }
    }
}

/**
 * Confirmation before an export: the [warning] that the file holds identifiers of nearby networks
 * (like the LAN and WoL exports), an optional [note], and the format choice. [onExport] gets the
 * chosen format; the dialog closes itself through [onDismiss].
 */
@Composable
fun ExportDialog(title: String, warning: String, note: String?, onDismiss: () -> Unit, onExport: (WifiExportFormat) -> Unit) {
    val colors = NetKitTheme.colors
    var format by rememberSaveable { mutableStateOf(WifiExportFormat.CSV) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        title = { Text(title, style = NetKitType.panelTitle, color = colors.text) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                StatusBanner(warning, StatusKind.WARNING)
                note?.let { Text(it, style = NetKitType.label, color = colors.muted) }
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    WifiExportFormat.entries.forEach { entry ->
                        SmallChip(stringResource(if (entry == WifiExportFormat.CSV) R.string.lan_format_csv else R.string.lan_format_json),
                            entry == format, Modifier.testTag("export_format_${entry.extension}")) { format = entry }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({ onExport(format); onDismiss() }, Modifier.testTag("export_confirm")) {
                Text(stringResource(R.string.wifi_export_confirm), color = colors.accent)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.wifi_export_cancel), color = colors.muted) } },
    )
}

/**
 * Country of the registered mobile network (ISO 3166-1 alpha-2, lowercase), or null without
 * telephony, without a registration (airplane mode, no SIM) or on any failure. No permission:
 * `TelephonyManager.getNetworkCountryIso()` (API 1) needs only the radio feature, and throws
 * `UnsupportedOperationException` without it (docs/zavislosti.md, 2026-12-01).
 */
fun networkCountryIso(context: Context): String? = try {
    if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) null
    else context.getSystemService(TelephonyManager::class.java)?.networkCountryIso?.takeIf { it.isNotBlank() }
} catch (_: Exception) { null }
