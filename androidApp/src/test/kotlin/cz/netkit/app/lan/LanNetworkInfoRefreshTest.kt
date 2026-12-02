package cz.netkit.app.lan

import cz.netkit.shared.lan.LanNetworkInfo
import kotlin.test.*

/** Revize 39/1: LinkProperties changes of the same Wi-Fi refresh only the "Info o síti" snapshot. */
class LanNetworkInfoRefreshTest {
    private fun info(dns: String) = LanNetworkInfo("wlan0", "192.168.1.30", 24, emptyList(), listOf(dns), null, true, null, 0, emptyList())

    @Test fun sameWifiGetsTheNewSnapshotOtherStateIsKept() {
        val state = LanDevicesState(loadingNetwork = false, network = LanDevicesNetwork("192.168.1.30", 24, "192.168.1.0/24", "192.168.1.1", null, info("192.168.1.1")),
            selectedAddress = "192.168.1.5")
        val refreshed = refreshedNetworkInfo(state, "192.168.1.30", info("192.168.1.53"))
        assertEquals(listOf("192.168.1.53"), refreshed.network?.info?.dnsServers)
        assertEquals(state.copy(network = refreshed.network), refreshed)
        // Another Wi-Fi (address changed meanwhile) or no network: unchanged.
        assertSame(state, refreshedNetworkInfo(state, "192.168.2.30", info("192.168.1.53")))
        val empty = LanDevicesState()
        assertSame(empty, refreshedNetworkInfo(empty, "192.168.1.30", info("192.168.1.53")))
        assertSame(state, refreshedNetworkInfo(state, "192.168.1.30", info("192.168.1.1")))
    }
}
