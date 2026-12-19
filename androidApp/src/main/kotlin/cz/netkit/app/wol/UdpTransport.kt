package cz.netkit.app.wol

import cz.netkit.shared.wol.PacketSendException
import cz.netkit.shared.wol.SendFailure
import cz.netkit.shared.wol.GuardedPacketSender
import cz.netkit.shared.wol.PacketWriteGuard
import cz.netkit.shared.wol.WifiNetworkHandle
import cz.netkit.shared.wol.WolVpnHandle
import cz.netkit.shared.wol.parseIpv4
import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.Inet4Address
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart

internal data class NetworkChoice<T>(val handle: T, val wifi: Boolean, val vpn: Boolean)

/** Preserve input order (active network first), never select VPN or mobile-only transport. */
internal fun <T> selectWifi(candidates: List<NetworkChoice<T>>): T? =
    candidates.firstOrNull { it.wifi && !it.vpn }?.handle

/** Numeric IPv4 only. Hostnames are resolved separately through the selected network. */
internal fun ipv4Literal(host: String): InetAddress? = parseIpv4(host)?.let {
    InetAddress.getByAddress(it.toString().split('.').map(String::toInt).map(Int::toByte).toByteArray())
}

internal fun dnsIpv4Answer(answer: List<InetAddress>, rcode: Int): InetAddress =
    answer.firstOrNull { it is Inet4Address && rcode == 0 }
        ?: throw IOException("No IPv4 DNS answer")

internal interface UdpSocket : Closeable {
    fun enableBroadcast()
    fun bind(network: WifiNetworkHandle)
    fun send(target: InetAddress, port: Int, payload: ByteArray)
}
internal interface UdpPlatform {
    fun isWifi(network: WifiNetworkHandle): Boolean
    fun isActiveVpn(network: WolVpnHandle): Boolean = false
    fun checkVpnRoute(network: WolVpnHandle, address: InetAddress) = Unit
    suspend fun resolve(network: WifiNetworkHandle, host: String): InetAddress
    fun openSocket(): UdpSocket
}

internal fun UdpPlatform.checkNetwork(network: WifiNetworkHandle) {
    val valid = if (network is WolVpnHandle) isActiveVpn(network) else isWifi(network)
    if (!valid) throw PacketSendException(SendFailure.NETWORK_LOST)
}

/** Testable orchestration; the Android adapter alone owns binder/DNS/socket API calls. */
internal class BoundPacketSender(
    private val platform: UdpPlatform,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val timeoutMillis: Long = 5_000,
) : GuardedPacketSender {
    override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) {
        sendUdp(network, host, port, payload) { write -> write(); true }
    }

    /**
     * DNS, socket open, broadcast and bind happen first; [guard] then decides and performs the write as
     * its last step (the widget does so inside its state transaction). False = the packet was skipped.
     */
    override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray,
        guard: PacketWriteGuard): Boolean {
        require(port in 1..65535)
        var written = false
        try {
            val completed = withTimeoutOrNull(timeoutMillis) {
                withContext(io) {
                    platform.checkNetwork(network)
                    val target = ipv4Literal(host) ?: try {
                        platform.resolve(network, host)
                    } catch (error: CancellationException) { throw error
                    } catch (error: Exception) {
                        platform.checkNetwork(network)
                        throw PacketSendException(SendFailure.DNS, error)
                    }
                    val socket = prepare(network)
                    try {
                        coroutineScope {
                            // Cancellation (timeout, stop) closes the socket, which aborts a blocked write.
                            // UNDISPATCHED: registered before the write starts, so it can never miss a cancellation.
                            val closer = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { socket.close() } }
                            try {
                                written = guard {
                                    platform.checkNetwork(network)
                                    if (network is WolVpnHandle) platform.checkVpnRoute(network, target)
                                    socket.send(target, port, payload)
                                }
                            } finally { closer.cancel() }
                        }
                    } finally { socket.close() }
                }
                true
            }
            if (completed != true) throw PacketSendException(SendFailure.TIMEOUT)
        } catch (error: IOException) {
            platform.checkNetwork(network)
            throw PacketSendException(SendFailure.IO, error)
        }
        return written
    }

    /** Opens, configures and binds the socket on [io]; cancellation closes it. */
    private suspend fun prepare(network: WifiNetworkHandle): UdpSocket =
        suspendCancellableCoroutine { cont ->
            val current = AtomicReference<UdpSocket?>()
            cont.invokeOnCancellation { current.getAndSet(null)?.close() }
            io.dispatch(EmptyCoroutineContext) {
                var socket: UdpSocket? = null
                try {
                    if (!cont.isActive) return@dispatch
                    socket = platform.openSocket().also(current::set)
                    platform.checkNetwork(network)
                    socket.enableBroadcast()
                    socket.bind(network)
                    val ready = socket
                    socket = null // handed over
                    cont.resume(ready) { _, _, _ -> ready.close() }
                } catch (error: Exception) { cont.resumeWithException(error)
                } finally { socket?.close() }
            }
        }
}
