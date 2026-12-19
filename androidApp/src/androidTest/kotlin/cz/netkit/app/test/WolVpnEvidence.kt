package cz.netkit.app.test

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.ConnectivityManager
import android.net.NetworkCapabilities.TRANSPORT_VPN
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.Process
import android.os.ResultReceiver
import cz.netkit.app.wol.AndroidNetworkInfoProvider
import cz.netkit.app.wol.AndroidPacketSender
import cz.netkit.app.wol.AndroidWakeProber
import cz.netkit.shared.lan.Ipv4Subnet
import cz.netkit.shared.wol.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val remote = "198.51.100.20"
private const val outside = "203.0.113.9"
private const val probePort = 40772
private val device = WolDevice("vpn-test", "Test", "02:00:00:12:34:56", TargetMode.CUSTOM,
    customTarget = remote, port = 40771, createdAt = 1, updatedAt = 1, allowVpn = true)
private val mac = byteArrayOf(2, 0, 0, 0x12, 0x34, 0x56)
private val magic = ByteArray(102) { i -> if (i < 6) -1 else mac[(i - 6) % mac.size] }

private fun IBinder.command(code: Int): Bundle {
    val request = Parcel.obtain()
    val reply = Parcel.obtain()
    try {
        check(transact(code, request, reply, 0))
        reply.readException()
        return requireNotNull(reply.readBundle())
    } finally {
        reply.recycle()
        request.recycle()
    }
}

// Read to EAGAIN after a bounded observation window. A dead service, EOF or malformed UDP fails the phase.
private suspend fun IBinder.capture(): List<Bundle> {
    delay(350)
    val packets = mutableListOf<Bundle>()
    repeat(128) {
        val frame = command(WolTestVpnService.READ)
        if (!frame.getBoolean("frame")) return packets
        packets.add(frame)
    }
    error("Capture exceeded frame budget")
}

private fun List<Bundle>.checkMagic(count: Int) {
    val udp = filter { it.containsKey("udp") }
    check(udp.size == count)
    for (packet in udp) {
        check(packet.getString("ip") == remote && packet.getInt("port") == device.port)
        check(magic.contentEquals(packet.getByteArray("udp")))
    }
}

private suspend fun withTestTunnel(context: Context, body: suspend (IBinder) -> Unit) {
    val ready = CompletableDeferred<IBinder>()
    val callback = object : ResultReceiver(null) {
        override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
            val control = resultData?.getBinder("vpn")
            if (resultCode == 0 && control != null) ready.complete(control)
            else ready.completeExceptionally(IllegalStateException("Test VPN bind failed"))
        }
    }
    val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, service: IBinder) = Unit
        override fun onServiceDisconnected(name: ComponentName) {
            ready.completeExceptionally(IllegalStateException("Test VPN disconnected"))
        }
    }
    val intent = Intent().setClassName("cz.netkit.app.test", WolTestVpnService.Control::class.java.name)
        .putExtra("ready", callback)
    check(context.bindService(intent, connection, Context.BIND_AUTO_CREATE))
    try {
        val control = withTimeout(8_000) { ready.await() }
        try {
            control.command(WolTestVpnService.OPEN)
            body(control)
        } finally {
            control.command(WolTestVpnService.CLOSE)
        }
    } finally {
        context.unbindService(connection)
    }
}

private suspend fun controllerSeries(app: Context, info: AndroidNetworkInfoProvider, sender: AndroidPacketSender) =
    coroutineScope {
        val probed = device.copy(probeEnabled = true, probeHost = remote, probePort = probePort, probeDelaySeconds = 3)
        val store = object : WolDeviceStore {
            override suspend fun load() = listOf(probed)
            override suspend fun save(devices: List<WolDevice>) = error("Unexpected store write")
        }
        val controller = WolController(store, info, sender, this, System::currentTimeMillis,
            { error("Unexpected new device") }, prober = AndroidWakeProber(app))
        check(!controller.state.first { !it.loading }.loadFailed)
        controller.wake(probed.id)
        val outcome = controller.state.first { probed.id in it.outcomes }.outcomes.getValue(probed.id)
        check(outcome.sent && outcome.viaVpn)
        val terminal = controller.state.first {
            val probe = it.probes[probed.id]
            probe != null && probe != WakeProbeStatus.WAITING
        }
        check(terminal.probes[probed.id] in setOf(WakeProbeStatus.NO_RESPONSE, WakeProbeStatus.UNAVAILABLE))
    }

