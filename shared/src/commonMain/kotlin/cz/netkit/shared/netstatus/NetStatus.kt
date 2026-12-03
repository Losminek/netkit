package cz.netkit.shared.netstatus

import cz.netkit.shared.cellular.CellRat
import cz.netkit.shared.publicip.IpFamily
import cz.netkit.shared.publicip.classifyPublicAddress
import cz.netkit.shared.wifi.validRssiDbm
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * Network status widget snapshot (zadání 37). The widget shows only what the app measured in the
 * foreground (Přehled, speed test, Wi-Fi analyzer) plus what a tap on its refresh icon reads without
 * location and without network traffic. Every part keeps its own wall-clock time, so the widget can
 * show an honest age per part. SSID and public IP are opt-in (default off) and removed again when the
 * option or the permission behind them goes away.
 */

const val NET_STATUS_SCHEMA = 1
/** The file is tiny; anything bigger is not ours. */
const val NET_STATUS_MAX_BYTES = 16 * 1024
/** Throttling of foreground measurements: at most one snapshot write per this interval. */
const val NET_STATUS_WRITE_INTERVAL_MS = 30_000L
/** Older than this (newest part), the widget switches to the grey "open NetKit" state. */
const val NET_STATUS_STALE_AFTER_MS = 24L * 60 * 60 * 1000
/** A timestamp more than this in the future (clock moved back) has no trustworthy age: treated as stale. */
const val NET_STATUS_FUTURE_TOLERANCE_MS = 5L * 60 * 1000
/** A part measured further apart from the signal than this shows its own time on the widget. */
const val NET_STATUS_SAME_MEASUREMENT_MS = 60_000L
/** Longest SSID kept (an SSID has at most 32 bytes; UTF-8 text is at most that many characters). */
const val NET_STATUS_SSID_MAX = 32
private const val PUBLIC_IP_MAX = 45
/** Longest provider (AS name) and operator name kept for the widget; longer values are shortened by the caller. */
const val NET_STATUS_PROVIDER_MAX = 64
const val NET_STATUS_OPERATOR_MAX = 40

/** Where the radio values of [NetStatusRadio] come from. */
@Serializable
enum class NetStatusRadioSource {
    /** Přehled (live telemetry) or the Wi-Fi context of a finished speed test. */
    FOREGROUND,
    /** The widget's refresh icon: RSSI, frequency and link rate without location. */
    WIDGET_REFRESH,
}

/**
 * Connected Wi-Fi link at [atMs] (wall clock). [wifi] = false: no Wi-Fi network at that time (all values null).
 * Channel and band are derived from [frequencyMhz] (primary 20 MHz channel).
 */
@Serializable
data class NetStatusRadio(
    val atMs: Long,
    val wifi: Boolean,
    val frequencyMhz: Int? = null,
    val rssiDbm: Int? = null,
    val rxLinkMbps: Int? = null,
    val txLinkMbps: Int? = null,
    val source: NetStatusRadioSource = NetStatusRadioSource.FOREGROUND,
)

/** Channel width of the connected AP from a foreground Wi-Fi scan; shown only while the primary frequency matches. */
@Serializable
data class NetStatusWidth(val atMs: Long, val frequencyMhz: Int, val widthMhz: Int)

/** ICMP RTT to the Wi-Fi default gateway from Přehled. */
@Serializable
data class NetStatusGateway(val atMs: Long, val latencyMs: Double)

/** The last finished speed test (start time, results, unloaded latency). */
@Serializable
data class NetStatusSpeed(val atMs: Long, val downloadMbps: Double? = null, val uploadMbps: Double? = null, val pingMs: Double? = null)

/**
 * A text value with its measurement time (SSID, public IP). [detail] is the provider (AS name) of a public IP
 * (zadání 55); an SSID never has one.
 */
@Serializable
data class NetStatusLabel(val atMs: Long, val value: String, val detail: String? = null)

/**
 * Mobile data of the data SIM from Přehled (zadání 55, D33 §5): shown by the widget when there is no Wi-Fi.
 * [rat] is a [CellRat] name; [dbm] the primary value (RSRP for LTE/NR, RSSI/RSCP for 2G/3G).
 */
@Serializable
data class NetStatusCell(val atMs: Long, val operator: String? = null, val rat: String = "UNKNOWN", val dbm: Int? = null,
                         val rsrqDb: Int? = null, val sinrDb: Int? = null)

/** Widget options (configuration activity); both default off. They apply to every status widget. */
@Serializable
data class NetStatusSettings(val showSsid: Boolean = false, val showPublicIp: Boolean = false)

/** The whole file: options + snapshot parts. */
@Serializable
data class NetStatusData(
    val schema: Int = NET_STATUS_SCHEMA,
    val settings: NetStatusSettings = NetStatusSettings(),
    val radio: NetStatusRadio? = null,
    val width: NetStatusWidth? = null,
    val gateway: NetStatusGateway? = null,
    val speed: NetStatusSpeed? = null,
    val ssid: NetStatusLabel? = null,
    val publicIp: NetStatusLabel? = null,
    /** Zadání 55: mobile data of the data SIM (Přehled); optional, older files have none. */
    val cell: NetStatusCell? = null,
)

