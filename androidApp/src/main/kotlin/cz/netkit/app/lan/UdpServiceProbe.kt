package cz.netkit.app.lan

import cz.netkit.shared.lan.UdpExchange
import cz.netkit.shared.lan.UdpReply
import cz.netkit.shared.lan.UdpServicePorts
import cz.netkit.shared.lan.UdpServicesResult
import cz.netkit.shared.lan.probeUdpServices
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.PortUnreachableException
import java.net.SocketAddress
import java.net.SocketTimeoutException
import java.security.SecureRandom
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine

/** Largest datagram read; the parsers apply their own, smaller limits (SNMP 4096, NTP 1024, DNS 9000). */
private const val UDP_RECEIVE_BYTES = 9_001

/**
 * One connected UDP socket per attempt to the fixed [target] (zadání 39 §2.4). [bind] attaches
 * it to the Wi-Fi network before connect; [check] runs before sending (Wi-Fi still the same).
 * A connected socket only receives from the target and reports ICMP port unreachable as
 * [PortUnreachableException]. The blocking work runs on an IO thread; cancellation closes the
 * socket at once (revize 39/1), which wakes a blocked `receive` instead of waiting for its timeout.
 */
internal class DatagramUdpExchange(
    private val target: InetAddress,
    private val bind: (DatagramSocket) -> Unit = {},
    private val check: () -> Unit = {},
    private val now: () -> Long = System::nanoTime,
) : UdpExchange {
    override suspend fun exchange(port: Int, payload: ByteArray, timeoutMs: Long, accept: (ByteArray, Int) -> Boolean): UdpReply {
        require(port in 1..65535 && timeoutMs in 1..5_000)
        return suspendCancellableCoroutine { cont ->
            val socket = DatagramSocket(null as SocketAddress?)
            cont.invokeOnCancellation { socket.close() }
            Dispatchers.IO.dispatch(EmptyCoroutineContext) {
                val result = try {
                    if (!cont.isActive) throw CancellationException()
                    Result.success(run(socket, port, payload, timeoutMs, accept))
                } catch (error: Throwable) { Result.failure(error)
                } finally { socket.close() }
                // After cancellation the closed socket's SocketException is not a result; resume is then ignored.
                if (cont.isActive) cont.resumeWith(result)
            }
        }
    }

    private fun run(socket: DatagramSocket, port: Int, payload: ByteArray, timeoutMs: Long, accept: (ByteArray, Int) -> Boolean): UdpReply {
        try {
            bind(socket)
            if (!socket.isBound) socket.bind(null)
            socket.connect(InetSocketAddress(target, port))
            check()
            socket.send(DatagramPacket(payload, payload.size))
            val deadline = now() + timeoutMs * 1_000_000L
            val buffer = ByteArray(UDP_RECEIVE_BYTES)
            while (true) {
                val remainingMs = (deadline - now()) / 1_000_000L
                if (remainingMs <= 0) return UdpReply.Timeout
                socket.soTimeout = remainingMs.toInt().coerceAtLeast(1)
                val packet = DatagramPacket(buffer, buffer.size)
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { return UdpReply.Timeout }
                val length = packet.length
                if (length >= UDP_RECEIVE_BYTES) continue // possibly truncated: never parse a partial datagram
                val bytes = buffer.copyOf(length)
                if (accept(bytes, length)) return UdpReply.Data(bytes)
            }
        } catch (_: PortUnreachableException) {
            return UdpReply.Refused
        }
    }
}

/** Android side of "Identifikovat služby": sockets bound to [wifi], target already checked by the caller. */
internal object UdpServiceProbe {
    private val random = SecureRandom()

    suspend fun identify(backend: LanBackend, wifi: LanWifi, address: String, community: ByteArray?, dnsAllowed: Boolean,
        ports: UdpServicePorts = UdpServicePorts()): UdpServicesResult {
        backend.checkWifi(wifi)
        val exchange = DatagramUdpExchange(toolInetAddress(address, wifi.interfaceName), bind = { wifi.network.bindSocket(it) },
            check = { backend.checkWifi(wifi) })
        return probeUdpServices(exchange, community, dnsAllowed, { size -> ByteArray(size).also(random::nextBytes) }, ports)
    }
}
