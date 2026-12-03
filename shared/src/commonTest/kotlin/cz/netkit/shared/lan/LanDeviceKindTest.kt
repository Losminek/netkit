package cz.netkit.shared.lan

import kotlin.test.*

/** Vlna 6 (V4): device type for the icon in Zařízení, from self-description first, then ports and NetBIOS. */
class LanDeviceKindTest {
    private fun device(
        isSelf: Boolean = false, isGateway: Boolean = false, upnpType: String? = null, mdns: List<String> = emptyList(),
        ports: List<Int> = emptyList(), netBios: Boolean = false,
    ) = LanDevice(
        address = "192.168.1.20", firstSeenElapsedMs = 0, lastSeenElapsedMs = 0, method = LanAliveMethod.ICMP,
        isSelf = isSelf, isGateway = isGateway, upnp = upnpType?.let { LanUpnpInfo(deviceType = it) }, mdnsServices = mdns,
        openPorts = ports.map { OpenPort(it) },
        names = if (netBios) listOf(LanDeviceName(LanNameSource.NETBIOS, "PC-KUCHYNE")) else emptyList(),
    )

    @Test fun selfAndGatewayWinOverEverything() {
        assertEquals(LanDeviceKind.SELF, lanDeviceKind(device(isSelf = true, mdns = listOf("_ipp._tcp"))))
        assertEquals(LanDeviceKind.ROUTER, lanDeviceKind(device(isGateway = true, ports = listOf(9100))))
    }

    @Test fun upnpDeviceType() {
        assertEquals(LanDeviceKind.ROUTER, lanDeviceKind(device(upnpType = "urn:schemas-upnp-org:device:InternetGatewayDevice:2")))
        assertEquals(LanDeviceKind.TV, lanDeviceKind(device(upnpType = "urn:schemas-upnp-org:device:MediaRenderer:1")))
        assertEquals(LanDeviceKind.TV, lanDeviceKind(device(upnpType = "urn:dial-multiscreen-org:device:dial:1")))
        assertEquals(LanDeviceKind.SPEAKER, lanDeviceKind(device(upnpType = "urn:schemas-upnp-org:device:ZonePlayer:1")))
        assertEquals(LanDeviceKind.NAS, lanDeviceKind(device(upnpType = "urn:schemas-upnp-org:device:MediaServer:1")))
        assertEquals(LanDeviceKind.PRINTER, lanDeviceKind(device(upnpType = "URN:SCHEMAS-UPNP-ORG:DEVICE:PRINTER:1")))
        // An unknown UPnP type falls through to the next evidence.
        assertEquals(LanDeviceKind.PRINTER, lanDeviceKind(device(upnpType = "urn:schemas-upnp-org:device:Basic:1", ports = listOf(631))))
        assertNull(upnpKind("not-a-urn"))
    }

    @Test fun mdnsServicesBeforePorts() {
        assertEquals(LanDeviceKind.PRINTER, lanDeviceKind(device(mdns = listOf("_http._tcp", "_ipp._tcp"), ports = listOf(3389))))
        assertEquals(LanDeviceKind.TV, lanDeviceKind(device(mdns = listOf("_googlecast._tcp"))))
        assertEquals(LanDeviceKind.SPEAKER, lanDeviceKind(device(mdns = listOf("_raop._tcp"))))
        assertEquals(LanDeviceKind.TV, lanDeviceKind(device(mdns = listOf("_raop._tcp", "_airplay._tcp"))))
        assertEquals(LanDeviceKind.NAS, lanDeviceKind(device(mdns = listOf("_smb._tcp.local."))))
        assertEquals(LanDeviceKind.PHONE, lanDeviceKind(device(mdns = listOf("_companion-link._tcp"))))
        assertEquals(LanDeviceKind.CAMERA, lanDeviceKind(device(mdns = listOf("_rtsp._tcp"))))
        assertEquals(LanDeviceKind.COMPUTER, lanDeviceKind(device(mdns = listOf("_ssh._tcp"))))
        assertNull(mdnsKind(listOf("_http._tcp")))
    }

    @Test fun portsWithClearMeaning() {
        assertEquals(LanDeviceKind.PRINTER, lanDeviceKind(device(ports = listOf(80, 9100))))
        assertEquals(LanDeviceKind.CAMERA, lanDeviceKind(device(ports = listOf(80, 554))))
        assertEquals(LanDeviceKind.TV, lanDeviceKind(device(ports = listOf(8009))))
        assertEquals(LanDeviceKind.SPEAKER, lanDeviceKind(device(ports = listOf(1400))))
        assertEquals(LanDeviceKind.NAS, lanDeviceKind(device(ports = listOf(445, 5001))))
        assertEquals(LanDeviceKind.NAS, lanDeviceKind(device(ports = listOf(2049))))
        assertEquals(LanDeviceKind.PHONE, lanDeviceKind(device(ports = listOf(62078))))
        assertEquals(LanDeviceKind.ROUTER, lanDeviceKind(device(ports = listOf(22, 8291))))
        assertEquals(LanDeviceKind.COMPUTER, lanDeviceKind(device(ports = listOf(445))))
        assertEquals(LanDeviceKind.GENERIC, lanDeviceKind(device(ports = listOf(22, 80, 443))))
    }

    @Test fun netBiosNameMeansAComputerOtherwiseGeneric() {
        assertEquals(LanDeviceKind.COMPUTER, lanDeviceKind(device(netBios = true)))
        assertEquals(LanDeviceKind.NAS, lanDeviceKind(device(netBios = true, ports = listOf(445, 5000))))
        assertEquals(LanDeviceKind.GENERIC, lanDeviceKind(device()))
    }
}
