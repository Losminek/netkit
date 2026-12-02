package cz.netkit.shared.lan

import kotlin.test.*
import kotlinx.coroutines.test.runTest

/** Synthetic packets only: SNMP BER, NTP and version.bind parsers over valid, short, long and nested input. */
class UdpServicesCodecTest {
    private val community = "s3cret-lab".encodeToByteArray()

    // --- Tiny BER writer for synthetic responses ---------------------------------------------
    private fun tlv(tag: Int, content: ByteArray): ByteArray = when {
        content.size < 0x80 -> byteArrayOf(tag.toByte(), content.size.toByte()) + content
        content.size <= 0xff -> byteArrayOf(tag.toByte(), 0x81.toByte(), content.size.toByte()) + content
        else -> byteArrayOf(tag.toByte(), 0x82.toByte(), (content.size shr 8).toByte(), content.size.toByte()) + content
    }
    private fun int(value: Int) = tlv(0x02, if (value in 0..127) byteArrayOf(value.toByte())
        else byteArrayOf((value ushr 24).toByte(), (value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte()))
    private fun oid(vararg arcs: Int): ByteArray {
        val body = mutableListOf((arcs[0] * 40 + arcs[1]).toByte())
        arcs.drop(2).forEach { arc -> if (arc < 128) body += arc.toByte() else { body += (0x80 or (arc shr 7)).toByte(); body += (arc and 0x7f).toByte() } }
        return tlv(0x06, body.toByteArray())
    }
    private fun seq(vararg parts: ByteArray) = tlv(0x30, parts.fold(ByteArray(0)) { a, b -> a + b })
    private fun response(id: Int, vararg bindings: ByteArray, status: Int = 0, version: Int = 1, pduTag: Int = 0xA2, communityBytes: ByteArray = community) =
        seq(int(version), tlv(0x04, communityBytes), tlv(pduTag, int(id) + int(status) + int(0) + seq(*bindings)))
    private fun text(value: String) = tlv(0x04, value.encodeToByteArray())
    private val descr = intArrayOf(1, 3, 6, 1, 2, 1, 1, 1, 0)
    private val name = intArrayOf(1, 3, 6, 1, 2, 1, 1, 5, 0)

    @Test fun snmpRequestIsCanonicalBer() {
        val request = encodeSnmpGet(community, 0x1234, listOf(SNMP_SYS_DESCR, SNMP_SYS_NAME))
        val expected = seq(int(1), tlv(0x04, community), tlv(0xA0, tlv(0x02, byteArrayOf(0x12, 0x34)) + int(0) + int(0) +
            seq(seq(oid(*descr), tlv(0x05, ByteArray(0))), seq(oid(*name), tlv(0x05, ByteArray(0))))))
        assertContentEquals(expected, request)
        // Minimal two's complement: 128 needs a leading zero byte, 0x7f does not.
        assertContentEquals(byteArrayOf(0x02, 0x02, 0x00, 0x80.toByte()), encodeSnmpGet(community, 128, listOf(SNMP_SYS_NAME)).copyOfRange(19, 23))
    }

    @Test fun snmpValidResponse() {
        val packet = response(77, seq(oid(*descr), text("RouterOS RB5009 \u0007")), seq(oid(*name), text("gw-lab")))
        val parsed = assertNotNull(parseSnmpResponse(packet, packet.size, community, 77))
        assertEquals(0, parsed.errorStatus)
        assertEquals(listOf(SnmpVarBind(SNMP_SYS_DESCR, "RouterOS RB5009"), SnmpVarBind(SNMP_SYS_NAME, "gw-lab")), parsed.varBinds)
        // noSuchObject [80] is a value without text, not an error.
        val missing = response(77, seq(oid(*name), tlv(0x80, ByteArray(0))))
        assertEquals(listOf(SnmpVarBind(SNMP_SYS_NAME, null)), parseSnmpResponse(missing, missing.size, community, 77)!!.varBinds)
        // Long form length (0x81) is accepted.
        val long = response(77, seq(oid(*descr), text("x".repeat(200))))
        assertEquals("x".repeat(200), parseSnmpResponse(long, long.size, community, 77)!!.varBinds.single().text)
    }

    @Test fun snmpForeignOrWrongResponsesAreRejected() {
        val binding = seq(oid(*name), text("gw"))
        assertNull(parseSnmpResponse(response(78, binding), response(78, binding).size, community, 77), "request id")
        assertNull(response(77, binding, communityBytes = "other".encodeToByteArray()).let { parseSnmpResponse(it, it.size, community, 77) }, "community")
        assertNull(response(77, binding, version = 0).let { parseSnmpResponse(it, it.size, community, 77) }, "v1")
        assertNull(response(77, binding, pduTag = 0xA0).let { parseSnmpResponse(it, it.size, community, 77) }, "GetRequest echo")
        val good = response(77, binding)
        assertNull(parseSnmpResponse(good + byteArrayOf(0), good.size + 1, community, 77), "trailing byte")
    }

    @Test fun snmpTruncatedTooLongAndDeepInputFailClosed() {
        val good = response(77, seq(oid(*descr), text("RouterOS")))
        for (length in 0 until good.size) assertNull(parseSnmpResponse(good, length, community, 77), "truncated $length")
        assertNull(parseSnmpResponse(good, good.size + 1, community, 77), "length beyond array")
        val huge = response(77, seq(oid(*descr), text("y".repeat(SNMP_MAX_DATAGRAM_BYTES))))
        assertTrue(huge.size > SNMP_MAX_DATAGRAM_BYTES)
        assertNull(parseSnmpResponse(huge, huge.size, community, 77), "over the datagram limit")
        // Indefinite length and a length field of 3 bytes.
        assertNull(parseSnmpResponse(byteArrayOf(0x30, 0x80.toByte(), 0, 0), 4, community, 77))
        assertNull(parseSnmpResponse(byteArrayOf(0x30, 0x83.toByte(), 0, 0, 1, 0), 6, community, 77))
        // Deeply nested constructed value: rejected without recursion over the data.
        var nested = text("deep")
        repeat(500) { nested = seq(nested) }
        val deep = response(77, seq(oid(*descr), nested))
        assertNull(parseSnmpResponse(deep, minOf(deep.size, deep.size), community, 77))
        var deepMessage = good
        repeat(2000) { deepMessage = byteArrayOf(0x30, 0x82.toByte(), (deepMessage.size shr 8).toByte(), deepMessage.size.toByte()) + deepMessage.take(0xffff).toByteArray() }
        assertNull(parseSnmpResponse(deepMessage, deepMessage.size, community, 77))
        // Element claiming more than its parent.
        val lying = good.copyOf().also { it[it.size - 9] = 0x7f }
        assertNull(parseSnmpResponse(lying, lying.size, community, 77))
    }

    // --- NTP ---------------------------------------------------------------------------------
    private val nonce = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
    private fun ntpReply(stratum: Int, refId: ByteArray, mode: Int = 4, version: Int = 4, leap: Int = 0, origin: ByteArray = nonce, size: Int = 48) =
        ByteArray(size).also {
            it[0] = ((leap shl 6) or (version shl 3) or mode).toByte(); it[1] = stratum.toByte()
            refId.copyInto(it, 12); origin.copyInto(it, 24)
        }

    @Test fun ntpRequestAndValidReplies() {
        val request = ntpRequest(nonce)
        assertEquals(48, request.size); assertEquals(0x23, request[0].toInt())
        assertContentEquals(nonce, request.copyOfRange(40, 48))
        assertEquals(NtpReply(4, 2, false, NtpReferenceKind.UPSTREAM_ADDRESS, "192.0.2.1"),
            parseNtpReply(ntpReply(2, byteArrayOf(192.toByte(), 0, 2, 1)), 48, nonce))
        assertEquals(NtpReply(4, 1, false, NtpReferenceKind.SOURCE, "GPS"), parseNtpReply(ntpReply(1, "GPS\u0000".encodeToByteArray()), 48, nonce))
        assertEquals(NtpReferenceKind.KISS_CODE to "RATE", parseNtpReply(ntpReply(0, "RATE".encodeToByteArray()), 48, nonce)!!.let { it.referenceKind to it.reference })
        val unsynced = parseNtpReply(ntpReply(16, ByteArray(4), leap = 3), 48, nonce)!!
        assertTrue(unsynced.leapUnsynchronized); assertNull(unsynced.reference)
        assertNull(parseNtpReply(ntpReply(1, byteArrayOf(1, 2, 3, 4)), 48, nonce)!!.reference, "non-printable code")
        assertNotNull(parseNtpReply(ntpReply(2, ByteArray(4), size = 68), 68, nonce), "extension/MAC allowed")
    }

    @Test fun ntpForeignShortAndLongRepliesAreRejected() {
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4), mode = 3), 48, nonce), "client echo")
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4), mode = 5), 48, nonce), "broadcast")
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4), version = 0), 48, nonce))
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4), origin = ByteArray(8)), 48, nonce), "other origin")
        assertNull(parseNtpReply(ntpReply(17, ByteArray(4)), 48, nonce), "reserved stratum")
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4)), 47, nonce), "truncated")
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4)), 49, nonce), "beyond array")
        assertNull(parseNtpReply(ntpReply(2, ByteArray(4), size = NTP_MAX_DATAGRAM_BYTES + 1), NTP_MAX_DATAGRAM_BYTES + 1, nonce), "too long")
    }

    // --- version.bind ------------------------------------------------------------------------
    private fun dnsReply(id: Int, rcode: Int = 0, txt: List<String> = listOf("9.18.0-lab"), qname: List<String> = listOf("version", "bind"), klass: Int = 3, qr: Boolean = true): ByteArray {
        val question = qname.flatMap { listOf(it.length.toByte()) + it.encodeToByteArray().toList() }.toByteArray() + byteArrayOf(0, 0, 16, 0, klass.toByte())
        val answer = if (txt.isEmpty()) ByteArray(0) else {
            val data = txt.flatMap { listOf(it.length.toByte()) + it.encodeToByteArray().toList() }.toByteArray()
            byteArrayOf(0xC0.toByte(), 12, 0, 16, 0, klass.toByte(), 0, 0, 0, 0, 0, data.size.toByte()) + data
        }
        val flags = (if (qr) 0x8000 else 0) or rcode
        return byteArrayOf((id shr 8).toByte(), id.toByte(), (flags shr 8).toByte(), flags.toByte(), 0, 1, 0, if (txt.isEmpty()) 0 else 1, 0, 0, 0, 0) + question + answer
    }

    @Test fun versionBindQueryAndReplies() {
        val query = versionBindQuery(0x0102)
        val parsed = parseDnsMessage(query)!!
        assertEquals(DNS_CLASS_CH, parsed.questions.single().dnsClass)
        assertEquals(DNS_TYPE_TXT, parsed.questions.single().type)
        assertEquals("version.bind", parsed.questions.single().name.text)
        assertEquals(VersionBindReply(0, "9.18.0-lab"), dnsReply(0x0102).let { parseVersionBind(it, it.size, 0x0102) })
        assertEquals(VersionBindReply(0, "ab"), dnsReply(0x0102, txt = listOf("a", "b")).let { parseVersionBind(it, it.size, 0x0102) })
        assertEquals(VersionBindReply(5, null), dnsReply(0x0102, rcode = 5, txt = emptyList()).let { parseVersionBind(it, it.size, 0x0102) })
        assertNull(dnsReply(0x0103).let { parseVersionBind(it, it.size, 0x0102) }, "other id")
        assertNull(dnsReply(0x0102, qr = false).let { parseVersionBind(it, it.size, 0x0102) }, "query, not response")
        assertNull(dnsReply(0x0102, qname = listOf("version", "server")).let { parseVersionBind(it, it.size, 0x0102) }, "other question")
        assertEquals(VersionBindReply(0, null), dnsReply(0x0102, klass = 1).let { parseVersionBind(it, it.size, 0x0102) }, "IN answer is ignored")
        val good = dnsReply(0x0102)
        for (length in 0 until good.size) assertNull(parseVersionBind(good, length, 0x0102), "truncated $length")
        assertNull(parseVersionBind(ByteArray(DNS_MAX_DATAGRAM_BYTES + 1), DNS_MAX_DATAGRAM_BYTES + 1, 0), "too long")
        // Compression loop in the question name: a forward/self pointer is refused by the codec.
        val loop = good.copyOf().also { it[12] = 0xC0.toByte(); it[13] = 12 }
        assertNull(parseVersionBind(loop, loop.size, 0x0102))
    }

    // --- Orchestration -------------------------------------------------------------------------
    @Test fun probesRetryOnceSkipWithoutCommunityAndReportClosedPorts() = runTest {
        val sent = mutableMapOf<Int, Int>()
        val ports = UdpServicePorts(16161, 11123, 10053)
        val exchange = UdpExchange { port, payload, timeout, accept ->
            assertEquals(UDP_PROBE_TIMEOUT_MS, timeout)
            val attempt = (sent[port] ?: 0) + 1
            sent[port] = attempt
            when (port) {
                // NTP answers the second attempt only; a garbage datagram is not accepted.
                11123 -> if (attempt == 1) { assertFalse(accept(ByteArray(48), 48)); UdpReply.Timeout } else {
                    val reply = ntpReply(3, byteArrayOf(10, 0, 0, 1), origin = payload.copyOfRange(40, 48))
                    assertTrue(accept(reply, reply.size)); UdpReply.Data(reply)
                }
                10053 -> UdpReply.Refused
                else -> error("SNMP must not be sent without a community")
            }
        }
        val result = probeUdpServices(exchange, community = ByteArray(0), dnsAllowed = true, randomBytes = { ByteArray(it) { 9 } }, ports = ports)
        assertEquals(UdpProbeOutcome.SKIPPED, result.snmp.outcome)
        assertEquals(UdpProbeOutcome.OK, result.ntp.outcome)
        assertEquals("10.0.0.1", result.ntp.reply!!.reference)
        assertEquals(UdpProbeOutcome.CLOSED, result.dns.outcome)
        assertEquals(mapOf(11123 to 2, 10053 to 1), sent)

        val silent = probeUdpServices({ _, _, _, _ -> UdpReply.Timeout }, community, dnsAllowed = false, randomBytes = { ByteArray(it) }, ports = ports)
        assertEquals(listOf(UdpProbeOutcome.NO_REPLY, UdpProbeOutcome.NO_REPLY, UdpProbeOutcome.SKIPPED),
            listOf(silent.snmp.outcome, silent.ntp.outcome, silent.dns.outcome))
    }

    @Test fun snmpErrorStatusIsAnError() = runTest {
        val exchange = UdpExchange { port, payload, _, _ ->
            if (port != 161) return@UdpExchange UdpReply.Timeout
            // Echo the request ID from the request: SEQUENCE{INT 1, OCTETS community, A0{INT id ...}}.
            val idOffset = 2 + 3 + 2 + community.size + 2
            val idLength = payload[idOffset + 1].toInt()
            val id = (0 until idLength).fold(0) { v, i -> (v shl 8) or (payload[idOffset + 2 + i].toInt() and 0xff) }
            UdpReply.Data(response(id, seq(oid(*name), tlv(0x05, ByteArray(0))), status = 5))
        }
        val result = probeUdpServices(exchange, community, dnsAllowed = false, randomBytes = { ByteArray(it) { 3 } })
        assertEquals(SnmpProbeResult(UdpProbeOutcome.ERROR, errorStatus = 5), result.snmp)
    }

    @Test fun dnsProbeOnlyForKnownDnsHosts() {
        val info = LanNetworkInfo("wlan0", "192.168.1.30", 24, emptyList(), listOf("192.168.1.1", "fd00::1"), null, true, null, 0, emptyList())
        assertTrue(lanDnsProbeAllowed("192.168.1.1", info, emptyList()))
        assertFalse(lanDnsProbeAllowed("192.168.1.20", info, emptyList()))
        assertTrue(lanDnsProbeAllowed("192.168.1.20", info, listOf(OpenPort(53))))
        assertFalse(lanDnsProbeAllowed("192.168.1.20", null, listOf(OpenPort(80))))
    }
}
