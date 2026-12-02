package cz.netkit.shared.wol

import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.*

/** SecureOn in the widget path and in the shared `sendWolWake` (zadání 39 po sloučení 36): bound password or nothing. */
class WolWidgetSecureOnTest {
    private val handle = object : WifiNetworkHandle {}
    private val pc = WolDevice("a", "PC A", "02:00:5E:10:00:0A", TargetMode.CUSTOM, "192.0.2.10", 9, createdAt = 1, updatedAt = 1, repeatCount = 2)
    private val password = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
    private val wifi = object : NetworkInfoProvider { override suspend fun currentWifi() = WifiNetworkInfo(handle, "192.0.2.2", 24) }

    private class Store(var state: WolWidgetState) : WolWidgetStore {
        override suspend fun transact(change: (WolWidgetState) -> WolWidgetState) = change(state).also { state = it }
        override suspend fun read() = state
    }
    private class Sender : PacketSender {
        val packets = mutableListOf<ByteArray>()
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) { packets += payload }
    }
    private class Vault(var data: Map<String, SecureOnEntry>, var fail: Boolean = false) : WolSecureOnStore {
        override suspend fun load(): Map<String, SecureOnEntry> { check(!fail); return data }
        override suspend fun save(entries: Map<String, SecureOnEntry>) { data = entries }
    }

    private suspend fun TestScope.widgetTap(vault: WolSecureOnStore?, device: WolDevice = pc): Pair<Store, Sender> {
        val store = Store(configuredWolWidgetState(device))
        val sender = Sender()
        val start = currentTime
        runWolWidgetWake(requireNotNull(wolWidgetView(store.state, 1_000_000).tap), "t", store, { listOf(device) }, wifi, sender,
            { 1_000_000 + currentTime }, { currentTime - start }, redraw = {},
            secureOnPassword = { secureOnPasswordForSend(it, vault) })
        return store to sender
    }

    @Test fun widgetSendsTheBoundPasswordIn108Bytes() = runTest {
        val (store, sender) = widgetTap(Vault(mapOf("a" to SecureOnEntry(password, secureOnBinding(pc)))))
        assertEquals(WolWidgetStatus.SENT, store.state.status)
        assertEquals(listOf(108, 108), sender.packets.map { it.size })
        assertContentEquals(password, sender.packets.first().copyOfRange(102, 108))
    }

    @Test fun widgetWithoutAPasswordStillSendsPlain() = runTest {
        val (store, sender) = widgetTap(Vault(emptyMap()))
        assertEquals(WolWidgetStatus.SENT, store.state.status)
        assertEquals(listOf(102, 102), sender.packets.map { it.size })
        assertEquals(listOf(102, 102), widgetTap(null).second.packets.map { it.size })
    }

    @Test fun widgetWithAnUnusablePasswordSendsNothing() = runTest {
        val protectedPc = pc.copy(secureOnRequired = true)
        val vaults = listOf(
            // Bound to another MAC/target (e.g. left over from an import).
            Vault(mapOf("a" to SecureOnEntry(password, secureOnBinding(pc.copy(customTarget = "192.0.2.99"))))),
            // Unreadable store.
            Vault(mapOf("a" to SecureOnEntry(password, secureOnBinding(protectedPc))), fail = true),
            // Revize 39/4: a readable store from which the protected device's entry vanished.
            Vault(emptyMap()),
        )
        for (vault in vaults) {
            val (store, sender) = widgetTap(vault, protectedPc)
            assertTrue(sender.packets.isEmpty(), "no packet without the bound password")
            assertEquals(WolWidgetStatus.SECURE_ON_UNAVAILABLE, store.state.status)
            assertTrue(wolWidgetView(store.state, 1_000_000).error, "shown as an error")
            assertNull(store.state.sendToken)
        }
        // No store at all (platform without SecureOn) blocks a protected device too.
        assertTrue(widgetTap(null, protectedPc).second.packets.isEmpty())
        // An unreadable store does not block a device that never required a password.
        assertEquals(listOf(102, 102), widgetTap(Vault(emptyMap(), fail = true)).second.packets.map { it.size })
    }

    /** Guarded sender: [beforeWrite] runs after the 108 B packet was built and the socket prepared, before the guarded write. */
    private class GuardedSender(val beforeWrite: suspend (Int) -> Unit) : GuardedPacketSender {
        val packets = mutableListOf<ByteArray>()
        private var index = 0
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) {
            sendUdp(network, host, port, payload) { write -> write(); true }
        }
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray, guard: PacketWriteGuard): Boolean {
            beforeWrite(index++)
            return guard { packets += payload }
        }
    }

    @Test fun targetChangedDuringTheSeriesStopsTheNextWrite() = runTest {
        val protectedPc = pc.copy(secureOnRequired = true, repeatCount = 3)
        val vault = Vault(mapOf("a" to SecureOnEntry(password, secureOnBinding(protectedPc))))
        for (changeBefore in listOf(0, 1)) {
            val store = Store(configuredWolWidgetState(protectedPc))
            val moved = protectedPc.copy(customTarget = "192.0.2.77")
            // The app saves a new target and syncs the widget while the packet is being prepared.
            val sender = GuardedSender { index -> if (index == changeBefore) store.transact { syncWolWidgetState(it, listOf(moved)) } }
            val start = currentTime
            val outcome = runWolWidgetWake(requireNotNull(wolWidgetView(store.state, 1_000_000).tap), "t", store, { listOf(protectedPc) }, wifi,
                sender, { 1_000_000 + currentTime }, { currentTime - start }, redraw = {}, secureOnPassword = { secureOnPasswordForSend(it, vault) })
            assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, outcome)
            assertEquals(changeBefore, sender.packets.size, "the guard refused the write after the change")
            assertTrue(sender.packets.all { it.size == 108 })
            assertNull(store.state.sendToken)
            assertEquals(wolDeviceBindingKey(moved), store.state.bindingKey)
            assertEquals(WolWidgetStatus.READY, store.state.status)
        }
    }

    @Test fun sharedSendUseCaseFailsClosedBeforeAnyPacket() = runTest {
        val sender = Sender()
        val result = sendWolWake(pc, wifi, sender, secureOn = { throw PacketSendException(SendFailure.SECURE_ON_UNAVAILABLE) })
        assertEquals(WolWakeResult.Failed(SendFailure.SECURE_ON_UNAVAILABLE), result)
        assertTrue(sender.packets.isEmpty())
        assertEquals(WolWidgetStatus.SECURE_ON_UNAVAILABLE, wolWidgetStatus(result))
        // An expected password that vanished blocks too; the app passes expectProtected for its known IDs.
        assertFailsWith<PacketSendException> { secureOnPasswordForSend(pc, Vault(emptyMap()), expectProtected = true) }
        assertNull(secureOnPasswordForSend(pc, Vault(emptyMap(), fail = true), protectedOnFailure = false))
    }
}
