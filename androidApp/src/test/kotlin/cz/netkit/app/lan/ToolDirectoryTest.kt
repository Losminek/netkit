package cz.netkit.app.lan

import kotlin.test.*

class ToolDirectoryTest {
    @Test fun everyToolHasOneTile() {
        val tiles = ToolGroup.entries.flatMap { it.tools.asList() }
        assertEquals(LanTool.entries.size, tiles.size)
        assertEquals(LanTool.entries.toSet(), tiles.toSet())
    }

    @Test fun everyToolHasADistinctIcon() {
        assertEquals(LanTool.entries.size, LanTool.entries.map(::toolIcon).distinct().size)
    }

    @Test fun directOpenAndReturnPreserveTheRunningTool() {
        val ping = LanUiState(tool = LanTool.PING, busy = true, sent = 9)
        val opened = ping.openDetail()
        val directory = opened.openDirectory()
        assertFalse(directory.navigation.detail)
        assertEquals(opened, directory.openDetail())
        val place = cz.netkit.shared.nav.TabPlace(2, 1)
        assertEquals(place, cz.netkit.shared.nav.settingsBackPlace(cz.netkit.shared.nav.settingsOrigin(place), 5))
        assertEquals(9, directory.sent)
        assertTrue(directory.busy)
        assertEquals(LanTool.PING, directory.tool)
        assertTrue(cz.netkit.shared.lan.lanRunSurvivesNavigation(directory.runKind))
        val recent = LanTool.entries.fold(ToolNavigation()) { nav, tool -> nav.open(tool) }
        assertEquals(LanTool.entries.takeLast(3).reversed(), recent.recent)
        assertEquals(recent, recent.open(recent.recent.first()))
    }
}
