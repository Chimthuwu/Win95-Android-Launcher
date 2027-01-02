package dev.win95.launcher

import android.content.ComponentName
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import dev.win95.launcher.ui.PixelArt

/** Ids of the built-in desktop icons. Installed apps use "app:<component>". */
const val SYS_COMPUTER = "sys:computer"
const val SYS_DOCS = "sys:docs"
const val SYS_BIN = "sys:bin"
const val SYS_NETWORK = "sys:network"
const val SYS_BRIEFCASE = "sys:briefcase"
const val SYS_REMOTE = "sys:remote"

/** An always-open strip of program icons along one edge of the desktop (Display Properties). */
enum class ProgramsBar(val label: String) { Off("Off"), Left("Left"), Right("Right") }

/** How the Start menu's Programs submenu fits on a phone screen (Display Properties). */
enum class ProgramsMenuStyle(val label: String) {
    /** Full width, sliding over the Start menu where needed. */
    Wide("Wide"),
    /** The Start menu shrinks to its icons, leaving room beside it for the full program names. */
    Narrow("Narrow"),
}

/** How app icons are drawn. Set for all programs, and per program, in Start > Settings > Icons... */
enum class IconStyle(val label: String) {
    /** A matching original Windows 95 icon where there is one, else Pixelated. */
    Win95("Windows 95"),
    /** The app's own icon, shrunk and drawn with chunky pixels. */
    Pixel("Pixelated"),
    /** The app's own icon, smooth. */
    Original("Original"),
    /** A pastel icon where there is one, else as Windows 95. */
    Pastel("Pastel"),
}

data class AppEntry(
    val id: String,
    val label: String,
    val component: ComponentName,
    /** The app's icon at low resolution, drawn without smoothing. */
    val pixelIcon: ImageBitmap,
    /** The app's icon at full detail. */
    val originalIcon: ImageBitmap,
    /** A Windows 95 stand-in, for apps that have one. */
    val win95Art: PixelArt?,
    /** The profile the app belongs to: null for your own apps, set for work-profile apps. */
    val user: android.os.UserHandle? = null,
    /** When it was installed (your own apps only); 0 if not known. */
    val installed: Long = 0,
    /** A pastel icon, for apps that have one. */
    val pastelArt: PixelArt? = null,
) {
    val pkg: String get() = component.packageName
}

/** A shortcut on the desktop, pinned to a grid cell of a page. col/row of -1 means "hidden, no room". */
data class DesktopSlot(val id: String, val col: Int, val row: Int, val page: Int = 0)

/** How many desktop pages there can be. */
const val MAX_PAGES = 9

sealed interface Visual {
    data class Art(val art: PixelArt) : Visual
    /** smooth: draw scaled with filtering (original app icons) instead of chunky pixels. */
    data class Img(val image: ImageBitmap, val smooth: Boolean = false) : Visual
}

enum class MsgIcon { Info, Warning, Error, Question }

sealed class WinKind(val title: String) {
    /** Boxes that ask or tell something: a screen reader stays in them until they are answered. */
    val isDialog: Boolean
        get() = when (this) {
            Run, ShutDown, SetHome, Update, LayoutRestore, FindBrowse, Help,
            is Message, is Rename, is Delete, is FolderRename, is FolderIcon, is FolderAdd, is FolderDelete -> true
            else -> false
        }

    data object MyComputer : WinKind("My Computer")
    data object Display : WinKind("Display Properties")
    data object Notifications : WinKind("Notifications")
    data object Run : WinKind("Run")
    data object Find : WinKind("Find: Programs")
    data object FindFiles : WinKind("Find: All Files")
    data object Calculator : WinKind("Calculator")
    data object CharMap : WinKind("Character Map")
    /** Chooses the folder to look in. */
    data object FindBrowse : WinKind("Browse for Folder")
    data object ShutDown : WinKind("Shut Down Windows")
    data object DateTime : WinKind("Date/Time Properties")
    data object Network : WinKind("Network Neighborhood")
    data object SetHome : WinKind("Win95 Launcher Setup")
    data object Update : WinKind("Windows Update")
    data object Help : WinKind("Windows Help")
    /** How a copying operation (Transfer) is going. Closing it doesn't stop the copying. */
    data class Copying(val id: String) : WinKind("Copying...")
    data object LayoutRestore : WinKind("Restore Desktop Layout")
    data object Icons : WinKind("Icons")
    data object Explorer : WinKind("Exploring")
    data object Briefcase : WinKind("My Briefcase")
    data object LockScreen : WinKind("Lock Screen Properties")
    data object Sounds : WinKind("Sounds Properties")
    data object ScreenSaver : WinKind("Screen Saver Properties")
    data object AddWidget : WinKind("Add Widget")
    data class Message(val caption: String, val text: String, val icon: MsgIcon) : WinKind(caption)
    data class Rename(val path: String) : WinKind("Rename")
    data class Delete(val path: String) : WinKind("Confirm File Delete")
    data object RecycleBin : WinKind("Recycle Bin")
    data object Minesweeper : WinKind("Minesweeper")
    data object Solitaire : WinKind("Solitaire")
    /** The panel's note in a real editing window (Notepad module's File > Larger window...). */
    data object Notepad : WinKind("Untitled - Notepad")
    /** Which modules Active Desktop shows, and in what order. */
    data object ActiveDesktopProps : WinKind("Active Desktop Properties")
    /** A desktop folder's window; its title is the folder's name (LauncherViewModel.titleOf). */
    data class Folder(val id: String) : WinKind("Folder")
    data class FolderRename(val id: String) : WinKind("Rename")
    data class FolderIcon(val id: String) : WinKind("Change Icon")
    data class FolderAdd(val id: String) : WinKind("Add Programs")
    data class FolderDelete(val id: String) : WinKind("Confirm Folder Delete")
}

data class Win(val id: Int, val kind: WinKind, val minimized: Boolean = false)

enum class ScreenMode { Desktop, SafeToTurnOff, Booting, Dos }

sealed interface MenuEntry
data class MenuItem(
    val label: String,
    val icon: PixelArt? = null,
    val bold: Boolean = false,
    val enabled: Boolean = true,
    /** A tick in front, on or off; null for lines that are never ticked. */
    val checked: Boolean? = null,
    /** The menu this line opens beside it (context menus only). */
    val sub: List<MenuEntry>? = null,
    val onClick: () -> Unit,
) : MenuEntry
data object MenuSeparator : MenuEntry

/** [open]: the line whose own menu is showing. */
data class ContextMenu(val at: Offset, val entries: List<MenuEntry>, val open: MenuItem? = null)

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
    "Midnight" to 0xFF24225C,
    "Pack Blue" to 0xFF1C65BE,
    "Periwinkle" to 0xFF6470C4,
)

/** The desktop colour the Pastel icon style starts with. */
const val PASTEL_WALLPAPER = 0xFF24225C