/**
 * What may be kept right now: SSID only with location permission (the only way the app could read it),
 * public IP only while its lookup is enabled in Přehled.
 */
data class NetStatusPrivacy(val locationGranted: Boolean, val publicIpLookupEnabled: Boolean)

/** Drops SSID and public IP whenever their option or the permission/setting behind them is off. */
fun NetStatusData.sanitized(privacy: NetStatusPrivacy): NetStatusData = copy(
    ssid = ssid.takeIf { settings.showSsid && privacy.locationGranted },
    publicIp = publicIp.takeIf { settings.showPublicIp && privacy.publicIpLookupEnabled },
)

/** The SSID state of one foreground reading: [value] null = none readable (redacted, no Wi-Fi). */
data class NetStatusSsidReport(val atMs: Long, val value: String?)

/**
 * New foreground or refresh values. Only non-null parts change the snapshot, and a part replaces the
 * stored one only when it is not older (a delayed foreground write never overwrites a newer refresh).
 * Pending patches are merged by offer order inside [NetStatusRecorder], not by wall time.
 */
data class NetStatusPatch(
    val radio: NetStatusRadio? = null,
    val width: NetStatusWidth? = null,
    val gateway: NetStatusGateway? = null,
    val speed: NetStatusSpeed? = null,
    val ssid: NetStatusSsidReport? = null,
    val publicIp: NetStatusLabel? = null,
    val cell: NetStatusCell? = null,
)

private inline fun <T : Any> newest(old: T?, new: T?, at: (T) -> Long): T? = when {
    new == null -> old
    old == null -> new
    at(new) >= at(old) -> new
    else -> old
}

/**
 * Applies [patch] (invalid values dropped) at wall time [nowMs] and then the privacy rules.
 *
 * Revize kolo 1: a time later than [nowMs] + [NET_STATUS_FUTURE_TOLERANCE_MS] has no trustworthy order or age
 * (the clock was moved backwards since). Such a stored part is dropped, so a new measurement replaces it
 * instead of losing the time comparison forever; such a patch part is not stored.
 */
fun NetStatusData.applied(patch: NetStatusPatch, privacy: NetStatusPrivacy, nowMs: Long): NetStatusData {
    val limit = nowMs + NET_STATUS_FUTURE_TOLERANCE_MS
    fun <T : Any> trusted(value: T?, at: (T) -> Long): T? = value?.takeIf { at(it) <= limit }
    val storedSsid = trusted(ssid) { it.atMs }
    val reportedSsid = trusted(patch.ssid) { it.atMs }
    val ssidNext = when {
        reportedSsid == null -> storedSsid
        storedSsid != null && reportedSsid.atMs < storedSsid.atMs -> storedSsid
        else -> reportedSsid.value?.let { NetStatusLabel(reportedSsid.atMs, it) }?.takeIf(::validSsid)
    }
    return copy(
        radio = newest(trusted(radio) { it.atMs }, trusted(patch.radio?.takeIf(::validRadio)) { it.atMs }) { it.atMs },
        width = newest(trusted(width) { it.atMs }, trusted(patch.width?.takeIf(::validWidth)) { it.atMs }) { it.atMs },
        gateway = newest(trusted(gateway) { it.atMs }, trusted(patch.gateway?.takeIf(::validGateway)) { it.atMs }) { it.atMs },
        speed = newest(trusted(speed) { it.atMs }, trusted(patch.speed?.takeIf(::validSpeed)) { it.atMs }) { it.atMs },
        ssid = ssidNext,
        publicIp = newest(trusted(publicIp) { it.atMs }, trusted(patch.publicIp?.takeIf(::validPublicIp)) { it.atMs }) { it.atMs },
        cell = newest(trusted(cell) { it.atMs }, trusted(patch.cell?.takeIf(::validCell)) { it.atMs }) { it.atMs },
    ).sanitized(privacy)
}

/** Radio values as the platform reports them, normalised (unknown = null). */
fun netStatusRadio(atMs: Long, frequencyMhz: Int?, rssiDbm: Int?, rxLinkMbps: Int?, txLinkMbps: Int?,
                   source: NetStatusRadioSource): NetStatusRadio = NetStatusRadio(
    atMs = atMs, wifi = true,
    frequencyMhz = frequencyMhz?.takeIf { it in 1..100_000 },
    rssiDbm = validRssiDbm(rssiDbm),
    rxLinkMbps = rxLinkMbps?.takeIf { it in 1..100_000 },
    txLinkMbps = txLinkMbps?.takeIf { it in 1..100_000 },
    source = source,
)

private fun okTime(atMs: Long) = atMs > 0
private fun okRate(value: Double?) = value == null || (value.isFinite() && value in 0.0..1_000_000.0)
private fun okMs(value: Double?) = value == null || (value.isFinite() && value in 0.0..600_000.0)

