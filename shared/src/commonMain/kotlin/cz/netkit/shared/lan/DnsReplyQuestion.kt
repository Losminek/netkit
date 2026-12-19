package cz.netkit.shared.lan

/** Match the question even if TC cut the message in the middle of an answer RR. */
fun matchesRecordQuestion(bytes: ByteArray, id: Int, expected: DnsQuestion): Boolean {
    if (bytes.size !in 12..65535) return false
    fun u16(i: Int) = ((bytes[i].toInt() and 255) shl 8) or (bytes[i + 1].toInt() and 255)
    if (u16(0) != id || u16(2) and 0xf800 != 0x8000 || u16(4) != 1) return false
    return try {
        val (name, end) = DnsWireReader(bytes, bytes.size).name(12)
        end + 4 <= bytes.size && u16(end) == expected.type && u16(end + 2) == expected.dnsClass &&
            name.labels.all { label -> label.all { it.code < 128 } } && name.matches(expected.name.labels)
    } catch (_: MalformedDns) { false }
}
