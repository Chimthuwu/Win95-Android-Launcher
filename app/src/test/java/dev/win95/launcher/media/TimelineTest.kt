package dev.win95.launcher.media

import android.media.session.PlaybackState
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import dev.win95.launcher.ui.timeline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimelineTest {
    private var now = 1_000_000L
    private val sent = mutableListOf<Long>()
    private val line = Timeline({ now }, { sent += it })

    private fun state(
        track: String = "song", state: Int? = PlaybackState.STATE_PLAYING, position: Long = 10_000, at: Long = now,
        speed: Float = 1f, actions: Long = PlaybackState.ACTION_SEEK_TO, duration: Long = 200_000,
    ) = Playback.of(track, state, position, at, speed, actions, duration)

    // ---- where it is

    @Test fun playbackMovesOnFromTheLastReport() {
        line.update(state())
        now += 5000
        assertEquals(15_000, line.position())
        now += 1_000_000
        assertEquals(200_000, line.position()) // not past the end
    }

    @Test fun pausedAndBufferingStandStill() {
        for (s in listOf(PlaybackState.STATE_PAUSED, PlaybackState.STATE_BUFFERING)) {
            line.update(state(state = s))
            now += 5000
            assertEquals(10_000, line.position())
        }
        assertTrue(line.playback.playing) // buffering: the button still offers Pause
    }

    @Test fun speedCounts() {
        line.update(state(speed = 1.5f))
        now += 10_000
        assertEquals(25_000, line.position())
        line.update(state(state = PlaybackState.STATE_REWINDING, speed = -4f))
        now += 10_000
        assertEquals(0, line.position())
    }

    @Test fun nonsenseFromPlayersIsHarmless() {
        line.update(state(at = 0)) // never said when: don't count from the phone's start
        assertEquals(10_000, line.position())
        line.update(state(at = now + 60_000))
        assertEquals(10_000, line.position())
        line.update(state(speed = Float.NaN))
        now += 1000
        assertEquals(11_000, line.position())
        assertFalse(state(position = -1).canSeek)
        assertFalse(state(state = null).canSeek)
    }

    // ---- when it can't be moved

    @Test fun unknownLengthOrNoSupportMeansNoSeeking() {
        for (p in listOf(state(duration = 0), state(duration = -1), state(duration = Long.MAX_VALUE), state(actions = PlaybackState.ACTION_PLAY))) {
            line.update(p)
            assertFalse(p.canSeek)
            line.hold(50_000)
            assertFalse(line.dragging)
            line.release()
        }
        assertEquals(0, state(duration = Long.MAX_VALUE).durationMs)
        assertTrue(sent.isEmpty())
    }

    @Test fun elapsedTimeStillRunsWithoutALength() {
        line.update(state(duration = -1))
        now += 3000
        assertEquals(13_000, line.position())
    }

    // ---- moving it

    @Test fun aDragPreviewsAndSendsOnceOnRelease() {
        line.update(state())
        line.hold(20_000)
        for (ms in 21_000L..90_000L step 1000) line.move(ms)
        now += 1000
        line.update(state(position = 11_000)) // reports keep coming in
        assertEquals(90_000, line.position())
        assertTrue(sent.isEmpty())
        line.release()
        assertEquals(listOf(90_000L), sent)
        assertEquals(90_000, line.position())
        line.release()
        assertEquals(1, sent.size)
    }

    @Test fun targetsStayInsideTheTrack() {
        line.update(state())
        line.hold(-5000); line.release()
        line.hold(10_000); line.move(999_999); line.release()
        assertEquals(listOf(0L, 200_000L), sent)
    }

    @Test fun oldReportsAfterReleaseDontPullItBack() {
        val before = state()
        line.update(before)
        line.hold(90_000); line.release()
        now += 1000
        line.update(before)
        assertEquals(91_000, line.position())
        now += 500
        line.update(state(position = 90_000)) // the player's answer
        now += 1000
        assertEquals(91_000, line.position())
    }

    @Test fun aPlayerThatIgnoresItGetsTheLastWord() {
        line.update(state(state = PlaybackState.STATE_PAUSED))
        line.hold(90_000); line.release()
        now += Timeline.PATIENCE_MS - 1
        line.settle()
        assertEquals(90_000, line.position())
        now += 1
        line.settle()
        assertEquals(10_000, line.position())
        line.hold(50_000); line.release() // and it can be tried again
        assertEquals(listOf(90_000L, 50_000L), sent)
    }

    @Test fun anotherTrackOrSessionEndsTheDrag() {
        line.update(state())
        line.hold(90_000)
        line.update(state(track = "next song", position = 0))
        assertFalse(line.dragging)
        line.move(120_000)
        line.release()
        assertTrue(sent.isEmpty())
        assertEquals(0, line.position())
    }

    @Test fun losingTheSessionOrSeekSupportEndsTheDrag() {
        for (gone in listOf(Playback(), state(actions = 0))) {
            line.update(state())
            line.hold(90_000)
            line.update(gone)
            line.release()
        }
        assertTrue(sent.isEmpty())
    }

    @Test fun anotherTrackAlsoEndsTheWaitForAnAnswer() {
        line.update(state())
        line.hold(90_000); line.release()
        line.update(state(track = "next song", position = 0))
        assertEquals(0, line.position())
    }

    @Test fun lettingGoSendsNothing() {
        line.update(state())
        line.hold(90_000)
        line.letGo()
        line.release()
        assertTrue(sent.isEmpty())
        assertEquals(10_000, line.position())
    }

    @Test fun theThumbStaysUnderTheFinger() {
        assertEquals(0f, sliderFraction(5f, 110f, 10f))
        assertEquals(0.5f, sliderFraction(55f, 110f, 10f))
        assertEquals(1f, sliderFraction(500f, 110f, 10f))
        assertEquals(0f, sliderFraction(5f, 8f, 10f))
    }

    // ---- several players

    @Test fun thePlayerInUseIsKept() {
        fun pick(current: String?, playing: Set<String>, all: List<String> = listOf("a", "b", "c")) =
            chooseSession(all, { it == current }, { it in playing })
        assertEquals("b", pick("b", setOf("a", "b")))
        assertEquals("c", pick("b", setOf("c")))
        assertEquals("b", pick("b", emptySet())) // paused, not swapped for another paused one
        assertEquals("a", pick("gone", emptySet()))
        assertNull(pick("b", emptySet(), emptyList()))
    }

    // ---- screen readers

    @Test fun plainPlaybackIsNotReadOut() {
        line.update(state())
        val first = line.spoken()
        repeat(59) { now += 1000; assertEquals(first, line.spoken()) }
        now += 1000
        assertEquals(70_000, line.spoken())
        line.hold(100_000); line.release()
        assertEquals(100_000, line.spoken())
    }

    @Test fun aStepCountsFromWhereItReallyIs() {
        line.update(state())
        assertEquals(10_000, line.spoken())
        assertEquals(20, line.steps)
        now += 40_000 // at 50 s, though the reader was last told 10 s
        line.holdSpoken(20_000); line.release()
        assertEquals(60_000L, sent.last())
        line.holdSpoken(50_000); line.release() // back, straight after
        assertEquals(50_000L, sent.last())
        line.holdSpoken(150_000); line.release() // "set to 75 percent"
        assertEquals(150_000L, sent.last())
    }

    @Test fun theTimelineSaysWhatItIs() {
        line.update(state())
        var set = -1f
        val on = SemanticsConfiguration().apply { timeline(line.spoken(), 200_000, line.steps) { set = it.toFloat() } }
        assertEquals("10 seconds of 3 minutes 20 seconds", on[SemanticsProperties.StateDescription])
        assertEquals(10_000f, on[SemanticsProperties.ProgressBarRangeInfo].current)
        assertEquals(19, on[SemanticsProperties.ProgressBarRangeInfo].steps)
        on[SemanticsActions.SetProgress].action!!(20_000f)
        assertEquals(20_000f, set)
        assertFalse(SemanticsProperties.Disabled in on)

        val off = SemanticsConfiguration().apply { timeline(10_000, 200_000, 20, null) }
        assertTrue(SemanticsProperties.Disabled in off)
        assertFalse(SemanticsActions.SetProgress in off)
    }

    @Test fun times() {
        assertEquals("1:23", clockText(83_999))
        assertEquals("1:02:03", clockText(3_723_000))
        assertEquals("0:00", clockText(-5))
        assertEquals("1 hour 2 minutes 3 seconds", clockWords(3_723_000))
        assertEquals("1 minute", clockWords(60_000))
        assertEquals("0 seconds", clockWords(0))
    }
}
