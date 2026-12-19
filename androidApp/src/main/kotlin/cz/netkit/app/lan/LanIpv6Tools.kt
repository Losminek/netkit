package cz.netkit.app.lan

import android.net.LinkProperties
import android.system.Os
import cz.netkit.app.R
import cz.netkit.shared.lan.Ipv6Prefix
import cz.netkit.shared.lan.Ipv6Scope
import cz.netkit.shared.lan.LanNumericAddress
import cz.netkit.shared.lan.TargetConfirmationReason
import cz.netkit.shared.lan.ipv4Number
import cz.netkit.shared.lan.ipv6TargetConfirmationReasons
import cz.netkit.shared.lan.lanNumericAddress
import cz.netkit.shared.lan.targetConfirmationReasons
import cz.netkit.shared.lan.Ipv4Subnet
import java.io.IOException
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/*
 * IPv6 for single-target LAN tools (zadání 39 §2.3): ping, TCP port check and DNS AAAA. Kept
 * apart from LanViewModel so the tool state machine changes only where an address is parsed.
 * No IPv6 subnet discovery exists anywhere.
 */

/** A typed `%zone` that does not name the interface of the selected route. */
internal class Ipv6ZoneMismatchException : IOException("ZONE_MISMATCH")

/**
 * Numeric literal → [InetAddress] without DNS. A link-local IPv6 address gets the scope of
 * [interfaceName] (Android binds sockets by network mark, not by device, so the kernel needs the
 * scope); a typed zone must be that interface.
 */
internal fun toolInetAddress(address: String, interfaceName: String?): InetAddress = when (val numeric = lanNumericAddress(address)) {
    is LanNumericAddress.V4 -> InetAddress.getByAddress(numeric.text.split('.').map { it.toInt().toByte() }.toByteArray())
    is LanNumericAddress.V6 -> {
        val v6 = numeric.address
        val index by lazy { interfaceName?.let { Os.if_nametoindex(it) } ?: 0 }
        if (!zoneMatches(v6.zone, interfaceName) { index }) throw Ipv6ZoneMismatchException()
        if (v6.scope == Ipv6Scope.LINK_LOCAL) {
            if (interfaceName == null || index <= 0) throw Ipv6ZoneMismatchException()
            Inet6Address.getByAddress(null, v6.bytes, index)
        } else InetAddress.getByAddress(v6.bytes)
    }
    null -> throw IllegalArgumentException("NUMERIC")
}

/**
 * A typed or stored zone names the route's interface: by name (`%wlan0`) or by its numeric index
 * (`%12`, how `Inet6Address.getHostAddress` prints a scope set by index, e.g. in our own results).
 */
internal fun zoneMatches(zone: String?, interfaceName: String?, index: () -> Int): Boolean = when {
    zone == null -> true
    interfaceName == null -> false
    zone == interfaceName -> true
    zone.all { it in '0'..'9' } -> zone.toIntOrNull()?.let { it > 0 && it == index() } == true
    else -> false
}

/** Per-type limit of the A/AAAA lookup, inside the 4 s limit of the whole resolution. */
internal const val LOOKUP_TYPE_TIMEOUT_MS = 3_000L

/**
 * A and AAAA concurrently, each bounded by [timeoutMs]: a resolver that drops AAAA (IPv4-only
 * network) cannot hold back the A answer. A timed-out or failed type counts as a failure for
 * [mergeLookups]; cancellation of the caller is never turned into a result.
 */
internal suspend fun lookupBoth(a: suspend () -> List<InetAddress>, aaaa: suspend () -> List<InetAddress>,
    timeoutMs: Long = LOOKUP_TYPE_TIMEOUT_MS): List<InetAddress> = coroutineScope {
    suspend fun bounded(query: suspend () -> List<InetAddress>): Result<List<InetAddress>> = try {
        withTimeoutOrNull(timeoutMs) { query() }?.let { Result.success(it) } ?: Result.failure(DnsFailure(R.string.lan_dns_timeout))
    } catch (error: CancellationException) { throw error
    } catch (error: Exception) { Result.failure(error) }
    val v4 = async { bounded(a) }
    val v6 = async { bounded(aaaa) }
    mergeLookups(v4.await(), v6.await())
}

