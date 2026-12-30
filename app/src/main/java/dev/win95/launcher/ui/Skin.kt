package dev.win95.launcher.ui

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

/** How the whole launcher looks. The colours and shapes follow Desktop Time Machine's eras. */
enum class Skin(val label: String) { Win95("Windows 95"), WinXP("Windows XP"), MacOsX("Mac OS X") }

/**
 * The chosen theme and CRT mode. Compose state, so everything that reads a colour redraws when it
 * changes. Per phone: not part of the layout that is backed up or sent to the PC.
 */
object Skins {
    var current by mutableStateOf(Skin.Win95)
        private set
    var crt by mutableStateOf(false)
        private set
    var flicker by mutableStateOf(false)
        private set

    val xp: Boolean get() = current == Skin.WinXP
    val mac: Boolean get() = current == Skin.MacOsX
    /** Both of the later eras: soft rounded edges and white menus, not 95's bevels. */
    val soft: Boolean get() = current != Skin.Win95

    fun load(prefs: SharedPreferences) {
        current = Skin.entries.firstOrNull { it.name == prefs.getString("skin", null) } ?: Skin.Win95
        crt = prefs.getBoolean("crt", false)
        flicker = prefs.getBoolean("crt_flicker", false)
    }

    fun choose(prefs: SharedPreferences, skin: Skin) {
        current = skin
        prefs.edit().putString("skin", skin.name).apply()
    }

    fun setCrt(prefs: SharedPreferences, on: Boolean) {
        crt = on
        prefs.edit().putBoolean("crt", on).apply()
    }

    fun setFlicker(prefs: SharedPreferences, on: Boolean) {
        flicker = on
        prefs.edit().putBoolean("crt_flicker", on).apply()
    }
}

/** The Windows XP colours, from the Desktop Time Machine stylesheet. */
object XP {
    val Blue = Color(0xFF245EDB)
    val BlueLight = Color(0xFF3C8CF4)
    val BlueDark = Color(0xFF0B3F9C)
    val Highlight = Color(0xFF316AC5)
    val Face = Color(0xFFECE9D8)
    val Edge = Color(0xFF7F9DB9)
    val MenuText = Color(0xFF123D72)

    val taskbar = arrayOf(0f to Color(0xFF3F9AF0), 0.38f to Color(0xFF236FC8), 0.39f to Color(0xFF1554A8), 0.41f to Color(0xFF2F79C8), 0.7f to Color(0xFF1D5BAB), 1f to Color(0xFF174C98))
    val title = arrayOf(0f to BlueLight, 0.45f to Blue, 0.46f to BlueDark, 1f to Blue)
    val start = arrayOf(0f to Color(0xFF8EDB56), 0.42f to Color(0xFF54B52B), 0.43f to Color(0xFF2D8712), 1f to Color(0xFF3F9D1B))
}
