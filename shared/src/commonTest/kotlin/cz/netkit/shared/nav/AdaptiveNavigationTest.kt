package cz.netkit.shared.nav

import kotlin.test.Test
import kotlin.test.assertEquals

class AdaptiveNavigationTest {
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
