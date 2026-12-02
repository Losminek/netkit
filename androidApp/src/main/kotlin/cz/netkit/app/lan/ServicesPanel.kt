package cz.netkit.app.lan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import cz.netkit.app.R
import cz.netkit.app.ui.KeyValue
import cz.netkit.app.ui.KeyValueRows
import cz.netkit.app.ui.NeutralButton
import cz.netkit.app.ui.SectionCard
import cz.netkit.app.ui.Spacing
import cz.netkit.app.ui.TonalButton
import cz.netkit.app.ui.Tone
import cz.netkit.app.ui.theme.NetKitShape
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.lan.LanDevice
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.lan.NtpReferenceKind
import cz.netkit.shared.lan.UdpProbeOutcome
import cz.netkit.shared.lan.UdpServicesResult

/**
 * "Služby (UDP)" in the device detail (zadání 39 §2.4). The SNMP community is a masked field kept
 * only in this composition (`remember`, not saveable: it never reaches the saved-state bundle,
 * the ViewModel state or storage); empty skips SNMP.
 */
@Composable
internal fun ServicesPanel(state: LanDevicesState, device: LanDevice, viewModel: LanDevicesViewModel) {
    val colors = NetKitTheme.colors
    var community by remember(device.address) { mutableStateOf("") }
    val services = state.services?.takeIf { it.address == device.address }
    val running = services?.status == LanRunStatus.RUNNING
    Box(Modifier.testTag("device_services")) {
        SectionCard(stringResource(R.string.lan39_services_title)) {
            Text(stringResource(R.string.lan39_services_hint), style = NetKitType.label, color = colors.muted)
            OutlinedTextField(community, { community = it.take(64) }, Modifier.fillMaxWidth().testTag("device_snmp_community"),
                enabled = !running, singleLine = true, label = { Text(stringResource(R.string.lan39_snmp_community)) },
                visualTransformation = PasswordVisualTransformation(), shape = NetKitShape.nested, textStyle = NetKitType.value,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                colors = OutlinedTextFieldDefaults.colors(focusedTextColor = colors.text, unfocusedTextColor = colors.text,
                    focusedBorderColor = colors.accent, unfocusedBorderColor = colors.border, focusedLabelColor = colors.accent,
                    unfocusedLabelColor = colors.muted, cursorColor = colors.accent))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (running) {
                    Text(stringResource(R.string.lan39_services_running), Modifier.weight(1f), style = NetKitType.label, color = colors.muted)
                    NeutralButton(stringResource(R.string.lan_cancel), viewModel::cancelServiceProbe, Modifier.testTag("device_services_cancel"), small = true)
                } else TonalButton(stringResource(R.string.lan39_services_identify), { viewModel.identifyServices(device.address, community) },
                    Modifier.testTag("device_services_identify"), small = true)
            }
            services?.result?.let { ServiceRows(it, services.dnsAllowed) }
            if (services?.status == LanRunStatus.CANCELLED) Text(stringResource(R.string.lan39_services_cancelled), style = NetKitType.label, color = colors.muted)
        }
    }
}

@Composable
private fun ServiceRows(result: UdpServicesResult, dnsAllowed: Boolean) {
    val rows = buildList {
        val snmp = result.snmp
        if (snmp.outcome == UdpProbeOutcome.OK) {
            add(KeyValue(stringResource(R.string.lan39_snmp_name), snmp.sysName ?: stringResource(R.string.lan39_value_missing)))
            add(KeyValue(stringResource(R.string.lan39_snmp_descr), snmp.sysDescr ?: stringResource(R.string.lan39_value_missing)))
        } else add(KeyValue(stringResource(R.string.lan39_snmp), outcomeText(snmp.outcome, snmp.errorStatus, skipped = R.string.lan39_snmp_skipped),
            tone = outcomeTone(snmp.outcome)))
        val ntp = result.ntp
        val reply = ntp.reply
        add(if (ntp.outcome == UdpProbeOutcome.OK && reply != null) KeyValue(stringResource(R.string.lan39_ntp), ntpText(reply.stratum, reply.referenceKind, reply.reference, reply.leapUnsynchronized), monospace = true)
            else KeyValue(stringResource(R.string.lan39_ntp), outcomeText(ntp.outcome, null, skipped = R.string.lan39_value_missing), tone = outcomeTone(ntp.outcome)))
        val dns = result.dns
        val version = dns.reply
        add(when {
            dns.outcome == UdpProbeOutcome.OK && version != null -> KeyValue(stringResource(R.string.lan39_dns_version),
                version.version ?: stringResource(R.string.lan39_dns_hidden, version.rcode))
            else -> KeyValue(stringResource(R.string.lan39_dns_version), outcomeText(dns.outcome, null,
                skipped = if (dnsAllowed) R.string.lan39_value_missing else R.string.lan39_dns_skipped), tone = outcomeTone(dns.outcome))
        })
    }
    Column(Modifier.testTag("device_services_result")) { KeyValueRows(rows) }
}

@Composable
private fun ntpText(stratum: Int, kind: NtpReferenceKind, reference: String?, unsynchronized: Boolean): String {
    val ref = when (kind) {
        NtpReferenceKind.KISS_CODE -> stringResource(R.string.lan39_ntp_kiss, reference ?: "?")
        NtpReferenceKind.SOURCE -> reference ?: stringResource(R.string.lan39_value_missing)
        NtpReferenceKind.UPSTREAM_ADDRESS -> reference ?: stringResource(R.string.lan39_value_missing)
        NtpReferenceKind.NONE -> stringResource(R.string.lan39_ntp_unsynchronized)
    }
    val base = stringResource(R.string.lan39_ntp_value, stratum, ref)
    return if (unsynchronized && kind != NtpReferenceKind.NONE) base + SEPARATOR + stringResource(R.string.lan39_ntp_unsynchronized) else base
}

@Composable
private fun outcomeText(outcome: UdpProbeOutcome, errorStatus: Int?, skipped: Int): String = when (outcome) {
    UdpProbeOutcome.OK -> stringResource(R.string.lan39_value_missing)
    UdpProbeOutcome.ERROR -> errorStatus?.let { stringResource(R.string.lan39_snmp_error, it) } ?: stringResource(R.string.lan39_probe_invalid)
    UdpProbeOutcome.NO_REPLY -> stringResource(R.string.lan39_probe_no_reply)
    UdpProbeOutcome.CLOSED -> stringResource(R.string.lan39_probe_closed)
    UdpProbeOutcome.SKIPPED -> stringResource(skipped)
}

private fun outcomeTone(outcome: UdpProbeOutcome): Tone = when (outcome) {
    UdpProbeOutcome.ERROR -> Tone.WARN
    else -> Tone.NEUTRAL
}
