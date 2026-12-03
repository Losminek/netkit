package cz.netkit.app.ui

import android.annotation.SuppressLint
import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalView
import cz.netkit.shared.lan.LanRunStatus
import cz.netkit.shared.wol.SendFailure
import cz.netkit.shared.wol.WakeProbeStatus
import cz.netkit.shared.wol.WolSendOutcome

/** Vlna 6 (V8): the few moments NetKit confirms by touch (docs/design.md §7, Haptika). */
enum class NetKitHaptic {
    /** A finished result: WoL device answered, speed test done, LAN scan done. */
    CONFIRM,
    /** A failure of the same actions. */
    REJECT,
    /** A segment switched (SegmentedTabs). */
    SEGMENT_TICK,
    /** A long press opened an item menu. */
    LONG_PRESS,
}

/**
 * Platform constant of [haptic] on Android [sdk] (pure, for unit tests). Compose's `HapticFeedbackType`
 * passes `Confirm`/`Reject` (API 30) and `SegmentTick` (API 34) to the view without a fallback, so
 * below those levels nothing would vibrate (Codex review of vlna 6). Fallbacks: CONFIRM → VIRTUAL_KEY,
 * REJECT → LONG_PRESS (a heavier, distinct effect), SEGMENT_TICK → CLOCK_TICK (API 21).
 */
@SuppressLint("InlinedApi") // Compile-time ints; every newer constant is used only behind its own sdk check.
internal fun hapticConstant(haptic: NetKitHaptic, sdk: Int): Int = when (haptic) {
    NetKitHaptic.CONFIRM -> if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
    NetKitHaptic.REJECT -> if (sdk >= Build.VERSION_CODES.R) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
    NetKitHaptic.SEGMENT_TICK ->
        if (sdk >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK
    NetKitHaptic.LONG_PRESS -> HapticFeedbackConstants.LONG_PRESS
}

/**
 * Haptics through the platform view: `View.performHapticFeedback` without
 * `FLAG_IGNORE_GLOBAL_SETTING` honours the system "Touch feedback" setting (and the vibration
 * intensity of the device), so NetKit has no switch of its own. The effect per Android version comes
 * from [hapticConstant].
 */
@Stable
class NetKitHaptics internal constructor(private val view: View) {
    fun perform(haptic: NetKitHaptic) {
        view.performHapticFeedback(hapticConstant(haptic, Build.VERSION.SDK_INT))
    }
}

@Composable
fun rememberNetKitHaptics(): NetKitHaptics {
    val view = LocalView.current
    return remember(view) { NetKitHaptics(view) }
}

/**
 * Performs [haptic] once when [event] changes while the screen is shown. The value seen on entry is
 * remembered first, so returning to a screen with an old result (or recomposing) stays silent.
 */
@Composable
fun HapticOnChange(event: Any?, haptic: NetKitHaptic?) {
    val haptics = rememberNetKitHaptics()
    val last = remember { mutableStateOf(event) }
    LaunchedEffect(event) {
        if (event != last.value) {
            last.value = event
            haptic?.let(haptics::perform)
        }
    }
}

/**
 * WoL card: CONFIRM when the woken device answers (or already answered), REJECT when the packet was
 * not sent or the device did not answer in time; nothing while waiting, without a check, or cancelled.
 */
fun wolHaptic(outcome: WolSendOutcome?, probe: WakeProbeStatus?): NetKitHaptic? = when {
    outcome == null -> null
    !outcome.sent -> if (outcome.reason == SendFailure.CANCELLED) null else NetKitHaptic.REJECT
    probe == WakeProbeStatus.RESPONDS || probe == WakeProbeStatus.ALREADY_RESPONDED -> NetKitHaptic.CONFIRM
    probe == WakeProbeStatus.NO_RESPONSE -> NetKitHaptic.REJECT
    else -> null
}

/** Zařízení: CONFIRM / REJECT at the end of a scan the user started; automatic scans stay silent. */
fun lanScanHaptic(status: LanRunStatus, automatic: Boolean): NetKitHaptic? = when {
    automatic -> null
    status == LanRunStatus.FINISHED -> NetKitHaptic.CONFIRM
    status == LanRunStatus.FAILED -> NetKitHaptic.REJECT
    else -> null
}
