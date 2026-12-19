package cz.netkit.shared.wol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class WolSecureOnTest {
    private val mac = parseMac("AA:BB:CC:DD:EE:FF")!!
    private val password = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)

    @Test fun passwordFormsAndPacketLength() {
        assertContentEquals(password, parseSecureOn("11:22:33:44:55:66"))
        assertContentEquals(password, parseSecureOn(" 11-22-33-44-55-66 "))
        assertContentEquals(byteArrayOf(192.toByte(), 0, 2, 7), parseSecureOn("192.0.2.7"))
        listOf("", "11:22:33:44:55", "11:22:33:44:55:66:77", "11:22-33:44:55:66", "1122.3344.5566", "112233445566", "gg:22:33:44:55:66", "192.0.2", "256.0.0.1")
            .forEach { assertNull(parseSecureOn(it), it) }
        val packet = secureOnMagicPacket(mac, password)
        assertEquals(108, packet.size)
        assertContentEquals(magicPacket(mac), packet.copyOfRange(0, 102))
        assertContentEquals(password, packet.copyOfRange(102, 108))
        assertEquals(106, secureOnMagicPacket(mac, parseSecureOn("192.0.2.7")).size)
        assertContentEquals(magicPacket(mac), secureOnMagicPacket(mac, null))
        assertFailsWith<IllegalArgumentException> { secureOnMagicPacket(mac, ByteArray(5)) }
    }

    @Test fun draftValidationAndMaskedToString() {
        val draft = WolDeviceDraft(name = "PC", mac = "AA:BB:CC:DD:EE:FF", secureOn = "11:22:33:44:55:66")
        assertTrue(validateDevice(draft).isValid)
        assertEquals(setOf(DeviceField.SECURE_ON), validateDevice(draft.copy(secureOn = "11:22")).errors)
        assertFalse("11:22:33:44:55:66" in draft.toString())
        assertTrue("***" in draft.toString())
    }

    @Test fun vaultRoundTripIsStrictAndBound() {
        val vault = encodeSecureOnVault(mapOf("one" to SecureOnEntry(password, "AA|CUSTOM|x|9"), "two" to SecureOnEntry(byteArrayOf(1, 2, 3, 4), "BB|AUTO_BROADCAST||9")))
        val decoded = decodeSecureOnVault(vault)
        assertContentEquals(password, decoded.getValue("one").password)
        assertEquals("AA|CUSTOM|x|9", decoded.getValue("one").binding)
        assertContentEquals(byteArrayOf(1, 2, 3, 4), decoded.getValue("two").password)
        assertFalse("112233445566" in SecureOnEntry(password, "b").toString())
        listOf("""{"v":1,"p":{}}""", """{"v":2,"p":{"a":{"h":"11223","b":"x"}}}""", """{"v":2,"p":{"a":{"h":"1122334455GG","b":"x"}}}""",
            """{"v":2,"p":{"a":{"h":"11223344","b":""}}}""", """{"v":2,"p":{"a":"11223344"}}""", """{"v":2,"p":{}, "x":1}""", "nope")
            .forEach { assertFailsWith<IllegalArgumentException>(it) { decodeSecureOnVault(it.encodeToByteArray()) } }
    }

    @Test fun passwordIsReturnedOnlyForTheBoundMacAndTarget() {
        val device = WolDevice("pc", "PC", "aa-bb-cc-dd-ee-ff", TargetMode.CUSTOM, "NAS.lan", 9, createdAt = 1, updatedAt = 1)
        val vault = mapOf("pc" to SecureOnEntry(password, secureOnBinding(device)))
        assertContentEquals(password, secureOnPasswordFor(device, vault))
        assertContentEquals(password, secureOnPasswordFor(device.copy(name = "Renamed", mac = "AA:BB:CC:DD:EE:FF", customTarget = "nas.lan"), vault))
        assertNull(secureOnPasswordFor(device.copy(mac = "AA:BB:CC:DD:EE:01"), vault))
        assertNull(secureOnPasswordFor(device.copy(customTarget = "192.168.1.9"), vault))
        assertNull(secureOnPasswordFor(device.copy(targetMode = TargetMode.LIMITED_BROADCAST), vault))
        assertNull(secureOnPasswordFor(device.copy(port = 7), vault))
        assertNull(secureOnPasswordFor(device.copy(id = "other"), vault))
    }

    @Test fun exportNeverCarriesThePasswordAndImportRejectsIt() {
        // WolDevice has no password field, so neither format can contain one.
        val device = WolDevice("one", "PC", "AA:BB:CC:DD:EE:FF", TargetMode.CUSTOM, "192.168.1.255", 9, createdAt = 1, updatedAt = 1)
        val json = encodeWolExport(listOf(device)).decodeToString()
        val csv = encodeWolCsvExport(listOf(device), { null }, "Default").decodeToString()
        for (text in listOf(json, csv)) {
            assertFalse("\"secureOn\":" in text, text)
            assertFalse("11:22:33:44:55:66" in text.uppercase().lowercase(), text)
            assertFalse("112233445566" in text, text)
        }
        // The Webb CSV column exists but is always empty.
        assertTrue(csv.lines()[2].endsWith("\"-1\",\"\""), csv)
        val field = "secure" + "On"
        val extended = json.replace("\"probeDelaySeconds\":20", "\"probeDelaySeconds\":20,\"$field\":\"11-22-33-44-55-66\"")
        assertNotEquals(json, extended)
        assertEquals(WolImportFailure.UNKNOWN_FIELD, assertFailsWith<WolImportException> { decodeWolImport(extended.encodeToByteArray()) }.reason)
    }

    private class Store(var data: List<WolDevice> = emptyList()) : WolDeviceStore {
        override suspend fun load(): List<WolDevice> = data
        override suspend fun save(devices: List<WolDevice>) { data = devices }
    }
    private class Store2(var data: List<WolDevice> = emptyList()) : WolDeviceStore {
        var failSave = false
        override suspend fun load(): List<WolDevice> = data
        override suspend fun save(devices: List<WolDevice>) { check(!failSave); data = devices }
    }
    private class Vault(var data: Map<String, SecureOnEntry> = emptyMap()) : WolSecureOnStore {
        var failLoad = false
        var failSave = false
        var writes = 0
        override suspend fun load(): Map<String, SecureOnEntry> { check(!failLoad); return data }
        override suspend fun save(entries: Map<String, SecureOnEntry>) { check(!failSave); writes++; data = entries; failLoad = false }
    }
    private fun bound(device: WolDevice, bytes: ByteArray = password) = SecureOnEntry(bytes, secureOnBinding(device))
    private class Sender : PacketSender {
        val packets = mutableListOf<ByteArray>()
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) { packets += payload }
    }
    private val wifi = object : NetworkInfoProvider {
        override suspend fun currentWifi() = WifiNetworkInfo(object : WifiNetworkHandle {}, "192.168.1.30", 24)
    }

    @Test fun editorVpnOptInKeepsBoundPasswordAndOtherModesClearOptIn() = runTest {
        val device = WolDevice("pc", "PC", "02:00:5E:10:00:01", TargetMode.CUSTOM, "192.0.2.9",
            createdAt = 1, updatedAt = 1, repeatCount = 1, secureOnRequired = true)
        val store = Store(listOf(device))
        val vault = Vault(mapOf(device.id to bound(device)))
        val sender = Sender()
        val controller = WolController(store, wifi, sender, this, { 2 }, { "unused" }, secureOn = vault)
        advanceUntilIdle()
        controller.edit(device.id)
        controller.updateDraft(assertNotNull(controller.state.value.draft).copy(allowVpn = true))
        controller.save()
        advanceUntilIdle()
        assertTrue(store.data.single().allowVpn)
        assertEquals(0, vault.writes)
        controller.wake(device.id)
        advanceUntilIdle()
        assertContentEquals(password, sender.packets.single().copyOfRange(102, 108))

        controller.edit(device.id)
        val draft = assertNotNull(controller.state.value.draft)
        assertTrue(draft.allowVpn)
        controller.updateDraft(draft.copy(targetMode = TargetMode.AUTO_BROADCAST))
        controller.save()
        advanceUntilIdle()
        assertFalse(store.data.single().allowVpn)
        assertFalse("allowVpn" in encodeWolExport(store.data).decodeToString())
    }

    @Test fun controllerStoresUsesKeepsAndRemovesThePassword() = runTest {
        val store = Store(); val vault = Vault(); val sender = Sender()
        val c = WolController(store, wifi, sender, this, { 1 }, { "pc" }, secureOn = vault)
        advanceUntilIdle()
        c.add(); c.updateDraft(WolDeviceDraft(name = "PC", mac = "AA:BB:CC:DD:EE:FF", repeatCount = "1", secureOn = "11:22:33:44:55:66")); c.save()
        advanceUntilIdle()
        assertEquals(setOf("pc"), c.state.value.secureOnIds)
        assertContentEquals(password, vault.data.getValue("pc").password)
        assertEquals(secureOnBinding(store.data.single()), vault.data.getValue("pc").binding)
        assertTrue(store.data.single().secureOnRequired, "the persistent flag, not the password, is in the device list")
        c.wake("pc"); advanceUntilIdle()
        assertEquals(108, sender.packets.single().size)
        assertContentEquals(password, sender.packets.single().copyOfRange(102, 108))

        // Editing without typing keeps it; the draft never holds the stored value.
        c.edit("pc")
        val draft = assertNotNull(c.state.value.draft)
        assertTrue(draft.secureOnStored); assertEquals("", draft.secureOn)
        c.updateDraft(draft.copy(name = "PC2")); c.save(); advanceUntilIdle()
        assertContentEquals(password, vault.data.getValue("pc").password)
        // The owner's own edit of MAC/target re-binds the kept password.
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(mac = "AA:BB:CC:DD:EE:01")); c.save(); advanceUntilIdle()
        assertEquals(secureOnBinding(store.data.single()), vault.data.getValue("pc").binding)
        assertEquals(setOf("pc"), c.state.value.secureOnIds)
        c.wake("pc"); advanceUntilIdle()
        assertEquals(108, sender.packets.last().size)
        // Remove.
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(secureOnRemove = true)); c.save(); advanceUntilIdle()
        assertTrue(vault.data.isEmpty()); assertEquals(emptySet(), c.state.value.secureOnIds)
        c.wake("pc"); advanceUntilIdle()
        assertEquals(102, sender.packets.last().size)
    }

    @Test fun deletePrunesAndUnreadableStoreBlocksOnlyPossiblyProtectedDevices() = runTest {
        val devices = listOf(WolDevice("a", "A", "AA:BB:CC:DD:EE:01", TargetMode.AUTO_BROADCAST, createdAt = 1, updatedAt = 1, repeatCount = 1),
            WolDevice("b", "B", "AA:BB:CC:DD:EE:02", TargetMode.AUTO_BROADCAST, createdAt = 1, updatedAt = 1, repeatCount = 1))
        val vault = Vault(mapOf("a" to bound(devices[0]), "ghost" to SecureOnEntry(password, "x")))
        val sender = Sender()
        val c = WolController(Store(devices), wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        assertEquals(setOf("a"), c.state.value.secureOnIds)
        c.delete("a"); advanceUntilIdle()
        assertTrue(vault.data.isEmpty(), "deleted and orphan entries are pruned")

        // A store that was readable at start but fails at send time: a device without a password still wakes.
        vault.failLoad = true
        c.wake("b"); advanceUntilIdle()
        assertEquals(102, sender.packets.single().size)

        // Unreadable at start: every send fails closed rather than going out without a configured password.
        val broken = Vault(mapOf("b" to bound(devices[1]))).also { it.failLoad = true }
        val sender2 = Sender()
        val c2 = WolController(Store(devices), wifi, sender2, this, { 1 }, { "new" }, secureOn = broken)
        advanceUntilIdle()
        assertTrue(c2.state.value.secureOnFailed)
        c2.wake("b"); advanceUntilIdle()
        assertTrue(sender2.packets.isEmpty())
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c2.state.value.outcomes.getValue("b").reason)
        assertEquals(WolMessage.SECURE_ON_UNAVAILABLE, c2.state.value.message)
        // Typing a new password replaces the unreadable store.
        c2.edit("b"); c2.updateDraft(assertNotNull(c2.state.value.draft).copy(secureOn = "192.0.2.9")); c2.save(); advanceUntilIdle()
        assertFalse(c2.state.value.secureOnFailed)
        c2.wake("b"); advanceUntilIdle()
        assertEquals(106, sender2.packets.single().size)
    }

    @Test fun failedDeleteKeepsThePassword() = runTest {
        val device = WolDevice("a", "A", "AA:BB:CC:DD:EE:01", TargetMode.AUTO_BROADCAST, createdAt = 1, updatedAt = 1, repeatCount = 1)
        val store = Store2(listOf(device)).also { it.failSave = true }
        val vault = Vault(mapOf("a" to bound(device)))
        val c = WolController(store, wifi, Sender(), this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        c.delete("a"); advanceUntilIdle()
        assertEquals(WolMessage.SAVE_FAILED, c.state.value.message)
        assertEquals(listOf(device), c.state.value.devices)
        assertTrue("a" in vault.data, "the password is removed only after the device list was saved")
        assertEquals(0, vault.writes)
    }

    @Test fun importReplacingADeviceDropsItsPasswordAndForeignBindingNeverSends() = runTest {
        val local = WolDevice("pc", "PC", "AA:BB:CC:DD:EE:01", TargetMode.CUSTOM, "192.168.1.10", 9, createdAt = 1, updatedAt = 1, repeatCount = 1)
        val vault = Vault(mapOf("pc" to bound(local)))
        val sender = Sender()
        val c = WolController(Store2(listOf(local)), wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        assertEquals(setOf("pc"), c.state.value.secureOnIds)
        val foreign = local.copy(name = "Other", mac = "AA:BB:CC:DD:EE:99", customTarget = "192.168.1.99", updatedAt = 2)
        assertTrue(c.previewImport(listOf(foreign)))
        c.confirmImport(); advanceUntilIdle()
        assertFalse("pc" in vault.data, "import drops the entry of a replaced ID")
        assertEquals(emptySet(), c.state.value.secureOnIds)
        c.wake("pc"); advanceUntilIdle()
        assertEquals(102, sender.packets.single().size)

        // Fail-closed (revize 39/2): an entry bound to another card blocks the wake, neither its password nor none is sent.
        val stale = Vault(mapOf("pc" to bound(local)))
        val sender2 = Sender()
        val c2 = WolController(Store2(listOf(foreign)), wifi, sender2, this, { 1 }, { "new" }, secureOn = stale)
        advanceUntilIdle()
        assertEquals(emptySet(), c2.state.value.secureOnIds)
        c2.wake("pc"); advanceUntilIdle()
        assertTrue(sender2.packets.isEmpty())
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c2.state.value.outcomes.getValue("pc").reason)
        // The editor says so; saving without a password deletes the stale entry, then the wake goes out plain.
        c2.edit("pc")
        val draft = assertNotNull(c2.state.value.draft)
        assertTrue(draft.secureOnStale); assertFalse(draft.secureOnStored)
        c2.save(); advanceUntilIdle()
        assertFalse("pc" in stale.data)
        c2.wake("pc"); advanceUntilIdle()
        assertEquals(102, sender2.packets.single().size)
    }

    private val local = WolDevice("pc", "PC", "AA:BB:CC:DD:EE:01", TargetMode.CUSTOM, "192.168.1.10", 9, createdAt = 1, updatedAt = 1, repeatCount = 1)
    private val foreign = local.copy(name = "Other", mac = "AA:BB:CC:DD:EE:99", customTarget = "192.168.1.99", updatedAt = 2)

    @Test fun importWhoseListSaveFailsKeepsThePassword() = runTest {
        val store = Store2(listOf(local)); val vault = Vault(mapOf("pc" to bound(local))); val sender = Sender()
        val c = WolController(store, wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        store.failSave = true
        assertTrue(c.previewImport(listOf(foreign)))
        c.confirmImport(); advanceUntilIdle()
        assertEquals(WolMessage.SAVE_FAILED, c.state.value.message)
        assertEquals(listOf(local), c.state.value.devices)
        assertEquals(bound(local), vault.data["pc"], "the vault is changed only after the list is saved")
        c.wake("pc"); advanceUntilIdle()
        assertEquals(108, sender.packets.single().size)
    }

    @Test fun importWhoseVaultUpdateFailsBlocksTheReplacedDevice() = runTest {
        val vault = Vault(mapOf("pc" to bound(local))); val sender = Sender()
        val c = WolController(Store2(listOf(local)), wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        vault.failSave = true
        assertTrue(c.previewImport(listOf(foreign)))
        c.confirmImport(); advanceUntilIdle()
        assertEquals(listOf(foreign), c.state.value.devices)
        assertTrue("pc" in vault.data)
        c.wake("pc"); advanceUntilIdle()
        assertTrue(sender.packets.isEmpty(), "never the old card's password, never a packet without the expected one")
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c.state.value.outcomes.getValue("pc").reason)
    }

    @Test fun rebindWriteFailureKeepsTheEditorAndTheOldConfiguration() = runTest {
        val store = Store2(listOf(local)); val vault = Vault(mapOf("pc" to bound(local))); val sender = Sender()
        val c = WolController(store, wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(mac = "AA:BB:CC:DD:EE:02"))
        vault.failSave = true
        c.save(); advanceUntilIdle()
        assertEquals(WolMessage.SAVE_FAILED, c.state.value.message)
        assertNotNull(c.state.value.draft, "the editor stays open")
        assertEquals(listOf(local), store.data)
        c.cancelEdit()
        c.wake("pc"); advanceUntilIdle()
        assertEquals(108, sender.packets.single().size)
    }

    @Test fun failedListSaveAfterRebindRollsBackOrFailsClosed() = runTest {
        val store = Store2(listOf(local)); val vault = Vault(mapOf("pc" to bound(local))); val sender = Sender()
        val c = WolController(store, wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(mac = "AA:BB:CC:DD:EE:02"))
        store.failSave = true
        c.save(); advanceUntilIdle()
        assertEquals(bound(local), vault.data["pc"], "rolled back to the old binding")
        c.cancelEdit(); c.wake("pc"); advanceUntilIdle()
        assertEquals(108, sender.packets.single().size)

        // The rollback itself fails: the entry stays bound to the unsaved MAC, so the old device is blocked, not sent plain.
        val vault2 = object : WolSecureOnStore {
            var data = mapOf("pc" to bound(local)); var saves = 0
            override suspend fun load() = data
            override suspend fun save(entries: Map<String, SecureOnEntry>) { check(++saves == 1); data = entries }
        }
        val sender2 = Sender()
        val c2 = WolController(Store2(listOf(local)).also { it.failSave = true }, wifi, sender2, this, { 1 }, { "new" }, secureOn = vault2)
        advanceUntilIdle()
        c2.edit("pc"); c2.updateDraft(assertNotNull(c2.state.value.draft).copy(mac = "AA:BB:CC:DD:EE:02")); c2.save(); advanceUntilIdle()
        assertEquals(SecureOnEntry(password, secureOnBinding(local.copy(mac = "AA:BB:CC:DD:EE:02"))), vault2.data["pc"])
        c2.cancelEdit(); c2.wake("pc"); advanceUntilIdle()
        assertTrue(sender2.packets.isEmpty())
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c2.state.value.outcomes.getValue("pc").reason)
    }

    @Test fun importVaultFailureThenEditWithoutPasswordNeverRebinds() = runTest {
        val vault = Vault(mapOf("pc" to bound(local))); val sender = Sender()
        val c = WolController(Store2(listOf(local)), wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        vault.failSave = true
        assertTrue(c.previewImport(listOf(foreign)))
        c.confirmImport(); advanceUntilIdle()
        assertEquals(listOf(foreign), c.state.value.devices)
        // Flags are recomputed from the vault and the new list although dropping the entry failed.
        assertEquals(emptySet(), c.state.value.secureOnIds)
        c.edit("pc")
        val draft = assertNotNull(c.state.value.draft)
        assertFalse(draft.secureOnStored); assertTrue(draft.secureOnStale)
        // Even a draft that claims a stored password cannot re-bind the old card's password to the imported one.
        c.updateDraft(draft.copy(secureOnStored = true, name = "Imported"))
        c.save(); advanceUntilIdle()
        assertEquals(bound(local), vault.data["pc"], "the old password stays bound to the old card")
        c.cancelEdit()
        c.wake("pc"); advanceUntilIdle()
        assertTrue(sender.packets.isEmpty())
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c.state.value.outcomes.getValue("pc").reason)
    }

    private class GatedStore(var data: List<WolDevice>) : WolDeviceStore {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var fail = false
        var gated = false
        override suspend fun load(): List<WolDevice> = data
        override suspend fun save(devices: List<WolDevice>) { if (gated) gate.await(); check(!fail); data = devices }
    }

    @Test fun cancellingTheScopeDuringTheListSaveStillRollsBackOrCompletes() = runTest {
        for (listSaveFails in listOf(true, false)) {
            val job = kotlinx.coroutines.Job()
            val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + job)
            val store = GatedStore(listOf(local)); val vault = Vault(mapOf("pc" to bound(local)))
            val c = WolController(store, wifi, Sender(), scope, { 1 }, { "new" }, secureOn = vault)
            advanceUntilIdle()
            store.gated = true; store.fail = listSaveFails
            c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(mac = "AA:BB:CC:DD:EE:02")); c.save()
            runCurrent()
            val moved = local.copy(mac = "AA:BB:CC:DD:EE:02")
            assertEquals(secureOnBinding(moved), vault.data.getValue("pc").binding, "re-bound before the list save")
            job.cancel()
            store.gate.complete(Unit)
            advanceUntilIdle()
            if (listSaveFails) {
                assertEquals(listOf(local), store.data)
                assertEquals(bound(local), vault.data["pc"], "rollback ran despite the cancelled scope")
            } else {
                assertEquals(moved.mac, store.data.single().mac)
                assertEquals(secureOnBinding(store.data.single()), vault.data.getValue("pc").binding, "list and vault stay consistent")
            }
        }
    }

    @Test fun unreadableStoreIsNotOverwrittenWhileOtherDevicesRequireAPassword() = runTest {
        val other = WolDevice("b", "B", "AA:BB:CC:DD:EE:02", TargetMode.AUTO_BROADCAST, createdAt = 1, updatedAt = 1, repeatCount = 1, secureOnRequired = true)
        val vault = Vault(mapOf("b" to bound(other))).also { it.failLoad = true }
        val store = Store2(listOf(local, other))
        val c = WolController(store, wifi, Sender(), this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(secureOn = "11:22:33:44:55:66")); c.save(); advanceUntilIdle()
        assertEquals(WolMessage.SAVE_FAILED, c.state.value.message)
        assertEquals(0, vault.writes, "the other device's password is not silently dropped")
        assertFalse(store.data.first { it.id == "pc" }.secureOnRequired)
        // Without another protected device the unreadable store may be replaced by the typed password.
        val vault2 = Vault(mapOf("x" to SecureOnEntry(password, "x"))).also { it.failLoad = true }
        val store2 = Store2(listOf(local, other.copy(secureOnRequired = false)))
        val c2 = WolController(store2, wifi, Sender(), this, { 1 }, { "new" }, secureOn = vault2)
        advanceUntilIdle()
        c2.edit("pc"); c2.updateDraft(assertNotNull(c2.state.value.draft).copy(secureOn = "11:22:33:44:55:66")); c2.save(); advanceUntilIdle()
        assertEquals(setOf("pc"), vault2.data.keys)
        assertTrue(store2.data.first { it.id == "pc" }.secureOnRequired)
    }

    @Test fun persistentFlagBlocksWhenTheEntryVanishesUntilRemovedOnPurpose() = runTest {
        val protectedPc = local.copy(secureOnRequired = true)
        val vault = Vault(emptyMap()); val sender = Sender(); val store = Store2(listOf(protectedPc))
        val c = WolController(store, wifi, sender, this, { 1 }, { "new" }, secureOn = vault)
        advanceUntilIdle()
        c.wake("pc"); advanceUntilIdle()
        assertTrue(sender.packets.isEmpty())
        assertEquals(SendFailure.SECURE_ON_UNAVAILABLE, c.state.value.outcomes.getValue("pc").reason)
        // The editor flags it; saving without a password keeps the protection, removing it on purpose clears it.
        c.edit("pc"); assertTrue(assertNotNull(c.state.value.draft).secureOnStale)
        c.save(); advanceUntilIdle()
        assertTrue(store.data.single().secureOnRequired)
        c.edit("pc"); c.updateDraft(assertNotNull(c.state.value.draft).copy(secureOnRemove = true)); c.save(); advanceUntilIdle()
        assertFalse(store.data.single().secureOnRequired)
        c.wake("pc"); advanceUntilIdle()
        assertEquals(102, sender.packets.single().size)
    }
}
