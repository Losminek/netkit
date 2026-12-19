package cz.netkit.app.wol

import android.content.Context
import android.net.ConnectivityManager
import cz.netkit.app.lan.LanBackend
import cz.netkit.app.lan.ToolRoute
import cz.netkit.shared.lan.ProbeStatus
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.wol.WakeProbeStatus
import cz.netkit.shared.wol.WakeProber
import cz.netkit.shared.wol.WifiNetworkHandle
import cz.netkit.shared.wol.WolVpnHandle
import java.net.Inet4Address
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

/** DNS, TCP and ICMP all use the exact network handle selected before the magic packets. */
class AndroidWakeProber(context: Context) : WakeProber {
    private val backend = LanBackend(context)
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    override suspend fun probe(network: WifiNetworkHandle, host: String, port: Int?): WakeProbeStatus = try { withTimeout(4500) {
        val selected = network.androidNetwork()
        val route = if (network is WolVpnHandle) {
            backend.activeNetwork()?.takeIf { it.network == selected && it.kind == NetKind.VPN }?.let { ToolRoute.active(it, null) }
        } else {
            backend.wifi()?.takeIf { it.network == selected }?.let { ToolRoute.wifi(it) }
        } ?: return@withTimeout WakeProbeStatus.UNAVAILABLE
        try {
            val target = backend.resolve(route, host).firstOrNull { it is Inet4Address }
                ?: return@withTimeout WakeProbeStatus.UNAVAILABLE
            if (network is WolVpnHandle) manager.checkWolVpnRoute(network, target)
            val address = target.hostAddress ?: return@withTimeout WakeProbeStatus.UNAVAILABLE
            if (port == null) {
                if (backend.ping(route, address, 1500).milliseconds != null) WakeProbeStatus.RESPONDS else WakeProbeStatus.NO_RESPONSE
            } else when (backend.tcpProbe(route, address, port, 1500).status) {
                ProbeStatus.OPEN, ProbeStatus.REFUSED -> WakeProbeStatus.RESPONDS
                ProbeStatus.TIMEOUT -> WakeProbeStatus.NO_RESPONSE
                ProbeStatus.ERROR -> WakeProbeStatus.UNAVAILABLE
            }
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { WakeProbeStatus.UNAVAILABLE }
    } } catch (e: TimeoutCancellationException) {
        currentCoroutineContext().ensureActive()
        WakeProbeStatus.UNAVAILABLE
    }
}
