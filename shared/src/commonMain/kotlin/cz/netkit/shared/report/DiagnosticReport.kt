package cz.netkit.shared.report

import cz.netkit.shared.lan.LanNumericAddress
import cz.netkit.shared.lan.lanNumericAddress
import cz.netkit.shared.lan.pingStatistics
import cz.netkit.shared.lan.sanitizeLanText
import cz.netkit.shared.net.InternetValidation
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.net.internetValidationName
import cz.netkit.shared.net.isPrivateOrLocalTarget
import cz.netkit.shared.speed.SpeedEngine
import cz.netkit.shared.speed.SpeedRecord
import cz.netkit.shared.wifi.WifiBand
import cz.netkit.shared.wifi.isoUtc
import cz.netkit.shared.wifi.usableBssid
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Zadání 47 §1: the diagnostic report of Přehled. Pure model and serialization; the app collects
 * the input from what Přehled already measures and shows. The report never holds mobile cell
 * identity (cell ID, TAC, PCI, EARFCN: location data, D31 "local only"), SSH or SecureOn secrets,
 * or anything else outside [DiagnosticReportInput]; SSID, BSSID and the public IP are omitted
 * unless the user switches them on ([DiagnosticReportOptions], default all off).
 */

const val DIAGNOSTIC_REPORT_FORMAT = "netkit-diagnostic-report"
const val DIAGNOSTIC_REPORT_VERSION = 1
/** Latency and loss cover this window before [DiagnosticReportInput.generatedAtMs]. */
const val DIAGNOSTIC_LATENCY_WINDOW_S = 60
private const val TEXT_MAX = 128
private const val SSID_MAX = 64
private const val DNS_MAX = 8

/** Wi-Fi link as Přehled reads it; [standard] is display text such as `802.11ax`. */
data class DiagnosticWifiInput(
    val ssid: String?,
    val bssid: String?,
    val rssiDbm: Int?,
    val rxLinkMbps: Int?,
    val txLinkMbps: Int?,
    val frequencyMhz: Int?,
    val channel: Int?,
    val band: WifiBand,
    val widthMhz: Int?,
    val standard: String?,
)

/** ICMP samples of one target inside the report window; `null` sample = lost echo. */
data class DiagnosticLatencyInput(val target: String?, val samples: List<Double?>)

data class DiagnosticPublicIpInput(val ipv4: String?, val ipv6: String?, val asn: Long?, val provider: String?)

/**
 * Everything the report may contain. Deliberately no cellular field: Přehled's mobile card and
 * the cell detail stay out of the report. [lastSpeedTest] is the newest LibreSpeed/NDT7 record,
 * [lastIperf3] the newest iperf3 record of the speed-test history.
 */
data class DiagnosticReportInput(
    val generatedAtMs: Long,
    val appVersion: String,
    val networkKind: NetKind?,
    val metered: Boolean?,
    val interfaceName: String?,
    val ipv4: String?,
    val ipv6: String?,
    val gateway: String?,
    val dnsServers: List<String>,
    val privateDns: Boolean,
    val privateDnsHost: String?,
    val dhcpServer: String?,
    val mtu: Int?,
    val wifi: DiagnosticWifiInput?,
    val gatewayLatency: DiagnosticLatencyInput?,
    val internetLatency: DiagnosticLatencyInput?,
    val publicIp: DiagnosticPublicIpInput?,
    val lastSpeedTest: SpeedRecord?,
    val lastIperf3: SpeedRecord?,
    /** Vlna 6 B6: system validation of the default network (null = unknown, no network). */
    val internet: InternetValidation? = null,
)

/**
 * Identifying values are opt-in; the defaults share nothing that names the network or the line.
 * [includePublicIp] also covers public link addresses, the Private DNS hostname and non-local iperf3 endpoints.
 */
data class DiagnosticReportOptions(
    val includeSsid: Boolean = false,
    val includeBssid: Boolean = false,
    val includePublicIp: Boolean = false,
)

@Serializable
data class ReportNetwork(
    val type: String?,
    val metered: Boolean?,
    val interfaceName: String?,
    val ipv4: String?,
    val ipv6: String?,
    val gateway: String?,
    val dns: List<String>,
    val privateDns: Boolean,
    val privateDnsHost: String?,
    val dhcpServer: String?,
    val mtu: Int?,
    /** Vlna 6 B6: `validated`, `captive_portal`, `not_validated` or null (unknown). */
    val internet: String? = null,
)

@Serializable
data class ReportWifi(
    val ssid: String?,
    val bssid: String?,
    val rssiDbm: Int?,
    val rxLinkMbps: Int?,
    val txLinkMbps: Int?,
    val frequencyMhz: Int?,
    val channel: Int?,
    val band: String?,
    val widthMhz: Int?,
    val standard: String?,
)

