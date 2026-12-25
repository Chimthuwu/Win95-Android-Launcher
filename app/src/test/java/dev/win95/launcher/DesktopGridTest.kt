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

    // ------------------------------------------------------------------ Arrange Icons

    private val info = mapOf(
        SYS_COMPUTER to DesktopGrid.Info("My Computer", system = 0),
        SYS_BIN to DesktopGrid.Info("Recycle Bin", system = 4),
        "folder:g" to DesktopGrid.Info("Games", folder = true),
        "app:z" to DesktopGrid.Info("alarm", installed = 100),
        "app:b" to DesktopGrid.Info("Browser", installed = 300),
        "app:m1" to DesktopGrid.Info("Mail", installed = 200),
        "app:m2" to DesktopGrid.Info("Mail", installed = 200),
        "app:w@7" to DesktopGrid.Info("Agenda", work = true),
    )

    private fun arranged(order: DesktopGrid.Order, ids: List<String>, cols: Int = 4, rows: Int = 3) =
        DesktopGrid.arrange(ids.map { DesktopSlot(it, 3, 2) }, order, cols, rows) { info.getValue(it) }

    @Test fun arrangeByNameTypeAndDate() {
        fun order(o: DesktopGrid.Order) = arranged(o, info.keys.toList()).map { it.id }
        assertEquals(listOf(SYS_COMPUTER, SYS_BIN, "app:w@7", "app:z", "app:b", "folder:g", "app:m1", "app:m2"), order(DesktopGrid.Order.Name))
        assertEquals(listOf(SYS_COMPUTER, SYS_BIN, "folder:g", "app:z", "app:b", "app:m1", "app:m2", "app:w@7"), order(DesktopGrid.Order.Type))
        // Newest first; what has no date (a folder, a work program) comes last, not at a made-up place.
        assertEquals(listOf(SYS_COMPUTER, SYS_BIN, "app:b", "app:m1", "app:m2", "app:z", "app:w@7", "folder:g"), order(DesktopGrid.Order.Date))
    }

    @Test fun arrangeDoesNotDependOnWhereTheIconsWere() {
        for (o in DesktopGrid.Order.entries) {
            val one = arranged(o, info.keys.toList())
            assertEquals(one, arranged(o, info.keys.reversed()))
            assertEquals(one, arranged(o, info.keys.shuffled(java.util.Random(5))))
            assertEquals("no two in one cell", one.size, one.map { it.col to it.row }.toSet().size)
        }
    }

    @Test fun arrangeHidesWhatDoesNotFitButKeepsIt() {
        val out = arranged(DesktopGrid.Order.Name, info.keys.toList(), 2, 2)
        assertEquals(info.keys, out.map { it.id }.toSet())
        assertEquals(4, out.count { it.col >= 0 })
        assertTrue(out.drop(4).all { it.col == -1 && it.row == -1 })
    }

    @Test fun compactClosesGapsAndKeepsTheOrder() {
        val slots = listOf(DesktopSlot("c", 2, 0), DesktopSlot("a", 0, 1), DesktopSlot("new", -1, -1), DesktopSlot("b", 1, 0))
        val out = DesktopGrid.compact(slots, 3, 2)
        assertEquals(listOf(DesktopSlot("c", 1, 0), DesktopSlot("a", 0, 0), DesktopSlot("new", 1, 1), DesktopSlot("b", 0, 1)), out)
        assertEquals("nothing moves the second time", out, DesktopGrid.compact(out, 3, 2))
    }

    @Test fun compactAfterRemovingMovesOnlyWhatCameAfter() {
        val slots = (0 until 6).map { DesktopSlot("i$it", it / 3, it % 3) }
        val out = DesktopGrid.compact(slots.filter { it.id != "i3" }, 4, 3)
        assertEquals(slots.take(3), out.take(3))
        assertEquals(listOf(DesktopSlot("i4", 1, 0), DesktopSlot("i5", 1, 1)), out.drop(3))
    }

    @Test fun lineUpLeavesALinedUpDesktopAlone() {
        val slots = listOf(DesktopSlot("a", 3, 5), DesktopSlot("b", 0, 2), DesktopSlot("c", 1, 0))
        assertEquals(slots, DesktopGrid.lineUp(slots, 4, 6))
    }

    @Test fun lineUpMovesOnlyWhatIsInTheWay() {
        val slots = listOf(DesktopSlot("a", 1, 1), DesktopSlot("b", 1, 1), DesktopSlot("off", 9, 5), DesktopSlot("hidden", -1, -1))
        val out = DesktopGrid.lineUp(slots, 4, 6)
        assertEquals(DesktopSlot("a", 1, 1), out[0])
        assertEquals(1, Math.abs(out[1].col - 1) + Math.abs(out[1].row - 1))
        assertEquals(DesktopSlot("off", 3, 5), out[2])
        assertEquals(DesktopSlot("hidden", 0, 0), out[3])
        assertEquals(4, out.map { it.col to it.row }.toSet().size)
    }

    @Test fun lineUpWithoutRoomKeepsEveryIcon() {
        val slots = (0 until 5).map { DesktopSlot("i$it", 0, 0) }
        val out = DesktopGrid.lineUp(slots, 2, 2)
        assertEquals(slots.map { it.id }, out.map { it.id })
        assertEquals(4, out.filter { it.col >= 0 }.map { it.col to it.row }.toSet().size)
        assertEquals(1, out.count { it.col == -1 })
    }
}
