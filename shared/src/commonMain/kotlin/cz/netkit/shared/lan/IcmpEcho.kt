package cz.netkit.shared.lan

/**
 * Match an IPv4 ICMP datagram reply without an IP header. Linux ping sockets own
 * identifier/checksum; sequence and the entire nonce payload must match our request.
 */
fun matchesIcmpEchoReply(request: ByteArray, reply: ByteArray, receivedBytes: Int): Boolean =
    matchesIcmpEchoReply(request, reply, receivedBytes, allowEmptyPayload = false)

/** With an explicitly empty payload the connected ping socket and randomized sequence identify the reply. */
fun matchesIcmpEchoReply(request: ByteArray, reply: ByteArray, receivedBytes: Int, allowEmptyPayload: Boolean): Boolean {
    val minimum = if (allowEmptyPayload) 8 else 9
    if (request.size < minimum || request[0] != 8.toByte() || request[1] != 0.toByte()) return false
    if (receivedBytes != request.size || receivedBytes > reply.size) return false
    if (reply[0] != 0.toByte() || reply[1] != 0.toByte()) return false
    return (6 until request.size).all { reply[it] == request[it] }
}

/** ICMPv6 Echo Request type (RFC 4443 4.1). */
const val ICMPV6_ECHO_REQUEST = 128
/** ICMPv6 Echo Reply type (RFC 4443 4.2). */
const val ICMPV6_ECHO_REPLY = 129

/**
 * ICMPv6 variant of [matchesIcmpEchoReply] for an `IPPROTO_ICMPV6` datagram (ping) socket: the
 * kernel owns identifier and checksum; type 129/code 0, same length, and sequence + payload
 * equal to our type 128 request.
 */
fun matchesIcmpv6EchoReply(request: ByteArray, reply: ByteArray, receivedBytes: Int, allowEmptyPayload: Boolean = false): Boolean {
    val minimum = if (allowEmptyPayload) 8 else 9
    if (request.size < minimum || request[0] != ICMPV6_ECHO_REQUEST.toByte() || request[1] != 0.toByte()) return false
    if (receivedBytes != request.size || receivedBytes > reply.size) return false
    if (reply[0] != ICMPV6_ECHO_REPLY.toByte() || reply[1] != 0.toByte()) return false
    return (6 until request.size).all { reply[it] == request[it] }
}
