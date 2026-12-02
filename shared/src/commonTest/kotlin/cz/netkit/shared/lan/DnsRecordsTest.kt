package cz.netkit.shared.lan

import kotlin.test.*

class DnsRecordsTest {
    private val owner = "example.test"
    private fun answer(type: Int, bytes: DnsWire): ByteArray {
        val data = bytes.build()
        val message = DnsWire().header(qd = 1, an = 1, flags = 0x8780).name(owner).u16(type).u16(1)
        message.pointer(12).rr(type, data.size, klass = 1, ttl = 0xffffffffL)
        return message.build() + data
    }

    @Test fun allTypesUnknownUnsignedTtlAndCompressedOwnersAndTargets() {
        val records = listOf(
            Triple(1, DnsWire().raw(192, 0, 2, 1), "192.0.2.1"),
            Triple(28, DnsWire().u16(0x2001).u16(0xdb8).u32(0).u32(0).u32(1), "2001:db8::1"),
            Triple(2, DnsWire().pointer(12), owner), Triple(5, DnsWire().pointer(12), owner),
            Triple(12, DnsWire().pointer(12), owner), Triple(15, DnsWire().u16(10).pointer(12), "10 $owner"),
            Triple(16, DnsWire().label("one").label("two"), "\"one\" \"two\""),
            Triple(33, DnsWire().u16(1).u16(2).u16(443).pointer(12), "1 2 443 $owner"),
            Triple(6, DnsWire().pointer(12).pointer(12).u32(0xffffffffL).u32(2).u32(3).u32(4).u32(5),
                "$owner $owner 4294967295 2 3 4 5"),
            Triple(257, DnsWire().u8(0).label("issue").raw(*owner.map(Char::code).toIntArray()), "0 issue $owner"),
            Triple(65000, DnsWire().raw(0, 255), "00ff"),
        )
        for ((type, data, expected) in records) {
            val reply = assertNotNull(parseRecordReply(answer(type, data)))
            assertEquals(RecordAnswer(owner, type, 4294967295, expected), reply.records.single())
            assertEquals(0x8780, reply.flags)
            assertEquals(0, reply.rcode)
        }
    }

    @Test fun rejectsShortSectionsInvalidRdataAndCompressionCycle() {
        val good = answer(5, DnsWire().pointer(12))
        for (len in 0 until good.size) assertNull(parseRecordReply(good.copyOf(len)))
        assertNull(parseRecordReply(DnsWire().header(an = 1).pointer(12).rr(1, 4).u32(0).build()))
        assertNull(parseRecordReply(answer(5, DnsWire().pointer(12).u8(0))))
        assertNull(parseRecordReply(answer(257, DnsWire().u8(0).u8(20).u8(0))))
        assertNull(parseRecordReply(answer(6, DnsWire().pointer(12))))
        assertEquals(3, parseRecordReply(DnsWire().header(flags = 0x8383).build())?.rcode)
    }

    @Test fun namesForPtrAndServiceLookups() {
        // Reverse of the documentation address 192.0.2.1 (RFC 5737), derived to keep the literal readable.
        assertEquals("192.0.2.1".split('.').reversed().joinToString(".") + ".in-addr.arpa",
            recordQueryName("192.0.2.1", RecordType.PTR))
        assertEquals("1" + ".0".repeat(23) + ".8.b.d.0.1.0.0.2.ip6.arpa", recordQueryName("2001:db8::1", RecordType.PTR))
        assertEquals("_x._tcp.example.test.", recordQueryName("_x._tcp.example.test.", RecordType.SRV))
        assertNull(recordQueryName("two names", RecordType.A))
        assertNull(recordQueryName("a".repeat(64), RecordType.A))
    }
}
