package cz.netkit.app.overview

import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import cz.netkit.app.BuildConfig
import cz.netkit.app.R
import cz.netkit.app.ssh.netKitSwitchColors
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.PrimaryButton
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.StatusBanner
import cz.netkit.app.ui.StatusKind
import cz.netkit.app.ui.TonalButton
import cz.netkit.app.ui.copyPlainText
import cz.netkit.app.ui.shareText
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.app.wifi.ExportNotice
import cz.netkit.app.wifi.SmallChip
import cz.netkit.shared.report.DiagnosticReportOptions
import cz.netkit.shared.report.ReportLabel
import cz.netkit.shared.report.ReportLabels
import cz.netkit.shared.report.buildDiagnosticReport
import cz.netkit.shared.report.diagnosticReportJson
import cz.netkit.shared.report.diagnosticReportText
import cz.netkit.shared.report.hasConsentableAddresses

/** Text or JSON form of the report; Copy and Share use the selected one, Save names the file by it. */
enum class ReportFormat(val mimeType: String, val extension: String) { TEXT("text/plain", "txt"), JSON("application/json", "json") }

/** Labels of the text forms from the current (per-app) locale. */
internal fun reportLabels(context: Context): ReportLabels {
    val res = context.resources
    val ids = ReportLabel.entries.associateWith { key ->
        when (key) {
            ReportLabel.TITLE -> R.string.report_label_title
            ReportLabel.SPEED_TITLE -> R.string.report_label_speed_title
            ReportLabel.TIME -> R.string.report_label_time
            ReportLabel.APP_VERSION -> R.string.report_label_app_version
            ReportLabel.SECTION_NETWORK -> R.string.report_label_section_network
            ReportLabel.NETWORK_TYPE -> R.string.report_label_network_type
            ReportLabel.METERED -> R.string.report_label_metered
            ReportLabel.INTERFACE -> R.string.report_label_interface
            ReportLabel.IPV4 -> R.string.report_label_ipv4
            ReportLabel.IPV6 -> R.string.report_label_ipv6
            ReportLabel.GATEWAY -> R.string.report_label_gateway
            ReportLabel.DNS -> R.string.report_label_dns
            ReportLabel.PRIVATE_DNS -> R.string.report_label_private_dns
            ReportLabel.DHCP_SERVER -> R.string.report_label_dhcp_server
            ReportLabel.MTU -> R.string.report_label_mtu
            ReportLabel.SECTION_WIFI -> R.string.report_label_section_wifi
            ReportLabel.SSID -> R.string.report_label_ssid
            ReportLabel.BSSID -> R.string.report_label_bssid
            ReportLabel.SIGNAL -> R.string.report_label_signal
            ReportLabel.LINK_RATE -> R.string.report_label_link_rate
            ReportLabel.CHANNEL -> R.string.report_label_channel
            ReportLabel.BAND -> R.string.report_label_band
            ReportLabel.WIDTH -> R.string.report_label_width
            ReportLabel.STANDARD -> R.string.report_label_standard
            ReportLabel.SECTION_LATENCY -> R.string.report_label_section_latency
            ReportLabel.LATENCY_GATEWAY -> R.string.report_label_latency_gateway
            ReportLabel.LATENCY_INTERNET -> R.string.report_label_latency_internet
            ReportLabel.LOSS -> R.string.report_label_loss
            ReportLabel.NO_DATA -> R.string.report_label_no_data
            ReportLabel.SECTION_PUBLIC_IP -> R.string.report_label_section_public_ip
            ReportLabel.PUBLIC_IP -> R.string.report_label_public_ip
            ReportLabel.ASN -> R.string.report_label_asn
            ReportLabel.PROVIDER -> R.string.report_label_provider
            ReportLabel.SECTION_SPEED -> R.string.report_label_section_speed
            ReportLabel.SECTION_IPERF3 -> R.string.report_label_section_iperf3
            ReportLabel.SERVER -> R.string.report_label_server
            ReportLabel.ENGINE -> R.string.report_label_engine
            ReportLabel.DOWNLOAD -> R.string.report_label_download
            ReportLabel.UPLOAD -> R.string.report_label_upload
            ReportLabel.LATENCY -> R.string.report_label_latency
            ReportLabel.JITTER -> R.string.report_label_jitter
            ReportLabel.RETRANSMITS -> R.string.report_label_retransmits
            ReportLabel.PARTIAL -> R.string.report_label_partial
            ReportLabel.YES -> R.string.report_label_yes
            ReportLabel.NO -> R.string.report_label_no
            ReportLabel.NET_WIFI -> R.string.net_kind_wifi
            ReportLabel.NET_CELLULAR -> R.string.net_kind_cellular
            ReportLabel.NET_ETHERNET -> R.string.net_kind_ethernet
            ReportLabel.NET_VPN -> R.string.net_kind_vpn
            ReportLabel.NET_OTHER -> R.string.net_kind_other
        }
    }.mapValues { (_, id) -> res.getString(id) }
    return ReportLabels { ids.getValue(it) }
}

/**
 * The two SAF launchers of the report, registered at the caller's (screen) scope so a recreated
 * dialog keeps the result callback. Returns "open the picker for this format", false on failure.
 */
