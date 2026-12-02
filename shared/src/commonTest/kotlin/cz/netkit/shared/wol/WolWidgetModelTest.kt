package cz.netkit.shared.wol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** Content of the WoL widget (zadání 36 AC-004) and its transactions (revize kolo 1 a 2). */
class WolWidgetModelTest {
    private val handle = object : WifiNetworkHandle {}
    private val pc = WolDevice("pc", "Pracovní PC", "02:00:5E:10:00:01", TargetMode.AUTO_BROADCAST, createdAt = 1, updatedAt = 1)
    private val key = wolDeviceKey(pc)

    /** The tap the widget draws for [state]. */
    private fun tapOf(state: WolWidgetState, now: Long = 0) = requireNotNull(wolWidgetView(state, now).tap)

    @Test fun selectedDeviceIsReadyToWake() {
        val state = configuredWolWidgetState(pc)
        assertEquals(WolWidgetState("pc", key, "Pracovní PC", WolWidgetStatus.READY, revision = 1, bindingKey = wolDeviceBindingKey(pc)), state)
        val view = wolWidgetView(state, 1_000)
        assertEquals("Pracovní PC", view.title)
        assertEquals(WolWidgetTap(key, 1), view.tap)
        assertTrue(view.wakeEnabled); assertTrue(view.opensDevice); assertFalse(view.error); assertFalse(view.showTime)
        // The widget state never holds the MAC or the target (only opaque keys).
        assertFalse(state.toString().contains(pc.mac))
        pc.customTarget?.let { assertFalse(state.toString().contains(it)) }
        assertFalse(state.toString().contains("5E:10"))
    }

