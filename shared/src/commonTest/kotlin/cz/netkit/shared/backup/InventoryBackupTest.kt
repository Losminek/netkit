package cz.netkit.shared.backup

import cz.netkit.shared.lan.*
import cz.netkit.shared.settings.*
import cz.netkit.shared.ssh.*
import kotlin.test.*

class InventoryBackupTest {
    private fun id(n: Int) = "00000000-0000-4000-8000-" + n.toString().padStart(12, '0')
    private val key = "a".repeat(64)
    private val row = InventoryDevice(id(1), "192.0.2.1", 100, 200, alias = "NAS", note = "Local note")
    private val network = InventoryNetwork(id(0), "Lab", 200, listOf(row))
    private fun local(net: InventoryNetwork) = LanInventory(1, listOf(net), mapOf(net.id to InventoryBinding(key, true, false)))

    // Frozen compact output with the 2.1.1 wire fields and defaults.
    private val legacy = """{"format":"netkit-backup-v1","ssh":{"format":"netkit-ssh-profiles","schema":2,"source":"netkit-backup","profiles":[],"skipped":[]},"consoles":[],"forwards":[],"knownHosts":[],"wol":{"schema":2,"devices":[]},"tools":{"count":"","seconds":"1","payload":"16","df":false,"subnetInput":null,"ports":"","mask":"NETMASK"},"favorites":[],"servers":{"libreSpeed":null,"iperfHost":"","iperfPort":5201},"settings":{"theme":"SYSTEM","language":"SYSTEM","keepScreenOn":true,"colorScheme":"NETKIT","pureBlack":false}}"""
    private val file = decodeBackup(legacy.encodeToByteArray()).file
    private val state = ConfigurationState(SshData(), emptyList(), file.tools, emptyList(), file.servers, file.settings, local(network))
    private fun restore(backup: ConfigurationBackup, target: ConfigurationState, sections: Set<BackupSection> = setOf(BackupSection.INVENTORY)) =
        planRestore(target, decodeBackup(encodeBackup(backup)), sections) { error("unexpected") }.state.inventory

    @Test fun oldShapeAndNoSectionDoNotModifyLocalInventory() {
        val generated = configurationBackup(SshData(), emptyList(), file.tools, emptyList(), file.servers, file.settings)
        assertEquals(legacy, encodeBackup(generated).decodeToString())
        assertEquals(state.inventory, restore(file, state))
        assertEquals(state.inventory, restore(file.copy(inventory = emptyList()), state, emptySet()))
    }
    @Test fun portableRoundTripMergesByIdAndDoesNotBindByLabel() {
        val moved = row.copy(address = "192.0.2.3", firstSeen = 1, lastSeen = 300, alias = "", note = "")
        val incoming = network.copy(devices = listOf(moved, row.copy(id = id(2), address = "192.0.2.2")))
        val backup = file.copy(inventory = listOf(incoming))
        assertFalse(key in encodeBackup(backup).decodeToString())
        val extra = row.copy(id = id(3))
        val merged = restore(backup, state.copy(inventory = local(network.copy(devices = listOf(row, extra)))))
        val rows = merged.bound(key)!!.devices
        assertEquals(setOf(id(1), id(2), id(3)), rows.map { it.id }.toSet())
        assertEquals(moved.copy(alias = row.alias, note = row.note), rows.single { it.id == row.id })
        val foreign = restore(backup, state.copy(inventory = LanInventory.empty))
        assertEquals(listOf(incoming), foreign.networks)
        assertNull(foreign.bound(key))
        assertTrue(foreign.bindings.isEmpty())
    }
    @Test fun observedNameAndDefaultLabelCannotBlockExportOrRestore() {
        val broadcast = "password: fixture"
        val device = row.copy(name = broadcast, source = LanNameSource.MDNS)
        val net = network.copy(label = initialInventoryLabel(broadcast), devices = listOf(device))
        assertEquals("Wi-Fi", net.label)
        assertEquals("Office", initialInventoryLabel("Office"))
        val backup = file.copy(inventory = listOf(net))
        assertEquals(net, restore(backup, state.copy(inventory = LanInventory.empty)).networks.single())
    }

