package cz.netkit.app.wol

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.NetworkCapabilities
import android.net.RouteInfo
import android.os.Build
import android.os.CancellationSignal
import cz.netkit.shared.wol.GuardedPacketSender
import cz.netkit.shared.wol.Ipv4Address
import cz.netkit.shared.wol.NetworkInfoProvider
import cz.netkit.shared.wol.PacketSendException
import cz.netkit.shared.wol.SendFailure
import cz.netkit.shared.wol.WifiNetworkHandle
import cz.netkit.shared.wol.WifiNetworkInfo
import cz.netkit.shared.wol.WolVpnHandle
import cz.netkit.shared.wol.WolVpnRouting
import cz.netkit.shared.wol.parseIpv4
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

internal data class AndroidWifiHandle(val network: Network) : WifiNetworkHandle

private class AndroidVpnHandle(val network: Network, val routes: List<RouteInfo>) : WolVpnHandle {
    override fun covers(address: Ipv4Address) = routes.covers(requireNotNull(ipv4Literal(address.toString())))
}

// A more specific excluded/unreachable prefix must win over the default VPN route.
private fun List<RouteInfo>.covers(address: InetAddress): Boolean {
    if (isEmpty()) return true
    val best = filter { it.matches(address) }.maxByOrNull { it.destination.prefixLength } ?: return false
    return Build.VERSION.SDK_INT < 33 || best.type == RouteInfo.RTN_UNICAST
}

internal fun ConnectivityManager.checkWolVpnRoute(network: WolVpnHandle, address: InetAddress) {
    val link = getLinkProperties(network.androidNetwork()) ?: throw PacketSendException(SendFailure.NETWORK_LOST)
    if (!link.routes.covers(address)) throw PacketSendException(SendFailure.NO_VPN_ROUTE)
}

class AndroidNetworkInfoProvider(context: Context) : NetworkInfoProvider, WolVpnRouting {
    override val vpnRouting: WolVpnRouting get() = this
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val udp = AndroidUdpPlatform(context)

    override suspend fun activeVpn(): WolVpnHandle? = withContext(Dispatchers.IO) {
        val network = manager.activeNetwork ?: return@withContext null
        val capabilities = manager.getNetworkCapabilities(network) ?: throw PacketSendException(SendFailure.NETWORK_LOST)
        if (!capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@withContext null
        val link = manager.getLinkProperties(network) ?: throw PacketSendException(SendFailure.NETWORK_LOST)
        AndroidVpnHandle(network, link.routes)
    }

    override suspend fun resolveIpv4(network: WifiNetworkHandle, host: String): Ipv4Address = withContext(Dispatchers.IO) {
        if (network !is WolVpnHandle && activeVpn() != null) throw PacketSendException(SendFailure.NETWORK_LOST)
        udp.checkNetwork(network)
        val address = try {
            udp.resolve(network, host)
        } catch (e: CancellationException) { throw e
        } catch (e: Exception) {
            udp.checkNetwork(network)
            throw PacketSendException(SendFailure.DNS, e)
        }
        udp.checkNetwork(network)
        requireNotNull(address.hostAddress?.let(::parseIpv4))
    }

    @Suppress("DEPRECATION") // Available Wi-Fi may differ from the default cellular network.
    override suspend fun currentWifi(): WifiNetworkInfo? = withContext(Dispatchers.IO) {
        val networks = (listOfNotNull(manager.activeNetwork) + manager.allNetworks.toList()).distinct()
        val choices = networks.map { network ->
            val capabilities = manager.getNetworkCapabilities(network)
            NetworkChoice(network, capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true,
                capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true)
        }
        val network = selectWifi(choices) ?: return@withContext null
        val address = manager.getLinkProperties(network)?.linkAddresses?.firstOrNull { it.address is Inet4Address }
        WifiNetworkInfo(AndroidWifiHandle(network), address?.address?.hostAddress, address?.prefixLength)
    }
}

class AndroidPacketSender(context: Context) : GuardedPacketSender by BoundPacketSender(AndroidUdpPlatform(context))

private class AndroidUdpPlatform(context: Context) : UdpPlatform {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    override fun isWifi(network: WifiNetworkHandle): Boolean {
        val capabilities = manager.getNetworkCapabilities(network.androidNetwork()) ?: return false
        return selectWifi(listOf(NetworkChoice(network,
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)))) != null
    }

    override fun isActiveVpn(network: WolVpnHandle): Boolean {
        val selected = network.androidNetwork()
        return manager.activeNetwork == selected &&
            manager.getNetworkCapabilities(selected)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    override fun checkVpnRoute(network: WolVpnHandle, address: InetAddress) = manager.checkWolVpnRoute(network, address)

    override suspend fun resolve(network: WifiNetworkHandle, host: String): InetAddress = suspendCancellableCoroutine { cont ->
        val cancellation = CancellationSignal()
        cont.invokeOnCancellation { cancellation.cancel() }
        DnsResolver.getInstance().query(
            network.androidNetwork(), host, DnsResolver.TYPE_A, DnsResolver.FLAG_EMPTY,
            Executor { it.run() }, cancellation,
            object : DnsResolver.Callback<List<InetAddress>> {
                override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                    try { cont.resume(dnsIpv4Answer(answer, rcode))
                    } catch (error: IOException) { cont.resumeWithException(error) }
                }
                override fun onError(error: DnsResolver.DnsException) { cont.resumeWithException(error) }
            },
        )
    }

    override fun openSocket(): UdpSocket = object : UdpSocket {
        private val socket = DatagramSocket()
        override fun enableBroadcast() { socket.broadcast = true }
        override fun bind(network: WifiNetworkHandle) { network.androidNetwork().bindSocket(socket) }
        override fun send(target: InetAddress, port: Int, payload: ByteArray) {
            socket.send(DatagramPacket(payload, payload.size, target, port))
        }
        override fun close() { socket.close() }
    }
}
internal fun WifiNetworkHandle.androidNetwork(): Network = when (this) {
    is AndroidWifiHandle -> network
    is AndroidVpnHandle -> network
    else -> throw IOException("Invalid WoL network handle")
}
