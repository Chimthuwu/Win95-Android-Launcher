package dev.win95.launcher

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.win95.launcher.ui.Layer
import dev.win95.launcher.ui.LayerHistory
import dev.win95.launcher.ui.ReaderItem
import dev.win95.launcher.ui.batteryWords
import dev.win95.launcher.ui.dayWords
import dev.win95.launcher.ui.describe
import dev.win95.launcher.ui.slider
import dev.win95.launcher.ui.spelled
import dev.win95.launcher.ui.taskState
import dev.win95.launcher.ui.trayWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

/** What screen readers are told. How TalkBack reads it out can only be checked on a phone (todo.md). */
class AccessTest {
    // --------------------------------------------------------------------- semantics

    @Test fun everyGestureHasAnAction() {
        val done = ArrayList<String>()
        val c = SemanticsConfiguration().apply {
            describe(
                ReaderItem(
                    name = "Phone", state = "Folder", selected = true, clickLabel = "Open",
                    onClick = { done += "open" }, onMenu = { done += "menu" },
                    actions = listOf("Move left" to { done += "left" }, "Move up" to { done += "up" }),
                )
            )
        }
        assertEquals(listOf("Phone"), c[SemanticsProperties.ContentDescription])
        assertEquals("Folder", c[SemanticsProperties.StateDescription])
        assertEquals(true, c[SemanticsProperties.Selected])
        assertEquals(Role.Button, c[SemanticsProperties.Role])
        assertEquals("Open", c[SemanticsActions.OnClick].label)
        assertEquals("Show menu", c[SemanticsActions.OnLongClick].label)
        assertTrue(c[SemanticsActions.OnClick].action!!())
        assertTrue(c[SemanticsActions.OnLongClick].action!!())
        c[SemanticsActions.CustomActions].forEach { assertTrue(it.action()) }
        assertEquals(listOf("open", "menu", "left", "up"), done)
    }

    @Test fun nothingIsPromisedThatIsNotThere() {
        val c = SemanticsConfiguration().apply { describe(ReaderItem(onClick = { })) }
        assertNull(c.getOrNull(SemanticsProperties.ContentDescription)) // its own text is read
        assertNull(c.getOrNull(SemanticsProperties.Selected))
        assertNull(c.getOrNull(SemanticsActions.OnLongClick))
        assertNull(c.getOrNull(SemanticsActions.CustomActions))
    }

