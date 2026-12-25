package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteSaverTest {
    /** A clock that only moves when told to. */
    private class Clock {
        private class Task(val at: Long, val run: () -> Unit)
        private val tasks = mutableListOf<Task>()
        private var now = 0L
        val waiting get() = tasks.size

        fun later(ms: Long, run: () -> Unit): () -> Unit {
            val t = Task(now + ms, run)
            tasks.add(t)
            return { tasks.remove(t) }
        }

        fun pass(ms: Long) {
            val end = now + ms
            while (true) {
                val t = tasks.filter { it.at <= end }.minByOrNull { it.at } ?: break
                tasks.remove(t)
                now = t.at
                t.run()
            }
            now = end
        }
    }

    private val clock = Clock()
    private val writes = mutableListOf<String>()
    private fun saver(stored: String = "") = NoteSaver(clock::later, writes::add).apply { loaded(stored) }

    @Test fun rapidTypingIsOneWriteOfTheNewestText() {
        val s = saver()
        for (n in 1..10) {
            s.edit("x".repeat(n))
            clock.pass(100)
        }
        assertTrue(writes.isEmpty())
        clock.pass(1000)
        assertEquals(listOf("x".repeat(10)), writes)
        assertEquals(0, clock.waiting)
    }

    @Test fun typingWithoutAPauseIsSavedNowAndThen() {
        val s = saver()
        for (n in 1..100) { // ten seconds
            s.edit("$n")
            clock.pass(100)
        }
        assertEquals(3, writes.size)
        clock.pass(1000)
        assertEquals("100", writes.last())
    }

    @Test fun leavingTheScreenSavesAtOnceAndOnlyOnce() {
        val s = saver()
        s.edit("last words")
        s.flush() // onPause
        assertEquals(listOf("last words"), writes)
        s.flush() // onCleared
        clock.pass(10_000)
        assertEquals(1, writes.size)
    }

    @Test fun anOldTimerCannotBringBackOlderText() {
        val s = saver()
        s.edit("old")
        clock.pass(400)
        s.flush()
        s.edit("new")
        s.flush()
        clock.pass(10_000)
        assertEquals(listOf("old", "new"), writes)
    }

    @Test fun aNewLauncherScreenReadsTheTextAndTheOldOneDoesNotUndoIt() {
        val old = saver()
        old.edit("first")
        old.flush()
        val new = saver(writes.last())
        new.edit("first, second")
        new.flush()
        old.flush() // cleared late
        clock.pass(10_000)
        assertEquals("first, second", writes.last())
    }

    @Test fun unchangedTextIsNotWritten() {
        val s = saver("same")
        s.edit("same!")
        s.edit("same")
        clock.pass(1000)
        assertTrue(writes.isEmpty())
        s.edit("") // clearing the note is a change
        s.flush()
        assertEquals(listOf(""), writes)
    }
}
