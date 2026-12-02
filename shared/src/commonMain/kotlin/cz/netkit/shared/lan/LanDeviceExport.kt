package cz.netkit.shared.lan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * Zadání 47 §3: export of the "Zařízení" list as TXT, CSV or JSON, sanitized like the LAN export
 * (every text through sanitizeLanText, CSV cells guarded against spreadsheet formulas). Names,
 * banners and UPnP fields come from other devices on the network and are untrusted.
 */

const val LAN_DEVICES_EXPORT_FORMAT = "netkit-lan-devices"
const val LAN_DEVICES_EXPORT_VERSION = 1
private const val FIELD_MAX = 128
private const val BANNER_MAX = 256

@Serializable
data class LanDeviceExportPort(val port: Int, val service: String, val banner: String? = null)

/** One exported device; [lastSeenAgoS] is relative to the export time (the list has no wall clock). */
@Serializable
data class LanDeviceExportRow(
    val address: String,
    val name: String?,
    val nameSource: String?,
    val netbios: String?,
    val mdns: String?,
    val ptr: String?,
    val netbiosGroup: String?,
    val mac: String?,
    val gateway: Boolean,
    val self: Boolean,
    val method: String,
    val rttMs: Double?,
    val stale: Boolean,
    val lastSeenAgoS: Long,
    val openPorts: List<LanDeviceExportPort>,
    val mdnsServices: List<String>,
    val upnpName: String?,
    val upnpManufacturer: String?,
    val upnpModel: String?,
)

@Serializable
data class LanDevicesExportDocument(
    val format: String = LAN_DEVICES_EXPORT_FORMAT,
    val version: Int = LAN_DEVICES_EXPORT_VERSION,
    val exportedAt: String,
    val network: String?,
    val devices: List<LanDeviceExportRow>,
)

private val CSV_HEADER = listOf("address", "name", "nameSource", "netbios", "mdns", "ptr", "netbiosGroup", "mac", "gateway", "self",
    "method", "rttMs", "stale", "lastSeenAgoS", "openPorts", "mdnsServices", "upnpName", "upnpManufacturer", "upnpModel")

/** Sanitized rows in list order (gateway first, then numeric IPv4). */
fun lanDeviceExportRows(devices: List<LanDevice>, nowElapsedMs: Long): List<LanDeviceExportRow> = sortLanDevices(devices).map { d ->
    fun text(value: String?, max: Int = FIELD_MAX) = value?.let { sanitizeLanText(it, max).trim() }?.ifEmpty { null }
    fun name(source: LanNameSource) = text(d.names.firstOrNull { it.source == source }?.value)
    val display = d.displayName
    LanDeviceExportRow(
        address = d.address,
        name = text(display.text).takeIf { display.source != null },
        nameSource = display.source?.name?.lowercase(),
        netbios = name(LanNameSource.NETBIOS),
        mdns = name(LanNameSource.MDNS),
        ptr = name(LanNameSource.PTR),
        netbiosGroup = text(d.netBiosGroup),
        mac = d.netBiosMac?.let { cz.netkit.shared.wol.parseMac(it)?.toString() },
        gateway = d.isGateway,
        self = d.isSelf,
        method = d.method.name.lowercase(),
        rttMs = d.lastRttMs?.takeIf { it.isFinite() && it >= 0 }?.let { kotlin.math.round(it * 10) / 10 },
        stale = d.stale,
        lastSeenAgoS = ((nowElapsedMs - d.lastSeenElapsedMs).coerceAtLeast(0)) / 1000,
        openPorts = d.openPorts.map { LanDeviceExportPort(it.port, text(it.service) ?: "", text(it.banner, BANNER_MAX)) },
        mdnsServices = d.mdnsServices.mapNotNull { text(it) },
        upnpName = text(d.upnp?.friendlyName),
        upnpManufacturer = text(d.upnp?.manufacturer),
        upnpModel = listOfNotNull(text(d.upnp?.modelName), text(d.upnp?.modelNumber)).joinToString(" ").ifEmpty { null },
    )
}

private val exportJson = Json { prettyPrint = true; encodeDefaults = true }

/**
 * Export text. [exportedAt] is an ISO time from the caller (wall clock); [network] an optional
 * network label (e.g. `192.168.1.0/24`), never the SSID.
 */
fun exportLanDevices(devices: List<LanDevice>, format: LanExport, nowElapsedMs: Long, exportedAt: String, network: String? = null): String {
    val rows = lanDeviceExportRows(devices, nowElapsedMs)
    val label = network?.let { sanitizeLanText(it, 64).trim() }?.ifEmpty { null }
    return when (format) {
        LanExport.JSON -> exportJson.encodeToString(LanDevicesExportDocument.serializer(),
            LanDevicesExportDocument(exportedAt = exportedAt, network = label, devices = rows))
        LanExport.CSV -> (listOf(CSV_HEADER.joinToString(",")) + rows.map { r ->
            listOf(r.address, r.name.orEmpty(), r.nameSource.orEmpty(), r.netbios.orEmpty(), r.mdns.orEmpty(), r.ptr.orEmpty(),
                r.netbiosGroup.orEmpty(), r.mac.orEmpty(), r.gateway.toString(), r.self.toString(), r.method, r.rttMs?.toString().orEmpty(),
                r.stale.toString(), r.lastSeenAgoS.toString(), r.openPorts.joinToString(" ") { "${it.port}/${it.service}" },
                r.mdnsServices.joinToString(" "), r.upnpName.orEmpty(), r.upnpManufacturer.orEmpty(), r.upnpModel.orEmpty())
                .joinToString(",", transform = ::deviceCsvCell)
        }).joinToString("\n") + "\n"
        LanExport.TEXT -> buildString {
            append("NetKit devices · ").append(exportedAt)
            label?.let { append(" · ").append(it) }
            append('\n')
            rows.forEach { r ->
                append('\n')
                append(listOfNotNull(r.address, r.name, "gateway".takeIf { r.gateway }, "self".takeIf { r.self }, "stale".takeIf { r.stale })
                    .joinToString(" · ")).append('\n')
                fun field(key: String, value: String?) { if (!value.isNullOrEmpty()) append("  ").append(key).append(": ").append(value).append('\n') }
                field("method", r.method + (r.rttMs?.let { " · $it ms" } ?: ""))
                field("netbios", listOfNotNull(r.netbios, r.netbiosGroup).joinToString(" / "))
                field("mdns", r.mdns)
                field("ptr", r.ptr)
                field("mac", r.mac)
                field("ports", r.openPorts.joinToString(", ") { "${it.port}/${it.service}" })
                r.openPorts.filter { it.banner != null }.forEach { field("banner ${it.port}", it.banner) }
                field("services", r.mdnsServices.joinToString(", "))
                field("upnp", listOfNotNull(r.upnpName, r.upnpManufacturer, r.upnpModel).joinToString(" · "))
                field("lastSeen", "${r.lastSeenAgoS} s")
            }
        }
    }
}

private fun deviceCsvCell(value: String): String {
    // Same guard as the LAN export: untrusted names must not become spreadsheet formulas.
    val safe = if (value.trimStart().firstOrNull() in listOf('=', '+', '-', '@')) "'" + value else value
    return "\"${safe.replace("\"", "\"\"")}\""
}