    @Test fun slidersMoveInStepsAndStayInRange() {
        var set = -1f
        val c = SemanticsConfiguration().apply { slider("Volume", 7f, 15f, 15) { set = it } }
        val range = c[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(7f, range.current, 0.001f)
        assertEquals(14, range.steps)
        c[SemanticsActions.SetProgress].action!!(99f)
        assertEquals(15f, set, 0f)
        c[SemanticsActions.SetProgress].action!!(-1f)
        assertEquals(0f, set, 0f)
    }

    @Test fun aPlayingTrackIsNotReadOutAllTheTime() {
        fun at(ms: Float) = SemanticsConfiguration().apply { slider("Position", ms, 200_000f, 20) { } }[SemanticsProperties.ProgressBarRangeInfo]
        assertEquals(at(50_000f), at(50_400f))
        assertEquals(0f, SemanticsConfiguration().apply { slider("Position", 5f, 0f, 20) { } }[SemanticsProperties.ProgressBarRangeInfo].current, 0f)
    }

    // --------------------------------------------------------------------- where the focus goes

    private fun top(context: Boolean = false, start: Boolean = false, sub: String? = null, window: Int? = null, panel: Boolean = false, bar: Boolean = false) =
        Layer.top(context, start, sub, window, panel, bar)

    @Test fun theTopmostThingIsTheLayer() {
        assertEquals(Layer.DESKTOP, top())
        assertEquals(Layer.PROGRAMS_BAR, top(bar = true))
        assertEquals(Layer.ACTIVE_DESKTOP, top(panel = true))
        assertEquals(Layer.window(3), top(window = 3, panel = true))
        assertEquals(Layer.START, top(start = true, window = 3))
        assertEquals(Layer.submenu("programs"), top(start = true, sub = "programs"))
        assertEquals(Layer.CONTEXT, top(context = true, start = true, sub = "programs"))
    }

    @Test fun aSubmenuIsOnTopOfItsMenu() {
        assertEquals(Layer.CONTEXT_SUB, Layer.top(true, false, null, null, false, false, contextSub = true))
    }

    @Test fun closingGoesBackToWhatOpenedIt() {
        val h = LayerHistory<String>(Layer.DESKTOP)
        assertNull(h.enter(Layer.CONTEXT, "Phone icon"))
        assertEquals("Phone icon", h.enter(Layer.DESKTOP, "Open"))
        assertNull(h.enter(Layer.window(1), "My Documents icon"))
        assertNull(h.enter(Layer.CONTEXT, "a.txt"))
        assertNull(h.enter(Layer.window(2), "Rename"))
        assertEquals("a.txt", h.enter(Layer.window(1), "OK"))
        assertEquals("My Documents icon", h.enter(Layer.DESKTOP, "Close"))
    }

    @Test fun aWindowFromTheStartMenuGoesBackToTheStartButton() {
        val h = LayerHistory<String>(Layer.DESKTOP)
        h.enter(Layer.START, "Start")
        h.enter(Layer.submenu("settings"), "Settings")
        h.enter(Layer.window(1), "Display...")
        assertEquals("Start", h.enter(Layer.DESKTOP, "OK"))
    }

    @Test fun closingASubmenuGoesBackToItsRow() {
        val h = LayerHistory<String>(Layer.DESKTOP)
        h.enter(Layer.START, "Start")
        h.enter(Layer.submenu("programs"), "Programs")
        assertEquals("Programs", h.enter(Layer.START, "Programs"))
    }

    // --------------------------------------------------------------------- dialogs

    @Test fun boxesThatWaitForAnAnswerAreModal() {
        for (k in listOf(WinKind.Message("a", "b", MsgIcon.Info), WinKind.Delete("x"), WinKind.Rename("x"), WinKind.FolderDelete("x"), WinKind.ShutDown, WinKind.Run)) {
            assertTrue(k.title, k.isDialog)
        }
        for (k in listOf(WinKind.Explorer, WinKind.MyComputer, WinKind.Network, WinKind.Folder("x"), WinKind.Notepad)) {
            assertFalse(k.title, k.isDialog)
        }
    }

    // --------------------------------------------------------------------- moving icons without dragging

    @Test fun iconsStepOneCellAndTradePlaces() {
        val slots = listOf(DesktopSlot("a", 0, 0), DesktopSlot("b", 1, 0))
        assertEquals(listOf(DesktopSlot("a", 1, 0), DesktopSlot("b", 0, 0)), DesktopGrid.step(slots, "a", 1, 0, 4, 5))
        assertEquals(DesktopSlot("a", 0, 1), DesktopGrid.step(slots, "a", 0, 1, 4, 5)!![0])
        assertNull(DesktopGrid.step(slots, "a", -1, 0, 4, 5))
        assertNull(DesktopGrid.step(slots, "b", 1, 0, 2, 5))
        assertNull(DesktopGrid.step(slots, "gone", 1, 0, 4, 5))
    }

    // --------------------------------------------------------------------- words

    @Test fun theTraySaysWhatItShows() {
        assertEquals("10:45, Battery 80 percent, charging, PC connected", trayWords("10:45", 80, true, true))
        assertEquals("10:45, Battery 5 percent", trayWords("10:45", 5, false, false))
        assertEquals("10:45", trayWords("10:45", -1, false, false))
        assertNull(batteryWords(-1, true))
    }

    @Test fun otherWords() {
        assertEquals("Minimized", taskState(minimized = true, active = false))
        assertEquals("In front", taskState(minimized = false, active = true))
        assertEquals("Open", taskState(minimized = false, active = false))
        val day = LocalDate.of(2026, 12, 25)
        assertEquals("Friday 25, today", dayWords(day, day, Locale.ENGLISH))
        assertEquals("Thursday 24", dayWords(day.minusDays(1), day, Locale.ENGLISH))
        assertEquals("A B 2 D, E F", spelled("AB2D-EF"))
    }
}
