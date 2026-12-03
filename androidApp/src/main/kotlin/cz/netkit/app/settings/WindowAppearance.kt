package cz.netkit.app.settings

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.res.Resources
import android.os.Build
import androidx.annotation.StyleRes
import androidx.core.content.edit
import androidx.core.graphics.drawable.toDrawable
import cz.netkit.app.R
import cz.netkit.shared.settings.ThemeMode

/*
 * Window appearance outside Compose (audit V13, zadání 55 §3): the window background of the
 * styles follows the system night mode, so a forced theme or "Čistě černá" flashed the system
 * colour before the first frame. Android 12+ (API 31) can persist both for the app:
 * `UiModeManager.setApplicationNightMode` (night qualifier of this app, configuration change)
 * and `SplashScreen.setSplashScreenTheme` (theme of the starting window). Android 10–11 keep the
 * system colour in the starting window (docs/design.md §2.1).
 */

/** `UiModeManager` mode for [theme]: forced light/dark, or [UiModeManager.MODE_NIGHT_AUTO] to follow the system. */
internal fun applicationNightMode(theme: ThemeMode): Int = when (theme) {
    ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
    ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
    ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
}

/** Starting-window theme: black background (night resources) for "Čistě černá", otherwise the manifest theme. */
@StyleRes
internal fun splashTheme(pureBlack: Boolean): Int = if (pureBlack) R.style.Theme_NetKit_PureBlack else Resources.ID_NULL

/**
 * Values last handed to the system, so each one is set once per change and never in a loop
 * (both calls persist; the night mode also recreates the activity). App-private, no backup.
 */
private const val PREFS = "window-appearance"
private const val KEY_NIGHT = "night"
private const val KEY_SPLASH = "splash"

/** Hands [theme] and [pureBlack] to the system where it keeps them for the next cold start (API 31+). */
internal fun syncSystemAppearance(activity: Activity, theme: ThemeMode, pureBlack: Boolean) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val splash = splashTheme(pureBlack)
    if (prefs.getInt(KEY_SPLASH, Resources.ID_NULL) != splash) {
        activity.splashScreen.setSplashScreenTheme(splash)
        prefs.edit { putInt(KEY_SPLASH, splash) }
    }
    val night = applicationNightMode(theme)
    // MODE_NIGHT_AUTO is also the state of an app that never set one.
    if (prefs.getInt(KEY_NIGHT, UiModeManager.MODE_NIGHT_AUTO) != night) {
        // Stored first (in memory at once, shared by the process): the call may recreate the activity.
        prefs.edit { putInt(KEY_NIGHT, night) }
        activity.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(night)
    }
}

/** Window background behind the Compose content (seen during resizes and activity transitions). */
internal fun applyWindowBackground(activity: Activity, argb: Int) {
    activity.window.setBackgroundDrawable(argb.toDrawable())
}
