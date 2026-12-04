package cz.netkit.app.settings

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cz.netkit.app.ui.LocalKeepScreenOnSetting
import cz.netkit.app.ui.theme.NetKitTheme
import cz.netkit.shared.settings.isDark

/** Configuration activities use the same activity-scoped settings model as the main UI. */
@Composable
fun SettingsHost(activity: ComponentActivity, content: @Composable () -> Unit) {
    SettingsHost(ViewModelProvider(activity)[SettingsViewModel::class.java], activity, content)
}

/**
 * Applies the stored settings around the app UI (zadání 46 §3): the theme ([NetKitTheme] and the
 * system bar icons), the colour scheme and "Čistě černá" (zadání 55 §3, applied at once without a
 * restart) and the "keep the display on" setting for [cz.netkit.app.ui.KeepScreenOn].
 * Nothing is drawn until the settings file has been read once (a few ms; the window background
 * shows meanwhile), so a forced theme does not flash the system one.
 */
@Composable
fun SettingsHost(settings: SettingsViewModel, activity: ComponentActivity, content: @Composable () -> Unit) {
    val prefs = settings.settings.collectAsStateWithLifecycle().value ?: return
    val dark = prefs.theme.isDark(isSystemInDarkTheme())
    LaunchedEffect(dark) { applySystemBars(activity, dark) }
    // Next cold start opens in the chosen mode and background (API 31+, audit V13).
    LaunchedEffect(prefs.theme, prefs.pureBlack) { syncSystemAppearance(activity, prefs.theme, prefs.pureBlack) }
    NetKitTheme(darkTheme = dark, colorScheme = prefs.colorScheme, pureBlack = prefs.pureBlack) {
        val background = NetKitTheme.colors.background.toArgb()
        LaunchedEffect(background) { applyWindowBackground(activity, background) }
        CompositionLocalProvider(LocalKeepScreenOnSetting provides prefs.keepScreenOn, content = content)
    }
}

/** Same bars as the default `enableEdgeToEdge()`, but light/dark icons follow the app theme, not only the system. */
private fun applySystemBars(activity: ComponentActivity, dark: Boolean) {
    activity.enableEdgeToEdge(
        statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
        // The scrims of androidx.activity's default navigation bar style (3-button navigation).
        navigationBarStyle = SystemBarStyle.auto(LIGHT_SCRIM, DARK_SCRIM) { dark },
    )
}

private val LIGHT_SCRIM = Color.argb(0xe6, 0xFF, 0xFF, 0xFF)
private val DARK_SCRIM = Color.argb(0x80, 0x1b, 0x1b, 0x1b)
