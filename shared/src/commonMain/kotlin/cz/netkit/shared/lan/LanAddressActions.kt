package cz.netkit.shared.lan

/** Accepted MAC literals only. The first entry is the canonical IEEE display form. */
fun macCopyFormats(address: String): List<String> {
    val mac = canonicalMacLiteral(address) ?: return emptyList()
    val groups = mac.replace(":", "").lowercase().chunked(4)
    return listOf(mac, groups.joinToString("."), groups.joinToString("-"))
}

fun gatewayUrls(address: String): List<String> {
    val host = when (val ip = lanNumericAddress(address)) {
        is LanNumericAddress.V4 -> {
            val value = ipv4Number(ip.text) ?: return emptyList()
            if (value ushr 16 == 0xa9feL) return emptyList()
            ipv4Text(value)
        }
        is LanNumericAddress.V6 -> {
            if (ip.address.scope == Ipv6Scope.LINK_LOCAL || ip.address.zone != null) return emptyList()
            "[" + ip.address.canonical + "]"
        }
        null -> return emptyList()
    }
    return listOf("https://$host", "http://$host")
}

data class SwitchLocation(val vlan: Int?, val port: String?)

private val vlanToken = "[0-9]{1,4}"
private val portToken = "[A-Za-z][A-Za-z0-9./_-]{0,62}"
private val cisco = Regex("""(?:\*\s+)?($vlanToken|All)\s+([0-9a-f]{4}(?:\.[0-9a-f]{4}){2})\s+(?:dynamic|static)\s+($portToken)""", RegexOption.IGNORE_CASE)
private val huawei = Regex("""([0-9a-f]{4}(?:-[0-9a-f]{4}){2})\s+($vlanToken)(?:/[-\d]+/[-\d]+|\s+[-\d]+\s+[-\d]+)?\s+($portToken)\s+(?:dynamic|static|learned|security)(?:\s+[\d/-]+)?""", RegexOption.IGNORE_CASE)
private val mikrotik = Regex("""\d+\s+(?:[XIDLEP]+\s+)?([0-9a-f]{2}(?::[0-9a-f]{2}){5})\s+(?:($vlanToken)\s+)?($portToken)\s+$portToken(?:\s+[0-9wdhms:.]+)?""", RegexOption.IGNORE_CASE)

/** A complete recognised row supplies evidence. Conflicting observations suppress that field. */
fun switchLocations(input: String): Map<String, SwitchLocation> {
    if (input.length > MAC_INPUT_MAX_BYTES || input.encodeToByteArray().size > MAC_INPUT_MAX_BYTES) return emptyMap()
    val found = mutableMapOf<String, SwitchLocation>()
    for ((index, line) in input.lineSequence().withIndex()) {
        if (index >= MAC_INPUT_MAX_LINES && line.isNotEmpty()) return emptyMap()
        val row = line.trim()
        val match = cisco.matchEntire(row) ?: huawei.matchEntire(row) ?: mikrotik.matchEntire(row) ?: continue
        val (first, second, port) = match.destructured
        val isCisco = '.' in second
        val mac = canonicalMacLiteral(if (isCisco) second else first) ?: continue
        val vlan = (if (isCisco) first else second).toIntOrNull()?.takeIf { it in 1..4094 }
        val previous = found[mac]
        found[mac] = if (previous == null) SwitchLocation(vlan, port)
            else SwitchLocation(vlan.takeIf { it == previous.vlan }, port.takeIf { it == previous.port })
    }
    return found
}
