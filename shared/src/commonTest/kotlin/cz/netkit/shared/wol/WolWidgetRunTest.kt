package cz.netkit.shared.wol

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * One widget tap end to end over fakes and virtual time (revize kolo 2): drawn identity, reservation
 * loss during the series, double callbacks and the shared 8 s deadline. Test MACs are locally administered.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class WolWidgetRunTest {
    private val handle = object : WifiNetworkHandle {}
    private val pcA = WolDevice("a", "PC A", "02:00:5E:10:00:0A", TargetMode.CUSTOM, "192.0.2.10", 9, createdAt = 1, updatedAt = 1)
    private val pcB = WolDevice("b", "PC B", "02:00:5E:10:00:0B", TargetMode.CUSTOM, "192.0.2.11", 9, createdAt = 2, updatedAt = 2)

    private class Store(var state: WolWidgetState, var transactDelay: Long = 0) : WolWidgetStore {
        private val mutex = Mutex()
        var writes = 0
        override suspend fun transact(change: (WolWidgetState) -> WolWidgetState): WolWidgetState = mutex.withLock {
            delay(transactDelay)
            change(state).also { if (it != state) writes++; state = it }
        }
        override suspend fun read() = mutex.withLock { state }
    }

    /**
     * Guarded sender like the Android transport: [onPacket] stands for the DNS lookup of the packet with
     * that index, [onBind] for the socket setup; then the guard performs the "socket write" that records
     * the packet.
     */
    private class Sender(val onPacket: suspend (Int) -> Unit = {}, val onBind: suspend (Int) -> Unit = {}) : GuardedPacketSender {
        val packets = mutableListOf<Pair<String, String>>()
        val events = mutableListOf<String>()
        private var attempts = 0
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) {
            sendUdp(network, host, port, payload) { write -> write(); true }
        }
        override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray,
            guard: PacketWriteGuard): Boolean {
            val index = attempts++
            onPacket(index)
            onBind(index)
            return guard {
                events += "write"
                packets += host to payload.copyOfRange(6, 12).joinToString(":") { (it.toInt() and 255).toString(16).padStart(2, '0') }
            }
        }
    }

    private val wifi = object : NetworkInfoProvider { override suspend fun currentWifi() = WifiNetworkInfo(handle, "192.0.2.2", 24) }

    private suspend fun TestScope.tap(store: Store, tap: WolWidgetTap, sender: Sender, reservation: String = "t",
        load: suspend () -> List<WolDevice>? = { listOf(pcA, pcB) }, redraws: MutableList<Long> = mutableListOf()): WolWidgetRunOutcome {
        val start = currentTime
        return runWolWidgetWake(tap, reservation, store, load, wifi, sender, { 1_000_000 + currentTime }, { currentTime - start },
            redraw = { redraws += currentTime - start })
    }

    private fun drawn(state: WolWidgetState) = requireNotNull(wolWidgetView(state, 1_000_000).tap)

    @Test fun normalTapSendsTheSeriesAndWritesSent() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        assertEquals(WolWidgetRunOutcome.FINISHED, tap(store, drawn(store.state), sender))
        assertEquals(List(3) { "192.0.2.10" to "02:00:5e:10:00:0a" }, sender.packets)
        assertEquals(WolWidgetStatus.SENT, store.state.status)
        assertNull(store.state.sendToken)
    }

    @Test fun choiceChangedBeforeReservationSendsNothing() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val drawnForA = drawn(store.state)
        store.state = configuredWolWidgetState(pcB, store.state) // user picked B before the callback ran
        val sender = Sender()
        val redraws = mutableListOf<Long>()
        assertEquals(WolWidgetRunOutcome.REFUSED, tap(store, drawnForA, sender, redraws = redraws))
        assertTrue(sender.packets.isEmpty(), "no packet for A, none for B")
        assertEquals(1, redraws.size, "a refused tap redraws the current state")
        assertEquals("b", store.state.deviceId); assertEquals(WolWidgetStatus.READY, store.state.status)
    }

    @Test fun vpnOptInChangeCancelsSeriesBeforeNextWrite() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender(onBind = { index ->
            if (index == 1) store.transact { syncWolWidgetState(it, listOf(pcA.copy(allowVpn = true))) }
        })
        assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, tap(store, drawn(store.state), sender))
        assertEquals(1, sender.packets.size)
        assertNull(store.state.sendToken)
        assertEquals(WolWidgetStatus.READY, store.state.status)
    }

    @Test fun choiceChangedDuringTheSeriesStopsIt() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender { index -> if (index == 1) store.transact { configuredWolWidgetState(pcB, it) } }
        assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, tap(store, drawn(store.state), sender))
        // The first packet went out before the change; the change happened during the second packet's
        // DNS lookup, so its write is skipped: exactly one packet, nothing for B.
        assertEquals(listOf("192.0.2.10" to "02:00:5e:10:00:0a"), sender.packets)
        assertEquals("b", store.state.deviceId); assertEquals(WolWidgetStatus.READY, store.state.status, "B is not overwritten")
    }

    @Test fun choiceChangedDuringTheFirstDnsLookupWritesNothing() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        // Slow DNS of the very first packet; meanwhile the user picks B.
        val sender = Sender { index -> if (index == 0) { delay(800); store.transact { configuredWolWidgetState(pcB, it) } } }
        assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, tap(store, drawn(store.state), sender))
        assertTrue(sender.packets.isEmpty(), "packets: ${sender.packets}")
        assertEquals("b", store.state.deviceId); assertEquals(WolWidgetStatus.READY, store.state.status)
    }

    @Test fun choiceChangedDuringSocketBindWritesNothing() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender(onBind = { index -> if (index == 0) store.transact { configuredWolWidgetState(pcB, it) } })
        assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, tap(store, drawn(store.state), sender))
        assertTrue(sender.packets.isEmpty(), "packets: ${sender.packets}")
        assertEquals("b", store.state.deviceId)
    }

    @Test fun bindingChangeWaitsForTheGuardedWrite() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        lateinit var sender: Sender
        sender = Sender(onBind = { index ->
            // A new choice is requested while the first write is about to happen; it must run either
            // completely before the write (then no write) or after it, never in between.
            if (index == 0) launch { store.transact { configuredWolWidgetState(pcB, it) }; sender.events += "rebind" }
        })
        tap(store, drawn(store.state), sender)
        val rebind = sender.events.indexOf("rebind")
        assertTrue(rebind >= 0, "events: ${sender.events}")
        assertTrue(sender.events.take(rebind).all { it == "write" } && sender.events.drop(rebind + 1).none { it == "write" },
            "no write after the new choice: ${sender.events}")
        assertTrue(sender.packets.size <= 1)
    }

    @Test fun choiceChangedAfterReservationBeforeSendingSendsNothing() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        val outcome = tap(store, drawn(store.state), sender, load = {
            store.transact { configuredWolWidgetState(pcB, it) }
            listOf(pcA, pcB)
        })
        assertEquals(WolWidgetRunOutcome.LOST_RESERVATION, outcome)
        assertTrue(sender.packets.isEmpty())
        assertEquals("b", store.state.deviceId); assertEquals(WolWidgetStatus.READY, store.state.status)
    }

    @Test fun secondCallbackOfTheSameDrawingSendsNothing() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val drawnOnce = drawn(store.state)
        val sender = Sender()
        assertEquals(WolWidgetRunOutcome.FINISHED, tap(store, drawnOnce, sender, reservation = "first"))
        assertEquals(WolWidgetRunOutcome.REFUSED, tap(store, drawnOnce, sender, reservation = "second"))
        assertEquals(3, sender.packets.size)
        // The redrawn button works again.
        assertEquals(WolWidgetRunOutcome.FINISHED, tap(store, drawn(store.state), sender, reservation = "third"))
        assertEquals(6, sender.packets.size)
    }

    @Test fun tapDrawnDuringTheSendIsRefusedAfterIt() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        var drawnWhileSending: WolWidgetTap? = null
        // The SENDING redraw updates the button's action; a tap sent then is delivered after the series.
        val start = currentTime
        runWolWidgetWake(drawn(store.state), "first", store, { listOf(pcA, pcB) }, wifi, sender, { 1_000_000 + currentTime },
            { currentTime - start }, redraw = { if (drawnWhileSending == null) drawnWhileSending = drawn(store.read()) })
        assertEquals(WolWidgetRunOutcome.REFUSED, tap(store, requireNotNull(drawnWhileSending), sender, reservation = "second"))
        assertEquals(3, sender.packets.size)
    }

    @Test fun deletedDeviceIsReportedWithoutSending() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        assertEquals(WolWidgetRunOutcome.DEVICE_GONE, tap(store, drawn(store.state), sender, load = { listOf(pcB) }))
        assertTrue(sender.packets.isEmpty())
        assertEquals(WolWidgetStatus.DELETED, store.state.status)
    }

    @Test fun slowStepsShareOneDeadlineAndTheResultIsStillWritten() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        val start = currentTime
        // Loading devices eats almost the whole send budget: no time left to send.
        tap(store, drawn(store.state), sender, load = { delay(WOL_WIDGET_TIMEOUT_MS - WOL_WIDGET_WRITE_RESERVE_MS - 10); listOf(pcA) })
        assertTrue(currentTime - start <= WOL_WIDGET_TIMEOUT_MS, "took ${currentTime - start} ms")
        assertTrue(sender.packets.size < 3)
        assertEquals(WolWidgetStatus.FAILED, store.state.status, "result written within the reserve")
        assertNull(store.state.sendToken)
    }

    @Test fun hangingStoreNeverExceedsTheDeadline() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        val start = currentTime
        val redraws = mutableListOf<Long>()
        // After the reservation every transaction hangs: the final write gets only the real remaining time.
        tap(store, drawn(store.state), sender, load = { store.transactDelay = 60_000; listOf(pcA) }, redraws = redraws)
        assertTrue(currentTime - start <= WOL_WIDGET_TIMEOUT_MS, "took ${currentTime - start} ms")
        // Each write needs the store transaction that confirms the reservation: a hanging store sends nothing.
        assertEquals(0, sender.packets.size)
        // The write did not finish, so there was no final redraw; the reservation expires on its own.
        assertTrue(redraws.all { it <= WOL_WIDGET_TIMEOUT_MS })
        assertEquals(WolWidgetStatus.SENDING, store.state.status)
    }

    @Test fun sendTimeoutLeavesTheReserveForTheResult() = runTest {
        val store = Store(configuredWolWidgetState(pcA))
        val sender = Sender()
        val start = currentTime
        val redraws = mutableListOf<Long>()
        // The send itself runs into the send budget (DNS never answers), leaving exactly the reserve.
        val slow = object : PacketSender {
            override suspend fun sendUdp(network: WifiNetworkHandle, host: String, port: Int, payload: ByteArray) = delay(60_000)
        }
        runWolWidgetWake(drawn(store.state), "t", store, { listOf(pcA) }, wifi, slow, { 1_000_000 + currentTime },
            { currentTime - start }, redraw = { redraws += currentTime - start })
        assertTrue(currentTime - start <= WOL_WIDGET_TIMEOUT_MS)
        assertEquals(WolWidgetStatus.FAILED, store.state.status, "timeout of the send is a failure")
        assertTrue(sender.packets.isEmpty())
    }

    @Test fun eachDrawingHasItsOwnIntentData() {
        val a = WolWidgetTap(wolDeviceKey(pcA), 3)
        val b = WolWidgetTap(wolDeviceKey(pcB), 4)
        val dataA = wolWidgetWakeData(7, a)
        // Another device, revision or widget → another URI → another PendingIntent (no shared extras).
        assertTrue(setOf(dataA, wolWidgetWakeData(7, b), wolWidgetWakeData(7, a.copy(revision = 4)), wolWidgetWakeData(8, a)).size == 4)
        assertEquals(7 to a, parseWolWidgetWakeData(dataA))
        listOf(null, "", "$dataA/x", dataA.uppercase(), "netkit-wol-widget://wake/7/${a.deviceKey}", "netkit-wol-widget://wake/-1/${a.deviceKey}/3",
            "netkit-wol-widget://wake/7/192.168.1.10/3", "http://wake/7/${a.deviceKey}/3", "netkit-wol-widget://wake/9999999999/${a.deviceKey}/3",
            "netkit-wol-widget://wake/2147483648/${a.deviceKey}/3", "netkit-wol-widget://wake/7/${a.deviceKey}/9223372036854775808",
            "netkit-wol-widget://wake/12345678901/${a.deviceKey}/3")
            .forEach { assertNull(parseWolWidgetWakeData(it), "accepted: $it") }
        // Edge values the generator produces round-trip (widget ID 1 000 000 000 and more, any Long revision).
        for (tap in listOf(7 to a, 1_000_000_000 to a, Int.MAX_VALUE to a.copy(revision = Long.MAX_VALUE), 0 to a.copy(revision = 0))) {
            assertEquals(tap, parseWolWidgetWakeData(wolWidgetWakeData(tap.first, tap.second)))
        }
    }
}
