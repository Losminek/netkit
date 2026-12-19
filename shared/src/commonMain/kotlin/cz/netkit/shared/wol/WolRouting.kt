package cz.netkit.shared.wol

import cz.netkit.shared.lan.Ipv4Subnet

/** A captured VPN for this app. Route membership is evaluated on its captured routing table. */
interface WolVpnHandle : WifiNetworkHandle {
    fun covers(address: Ipv4Address): Boolean
}

/** Optional platform support. Platforms without it retain their Wi-Fi-only send path. */
interface WolVpnRouting {
    suspend fun activeVpn(): WolVpnHandle?
    suspend fun resolveIpv4(network: WifiNetworkHandle, host: String): Ipv4Address
}

internal enum class WolRoute { WIFI, VPN, NO_WIFI, NO_VPN, NO_VPN_ROUTE }

internal fun chooseWolRoute(
    allowVpn: Boolean, wifi: WifiNetworkInfo?, target: Ipv4Address?, vpnAvailable: Boolean, vpnCoversTarget: Boolean,
): WolRoute {
    if (!allowVpn) return if (wifi == null) WolRoute.NO_WIFI else WolRoute.WIFI
    if (wifi?.ipv4 != null && wifi.prefixLength != null && target != null) {
        val subnet = Ipv4Subnet.parse("${wifi.ipv4}/${wifi.prefixLength}")
        if (subnet?.contains(target.toString()) == true) return WolRoute.WIFI
    }
    if (!vpnAvailable) return WolRoute.NO_VPN
    return if (vpnCoversTarget) WolRoute.VPN else WolRoute.NO_VPN_ROUTE
}

data class WolDestination(val network: WifiNetworkInfo, val host: String?) {
    internal fun probeHost(device: WolDevice): String {
        val probe = requireNotNull(device.probeHost)
        return if (device.allowVpn && host != null && probe.equals(device.customTarget, ignoreCase = true)) host else probe
    }
}

internal suspend fun NetworkInfoProvider.wolDestination(device: WolDevice): WolDestination {
    val wifi = currentWifi()
    val routing = if (device.allowVpn && device.targetMode == TargetMode.CUSTOM) vpnRouting else null
    val vpn = routing?.activeVpn()
    // Wi-Fi-only devices keep their original network-bound resolver in PacketSender.
    val address = if (routing == null) null else {
        val host = requireNotNull(device.customTarget)
        parseIpv4(host) ?: run {
            val resolver = vpn ?: wifi?.handle ?: throw PacketSendException(SendFailure.NO_VPN)
            routing.resolveIpv4(resolver, host)
        }
    }
    val covered = address != null && vpn?.covers(address) == true
    val network = when (chooseWolRoute(routing != null, wifi, address, vpn != null, covered)) {
        WolRoute.WIFI -> requireNotNull(wifi)
        WolRoute.VPN -> WifiNetworkInfo(requireNotNull(vpn), null, null)
        WolRoute.NO_VPN -> throw PacketSendException(SendFailure.NO_VPN)
        WolRoute.NO_VPN_ROUTE -> throw PacketSendException(SendFailure.NO_VPN_ROUTE)
        WolRoute.NO_WIFI -> throw PacketSendException(SendFailure.NO_WIFI)
    }
    return WolDestination(network, address?.toString() ?: wolTargetHost(device, network))
}
