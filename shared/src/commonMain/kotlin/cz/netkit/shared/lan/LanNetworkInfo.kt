package cz.netkit.shared.lan

/*
 * "Info o síti" (zadání 39 §2.2): what the system already knows about the Wi-Fi link, shown as
 * rows. Pure data from LinkProperties; reading it sends no packet.
 */

/**
 * Raw link facts. [dhcpServer] is null both when Android does not expose it ([dhcpServerSupported]
 * false, API < 30) and when the lease has none (static address). [mtu] 0 means "not set by the
 * network" (LinkProperties.getMtu). [ipv6] holds `address/prefixLength` strings as reported.
 */
data class LanNetworkInfo(
    val interfaceName: String?,
    val ipv4: String?,
    val ipv4Prefix: Int?,
    val gateways: List<String>,
    val dnsServers: List<String>,
    val searchDomains: String?,
    val dhcpServerSupported: Boolean,
    val dhcpServer: String?,
    val mtu: Int,
    val ipv6: List<String>,
)

enum class LanNetworkInfoField { INTERFACE, IPV4, GATEWAY, DNS, DOMAINS, DHCP, MTU, IPV6_GLOBAL, IPV6_ULA, IPV6_LINK_LOCAL }

/** How a row is filled; the UI turns the non-value states into localized text. */
enum class LanNetworkInfoValue { VALUES, NONE, UNKNOWN, UNAVAILABLE }

/** One row; [values] are already sanitized, deduplicated, bounded and in monospace-ready form. */
data class LanNetworkInfoRow(val field: LanNetworkInfoField, val state: LanNetworkInfoValue, val values: List<String> = emptyList())

/** At most this many values per row; a hostile DHCP/RA server cannot flood the card. */
const val LAN_NETWORK_INFO_MAX_VALUES = 8

/**
 * Rows in a fixed order. IPv6 addresses are grouped by scope (global, ULA, link-local) and shown
 * in canonical form with the prefix; an unparsable entry is dropped, never shown raw. IPv6 rows
 * without an address are omitted, the other rows always appear (NONE / UNKNOWN / UNAVAILABLE).
 */
fun lanNetworkInfoRows(info: LanNetworkInfo): List<LanNetworkInfoRow> {
    fun row(field: LanNetworkInfoField, values: List<String>, empty: LanNetworkInfoValue = LanNetworkInfoValue.NONE): LanNetworkInfoRow {
        val clean = values.map { sanitizeLanText(it.trim(), 128) }.filter(String::isNotEmpty).distinct().take(LAN_NETWORK_INFO_MAX_VALUES)
        return if (clean.isEmpty()) LanNetworkInfoRow(field, empty) else LanNetworkInfoRow(field, LanNetworkInfoValue.VALUES, clean)
    }
    val ipv4 = info.ipv4?.takeIf { ipv4Number(it) != null }?.let { address -> address + (info.ipv4Prefix?.takeIf { it in 0..32 }?.let { "/$it" } ?: "") }
    val v6 = info.ipv6.mapNotNull(::ipv6WithPrefix)
    fun scoped(vararg scopes: Ipv6Scope) = v6.filter { it.first.scope in scopes }.map { (address, length) -> "${address.canonical}/$length" }
    val domains = info.searchDomains.orEmpty().split(' ', ',', '\t', '\n').filter(String::isNotEmpty)
    return buildList {
        add(row(LanNetworkInfoField.INTERFACE, listOfNotNull(info.interfaceName), LanNetworkInfoValue.UNKNOWN))
        add(row(LanNetworkInfoField.IPV4, listOfNotNull(ipv4)))
        add(row(LanNetworkInfoField.GATEWAY, info.gateways.mapNotNull(::numericText)))
        add(row(LanNetworkInfoField.DNS, info.dnsServers.mapNotNull(::numericText)))
        add(row(LanNetworkInfoField.DOMAINS, domains.filter { safePtrName(it) != null }))
        add(if (!info.dhcpServerSupported) LanNetworkInfoRow(LanNetworkInfoField.DHCP, LanNetworkInfoValue.UNAVAILABLE)
            else row(LanNetworkInfoField.DHCP, listOfNotNull(info.dhcpServer?.takeIf { ipv4Number(it) != null && it != "0.0.0.0" })))
        add(if (info.mtu > 0) LanNetworkInfoRow(LanNetworkInfoField.MTU, LanNetworkInfoValue.VALUES, listOf(info.mtu.toString()))
            else LanNetworkInfoRow(LanNetworkInfoField.MTU, LanNetworkInfoValue.UNKNOWN))
        listOf(LanNetworkInfoField.IPV6_GLOBAL to scoped(Ipv6Scope.GLOBAL, Ipv6Scope.DOCUMENTATION),
            LanNetworkInfoField.IPV6_ULA to scoped(Ipv6Scope.UNIQUE_LOCAL),
            LanNetworkInfoField.IPV6_LINK_LOCAL to scoped(Ipv6Scope.LINK_LOCAL))
            .filter { it.second.isNotEmpty() }.forEach { (field, values) -> add(row(field, values)) }
    }
}

/** Numeric IPv4/IPv6 in display form (IPv6 canonical, zone dropped); null for anything else. */
private fun numericText(value: String): String? = when (val numeric = lanNumericAddress(value.substringBefore('%'))) {
    is LanNumericAddress.V4 -> numeric.text
    is LanNumericAddress.V6 -> numeric.address.canonical
    null -> null
}

private fun ipv6WithPrefix(value: String): Pair<Ipv6Address, Int>? {
    val parts = value.trim().split('/')
    if (parts.size != 2 || parts[1].length !in 1..3 || parts[1].any { it !in '0'..'9' }) return null
    val length = parts[1].toInt().takeIf { it in 0..128 } ?: return null
    val address = Ipv6Address.parse(parts[0].substringBefore('%')) ?: return null
    return address to length
}
