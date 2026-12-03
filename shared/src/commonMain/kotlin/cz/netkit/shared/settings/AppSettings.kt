package cz.netkit.shared.settings

import cz.netkit.shared.json.JSON_MAX_DEPTH
import cz.netkit.shared.json.jsonNestingDepth
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** App theme (zadání 46 §3): follow the system, or force the light or dark palette. */
@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Whether the dark palette applies for [this] mode when the system is in dark mode ([systemDark]). */
fun ThemeMode.isDark(systemDark: Boolean): Boolean = when (this) {
    ThemeMode.SYSTEM -> systemDark
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * App colour scheme (zadání 55 §3, D33). [NETKIT] is the default "Čistý UniFi" palette; [DYNAMIC]
 * takes the surfaces and the accent from the wallpaper (Material You, Android 12+); the others are
 * hand-made palettes. Every scheme keeps the NetKit semantic colours (signal quality, chart series,
 * states), so a colour means the same thing in all of them (docs/design.md §2).
 * The names are the stored values: never rename an entry.
 */
@Serializable
enum class AppColorScheme { NETKIT, DYNAMIC, OCEAN, ORCHID, GRAPHITE }

/**
 * The scheme actually drawn: a stored [AppColorScheme.DYNAMIC] (for example restored from a backup
 * made on a newer phone) falls back to [AppColorScheme.NETKIT] where the platform has no dynamic colours.
 */
fun AppColorScheme.effective(dynamicSupported: Boolean): AppColorScheme =
    if (this == AppColorScheme.DYNAMIC && !dynamicSupported) AppColorScheme.NETKIT else this

/** "Čistě černá" (AMOLED) only changes the dark palette; in the light one the setting waits. */
fun pureBlackActive(setting: Boolean, dark: Boolean): Boolean = setting && dark

/**
 * App settings kept in the app-private settings file (Android: DataStore `datastore/settings.json`).
 * The language is not here: on Android 13+ the system stores the per-app language itself.
 *
 * @property keepScreenOn keep the display on while a measurement runs (walk log, speed test,
 *   iperf3, ping, connected SSH terminal in the foreground). Default on: without it the display
 *   turns off, the app stops and the running measurement ends (no background work, D29).
 * @property colorScheme colour scheme (zadání 55 §3); a file written before 2.1.0 has none = [AppColorScheme.NETKIT].
 * @property pureBlack black screen background in the dark theme ("Čistě černá", AMOLED); default off.
 */
@Serializable
data class AppSettings(
    val schema: Int = APP_SETTINGS_SCHEMA,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val keepScreenOn: Boolean = true,
    val colorScheme: AppColorScheme = AppColorScheme.NETKIT,
    val pureBlack: Boolean = false,
)

const val APP_SETTINGS_SCHEMA = 1
const val APP_SETTINGS_MAX_BYTES = 4 * 1024

class AppSettingsCorrupt(message: String) : Exception(message)

object AppSettingsCodec {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun encode(settings: AppSettings): String =
        json.encodeToString(AppSettings.serializer(), settings.copy(schema = APP_SETTINGS_SCHEMA))

    /** Strict: oversize, deep nesting, another schema, unknown enum values or broken JSON are [AppSettingsCorrupt]. */
    fun decode(text: String): AppSettings {
        if (text.length > APP_SETTINGS_MAX_BYTES) throw AppSettingsCorrupt("size")
        if (jsonNestingDepth(text) > JSON_MAX_DEPTH) throw AppSettingsCorrupt("depth")
        try {
            val schema = json.parseToJsonElement(text).jsonObject["schema"]?.jsonPrimitive?.intOrNull
            if (schema != APP_SETTINGS_SCHEMA) throw AppSettingsCorrupt("schema")
            return json.decodeFromString(AppSettings.serializer(), text)
        } catch (_: SerializationException) {
            throw AppSettingsCorrupt("json")
        } catch (_: IllegalArgumentException) {
            throw AppSettingsCorrupt("json")
        }
    }
}

/**
 * App language choice (zadání 46 §1). [tag] is the BCP 47 tag given to the system
 * (`LocaleManager.applicationLocales`); `null` = follow the system language.
 * Czech is the default resource locale, English the translation.
 */
enum class AppLanguage(val tag: String?) { SYSTEM(null), CS("cs"), EN("en") }

/**
 * Choice shown for the system's per-app locales ([tags] = `LocaleList.toLanguageTags()`,
 * comma separated, empty = none). Only the first locale counts; a language the app does not
 * ship (set by another tool) is shown as [AppLanguage.SYSTEM], which the resources also fall back to.
 */
fun appLanguageFromTags(tags: String): AppLanguage {
    val language = tags.split(',').firstOrNull().orEmpty().trim().substringBefore('-').substringBefore('_').lowercase()
    return AppLanguage.entries.firstOrNull { it.tag != null && it.tag == language } ?: AppLanguage.SYSTEM
}

/**
 * Tab-level back (zadání 46 §2): from any tab other than [start] back opens [start];
 * on [start] it returns `null` and the system handles back (leaves the app). Subscreens and
 * dialogs of a tab register their own handlers, which take precedence.
 */
fun tabBackTarget(current: Int, start: Int = 0): Int? = if (current != start) start else null

/** The display is held on only while a measurement runs and the user left the setting on. */
fun keepScreenOnActive(setting: Boolean, running: Boolean): Boolean = setting && running

/**
 * Reference count of the screens holding the display on through one view: [acquire] true adds
 * one, false removes one (never below zero). The flag stays on while the result is above zero,
 * so two overlapping holders (for example a closing and an opening tab) do not clear each other.
 */
fun screenOnHolders(current: Int, acquire: Boolean): Int = if (acquire) current + 1 else (current - 1).coerceAtLeast(0)
