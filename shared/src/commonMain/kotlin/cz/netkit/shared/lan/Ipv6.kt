package cz.netkit.shared.lan

import cz.netkit.shared.net.ipv6Bytes

/*
 * IPv6 literals for the LAN tools (zadání 39 §2.3): parsing, classification and prefix checks in
 * pure Kotlin, never DNS and never java.net. The strict parser itself is shared with
 * cz.netkit.shared.net (RFC 4291 text forms, brackets, zone, embedded IPv4).
 */

/** Scope of an IPv6 address as the tools treat it; the order is not meaningful. */
enum class Ipv6Scope {
    /** `::` */
    UNSPECIFIED,
    /** `::1` */
    LOOPBACK,
    /** `::ffff:a.b.c.d`; the tools use the embedded IPv4 instead. */
    IPV4_MAPPED,
    /** `fe80::/10` */
    LINK_LOCAL,
    /** Unique local `fc00::/7` (ULA). */
    UNIQUE_LOCAL,
    /** `ff00::/8` */
    MULTICAST,
    /** `2001:db8::/32` (RFC 3849): never a real target. */
    DOCUMENTATION,
    /** Everything else, including global unicast. */
    GLOBAL,
}

/** A parsed IPv6 address: 16 [bytes] and an optional [zone] (`%wlan0`) exactly as typed. */
class Ipv6Address private constructor(private val octets: ByteArray, val zone: String?) {
    val bytes: ByteArray get() = octets.copyOf()

    val scope: Ipv6Scope get() = when {
        (0 until 16).all { octets[it].toInt() == 0 } -> Ipv6Scope.UNSPECIFIED
        (0 until 15).all { octets[it].toInt() == 0 } && octets[15].toInt() == 1 -> Ipv6Scope.LOOPBACK
        (0 until 10).all { octets[it].toInt() == 0 } && u8(10) == 0xff && u8(11) == 0xff -> Ipv6Scope.IPV4_MAPPED
        u8(0) == 0xfe && u8(1) and 0xc0 == 0x80 -> Ipv6Scope.LINK_LOCAL
        u8(0) and 0xfe == 0xfc -> Ipv6Scope.UNIQUE_LOCAL
        u8(0) == 0xff -> Ipv6Scope.MULTICAST
        u8(0) == 0x20 && u8(1) == 0x01 && u8(2) == 0x0d && u8(3) == 0xb8 -> Ipv6Scope.DOCUMENTATION
        else -> Ipv6Scope.GLOBAL
    }

    /** Embedded IPv4 of an [Ipv6Scope.IPV4_MAPPED] address, otherwise null. */
    val mappedIpv4: String? get() = if (scope == Ipv6Scope.IPV4_MAPPED) (12 until 16).joinToString(".") { u8(it).toString() } else null

    /** RFC 5952 text: lower case, leading zeros dropped, the longest run (≥ 2) of zero groups as `::`; no zone. */
    val canonical: String get() {
        val groups = IntArray(8) { (u8(it * 2) shl 8) or u8(it * 2 + 1) }
        var bestStart = -1; var bestLength = 0; var index = 0
        while (index < 8) {
            if (groups[index] != 0) { index++; continue }
            val start = index
            while (index < 8 && groups[index] == 0) index++
            if (index - start > bestLength) { bestStart = start; bestLength = index - start }
        }
        if (bestLength < 2) return groups.joinToString(":") { it.toString(16) }
        val head = (0 until bestStart).joinToString(":") { groups[it].toString(16) }
        val tail = (bestStart + bestLength until 8).joinToString(":") { groups[it].toString(16) }
        return "$head::$tail"
    }

    /** [canonical] plus `%zone` when one was given. */
    override fun toString(): String = canonical + (zone?.let { "%$it" } ?: "")
    override fun equals(other: Any?): Boolean = other is Ipv6Address && octets.contentEquals(other.octets) && zone == other.zone
    override fun hashCode(): Int = octets.contentHashCode() * 31 + (zone?.hashCode() ?: 0)

    private fun u8(index: Int): Int = octets[index].toInt() and 0xff

    companion object {
        /**
         * Strict literal (optionally in brackets, optionally with a zone of 1–15 ASCII letters,
         * digits, `.`, `-` or `_`); null for anything else, a hostname included.
         */
        fun parse(input: String): Ipv6Address? {
            val text = input.trim()
            if (text.length > 64) return null
            val bytes = ipv6Bytes(text) ?: return null
            val inner = text.removePrefix("[").removeSuffix("]")
            val zone = inner.substringAfter('%', "").takeIf { '%' in inner }
            if (zone != null && (zone.length !in 1..15 || zone.any { !(it.isAsciiLetterOrDigit() || it in "._-") })) return null
            return Ipv6Address(bytes, zone)
        }
        internal fun of(bytes: ByteArray, zone: String? = null): Ipv6Address {
            require(bytes.size == 16)
            return Ipv6Address(bytes.copyOf(), zone)
        }
    }
}

