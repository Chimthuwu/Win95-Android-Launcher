package dev.win95.launcher

import dev.win95.launcher.widgets.DeskWidget
import dev.win95.launcher.widgets.WidgetGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetGridTest {

    @Test fun aWidgetIsCutDownAndMovedInToFitASmallerGrid() {
        assertEquals(DeskWidget(1, 0, 0, 1, 4, 2), WidgetGrid.fit(DeskWidget(1, 0, 2, 5, 5, 2), 4, 3))
    }

    @Test fun aFreeSpotMissesWhatIsTaken() {
        val taken = WidgetGrid.cells(DeskWidget(1, 0, 0, 0, 4, 2)).toSet()
        assertEquals(0 to 2, WidgetGrid.freeSpot(4, 6, 2, 2, taken))
        assertEquals(2 to 4, WidgetGrid.freeSpot(4, 6, 2, 2, taken, col = 3, row = 5))
        assertNull(WidgetGrid.freeSpot(4, 6, 2, 5, taken))
    }

    @Test fun onlyWidgetsOfThatPageCoverIt() {
        val widgets = listOf(DeskWidget(1, 0, 0, 0, 2, 1), DeskWidget(2, 1, 0, 0, 4, 4))
        assertEquals(2, WidgetGrid.covered(widgets, 0, 4, 6).size)
        assertTrue(WidgetGrid.covered(widgets, 0, 4, 6, except = 1).isEmpty())
    }

    @Test fun savedWidgetsComeBackAndRubbishIsEmpty() {
        val widgets = listOf(DeskWidget(7, 2, 1, 3, 4, 2))
        assertEquals(widgets, WidgetGrid.fromJson(WidgetGrid.toJson(widgets)))
        assertTrue(WidgetGrid.fromJson("nonsense").isEmpty())
    }
}
