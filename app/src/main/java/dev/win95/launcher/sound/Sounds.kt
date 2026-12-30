package dev.win95.launcher.sound

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.win95.launcher.Diag
import java.io.File
import kotlin.concurrent.thread

private const val KEY_SOUNDS = "sounds_on"
private const val KEY_SOUND_OFF = "sound_off_"
private const val KEY_SOUND_FILE = "sound_file_"
private const val MAX_BYTES = 5L * 1024 * 1024

/**
 * Plays the sound scheme: the built-in [Chimes], or the user's own file for any event. Nothing is
 * heard while the phone is on silent or vibrate.
 */
class Sounds(private val ctx: Context, private val prefs: SharedPreferences) {
    var on by mutableStateOf(prefs.getBoolean(KEY_SOUNDS, true))
        private set
    /** Events switched off one by one. */
    val muted = mutableStateMapOf<SoundEvent, Boolean>()
    /** The names of the user's own files. */
    val own = mutableStateMapOf<SoundEvent, String>()
    private var player: MediaPlayer? = null
    private val folder get() = File(ctx.filesDir, "sounds").apply { mkdirs() }

    init {
        SoundEvent.entries.forEach { e ->
            if (prefs.getBoolean(KEY_SOUND_OFF + e.name, false)) muted[e] = true
            prefs.getString(KEY_SOUND_FILE + e.name, null)?.let { own[e] = it }
        }
    }

    fun turnOn(value: Boolean) {
        on = value
        prefs.edit().putBoolean(KEY_SOUNDS, value).apply()
        if (!value) stop()
    }

    fun setEnabled(e: SoundEvent, value: Boolean) {
        if (value) muted.remove(e) else muted[e] = true
        prefs.edit().putBoolean(KEY_SOUND_OFF + e.name, !value).apply()
    }

    private fun custom(e: SoundEvent) = File(folder, "own-${e.name}")

    /** Takes a copy of the picked file. Returns what went wrong, or null. */
    fun choose(e: SoundEvent, uri: Uri): String? {
        return try {
            val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            } ?: "Your file"
            val temp = File(folder, "picking")
            ctx.contentResolver.openInputStream(uri)!!.use { input ->
                temp.outputStream().use { out ->
                    val buffer = ByteArray(65536)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_BYTES) return "That file is too big. A sound can be up to 5 MB."
                        out.write(buffer, 0, n)
                    }
                }
            }
            // Only keep what the phone can actually play.
            MediaPlayer().run {
                try {
                    setDataSource(temp.path)
                    prepare()
                } finally {
                    release()
                }
            }
            if (!temp.renameTo(custom(e))) return "The file could not be saved."
            own[e] = name
            prefs.edit().putString(KEY_SOUND_FILE + e.name, name).apply()
            null
        } catch (x: Exception) {
            Diag.w("sound not usable", x)
            "That file could not be played."
        } finally {
            File(folder, "picking").delete()
        }
    }

    fun useBuiltIn(e: SoundEvent) {
        custom(e).delete()
        own.remove(e)
        prefs.edit().remove(KEY_SOUND_FILE + e.name).apply()
    }

    fun play(e: SoundEvent) {
        if (on && muted[e] != true) preview(e)
    }

    /** Plays [e] even if it is switched off (the Play button). */
    fun preview(e: SoundEvent) {
        val audio = ctx.getSystemService(AudioManager::class.java) ?: return
        if (audio.ringerMode != AudioManager.RINGER_MODE_NORMAL) return
        val own = custom(e).takeIf { this.own.containsKey(e) && it.exists() }
        // Making a built-in sound takes a moment the first time.
        thread(name = "sound") {
            try {
                val file = own ?: builtIn(e)
                synchronized(this) {
                    player?.release()
                    player = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                                .build()
                        )
                        setDataSource(file.path)
                        prepare()
                        start()
                    }
                }
            } catch (x: Exception) {
                Diag.w("sound ${e.name} not played", x)
            }
        }
    }

    private fun builtIn(e: SoundEvent): File {
        // The version in the name makes an update with new sounds make them again.
        val file = File(folder, "${e.name}-1.wav")
        synchronized(folder.path.intern()) {
            if (!file.exists()) {
                val temp = File(folder, "${e.name}.part")
                temp.writeBytes(Chimes.wav(Chimes.render(e)))
                temp.renameTo(file)
            }
        }
        return file
    }

    fun stop() = synchronized(this) {
        player?.release()
        player = null
    }
}