    @Test fun deviceKeyIsOpaqueAndChangesWithIdentity() {
        assertEquals(16, key.length)
        assertTrue(key.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(key, wolDeviceKey(pc.copy(name = "Renamed", note = "x", port = 7)), "rename keeps the key")
        assertEquals(key, wolDeviceKey(pc.copy(mac = "02-00-5e-10-00-01")), "MAC notation does not matter")
        assertNotEquals(key, wolDeviceKey(pc.copy(mac = "02:00:5E:10:00:02")), "other MAC")
        assertNotEquals(key, wolDeviceKey(pc.copy(createdAt = 2)), "recreated device")
        assertNotEquals(key, wolDeviceKey(pc.copy(id = "pc2")))
        assertEquals(pc, wolDeviceByKey(listOf(pc.copy(id = "x", createdAt = 9), pc), key))
        // An imported ID that looks like a host never shows up in the key.
        assertFalse(wolDeviceKey(pc.copy(id = "192.168.1.10")).contains("192.168"))
    }

    @Test fun ambiguousKeysAreRefused() {
        val other = pc.copy(id = "nas")
        // Forced collision through the key function: neither device is chosen.
        assertEquals(emptyMap(), uniqueWolDevicesByKey(listOf(pc, other)) { "same" })
        assertEquals(setOf(key, wolDeviceKey(other)), uniqueWolDevicesByKey(listOf(pc, other)).keys)
        assertNull(wolDeviceByKey(listOf(pc, pc), key), "duplicate entry → ambiguous")
    }

    @Test fun sentShowsTimeAndAllowsAnotherWake() {
        val ready = configuredWolWidgetState(pc)
        val sending = reserveWolWidgetWake(ready, tapOf(ready), 5_000, "t1")
        assertEquals(2, sending.revision)
        val sent = completeWolWidgetWake(sending, "t1", "pc", key,
            wolWidgetStatus(WolWakeResult.Sent(WifiNetworkInfo(handle, "192.168.1.2", 24), "192.168.1.255", 3)), 5_500)
        assertEquals(WolWidgetStatus.SENT, sent.status); assertNull(sent.sendToken)
        val view = wolWidgetView(sent, 6_000)
        assertTrue(view.showTime); assertTrue(view.wakeEnabled); assertFalse(view.error)
        // The redrawn button carries the new revision and is accepted right away (no cooldown needed).
        assertEquals("t2", reserveWolWidgetWake(sent, tapOf(sent), 5_600, "t2").sendToken)
    }

    @Test fun noWifiAndFailuresAreErrors() {
        assertEquals(WolWidgetStatus.NO_WIFI, wolWidgetStatus(WolWakeResult.Failed(SendFailure.NO_WIFI)))
        assertEquals(WolWidgetStatus.NO_BROADCAST, wolWidgetStatus(WolWakeResult.Failed(SendFailure.NO_BROADCAST)))
        assertEquals(WolWidgetStatus.FAILED, wolWidgetStatus(WolWakeResult.Failed(SendFailure.DNS)))
        assertEquals(WolWidgetStatus.FAILED, wolWidgetStatus(null), "caller timeout")
        val view = wolWidgetView(configuredWolWidgetState(pc).copy(status = WolWidgetStatus.NO_WIFI, atMillis = 5), 10)
        assertTrue(view.error); assertTrue(view.wakeEnabled); assertFalse(view.showTime); assertEquals("Pracovní PC", view.title)
    }

    @Test fun deletedDeviceDisablesWakeAndNeverSwitchesDevice() {
        val other = pc.copy(id = "nas", name = "NAS")
        val ready = configuredWolWidgetState(pc)
        val deleted = syncWolWidgetState(ready, listOf(other))
        assertEquals(WolWidgetStatus.DELETED, deleted.status)
        assertEquals("pc", deleted.deviceId)
        val view = wolWidgetView(deleted, 0)
        assertFalse(view.wakeEnabled); assertFalse(view.opensDevice); assertTrue(view.error); assertNull(view.tap)
        assertSame(deleted, reserveWolWidgetWake(deleted, tapOf(ready), 0, "t"))
        // The very same device restored (same ID, MAC, creation time) → ready again.
        assertEquals(WolWidgetStatus.READY, syncWolWidgetState(deleted, listOf(pc)).status)
    }

    @Test fun reusedIdOfAnotherDeviceDoesNotRebind() {
        // CSV import after deletion: same `webb-…` ID, another MAC and creation time.
        val deleted = syncWolWidgetState(configuredWolWidgetState(pc), emptyList())
        val impostor = pc.copy(mac = "02:00:5E:99:99:99", createdAt = 500)
        assertEquals(WolWidgetStatus.DELETED, syncWolWidgetState(deleted, listOf(impostor)).status)
        assertNull(boundWolDevice(deleted, listOf(impostor)))
        // Even without the intermediate deletion the replaced device is rejected.
        assertEquals(WolWidgetStatus.DELETED, syncWolWidgetState(configuredWolWidgetState(pc), listOf(impostor)).status)
    }

    @Test fun renameFollowsTheDevice() {
        val renamed = syncWolWidgetState(configuredWolWidgetState(pc).copy(status = WolWidgetStatus.SENT, atMillis = 7), listOf(pc.copy(name = "PC v pracovně")))
        assertEquals("PC v pracovně", renamed.name)
        assertEquals(WolWidgetStatus.SENT, renamed.status)
        val long = syncWolWidgetState(configuredWolWidgetState(pc), listOf(pc.copy(name = "x".repeat(100))))
        assertEquals(WOL_WIDGET_NAME_MAX, long.name?.length)
    }

    @Test fun unconfiguredOrLegacyWidgetCannotWake() {
        val view = wolWidgetView(WolWidgetState(), 0)
        assertNull(view.title); assertFalse(view.wakeEnabled); assertFalse(view.opensDevice); assertNull(view.tap)
        assertEquals(WolWidgetState(), syncWolWidgetState(WolWidgetState(), listOf(pc)))
        // State written before device keys existed: choose again.
        val legacy = WolWidgetState("pc", null, "Pracovní PC", WolWidgetStatus.READY)
        assertEquals(WolWidgetStatus.DELETED, wolWidgetView(legacy, 0).status)
        assertFalse(canStartWolWidgetWake(legacy, 0))
        assertEquals(WolWidgetStatus.DELETED, syncWolWidgetState(legacy, listOf(pc)).status)
    }

    @Test fun twoCallbacksOfOneDrawingReserveOnlyOnce() {
        val ready = configuredWolWidgetState(pc)
        val tap = tapOf(ready)
        val first = reserveWolWidgetWake(ready, tap, 1_000, "a")
        assertEquals("a", first.sendToken); assertEquals(WolWidgetStatus.SENDING, first.status)
        // Running send: refused.
        assertSame(first, reserveWolWidgetWake(first, tap, 1_050, "b"))
        // Android delivered the second callback only after the first send finished: still refused,
        // because it was drawn with the old revision.
        val sent = completeWolWidgetWake(first, "a", "pc", key, WolWidgetStatus.SENT, 1_500)
        assertSame(sent, reserveWolWidgetWake(sent, tap, 1_515, "b"))
        // The button redrawn while SENDING (PendingIntent extras updated) is refused after the result too.
        assertSame(sent, reserveWolWidgetWake(sent, tapOf(first, 1_100), 1_515, "c"))
        assertEquals("d", reserveWolWidgetWake(sent, tapOf(sent, 1_600), 1_600, "d").sendToken)
        assertFalse(wolWidgetView(first, 2_000).wakeEnabled)
    }

    @Test fun tapDrawnForAnotherDeviceIsRefused() {
        val ready = configuredWolWidgetState(pc)
        val tapForPc = tapOf(ready)
        // The user chose NAS before the PC button's callback was processed.
        val nas = configuredWolWidgetState(pc.copy(id = "nas", name = "NAS", mac = "02:00:5E:10:00:09"), ready)
        assertEquals(2, nas.revision)
        assertSame(nas, reserveWolWidgetWake(nas, tapForPc, 1_000, "a"))
        // Same revision but another key (e.g. forged parameters) is refused as well.
        assertSame(nas, reserveWolWidgetWake(nas, WolWidgetTap(key, nas.revision), 1_000, "a"))
        assertEquals("a", reserveWolWidgetWake(nas, tapOf(nas), 1_000, "a").sendToken)
    }

    @Test fun resultMergesIntoCurrentStateOnlyForItsToken() {
        val ready = configuredWolWidgetState(pc)
        val sending = reserveWolWidgetWake(ready, tapOf(ready), 1_000, "a")
        // Renamed during the send: the result keeps the new name.
        val renamed = syncWolWidgetState(sending, listOf(pc.copy(name = "Nové")))
        val done = completeWolWidgetWake(renamed, "a", "pc", key, WolWidgetStatus.SENT, 1_500)
        assertEquals("Nové", done.name); assertEquals(WolWidgetStatus.SENT, done.status)
        // Reconfigured A → B during the send: the old send must not bind the widget back to A.
        val reconfigured = configuredWolWidgetState(pc.copy(id = "nas", name = "NAS", mac = "02:00:5E:10:00:09"), sending)
        assertNull(reconfigured.sendToken)
        assertSame(reconfigured, completeWolWidgetWake(reconfigured, "a", "pc", key, WolWidgetStatus.SENT, 1_500))
        // Deleted during the send: the reservation is dropped, the result is ignored.
        val deleted = syncWolWidgetState(sending, emptyList())
        assertNull(deleted.sendToken)
        assertSame(deleted, completeWolWidgetWake(deleted, "a", "pc", key, WolWidgetStatus.SENT, 1_500))
        // A foreign token never completes.
        assertSame(sending, completeWolWidgetWake(sending, "x", "pc", key, WolWidgetStatus.SENT, 1_500))
    }

    @Test fun staleReservationRecoversAndOldSendCannotWrite() {
        val ready = configuredWolWidgetState(pc)
        val sending = reserveWolWidgetWake(ready, tapOf(ready), 1_000, "a")
        assertFalse(canStartWolWidgetWake(sending, 2_000))
        // Process died during the send: after the stale limit the redrawn button may reserve again.
        val later = 1_000 + WOL_WIDGET_STALE_SENDING_MS
        assertTrue(canStartWolWidgetWake(sending, later))
        assertEquals(WolWidgetStatus.FAILED, wolWidgetView(sending, later).status)
        assertTrue(wolWidgetView(sending, later).wakeEnabled)
        val again = reserveWolWidgetWake(sending, tapOf(sending, later), later, "b")
        assertEquals("b", again.sendToken)
        assertSame(again, completeWolWidgetWake(again, "a", "pc", key, WolWidgetStatus.SENT, later + 1))
        assertTrue(canStartWolWidgetWake(sending, 0), "clock moved back")
    }
}
