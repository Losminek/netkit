package cz.netkit.shared.speed

import kotlinx.serialization.json.*
import kotlin.test.*

class Iperf3ProtocolTest {
    @Test fun serverSequenceAndClientStates() {
        val session = Iperf3Handshake()
        listOf(9, 10, 1, 2).forEach { session.receive(it.toByte()) }
        assertEquals(4.toByte(), session.send(Iperf3State.TEST_END))
        listOf(13, 14).forEach { session.receive(it.toByte()) }
        assertEquals(16.toByte(), session.send(Iperf3State.IPERF_DONE))
        assertFails { session.receive(9) }
    }

    @Test fun rejectsSkippedDuplicatedOrWrongDirectionStates() {
        for (byte in listOf(10, 1, 4, 16, 99)) assertFails { Iperf3Handshake().receive(byte.toByte()) }
        Iperf3Handshake().apply { receive(9); assertFails { receive(9) } }
        assertFails { Iperf3Handshake().send(Iperf3State.TEST_END) }
        for (state in listOf(Iperf3State.SERVER_TERMINATE, Iperf3State.SERVER_ERROR, Iperf3State.ACCESS_DENIED)) {
            val session = Iperf3Handshake()
            assertEquals(state, assertFailsWith<Iperf3ServerFailure> { session.receive(state.wire.toByte()) }.state)
            assertFails { session.receive(9) }
        }
    }

    @Test fun cookieParametersAndFrames() {
        val cookie = Iperf3Protocol.cookie("a".repeat(36))
        assertEquals(37, cookie.size)
        assertEquals(0.toByte(), cookie.last())
        assertFails { Iperf3Protocol.cookie("á".repeat(36)) }
        val params = Iperf3Protocol.parameters(Iperf3Options(2, 3, true, 123456))
        assertEquals(123456L, params.getValue("bandwidth").jsonPrimitive.long)
        assertTrue(params.getValue("reverse").jsonPrimitive.boolean)
        assertFalse("reverse" in Iperf3Protocol.parameters(Iperf3Options()))
        val message = buildJsonObject { put("label", "ž".repeat(200)) }
        val wire = Iperf3Protocol.frame(message)
        assertEquals(wire.size - 4, Iperf3Protocol.payloadLength(wire.copyOf(4)))
        assertEquals(message, Iperf3Protocol.decode(wire.copyOfRange(4, wire.size)))
    }

    @Test fun jsonLimitsAndMalformedInputs() {
        assertEquals(65536, Iperf3Protocol.payloadLength(byteArrayOf(0, 1, 0, 0)))
        listOf(byteArrayOf(0, 1, 0, 1), ByteArray(4), ByteArray(4) { -1 }, ByteArray(3)).forEach {
            assertFails { Iperf3Protocol.payloadLength(it) }
        }
        assertFails { Iperf3Protocol.decode(ByteArray(65537)) }
        assertFails { Iperf3Protocol.decode(("{\"x\":" + "[".repeat(16) + "0" + "]".repeat(16) + "}").encodeToByteArray()) }
        assertFails { Iperf3Protocol.decode(byteArrayOf(-1)) }
        assertFails { Iperf3Protocol.decode("[]".encodeToByteArray()) }
        assertFails { Iperf3Options(streams = 9) }
        assertFails { Iperf3Options(seconds = 2) }
    }

    @Test fun resultIdsAndOptionalCounters() {
        val result = Iperf3Protocol.results(Iperf3Options(streams = 2), longArrayOf(100, 200), 3000)
        val streams = result.getValue("streams").jsonArray
        assertEquals(listOf(1, 3), streams.map { it.jsonObject.getValue("id").jsonPrimitive.int })
        assertNull(Iperf3Protocol.retransmits(result, 2))
        fun counters(ids: List<Int>) = buildJsonObject {
            putJsonArray("streams") { ids.forEach { addJsonObject { put("id", it); put("retransmits", 2) } } }
        }
        assertEquals(4L, Iperf3Protocol.retransmits(counters(listOf(3, 1)), 2))
        for (ids in listOf(listOf(1, 1), listOf(1, 2), listOf(1))) {
            assertNull(Iperf3Protocol.retransmits(counters(ids), 2))
        }
    }

    @Test fun uploadUsesReceiverBytesAndLastServerEndTime() {
        val result = Iperf3Protocol.decode("""{"streams":[{"id":3,"bytes":750000,"end_time":3.125},{"id":1,"bytes":500000,"end_time":3.0},{"id":4,"bytes":0,"end_time":3.0}]}""".encodeToByteArray())
        val receiver = assertNotNull(Iperf3Protocol.receiver(result, Iperf3Options(streams = 3, seconds = 3)))
        assertEquals(Iperf3Receiver(1_250_000, 3125.0, 2), receiver)
        assertEquals(3.2, receiver.mbps)
    }

    @Test fun unusableReceiverFieldsAndIntervalsReturnNull() {
        val options = Iperf3Options(streams = 2, seconds = 10)
        fun receiver(row: String) = Iperf3Protocol.receiver(Iperf3Protocol.decode(
            """{"streams":[{"bytes":1,"end_time":10},$row]}""".encodeToByteArray()), options)
        for (row in listOf(
            """{"end_time":10}""", """{"bytes":1}""", """{"bytes":"1","end_time":10}""",
            """{"bytes":-1,"end_time":10}""", """{"bytes":1.5,"end_time":10}""",
            """{"bytes":9223372036854775807,"end_time":10}""", """{"bytes":1,"end_time":"10"}""",
            """{"bytes":1,"end_time":1e999}""", """{"bytes":1,"end_time":4.999}""",
            """{"bytes":1,"end_time":20.001}""", """{"bytes":{},"end_time":null}""", "null"
        )) assertNull(receiver(row), row)
        for (end in listOf(5, 20)) assertNotNull(receiver("""{"bytes":0,"end_time":$end}"""))
    }

    @Test fun negotiatesRateSizedBlocksInBothDirections() {
        for (reverse in listOf(false, true)) {
            for ((rate, expected) in listOf(0L to 131072, 1L to 1024, 100_000L to 1250,
                2_000_000L to 25000, 1_000_000_000_000L to 131072)) {
                val options = Iperf3Options(reverse = reverse, bitsPerSecond = rate)
                assertEquals(expected, Iperf3Protocol.parameters(options).getValue("len").jsonPrimitive.int)
            }
        }
    }

    @Test fun preferencesAndUploadOnlyHistory() {
        val old = SpeedStoreCodec.decode("""{"schema":1,"records":[]}""")
        assertEquals("", old.iperfHost)
        assertEquals(5201, old.iperfPort)
        val record = SpeedRecord(1, SpeedEngine.IPERF3, "test.invalid", uploadMbps = 1.5, retransmits = 4)
        val data = old.copy(iperfHost = "test.invalid", iperfPort = 5202).withRecord(record)
        val stored = SpeedStoreCodec.encode(data)
        assertTrue("\"iperf3\"" in stored)
        assertEquals(data, SpeedStoreCodec.decode(stored))
    }
}
