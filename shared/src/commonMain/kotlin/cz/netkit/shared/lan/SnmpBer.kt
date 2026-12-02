package cz.netkit.shared.lan

/*
 * Minimal BER for one SNMPv2c GetRequest/GetResponse (zadání 39 §2.4, RFC 3416 / X.690).
 * The response is untrusted: definite lengths only (short form or 1–2 length bytes), single-byte
 * tags, every element inside its parent, a bounded nesting depth and a bounded datagram. A
 * malformed packet yields null, never an exception.
 */

/** Largest SNMP datagram the probe reads; a longer reply is rejected as a whole. */
const val SNMP_MAX_DATAGRAM_BYTES = 4096
/** Message → PDU → varbind list → varbind → value: 5 levels are enough; 8 leaves room. */
const val BER_MAX_DEPTH = 8
/** sysDescr can be long on real devices; the UI shows at most this many characters. */
const val SNMP_MAX_TEXT = 255

val SNMP_SYS_DESCR: List<Int> = listOf(1, 3, 6, 1, 2, 1, 1, 1, 0)
val SNMP_SYS_NAME: List<Int> = listOf(1, 3, 6, 1, 2, 1, 1, 5, 0)

private const val TAG_INTEGER = 0x02
private const val TAG_OCTET_STRING = 0x04
private const val TAG_NULL = 0x05
private const val TAG_OID = 0x06
private const val TAG_SEQUENCE = 0x30
private const val TAG_GET_REQUEST = 0xA0
private const val TAG_GET_RESPONSE = 0xA2
private const val SNMP_V2C = 1

/** One varbind of a response: [text] for an OCTET STRING value, null for NULL/noSuchObject/… */
data class SnmpVarBind(val oid: List<Int>, val text: String?)
data class SnmpResponse(val requestId: Int, val errorStatus: Int, val errorIndex: Int, val varBinds: List<SnmpVarBind>)

/** SNMPv2c GetRequest for [oids]; [community] is used only in this packet and never stored. */
fun encodeSnmpGet(community: ByteArray, requestId: Int, oids: List<List<Int>>): ByteArray {
    require(community.size in 1..255 && oids.size in 1..8)
    val bindings = oids.map { tlv(TAG_SEQUENCE, tlv(TAG_OID, encodeOid(it)) + tlv(TAG_NULL, ByteArray(0))) }
    val pdu = tlv(TAG_GET_REQUEST, integer(requestId) + integer(0) + integer(0) + tlv(TAG_SEQUENCE, bindings.fold(ByteArray(0)) { a, b -> a + b }))
    return tlv(TAG_SEQUENCE, integer(SNMP_V2C) + tlv(TAG_OCTET_STRING, community) + pdu)
}

/**
 * GetResponse of version 2c whose community and request ID match; null for anything else,
 * including a datagram over [SNMP_MAX_DATAGRAM_BYTES], trailing bytes or nesting over [BER_MAX_DEPTH].
 */
fun parseSnmpResponse(packet: ByteArray, length: Int, community: ByteArray, requestId: Int): SnmpResponse? {
    if (length <= 0 || length > packet.size || length > SNMP_MAX_DATAGRAM_BYTES) return null
    return try {
        val reader = BerReader(packet, length)
        val message = reader.element(0, 0)
        if (message.tag != TAG_SEQUENCE || message.end != length) return null
        val parts = reader.children(message, 1)
        if (parts.size != 3) return null
        if (reader.integer(parts[0]) != SNMP_V2C.toLong()) return null
        if (parts[1].tag != TAG_OCTET_STRING || !reader.bytes(parts[1]).contentEquals(community)) return null
        val pdu = parts[2]
        if (pdu.tag != TAG_GET_RESPONSE) return null
        val fields = reader.children(pdu, 2)
        if (fields.size != 4 || fields[3].tag != TAG_SEQUENCE) return null
        val id = reader.integer(fields[0])
        if (id != requestId.toLong()) return null
        val status = reader.integer(fields[1]).takeIf { it in 0..18 } ?: return null
        val index = reader.integer(fields[2]).takeIf { it in 0..8 } ?: return null
        val bindings = reader.children(fields[3], 3).map { binding ->
            if (binding.tag != TAG_SEQUENCE) return null
            val pair = reader.children(binding, 4)
            if (pair.size != 2 || pair[0].tag != TAG_OID) return null
            val oid = reader.oid(pair[0]) ?: return null
            val value = pair[1]
            // A constructed value would add a level; nothing in a scalar Get needs it.
            if (value.tag and 0x20 != 0) return null
            SnmpVarBind(oid, if (value.tag == TAG_OCTET_STRING) sanitizeLanText(reader.bytes(value).decodeToString(), SNMP_MAX_TEXT).trim() else null)
        }
        if (bindings.size > 8) return null
        SnmpResponse(id.toInt(), status.toInt(), index.toInt(), bindings)
    } catch (_: MalformedBer) { null }
}

