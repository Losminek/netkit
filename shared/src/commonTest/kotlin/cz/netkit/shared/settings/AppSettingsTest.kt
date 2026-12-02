package cz.netkit.shared.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppSettingsTest {
    @Test fun defaultsFollowSystemAndKeepScreenOn() {
        val settings = AppSettings()
        assertEquals(ThemeMode.SYSTEM, settings.theme)
        assertTrue(settings.keepScreenOn)
    }

    @Test fun themeModeResolvesAgainstSystem() {
        for (system in listOf(false, true)) {
            assertEquals(system, ThemeMode.SYSTEM.isDark(system))
            assertFalse(ThemeMode.LIGHT.isDark(system))
            assertTrue(ThemeMode.DARK.isDark(system))
        }
    }

    @Test fun codecRoundTrip() {
        for (theme in ThemeMode.entries) for (keep in listOf(false, true)) {
            val settings = AppSettings(theme = theme, keepScreenOn = keep)
            assertEquals(settings, AppSettingsCodec.decode(AppSettingsCodec.encode(settings)))
        }
        // Encoding always writes the current schema.
        assertEquals(APP_SETTINGS_SCHEMA, AppSettingsCodec.decode(AppSettingsCodec.encode(AppSettings(schema = 99))).schema)
    }

    @Test fun codecIgnoresUnknownKeysAndFillsDefaults() {
        assertEquals(AppSettings(theme = ThemeMode.DARK), AppSettingsCodec.decode("""{"schema":1,"theme":"DARK","future":42}"""))
        assertEquals(AppSettings(), AppSettingsCodec.decode("""{"schema":1}"""))
    }

    @Test fun codecRejectsCorruptInput() {
        val bad = listOf(
            "", "{", "[]", "null", """{"theme":"DARK"}""", """{"schema":2,"theme":"DARK"}""",
            """{"schema":1,"theme":"SEPIA"}""", """{"schema":1,"keepScreenOn":"yes"}""",
            """{"schema":1,"x":""" + "[".repeat(40) + "]".repeat(40) + "}",
            """{"schema":1,"pad":"""" + "a".repeat(APP_SETTINGS_MAX_BYTES) + "\"}",
        )
        for (text in bad) assertFailsWith<AppSettingsCorrupt>(text.take(40)) { AppSettingsCodec.decode(text) }
    }

    @Test fun languageFromSystemTags() {
        assertEquals(AppLanguage.SYSTEM, appLanguageFromTags(""))
        assertEquals(AppLanguage.CS, appLanguageFromTags("cs"))
        assertEquals(AppLanguage.CS, appLanguageFromTags("cs-CZ"))
        assertEquals(AppLanguage.EN, appLanguageFromTags("en-US,cs-CZ"))
        assertEquals(AppLanguage.EN, appLanguageFromTags(" EN_gb "))
        // A language the app does not ship falls back to the system choice (and the default resources).
        assertEquals(AppLanguage.SYSTEM, appLanguageFromTags("de-DE,en"))
        assertNull(AppLanguage.SYSTEM.tag)
        assertEquals(listOf("cs", "en"), AppLanguage.entries.mapNotNull { it.tag })
    }

    @Test fun backFromOtherTabsGoesToStart() {
        assertNull(tabBackTarget(0))
        for (tab in 1..4) assertEquals(0, tabBackTarget(tab))
        assertNull(tabBackTarget(2, start = 2))
    }

    @Test fun keepScreenOnNeedsSettingAndRun() {
        assertTrue(keepScreenOnActive(setting = true, running = true))
        assertFalse(keepScreenOnActive(setting = true, running = false))
        assertFalse(keepScreenOnActive(setting = false, running = true))
        assertFalse(keepScreenOnActive(setting = false, running = false))
    }

    @Test fun overlappingHoldersKeepTheFlag() {
        var holders = 0
        holders = screenOnHolders(holders, acquire = true)
        holders = screenOnHolders(holders, acquire = true)
        holders = screenOnHolders(holders, acquire = false)
        assertEquals(1, holders) // one holder still runs: the flag stays on
        holders = screenOnHolders(holders, acquire = false)
        assertEquals(0, holders)
        assertEquals(0, screenOnHolders(holders, acquire = false)) // an extra release never goes negative
    }
}
