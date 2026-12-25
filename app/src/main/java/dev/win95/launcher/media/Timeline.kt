package dev.win95.launcher.media

import android.media.session.PlaybackState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/** Longer than this isn't a length but a player's way of saying it doesn't know (live streams). */
private const val LONGEST_MS = 7 * 24 * 3600_000L

/** What a media session last said about its playback, with nonsense taken out. */
data class Playback(
    /** Which track of which session: anything that changes when either does. Null: nothing there. */
    val track: Any? = null,
    val positionMs: Long = 0,
    /** When it was at [positionMs], on the elapsedRealtime clock; 0 if the player didn't say. */
    val atMs: Long = 0,
    val speed: Float = 0f,
    /** 0: unknown. */
    val durationMs: Long = 0,
    /** Playing as far as the user is concerned, so also while it buffers. */
    val playing: Boolean = false,
    /** Something is loaded, even if paused. */
    val active: Boolean = false,
    val canSeek: Boolean = false,
) {
    fun positionAt(now: Long): Long = clamp(positionMs + if (atMs > 0) ahead(now - atMs) else 0)

    /** How far playback gets in [ms]. */
    fun ahead(ms: Long): Long = (ms.coerceAtLeast(0) * speed.toDouble()).toLong()

    fun clamp(ms: Long): Long = if (durationMs > 0) ms.coerceIn(0, durationMs) else ms.coerceAtLeast(0)

    companion object {
        /** From a PlaybackState's own values; [state] null when the session has none. */
        fun of(track: Any, state: Int?, position: Long, updatedAt: Long, speed: Float, actions: Long, duration: Long): Playback {
            val moving = state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_FAST_FORWARDING ||
                state == PlaybackState.STATE_REWINDING
            val length = if (duration in 1..LONGEST_MS) duration else 0
            return Playback(
                track = track,
                positionMs = position.coerceAtLeast(0),
                atMs = updatedAt.coerceAtLeast(0),
                speed = if (!moving) 0f else if (speed.isNaN() || speed.isInfinite()) 1f else speed,
                durationMs = length,
                playing = moving || state == PlaybackState.STATE_BUFFERING,
                active = state != null && state != PlaybackState.STATE_NONE && state != PlaybackState.STATE_STOPPED &&
                    state != PlaybackState.STATE_ERROR,
                // position -1: the player itself doesn't know where it is
                canSeek = length > 0 && position >= 0 && state != null && actions and PlaybackState.ACTION_SEEK_TO != 0L,
            )
        }
    }
}

/**
 * Where the playhead is shown, and moving it. While it is held only the display follows; one request
 * goes out on release. Players answer a request late, or never: until then the new place is shown,
 * after [PATIENCE_MS] whatever the player says. Main thread only.
 */
class Timeline(private val clock: () -> Long, private val send: (Long) -> Unit) {
    companion object {
        const val PATIENCE_MS = 3000L
        /** The player counts as having followed when it is this close. */
        const val NEAR_MS = 1500L
        /** A screen reader hears of plain playback only this often. */
        const val SPOKEN_EVERY_MS = 60_000L
    }

    private class Aim(val track: Any, val target: Long)
    private class Sent(val track: Any, val target: Long, val since: Long)

    var playback by mutableStateOf(Playback())
        private set
    private var held by mutableStateOf<Aim?>(null)
    private var sent by mutableStateOf<Sent?>(null)
    /** Counts the jumps that aren't plain playback. */
    private var jumps by mutableStateOf(0)

    val dragging: Boolean get() = held != null

    /** News from the session. A held playhead stays put, unless it belongs to something else now. */
    fun update(p: Playback) {
        if (held?.track != p.track || !p.canSeek) held = null
        if (sent?.track != p.track) sent = null
        if (playback != p) playback = p
        settle()
    }

    /** Stops waiting for the player once it has followed, or has had its time. */
    fun settle() {
        val s = sent ?: return
        val now = clock()
        val followed = abs(playback.positionAt(now) - expected(s, now)) <= NEAR_MS
        if (!followed && now - s.since < PATIENCE_MS) return
        sent = null
        if (!followed) jumps++
    }

    private fun expected(s: Sent, now: Long) = playback.clamp(s.target + playback.ahead(now - s.since))

    fun position(): Long {
        held?.let { return it.target }
        val now = clock()
        return sent?.let { expected(it, now) } ?: playback.positionAt(now)
    }

    /** Takes hold of the playhead at [ms]. Nothing happens where seeking isn't possible. */
    fun hold(ms: Long) {
        val track = playback.track
        if (track != null && playback.canSeek) held = Aim(track, playback.clamp(ms))
    }

    /** Moves a held playhead; without effect after its track has gone. */
    fun move(ms: Long) {
        held?.let { held = Aim(it.track, playback.clamp(ms)) }
    }

    fun letGo() {
        held = null
    }

    fun release() {
        val h = held ?: return
        held = null
        if (h.track != playback.track || !playback.canSeek) return
        sent = Sent(h.track, h.target, clock())
        jumps++
        send(h.target)
    }

    // ---- for screen readers ------------------------------------------------------------------

    /** One press of a volume key: 10 seconds, or more in tracks over 10 minutes. */
    val steps: Int get() = (playback.durationMs / 10_000).toInt().coerceIn(1, 60)

    private var spoken = 0L
    private var spokenFor: Any? = null

    /**
     * The position as told to a screen reader. It reads out every change of it, so this one stands
     * still while a track just plays on, and is only exact after something happened.
     */
    fun spoken(): Long {
        val about = Triple(playback.track, playback.playing, jumps)
        val at = position()
        if (about != spokenFor || abs(at - spoken) >= SPOKEN_EVERY_MS) {
            spoken = at
            spokenFor = about
        }
        return playback.clamp(spoken)
    }

    /** Takes hold where a screen reader asked for: a step counts from where the track really is. */
    fun holdSpoken(ms: Long) {
        val by = ms - spoken()
        val step = playback.durationMs / steps
        hold(if (abs(abs(by) - step) < 1000) position() + by else ms)
    }
}

/** The session to show: the [current] one as long as it plays, else one that does, else stay. */
fun <T> chooseSession(all: List<T>, current: (T) -> Boolean, playing: (T) -> Boolean): T? {
    val now = all.firstOrNull(current)
    return if (now != null && playing(now)) now else all.firstOrNull(playing) ?: now ?: all.firstOrNull()
}

/** How far along a slider [width] wide a finger at [x] is, when its thumb is [thumb] wide. */
fun sliderFraction(x: Float, width: Float, thumb: Float): Float =
    if (width <= thumb) 0f else ((x - thumb / 2) / (width - thumb)).coerceIn(0f, 1f)

/** 83_000 -> "1:23", the CD Player's readout format; "1:02:03" from an hour on. */
fun clockText(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 3600) "%d:%02d".format(s / 60, s % 60) else "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
}

/** 83_000 -> "1 minute 23 seconds". */
fun clockWords(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    fun part(n: Long, unit: String) = if (n == 0L) null else "$n $unit" + if (n == 1L) "" else "s"
    return listOfNotNull(part(s / 3600, "hour"), part(s / 60 % 60, "minute"), part(s % 60, "second")).joinToString(" ").ifEmpty { "0 seconds" }
}
