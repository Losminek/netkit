package cz.netkit.app.diagnose

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.R
import cz.netkit.app.overview.signed
import cz.netkit.app.net.netKindLabel
import cz.netkit.app.ui.*
import cz.netkit.app.ui.about.SubscreenHeader
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.app.ui.theme.NetKitType
import cz.netkit.shared.diagnose.*
import cz.netkit.shared.net.InternetValidation
import cz.netkit.shared.net.NetKind

@Composable
internal fun DiagnosisScreen(model: DiagnosisViewModel, retry: () -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val activity = LocalActivity.current
    LifecycleResumeEffect(model) {
        model.resume()
        onPauseOrDispose { model.pause(changingConfigurations = activity?.isChangingConfigurations == true) }
    }
    BackHandler(onBack = onBack)
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.normal, vertical = Spacing.small),
        verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
        SubscreenHeader(stringResource(R.string.d75_title), "diagnosis_back", onBack) { SettingsHeaderButton() }
        SectionCard {
            when (val current = state) {
                is RunState.Finished -> {
                    val result = current.result
                    val conclusion = result.conclusion
                    val kind = when (conclusion) {
                        Conclusion.PASSED, Conclusion.VALIDATED_WITHOUT_ECHO, Conclusion.INCONCLUSIVE -> StatusKind.INFO
                        else -> StatusKind.WARNING
                    }
                    val action = when {
                        conclusion == Conclusion.PORTAL -> R.string.d75_sign_in
                        conclusion == Conclusion.PRIVATE_DNS -> R.string.d75_dns_settings
                        conclusion == Conclusion.OFFLINE || conclusion == Conclusion.DHCP && result.facts.kind == NetKind.WIFI ->
                            R.string.d75_wifi_settings
                        else -> null
                    }
                    StatusBanner(stringResource(conclusion.label), kind) {
                        if (action != null) TonalButton(stringResource(action), { openSettings(context, conclusion) }, small = true)
                    }
                    Column {
                        result.steps.forEach { (step, status) -> StepRow(step, status, result.facts) }
                    }
                    NeutralButton(stringResource(R.string.report_share), {
                        val text = diagnosisShareText(result, { resources.getString(it.label) },
                            { resources.getString(it.label) }, { resources.getString(it.label) })
                        if (!shareText(context, resources.getString(R.string.d75_title), text))
                            Toast.makeText(context, R.string.report_share_failed, Toast.LENGTH_SHORT).show()
                    })
                }
                RunState.Running -> StatusBanner(stringResource(R.string.d75_running))
                RunState.Changed -> StatusBanner(stringResource(R.string.d75_changed), StatusKind.WARNING)
                RunState.Idle -> StatusBanner(stringResource(R.string.d75_idle))
            }
            if (state == RunState.Running) NeutralButton(stringResource(R.string.wifi_signal_cancel), model::close)
            else PrimaryButton(stringResource(R.string.retry), retry)
        }
    }
}

@Composable
private fun StepRow(step: DiagnosisStep, status: StepStatus, facts: ConnectionFacts) {
    val colors = NetKitTheme.colors
    val (icon, tint) = when (status) {
        StepStatus.OK -> NetKitIcons.Shield to colors.ok
        StepStatus.WARNING -> NetKitIcons.Warning to colors.warn
        StepStatus.ERROR -> NetKitIcons.Error to colors.err
        StepStatus.NOTE, StepStatus.UNKNOWN -> NetKitIcons.Info to colors.dim
        StepStatus.SKIPPED -> NetKitIcons.Minus to colors.dim
    }
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.drawBehind {
        val x = 10.dp.toPx()
        val center = 18.dp.toPx()
        if (step != DiagnosisStep.CONNECTION) drawLine(colors.divider, Offset(x, 0f), Offset(x, center - x))
        if (step != DiagnosisStep.PORTAL) drawLine(colors.divider, Offset(x, center + x), Offset(x, size.height))
    }.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Icon(icon, null, Modifier.size(20.dp), tint = tint)
        Column(Modifier.weight(1f)) {
            Text(stringResource(step.label) + " · " + stringResource(status.label),
                style = NetKitType.panelTitle, color = colors.text)
            val values = when (step) {
                DiagnosisStep.ADDRESS -> listOfNotNull(facts.ipv4, facts.ipv6)
                DiagnosisStep.GATEWAY -> listOfNotNull(facts.gateway)
                DiagnosisStep.DNS -> listOfNotNull(facts.dnsName)
                DiagnosisStep.INTERNET -> listOfNotNull(facts.ipTarget)
                else -> emptyList()
            }
            values.forEach { Text(it, style = NetKitType.address, color = colors.text) }
            val detail = stepDetail(step, facts)
            if (detail.isNotEmpty()) Text(detail, style = NetKitType.body, color = colors.muted)
        }
    }
}