/** ICMP statistics of one target over the window; times in ms, rounded to 0.1. */
@Serializable
data class ReportLatency(
    val target: String?,
    val sent: Int,
    val received: Int,
    val lossPercent: Double?,
    val minMs: Double?,
    val avgMs: Double?,
    val maxMs: Double?,
    val jitterMs: Double?,
)

@Serializable
data class ReportPublicIp(val ipv4: String?, val ipv6: String?, val asn: Long?, val provider: String?)

/** One speed-test or iperf3 result; never the SSID of the measured network. */
@Serializable
data class ReportSpeed(
    val time: String,
    val engine: String,
    val server: String,
    val networkType: String,
    val downloadMbps: Double?,
    val uploadMbps: Double?,
    val latencyMs: Double?,
    val jitterMs: Double?,
    val retransmits: Long?,
    val retransPercent: Double?,
    val partial: Boolean,
)

@Serializable
data class DiagnosticReport(
    val format: String = DIAGNOSTIC_REPORT_FORMAT,
    val version: Int = DIAGNOSTIC_REPORT_VERSION,
    val generatedAt: String,
    val appVersion: String,
    val network: ReportNetwork,
    val wifi: ReportWifi?,
    val latencyWindowSeconds: Int = DIAGNOSTIC_LATENCY_WINDOW_S,
    val gatewayLatency: ReportLatency?,
    val internetLatency: ReportLatency?,
    val publicIp: ReportPublicIp?,
    val speedTest: ReportSpeed?,
    val iperf3: ReportSpeed?,
)

/** Validated, sanitized, rounded and redacted by [options]. */
fun buildDiagnosticReport(input: DiagnosticReportInput, options: DiagnosticReportOptions = DiagnosticReportOptions()): DiagnosticReport {
    val wifi = input.wifi?.let { w ->
        ReportWifi(
            ssid = if (options.includeSsid) w.ssid?.let { clean(it, SSID_MAX) } else null,
            bssid = if (options.includeBssid) usableBssid(w.bssid) else null,
            rssiDbm = w.rssiDbm?.takeIf { it in -126..-1 },
            rxLinkMbps = w.rxLinkMbps?.takeIf { it in 0..100_000 },
            txLinkMbps = w.txLinkMbps?.takeIf { it in 0..100_000 },
            frequencyMhz = w.frequencyMhz?.takeIf { it in 1..100_000 },
            channel = w.channel?.takeIf { it in 1..233 },
            band = bandName(w.band),
            widthMhz = w.widthMhz?.takeIf { it in setOf(20, 40, 80, 160, 320) },
            standard = w.standard?.let { clean(it, 32) },
        )
    }
    val publicIp = if (!options.includePublicIp) null else input.publicIp?.let { p ->
        ReportPublicIp(numeric(p.ipv4), numeric(p.ipv6), p.asn?.takeIf { it in 1..4_294_967_295L }, p.provider?.let { clean(it, TEXT_MAX) })
    }?.takeIf { it.ipv4 != null || it.ipv6 != null || it.asn != null || it.provider != null }
    return DiagnosticReport(
        generatedAt = isoUtc(input.generatedAtMs),
        appVersion = clean(input.appVersion, 32) ?: "?",
        network = ReportNetwork(
            type = input.networkKind?.let(::netKindName),
            metered = input.metered,
            interfaceName = input.interfaceName?.let { clean(it, 32) },
            ipv4 = consented(numeric(input.ipv4), options),
            ipv6 = consented(numeric(input.ipv6), options),
            gateway = consented(numeric(input.gateway), options),
            dns = input.dnsServers.mapNotNull(::numeric).distinct().take(DNS_MAX),
            privateDns = input.privateDns,
            privateDnsHost = if (options.includePublicIp) input.activePrivateDnsHost() else null,
            dhcpServer = consented(numeric(input.dhcpServer)?.takeIf { it != "0.0.0.0" }, options),
            mtu = input.mtu?.takeIf { it in 68..65_535 },
            internet = input.internet?.let(::internetValidationName),
        ),
        wifi = wifi,
        gatewayLatency = input.gatewayLatency?.let { latency(it)?.let { l -> l.copy(target = consented(l.target, options)) } },
        internetLatency = input.internetLatency?.let(::latency),
        publicIp = publicIp,
        speedTest = input.lastSpeedTest?.takeIf { it.engine != SpeedEngine.IPERF3 }?.let(::reportSpeed),
        iperf3 = input.lastIperf3?.takeIf { it.engine == SpeedEngine.IPERF3 }?.let { record ->
            val speed = reportSpeed(record)
            if (options.includePublicIp || !record.serverNeedsConsent()) speed else speed.copy(server = "?")
        },
    )
}

private val reportJson = Json { prettyPrint = true; encodeDefaults = true; explicitNulls = true }

fun diagnosticReportJson(report: DiagnosticReport): String = reportJson.encodeToString(DiagnosticReport.serializer(), report)

