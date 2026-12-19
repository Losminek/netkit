package cz.netkit.shared.lan

import kotlin.random.Random
import kotlin.test.*

class Lan73Test {
    private val mac = byteArrayOf(2, 0, 0, 0, 0, 10)
    private val ip = byteArrayOf(192.toByte(), 0, 2, 4)
    private fun tlv(type: Int, value: ByteArray, mndp: Boolean): ByteArray =
        (if (mndp) byteArrayOf(0, type.toByte()) else byteArrayOf(type.toByte())) +
            byteArrayOf((value.size ushr 8).toByte(), value.size.toByte()) + value

    @Test fun neighborUptimeBoundaries() {
        assertEquals(NeighborUptime(0, 0, 0, 0), neighborUptime(0))
        assertEquals(NeighborUptime(0, 0, 0, 59), neighborUptime(59))
        assertEquals(NeighborUptime(0, 0, 1, 0), neighborUptime(60))
        assertEquals(NeighborUptime(0, 0, 59, 59), neighborUptime(3599))
        assertEquals(NeighborUptime(0, 1, 0, 0), neighborUptime(3600))
        assertEquals(NeighborUptime(0, 23, 59, 59), neighborUptime(86399))
        assertEquals(NeighborUptime(1, 0, 0, 0), neighborUptime(86400))
        assertEquals(NeighborUptime(49710, 6, 28, 15), neighborUptime(0xffff_ffffL))
    }

    @Test fun mndpFieldsSanitizeAndMergeByMac() {
        fun field(type: Int, value: ByteArray) = tlv(type, value, true)
        val id = ByteArray(4) + field(1, mac)
        val onlyMac = assertNotNull(parseNeighbor(NeighborProtocol.MNDP, id))
        assertTrue(onlyMac.addresses.isEmpty())
        val bytes = id + field(5, "lab\nrouter".encodeToByteArray()) + field(7, "test".encodeToByteArray()) +
            field(12, "model".encodeToByteArray()) + field(10, byteArrayOf(1, 2, 0, 0)) +
            field(16, "ether1".encodeToByteArray()) + field(17, ip) +
            field(15, Ipv6Address.parse("2001:db8::5")!!.bytes) + field(193, byteArrayOf(4))
        val row = assertNotNull(parseNeighbor(NeighborProtocol.MNDP, bytes))
        assertEquals("02:00:00:00:00:0A", row.mac)
        assertEquals("lab router", row.name)
        assertEquals("model", row.model)
        assertEquals("test", row.version)
        assertEquals(513L, row.uptimeSeconds)
        assertEquals(listOf("ether1"), row.interfaces)
        assertEquals(listOf("192.0.2.4", "2001:db8::5"), row.addresses)
        assertEquals(row, row.merge(onlyMac))
        assertNull(parseNeighbor(NeighborProtocol.MNDP, bytes.copyOf(bytes.size - 1)))
        val full = id + field(250, ByteArray(1500 - id.size - 4))
        assertEquals(onlyMac, parseNeighbor(NeighborProtocol.MNDP, full))
        assertNull(parseNeighbor(NeighborProtocol.MNDP, bytes.copyOf(1501)))
        assertEquals(96, parseNeighbor(NeighborProtocol.MNDP, id + field(5, ByteArray(300) { 65 }))?.name?.length)
    }

