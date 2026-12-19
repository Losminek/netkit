package cz.netkit.shared.lan

import kotlin.test.*

class LanInventoryTest {
    private val a = InventoryDevice("A", "192.0.2.1", 1, 1, "02:00:00:00:00:01", "NAS", LanNameSource.NETBIOS, "Archive")
    private val b = a.copy(id = "B", address = "192.0.2.2", mac = "02:00:00:00:00:02", name = "Printer", alias = "")
    private fun host(row: InventoryDevice, ip: String = row.address, mac: String? = row.mac, name: String? = row.name,
        source: LanNameSource = row.source!!) = InventoryObservation(ip, mac, listOfNotNull(lanDeviceName(source, name)))

    private fun matches(saved: List<InventoryDevice>, hosts: List<InventoryObservation>, expected: Map<String, String>) {
        for (old in listOf(saved, saved.reversed())) for (scan in listOf(hosts, hosts.reversed())) {
            val result = matchInventory(old, scan).mapValues { it.value.id }
            assertEquals(expected, result)
            assertEquals(result.size, result.values.toSet().size)
        }
    }

    @Test fun macWinsEvenWhenAddressesAreSwappedAndNamesChange() {
        matches(listOf(a, b), listOf(host(a, b.address, name = "Changed"), host(b, a.address)),
            mapOf(a.address to b.id, b.address to a.id))
    }
    @Test fun addressRequiresCompatibleMacAndNameOfSameSource() {
        matches(listOf(a), listOf(host(a, mac = null)), mapOf(a.address to a.id))
        matches(listOf(a), listOf(host(a, mac = null, name = "other", source = LanNameSource.PTR)), mapOf(a.address to a.id))
        matches(listOf(a), listOf(host(a, mac = b.mac)), emptyMap())
        matches(listOf(a), listOf(host(a, mac = null, name = b.name)), emptyMap())
    }
    @Test fun uniqueStrongNameCanMoveWhenOldAddressIsAbsent() {
        for (source in listOf(LanNameSource.NETBIOS, LanNameSource.MDNS, LanNameSource.PTR)) {
            val row = a.copy(source = source)
            val moved = host(row, b.address, mac = null, name = "nas")
            matches(listOf(row), listOf(moved), if (source == LanNameSource.PTR) emptyMap() else mapOf(b.address to a.id))
            matches(listOf(row), listOf(moved, host(b, a.address)), emptyMap())
            matches(listOf(row), listOf(moved.copy(mac = b.mac)), emptyMap())
        }
    }
    @Test fun duplicateMacOrNameOnEitherSideCannotMoveAnnotations() {
        val moved = host(a, "192.0.2.3")
        matches(listOf(a, b.copy(mac = a.mac, name = a.name)), listOf(moved), emptyMap())
        matches(listOf(a), listOf(moved, moved.copy(address = b.address)), emptyMap())
        matches(listOf(a, b.copy(name = a.name)), listOf(moved.copy(mac = null)), emptyMap())
        matches(listOf(a, b.copy(name = a.name, source = LanNameSource.MDNS)), listOf(moved.copy(mac = null)), emptyMap())
        matches(listOf(a), listOf(moved.copy(mac = null), host(b, name = a.name, source = LanNameSource.MDNS)), emptyMap())
        matches(listOf(a, b.copy(mac = a.mac)), listOf(moved.copy(names = emptyList())), emptyMap())
        matches(listOf(a, b.copy(mac = a.mac)), listOf(host(a)), mapOf(a.address to a.id))
    }
    @Test fun distinctNameSourcesPointingAtTwoRowsAreAmbiguous() {
        val second = b.copy(source = LanNameSource.MDNS)
        val moved = host(a, "192.0.2.3", mac = null)
        matches(listOf(a, second), listOf(moved.copy(names = moved.names + LanDeviceName(LanNameSource.MDNS, "Printer"))), emptyMap())
    }
    @Test fun wolDraftUsesMatchedAnnotationsAndNeverCachedMacOfPreviousIpOwner() {
        val device = LanDevice(a.address, listOf(LanDeviceName(LanNameSource.NETBIOS, "Previous")),
            firstSeenElapsedMs = 0, lastSeenElapsedMs = 1, method = LanAliveMethod.TCP, netBiosMac = b.mac)
        val draft = (liveInventoryWolAction(device, a, emptyList()) as LanWolAction.Add).draft
        assertEquals(a.alias, draft.name)
        assertEquals(a.mac, draft.mac)
        val unknown = a.copy(alias = "", name = null, source = null, mac = null)
        val blank = (liveInventoryWolAction(device, unknown, emptyList()) as LanWolAction.Add).draft
        assertEquals(a.address, blank.name)
        assertEquals("", blank.mac)
    }

    @Test fun fullNetworkEvictsOldestUnannotatedMissingRowOnly() {
        val rows = List(512) { i -> InventoryDevice(i.toString(), ipv4Text(0xc0000200L + i), i.toLong(), i.toLong(),
            note = if (i == 0) "keep" else "", alias = if (i == 1) "keep" else "") }
        val net = InventoryNetwork("net", "Lab", 100, rows)
        val data = LanInventory(1, listOf(net), mapOf(net.id to InventoryBinding("key", true, false)))
        val hosts = listOf(InventoryObservation(rows[2].address), InventoryObservation("10.0.0.1"))
        fun scan(input: LanInventory) = recordInventoryScan(input, net.id, "key", hosts, 999) { "new" }
        val accepted = scan(data)
        assertEquals(0, accepted.skipped)
        val result = accepted.data.networks.single().devices
        assertEquals(512, result.size)
        assertFalse(result.any { it.id == "3" })
        assertTrue(result.single { it.id == "new" }.isNew)
        assertEquals(setOf("2", "new"), result.filterNot { it.missing }.map { it.id }.toSet())
        val protected = scan(data.replace(net.copy(devices = rows.map { it.copy(note = "keep") })))
        assertEquals(1, protected.skipped)
        assertEquals(rows.map { it.id }, protected.data.networks.single().devices.map { it.id })
    }
}
