package cz.netkit.app.diagnose

import android.app.Application
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import cz.netkit.app.lan.DnsFailure
import cz.netkit.app.lan.LookupCallback
import cz.netkit.app.lan.WifiIcmp
import cz.netkit.app.lan.WifiIcmp6
import cz.netkit.app.net.activeNetworkInfo
import cz.netkit.shared.diagnose.ConnectionFacts
import cz.netkit.shared.diagnose.PrivateDnsMode
import cz.netkit.shared.net.NetKind
import cz.netkit.shared.wifi.validRssiDbm
import java.net.Inet6Address
import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class DiagnosisViewModel(app: Application) : AndroidViewModel(app) {
    private val cm = app.getSystemService(ConnectivityManager::class.java)
    private val wifi = app.getSystemService(WifiManager::class.java)
    private val run = DiagnosisRun(viewModelScope, ::watchDefaultNetwork)
    internal val state = run.state
    private var expected: Network? = null

    internal fun start(target: String, name: String) {
        var captured = false
        run.start({ !captured || isCurrent() }) {
            val network = cm.activeNetwork
            expected = network
            captured = true
            // Register before sending any probe. A missing callback slot yields unknown facts.
            run.watchNetwork()
            if (network == null) ConnectionFacts(offline = true) else measure(network, target, name)
        }
    }

    private fun watchDefaultNetwork(onChanged: () -> Unit): () -> Unit {
        var listening = true
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                if (listening && network != expected) onChanged()
            }
            override fun onLost(network: Network) {
                if (listening && network == expected) onChanged()
            }
        }
        cm.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
        return {
            // Callbacks already queued on main can arrive after unregistering.
            listening = false
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }

    private fun isCurrent() = try { cm.activeNetwork == expected } catch (_: RuntimeException) { false }

    internal fun resume() = run.resume(::isCurrent)

    internal fun pause(changingConfigurations: Boolean = false) = run.pause(changingConfigurations)

    internal fun close() = run.stop()

    override fun onCleared() = close()

    @Suppress("DEPRECATION") // connectionInfo is the Wi-Fi radio source on API 29–30.
    private suspend fun measure(network: Network, target: String, name: String): ConnectionFacts {
        val (facts, gateway) = withTimeoutOrNull(2_000) {
            withContext(Dispatchers.IO) {
                val caps = cm.getNetworkCapabilities(network) ?: return@withContext null
                val links = cm.getLinkProperties(network) ?: return@withContext null
                val info = activeNetworkInfo(network, caps, links)
                val gateway = if (info.kind == NetKind.WIFI) {
                    val routes = links.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway }.filterNot { it.isAnyLocalAddress }
                    routes.firstOrNull { it.hostAddress == info.gateway } ?: routes.firstOrNull()
                } else null
                val radio = if (info.kind != NetKind.WIFI) null else if (Build.VERSION.SDK_INT >= 31)
                    caps.transportInfo as? WifiInfo else try { wifi.connectionInfo } catch (_: SecurityException) { null }
                ConnectionFacts(kind = info.kind, rssi = validRssiDbm(radio?.rssi), ipv4 = info.localIpv4,
                    ipv6 = info.localIpv6 ?: links.linkAddresses.firstOrNull { it.address is Inet6Address }
                        ?.address?.hostAddress?.substringBefore('%'),
                    validation = info.validation, gateway = gateway?.hostAddress?.substringBefore('%'),
                    ipTarget = target, dnsName = name, privateDns = when {
                        !info.privateDnsServerName.isNullOrBlank() -> PrivateDnsMode.CUSTOM
                        info.privateDnsActive -> PrivateDnsMode.AUTOMATIC
                        else -> PrivateDnsMode.OFF
                    }) to gateway
            }
        } ?: return ConnectionFacts()
        return probeConnection(facts, echoGateway = {
            if (gateway is Inet6Address) WifiIcmp6.echo(network, gateway, 2_000).milliseconds != null
            else facts.gateway?.let { WifiIcmp.echo(network, it, 2_000).milliseconds != null }
        }, resolve = { resolve(network, name) }, echoTarget = { WifiIcmp.echo(network, target, 2_000).milliseconds != null })
    }

    private suspend fun resolve(network: Network, name: String): Boolean = withTimeoutOrNull(3_000) {
        try {
            suspendCancellableCoroutine<Boolean> { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                DnsResolver.getInstance().query(network, name, DnsResolver.TYPE_A, DnsResolver.FLAG_NO_CACHE_LOOKUP,
                    Executor { it.run() }, signal, LookupCallback { result: Result<List<InetAddress>> ->
                        if (cont.isActive) cont.resumeWith(result.map { it.isNotEmpty() })
                    })
            }
        } catch (_: DnsFailure) {
            false
        }
    } ?: false
}
