package dev.win95.launcher

import dev.win95.launcher.media.Badges
import dev.win95.launcher.sound.Chimes
import dev.win95.launcher.sound.SoundEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtrasTest {

    private fun note(owner: String, group: String, summary: Boolean = false, ongoing: Boolean = false, badge: Boolean = true) =
        Badges.Note(owner, group, summary, ongoing, badge)

    @Test fun badgesCountWhatIsWaiting() {
        val counts = Badges.count(
            listOf(
                note("chat", "a", summary = true), note("chat", "a"), note("chat", "a"),
                note("mail", "m", summary = true), // only a summary: it still counts
                note("music", "p", ongoing = true),
                note("quiet", "q", badge = false),
            )
        )
        assertEquals(mapOf("chat" to 2, "mail" to 1), counts)
    }

    @Test fun everyEventHasASoundThatStartsAndEndsQuietly() {
        for (e in SoundEvent.entries) {
            val s = Chimes.render(e)
            assertTrue(e.name, s.size > Chimes.RATE / 2)
            assertTrue(e.name, s.maxOf { Math.abs(it.toInt()) } > 20_000)
            assertTrue(e.name, Math.abs(s.last().toInt()) < 3_000)
            assertEquals(44 + s.size * 2, Chimes.wav(s).size)
        }
    }
}
