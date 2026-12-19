package cz.netkit.app.lan

import cz.netkit.shared.lan.*
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlin.test.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest

class LanInventoryStoreTest {
    private val key = "a".repeat(64)
    private val id = UUID.randomUUID().toString()
    private val net = InventoryNetwork(id, "Lab")
    private val initial = LanInventory(1, listOf(net), mapOf(id to InventoryBinding(key, true, true)))
    private val self = "192.0.2.254"
    private val host = InventoryObservation("192.0.2.1")
    private fun fixture(block: (File, LanInventoryStore) -> Unit) {
        val dir = Files.createTempDirectory("lan-inventory-test").toFile()
        try {
            val file = dir.resolve("inventory.json")
            block(file, LanInventoryStore(file))
        } finally { dir.deleteRecursively() }
    }

    @Test fun damagedOversizedOrNewerOriginalSurvivesWritesAndRecovery() {
        for (bad in listOf("{".toByteArray(), byteArrayOf(0xc3.toByte()), ByteArray(INVENTORY_BYTES + 1),
            """{"schema":2,"networks":[],"bindings":{}}""".toByteArray())) fixture { file, store ->
            file.writeBytes(bad)
            assertFails { store.read() }
            assertFails { store.update { LanInventory.empty } }
            assertContentEquals(bad, file.readBytes())
            assertEquals(LanInventory.empty, store.recover())
            assertContentEquals(bad, file.parentFile!!.listFiles()!!.single().readBytes())
            store.update { initial }
            assertEquals(initial, store.recover()) // Recheck, never reset a valid replacement.
            assertEquals(initial, store.read())
        }
    }

    @Test fun serializedReadModifyWritePreservesConcurrentEditsAndFailedUpdate() = fixture { file, store ->
        store.update { initial }
        runBlocking {
            (1..48).map { i -> async(Dispatchers.IO) {
                LanInventoryStore(file).update { data ->
                    val old = data.networks.single()
                    data.replace(old.copy(devices = old.devices + InventoryDevice(UUID.randomUUID().toString(), "192.0.2.$i", 1, 1)))
                }
            } }.awaitAll()
        }
        val before = file.readBytes()
        assertEquals(48, store.read().networks.single().devices.size)
        assertFails { store.update { it.replace(net.copy(label = "x".repeat(65))) } }
        assertContentEquals(before, file.readBytes())
    }

    @Test fun consentIdentityAndCompletedSweepGateDiskWrites() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        fixture { file, store ->
            val owner = LanInventoryController(store, dispatcher)
            fun drain() = testScheduler.runCurrent()
            val identity = LanNetworkIdentity("Lab", "192.0.2.254", Ipv4Subnet.parse("192.0.2.0/24")!!)
            for (identityKey in listOf(inventoryKey(identity.copy(ssid = null), key), inventoryKey(identity.copy(gateway = null), key),
                inventoryKey(identity, null))) {
                assertNull(identityKey)
                owner.enable(identityKey, "Lab")
            }
            val withoutConsent = owner.start(key, self)
            withoutConsent.observe(host); withoutConsent.discoveryFinished(5, LanIdentityMatch.SAME); withoutConsent.flush(key)
            drain()
            assertFalse(file.exists())

            owner.enable(inventoryKey(identity, key), "Lab"); drain()
            val before = file.readBytes()
            val cancelled = owner.start(key, self)
            cancelled.observe(host); cancelled.flush(key)
            drain(); assertContentEquals(before, file.readBytes())
            val lost = owner.start(key, self)
            lost.observe(host); lost.discoveryFinished(8, LanIdentityMatch.SAME); lost.flush("b".repeat(64))
            drain(); assertContentEquals(before, file.readBytes())

            val baseline = owner.start(key, self)
            baseline.observe(host); baseline.observe(InventoryObservation(self))
            baseline.discoveryFinished(10, LanIdentityMatch.SAME); baseline.flush(key, MdnsFindings(mapOf(host.address to MdnsHostName("nas.local", true, true))))
            drain()
            val row = store.read().bound(key)!!.devices.single()
            assertFalse(row.isNew)
            assertEquals(10, row.firstSeen)
            assertEquals("nas.local", row.name)

            val moved = owner.start(key, self)
            val ip = "192.0.2.20"
            moved.observe(InventoryObservation(ip))
            moved.observe(InventoryObservation("192.0.2.4"))
            moved.discoveryFinished(20, LanIdentityMatch.SAME)
            val mdns = MdnsFindings(mapOf(ip to MdnsHostName("nas.local", true, true)))
            moved.flush(key, mdns); moved.flush(key, mdns)
            drain()
            val rows = store.read().bound(key)!!.devices
            assertEquals(2, rows.size)
            assertEquals(ip, rows.single { it.id == row.id }.address)
            assertTrue(rows.single { it.id != row.id }.isNew)
            val partial = owner.start(key, self)
            partial.observe(host); partial.flush(key); drain()
            assertEquals(rows, store.read().bound(key)!!.devices)

            val outdated = owner.start(key, self)
            val empty = owner.start(key, self)
            empty.discoveryFinished(25, LanIdentityMatch.SAME); empty.flush(key)
            outdated.discoveryFinished(30, LanIdentityMatch.SAME); outdated.flush(key); drain()
            assertTrue(store.read().bound(key)!!.devices.all { it.missing })
            assertEquals(25, store.read().bound(key)!!.lastScan)
        }
    }

    @Test fun unavailableIdentityAtSweepEndLeavesExistingFileUntouchedEvenAfterRecovery() = runTest {
        fixture { file, store ->
            store.update { initial }
            val owner = LanInventoryController(store, StandardTestDispatcher(testScheduler))
            testScheduler.runCurrent()
            val before = file.readBytes()
            val identity = LanNetworkIdentity("Lab", self, Ipv4Subnet.parse("192.0.2.0/24")!!)
            for (facts in listOf(LanDeviceNetworkFacts(self, null), LanDeviceNetworkFacts(null, "Lab"),
                LanDeviceNetworkFacts(null, null))) {
                val sweep = owner.start(key, self)
                assertNotNull(owner.ticket(key))
                sweep.observe(host)
                assertFalse(sweep.discoveryFinished(10, compareLanIdentity(identity, facts)))
                // Late mDNS or cancellation can see the original key again after the failed check.
                sweep.flush(key)
                testScheduler.runCurrent()
                assertContentEquals(before, file.readBytes())
                assertNull(owner.state.value.applied)
            }
        }
    }

    @Test fun restoredInventoryNeedsExplicitBindingEvenWithSameSsid() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        fixture { _, store ->
            store.update { mergeInventory(it, listOf(net)) }
            val ctl = LanInventoryController(store, dispatcher)
            testScheduler.runCurrent()
            assertNull(ctl.ticket(key))
            ctl.enable(key, net.label)
            testScheduler.runCurrent()
            val original = store.read().bound(key)!!
            assertNotEquals(net.id, original.id)
            ctl.enable(key, net.label, net.id)
            testScheduler.runCurrent()
            assertEquals(net.id, ctl.ticket(key)?.id)
            assertTrue(original in store.read().networks)
            assertFalse(original.id in store.read().bindings)
            val oldSweep = ctl.start(key, self)
            ctl.pause(net.id); ctl.enable(key, net.label)
            oldSweep.discoveryFinished(10, LanIdentityMatch.SAME); oldSweep.flush(key)
            testScheduler.runCurrent()
            assertNull(store.read().bound(key)?.lastScan)
        }
    }
}
