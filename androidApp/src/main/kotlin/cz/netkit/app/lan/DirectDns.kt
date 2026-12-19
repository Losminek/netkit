package cz.netkit.app.lan

import cz.netkit.app.R
import cz.netkit.shared.lan.*
import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.*
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** null delegates to the network resolver, including its existing split-DNS comparison. */
internal fun selectedRecordServer(value: String): String? {
    if (value.isBlank()) return null
    return lanNumericAddress(value)?.text ?: throw DiagnosticFailure(R.string.lan73_bad_server)
}

internal data class DirectDnsResult(val reply: RecordReply, val transport: String, val elapsedMs: Long)

internal suspend fun directDns(route: ToolRoute, server: String, name: String, type: RecordType): DirectDnsResult =
    exchangeDns(InetSocketAddress(toolInetAddress(server, route.interfaceName), 53), name, type,
        route.network::bindSocket, route.network::bindSocket)

private val dnsRandom = SecureRandom()

/** Closing the socket interrupts receive/read. A late IOException cannot replace cancellation. */
private suspend fun <T> dnsIo(socket: Closeable, block: () -> T): T = socket.use {
    withContext(Dispatchers.IO) {
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { socket.close() }
            if (continuation.isActive) continuation.resumeWith(runCatching(block))
        }
    }
}

/** One deadline covers both connected sockets, including partial TCP frames. */
internal suspend fun exchangeDns(endpoint: InetSocketAddress, name: String, type: RecordType,
    bindUdp: (DatagramSocket) -> Unit, bindTcp: (Socket) -> Unit, timeoutMs: Long = 5000): DirectDnsResult {
    val question = DnsQuestion(if (name == ".") DnsName(emptyList()) else requireNotNull(dnsName(name)), type.code)
    val id = dnsRandom.nextInt(65536)
    val query = encodeDnsQuery(id, listOf(question)).also { it[2] = 1 }
    val start = System.nanoTime()
    fun result(bytes: ByteArray, transport: String): DirectDnsResult {
        val reply = parseRecordReply(bytes) ?: throw DiagnosticFailure(R.string.diag_bad_dns)
        return DirectDnsResult(reply, transport, (System.nanoTime() - start) / 1_000_000)
    }
    try {
        return withTimeoutOrNull(timeoutMs) {
            val udp = DatagramSocket(null)
            val answer = dnsIo(udp) {
                bindUdp(udp)
                udp.connect(endpoint)
                udp.send(DatagramPacket(query, query.size))
                // One extra byte distinguishes an oversized datagram from an exact fit.
                val packet = DatagramPacket(ByteArray(4097), 4097)
                var bytes: ByteArray
                do {
                    packet.length = packet.data.size
                    udp.receive(packet)
                    bytes = packet.data.copyOf(packet.length)
                } while (packet.socketAddress != endpoint || !matchesRecordQuestion(bytes, id, question))
                if (bytes.size > 4096) throw DiagnosticFailure(R.string.diag_bad_dns)
                bytes
            }
            if (answer[2].toInt() and 2 == 0) return@withTimeoutOrNull result(answer, "UDP")
            val tcp = Socket()
            dnsIo(tcp) {
                bindTcp(tcp)
                tcp.connect(endpoint, timeoutMs.toInt())
                DataOutputStream(tcp.getOutputStream()).apply { writeShort(query.size); write(query); flush() }
                val input = DataInputStream(tcp.getInputStream())
                var bytes: ByteArray
                do {
                    bytes = ByteArray(input.readUnsignedShort())
                    input.readFully(bytes)
                } while (!matchesRecordQuestion(bytes, id, question))
                if (bytes[2].toInt() and 2 != 0) throw DiagnosticFailure(R.string.diag_bad_dns)
                result(bytes, "TCP")
            }
        } ?: throw DiagnosticFailure(R.string.lan_dns_timeout)
    } catch (_: PortUnreachableException) { throw DiagnosticFailure(R.string.lan73_dns_refused)
    } catch (_: ConnectException) { throw DiagnosticFailure(R.string.lan73_dns_refused)
    } catch (_: SocketTimeoutException) { throw DiagnosticFailure(R.string.lan_dns_timeout)
    } catch (_: EOFException) { throw DiagnosticFailure(R.string.diag_bad_dns) }
}