    @Test fun userLabelsAliasesAndNotesAreCheckedOnExportAndImport() {
        val marker = "ordinary text"
        val suspect = "token=fixture"
        for (net in listOf(network.copy(label = marker),
            network.copy(devices = listOf(row.copy(alias = marker))),
            network.copy(devices = listOf(row.copy(note = marker))))) {
            val encoded = encodeBackup(file.copy(inventory = listOf(net))).decodeToString()
            val altered = encoded.replace(marker, suspect).encodeToByteArray()
            assertFailsWith<BackupContainsCredential> { decodeBackup(altered) }
            val unsafe = net.copy(label = net.label.replace(marker, suspect), devices = net.devices.map {
                it.copy(alias = it.alias.replace(marker, suspect), note = it.note.replace(marker, suspect))
            })
            assertFailsWith<BackupContainsCredential> { encodeBackup(file.copy(inventory = listOf(unsafe))) }
        }
    }

    @Test fun rejectUntrustedIdentityTextSchemaAndBounds() {
        val doc = encodeBackup(file.copy(inventory = listOf(network))).decodeToString()
        for (bad in listOf(doc.replace("Local note", """line\u0000break"""), doc.replace("Local note", "x".repeat(501)),
            doc.replace("Local note", """spoof\u202e"""), doc.replace("192.0.2.1", "::1"),
            doc.replace(row.id, "../file"), doc.replace("\"inventory\":[{", "\"inventory\":[{\"key\":\"$key\","))) {
            assertFails { decodeBackup(bad.encodeToByteArray()) }
        }
        assertFails { encodeBackup(file.copy(inventory = listOf(network, network))) }
        assertFails { encodeBackup(file.copy(inventory = listOf(network.copy(devices = listOf(row, row))))) }
        assertFails { encodeBackup(file.copy(inventory = List(33) { network.copy(id = id(it)) })) }
        assertFails { encodeBackup(file.copy(inventory = listOf(network.copy(devices = List(513) { row.copy(id = id(it)) })))) }
        assertFails { encodeBackup(file.copy(inventory = listOf(network.copy(devices = listOf(row.copy(note = "password=fixture")))))) }
    }

    /** Fill a valid local file to the last byte using bounded, annotated rows and UTF-8 notes. */
    private fun fullInventory(evictable: Boolean = false): LanInventory {
        val victim = row.copy(missing = true, note = if (evictable) "" else "keep", alias = "",
            name = "n".repeat(64), source = LanNameSource.MDNS)
        val first = network.copy(devices = listOf(victim))
        val filler = List(2) { part -> InventoryNetwork(id(9000 + part), "Lab", devices = List(512) { i ->
            row.copy(id = id(i), address = ipv4Text(0xc0000200L + i), note = "x")
        }) }
        val base = local(first).copy(networks = listOf(first) + filler)
        var remaining = INVENTORY_BYTES - encodeInventory(base).size
        val padded = filler.map { net -> net.copy(devices = net.devices.map { device ->
            val add = minOf(remaining, 499 * 3)
            remaining -= add
            val tail = listOf("", "x", "é")[add % 3]
            device.copy(note = "x" + "界".repeat(add / 3) + tail)
        }) }
        assertEquals(0, remaining)
        return base.copy(networks = listOf(first) + padded).also { assertEquals(INVENTORY_BYTES, encodeInventory(it).size) }
    }
    @Test fun fullSizeInventoryFitsAndFullBackupIsRejectedAtomically() {
        val full = fullInventory()
        val backup = file.copy(inventory = full.networks)
        assertEquals(full.networks, decodeBackup(encodeBackup(backup)).file.inventory)
        val keys = List(200) { TrustedHostKey("host-$it", "fixture", "A".repeat(16_384), "SHA256:fixture") }
        assertFailsWith<BackupTooLarge> { encodeBackup(backup.copy(knownHosts = keys)) }
    }
    @Test fun fullFileCannotDiscardUserNotesAndEvictsOnlyEligibleMissingRows() {
        val data = fullInventory()
        val net = data.networks.first()
        val incoming = listOf(InventoryObservation("10.0.0.1"))
        fun scan(d: LanInventory) = recordInventoryScan(d, net.id, key, incoming, 200) { id(9900) }
        assertEquals(1, scan(data).skipped)
        val admitted = scan(fullInventory(evictable = true))
        assertEquals(0, admitted.skipped)
        assertEquals(listOf(id(9900)), admitted.data.networks.first().devices.map { it.id })
        encodeInventory(admitted.data)
    }
}
