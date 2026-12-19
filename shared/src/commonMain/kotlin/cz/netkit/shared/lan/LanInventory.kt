package cz.netkit.shared.lan

import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val INVENTORY_BYTES = 1_048_576
const val INVENTORY_NETWORKS = 32
const val INVENTORY_DEVICES = 512

@Serializable
data class InventoryDevice(val id: String, val address: String, val firstSeen: Long, val lastSeen: Long,
    val mac: String? = null, val name: String? = null, val source: LanNameSource? = null,
    val alias: String = "", val note: String = "", val isNew: Boolean = false, val missing: Boolean = false) {
    val title get() = alias.ifEmpty { name ?: address }
}

/** Portable part. Bindings and consent never cross the backup boundary. */
@Serializable
data class InventoryNetwork(val id: String, val label: String, val lastScan: Long? = null,
    val devices: List<InventoryDevice> = emptyList())

@Serializable
data class InventoryBinding(val key: String, val enabled: Boolean, val baseline: Boolean)

@Serializable
data class LanInventory(val schema: Int, val networks: List<InventoryNetwork>, val bindings: Map<String, InventoryBinding>) {
    fun bound(key: String?): InventoryNetwork? = networks.firstOrNull { key != null && bindings[it.id]?.key == key }
    fun replace(network: InventoryNetwork) = copy(networks = networks.map { if (it.id == network.id) network else it })
    fun remove(id: String) = copy(networks = networks.filterNot { it.id == id }, bindings = bindings - id)

    companion object { val empty = LanInventory(1, emptyList(), emptyMap()) }
}

class InventoryFull : IllegalArgumentException()
private val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
private val fingerprint = Regex("[0-9a-f]{64}")
private val macPattern = Regex("[0-9A-F]{2}(:[0-9A-F]{2}){5}")
fun inventoryText(value: String, limit: Int) = sanitizeLanText(value, limit).trim()

private fun validateInventory(data: LanInventory) {
    require(data.schema == 1)
    if (data.networks.size > INVENTORY_NETWORKS) throw InventoryFull()
    val ids = data.networks.map { it.id }.toSet()
    require(ids.size == data.networks.size && ids.containsAll(data.bindings.keys))
    require(data.bindings.values.all { fingerprint.matches(it.key) } &&
        data.bindings.values.distinctBy { it.key }.size == data.bindings.size)
    for (network in data.networks) {
        require(uuid.matches(network.id) && network.label.isNotEmpty() && network.label == inventoryText(network.label, 64))
        require(network.lastScan == null || network.lastScan >= 0)
        if (network.devices.size > INVENTORY_DEVICES) throw InventoryFull()
        require(network.devices.distinctBy { it.id }.size == network.devices.size)
        for (row in network.devices) {
            require(uuid.matches(row.id) && ipv4Number(row.address) != null && row.firstSeen >= 0 && row.lastSeen >= row.firstSeen)
            require(row.mac == null || macPattern.matches(row.mac) && row.mac != "00:00:00:00:00:00" &&
                row.mac.take(2).toInt(16) and 1 == 0)
            require((row.name == null) == (row.source == null))
            require(row.source == null || lanDeviceName(row.source, row.name)?.value == row.name && row.name != null)
            require(row.alias == inventoryText(row.alias, 64) && row.note == inventoryText(row.note, 500))
        }
    }
}

fun encodeInventory(data: LanInventory): ByteArray {
    validateInventory(data)
    return Json.encodeToString(data).encodeToByteArray().also { if (it.size > INVENTORY_BYTES) throw InventoryFull() }
}

fun decodeInventory(bytes: ByteArray): LanInventory {
    require(bytes.size <= INVENTORY_BYTES)
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    require(jsonNestingDepth(text) <= JSON_MAX_DEPTH)
    return Json.decodeFromString<LanInventory>(text).also(::validateInventory)
}