internal suspend fun wolVpnEvidence(app: Context, wifiPort: Int, marker: (String) -> Unit, checkpoint: (String) -> Unit) =
    withContext(Dispatchers.IO) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val info = AndroidNetworkInfoProvider(app)
        val sender = AndroidPacketSender(app)
        check(Process.myUid() == app.packageManager.getPackageUid(WolTestVpnService.APP, 0))
        checkpoint("WOL_VPN_WIFI_SETUP")
        check(info.activeVpn() == null)
        val wifi = requireNotNull(info.currentWifi())
        val local = requireNotNull(wifi.ipv4)
        val subnet = requireNotNull(Ipv4Subnet.parse("$local/${wifi.prefixLength}"))
        check(!subnet.contains(remote) && !subnet.contains(outside))

        suspend fun wake(d: WolDevice) = sendWolWake(d, info, sender)
        suspend fun checkRejected(d: WolDevice, reason: SendFailure) {
            var writes = 0
            val result = sendWolWake(d, info, sender, writeGuard = { write ->
                write()
                writes++
                true
            })
            check(result == WolWakeResult.Failed(reason) && writes == 0)
        }

        fun checkWifi(result: WolWakeResult, target: WolDevice) {
            check(result is WolWakeResult.Sent && result.network.handle == wifi.handle &&
                result.host == target.customTarget && result.packets == target.repeatCount)
        }

        checkpoint("WOL_VPN_ESTABLISH")
        withTestTunnel(app) { tunnel ->
            withTimeout(8_000) {
                while (info.activeVpn() == null) delay(50)
            }
            val vpn = requireNotNull(cm.activeNetwork)
            fun checkActive() {
                check(cm.activeNetwork == vpn && cm.getNetworkCapabilities(vpn)?.hasTransport(TRANSPORT_VPN) == true)
                val link = requireNotNull(cm.getLinkProperties(vpn))
                check(link.linkAddresses.any { it.address.hostAddress == WolTestVpnService.ADDRESS })
                check(link.routes.any { it.destination.address.hostAddress == "198.51.100.0" && it.destination.prefixLength == 24 })
                check(link.routes.none { it.isDefaultRoute && it.destination.address is java.net.Inet4Address })
            }
            checkActive()
            checkpoint("WOL_VPN_TUNNEL")
            controllerSeries(app, info, sender)
            val packets = tunnel.capture()
            packets.checkMagic(device.repeatCount)
            fun isProbe(frame: Bundle) = frame.getBoolean("syn") && frame.getInt("port") == probePort && frame.getString("ip") == remote
            check(packets.takeWhile { !it.containsKey("udp") }.any(::isProbe))
            check(packets.drop(packets.indexOfLast { it.containsKey("udp") } + 1).any(::isProbe))
            marker("WOL_VPN:TUNNEL:PASS")

            checkpoint("WOL_VPN_NO_ROUTE")
            checkRejected(device.copy(customTarget = outside), SendFailure.NO_VPN_ROUTE)
            check(tunnel.capture().isEmpty())
            checkActive()
            marker("WOL_VPN:NO_ROUTE:PASS")

            checkpoint("WOL_VPN_LOCAL_WIFI")
            val wifiTarget = device.copy(customTarget = "10.0.2.2", port = wifiPort)
            check(wifiPort in 1..65535 && subnet.contains("10.0.2.2") && local != "10.0.2.2")
            checkWifi(wake(wifiTarget), wifiTarget)
            check(tunnel.capture().isEmpty())
            checkActive()
            marker("WOL_VPN:LOCAL_WIFI:PASS")

            checkpoint("WOL_VPN_OPT_OUT")
            val disabled = device.copy(allowVpn = false)
            checkWifi(wake(disabled), disabled)
            check(tunnel.capture().isEmpty())
            checkActive()
            marker("WOL_VPN:OPT_OUT:PASS")

            checkpoint("WOL_VPN_NETWORK_LOST")
            var writes = 0
            val lost = sendWolWake(device, info, sender, shouldContinue = {
                if (writes == 1) {
                    tunnel.capture().checkMagic(1)
                    tunnel.command(WolTestVpnService.CLOSE)
                    withTimeout(8_000) {
                        while (cm.activeNetwork == vpn || info.activeVpn() != null) delay(50)
                    }
                }
                true
            }, writeGuard = { write ->
                write()
                writes++
                true
            })
            check(lost == WolWakeResult.Failed(SendFailure.NETWORK_LOST) && writes == 1)
            marker("WOL_VPN:NETWORK_LOST:PASS")

            checkpoint("WOL_VPN_NO_VPN")
            check(info.currentWifi()?.handle == wifi.handle && info.activeVpn() == null)
            checkRejected(device, SendFailure.NO_VPN)
            marker("WOL_VPN:NO_VPN:PASS")
        }
    }
