package cz.netkit.app.ui

import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.platform.LocalView
import cz.netkit.app.R
import cz.netkit.shared.settings.keepScreenOnActive
import cz.netkit.shared.settings.screenOnHolders

/** The user's "keep the display on during measurements" setting (zadání 46 §3); provided by MainActivity. */
val LocalKeepScreenOnSetting = compositionLocalOf { true }

/**
 * Holds the display on (`View.keepScreenOn` of the composition's view, i.e. the activity window's
 * FLAG_KEEP_SCREEN_ON) while [running] is true, the setting is on and this composable is shown.
 * Leaving the screen, the end of the run or switching the setting off releases it. No permission:
 * it is a window flag, not a wake lock, so it only works while NetKit is in the foreground.
 * Several holders on one view are counted, so one finishing does not clear another (zadání 46 §4).
 */
@Composable
fun KeepScreenOn(running: Boolean) {
    if (!keepScreenOnActive(LocalKeepScreenOnSetting.current, running)) return
    val view = LocalView.current
    DisposableEffect(view) {
        holdScreenOn(view, acquire = true)
        onDispose { holdScreenOn(view, acquire = false) }
    }
}

private fun holdScreenOn(view: View, acquire: Boolean) {
    val holders = screenOnHolders(view.getTag(R.id.keep_screen_on_holders) as? Int ?: 0, acquire)
    view.setTag(R.id.keep_screen_on_holders, holders)
    view.keepScreenOn = holders > 0
}
