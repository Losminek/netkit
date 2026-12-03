package cz.netkit.shared.report

import cz.netkit.shared.speed.SpeedRecord

/*
 * Plain-text forms of the diagnostic report (zadání 47 §1) and of one speed-test / iperf3 result
 * (§4). Labels come from the app's string resources through [ReportLabels]; values are the same
 * validated, sanitized values as in the JSON. Numbers use a dot and fixed decimals, so the text
 * reads the same in a ticket whatever the phone's locale.
 */

/** Every label of the text forms; [ReportLabels.english] is the fallback and the test reference. */
enum class ReportLabel {
    TITLE, SPEED_TITLE, TIME, APP_VERSION, SECTION_NETWORK, NETWORK_TYPE, METERED, INTERFACE, IPV4, IPV6, GATEWAY, DNS,
    PRIVATE_DNS, DHCP_SERVER, MTU, SECTION_WIFI, SSID, BSSID, SIGNAL, LINK_RATE, CHANNEL, BAND, WIDTH, STANDARD,
    SECTION_LATENCY, LATENCY_GATEWAY, LATENCY_INTERNET, LOSS, NO_DATA, SECTION_PUBLIC_IP, PUBLIC_IP, ASN, PROVIDER,
    SECTION_SPEED, SECTION_IPERF3, SERVER, ENGINE, DOWNLOAD, UPLOAD, LATENCY, JITTER, RETRANSMITS, PARTIAL,
    YES, NO, NET_WIFI, NET_CELLULAR, NET_ETHERNET, NET_VPN, NET_OTHER,
    /** Vlna 6 B6. */
    INTERNET, INTERNET_VALIDATED, INTERNET_CAPTIVE_PORTAL, INTERNET_NOT_VALIDATED,
}

fun interface ReportLabels {
    fun label(key: ReportLabel): String

    companion object {
        val english = ReportLabels { key ->
            when (key) {
                ReportLabel.TITLE -> "NetKit diagnostic report"
                ReportLabel.SPEED_TITLE -> "NetKit speed test"
                ReportLabel.TIME -> "Time"
                ReportLabel.APP_VERSION -> "App version"
                ReportLabel.SECTION_NETWORK -> "Network"
                ReportLabel.NETWORK_TYPE -> "Network type"
                ReportLabel.METERED -> "Metered"
                ReportLabel.INTERFACE -> "Interface"
                ReportLabel.IPV4 -> "IPv4"
                ReportLabel.IPV6 -> "IPv6"
                ReportLabel.GATEWAY -> "Gateway"
                ReportLabel.DNS -> "DNS"
                ReportLabel.PRIVATE_DNS -> "Private DNS"
                ReportLabel.DHCP_SERVER -> "DHCP server"
                ReportLabel.MTU -> "MTU"
                ReportLabel.SECTION_WIFI -> "Wi-Fi"
                ReportLabel.SSID -> "SSID"
                ReportLabel.BSSID -> "BSSID"
                ReportLabel.SIGNAL -> "Signal"
                ReportLabel.LINK_RATE -> "Link rate RX/TX"
                ReportLabel.CHANNEL -> "Channel"
                ReportLabel.BAND -> "Band"
                ReportLabel.WIDTH -> "Channel width"
                ReportLabel.STANDARD -> "Standard"
                ReportLabel.SECTION_LATENCY -> "Latency (last minute)"
                ReportLabel.LATENCY_GATEWAY -> "Gateway"
                ReportLabel.LATENCY_INTERNET -> "Internet"
                ReportLabel.LOSS -> "loss"
                ReportLabel.NO_DATA -> "no data"
                ReportLabel.SECTION_PUBLIC_IP -> "Public IP"
                ReportLabel.PUBLIC_IP -> "Address"
                ReportLabel.ASN -> "ASN"
                ReportLabel.PROVIDER -> "Provider"
                ReportLabel.SECTION_SPEED -> "Last speed test"
                ReportLabel.SECTION_IPERF3 -> "Last iperf3"
                ReportLabel.SERVER -> "Server"
                ReportLabel.ENGINE -> "Engine"
                ReportLabel.DOWNLOAD -> "Download"
                ReportLabel.UPLOAD -> "Upload"
                ReportLabel.LATENCY -> "Latency"
                ReportLabel.JITTER -> "Jitter"
                ReportLabel.RETRANSMITS -> "Retransmits"
                ReportLabel.PARTIAL -> "incomplete result"
                ReportLabel.YES -> "yes"
                ReportLabel.NO -> "no"
                ReportLabel.NET_WIFI -> "Wi-Fi"
                ReportLabel.NET_CELLULAR -> "Mobile data"
                ReportLabel.NET_ETHERNET -> "Ethernet"
                ReportLabel.NET_VPN -> "VPN"
                ReportLabel.NET_OTHER -> "Other"
                ReportLabel.INTERNET -> "Internet"
                ReportLabel.INTERNET_VALIDATED -> "validated by the system"
                ReportLabel.INTERNET_CAPTIVE_PORTAL -> "captive portal (sign-in required)"
                ReportLabel.INTERNET_NOT_VALIDATED -> "not validated"
            }
        }
    }
}

