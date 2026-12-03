package cz.netkit.shared.widget

import cz.netkit.shared.net.NetKind
import cz.netkit.shared.publicip.IpFamily
import cz.netkit.shared.publicip.classifyPublicAddress
import kotlinx.serialization.SerializationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/*
 * "Veřejná IP" widget (zadání 55, řez S3, D33 §5–7). Shows the public IPv4/IPv6 and the provider (AS) the app
 * looked up — in Přehled, or after a tap on the widget, and only while "look up the public IP" is on in the app
 * (tok D15). Nothing is looked up in the background. On the lock screen nothing of it is shown.
 */

const val PUBLIC_IP_WIDGET_SCHEMA = 1
const val PUBLIC_IP_WIDGET_MAX_BYTES = 4 * 1024
/** Same limit as the Stav sítě snapshot (NET_STATUS_PROVIDER_MAX): `shortProviderName` may return more (review of S1). */
const val PUBLIC_IP_WIDGET_PROVIDER_MAX = 64
const val PUBLIC_IP_WIDGET_STALE_AFTER_MS = 24L * 60 * 60 * 1000
private const val FUTURE_TOLERANCE_MS = 5L * 60 * 1000

/**
 * [atMs] = when the shown addresses were looked up; [failedAtMs] = the last tap whose lookup failed (the older
 * addresses stay with their own [atMs]). [network] = [NetKind] name of the network the lookup ran on.
 */
@Serializable
data class PublicIpWidgetData(
    val schema: Int = PUBLIC_IP_WIDGET_SCHEMA,
    val atMs: Long? = null,
    val v4: String? = null,
    val v6: String? = null,
    val asn: Long? = null,
    val provider: String? = null,
    val network: String? = null,
    val failedAtMs: Long? = null,
)

/** A successful lookup; the provider is normalised and shortened like `NetStatusService.offerPublicIp`. */
fun publicIpWidgetData(atMs: Long, v4: String?, v6: String?, asn: Long?, provider: String?, network: NetKind?): PublicIpWidgetData =
    PublicIpWidgetData(
        atMs = atMs,
        v4 = v4?.takeIf { classifyPublicAddress(it, IpFamily.V4).address != null },
        v6 = v6?.takeIf { classifyPublicAddress(it, IpFamily.V6).address != null },
        asn = asn?.takeIf { it in 1..0xffffffffL },
        provider = provider?.trim()?.take(PUBLIC_IP_WIDGET_PROVIDER_MAX)?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) },
        network = network?.name,
    )

/** A stored time later than now plus this (the clock was set back) no longer orders anything. */
const val PUBLIC_IP_WIDGET_FUTURE_TOLERANCE_MS = 60_000L

/**
 * A lookup result [next] against the stored snapshot, under the file lock (review of S3): a result older than the
 * stored addresses (Přehled handing over its 10 min cache after a newer widget refresh) never replaces them, and a
 * failed refresh later than [next] stays recorded. A newer result replaces the addresses and clears older failures.
 *
 * Wall-clock times only order results while they are plausible: a stored time more than
 * [PUBLIC_IP_WIDGET_FUTURE_TOLERANCE_MS] after [nowMs] (the clock moved back: manual change, NTP) is ignored, so a
 * new result is not refused until the clock catches up — the snapshot survives restarts. [fresh] = the widget's own
 * tap (`refreshNow`), new by definition: always taken, and no earlier failure stays.
 */
fun mergePublicIpWidget(previous: PublicIpWidgetData?, next: PublicIpWidgetData, nowMs: Long, fresh: Boolean = false): PublicIpWidgetData {
    val at = next.atMs ?: return previous ?: next
    if (previous == null || fresh) return next
    val limit = nowMs + PUBLIC_IP_WIDGET_FUTURE_TOLERANCE_MS
    val storedAt = previous.atMs?.takeIf { it <= limit }
    if (storedAt != null && storedAt > at) return previous
    return next.copy(failedAtMs = previous.failedAtMs?.takeIf { it in (at + 1)..limit })
}

/** A failed tap keeps the previous addresses (with their own time) and remembers the failure. */
fun publicIpWidgetFailed(previous: PublicIpWidgetData?, atMs: Long): PublicIpWidgetData =
    (previous ?: PublicIpWidgetData()).copy(failedAtMs = atMs)

fun validPublicIpWidget(d: PublicIpWidgetData): Boolean = d.schema == PUBLIC_IP_WIDGET_SCHEMA &&
    (d.v4 != null || d.v6 != null || d.failedAtMs != null) &&
    ((d.v4 == null && d.v6 == null) || (d.atMs != null && d.atMs > 0)) &&
    (d.failedAtMs == null || d.failedAtMs > 0) &&
    (d.v4 == null || classifyPublicAddress(d.v4, IpFamily.V4).address != null) &&
    (d.v6 == null || classifyPublicAddress(d.v6, IpFamily.V6).address != null) &&
    (d.asn == null || d.asn in 1..0xffffffffL) &&
    (d.provider == null || (d.provider.isNotBlank() && d.provider.length <= PUBLIC_IP_WIDGET_PROVIDER_MAX && d.provider.none(Char::isISOControl))) &&
    (d.network == null || NetKind.entries.any { it.name == d.network })

object PublicIpWidgetCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(data: PublicIpWidgetData): String {
        require(validPublicIpWidget(data)) { "invalid public IP widget data" }
        return json.encodeToString(PublicIpWidgetData.serializer(), data).also { require(it.length <= PUBLIC_IP_WIDGET_MAX_BYTES) }
    }

    fun decode(text: String): PublicIpWidgetData? {
        if (text.length > PUBLIC_IP_WIDGET_MAX_BYTES) return null
        return try {
            if (json.parseToJsonElement(text).jsonObject["schema"]?.jsonPrimitive?.intOrNull != PUBLIC_IP_WIDGET_SCHEMA) return null
            json.decodeFromString(PublicIpWidgetData.serializer(), text).takeIf(::validPublicIpWidget)
        } catch (_: SerializationException) { null } catch (_: IllegalArgumentException) { null }
    }
}

/** The address the copy action puts on the clipboard: IPv4, else IPv6. */
fun publicIpCopyText(data: PublicIpWidgetData?): String? = data?.v4 ?: data?.v6

/** An IPv6 shortened for a narrow layout: the start of the address and "…" (the full one is in TalkBack and on copy). */
fun shortenIpv6(address: String, maxChars: Int): String =
    if (address.length <= maxChars || maxChars < 2) address else address.take(maxChars - 1).trimEnd(':') + "…"

// --- View ---------------------------------------------------------------------------------------

enum class PublicIpWidgetState {
    /** The lookup is off in the app: "Zjišťování vypnuto" + how to switch it on. */
    LOOKUP_OFF,
    /** Lock screen host (keyguard): nothing sensitive. */
    LOCKSCREEN,
    /** Never looked up: "tap to look up". */
    NO_DATA,
    /** Only a failed attempt, no address. */
    FAILED,
    READY,
}

/** Secondary rows under the main address, in priority order. */
enum class PublicIpRow { PROVIDER, IPV6, NETWORK }

data class PublicIpWidgetView(
    val state: PublicIpWidgetState,
    val size: WidgetSizeClass,
    /** IPv4, else IPv6. */
    val primary: String? = null,
    val primaryFamily: IpFamily? = null,
    /** IPv6 next to an IPv4 primary. */
    val v6: String? = null,
    val asn: Long? = null,
    val provider: String? = null,
    val network: NetKind? = null,
    val atMs: Long? = null,
    val stale: Boolean = false,
    /** A failed tap newer than the shown addresses. */
    val failedAtMs: Long? = null,
    val rows: List<PublicIpRow> = emptyList(),
)

/** Rows a layout has room for: 2×1 none, 4×1 and 2×2 one, 4×2 two, 4×3 three. */
fun publicIpWidgetRowSlots(size: WidgetSizeClass): Int = when (size) {
    WidgetSizeClass.SMALL -> 0
    WidgetSizeClass.WIDE, WidgetSizeClass.SQUARE -> 1
    WidgetSizeClass.LARGE -> 2
    WidgetSizeClass.TALL -> 3
}

fun publicIpWidgetView(data: PublicIpWidgetData?, lookupEnabled: Boolean, nowMs: Long, size: WidgetSizeClass, lockscreen: Boolean): PublicIpWidgetView {
    if (!lookupEnabled) return PublicIpWidgetView(PublicIpWidgetState.LOOKUP_OFF, size)
    if (lockscreen) return PublicIpWidgetView(PublicIpWidgetState.LOCKSCREEN, size)
    if (data == null) return PublicIpWidgetView(PublicIpWidgetState.NO_DATA, size)
    val primary = data.v4 ?: data.v6
    val at = data.atMs
    if (primary == null || at == null) {
        return if (data.failedAtMs != null) PublicIpWidgetView(PublicIpWidgetState.FAILED, size, failedAtMs = data.failedAtMs)
        else PublicIpWidgetView(PublicIpWidgetState.NO_DATA, size)
    }
    val v6 = data.v6.takeIf { data.v4 != null }
    val network = data.network?.let { name -> NetKind.entries.firstOrNull { it.name == name } }
    val available = buildList {
        if (data.provider != null || data.asn != null) add(PublicIpRow.PROVIDER)
        if (v6 != null) add(PublicIpRow.IPV6)
        if (network != null) add(PublicIpRow.NETWORK)
    }
    return PublicIpWidgetView(
        state = PublicIpWidgetState.READY, size = size, primary = primary,
        primaryFamily = if (data.v4 != null) IpFamily.V4 else IpFamily.V6, v6 = v6, asn = data.asn, provider = data.provider,
        network = network, atMs = at,
        stale = at > nowMs + FUTURE_TOLERANCE_MS || nowMs - at > PUBLIC_IP_WIDGET_STALE_AFTER_MS,
        failedAtMs = data.failedAtMs?.takeIf { it > at },
        rows = available.take(publicIpWidgetRowSlots(size)),
    )
}
