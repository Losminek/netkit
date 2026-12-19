package cz.netkit.shared.diagnose

import cz.netkit.shared.lan.Ipv6Address
import cz.netkit.shared.lan.Ipv6Scope
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.net.InternetValidation
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.net.isPrivateOrLocalTarget
import cz.netkit.shared.report.numeric
import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wifi.signalQuality

enum class DiagnosisStep { CONNECTION, ADDRESS, GATEWAY, DNS, INTERNET, PORTAL }
enum class StepStatus { OK, NOTE, WARNING, ERROR, UNKNOWN, SKIPPED }
enum class Conclusion { OFFLINE, PORTAL, DHCP, DNS, PRIVATE_DNS, UPSTREAM, PASSED, VALIDATED_WITHOUT_ECHO, INCONCLUSIVE }
enum class PrivateDnsMode { OFF, AUTOMATIC, CUSTOM }

/** A null probe means unavailable. False means the probe ran without a successful reply. */
data class ConnectionFacts(
    val kind: NetKind? = null,
    val offline: Boolean = false,
    val rssi: Int? = null,
    val ipv4: String? = null,
    val ipv6: String? = null,
    val gateway: String? = null,
    val validation: InternetValidation? = null,
    val privateDns: PrivateDnsMode? = null,
    val ipTarget: String? = null,
    val dnsName: String? = null,
    val gatewayReply: Boolean? = null,
    val dnsReply: Boolean? = null,
    val ipReply: Boolean? = null,
) {
    val hasLinkLocalIpv4 get() = ipv4?.let(::ipv4Number)?.let(::isLinkLocalIpv4) == true
}

internal fun isLinkLocalIpv4(address: Long): Boolean = address ushr 16 == 0xa9feL

data class Diagnosis(val facts: ConnectionFacts, val steps: Map<DiagnosisStep, StepStatus>, val conclusion: Conclusion)

fun diagnose(facts: ConnectionFacts): Diagnosis = with(facts) {
    val localV4 = hasLinkLocalIpv4
    val remoteIpTarget = ipTarget != null && ipv4Number(ipTarget) != null && !isPrivateOrLocalTarget(ipTarget)
    val portal = validation == InternetValidation.CAPTIVE_PORTAL
    val validated = validation == InternetValidation.VALIDATED
    val ipWorks = ipReply == true && remoteIpTarget
    val silentGatewayStatus = if (validated || ipWorks) StepStatus.NOTE else StepStatus.WARNING
    val wifi = kind == NetKind.WIFI
    val steps = DiagnosisStep.entries.associateWith { step ->
        when {
            offline -> if (step == DiagnosisStep.CONNECTION) StepStatus.ERROR else StepStatus.SKIPPED
            kind == null -> StepStatus.UNKNOWN
            else -> when (step) {
                DiagnosisStep.CONNECTION -> if (wifi && signalQuality(rssi) == SignalQuality.POOR) StepStatus.WARNING else StepStatus.OK
                DiagnosisStep.ADDRESS -> when {
                    localV4 -> StepStatus.WARNING
                    ipv4 != null || ipv6 != null -> StepStatus.OK
                    else -> StepStatus.UNKNOWN
                }
                DiagnosisStep.GATEWAY -> if (wifi) probeStatus(gatewayReply, silentGatewayStatus) else StepStatus.SKIPPED
                DiagnosisStep.DNS -> probeStatus(dnsReply, StepStatus.ERROR)
                DiagnosisStep.INTERNET -> when {
                    validated && (ipReply == true || dnsReply == true) -> StepStatus.OK
                    ipReply == null && !validated -> StepStatus.UNKNOWN
                    else -> StepStatus.WARNING
                }
                DiagnosisStep.PORTAL -> when {
                    portal -> StepStatus.WARNING
                    validation == null -> StepStatus.UNKNOWN
                    else -> StepStatus.OK
                }
            }
        }
    }
    val conclusion = when {
        offline -> Conclusion.OFFLINE
        kind == null -> Conclusion.INCONCLUSIVE
        portal -> Conclusion.PORTAL
        localV4 && (ipv6 == null || Ipv6Address.parse(ipv6)?.scope == Ipv6Scope.LINK_LOCAL) && !validated && ipReply != true -> Conclusion.DHCP
        dnsReply == false && (ipWorks || validated) ->
            if (privateDns == PrivateDnsMode.CUSTOM) Conclusion.PRIVATE_DNS else Conclusion.DNS
        wifi && gatewayReply == true && dnsReply == false && ipReply == false &&
            remoteIpTarget && validation == InternetValidation.NOT_VALIDATED -> Conclusion.UPSTREAM
        dnsReply == true && validated -> if (ipReply == true) Conclusion.PASSED else Conclusion.VALIDATED_WITHOUT_ECHO
        else -> Conclusion.INCONCLUSIVE
    }
    Diagnosis(facts, steps, conclusion)
}

private fun probeStatus(reply: Boolean?, failed: StepStatus) = when (reply) {
    true -> StepStatus.OK
    false -> failed
    null -> StepStatus.UNKNOWN
}

/** Only trusted localized labels and canonical local literals can enter the system share sheet. */
fun diagnosisShareText(
    result: Diagnosis, conclusionText: (Conclusion) -> String, stepText: (DiagnosisStep) -> String,
    statusText: (StepStatus) -> String,
): String = buildString {
    append(conclusionText(result.conclusion))
    for ((step, status) in result.steps) {
        appendLine()
        append(stepText(step)).append(" — ").append(statusText(status))
        val addresses = when (step) {
            DiagnosisStep.ADDRESS -> listOf(result.facts.ipv4, result.facts.ipv6)
            DiagnosisStep.GATEWAY -> listOf(result.facts.gateway)
            else -> emptyList()
        }
        for (address in addresses.mapNotNull(::numeric).filter(::isPrivateOrLocalTarget)) append(" · ").append(address)
    }
}
