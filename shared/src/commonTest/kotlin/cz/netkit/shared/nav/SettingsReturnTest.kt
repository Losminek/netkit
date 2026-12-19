package cz.netkit.shared.nav

import cz.netkit.shared.lan.LanRunKind
import cz.netkit.shared.lan.lanRunSurvivesNavigation
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Zadání 74 AC-01, AC-02: Settings from every tab and back. */
class SettingsReturnTest {
    private val tabs = 5 // Přehled, Spektrum, Zařízení, Terminál, WoL

    @Test fun backReturnsToEveryTabAndSegment() {
        for (tab in 1 until tabs) for (segment in 0..1) {
            val from = TabPlace(tab, segment)
            assertEquals(from, settingsBackPlace(settingsOrigin(from), tabs), "tab $tab, segment $segment")
        }
    }

    @Test fun fromOverviewAndAboutBackOnlyClosesSettings() {
        // The segment of Zařízení may be anything while Přehled is shown; it is not an origin.
        for (segment in 0..1) assertNull(settingsOrigin(TabPlace(0, segment)))
        assertNull(settingsBackPlace(null, tabs))
    }

    @Test fun damagedSavedOriginIsIgnored() {
        assertNull(settingsBackPlace(TabPlace(5, 0), tabs))
        assertNull(settingsBackPlace(TabPlace(-1, 0), tabs))
        assertNull(settingsBackPlace(TabPlace(2, 7), tabs))
        assertNull(settingsBackPlace(TabPlace(0, 0), tabs), "Přehled is not an origin")
    }

    @Test fun runningPingSurvivesOpeningSettingsAndReturning() {
        // Both steps are tab switches, so each asks the navigation rule once. It must hold for both pings and stay
        // unchanged for the other runs (a trace or port scan stops as on any tab switch).
        val tools = TabPlace(2, 1)
        val steps = listOf(tools.tab to 0, 0 to settingsBackPlace(settingsOrigin(tools), tabs)!!.tab)
        fun survives(kind: LanRunKind) = steps.all { (from, to) -> from == to || lanRunSurvivesNavigation(kind) }
        assertTrue(survives(LanRunKind.PING))
        assertTrue(survives(LanRunKind.TCP_PING))
        assertFalse(survives(LanRunKind.MTU_SWEEP))
        assertFalse(survives(LanRunKind.OTHER))
    }
}