/** Text form of [report]; sections without data are left out, the latency section always appears. */
fun diagnosticReportText(report: DiagnosticReport, labels: ReportLabels = ReportLabels.english): String = buildString {
    fun l(key: ReportLabel) = labels.label(key)
    fun line(key: ReportLabel, value: String?) { if (value != null) append(l(key)).append(": ").append(value).append('\n') }
    fun section(key: ReportLabel) { append('\n').append("== ").append(l(key)).append(" ==\n") }
    append(l(ReportLabel.TITLE)).append('\n')
    line(ReportLabel.TIME, report.generatedAt)
    line(ReportLabel.APP_VERSION, report.appVersion)

    val net = report.network
    section(ReportLabel.SECTION_NETWORK)
    line(ReportLabel.NETWORK_TYPE, net.type?.let { netLabel(it, labels) } ?: l(ReportLabel.NO_DATA))
    line(ReportLabel.METERED, net.metered?.let { l(if (it) ReportLabel.YES else ReportLabel.NO) })
    line(ReportLabel.INTERNET, when (net.internet) {
        "validated" -> l(ReportLabel.INTERNET_VALIDATED)
        "captive_portal" -> l(ReportLabel.INTERNET_CAPTIVE_PORTAL)
        "not_validated" -> l(ReportLabel.INTERNET_NOT_VALIDATED)
        else -> null
    })
    line(ReportLabel.INTERFACE, net.interfaceName)
    line(ReportLabel.IPV4, net.ipv4)
    line(ReportLabel.IPV6, net.ipv6)
    line(ReportLabel.GATEWAY, net.gateway)
    line(ReportLabel.DNS, net.dns.takeIf { it.isNotEmpty() }?.joinToString(", "))
    if (net.privateDns) line(ReportLabel.PRIVATE_DNS, net.privateDnsHost ?: l(ReportLabel.YES))
    line(ReportLabel.DHCP_SERVER, net.dhcpServer)
    line(ReportLabel.MTU, net.mtu?.toString())

    report.wifi?.let { w ->
        section(ReportLabel.SECTION_WIFI)
        line(ReportLabel.SSID, w.ssid)
        line(ReportLabel.BSSID, w.bssid)
        line(ReportLabel.SIGNAL, w.rssiDbm?.let { "$it dBm" })
        if (w.rxLinkMbps != null || w.txLinkMbps != null)
            line(ReportLabel.LINK_RATE, "${w.rxLinkMbps ?: "–"} / ${w.txLinkMbps ?: "–"} Mb/s")
        line(ReportLabel.CHANNEL, w.channel?.let { channel -> w.frequencyMhz?.let { "$channel ($it MHz)" } ?: "$channel" })
        line(ReportLabel.BAND, w.band?.let { "$it GHz" })
        line(ReportLabel.WIDTH, w.widthMhz?.let { "$it MHz" })
        line(ReportLabel.STANDARD, w.standard)
    }

    section(ReportLabel.SECTION_LATENCY)
    fun latencyLine(key: ReportLabel, value: ReportLatency?) {
        val text = if (value == null || value.received == 0 && value.sent == 0) l(ReportLabel.NO_DATA) else buildString {
            value.target?.let { append(it).append(": ") }
            if (value.received > 0) append("${num(value.minMs)}/${num(value.avgMs)}/${num(value.maxMs)} ms, ")
            append(l(ReportLabel.LOSS)).append(' ').append(num(value.lossPercent)).append(" % (")
            append(value.received).append('/').append(value.sent).append(')')
            value.jitterMs?.let { append(", ").append(l(ReportLabel.JITTER).lowercase()).append(' ').append(num(it)).append(" ms") }
        }
        line(key, text)
    }
    if (report.gatewayLatency != null || report.wifi != null) latencyLine(ReportLabel.LATENCY_GATEWAY, report.gatewayLatency)
    latencyLine(ReportLabel.LATENCY_INTERNET, report.internetLatency)

    report.publicIp?.let { p ->
        section(ReportLabel.SECTION_PUBLIC_IP)
        line(ReportLabel.PUBLIC_IP, listOfNotNull(p.ipv4, p.ipv6).takeIf { it.isNotEmpty() }?.joinToString(", "))
        line(ReportLabel.ASN, p.asn?.let { "AS$it" })
        line(ReportLabel.PROVIDER, p.provider)
    }
    report.speedTest?.let { section(ReportLabel.SECTION_SPEED); speedLines(it, labels, ::line) }
    report.iperf3?.let { section(ReportLabel.SECTION_IPERF3); speedLines(it, labels, ::line) }
}.trimEnd('\n') + "\n"

