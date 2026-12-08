package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopGridTest {

    private fun taken(vararg cells: Pair<Int, Int>) = cells.map { DesktopGrid.cellKey(it.first, it.second) }.toSet()

    @Test fun firstFreeFillsColumnsTopToBottom() {
        assertEquals(0 to 0, DesktopGrid.firstFree(4, 6, emptySet()))
        assertEquals(0 to 2, DesktopGrid.firstFree(4, 6, taken(0 to 0, 0 to 1)))
    }

    @Test fun firstFreeIsNullWhenFull() {
        val all = (0 until 2).flatMap { c -> (0 until 2).map { r -> c to r } }.toTypedArray()
        assertNull(DesktopGrid.firstFree(2, 2, taken(*all)))
    }

    @Test fun nearestFreePrefersTheCellItself() {
        assertEquals(2 to 3, DesktopGrid.nearestFree(2, 3, 4, 6, emptySet()))
        val n = DesktopGrid.nearestFree(2, 3, 4, 6, taken(2 to 3))
        assertEquals(1, Math.abs(n.first - 2) + Math.abs(n.second - 3))
    }

    @Test fun carryKeepsTheBottomRowAtTheBottom() {
        val slots = listOf(DesktopSlot("phone", 0, 5), DesktopSlot("computer", 0, 0))
        val out = DesktopGrid.carry(slots, 4, 6, 5, 8, emptyMap())
        assertEquals(DesktopSlot("phone", 0, 7), out[0])
        assertEquals(DesktopSlot("computer", 0, 0), out[1])
    }

    @Test fun carryMapsColumnsProportionally() {
        val out = DesktopGrid.carry(listOf(DesktopSlot("a", 3, 0)), 4, 6, 3, 6, emptyMap())
        assertEquals(DesktopSlot("a", 2, 0), out[0])
    }

    @Test fun carryRestoresTheArrangementSavedForThatSize() {
        val out = DesktopGrid.carry(listOf(DesktopSlot("a", 0, 0)), 4, 6, 5, 8, mapOf("a" to (4 to 4)))
        assertEquals(DesktopSlot("a", 4, 4), out[0])
    }

    @Test fun carryNeverStacksIcons() {
        val slots = (0 until 4).map { DesktopSlot("i$it", it, 0) }
        val out = DesktopGrid.carry(slots, 4, 6, 2, 6, emptyMap())
        assertEquals(out.size, out.map { it.col to it.row }.toSet().size)
        assertTrue(out.all { it.col in 0..1 })
    }

    @Test fun carryLeavesHiddenIconsHidden() {
        val out = DesktopGrid.carry(listOf(DesktopSlot("h", -1, -1)), 4, 6, 5, 8, emptyMap())
        assertEquals(DesktopSlot("h", -1, -1), out[0])
    }

    @Test fun dropOnEmptyCellMoves() {
        val out = DesktopGrid.drop(listOf(DesktopSlot("a", 0, 0), DesktopSlot("b", 1, 0)), "a", 2, 3, 4, 6)
        assertEquals(listOf(DesktopSlot("a", 2, 3), DesktopSlot("b", 1, 0)), out)
    }

    @Test fun dropOnAnotherIconSwaps() {
        val out = DesktopGrid.drop(listOf(DesktopSlot("a", 0, 0), DesktopSlot("b", 1, 2), DesktopSlot("c", 3, 3)), "a", 1, 2, 4, 6)
        assertEquals(listOf(DesktopSlot("a", 1, 2), DesktopSlot("b", 0, 0), DesktopSlot("c", 3, 3)), out)
    }

    @Test fun newFolderNamesCountUp() {
        assertEquals("New Folder", newFolderName(listOf("Games")))
        assertEquals("New Folder (2)", newFolderName(listOf("new folder")))
        assertEquals("New Folder (3)", newFolderName(listOf("New Folder", "New Folder (2)")))
    }

    @Test fun foldersSurviveTheConfigAndOlderEditorsKeepThem() {
        val cfg = LauncherConfig(folders = listOf(DesktopFolder("folder:abc", "Games", listOf("app:x/y", "app:z/w"), "games")))
        val back = LauncherConfig.parse(cfg.toJson().toString())!!
        assertEquals(cfg.folders, back.folders)
        // A config without "folders" (an older PC editor) leaves the folders alone.
        val old = LauncherConfig.parse("{\"labels\":{}}", base = cfg)!!
        assertEquals(cfg.folders, old.folders)
    }

    @Test fun rotatingAndRotatingBackRestoresEveryIcon() {
        // A full portrait desktop (4x7), turned to landscape (9x3) and back.
        val portrait = (0 until 4).flatMap { c -> (0 until 7).map { r -> DesktopSlot("i$c$r", c, r) } }
        val saved = portrait.associate { it.id to (it.col to it.row) }
        val landscape = DesktopGrid.carry(portrait, 4, 7, 9, 3, emptyMap())
        assertTrue(landscape.filter { it.col >= 0 }.all { it.col < 9 && it.row < 3 })
        val back = DesktopGrid.carry(landscape, 9, 3, 4, 7, saved)
        assertEquals(portrait, back)
    }
}
