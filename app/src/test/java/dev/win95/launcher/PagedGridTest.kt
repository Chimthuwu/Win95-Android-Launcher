package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Pages of icons, and the cells widgets cover. */
class PagedGridTest {

    private fun cell(c: Int, r: Int) = DesktopGrid.cellKey(c, r)

    @Test fun eachPageIsArrangedByItself() {
        val slots = listOf(DesktopSlot("b", 2, 2), DesktopSlot("z", 3, 3, 1), DesktopSlot("a", 1, 1))
        val out = DesktopGrid.perPage(slots) { _, on -> DesktopGrid.compact(on, 4, 6) }
        assertEquals(listOf(DesktopSlot("b", 0, 1), DesktopSlot("z", 0, 0, 1), DesktopSlot("a", 0, 0)), out)
    }

    @Test fun iconsGoAroundAWidget() {
        val out = DesktopGrid.compact(listOf(DesktopSlot("a", 0, 0), DesktopSlot("b", 0, 1)), 2, 3, setOf(cell(0, 0), cell(0, 1)))
        assertEquals(listOf(DesktopSlot("a", 0, 2), DesktopSlot("b", 1, 0)), out)
    }

    @Test fun droppingLeavesOtherPagesAlone() {
        val slots = listOf(DesktopSlot("a", 0, 0), DesktopSlot("b", 1, 0, 1))
        assertEquals(listOf(DesktopSlot("a", 1, 0), DesktopSlot("b", 1, 0, 1)), DesktopGrid.drop(slots, "a", 1, 0, 4, 6))
        assertEquals(slots, DesktopGrid.drop(slots, "a", 2, 0, 4, 6, setOf(cell(2, 0))))
    }

    @Test fun carryKeepsThePage() {
        val out = DesktopGrid.carry(listOf(DesktopSlot("a", 3, 0, 2), DesktopSlot("b", 3, 0)), 4, 6, 3, 6, emptyMap())
        assertEquals(listOf(DesktopSlot("a", 2, 0, 2), DesktopSlot("b", 2, 0)), out)
    }

    @Test fun pagesSurviveTheSavedConfigAndTheBackupFile() {
        val slots = listOf(DesktopSlot("sys:computer", 0, 0), DesktopSlot("sys:bin", 0, 0, 1))
        assertEquals(slots, LauncherConfig.parse(LauncherConfig(desktop = slots).toJson().toString())!!.desktop)
        val file = LayoutBackup.write(LayoutBackup("2026-12-31", 4, 6, slots, layouts = mapOf("9x3" to mapOf("sys:computer" to (1 to 1), "sys:bin" to (1 to 1)))))
        val back = LayoutBackup.read(file)
        assertEquals(slots, back.desktop)
        assertEquals(2, back.layouts.getValue("9x3").size)
    }
}