@Composable
internal fun rememberReportSaveLauncher(onResult: (Uri?) -> Unit): (ReportFormat) -> Boolean {
    val callback by rememberUpdatedState(onResult)
    val text = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ReportFormat.TEXT.mimeType)) { callback(it) }
    val json = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ReportFormat.JSON.mimeType)) { callback(it) }
    return { format ->
        try {
            when (format) {
                ReportFormat.TEXT -> text.launch("netkit-report.txt")
                ReportFormat.JSON -> json.launch("netkit-report.json")
            }
            true
        } catch (_: Exception) { false }
    }
}

/**
 * Zadání 47 §1: the report dialog. SSID, BSSID and the public IP are off by default; the preview
 * shows exactly what Copy, Share and Save hand over. The clip is marked sensitive when an
 * identifier is included.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DiagnosticReportDialog(
    state: DiagnosticReportUiState, onDismiss: () -> Unit, onSave: (ReportFormat, String) -> Unit,
) {
    val colors = NetKitTheme.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    var includeSsid by rememberSaveable { mutableStateOf(false) }
    var includeBssid by rememberSaveable { mutableStateOf(false) }
    var includePublicIp by rememberSaveable { mutableStateOf(false) }
    var format by rememberSaveable { mutableStateOf(ReportFormat.TEXT) }
    val input = state.input
    val labels = remember(configuration) { reportLabels(context) }
    val options = DiagnosticReportOptions(includeSsid, includeBssid, includePublicIp)
    val text = remember(input, options, format, labels) {
        input?.let { buildDiagnosticReport(it, options) }?.let { report ->
            if (format == ReportFormat.JSON) diagnosticReportJson(report) else diagnosticReportText(report, labels)
        }
    }
    val sensitive = includeSsid || includeBssid || includePublicIp
    val shareTitle = stringResource(R.string.report_share_chooser)
    val subject = stringResource(R.string.report_title)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surface,
        modifier = Modifier.testTag("report_dialog").semantics { testTagsAsResourceId = BuildConfig.DEBUG },
        title = { Text(stringResource(R.string.report_title), style = NetKitType.panelTitle, color = colors.text) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                StatusBanner(stringResource(R.string.report_identifiers_note), StatusKind.INFO)
                val wifi = input?.wifi
                ToggleRow(stringResource(R.string.report_include_ssid), includeSsid, enabled = wifi?.ssid != null, "report_include_ssid") { includeSsid = it }
                ToggleRow(stringResource(R.string.report_include_bssid), includeBssid, enabled = wifi?.bssid != null, "report_include_bssid") { includeBssid = it }
                ToggleRow(stringResource(R.string.report_include_public_ip), includePublicIp, enabled = input?.let(::hasConsentableAddresses) == true,
                    "report_include_public_ip") { includePublicIp = it }
                Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    ReportFormat.entries.forEach { entry ->
                        SmallChip(stringResource(if (entry == ReportFormat.TEXT) R.string.lan_format_text else R.string.lan_format_json),
                            entry == format, Modifier.testTag("report_format_${entry.extension}")) { format = entry }
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    PrimaryButton(stringResource(R.string.report_share), {
                        if (text != null && !shareText(context, shareTitle, text, subject))
                            Toast.makeText(context, R.string.report_share_failed, Toast.LENGTH_SHORT).show()
                    }, Modifier.testTag("report_share"), enabled = text != null, small = true)
                    TonalButton(stringResource(R.string.report_copy), {
                        if (text != null) {
                            val copied = copyPlainText(context, subject, text, sensitive)
                            Toast.makeText(context, if (copied) R.string.report_copied else R.string.report_copy_failed, Toast.LENGTH_SHORT).show()
                        }
                    }, Modifier.testTag("report_copy"), enabled = text != null, small = true)
                    NeutralButton(stringResource(R.string.report_save), { if (text != null) onSave(format, text) },
                        Modifier.testTag("report_save"), enabled = text != null, small = true)
                }
                when (state.saveNotice) {
                    ExportNotice.SAVED -> StatusBanner(stringResource(R.string.report_saved), StatusKind.INFO)
                    ExportNotice.FAILED -> StatusBanner(stringResource(R.string.report_save_failed), StatusKind.ERROR)
                    null -> Unit
                }
                Text(stringResource(R.string.report_preview), style = NetKitType.label, color = colors.muted)
                Box(Modifier.fillMaxWidth().heightIn(max = 220.dp).background(colors.surface2, NetKitShape.nested)
                    .verticalScroll(rememberScrollState()).padding(Spacing.medium).testTag("report_preview")) {
                    Text(text ?: stringResource(R.string.report_loading), style = NetKitType.addressFor(NetKitType.label), color = colors.text)
                }
                Text(stringResource(R.string.report_local_note), style = NetKitType.label, color = colors.muted)
            }
        },
        confirmButton = {
            TextButton(onDismiss, Modifier.testTag("report_close")) { Text(stringResource(R.string.report_close), color = colors.accent) }
        },
    )
}

@Composable
private fun ToggleRow(text: String, checked: Boolean, enabled: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    val colors = NetKitTheme.colors
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .toggleable(value = checked && enabled, enabled = enabled, role = Role.Switch, onValueChange = onChange).testTag(tag),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        Text(text, Modifier.weight(1f), style = NetKitType.body, color = if (enabled) colors.text else colors.dim)
        Switch(checked = checked && enabled, onCheckedChange = null, enabled = enabled, colors = netKitSwitchColors())
    }
}
