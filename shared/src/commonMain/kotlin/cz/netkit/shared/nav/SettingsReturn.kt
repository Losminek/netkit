package cz.netkit.shared.nav

/*
 * Zadání 74: Settings can be opened from every tab but stays a subscreen of Přehled. Back (button, system gesture)
 * returns to the tab and segment it was opened from; a tab tap, an external navigation request or the running-ping
 * chip closes it and forgets the origin. Opening and returning are ordinary tab switches, so what they stop is
 * decided by the same rule as any other switch (`lanRunSurvivesNavigation`).
 */

/** A tab and the segment of Zařízení (0 = devices, 1 = tools) shown in it. Plain indexes, so it survives rotation. */
data class TabPlace(val tab: Int, val lanSegment: Int)

/**
 * The place to remember when Settings opens over [current]; null when it opens inside the [settingsTab] itself
 * (Přehled, O aplikaci), where back only closes the subscreen.
 */
fun settingsOrigin(current: TabPlace, settingsTab: Int = 0): TabPlace? = current.takeIf { it.tab != settingsTab }

/**
 * Where back from Settings goes: the remembered [origin], or null = stay on the current tab and only close Settings.
 * A restored origin outside the known tabs or segments (another app version) counts as none.
 */
fun settingsBackPlace(origin: TabPlace?, tabCount: Int, segmentCount: Int = 2, settingsTab: Int = 0): TabPlace? =
    origin?.takeIf { it.tab in 0 until tabCount && it.tab != settingsTab && it.lanSegment in 0 until segmentCount }
