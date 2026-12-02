package cz.netkit.shared.lan

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class Icmpv6EchoTest {
    private fun request() = ByteArray(24) { (it * 5).toByte() }.apply { this[0] = ICMPV6_ECHO_REQUEST.toByte(); this[1] = 0 }
    private fun reply(request: ByteArray) = request.copyOf().apply { this[0] = ICMPV6_ECHO_REPLY.toByte() }

    @Test fun replyMatchesDespiteKernelIdentifierAndChecksum() {
        val request = request()
        val response = reply(request).copyOf(64)
        for (index in 2..5) response[index] = (response[index] + 3).toByte()
        assertTrue(matchesIcmpv6EchoReply(request, response, request.size))
    }
    @Test fun ipv4TypesWrongBytesAndLengthsDoNotMatch() {
        val request = request()
        assertFalse(matchesIcmpv6EchoReply(request, request, request.size)) // own request (type 128)
        assertFalse(matchesIcmpv6EchoReply(request, reply(request).apply { this[0] = 0 }, request.size)) // IPv4 echo reply type
        for (index in listOf(1) + (6 until request.size)) {
            val response = reply(request); response[index] = (response[index] + 1).toByte()
            assertFalse(matchesIcmpv6EchoReply(request, response, request.size), "index=$index")
        }
        for (length in listOf(-1, 0, 8, 23, 25)) assertFalse(matchesIcmpv6EchoReply(request, reply(request).copyOf(64), length), "length=$length")
        assertFalse(matchesIcmpEchoReply(request, reply(request), request.size)) // IPv4 matcher never accepts ICMPv6
        val empty = ByteArray(8).apply { this[0] = ICMPV6_ECHO_REQUEST.toByte() }
        assertFalse(matchesIcmpv6EchoReply(empty, reply(empty), 8))
        assertTrue(matchesIcmpv6EchoReply(empty, reply(empty), 8, allowEmptyPayload = true))
    }
}
