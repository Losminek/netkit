package cz.netkit.shared.lan

/**
 * Vlna 6 (V4): a best-effort device type for the icon in Zařízení. It is a guess from what the
 * device announces itself (UPnP device type, mDNS services) and from open ports and NetBIOS; it is
 * never shown as a fact in text, only as the row icon.
 */
enum class LanDeviceKind { SELF, ROUTER, PRINTER, TV, SPEAKER, NAS, CAMERA, PHONE, COMPUTER, GENERIC }

/**
 * Order of evidence: the phone itself and the gateway; the UPnP device type; mDNS services; open
 * ports; a NetBIOS name (Windows or Samba host); otherwise [LanDeviceKind.GENERIC]. Self-description
 * wins over ports, because a port only says which service runs, not what the box is.
 */
fun lanDeviceKind(device: LanDevice): LanDeviceKind {
    if (device.isSelf) return LanDeviceKind.SELF
    if (device.isGateway) return LanDeviceKind.ROUTER
    device.upnp?.deviceType?.let(::upnpKind)?.let { return it }
    mdnsKind(device.mdnsServices)?.let { return it }
    portKind(device.openPorts.map { it.port }.toSet())?.let { return it }
    if (device.names.any { it.source == LanNameSource.NETBIOS } || device.netBiosGroup != null) return LanDeviceKind.COMPUTER
    return LanDeviceKind.GENERIC
}

/** `urn:schemas-upnp-org:device:MediaRenderer:1` → the part after `:device:` (case-insensitive). */
internal fun upnpKind(deviceType: String): LanDeviceKind? {
    val type = deviceType.lowercase().substringAfter(":device:", "").substringBefore(':')
    return when (type) {
        "internetgatewaydevice", "wandevice", "wanconnectiondevice", "wlanaccesspointdevice" -> LanDeviceKind.ROUTER
        "printer", "printbasic", "printenhanced", "scanner" -> LanDeviceKind.PRINTER
        "zoneplayer" -> LanDeviceKind.SPEAKER
        "mediaserver" -> LanDeviceKind.NAS
        "mediarenderer", "dial", "tvdevice" -> LanDeviceKind.TV
        "digitalsecuritycamera", "networkvideotransmitter" -> LanDeviceKind.CAMERA
        else -> null
    }
}

private val MDNS_RULES: List<Pair<LanDeviceKind, Set<String>>> = listOf(
    LanDeviceKind.PRINTER to setOf("_ipp._tcp", "_ipps._tcp", "_printer._tcp", "_pdl-datastream._tcp", "_scanner._tcp", "_uscan._tcp"),
    LanDeviceKind.CAMERA to setOf("_rtsp._tcp", "_onvif._tcp", "_axis-video._tcp"),
    LanDeviceKind.SPEAKER to setOf("_sonos._tcp", "_spotify-connect._tcp"),
    LanDeviceKind.TV to setOf("_googlecast._tcp", "_androidtvremote2._tcp", "_airplay._tcp"),
    LanDeviceKind.NAS to setOf("_adisk._tcp", "_afpovertcp._tcp", "_nfs._tcp", "_smb._tcp", "_webdav._tcp"),
    LanDeviceKind.PHONE to setOf("_companion-link._tcp", "_apple-mobdev2._tcp"),
    LanDeviceKind.COMPUTER to setOf("_workstation._tcp", "_rfb._tcp", "_ssh._tcp", "_sftp-ssh._tcp"),
)

/** AirPlay audio alone (`_raop._tcp` without `_airplay._tcp`) is a speaker. */
internal fun mdnsKind(services: List<String>): LanDeviceKind? {
    val types = services.map { it.lowercase().trim().removeSuffix(".").removeSuffix(".local") }.toSet()
    if (types.isEmpty()) return null
    MDNS_RULES.firstOrNull { (_, set) -> types.any { it in set } }?.let { return it.first }
    return if ("_raop._tcp" in types) LanDeviceKind.SPEAKER else null
}

/** Ports with a clear meaning: print, RTSP, Chromecast, Sonos, AFP/NFS or DSM with SMB, iPhone, Winbox, desktop. */
internal fun portKind(ports: Set<Int>): LanDeviceKind? = when {
    ports.any { it in setOf(631, 9100, 515) } -> LanDeviceKind.PRINTER
    554 in ports -> LanDeviceKind.CAMERA
    ports.any { it in setOf(8008, 8009) } -> LanDeviceKind.TV
    1400 in ports -> LanDeviceKind.SPEAKER
    ports.any { it in setOf(548, 2049) } || (ports.any { it in setOf(5000, 5001) } && 445 in ports) -> LanDeviceKind.NAS
    62078 in ports -> LanDeviceKind.PHONE
    8291 in ports -> LanDeviceKind.ROUTER
    ports.any { it in setOf(3389, 5900, 445, 139) } -> LanDeviceKind.COMPUTER
    else -> null
}
