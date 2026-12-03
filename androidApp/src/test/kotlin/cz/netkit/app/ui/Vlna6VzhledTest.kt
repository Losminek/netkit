package cz.netkit.app.ui

import android.view.HapticFeedbackConstants
import cz.netkit.app.speed.SpeedPhase
import cz.netkit.app.speed.speedHaptic
import cz.netkit.app.wifi.signalBarCount
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.wifi.SignalQuality
import cz.netkit.shared.wol.SendFailure
import cz.netkit.shared.wol.WakeProbeStatus
import cz.netkit.shared.wol.WolSendOutcome
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Vlna 6, řez S5a: pure rules behind the haptics (V8) and the RSSI column of Spektrum (V3). */
class Vlna6VzhledTest {
    @Test fun hapticConstantsFallBackBelowTheirApiLevel() {
        // API 29 (minSdk): no CONFIRM/REJECT/SEGMENT_TICK in the platform yet.
        assertEquals(HapticFeedbackConstants.VIRTUAL_KEY, hapticConstant(NetKitHaptic.CONFIRM, 29))
        assertEquals(HapticFeedbackConstants.LONG_PRESS, hapticConstant(NetKitHaptic.REJECT, 29))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, hapticConstant(NetKitHaptic.SEGMENT_TICK, 29))
        // API 30–33: CONFIRM/REJECT exist, SEGMENT_TICK not yet.
        assertEquals(HapticFeedbackConstants.CONFIRM, hapticConstant(NetKitHaptic.CONFIRM, 30))
        assertEquals(HapticFeedbackConstants.REJECT, hapticConstant(NetKitHaptic.REJECT, 30))
        assertEquals(HapticFeedbackConstants.CLOCK_TICK, hapticConstant(NetKitHaptic.SEGMENT_TICK, 33))
        // API 34+: everything native.
        assertEquals(HapticFeedbackConstants.SEGMENT_TICK, hapticConstant(NetKitHaptic.SEGMENT_TICK, 34))
        assertEquals(HapticFeedbackConstants.CONFIRM, hapticConstant(NetKitHaptic.CONFIRM, 35))
        (29..35).forEach { assertEquals(HapticFeedbackConstants.LONG_PRESS, hapticConstant(NetKitHaptic.LONG_PRESS, it)) }
    }

    @Test fun wolConfirmsOnlyAnAnswer() {
        val sent = WolSendOutcome(sent = true, reason = null, timestamp = 1L)
        assertNull(wolHaptic(null, null))
        assertNull(wolHaptic(sent, null), "sent without a check is not an answer")
        assertNull(wolHaptic(sent, WakeProbeStatus.WAITING))
        assertNull(wolHaptic(sent, WakeProbeStatus.UNAVAILABLE))
        assertNull(wolHaptic(sent, WakeProbeStatus.CANCELLED))
        assertEquals(NetKitHaptic.CONFIRM, wolHaptic(sent, WakeProbeStatus.RESPONDS))
        assertEquals(NetKitHaptic.CONFIRM, wolHaptic(sent, WakeProbeStatus.ALREADY_RESPONDED))
        assertEquals(NetKitHaptic.REJECT, wolHaptic(sent, WakeProbeStatus.NO_RESPONSE))
        assertEquals(NetKitHaptic.REJECT, wolHaptic(WolSendOutcome(false, SendFailure.TIMEOUT, 2L), null))
        assertNull(wolHaptic(WolSendOutcome(false, SendFailure.CANCELLED, 3L), null), "a cancel by the user is silent")
    }

    @Test fun lanScanHapticOnlyForManualScans() {
        assertEquals(NetKitHaptic.CONFIRM, lanScanHaptic(LanRunStatus.FINISHED, automatic = false))
        assertEquals(NetKitHaptic.REJECT, lanScanHaptic(LanRunStatus.FAILED, automatic = false))
        assertNull(lanScanHaptic(LanRunStatus.CANCELLED, automatic = false))
        assertNull(lanScanHaptic(LanRunStatus.RUNNING, automatic = false))
        assertNull(lanScanHaptic(LanRunStatus.FINISHED, automatic = true))
        assertNull(lanScanHaptic(LanRunStatus.FAILED, automatic = true))
    }

    @Test fun speedHapticAtTheEndOnly() {
        assertEquals(NetKitHaptic.CONFIRM, speedHaptic(SpeedPhase.DONE))
        assertEquals(NetKitHaptic.REJECT, speedHaptic(SpeedPhase.FAILED))
        SpeedPhase.entries.filter { it != SpeedPhase.DONE && it != SpeedPhase.FAILED }.forEach { assertNull(speedHaptic(it), it.name) }
    }

    @Test fun signalBarsFollowTheGaugeQuality() {
        assertEquals(listOf(4, 3, 2, 1, 0), listOf(SignalQuality.EXCELLENT, SignalQuality.GOOD, SignalQuality.FAIR,
            SignalQuality.POOR, SignalQuality.UNKNOWN).map(::signalBarCount))
    }
}