@Composable
private fun stepDetail(step: DiagnosisStep, f: ConnectionFacts): String {
    val kind = f.kind ?: return if (step == DiagnosisStep.CONNECTION && f.offline) stringResource(R.string.net_kind_none) else ""
    return when (step) {
        DiagnosisStep.CONNECTION -> when (kind) {
            NetKind.VPN -> stringResource(R.string.d75_vpn)
            NetKind.WIFI -> listOf(stringResource(netKindLabel(kind)), f.rssi?.let { stringResource(R.string.d75_rssi, signed(it)) }
                ?: stringResource(R.string.d75_no_signal)).joinToString("\n")
            else -> stringResource(netKindLabel(kind))
        }
        DiagnosisStep.ADDRESS -> if (f.hasLinkLocalIpv4) stringResource(R.string.d75_local_address) else ""
        DiagnosisStep.GATEWAY -> if (f.kind != NetKind.WIFI) stringResource(R.string.d75_gateway_skip)
            else stringResource(echoText(f.gatewayReply))
        DiagnosisStep.DNS -> listOfNotNull(f.dnsReply?.let { stringResource(if (it) R.string.d75_dns_yes else R.string.d75_dns_no) },
            f.privateDns?.let { stringResource(when (it) {
                PrivateDnsMode.OFF -> R.string.d75_dns_off
                PrivateDnsMode.AUTOMATIC -> R.string.d75_dns_auto
                PrivateDnsMode.CUSTOM -> R.string.d75_dns_custom
            }) }).joinToString("\n")
        DiagnosisStep.INTERNET -> listOfNotNull(stringResource(echoText(f.ipReply)), f.validation?.let {
            stringResource(R.string.d75_system, stringResource(when (it) {
                InternetValidation.VALIDATED -> R.string.internet_validated
                InternetValidation.NOT_VALIDATED -> R.string.internet_not_validated
                InternetValidation.CAPTIVE_PORTAL -> R.string.internet_captive_portal
            }))
        }).joinToString("\n")
        DiagnosisStep.PORTAL -> when (f.validation) {
            InternetValidation.CAPTIVE_PORTAL -> stringResource(R.string.internet_captive_portal)
            null -> ""
            else -> stringResource(R.string.d75_no_portal)
        }
    }
}

private fun echoText(reply: Boolean?) = when (reply) {
    null -> R.string.d75_ip_unknown
    true -> R.string.d75_echo
    false -> R.string.d75_no_echo
}

private fun openSettings(context: Context, conclusion: Conclusion) {
    val actions = when (conclusion) {
        Conclusion.PORTAL -> listOf(Settings.Panel.ACTION_INTERNET_CONNECTIVITY, Settings.ACTION_WIFI_SETTINGS)
        Conclusion.PRIVATE_DNS -> listOf(Settings.ACTION_WIRELESS_SETTINGS)
        else -> listOf(Settings.ACTION_WIFI_SETTINGS)
    }
    for (candidate in actions + Settings.ACTION_SETTINGS) {
        try {
            context.startActivity(Intent(candidate))
            return
        } catch (_: ActivityNotFoundException) {
            // Try the general system settings.
        } catch (_: SecurityException) {
            // An OEM may restrict its specific settings activity.
        }
    }
    Toast.makeText(context, R.string.wifi_signal_settings_failed, Toast.LENGTH_LONG).show()
}