/** The local annotations win a collision. Observations follow the newest sighting of that ID. */
fun mergeInventory(local: LanInventory, incoming: List<InventoryNetwork>): LanInventory {
    encodeInventory(LanInventory(1, incoming, emptyMap()))
    val merged = local.networks.associateBy { it.id }.toMutableMap()
    for (network in incoming) {
        val old = merged[network.id]
        if (old == null) { merged[network.id] = network; continue }
        val rows = old.devices.associateBy { it.id }.toMutableMap()
        for (row in network.devices) {
            val existing = rows[row.id]
            rows[row.id] = if (existing == null) row else {
                val newest = if (existing.lastSeen >= row.lastSeen) existing else row
                val other = if (newest === existing) row else existing
                newest.copy(mac = newest.mac ?: other.mac, name = newest.name ?: other.name, source = newest.source ?: other.source,
                    firstSeen = minOf(existing.firstSeen, row.firstSeen), alias = existing.alias.ifEmpty { row.alias },
                    note = existing.note.ifEmpty { row.note }, isNew = existing.isNew, missing = existing.missing)
            }
        }
        merged[network.id] = old.copy(devices = rows.values.toList(), lastScan = listOfNotNull(old.lastScan, network.lastScan).maxOrNull())
    }
    return local.copy(networks = merged.values.toList()).also(::encodeInventory)
}

/** All evidence comes from this sweep, never from the address-indexed live UI cache. */
data class InventoryObservation(val address: String, val mac: String? = null, val names: List<LanDeviceName> = emptyList())

fun matchInventory(saved: List<InventoryDevice>, scan: List<InventoryObservation>): Map<String, InventoryDevice> {
    require(scan.distinctBy { it.address }.size == scan.size)
    val matches = mutableMapOf<String, InventoryDevice>()
    val used = mutableSetOf<String>()
    fun claim(host: InventoryObservation, device: InventoryDevice?) {
        if (device != null && host.address !in matches && used.add(device.id)) matches[host.address] = device
    }
    fun compatible(row: InventoryDevice, host: InventoryObservation) = row.mac == null || host.mac == null || row.mac == host.mac
    val byMac = saved.groupBy { it.mac }
    for ((mac, hosts) in scan.groupBy { it.mac }) {
        if (mac != null) hosts.singleOrNull()?.let { claim(it, byMac[mac]?.singleOrNull()) }
    }
    val byAddress = saved.groupBy { it.address }
    for (host in scan.filterNot { it.address in matches }) {
        claim(host, byAddress[host.address].orEmpty().filter { row ->
            row.id !in used && compatible(row, host) && host.names.none { it.source == row.source && !it.value.equals(row.name, true) }
        }.singleOrNull())
    }
    val addresses = scan.map { it.address }.toSet()
    val savedNames = saved.filter { it.source == LanNameSource.NETBIOS || it.source == LanNameSource.MDNS }
        .groupBy { it.name?.lowercase() }
    // Count distinct hosts, not announcements. One host can publish the same spelling via both protocols.
    val scannedNames = scan.flatMap { host -> host.names.filter { it.source != LanNameSource.PTR }
        .map { it.value.lowercase() }.distinct().map { it to host.address } }.groupBy { it.first }
    val candidates = scan.filterNot { it.address in matches }.mapNotNull { host ->
        val rows = host.names.filter { it.source != LanNameSource.PTR }.mapNotNull { name ->
            val spelling = name.value.lowercase()
            savedNames[spelling]?.singleOrNull()?.takeIf { it.source == name.source && scannedNames[spelling]?.size == 1 &&
                it.id !in used && it.address !in addresses && compatible(it, host) }
        }.distinctBy { it.id }
        rows.singleOrNull()?.let { host to it }
    }
    candidates.groupBy { it.second.id }.values.forEach { it.singleOrNull()?.let { (host, row) -> claim(host, row) } }
    return matches
}

data class InventoryScanResult(val data: LanInventory, val skipped: Int)

