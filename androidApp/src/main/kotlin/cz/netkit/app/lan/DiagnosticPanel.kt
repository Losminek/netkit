package cz.netkit.app.lan

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import cz.netkit.app.R
import cz.netkit.app.net.netKindLabel
import cz.netkit.app.ui.*
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.shared.lan.*
import cz.netkit.shared.publicip.RdapInfo

@Composable
internal fun DiagnosticPanel(state: LanUiState, model: LanViewModel) {
    val label = when (state.tool) {
        LanTool.RECORDS -> R.string.diag_dns_input
        LanTool.WEB -> R.string.diag_url
        else -> R.string.diag_ip_asn
    }
    val tool = when (state.tool) {
        LanTool.RECORDS -> R.string.diag_records
        LanTool.WEB -> R.string.diag_web
        else -> R.string.diag_rdap
    }
    SectionCard(stringResource(tool), meta = stringResource(state.routeKind?.let(::netKindLabel) ?: R.string.net_kind_none)) {
        TargetInput(state.diagnosticInput, model::diagnosticInput, label, !state.busy, requireNotNull(state.tool.targetField),
            state.targets, model, Modifier.fillMaxWidth())
        if (state.tool == LanTool.RECORDS && !state.busy) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                RecordType.entries.forEach { type -> ChoiceChip(type.name, state.recordType == type) { model.recordType(type) } }
            }
        }
        if (state.tool == LanTool.RECORDS) {
            Field(state.recordServer, model::recordServer, R.string.lan73_dns_server, !state.busy, mono = true)
            if (state.recordServer.isNotBlank()) Text(stringResource(R.string.lan73_dns_note))
        }
        when (state.tool) {
            LanTool.RDAP -> Text(stringResource(R.string.diag_rdap_note))
            LanTool.WEB -> Text(stringResource(R.string.diag_web_note))
            else -> Unit
        }
        if (state.busy) NeutralButton(stringResource(R.string.lan_stop), model::cancelActive)
        else if (state.webConfirmation != null) {
            val target = state.webConfirmation
            val source = target.redirectFromHost
            val address = target.address.hostAddress
            Text(when {
                source != null && target.route == WebRoute.FAKE_IP ->
                    stringResource(R.string.diag_fake_ip_redirect_confirmation, source, target.url.toString(), address)
                target.route == WebRoute.FAKE_IP -> stringResource(R.string.diag_fake_ip_confirmation, target.url.host, address)
                else -> stringResource(R.string.diag_local_confirmation, target.url.host, address)
            })
            PrimaryButton(stringResource(R.string.diag_local_continue), { model.confirmWeb(target) })
            NeutralButton(stringResource(R.string.lan_cancel), model::cancelActive)
        } else {
            PrimaryButton(stringResource(R.string.lan_start), { model.startDiagnostic() }, enabled = state.diagnosticInput.isNotBlank())
            state.redirectPrefill?.let { target ->
                NeutralButton(stringResource(R.string.diag_prefill_redirect), { model.diagnosticInput(target) })
            }
            if (state.tool == LanTool.RECORDS && state.canCompare) {
                Text(stringResource(if (state.recordServer.isBlank()) R.string.diag_split_warning else R.string.lan73_split_disabled), color = NetKitTheme.colors.muted)
                NeutralButton(stringResource(R.string.diag_split), { model.startDiagnostic(compare = true) },
                    enabled = state.diagnosticInput.isNotBlank() && state.recordServer.isBlank())
            }
        }
    }
}

internal fun RecordReply.rows(query: String, type: RecordType, route: String, serverInfo: String? = null): List<LanResult> {
    val bits = listOf("AA" to 0x0400, "TC" to 0x0200, "RD" to 0x0100, "RA" to 0x0080)
    val header = "RCODE=$rcode ${dnsRcodeName(rcode).orEmpty()} · " + bits.joinToString(" ") { (name, mask) ->
        "$name=${if (flags and mask != 0) 1 else 0}"
    }
    val detail = listOfNotNull(serverInfo, header).joinToString("\n")
    return listOf(LanResult(query, type.name, method = route, detail = detail)) + records.map { rr ->
        val type = RecordType.entries.firstOrNull { it.code == rr.type }?.name ?: "TYPE${rr.type}"
        LanResult(rr.owner, "$type · TTL=${rr.ttl}", route, detail = rr.value)
    }
}

internal fun WebError.label() = when (this) {
    WebError.URL -> R.string.diag_invalid_url
    WebError.REDIRECT_LIMIT -> R.string.diag_redirect_limit
    WebError.REDIRECT_PORT -> R.string.diag_redirect_port
    WebError.ROUTE_CHANGED -> R.string.diag_web_route_changed
    WebError.LOCAL_REDIRECT -> R.string.diag_redirect_local
    WebError.TLS_NAME -> R.string.diag_tls_name
    WebError.TLS_TRUST -> R.string.diag_tls_trust
    WebError.TLS_VALIDITY -> R.string.diag_tls_validity
    WebError.TLS_HANDSHAKE -> R.string.diag_tls_handshake
    WebError.DNS -> R.string.diag_dns_failed
    WebError.CONNECT -> R.string.diag_connect_failed
    WebError.TIMEOUT -> R.string.lan_operation_timeout
    WebError.TLS -> R.string.diag_tls_error
    WebError.TRANSPORT -> R.string.lan_operation_failed
}

internal fun Context.webLines(report: WebReport): List<Pair<String, String>> = buildList {
    val missing = getString(R.string.lan_missing_value)
    for (hop in report.hops) {
        fun title(label: String) = if (hop.fromPreviousRun) getString(R.string.diag_previous_measurement, label) else label
        val times = hop.times
        add(title("${hop.method} ${hop.status}") to buildString {
            append(hop.url)
            append('\n').append(getString(R.string.diag_peer_ip, hop.peer.hostAddress))
            hop.location?.let { append("\nLocation: ").append(sanitizeLanText(it, 8192)) }
            hop.server?.let { append("\nServer: ").append(sanitizeLanText(it)) }
            hop.hsts?.let { append("\nStrict-Transport-Security: ").append(sanitizeLanText(it)) }
            append('\n').append(getString(R.string.diag_times, times.dns ?: missing, times.tcp ?: missing,
                times.tls ?: missing, times.ttfb ?: missing))
        })
        hop.tls?.let { tls ->
            add(title(getString(R.string.diag_tls_valid)) to "${tls.version} · ${tls.cipher}")
            tls.certificates.forEachIndexed { index, c ->
                add(title(getString(R.string.diag_cert, index + 1)) to
                    getString(R.string.diag_cert_fields, c.subject, c.issuer, c.from, c.until, c.san.ifEmpty { missing }, c.fingerprint))
            }
        }
    }
    report.skippedGet?.let { add(getString(R.string.diag_get_skipped) to it.toString()) }
    report.failedUrl?.let { add(getString(R.string.diag_url) to it.toString()) }
    report.reason?.takeIf { it.isNotBlank() }?.let { add(getString(R.string.diag_technical_detail) to it) }
}

internal fun Context.rdapLines(info: RdapInfo) = listOf(
    R.string.diag_network to info.network, R.string.diag_name to info.name, R.string.diag_country to info.country,
    R.string.diag_org to info.organization, R.string.diag_abuse to info.abuseEmail, R.string.diag_asn to info.asn,
).map { (label, value) -> getString(label) to (value ?: getString(R.string.lan_missing_value)) }