private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'

/** An IPv6 prefix such as an on-link `2001:db8:1::/64` of the active Wi-Fi. */
data class Ipv6Prefix(val network: Ipv6Address, val length: Int) {
    init { require(length in 0..128) }
    fun contains(address: Ipv6Address): Boolean {
        val a = network.bytes; val b = address.bytes
        val full = length / 8; val rest = length % 8
        if ((0 until full).any { a[it] != b[it] }) return false
        if (rest == 0) return true
        val mask = (0xff shl (8 - rest)) and 0xff
        return (a[full].toInt() and mask) == (b[full].toInt() and mask)
    }
    override fun toString(): String = "${network.canonical}/$length"
    companion object {
        /** `addr/len`; the address is masked to the prefix. */
        fun parse(input: String): Ipv6Prefix? {
            val parts = input.trim().split('/')
            if (parts.size != 2 || parts[1].isEmpty() || parts[1].length > 3 || parts[1].any { it !in '0'..'9' }) return null
            val length = parts[1].toInt().takeIf { it in 0..128 } ?: return null
            val address = Ipv6Address.parse(parts[0])?.takeIf { it.zone == null } ?: return null
            val bytes = address.bytes
            for (index in 0 until 16) {
                val keep = (length - index * 8).coerceIn(0, 8)
                bytes[index] = (bytes[index].toInt() and ((0xff shl (8 - keep)) and 0xff)).toByte()
            }
            return Ipv6Prefix(Ipv6Address.of(bytes), length)
        }
    }
}

/** Numeric target of a LAN tool: IPv4 dotted quad or an IPv6 literal; never DNS. */
sealed interface LanNumericAddress {
    /** Address text the tools store and show: dotted IPv4, or canonical IPv6 with its zone. */
    val text: String
    data class V4(override val text: String) : LanNumericAddress
    data class V6(val address: Ipv6Address) : LanNumericAddress { override val text: String get() = address.toString() }
}

/** IPv4 first; an IPv4-mapped IPv6 literal becomes its IPv4. Null for a hostname or an invalid literal. */
fun lanNumericAddress(input: String): LanNumericAddress? {
    val text = input.trim()
    if (ipv4Number(text) != null) return LanNumericAddress.V4(text)
    val v6 = Ipv6Address.parse(text) ?: return null
    v6.mappedIpv4?.let { return LanNumericAddress.V4(it) }
    return LanNumericAddress.V6(v6)
}

/** A hostname (no DNS here) or a numeric IPv4/IPv6 literal acceptable as a single tool target. */
fun validLanTarget(host: String): Boolean {
    val text = host.trim()
    if (text.isEmpty() || text.length > 253) return false
    val numeric = lanNumericAddress(text)
    if (numeric is LanNumericAddress.V6) {
        // Unspecified and multicast are never a single host.
        return numeric.address.scope !in setOf(Ipv6Scope.UNSPECIFIED, Ipv6Scope.MULTICAST)
    }
    return numeric != null || validLanHost(text)
}

/**
 * Confirmation reasons for one IPv6 target, matching the IPv4 rules: link-local addresses and
 * ULA/global addresses inside an on-link prefix of the active Wi-Fi ([own]) run without a
 * question; everything else is OUTSIDE_WIFI, and anything that is not link-local, ULA or
 * loopback is also NON_PRIVATE_ADDRESS. [portCount] above 254 adds LARGE_PORT_SET.
 */
fun ipv6TargetConfirmationReasons(target: Ipv6Address, own: List<Ipv6Prefix>?, portCount: Int = 0): Set<TargetConfirmationReason> = buildSet {
    val scope = target.scope
    val onLink = scope == Ipv6Scope.LINK_LOCAL ||
        // Documentation space behaves like global unicast (test networks use it as their prefix).
        (own != null && scope in setOf(Ipv6Scope.UNIQUE_LOCAL, Ipv6Scope.GLOBAL, Ipv6Scope.DOCUMENTATION) && own.any { it.contains(target) })
    if (!onLink) add(TargetConfirmationReason.OUTSIDE_WIFI)
    if (scope !in setOf(Ipv6Scope.LINK_LOCAL, Ipv6Scope.UNIQUE_LOCAL, Ipv6Scope.LOOPBACK)) add(TargetConfirmationReason.NON_PRIVATE_ADDRESS)
    if (portCount > 254) add(TargetConfirmationReason.LARGE_PORT_SET)
}