/** On-link IPv6 prefixes of a link (global and ULA; link-local is on-link by definition). */
internal fun ipv6Prefixes(link: LinkProperties?): List<Ipv6Prefix> = link?.linkAddresses.orEmpty().mapNotNull { address ->
    (address.address as? Inet6Address)?.let { Ipv6Prefix.parse("${it.hostAddress.orEmpty().substringBefore('%')}/${address.prefixLength}") }
}

/** DNS answer → tool target: the first IPv4, else the first IPv6 (canonical, zone dropped). */
internal fun pickToolAddress(addresses: List<InetAddress>): String? =
    addresses.firstOrNull { it is Inet4Address }?.hostAddress
        ?: addresses.firstOrNull { it is Inet6Address }?.hostAddress?.substringBefore('%')
            ?.let { (lanNumericAddress(it) as? LanNumericAddress.V6)?.address?.canonical }

internal fun isIpv6Target(address: String): Boolean = lanNumericAddress(address) is LanNumericAddress.V6

/**
 * The same questions as before for IPv4 (own subnet, private range, port count); for IPv6 see
 * [ipv6TargetConfirmationReasons]. [wifiSubnet] / [wifiPrefixes] null = no Wi-Fi on this route.
 */
internal fun toolTargetReasons(address: String, wifiSubnet: Ipv4Subnet?, wifiPrefixes: List<Ipv6Prefix>?, portCount: Int): Set<TargetConfirmationReason> =
    when (val numeric = lanNumericAddress(address)) {
        is LanNumericAddress.V4 -> targetConfirmationReasons(Ipv4Subnet.parse("${numeric.text}/32")!!, wifiSubnet, portCount)
        is LanNumericAddress.V6 -> ipv6TargetConfirmationReasons(numeric.address, wifiPrefixes, portCount)
        null -> throw IllegalArgumentException("NUMERIC")
    }

/** Whether a numeric target lies on the Wi-Fi link: IPv4 subnet, IPv6 link-local or an on-link prefix. */
internal fun onWifiLink(address: String, wifiSubnet: Ipv4Subnet?, wifiPrefixes: () -> List<Ipv6Prefix>): Boolean =
    when (val numeric = lanNumericAddress(address)) {
        is LanNumericAddress.V4 -> wifiSubnet?.contains(numeric.text) == true
        is LanNumericAddress.V6 -> numeric.address.scope == Ipv6Scope.LINK_LOCAL || wifiPrefixes().any { it.contains(numeric.address) }
        null -> false
    }

/** Largest ICMPv6 echo payload of the ping tool: 1500 B MTU − 40 B IPv6 header − 8 B ICMPv6 header. */
internal const val IPV6_PING_PAYLOAD_MAX = 1452

/**
 * Tools that stay IPv4-only, and an IPv6 ping payload above [IPV6_PING_PAYLOAD_MAX] (revize 69 V6: the backend
 * used to shrink it silently, so a 1472 B "success" was a 1452 B packet); null when [tool] works with [address].
 */
internal fun ipv6Refusal(tool: LanTool, address: String, mtuSweep: Boolean, pingPayload: Int? = null): Int? = when {
    !isIpv6Target(address) || ipv4Number(address) != null -> null
    tool == LanTool.TRACE -> R.string.lan39_ipv6_trace_unsupported
    tool == LanTool.PING && mtuSweep -> R.string.lan39_ipv6_mtu_unsupported
    tool == LanTool.PING && pingPayload != null && pingPayload > IPV6_PING_PAYLOAD_MAX -> R.string.lan69_ipv6_payload_too_large
    else -> null
}