    @Test fun ubiquitiLengthAndFieldBoundaries() {
        fun field(type: Int, value: ByteArray) = tlv(type, value, false)
        val body = field(1, mac) + field(2, mac + ip) + field(11, "ap".encodeToByteArray()) +
            field(12, "fixture".encodeToByteArray()) + field(3, "v1".encodeToByteArray()) +
            field(10, byteArrayOf(0, 0, 2, 1)) + field(250, byteArrayOf()) + field(2, byteArrayOf(0))
        val packet = byteArrayOf(1, 0, 0, body.size.toByte()) + body
        val row = assertNotNull(parseNeighbor(NeighborProtocol.UBIQUITI, packet))
        assertEquals("02:00:00:00:00:0A", row.mac)
        assertEquals(listOf("192.0.2.4"), row.addresses)
        assertEquals("fixture", row.model)
        assertEquals("v1", row.version)
        assertEquals("ap", row.name)
        assertEquals(513L, row.uptimeSeconds)
        val v2 = packet.copyOf().apply { this[0] = 2; this[1] = 6 }
        assertEquals(row, parseNeighbor(NeighborProtocol.UBIQUITI, v2))
        assertNull(parseNeighbor(NeighborProtocol.UBIQUITI, v2.apply { this[1] = 42 }))
        assertNull(parseNeighbor(NeighborProtocol.UBIQUITI, packet + 0))
        assertNull(parseNeighbor(NeighborProtocol.UBIQUITI, packet.copyOf().apply { this[lastIndex - 1] = 100 }))
        assertNull(parseNeighbor(NeighborProtocol.UBIQUITI, packet.copyOf().apply { this[0] = 42 }))
    }

    @Test fun truncatedCompressedAndRandomMessagesAreBounded() {
        val q = DnsQuestion(dnsName("example.test")!!, 1)
        val good = encodeDnsQuery(73, listOf(q)).apply { this[2] = 0x81.toByte() }
        assertTrue(matchesRecordQuestion(good, 73, q))
        for (i in good.indices) {
            assertFalse(matchesRecordQuestion(good.copyOf(i), 73, q))
            assertNull(parseRecordReply(good.copyOf(i)))
        }
        val cyclic = good.copyOf().apply { this[12] = 0xc0.toByte(); this[13] = 12 }
        assertFalse(matchesRecordQuestion(cyclic, 73, q))
        assertNull(parseRecordReply(cyclic))
        val random = Random(73)
        repeat(1500) {
            val bytes = random.nextBytes(random.nextInt(1600))
            parseRecordReply(bytes)
            matchesRecordQuestion(bytes, 73, q)
            for (protocol in NeighborProtocol.entries) parseNeighbor(protocol, bytes)
        }
    }

    @Test fun macFormatsAndSwitchTables() {
        val canonical = "02:00:00:00:00:0A"
        assertEquals(listOf(canonical, "0200.0000.000a", "0200-0000-000a"), macCopyFormats(canonical))
        assertTrue(macCopyFormats("invalid").isEmpty())
        val rows = listOf("10 0200.0000.000a DYNAMIC Gi1/0/1", "0200-0000-000a 10 - - GE0/0/2 dynamic 0/-",
            "0 DE 02:00:00:00:00:0A 10 ether3 bridge1 2s")
        listOf("Gi1/0/1", "GE0/0/2", "ether3").forEachIndexed { i, port ->
            assertEquals(SwitchLocation(10, port), switchLocations(rows[i])[canonical])
        }
        assertEquals(SwitchLocation(10, null), switchLocations(rows.joinToString("\n"))[canonical])
        assertEquals(SwitchLocation(null, "ether3"), switchLocations(rows.last().replace(" 10 ", " "))[canonical])
        assertTrue(switchLocations("10 $canonical Gi1/0/1 or Gi1/0/2").isEmpty())
        assertTrue(switchLocations("x".repeat(MAC_INPUT_MAX_BYTES + 1)).isEmpty())
    }

    @Test fun gatewayOnlyBuildsUrlsFromNumericNonLinkLocalAddresses() {
        assertEquals(listOf("https://192.0.2.1", "http://192.0.2.1"), gatewayUrls("192.0.2.1"))
        assertEquals(listOf("https://[2001:db8::1]", "http://[2001:db8::1]"), gatewayUrls("2001:db8::1"))
        for (ip in listOf("fe80::1%wlan0", "febf::1", "169.254.2.1", "example.test", "192.0.2.1/path"))
            assertTrue(gatewayUrls(ip).isEmpty(), ip)
    }
}
