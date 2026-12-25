package dev.win95.launcher

import dev.win95.launcher.FindSession.State
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** The Find window's search from start to end, with a search that does as the test says. */
class FindSessionTest {
    private val screen = Executors.newSingleThreadExecutor()
    private val scope = CoroutineScope(SupervisorJob() + screen.asCoroutineDispatcher())
    private val runs = CopyOnWriteArrayList<Search>()

    private inner class Search(val q: FindQuery, val run: FindRun, val cancelled: () -> Boolean) {
        @Volatile var finish = false
        @Volatile var fail = false
        @Volatile var ended = false
        fun found(vararg names: String) = names.forEach { run.add(hit(it)) }
    }

    /** Keeps going until it is told to end or is cancelled; [stubborn]: ignores being cancelled. */
    @Volatile private var stubborn = false
    private val session = FindSession(scope, Dispatchers.IO) { q, run, cancelled ->
        val s = Search(q, run, cancelled).also { runs += it }
        while (!s.finish && (stubborn || !cancelled())) Thread.sleep(1)
        s.ended = true
        if (s.fail) throw IOException("This folder can't be opened.")
    }

    @After fun end() {
        runs.forEach { it.finish = true }
        scope.cancel()
        screen.shutdown()
    }

    private fun hit(name: String, folder: String = "/s") = FindHit(File("$folder/$name").path, name, false, name.length.toLong(), 0)
    private fun <T> ui(f: () -> T): T = screen.submit<T> { f() }.get()
    private fun names() = ui { session.shown.map { it.name } }
    private fun start(named: String = ""): Search {
        val n = runs.size
        ui { session.start(FindQuery(File("/s"), named)) }
        waitFor { runs.size > n }
        return runs[n]
    }

    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!what()) {
            assertTrue("too long: ${ui { session.state }} ${names()}", System.currentTimeMillis() < end)
            Thread.sleep(5)
        }
    }

    @Test fun resultsShowWhileItSearches() {
        val s = start()
        s.run.where = "/s/deep"
        s.found("b", "a")
        waitFor { names() == listOf("b", "a") }
        assertEquals(State.Searching, ui { session.state })
        assertEquals("/s/deep", ui { session.where })
        s.found("c")
        s.finish = true
        waitFor { ui { session.state } == State.Done }
        assertEquals(listOf("b", "a", "c"), names())
        assertEquals("3 item(s) found", ui { session.summary })
    }

    @Test fun stopEndsTheRealSearchAndKeepsWhatItFound() {
        val s = start()
        s.found("a")
        ui { session.stop() }
        assertEquals(State.Stopped, ui { session.state })
        waitFor { s.ended }
        waitFor { names() == listOf("a") }
        s.found("late")
        Thread.sleep(400)
        assertEquals(listOf("a"), names())
        ui { session.stop() } // again: nothing
        assertEquals("Stopped. 1 item(s) found", ui { session.summary })
    }

    @Test fun anOldSearchCannotGetIntoANewOne() {
        stubborn = true // hangs in the storage and doesn't notice it was cancelled
        val old = start("old")
        old.found("old 1")
        waitFor { names() == listOf("old 1") }
        val new = start("new")
        assertEquals(emptyList<String>(), names())
        old.found("old 2")
        new.found("new 1")
        waitFor { names() == listOf("new 1") }
        old.fail = true
        old.finish = true
        waitFor { old.ended }
        Thread.sleep(300)
        assertEquals(State.Searching, ui { session.state })
        new.finish = true
        waitFor { ui { session.state } == State.Done }
        assertEquals(listOf("new 1"), names())
    }

    @Test fun closingTheWindowEndsTheSearch() {
        val s = start()
        s.found("a")
        ui { session.clear() }
        waitFor { s.ended }
        Thread.sleep(300)
        assertEquals(State.Idle, ui { session.state })
        assertEquals(emptyList<String>(), names())
    }

    @Test fun aSearchThatCannotGoOnSaysWhy() {
        val s = start()
        s.fail = true
        s.finish = true
        waitFor { ui { session.state } == State.Failed }
        assertEquals(listOf("This folder can't be opened."), ui { session.notes })
    }

    @Test fun limitsAndClosedFoldersAreMentioned() {
        val s = start()
        s.found("a")
        s.run.limit = FindRun.Limit.Results
        s.run.closed = 2
        s.finish = true
        waitFor { ui { session.state } == State.Done }
        val notes = ui { session.notes }
        assertTrue(notes.toString(), notes.size == 2 && "stops at 1" in notes[0] && "2 item(s)" in notes[1])
    }

    @Test fun sortingAppliesToWhatIsStillComing() {
        val s = start()
        s.found("b", "a")
        waitFor { names().size == 2 }
        ui { session.sortBy(FindColumn.Name) }
        waitFor { names() == listOf("a", "b") }
        s.found("aa")
        waitFor { names() == listOf("a", "aa", "b") }
        ui { session.sortBy(FindColumn.Name) }
        waitFor { names() == listOf("b", "aa", "a") }
        ui { session.sortBy(FindColumn.Size) }
        waitFor { names() == listOf("a", "b", "aa") }
    }

    @Test fun renamedAndDeletedResults() {
        val s = start()
        s.run.add(FindHit(File("/s/d").path, "d", true, 0, 0))
        s.run.add(hit("x", "/s/d"))
        s.found("dd", "x")
        s.finish = true
        waitFor { ui { session.state } == State.Done }
        ui { session.renamed(File("/s/d"), File("/s/e")) }
        assertEquals(listOf("e", "x", "dd", "x"), names())
        assertEquals(File("/s/e/x").path, ui { session.shown[1].path })
        ui { session.gone(File("/s/e")) }
        assertEquals("with what was in it", listOf("dd", "x"), names())
        ui { session.update(hit("dd").copy(size = 99)) }
        assertEquals(99L, ui { session.shown[0].size })
    }

    @Test fun theSameResultTwiceIsShownOnce() {
        val s = start()
        s.found("a", "a")
        s.finish = true
        waitFor { ui { session.state } == State.Done }
        assertEquals(listOf("a"), names())
    }
}
