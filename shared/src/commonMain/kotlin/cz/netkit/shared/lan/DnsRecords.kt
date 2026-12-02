package cz.netkit.shared.lan

import cz.netkit.shared.publicip.ipv6Text
import cz.netkit.shared.publicip.parseIp

enum class RecordType(val code: Int) {
    A(1), AAAA(28), CNAME(5), MX(15), NS(2), TXT(16), SOA(6), PTR(12), SRV(33), CAA(257)
}

/** A PTR lookup accepts either the reverse owner name or a numeric address, including IPv6. */
fun recordQueryName(input: String, type: RecordType): String? {
    val value = input.trim()
    if (type == RecordType.PTR) parseIp(value)?.let { ip ->
        return if (ip.words.size == 2) ip.text().split('.').reversed().joinToString(".") + ".in-addr.arpa"
        else ip.words.joinToString("") { it.toString(16).padStart(4, '0') }.reversed().toList().joinToString(".") + ".ip6.arpa"
    }
    if (value == ".") return value
    if (value.length > 254 || !value.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in "._-" }) return null
    return dnsName(value)?.let { value }
}

data class RecordAnswer(val owner: String, val type: Int, val ttl: Long, val value: String)
data class RecordReply(val rcode: Int, val flags: Int, val records: List<RecordAnswer>)

/** Strict unicast response. Read all declared sections, or reject the packet as a whole. */
fun parseRecordReply(packet: ByteArray): RecordReply? {
    if (packet.size !in 12..65535) return null
    return try { RecordReader(packet).reply() } catch (_: MalformedDns) { null }
}

private class RecordReader(bytes: ByteArray) : DnsWireReader(bytes, bytes.size) {
    private fun displayName(value: DnsName) = sanitizeLanText(value.text.ifEmpty { "." })
    private fun exactName(start: Int, end: Int): String {
        val (target, next) = name(start)
        if (next != end) fail()
        return displayName(target)
    }

    fun reply(): RecordReply {
        val flags = u16(2)
        val count = u16(6) + u16(8) + u16(10)
        if (flags and 0xf800 != 0x8000 || u16(4) > DNS_MAX_QUESTIONS || count > DNS_MAX_RECORDS) fail()
        var cursor = 12
        repeat(u16(4)) {
            cursor = name(cursor).second + 4
            if (cursor > length) fail()
        }
        var rcode = flags and 15
        val records = List(count) {
            val (owner, next) = name(cursor)
            val type = u16(next)
            val ttl = u32(next + 4)
            val start = next + 10
            cursor = start + u16(next + 8)
            if (cursor > length) fail()
            if (type == 41) rcode = ((ttl ushr 24).toInt() shl 4) or (flags and 15)
            RecordAnswer(displayName(owner), type, ttl, data(type, start, cursor))
        }
        if (cursor != length) fail()
        return RecordReply(rcode, flags, records)
    }

    private fun data(type: Int, start: Int, end: Int): String {
        val size = end - start
        return when (type) {
            1 -> {
                if (size != 4) fail()
                (start until end).joinToString(".") { u8(it).toString() }
            }
            28 -> {
                if (size != 16) fail()
                ipv6Text(List(8) { u16(start + it * 2) })
            }
            2, 5, 12 -> exactName(start, end)
            15 -> "${u16(start)} ${exactName(start + 2, end)}"
            33 -> "${u16(start)} ${u16(start + 2)} ${u16(start + 4)} ${exactName(start + 6, end)}"
            6 -> {
                val (ns, second) = name(start)
                val (mailbox, fields) = name(second)
                if (fields + 20 != end) fail()
                val numbers = List(5) { u32(fields + it * 4) }
                "${displayName(ns)} ${displayName(mailbox)} ${numbers.joinToString(" ")}"
            }
            16 -> buildString {
                var cursor = start
                while (cursor < end) {
                    val next = cursor + 1 + u8(cursor)
                    if (next > end) fail()
                    if (isNotEmpty()) append(' ')
                    append('"').append(sanitizeLanText(packet.decodeToString(cursor + 1, next))).append('"')
                    cursor = next
                }
            }
            257 -> {
                if (size < 3) fail()
                val value = start + 2 + u8(start + 1)
                if (value <= start + 2 || value > end) fail()
                "${u8(start)} ${sanitizeLanText(packet.decodeToString(start + 2, value))} ${sanitizeLanText(packet.decodeToString(value, end), size)}"
            }
            else -> (start until end).joinToString("") { u8(it).toString(16).padStart(2, '0') }
        }
    }
}