private class MalformedBer : Exception()
private data class BerElement(val tag: Int, val start: Int, val end: Int)

/** Flat cursor over one datagram; [depth] is passed explicitly so nesting is bounded without recursion on data. */
private class BerReader(private val packet: ByteArray, private val length: Int) {
    private fun fail(): Nothing = throw MalformedBer()
    private fun u8(index: Int): Int { if (index !in 0 until length) fail(); return packet[index].toInt() and 0xff }

    fun element(offset: Int, depth: Int, limit: Int = length): BerElement {
        if (depth > BER_MAX_DEPTH) fail()
        val tag = u8(offset)
        if (tag and 0x1f == 0x1f) fail() // multi-byte tag numbers are not used by SNMP
        val first = u8(offset + 1)
        var cursor = offset + 2
        val size = when {
            first < 0x80 -> first
            first == 0x80 -> fail() // indefinite length is not allowed in SNMP (X.690 indefinite form, RFC 3417)
            first - 0x80 > 2 -> fail()
            else -> {
                var value = 0
                repeat(first - 0x80) { value = (value shl 8) or u8(cursor++) }
                value
            }
        }
        val end = cursor + size
        if (end > limit || end < cursor) fail()
        return BerElement(tag, cursor, end)
    }

    /** Direct children of a constructed [parent]; at most 16, all exactly inside it. */
    fun children(parent: BerElement, depth: Int): List<BerElement> {
        if (depth > BER_MAX_DEPTH) fail()
        val out = ArrayList<BerElement>()
        var cursor = parent.start
        while (cursor < parent.end) {
            if (out.size == 16) fail()
            val child = element(cursor, depth, parent.end)
            out += child
            cursor = child.end
        }
        if (cursor != parent.end) fail()
        return out
    }

    fun integer(element: BerElement): Long {
        if (element.tag != TAG_INTEGER) fail()
        val size = element.end - element.start
        if (size !in 1..4) fail()
        var value = (packet[element.start].toLong()) // sign-extended first byte
        for (index in element.start + 1 until element.end) value = (value shl 8) or (u8(index).toLong())
        return value
    }

    fun bytes(element: BerElement): ByteArray = packet.copyOfRange(element.start, element.end)

    fun oid(element: BerElement): List<Int>? {
        val size = element.end - element.start
        if (size !in 1..64) return null
        val arcs = ArrayList<Int>()
        val first = u8(element.start).takeIf { it < 0x80 } ?: return null
        arcs += minOf(first / 40, 2); arcs += first - arcs[0] * 40
        var value = 0L
        var digits = 0
        for (index in element.start + 1 until element.end) {
            val byte = u8(index)
            value = (value shl 7) or (byte and 0x7f).toLong()
            if (++digits > 5 || value > Int.MAX_VALUE) return null
            if (byte and 0x80 == 0) { arcs += value.toInt(); value = 0; digits = 0 }
        }
        return arcs.takeIf { digits == 0 && it.size <= 32 }
    }
}

private fun encodeOid(oid: List<Int>): ByteArray {
    require(oid.size >= 2 && oid[0] in 0..2 && oid[1] in 0..39 && oid.all { it >= 0 })
    val out = ArrayList<Byte>()
    out += (oid[0] * 40 + oid[1]).toByte()
    for (arc in oid.drop(2)) {
        val groups = ArrayList<Int>()
        var value = arc
        do { groups += value and 0x7f; value = value ushr 7 } while (value != 0)
        for (index in groups.indices.reversed()) out += (groups[index] or if (index > 0) 0x80 else 0).toByte()
    }
    return out.toByteArray()
}

private fun integer(value: Int): ByteArray {
    // Minimal two's complement, as X.690 8.3.2 requires.
    var bytes = byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
    while (bytes.size > 1 && ((bytes[0].toInt() == 0 && bytes[1].toInt() and 0x80 == 0) || (bytes[0].toInt() == -1 && bytes[1].toInt() and 0x80 != 0)))
        bytes = bytes.copyOfRange(1, bytes.size)
    return tlv(TAG_INTEGER, bytes)
}

private fun tlv(tag: Int, content: ByteArray): ByteArray {
    val size = content.size
    val header = when {
        size < 0x80 -> byteArrayOf(tag.toByte(), size.toByte())
        size <= 0xff -> byteArrayOf(tag.toByte(), 0x81.toByte(), size.toByte())
        else -> { require(size <= 0xffff); byteArrayOf(tag.toByte(), 0x82.toByte(), (size shr 8).toByte(), size.toByte()) }
    }
    return header + content
}
