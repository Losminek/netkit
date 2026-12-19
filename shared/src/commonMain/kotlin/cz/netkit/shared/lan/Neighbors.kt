package cz.netkit.shared.lan

const val NEIGHBOR_PACKET_LIMIT = 1500
enum class NeighborProtocol(val port: Int) { MNDP(5678), UBIQUITI(10001) }

data class NeighborUptime(val days: Long, val hours: Long, val minutes: Long, val seconds: Long)

fun neighborUptime(totalSeconds: Long): NeighborUptime {
    require(totalSeconds in 0..0xffff_ffffL)
    return NeighborUptime(totalSeconds / 86_400, totalSeconds / 3600 % 24, totalSeconds / 60 % 60, totalSeconds % 60)
}

data class LanNeighbor(val mac: String, val sources: Set<NeighborProtocol>, val name: String?, val model: String?,
    val version: String?, val addresses: List<String>, val interfaces: List<String>, val uptimeSeconds: Long?) {
    fun merge(newer: LanNeighbor): LanNeighbor {
        require(newer.mac == mac)
        return copy(sources = sources + newer.sources, name = newer.name ?: name, model = newer.model ?: model,
            version = newer.version ?: version, uptimeSeconds = newer.uptimeSeconds ?: uptimeSeconds,
            addresses = (addresses + newer.addresses).distinct().take(16), interfaces = (interfaces + newer.interfaces).distinct().take(16))
    }
}

/** Only documented fields. An incomplete TLV invalidates the datagram, an unknown TLV is skipped. */
fun parseNeighbor(protocol: NeighborProtocol, bytes: ByteArray): LanNeighbor? {
    if (bytes.size !in 4..NEIGHBOR_PACKET_LIMIT) return null
    fun u8(i: Int) = bytes[i].toInt() and 255
    fun u16(i: Int) = u8(i) * 256 + u8(i + 1)
    fun macAt(i: Int) = (i until i + 6).joinToString(":") { u8(it).toString(16).padStart(2, '0').uppercase() }
    val mndp = protocol == NeighborProtocol.MNDP
    if (!mndp) {
        val discovery = when (u8(0)) {
            1 -> u8(1) == 0
            2 -> u8(1) in setOf(6, 9, 11)
            else -> false
        }
        if (!discovery || u16(2) != bytes.size - 4) return null
    }
    val header = if (mndp) 4 else 3
    var mac: String? = null
    var interfaceMac: String? = null
    var name: String? = null
    var model: String? = null
    var version: String? = null
    var uptime: Long? = null
    val addresses = linkedSetOf<String>()
    val interfaces = linkedSetOf<String>()
    fun ipv4(start: Int) {
        if ((start until start + 4).any { u8(it) != 0 })
            addresses += (start until start + 4).joinToString(".") { u8(it).toString() }
    }
    var cursor = 4
    while (cursor < bytes.size) {
        if (cursor + header > bytes.size) return null
        val type = if (mndp) u16(cursor) else u8(cursor)
        val start = cursor + header
        val size = u16(start - 2)
        cursor = start + size
        if (cursor > bytes.size) return null
        fun text() = sanitizeLanText(bytes.decodeToString(start, cursor), 96).trim().ifEmpty { null }
        when {
            type == 1 && size == 6 -> mac = macAt(start)
            type == 10 && size == 4 -> uptime = (0..3).fold(0L) { v, i ->
                v * 256 + u8(start + if (mndp) 3 - i else i)
            }
            mndp -> when (type) {
                5 -> name = text()
                7 -> version = text()
                12 -> model = text()
                15 -> if (size == 16 && (start until cursor).any { u8(it) != 0 })
                    addresses += Ipv6Address.of(bytes.copyOfRange(start, cursor)).canonical
                16 -> text()?.let(interfaces::add)
                17 -> if (size == 4) ipv4(start)
            }
            else -> when (type) {
                2 -> if (size == 10) { interfaceMac = interfaceMac ?: macAt(start); ipv4(start + 6) }
                3 -> version = text()
                11 -> name = text()
                12 -> if (model == null) model = text()
                20, 21 -> model = text()
                22 -> version = text()
            }
        }
    }
    return LanNeighbor(mac ?: interfaceMac ?: return null, setOf(protocol), name, model, version,
        addresses.take(16), interfaces.take(16), uptime)
}