/** Apply a complete sweep under its original binding. Calculate UTF-8 byte cost including JSON array separators. */
fun recordInventoryScan(data: LanInventory, id: String, key: String, scan: List<InventoryObservation>,
    at: Long, newId: () -> String): InventoryScanResult {
    val network = data.bound(key)?.takeIf { it.id == id } ?: return InventoryScanResult(data, 0)
    val binding = data.bindings.getValue(id)
    if (!binding.enabled) return InventoryScanResult(data, 0)
    val matches = matchInventory(network.devices, scan)
    val seen = scan.associateBy { matches[it.address]?.id }
    fun observed(host: InventoryObservation, old: InventoryDevice?): InventoryDevice {
        val name = host.names.mapNotNull { lanDeviceName(it.source, it.value) }.minByOrNull { it.source }
        return InventoryDevice(old?.id ?: newId(), host.address, minOf(at, old?.firstSeen ?: at), maxOf(at, old?.lastSeen ?: at),
            host.mac ?: old?.mac, name?.value ?: old?.name, name?.source ?: old?.source,
            old?.alias.orEmpty(), old?.note.orEmpty(), !binding.baseline && (old?.isNew ?: true))
    }
    val rows = network.devices.map { old -> seen[old.id]?.let { observed(it, old) } ?: old.copy(missing = true) }.toMutableList()
    val header = data.copy(bindings = data.bindings + (id to binding.copy(baseline = false)))
    fun snapshot() = header.replace(network.copy(lastScan = at, devices = rows.toList()))
    var bytes = Json.encodeToString(snapshot()).encodeToByteArray().size
    val victims = ArrayDeque(rows.filter { it.missing && it.alias.isEmpty() && it.note.isEmpty() }
        .sortedWith(compareBy<InventoryDevice> { it.lastSeen }.thenBy { it.id }))
    fun cost(row: InventoryDevice) = Json.encodeToString(row).encodeToByteArray().size
    val victimCosts = victims.associate { it.id to cost(it) + 1 }
    var availableBytes = victimCosts.values.sum()
    // Empty device arrays are omitted by the codec. The first entry introduces the entire field.
    val arrayField = ",\"devices\":[]".length
    fun evict() {
        val victim = victims.removeFirst()
        rows.remove(victim)
        val savedBytes = victimCosts.getValue(victim.id)
        bytes -= savedBytes + if (rows.isEmpty()) arrayField - 1 else 0
        availableBytes -= savedBytes
    }
    while (bytes > INVENTORY_BYTES && victims.isNotEmpty()) evict()
    if (bytes > INVENTORY_BYTES) throw InventoryFull()
    var skipped = 0
    for (host in scan.sortedBy { ipv4Number(it.address) }.filterNot { it.address in matches }) {
        val row = observed(host, null)
        val rowBytes = cost(row)
        fun extra() = rowBytes + if (rows.isEmpty()) arrayField else 1
        // Determine whether this insertion can succeed before sacrificing any existing entry.
        if (bytes + extra() > INVENTORY_BYTES && availableBytes < bytes + extra() - INVENTORY_BYTES) {
            skipped++; continue
        }
        while ((rows.size >= INVENTORY_DEVICES || bytes + extra() > INVENTORY_BYTES) && victims.isNotEmpty()) evict()
        if (rows.size >= INVENTORY_DEVICES || bytes + extra() > INVENTORY_BYTES) { skipped++; continue }
        bytes += extra()
        rows += row
    }
    return InventoryScanResult(snapshot(), skipped)
}

/** Use the matched identity in the WoL draft, even when the live cache still contains names from the previous IP owner. */
fun liveInventoryWolAction(device: LanDevice, saved: InventoryDevice?, wol: List<cz.netkit.shared.wol.WolDevice>): LanWolAction? {
    if (saved == null) return lanWolAction(device, wol)
    val names = listOfNotNull(saved.source?.let { lanDeviceName(it, saved.name) })
    val action = lanWolAction(device.copy(names = names, netBiosMac = saved.mac), wol)
    return if (action is LanWolAction.Add) action.copy(draft = action.draft.copy(name = saved.title)) else action
}