internal fun validRadio(r: NetStatusRadio): Boolean = okTime(r.atMs) &&
    (r.frequencyMhz == null || r.frequencyMhz in 1..100_000) && (r.rssiDbm == null || validRssiDbm(r.rssiDbm) != null) &&
    (r.rxLinkMbps == null || r.rxLinkMbps in 1..100_000) && (r.txLinkMbps == null || r.txLinkMbps in 1..100_000) &&
    (r.wifi || listOf(r.frequencyMhz, r.rssiDbm, r.rxLinkMbps, r.txLinkMbps).all { it == null })
internal fun validWidth(w: NetStatusWidth) = okTime(w.atMs) && w.frequencyMhz in 1..100_000 && w.widthMhz in setOf(20, 40, 80, 160, 320)
internal fun validGateway(g: NetStatusGateway) = okTime(g.atMs) && g.latencyMs.isFinite() && g.latencyMs in 0.0..600_000.0
internal fun validSpeed(s: NetStatusSpeed) = okTime(s.atMs) && okRate(s.downloadMbps) && okRate(s.uploadMbps) && okMs(s.pingMs) &&
    (s.downloadMbps != null || s.uploadMbps != null)
internal fun validSsid(l: NetStatusLabel) = okTime(l.atMs) && l.value.isNotBlank() && l.value.length <= NET_STATUS_SSID_MAX &&
    l.value.none { it.isISOControl() } && l.detail == null
private fun okText(value: String?, max: Int) = value == null || (value.isNotBlank() && value.length <= max && value.none { it.isISOControl() })
/**
 * The public IP part as every writer stores it (Přehled, refresh activity, configuration save): the provider
 * trimmed and cut to [NET_STATUS_PROVIDER_MAX], blank = none. The lookup's provider may be longer (up to 80), and
 * [validPublicIp] would otherwise drop the whole part, address included.
 */
fun netStatusPublicIp(atMs: Long, address: String, provider: String?): NetStatusLabel =
    NetStatusLabel(atMs, address, provider?.trim()?.take(NET_STATUS_PROVIDER_MAX)?.trim()?.takeIf { it.isNotEmpty() })

/** A public address as the lookup classified it (numeric, global); never a host name. Provider: a short AS name. */
internal fun validPublicIp(l: NetStatusLabel) = okTime(l.atMs) && l.value.length <= PUBLIC_IP_MAX &&
    IpFamily.entries.any { classifyPublicAddress(l.value, it).address != null } && okText(l.detail, NET_STATUS_PROVIDER_MAX)
internal fun validCell(c: NetStatusCell) = okTime(c.atMs) && okText(c.operator, NET_STATUS_OPERATOR_MAX) &&
    CellRat.entries.any { it.name == c.rat } && (c.dbm == null || c.dbm in -160..-20) &&
    (c.rsrqDb == null || c.rsrqDb in -45..20) && (c.sinrDb == null || c.sinrDb in -30..50)

class NetStatusCorrupt(message: String) : Exception(message)

/** Strict JSON codec of the snapshot file (`noBackupFilesDir`, never in a backup). */
object NetStatusCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** Invalid parts are dropped before writing; the result always decodes again. */
    fun encode(data: NetStatusData): String {
        val clean = data.copy(
            schema = NET_STATUS_SCHEMA,
            radio = data.radio?.takeIf(::validRadio), width = data.width?.takeIf(::validWidth),
            gateway = data.gateway?.takeIf(::validGateway), speed = data.speed?.takeIf(::validSpeed),
            ssid = data.ssid?.takeIf(::validSsid), publicIp = data.publicIp?.takeIf(::validPublicIp),
            cell = data.cell?.takeIf(::validCell),
        )
        val text = json.encodeToString(NetStatusData.serializer(), clean)
        require(text.length <= NET_STATUS_MAX_BYTES) { "net status too large" }
        return text
    }

    /** Unknown schema, oversize, malformed JSON or an invalid part = [NetStatusCorrupt]. */
    fun decode(text: String): NetStatusData {
        if (text.length > NET_STATUS_MAX_BYTES) throw NetStatusCorrupt("size")
        try {
            val schema = json.parseToJsonElement(text).jsonObject["schema"]?.jsonPrimitive?.intOrNull
            if (schema != NET_STATUS_SCHEMA) throw NetStatusCorrupt("schema")
            val data = json.decodeFromString(NetStatusData.serializer(), text)
            val valid = data.radio?.let(::validRadio) != false && data.width?.let(::validWidth) != false &&
                data.gateway?.let(::validGateway) != false && data.speed?.let(::validSpeed) != false &&
                data.ssid?.let(::validSsid) != false && data.publicIp?.let(::validPublicIp) != false &&
                data.cell?.let(::validCell) != false
            if (!valid) throw NetStatusCorrupt("values")
            return data
        } catch (_: SerializationException) {
            throw NetStatusCorrupt("json")
        } catch (_: IllegalArgumentException) {
            throw NetStatusCorrupt("json")
        }
    }
}
