package dev.win95.launcher.sound

import java.io.ByteArrayOutputStream
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** When a sound plays. [label] is what Sounds Properties calls it. */
enum class SoundEvent(val label: String) {
    Startup("Start Windows"),
    Shutdown("Exit Windows"),
    Error("Critical Stop"),
    Warning("Exclamation"),
    Question("Question"),
    Info("Asterisk"),
    Recycle("Empty Recycle Bin"),
}

/**
 * The built-in sounds, made here from sine waves and noise: our own tunes in the manner of a 1990s
 * sound card, not copies of anyone's recordings. Plain Kotlin, the same every time.
 */
object Chimes {
    const val RATE = 22_050

    private fun note(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /** Mixes a tone into [out]: two-operator FM, the sound of those cards, with a soft attack and a fading tail. */
    private fun tone(
        out: DoubleArray, at: Double, seconds: Double, midi: Int, level: Double,
        attack: Double = 0.005, decay: Double = 3.0, ratio: Double = 2.0, depth: Double = 1.0, detune: Double = 0.0,
    ) {
        val f = note(midi) * (1 + detune)
        val from = (at * RATE).toInt()
        val n = (seconds * RATE).toInt()
        for (i in 0 until n) {
            val j = from + i
            if (j >= out.size) return
            val t = i.toDouble() / RATE
            val rise = min(1.0, t / attack)
            val fade = exp(-decay * t) * min(1.0, (seconds - t) / 0.05)
            val mod = sin(2 * PI * f * ratio * t) * depth * exp(-decay * 1.5 * t)
            out[j] += level * rise * fade * sin(2 * PI * f * t + mod)
        }
    }

    /** A string-like chord that swells: each note twice, a hair apart. */
    private fun pad(out: DoubleArray, at: Double, seconds: Double, notes: List<Int>, level: Double, attack: Double) {
        for (m in notes) for (d in listOf(-0.0025, 0.0025)) {
            tone(out, at, seconds, m, level, attack = attack, decay = 0.5, ratio = 1.0, depth = 0.8, detune = d)
        }
    }

    /** Echoes, getting quieter: the hall all of these seemed to be played in. */
    private fun hall(out: DoubleArray) {
        for ((delay, gain) in listOf(0.113 to 0.32, 0.197 to 0.24, 0.313 to 0.16)) {
            val d = (delay * RATE).toInt()
            for (i in d until out.size) out[i] += out[i - d] * gain
        }
    }

    fun render(event: SoundEvent): ShortArray {
        val seconds = when (event) {
            SoundEvent.Startup -> 5.5
            SoundEvent.Shutdown -> 3.0
            SoundEvent.Recycle -> 1.1
            SoundEvent.Error -> 0.9
            SoundEvent.Warning, SoundEvent.Question -> 1.2
            SoundEvent.Info -> 1.4
        }
        val out = DoubleArray((seconds * RATE).toInt())
        when (event) {
            SoundEvent.Startup -> {
                // E flat major with a ninth, swelling under a little rising figure
                pad(out, 0.0, 5.3, listOf(39, 51, 58, 62, 65), 0.10, attack = 0.9)
                listOf(0.25 to 75, 0.55 to 82, 0.95 to 79, 1.45 to 87).forEach { (at, m) ->
                    tone(out, at, 2.5, m, 0.20, decay = 2.2, ratio = 3.0, depth = 1.2)
                }
                pad(out, 2.0, 3.4, listOf(67, 70, 77), 0.07, attack = 0.6)
                hall(out)
            }
            SoundEvent.Shutdown -> {
                listOf(0.0 to 82, 0.28 to 77, 0.56 to 74, 0.84 to 70).forEach { (at, m) ->
                    tone(out, at, 1.6, m, 0.24, decay = 2.4, ratio = 3.0, depth = 1.0)
                }
                pad(out, 0.8, 2.1, listOf(46, 58, 62, 65), 0.09, attack = 0.25)
                hall(out)
            }
            SoundEvent.Error -> {
                listOf(48, 54, 60, 63).forEach { tone(out, 0.0, 0.8, it, 0.22, attack = 0.002, decay = 5.0, ratio = 1.0, depth = 2.5) }
                hall(out)
            }
            SoundEvent.Warning -> {
                listOf(57, 64, 69, 73).forEach { tone(out, 0.0, 1.0, it, 0.19, decay = 3.5, ratio = 2.0, depth = 1.5) }
                hall(out)
            }
            SoundEvent.Question -> {
                tone(out, 0.0, 0.5, 72, 0.35, decay = 5.0, ratio = 3.5, depth = 1.0)
                tone(out, 0.16, 0.9, 79, 0.35, decay = 3.5, ratio = 3.5, depth = 1.0)
                hall(out)
            }
            SoundEvent.Info -> {
                tone(out, 0.0, 1.3, 84, 0.40, decay = 3.5, ratio = 3.5, depth = 1.6)
                tone(out, 0.0, 1.0, 72, 0.15, decay = 4.0, ratio = 2.0)
                hall(out)
            }
            SoundEvent.Recycle -> {
                // paper being crumpled: many short crackles of filtered noise, thinning out
                val r = Random(95)
                var at = 0.0
                while (at < 0.85) {
                    val n = ((0.008 + r.nextDouble() * 0.04) * RATE).toInt()
                    val level = (0.25 + r.nextDouble() * 0.6) * (1 - at)
                    val from = (at * RATE).toInt()
                    var low = 0.0
                    val smooth = 0.25 + r.nextDouble() * 0.6
                    for (i in 0 until n) {
                        if (from + i >= out.size) break
                        val white = r.nextDouble() * 2 - 1
                        low += smooth * (white - low)
                        out[from + i] += level * (white - low * 0.6) * exp(-5.0 * i / n)
                    }
                    at += 0.012 + r.nextDouble() * 0.045
                }
            }
        }
        val peak = out.maxOf { abs(it) }.coerceAtLeast(1e-9)
        return ShortArray(out.size) { (out[it] / peak * 0.8 * Short.MAX_VALUE).toInt().toShort() }
    }

    /** A mono 16-bit WAV file. */
    fun wav(samples: ShortArray): ByteArray {
        val data = samples.size * 2
        val out = ByteArrayOutputStream(44 + data)
        fun int(v: Int) = repeat(4) { out.write(v shr (8 * it)) }
        fun short(v: Int) = repeat(2) { out.write(v shr (8 * it)) }
        fun tag(s: String) = out.write(s.toByteArray(Charsets.US_ASCII))
        tag("RIFF"); int(36 + data); tag("WAVE")
        tag("fmt "); int(16); short(1); short(1); int(RATE); int(RATE * 2); short(2); short(16)
        tag("data"); int(data)
        samples.forEach { short(it.toInt()) }
        return out.toByteArray()
    }
}
