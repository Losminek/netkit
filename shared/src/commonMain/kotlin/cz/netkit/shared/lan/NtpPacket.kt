package cz.netkit.shared.lan

/*
 * NTP client request and server reply (zadání 39 §2.4, RFC 5905 §7.3): only stratum, reference ID
 * and leap state are shown; no clock is set. The reply is untrusted and bounded.
 */

const val NTP_PACKET_BYTES = 48
/** Header plus extension fields/MAC; anything longer is rejected as a whole. */
const val NTP_MAX_DATAGRAM_BYTES = 1024

/** How the reference ID is to be read, which depends on the stratum (RFC 5905 §7.3). */
enum class NtpReferenceKind { KISS_CODE, SOURCE, UPSTREAM_ADDRESS, NONE }

/**
 * @property stratum 0 = kiss-o'-death, 1 = primary, 2–15 secondary, 16 = unsynchronized.
 * @property reference ASCII code (stratum 0/1, printable only) or dotted IPv4 of the upstream
 *   (stratum 2–15; for an IPv6 upstream the server puts a hash there, which reads like IPv4).
 */
data class NtpReply(val version: Int, val stratum: Int, val leapUnsynchronized: Boolean, val referenceKind: NtpReferenceKind, val reference: String?)

/** Mode 3 (client), version 4; the 8-byte [transmit] nonce must come back as the origin timestamp. */
fun ntpRequest(transmit: ByteArray): ByteArray {
    require(transmit.size == 8)
    return ByteArray(NTP_PACKET_BYTES).also {
        it[0] = 0x23 // LI 0, VN 4, mode 3
        transmit.copyInto(it, 40)
    }
}

/** Server (mode 4) reply to [transmit]; null for a short/long datagram, other modes or a foreign origin. */
fun parseNtpReply(packet: ByteArray, length: Int, transmit: ByteArray): NtpReply? {
    if (transmit.size != 8 || length < NTP_PACKET_BYTES || length > packet.size || length > NTP_MAX_DATAGRAM_BYTES) return null
    val first = packet[0].toInt() and 0xff
    val mode = first and 7
    val version = (first shr 3) and 7
    if (mode != 4 || version !in 1..4) return null
    if ((0 until 8).any { packet[24 + it] != transmit[it] }) return null
    val stratum = packet[1].toInt() and 0xff
    if (stratum > 16) return null
    val id = packet.copyOfRange(12, 16)
    fun ascii(): String? = id.takeWhile { it != 0.toByte() }.map { it.toInt() and 0xff }
        .takeIf { codes -> codes.isNotEmpty() && codes.all { it in 0x20..0x7e } }?.joinToString("") { it.toChar().toString() }
    val (kind, reference) = when (stratum) {
        0 -> NtpReferenceKind.KISS_CODE to ascii()
        1 -> NtpReferenceKind.SOURCE to ascii()
        16 -> NtpReferenceKind.NONE to null
        else -> NtpReferenceKind.UPSTREAM_ADDRESS to id.joinToString(".") { (it.toInt() and 0xff).toString() }
    }
    return NtpReply(version, stratum, first shr 6 == 3, kind, reference)
}
