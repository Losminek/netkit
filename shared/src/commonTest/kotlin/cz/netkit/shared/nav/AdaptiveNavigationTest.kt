package cz.netkit.shared.nav

import kotlin.test.Test
import kotlin.test.assertEquals

class AdaptiveNavigationTest {
    @Test fun shortWindowExcludesUnknownHeightAnd480Dp() {
        assertEquals(false, isShortWindow(0))
        assertEquals(true, isShortWindow(479))
        assertEquals(false, isShortWindow(480))
    }

    @Test fun panesUseBothWindowDimensions() {
        for (width in listOf(599, 600, 839)) {
            assertEquals(true, useTwoPanes(width, 479))
            assertEquals(false, useTwoPanes(width, 480))
            assertEquals(false, useTwoPanes(width, 900))
        }
        assertEquals(true, useTwoPanes(840, 480))
        assertEquals(true, useTwoPanes(840, 1000))
        assertEquals(false, useTwoPanes(412, 479))
    }

    @Test fun breakpointUsesWindowWidthInEitherOrientation() {
        for (landscape in listOf(false, true)) {
            assertEquals(NavigationPlacement.BOTTOM, navigationPlacement(599, landscape, false))
            assertEquals(NavigationPlacement.RAIL, navigationPlacement(600, landscape, false))
            assertEquals(NavigationPlacement.RAIL, navigationPlacement(1200, landscape, false))
        }
    }

    @Test fun landscapeTerminalOverridesBothPlacements() {
        for (width in listOf(480, 600, 960))
            assertEquals(NavigationPlacement.HIDDEN, navigationPlacement(width, true, true))
        assertEquals(NavigationPlacement.BOTTOM, navigationPlacement(412, false, true))
        assertEquals(NavigationPlacement.RAIL, navigationPlacement(800, false, true))
    }
}