/**
 * Share text of one speed-test or iperf3 result (§4): time, network type, server and engine,
 * download/upload, latency, jitter and retransmits. The SSID only when [includeSsid].
 */
fun speedShareText(record: SpeedRecord, labels: ReportLabels = ReportLabels.english, includeSsid: Boolean = false): String = buildString {
    fun line(key: ReportLabel, value: String?) { if (value != null) append(labels.label(key)).append(": ").append(value).append('\n') }
    append(labels.label(ReportLabel.SPEED_TITLE)).append('\n')
    speedLines(reportSpeed(record), labels, ::line)
    if (includeSsid) line(ReportLabel.SSID, record.ssid?.let { clean(it, 64) })
}.trimEnd('\n') + "\n"

private fun speedLines(speed: ReportSpeed, labels: ReportLabels, line: (ReportLabel, String?) -> Unit) {
    line(ReportLabel.TIME, speed.time)
    line(ReportLabel.NETWORK_TYPE, netLabel(speed.networkType, labels))
    line(ReportLabel.SERVER, speed.server)
    line(ReportLabel.ENGINE, when (speed.engine) { "librespeed" -> "LibreSpeed"; "ndt7" -> "M-Lab NDT7"; else -> "iperf3" })
    line(ReportLabel.DOWNLOAD, speed.downloadMbps?.let { "${num(it)} Mb/s" })
    line(ReportLabel.UPLOAD, speed.uploadMbps?.let { "${num(it)} Mb/s" })
    line(ReportLabel.LATENCY, speed.latencyMs?.let { "${num(it)} ms" })
    line(ReportLabel.JITTER, speed.jitterMs?.let { "${num(it)} ms" })
    line(ReportLabel.RETRANSMITS, listOfNotNull(speed.retransmits?.toString(), speed.retransPercent?.let { "${num(it)} %" })
        .takeIf { it.isNotEmpty() }?.joinToString(" · "))
    if (speed.partial) line(ReportLabel.PARTIAL, labels.label(ReportLabel.YES))
}

private fun netLabel(name: String, labels: ReportLabels): String = labels.label(when (name) {
    "wifi" -> ReportLabel.NET_WIFI
    "cellular" -> ReportLabel.NET_CELLULAR
    "ethernet" -> ReportLabel.NET_ETHERNET
    "vpn" -> ReportLabel.NET_VPN
    else -> ReportLabel.NET_OTHER
})

/** `12.3`, `0`, `1500`: at most one decimal, no exponent, `–` for null. */
internal fun num(value: Double?): String {
    val rounded = round(value, 1) ?: return "–"
    val whole = rounded.toLong()
    if (rounded == whole.toDouble()) return whole.toString()
    val tenths = kotlin.math.abs(kotlin.math.round(rounded * 10).toLong() % 10)
    val sign = if (rounded < 0 && whole == 0L) "-" else ""
    return "$sign$whole.$tenths"
}
