package dev.win95.launcher.ui

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Whether the screen looks like a tube (Crt.kt). Per phone: not part of the backed up layout. */
object CrtMode {
    var crt by mutableStateOf(false)
        private set
    var flicker by mutableStateOf(false)
        private set

    fun load(prefs: SharedPreferences) {
        crt = prefs.getBoolean("crt", false)
        flicker = prefs.getBoolean("crt_flicker", false)
    }

    fun set(prefs: SharedPreferences, on: Boolean) {
        crt = on
        prefs.edit().putBoolean("crt", on).apply()
    }

    fun setFlicker(prefs: SharedPreferences, on: Boolean) {
        flicker = on
        prefs.edit().putBoolean("crt_flicker", on).apply()
    }
}
