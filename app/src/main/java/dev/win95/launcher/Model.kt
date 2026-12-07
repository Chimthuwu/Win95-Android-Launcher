package dev.win95.launcher

import android.content.ComponentName
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import dev.win95.launcher.ui.PixelArt

/** Ids of the built-in desktop icons. Installed apps use "app:<component>". */
const val SYS_COMPUTER = "sys:computer"
const val SYS_DOCS = "sys:docs"
const val SYS_BIN = "sys:bin"

data class AppEntry(
    val id: String,
    val label: String,
    val component: ComponentName,
    val icon: ImageBitmap,
) {
    val pkg: String get() = component.packageName
}

/** A shortcut on the desktop, pinned to a grid cell. col/row of -1 means "hidden, no room". */
data class DesktopSlot(val id: String, val col: Int, val row: Int)

sealed interface Visual {
    data class Art(val art: PixelArt) : Visual
    data class Img(val image: ImageBitmap) : Visual
}

enum class MsgIcon { Info, Warning, Error, Question }

sealed class WinKind(val title: String) {
    data object MyComputer : WinKind("My Computer")
    data object Display : WinKind("Display Properties")
    data object Run : WinKind("Run")
    data object Find : WinKind("Find: Programs")
    data object ShutDown : WinKind("Shut Down Windows")
    data object DateTime : WinKind("Date/Time Properties")
    data object Network : WinKind("Network")
    data object SetHome : WinKind("Win95 Launcher Setup")
    data object Update : WinKind("Windows Update")
    data class Message(val caption: String, val text: String, val icon: MsgIcon) : WinKind(caption)
}

data class Win(val id: Int, val kind: WinKind, val minimized: Boolean = false)

enum class ScreenMode { Desktop, SafeToTurnOff, Booting, Dos }

sealed interface MenuEntry
data class MenuItem(
    val label: String,
    val icon: PixelArt? = null,
    val bold: Boolean = false,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
) : MenuEntry
data object MenuSeparator : MenuEntry

data class ContextMenu(val at: Offset, val entries: List<MenuEntry>)

/** The colours you can pick in Display Properties. */
val WALLPAPERS: List<Pair<String, Long>> = listOf(
    "Teal" to 0xFF008080,
    "Navy" to 0xFF000080,
    "Black" to 0xFF000000,
    "Dark Green" to 0xFF008000,
    "Purple" to 0xFF800080,
    "Maroon" to 0xFF800000,
    "Olive" to 0xFF808000,
    "Gray" to 0xFF808080,
)
