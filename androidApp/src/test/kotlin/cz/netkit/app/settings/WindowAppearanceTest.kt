package cz.netkit.app.settings

import android.app.UiModeManager
import cz.netkit.app.R
import cz.netkit.shared.settings.ThemeMode
import kotlin.test.Test
import kotlin.test.assertEquals

class WindowAppearanceTest {
    @Test fun themeMapsToTheAppNightMode() {
        assertEquals(UiModeManager.MODE_NIGHT_AUTO, applicationNightMode(ThemeMode.SYSTEM))
        assertEquals(UiModeManager.MODE_NIGHT_NO, applicationNightMode(ThemeMode.LIGHT))
        assertEquals(UiModeManager.MODE_NIGHT_YES, applicationNightMode(ThemeMode.DARK))
    }

    @Test fun pureBlackSelectsTheBlackStartingWindowAndOffResetsToTheManifestTheme() {
        assertEquals(R.style.Theme_NetKit_PureBlack, splashTheme(pureBlack = true))
        // Resources.ID_NULL: SplashScreen.setSplashScreenTheme resets to the manifest theme.
        assertEquals(0, splashTheme(pureBlack = false))
    }
}