/** Speed record as it appears in the report (also used by the speed-test share text). */
fun reportSpeed(record: SpeedRecord): ReportSpeed = ReportSpeed(
    time = isoUtc(record.timestampMs),
    engine = engineName(record.engine),
    server = clean(record.serverName, TEXT_MAX) ?: "?",
    networkType = netKindName(record.measuredKind),
    downloadMbps = round(record.downloadMbps, 1),
    uploadMbps = round(record.uploadMbps, 1),
    latencyMs = round(record.idleLatencyMs, 1),
    jitterMs = round(record.idleJitterMs, 1),
    retransmits = record.retransmits?.takeIf { it >= 0 },
    retransPercent = round(record.retransPercent, 2),
    partial = record.partial,
)

private fun latency(input: DiagnosticLatencyInput): ReportLatency? {
    if (input.samples.isEmpty()) return null
    val stats = pingStatistics(input.samples.map { v -> v?.takeIf { it.isFinite() && it >= 0.0 } })
    return ReportLatency(
        target = numeric(input.target),
        sent = stats.sent,
        received = stats.received,
        lossPercent = round(stats.lossPercent, 1),
        minMs = round(stats.minimum, 1),
        avgMs = round(stats.average, 1),
        maxMs = round(stats.maximum, 1),
        jitterMs = round(stats.jitter, 1),
    )
}

internal fun netKindName(kind: NetKind): String = when (kind) {
    NetKind.WIFI -> "wifi"
    NetKind.CELLULAR -> "cellular"
    NetKind.ETHERNET -> "ethernet"
    NetKind.VPN -> "vpn"
    NetKind.OTHER -> "other"
}

internal fun engineName(engine: SpeedEngine): String = when (engine) {
    SpeedEngine.LIBRESPEED -> "librespeed"
    SpeedEngine.NDT7 -> "ndt7"
    SpeedEngine.IPERF3 -> "iperf3"
}

private fun bandName(band: WifiBand): String? = when (band) {
    WifiBand.GHZ_2_4 -> "2.4"
    WifiBand.GHZ_5 -> "5"
    WifiBand.GHZ_6 -> "6"
    WifiBand.UNKNOWN -> null
}

/**
 * Revize kolo 1 (P1): an address of the phone's own link that is publicly routable (global IPv6,
 * a public IPv4 on the interface, a public gateway) identifies the line just like the public IP,
 * so it needs the same consent ([DiagnosticReportOptions.includePublicIp]). Local scopes
 * (RFC 1918, CGNAT, link-local, loopback, ULA) stay; DNS resolvers are not the user's address.
 */
internal fun consented(address: String?, options: DiagnosticReportOptions): String? =
    address?.takeIf { options.includePublicIp || isPrivateOrLocalTarget(it) }

private fun DiagnosticReportInput.activePrivateDnsHost(): String? =
    if (privateDns) privateDnsHost?.let { clean(it, 253) } else null

/** iperf3 history stores host:port or [IPv6]:port. Only a verified local literal can pass without consent. */
private fun SpeedRecord.serverNeedsConsent(): Boolean {
    if (engine != SpeedEngine.IPERF3 || serverName == "?") return false
    val host = serverName.substringBeforeLast(':', "")
    val port = serverName.substringAfterLast(':')
    if (port.isEmpty() || port.any { it !in '0'..'9' } || port.toIntOrNull() !in 1..65535) return true
    val literal = lanNumericAddress(host) ?: return true
    return !isPrivateOrLocalTarget(literal.text)
}

/** The switch stays available when local measurements contain identifiers, even with online lookups off. */
fun hasConsentableAddresses(input: DiagnosticReportInput): Boolean {
    val publicIp = input.publicIp?.let { numeric(it.ipv4) != null || numeric(it.ipv6) != null || it.asn != null || !it.provider.isNullOrBlank() } == true
    val own = listOf(input.ipv4, input.ipv6, input.gateway, input.dhcpServer, input.gatewayLatency?.target)
        .mapNotNull(::numeric).any { it != "0.0.0.0" && !isPrivateOrLocalTarget(it) }
    return publicIp || own || input.activePrivateDnsHost() != null || input.lastIperf3?.serverNeedsConsent() == true
}

/** Numeric IPv4 / canonical IPv6 (zone dropped); anything else (a name, garbage) is omitted. */
internal fun numeric(value: String?): String? = when (val parsed = value?.let { lanNumericAddress(it.substringBefore('%')) }) {
    is LanNumericAddress.V4 -> parsed.text
    is LanNumericAddress.V6 -> parsed.address.canonical
    null -> null
}

internal fun clean(value: String, max: Int): String? = sanitizeLanText(value.trim(), max).trim().ifEmpty { null }

internal fun round(value: Double?, decimals: Int): Double? {
    if (value == null || !value.isFinite()) return null
    var factor = 1.0
    repeat(decimals) { factor *= 10.0 }
    return kotlin.math.round(value * factor) / factor
}
