package cz.netkit.shared.lan

enum class AddressRange { PRIVATE, CGNAT, LINK_LOCAL, LOOPBACK, MULTICAST, DOCUMENTATION, MIXED, OTHER }

private val specialRanges = mapOf(
    AddressRange.PRIVATE to listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"),
    AddressRange.CGNAT to listOf("100.64.0.0/10"),
    AddressRange.LINK_LOCAL to listOf("169.254.0.0/16"),
    AddressRange.LOOPBACK to listOf("127.0.0.0/8"),
    AddressRange.MULTICAST to listOf("224.0.0.0/4"),
    AddressRange.DOCUMENTATION to listOf("192.0.2.0/24", "198.51.100.0/24", "203.0.113.0/24"),
).mapValues { (_, blocks) -> blocks.map { requireNotNull(Ipv4Subnet.parse(it)) } }

enum class MaskInterpretation { NETMASK, WILDCARD }
enum class AddressClass { A, B, C, D, E }

data class SubnetDetails(
    val subnet: Ipv4Subnet,
    val range: AddressRange,
    val addressClass: AddressClass,
    val ambiguousInterpretation: MaskInterpretation?,
) {
    val wildcard = ipv4Text(subnet.size - 1)
    val mask = ipv4Text(0xffffffffL - (subnet.size - 1))
    private val last = subnet.network + subnet.size - 1
    val broadcast = if (subnet.prefix < 31) ipv4Text(last) else null
    val firstHost = ipv4Text(if (broadcast == null) subnet.network else subnet.network + 1)
    val lastHost = ipv4Text(if (broadcast == null) last else last - 1)

    fun split(prefix: Int): SubnetSplit? {
        if (prefix !in subnet.prefix..32) return null
        val count = 1L shl (prefix - subnet.prefix)
        val step = 1L shl (32 - prefix)
        val rows = List(minOf(256L, count).toInt()) { Ipv4Subnet(subnet.network + it * step, prefix) }
        return SubnetSplit(rows, count - rows.size)
    }
}

data class SubnetSplit(val rows: List<Ipv4Subnet>, val remaining: Long)

private fun classifySubnet(subnet: Ipv4Subnet): AddressRange {
    val end = subnet.network + subnet.size
    var range = AddressRange.OTHER
    for ((label, blocks) in specialRanges) {
        for (block in blocks) {
            val blockEnd = block.network + block.size
            if (subnet.network >= block.network && end <= blockEnd) return label
            if (subnet.network < blockEnd && block.network < end) range = AddressRange.MIXED
        }
    }
    return range
}

fun calculateSubnet(input: String, ambiguousMask: MaskInterpretation = MaskInterpretation.NETMASK): SubnetDetails? {
    val text = input.trim()
    val parts = if ('/' in text) text.split('/', limit = 2) else text.split(Regex("\\s+"), limit = 2)
    if (parts.size != 2) return null
    val (address, suffix) = parts
    val ip = ipv4Number(address) ?: return null
    var interpretation: MaskInterpretation? = null
    val subnet = if ('/' in text && '.' !in suffix) {
        Ipv4Subnet.parse(text)
    } else {
        val bits = ipv4Number(suffix) ?: return null
        val inverse = bits xor 0xffffffffL
        fun lowOnes(n: Long) = n and (n + 1) == 0L
        val prefix = when {
            bits == 0L || inverse == 0L -> {
                interpretation = ambiguousMask
                if (ambiguousMask == MaskInterpretation.NETMASK) bits.countOneBits() else inverse.countOneBits()
            }
            lowOnes(inverse) -> bits.countOneBits()
            lowOnes(bits) -> inverse.countOneBits()
            else -> return null
        }
        Ipv4Subnet.parse("$address/$prefix")
    } ?: return null
    val addressClass = when ((ip shr 24).toInt()) {
        in 0..127 -> AddressClass.A
        in 128..191 -> AddressClass.B
        in 192..223 -> AddressClass.C
        in 224..239 -> AddressClass.D
        else -> AddressClass.E
    }
    return SubnetDetails(subnet, classifySubnet(subnet), addressClass, interpretation)
}
