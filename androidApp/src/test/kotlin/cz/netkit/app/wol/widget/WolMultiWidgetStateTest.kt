package cz.netkit.app.wol.widget

import androidx.datastore.preferences.core.mutablePreferencesOf
import cz.netkit.shared.wol.TargetMode
import cz.netkit.shared.wol.WolDevice
import cz.netkit.shared.wol.WolWidgetTap
import cz.netkit.shared.wol.reserveWolWidgetWake
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Revize S4 (Codex P2): stored slot records of "WoL – více zařízení" across 3 → 2 → 3 devices. */
class WolMultiWidgetStateTest {
    private fun device(id: String, mac: String) =
        WolDevice(id = id, name = id, mac = mac, targetMode = TargetMode.AUTO_BROADCAST, createdAt = 1_000L, updatedAt = 1_000L)

    @Test fun staleButtonOfARemovedAndReAddedSlotIsRefused() {
        val devices = listOf(device("pc", "00:11:22:33:44:01"), device("nas", "00:11:22:33:44:02"), device("srv", "00:11:22:33:44:03"))
        val prefs = mutablePreferencesOf()
        prefs.configureWolMultiSlots(devices)
        val drawn = prefs.toWolMultiState()[2]
        val stale = WolWidgetTap(drawn.deviceKey!!, drawn.revision)

        prefs.configureWolMultiSlots(devices.take(2))
        assertEquals(2, prefs.toWolMultiState().size)
        prefs.configureWolMultiSlots(devices)

        val slot = prefs.toWolMultiState()[2]
        assertEquals(stale.deviceKey, slot.deviceKey)
        assertTrue(slot.revision > stale.revision + 1, "revision continues from the cleared record")
        assertEquals(slot, reserveWolWidgetWake(slot, stale, 0L, "token"), "button drawn before 3→2→3 must not start a wake")
        assertEquals("token", reserveWolWidgetWake(slot, WolWidgetTap(slot.deviceKey!!, slot.revision), 0L, "token").sendToken)
    }
}
