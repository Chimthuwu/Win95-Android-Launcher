package dev.win95.launcher

import dev.win95.launcher.media.Notices
import dev.win95.launcher.ui.PastelSkin
import dev.win95.launcher.ui.CrtMode
import android.widget.Toast
import android.os.Bundle
import android.app.ActivityManager
import android.app.Application
import androidx.core.app.NotificationManagerCompat
import dev.win95.launcher.media.Badges
import dev.win95.launcher.media.MediaSessions
import dev.win95.launcher.saver.KEY_SAVER_KIND
import dev.win95.launcher.saver.SaverKind
import dev.win95.launcher.saver.savedSaver
import dev.win95.launcher.sound.SoundEvent
import dev.win95.launcher.sound.Sounds
import android.app.DownloadManager
import android.Manifest
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.win95.launcher.bridge.Bridge
import dev.win95.launcher.bridge.BridgeGuard
import dev.win95.launcher.bridge.BridgeHost
import dev.win95.launcher.bridge.BridgeItem
import dev.win95.launcher.bridge.BridgeRecovery
import dev.win95.launcher.bridge.BridgeState
import dev.win95.launcher.bridge.LocalNetwork
import dev.win95.launcher.bridge.MdnsResponder
import dev.win95.launcher.bridge.MiniWebSocketServer
import dev.win95.launcher.remote.RemoteActivity
import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.IconRes
import dev.win95.launcher.ui.PixelArt
import dev.win95.launcher.ui.ResArt
import dev.win95.launcher.ui.TASKBAR_DP
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KEY_CONFIG = "config"
private const val KEY_SEEDED = "seeded"
private const val KEY_NETWORK_ADDED = "network_icon_added"
private const val KEY_BRIEFCASE_ADDED = "briefcase_icon_added"
/** The PC's last address and pairing code; kept with the other secrets, out of backups. */
private const val KEY_PC_ADDRESS = "pc_address"
private const val KEY_PC_CODE = "pc_code"
/** For reaching that PC from away: its name, public key and the service's address. */
private const val KEY_PC_NAME = "pc_name"
private const val KEY_PC_KEY = "pc_key"
private const val KEY_PC_CLOUD = "pc_cloud"
private const val KEY_PC_MACS = "pc_macs"
private const val KEY_PC_FORGOT = "pc_forgot"
private const val PAIR_CHECK_MS = 60 * 60 * 1000L
private const val KEY_BRIDGE_ON = "bridge_enabled"
private const val KEY_BRIDGE_TOKEN = "bridge_token"
/** The connection the PC connection is trusted on (LocalNetwork; kept with the secrets). */
private const val KEY_BRIDGE_HOME = "bridge_home"
/** Settings file for the pairing code; excluded from backups (res/xml/backup_rules*.xml). */
private const val SECRET_PREFS = "win95_secret"
private const val KEY_BRIDGE_ALIAS = "bridge_alias"
internal const val SITE_URL = "https://windows-95.pages.dev"
private const val KEY_ICON_SCALE = "icon_scale"
private const val KEY_NARROW_SUBMENUS = "narrow_submenus" // old on/off setting, read once
private const val KEY_PROGRAMS_MENU = "programs_menu_style"
private const val KEY_PROGRAMS_BAR = "programs_bar"
/** Programs bar docked and always visible; off by default (then a swipe shows it). */
private const val KEY_PROGRAMS_BAR_ALWAYS = "programs_bar_always_show"
/** Swiped-out Programs bar: a full-size list with names instead of the mini icon strip. */
private const val KEY_PROGRAMS_BAR_FULL = "programs_bar_full"

/** Width of the Programs bar (icon cell + border), in dp. The PC editor draws it too. */
const val PROGRAMS_BAR_DP = 68f
private const val KEY_LAST_GRID = "last_grid"
private const val KEY_GRID_LAYOUTS = "grid_layouts"
private const val KEY_AUTO_ARRANGE = "auto_arrange"
/** The desktop as it was before Arrange Icons, and before a layout was restored. */
private const val KEY_ARRANGE_UNDO = "arrange_undo"
private const val KEY_LAYOUT_UNDO = "layout_undo"
/** App names and components saved between runs, so the desktop never opens without its apps. */
private const val KEY_APP_CACHE = "app_catalog_cache"
private const val KEY_REMOTE_ADDED = "remote_added"
private const val KEY_BADGES = "badges_on"
private const val KEY_PASTEL_WALLPAPER = "pastel_wallpaper"
private const val KEY_PASTEL_WINDOWS = "pastel_windows"
private const val KEY_WIN95_NOTICES = "win95_notices"
private const val KEY_SAVER_WAIT = "saver_wait"
/** The phone's boot count when the start-up sound last played. */
private const val KEY_SOUND_BOOT = "sound_boot"
// Active Desktop panel (see ui/ActiveDesktop.kt)
private const val KEY_ACTIVE_MODULES = "active_modules"
private const val KEY_ACTIVE_QUICK = "active_quick"
private const val KEY_ACTIVE_RECENT = "active_recent"
private const val KEY_ACTIVE_NOTES = "active_notes"

/** Desktop icon sizes offered in Display Properties: label to scale factor. */
val ICON_SCALES = listOf("Small" to 0.8f, "Normal" to 1f, "Large" to 1.25f)

// Pre-config keys, only read once to migrate an older install.
private const val LEGACY_WALLPAPER = "wallpaper"
private const val LEGACY_DESKTOP = "desktop"

/** Icons are rasterised at this size, then drawn bigger with no smoothing. */
private const val ICON_PX = 24
private const val ORIGINAL_ICON_PX = 96
private const val KEY_ICON_STYLE = "icon_style"
private const val KEY_APP_ICON_STYLES = "app_icon_styles"

// Desktop order on first run: down the left edge, top to bottom.
private val SYSTEM_IDS = listOf(SYS_COMPUTER, SYS_DOCS, SYS_BRIEFCASE, SYS_NETWORK, SYS_REMOTE, SYS_BIN)
/** Desktop icons one build added that don't belong there: taken off again on start. */
private val RETIRED_IDS = setOf("sys:mypc", "sys:mines", "sys:solitaire")

/** Row marker for "the bottom row, whichever that turns out to be" (resolved in fitToGrid). */
private const val ROW_BOTTOM = -2

class LauncherViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Context = app.applicationContext
    private val launcherApps: LauncherApps = ctx.getSystemService(LauncherApps::class.java)
    private val prefs = ctx.getSharedPreferences("win95", Context.MODE_PRIVATE)
    /** The pairing code lives apart from the other settings: it's left out of Android backups. */
    private val secrets = ctx.getSharedPreferences(SECRET_PREFS, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ state

    /** My Documents and the Recycle Bin (Files.kt). */
    val files = FilesController(this, ctx)
    /** Windows Update (WindowsUpdate.kt). */
    val update = WindowsUpdate(this, ctx)
    /** Start > Find > Files or Folders (FindController.kt). */
    val find = FindController(this)
    private val clipboard = AndroidClipboard(ctx)
    /** Start > Programs > Accessories (Accessories.kt). */
    val calculator = CalculatorController(prefs, clipboard) { text, icon -> message("Calculator", text, icon) }
    val charMap = CharMapController(clipboard)
    /** What is being copied, and the Copying... windows (TransferController.kt). */
    val copying = TransferController(this) { bridge }
    /** Backing up and restoring the desktop layout (LayoutController.kt). */
    val layout = LayoutController(this, ctx)
    /** Minesweeper and Solitaire (GamesController.kt). */
    val games = GamesController(prefs)
    /** Desktop pages and widgets (Pages.kt). */
    val pages = Pages(this, ctx, prefs)
    /** The columns and rows of the desktop as last drawn. */
    val grid: Pair<Int, Int> get() = gridCols to gridRows
    val density: Float get() = ctx.resources.displayMetrics.density
    val packageManager: PackageManager get() = ctx.packageManager
    /** The sound scheme (sound/Sounds.kt). */
    val sounds = Sounds(ctx, prefs)

    init { CrtMode.load(prefs) }

    fun setCrt(on: Boolean) = CrtMode.set(prefs, on)
    fun setCrtFlicker(on: Boolean) = CrtMode.setFlicker(prefs, on)
    // (all properties are declared before `init` on purpose: initialisers run in order)

    // Notification badges (media/Badges.kt)
    var badgesOn by mutableStateOf(prefs.getBoolean(KEY_BADGES, true))
        private set
    /** Whether Android lets us count notifications; looked at again each time we come to the front. */
    var badgeAccess by mutableStateOf(false)
        private set

    fun toggleBadges(on: Boolean) {
        badgesOn = on
        prefs.edit().putBoolean(KEY_BADGES, on).apply()
    }

    fun refreshBadgeAccess() {
        badgeAccess = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        if (!badgeAccess) Badges.clear()
    }

    fun openBadgeAccess() = MediaSessions.openSettings(ctx)

    /** What the badge on [id] says: a program's notifications, or those of everything in a folder. */
    fun badgeCount(id: String): Int {
        if (!badgesOn) return 0
        if (isFolderId(id)) return folderOf(id)?.items?.sumOf { badgeCount(it) } ?: 0
        return if (id.startsWith("app:")) Badges.counts[AppIds.packageKey(id)] ?: 0 else 0
    }

    // Sounds (ui/ExtrasWindows.kt)
    /** Set by MainActivity: Android's file picker, for a sound of your own. */
    var pickSound: (() -> Unit)? = null
    private var pickingFor: SoundEvent? = null

    fun browseSound(e: SoundEvent) {
        pickingFor = e
        pickSound?.invoke()
    }

    fun soundPicked(uri: Uri?) {
        val e = pickingFor ?: return
        pickingFor = null
        if (uri == null) return
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) { sounds.choose(e, uri) }
            if (error != null) message("Sounds", error, MsgIcon.Warning) else sounds.preview(e)
        }
    }

    // Screen saver (saver/)
    var saverKind by mutableStateOf(savedSaver(ctx))
        private set
    var saverWait by mutableStateOf(prefs.getInt(KEY_SAVER_WAIT, 2))
        private set
    var saverShown by mutableStateOf(false)

    fun changeSaver(kind: SaverKind) {
        saverKind = kind
        prefs.edit().putString(KEY_SAVER_KIND, kind.name).apply()
    }

    fun changeSaverWait(minutes: Int) {
        saverWait = minutes
        prefs.edit().putInt(KEY_SAVER_WAIT, minutes).apply()
    }

    fun previewSaver() {
        if (saverKind != SaverKind.None) saverShown = true
    }

    fun openDreamSettings() {
        start(Intent(Settings.ACTION_DREAM_SETTINGS), "Screen saver settings")
    }

    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set

    /** Shortcuts on the desktop, in no particular order. Each carries its grid cell. */
    val desktop = mutableStateListOf<DesktopSlot>()

    var theme by mutableStateOf(Theme())
        private set
    var labels by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    /** Folders on the desktop (Folders.kt). Their desktop places are ordinary slots in [desktop]. */
    var folders by mutableStateOf<List<DesktopFolder>>(emptyList())
        private set
    private var iconB64: Map<String, String> = emptyMap()
    private var iconBitmaps by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
    private val iconCache = HashMap<String, ImageBitmap>()

    /** The Pastel icon style keeps its own desktop colour, so leaving it brings yours back. */
    private var pastelWallpaper by mutableStateOf(prefs.getInt(KEY_PASTEL_WALLPAPER, PASTEL_WALLPAPER.toInt()))
    val wallpaper: Color get() = Color(if (iconStyle == IconStyle.Pastel) pastelWallpaper else theme.wallpaper)

    var pastelWindows by mutableStateOf(prefs.getBoolean(KEY_PASTEL_WINDOWS, true).also { PastelSkin.windows = it })
        private set

    fun togglePastelWindows(on: Boolean) {
        pastelWindows = on
        PastelSkin.windows = on
        prefs.edit().putBoolean(KEY_PASTEL_WINDOWS, on).apply()
        bridge?.broadcastItems(bridgeItems())
    }

    var screen by mutableStateOf(ScreenMode.Desktop)
        private set

    val windows = mutableStateListOf<Win>()

    var startOpen by mutableStateOf(false)
        private set
    /** The open submenu; "programs/accessories" is one within another. */
    var startSub by mutableStateOf<String?>(null)
    var contextMenu by mutableStateOf<ContextMenu?>(null)
        private set
    var selectedId by mutableStateOf<String?>(null)

    private var nextWinId = 1
    private var gridCols = 4
    private var gridRows = 7
    private var layoutKnown = false
    /** Whether the desktop has reported its real grid size yet. */
    val gridKnown: Boolean get() = layoutKnown

    // PC bridge
    /** OFF, or how a switched-on connection is doing. [bridgeEnabled]: open right now. */
    var bridgeState by mutableStateOf(BridgeState.OFF)
        private set
    var bridgeEnabled by mutableStateOf(false)
        private set
    var bridgeClients by mutableStateOf(0)
        private set
    var bridgeAddress by mutableStateOf("")
        private set
    /** The name the PC can use instead of the IP (e.g. myphone.local), or null if it couldn't be set up. */
    var bridgeAlias by mutableStateOf<String?>(null)
        private set
    var bridgeError by mutableStateOf<String?>(null)
        private set

    /** A PC that has been told how to edit this phone, and can be controlled from it. */
    data class LinkedPc(val name: String, val host: String, val port: Int, val code: String)

    var linkedPc by mutableStateOf<LinkedPc?>(null)
        private set
    var linking by mutableStateOf(false)
        private set
    var linkError by mutableStateOf<String?>(null)
        private set

    /** Closes the PC connection away from its own network, and opens it again there. */
    private val bridgeGuard = BridgeGuard(ctx, object : BridgeRecovery.Env {
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        override fun open(): Boolean = openBridge()
        override fun close() = closeBridge()
        override fun canProve(): Boolean = savedPc() != null
        override fun prove(done: (BridgeRecovery.Proof) -> Unit) = askSavedPc(Bridge.DEFAULT_PORT) { done(it) }

        override fun after(ms: Long, run: () -> Unit): () -> Unit {
            val r = Runnable { run() }
            main.postDelayed(r, ms)
            return { main.removeCallbacks(r) }
        }

        override fun now(): Long = SystemClock.elapsedRealtime()

        override fun onState(state: BridgeState) = bridgeStateChanged(state)

        override fun onSwitchedOff(why: String) {
            bridgeError = why
        }
    })

    /** Size of desktop icons and their grid cells (1 = normal). Smaller fits more icons. */
    var iconScale by mutableStateOf(1f)
        private set

    /** Desktop menu > Arrange Icons > Auto Arrange: no gaps, new icons at the end. */
    var autoArrange by mutableStateOf(prefs.getBoolean(KEY_AUTO_ARRANGE, false))
        private set
    var canUndoArrange by mutableStateOf(prefs.contains(KEY_ARRANGE_UNDO))
        private set
    var canUndoRestore by mutableStateOf(prefs.contains(KEY_LAYOUT_UNDO))
        private set

    var programsMenuStyle by mutableStateOf(ProgramsMenuStyle.Wide)
        private set

    var programsBar by mutableStateOf(ProgramsBar.Off)
        private set

    fun changeProgramsBar(side: ProgramsBar) {
        programsBar = side
        programsBarShown = false
        prefs.edit().putString(KEY_PROGRAMS_BAR, side.name).apply()
    }

    /** Hide the Programs bar until a swipe brings it out: the default, unless "Always show" is ticked. */
    var programsBarSwipe by mutableStateOf(true)
        private set

    /** In swipe mode: whether the bar is out right now. */
    var programsBarShown by mutableStateOf(false)

    /** Display Properties > "Always show": keep the bar docked beside the desktop. */
    fun toggleProgramsBarAlwaysShow(on: Boolean) {
        programsBarSwipe = !on
        programsBarShown = false
        prefs.edit().putBoolean(KEY_PROGRAMS_BAR_ALWAYS, on).apply()
    }

    /** Swipe mode: the bar comes out as a full-size list with program names (else the mini strip). */
    var programsBarFull by mutableStateOf(false)
        private set

    fun changeProgramsBarFull(full: Boolean) {
        programsBarFull = full
        prefs.edit().putBoolean(KEY_PROGRAMS_BAR_FULL, full).apply()
    }

    /** The bar takes desktop space only when it's docked and always shown. */
    val programsBarDocked: Boolean get() = programsBar != ProgramsBar.Off && !programsBarSwipe

    // ------------------------------------------------------------------ Active Desktop

    /** Active Desktop: the swipeable panel of pinned apps, recents, media, notes and status. */
    var activeDesktopShown by mutableStateOf(false)

    fun toggleActiveDesktop() {
        if (activeDesktopShown) {
            activeDesktopShown = false
        } else {
            closeMenus()
            activeDesktopShown = true
        }
    }

    /** Which modules exist, their order, and each one's enabled/collapsed state. */
    var activeModules by mutableStateOf(ActiveDesktopConfig.modulesFromJson(null))
        private set

    private fun persistActiveModules() {
        prefs.edit().putString(KEY_ACTIVE_MODULES, ActiveDesktopConfig.modulesToJson(activeModules)).apply()
    }

    fun setActiveModuleEnabled(module: ActiveModule, on: Boolean) {
        activeModules = activeModules.map { if (it.module == module) it.copy(enabled = on) else it }
        persistActiveModules()
    }

    fun setActiveModuleCollapsed(module: ActiveModule, collapsed: Boolean) {
        activeModules = activeModules.map { if (it.module == module) it.copy(collapsed = collapsed) else it }
        persistActiveModules()
    }

    /** Properties-style reordering: swap one module with its upper or lower neighbour. */
    fun moveActiveModule(module: ActiveModule, up: Boolean) {
        val list = activeModules.toMutableList()
        val i = list.indexOfFirst { it.module == module }
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return
        list[i] = list[j].also { list[j] = list[i] }
        activeModules = list
        persistActiveModules()
    }

    /** Properties: put the modules back the way they came. */
    fun resetActiveModules() {
        activeModules = ActiveDesktopConfig.defaults()
        persistActiveModules()
    }

    /** Quick Launch: the apps the user pinned to the panel, in pin order. */
    var quickLaunch by mutableStateOf<List<String>>(emptyList())
        private set

    fun toggleQuickPin(id: String) {
        quickLaunch = if (id in quickLaunch) {
            quickLaunch - id
        } else {
            (quickLaunch + id).takeLast(ActiveDesktopConfig.MAX_QUICK)
        }
        prefs.edit().putString(KEY_ACTIVE_QUICK, ActiveDesktopConfig.idsToJson(quickLaunch)).apply()
    }

    /** Quick Launch reordering: swap a pin with its upper or lower neighbour. */
    fun moveQuick(id: String, up: Boolean) {
        val list = quickLaunch.toMutableList()
        val i = list.indexOf(id)
        val j = if (up) i - 1 else i + 1
        if (i < 0 || j !in list.indices) return
        list[i] = list[j].also { list[j] = list[i] }
        quickLaunch = list
        prefs.edit().putString(KEY_ACTIVE_QUICK, ActiveDesktopConfig.idsToJson(quickLaunch)).apply()
    }

    /** The Pin/Unpin menu line, shared by the drawer, the desktop, folders and the panel itself. */
    internal fun quickPinEntry(id: String): MenuItem =
        MenuItem(if (id in quickLaunch) "Unpin from Quick Launch" else "Pin to Quick Launch") {
            toggleQuickPin(id)
            closeMenus()
        }

    /** Long-press menu for a program pinned to the panel's Quick Launch grid. */
    fun quickMenu(app: AppEntry): List<MenuEntry> {
        val i = quickLaunch.indexOf(app.id)
        return listOf(
            MenuItem("Open", bold = true) { launch(app) },
            MenuSeparator,
            quickPinEntry(app.id),
            MenuItem("Move Up", enabled = i > 0) { moveQuick(app.id, true) },
            MenuItem("Move Down", enabled = i in 0 until quickLaunch.lastIndex) { moveQuick(app.id, false) },
        )
    }

    /** The last programs opened, newest first, for the Recent Programs module. */
    var recentPrograms by mutableStateOf<List<String>>(emptyList())
        private set

    private fun noteRecent(id: String) {
        val next = (listOf(id) + recentPrograms.filter { it != id }).take(ActiveDesktopConfig.MAX_RECENT)
        if (next == recentPrograms) return
        recentPrograms = next
        prefs.edit().putString(KEY_ACTIVE_RECENT, ActiveDesktopConfig.idsToJson(next)).apply()
    }

    /** Recent Programs: forget everything (the module's Clear button). */
    fun clearRecent() {
        recentPrograms = emptyList()
        prefs.edit().putString(KEY_ACTIVE_RECENT, ActiveDesktopConfig.idsToJson(recentPrograms)).apply()
    }

    /** Notepad: one persistent note, saved shortly after each keystroke. */
    var notepadText by mutableStateOf("")
        private set
    private val noteSaver = NoteSaver(
        later = { ms, run -> viewModelScope.launch { delay(ms); run() }.let { job -> { job.cancel() } } },
        // apply(): written in this order, off the main thread, and Android finishes it before stopping us.
        write = { prefs.edit().putString(KEY_ACTIVE_NOTES, it).apply() },
    )

    fun setNotepad(text: String) {
        // Cut here, not when saving, so what is on the screen is what is kept.
        notepadText = text.take(ActiveDesktopConfig.MAX_NOTES)
        noteSaver.edit(notepadText)
    }

    /** The launcher is leaving the screen: don't wait with what was just typed. */
    fun saveNotepad() = noteSaver.flush()

    /** Loads the Active Desktop bits the user had, after the panel state itself exists. */
    private fun restoreActiveDesktop() {
        activeModules = ActiveDesktopConfig.modulesFromJson(prefs.getString(KEY_ACTIVE_MODULES, null))
        quickLaunch = ActiveDesktopConfig.idsFromJson(prefs.getString(KEY_ACTIVE_QUICK, null))
        recentPrograms = ActiveDesktopConfig.idsFromJson(prefs.getString(KEY_ACTIVE_RECENT, null))
        notepadText = prefs.getString(KEY_ACTIVE_NOTES, "") ?: ""
        noteSaver.loaded(notepadText)
    }

    fun changeIconScale(scale: Float) {
        iconScale = scale
        prefs.edit().putFloat(KEY_ICON_SCALE, scale).apply()
    }

    /** Icon style for all programs; [appIconStyles] overrides it per program (app id -> style). */
    var iconStyle by mutableStateOf(IconStyle.Win95)
        private set
    val appIconStyles = mutableStateMapOf<String, IconStyle>()

    fun styleOf(app: AppEntry): IconStyle = appIconStyles[app.id] ?: iconStyle

    /** How a program's icon is drawn everywhere: desktop, menus, My Computer, Find. */
    fun appVisual(app: AppEntry): Visual = when (styleOf(app)) {
        IconStyle.Win95 -> app.win95Art?.let { Visual.Img(it.base) } ?: Visual.Img(app.pixelIcon)
        IconStyle.Pixel -> Visual.Img(app.pixelIcon)
        IconStyle.Original -> Visual.Img(app.originalIcon, smooth = true)
        // Its own pastel drawing, else the Windows 95 or the app's icon repainted.
        IconStyle.Pastel -> app.pastelArt?.let { Visual.Art(it) }
            ?: Visual.Img(
                app.win95Art?.let { PastelSkin.art(it) }
                    ?: if (pastelWindows) PastelSkin.window(app.originalIcon) else PastelSkin.image(app.pixelIcon),
            )
    }

    private fun appImage(app: AppEntry): ImageBitmap = when (val v = appVisual(app)) {
        is Visual.Art -> v.art.image
        is Visual.Img -> v.image
    }

    fun changeIconStyle(style: IconStyle) {
        iconStyle = style
        PastelSkin.on = style == IconStyle.Pastel
        prefs.edit().putString(KEY_ICON_STYLE, style.name).apply()
        bridge?.broadcastItems(bridgeItems())
    }

    /** null = follow the style for all programs. */
    fun changeAppIconStyle(app: AppEntry, style: IconStyle?) {
        if (style == null) appIconStyles.remove(app.id) else appIconStyles[app.id] = style
        val j = JSONObject()
        appIconStyles.forEach { (id, s) -> j.put(id, s.name) }
        prefs.edit().putString(KEY_APP_ICON_STYLES, j.toString()).apply()
        bridge?.broadcastItems(bridgeItems())
    }

    fun changeProgramsMenuStyle(style: ProgramsMenuStyle) {
        programsMenuStyle = style
        prefs.edit().putString(KEY_PROGRAMS_MENU, style.name).remove(KEY_NARROW_SUBMENUS).apply()
    }
    /** The name the user picked for this phone on the network (without ".local"); empty = none. Private to this phone. */
    var aliasName by mutableStateOf("")
        private set

    var bridgeToken by mutableStateOf("")
        private set
    @Volatile private var tokenRaw: String = ""
    private var bridge: Bridge? = null
    private var mdns: MdnsResponder? = null
    private var layoutJson: JSONObject? = null

    val focusedId: Int? get() = windows.lastOrNull { !it.minimized }?.id

    // --- app catalogue refresh coordination -----------------------------------------------
    // Loading the catalogue decodes every icon and can take a second or two, and the system can
    // ask several times in a row (an app updating fires removed+added+changed+available). One
    // decode at a time: a newer request cancels the load in flight, and only the newest result
    // is ever committed (see [refreshApps]).
    private var refreshJob: Job? = null
    private var refreshGen = 0
    private var refreshCount = 0
    /** Removals and outages reported by [packageCallback]; main thread only. */
    private val removalReports = RemovalReports()

    // Android keeps updates out of onPackageRemoved: an app being replaced is never reported here.
    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) {
            packageKey(packageName, user)?.let { removalReports.onRemoved(it) }
            refreshApps("package removed: $packageName")
        }

        override fun onPackageAdded(packageName: String, user: UserHandle) {
            packageKey(packageName, user)?.let { removalReports.onPresent(it) }
            refreshApps("package added: $packageName")
        }

        override fun onPackageChanged(packageName: String, user: UserHandle) {
            packageKey(packageName, user)?.let { removalReports.onPresent(it) }
            refreshApps("package changed: $packageName")
        }

        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            packageNames.forEach { pkg -> packageKey(pkg, user)?.let { removalReports.onPresent(it) } }
            refreshApps("packages available: ${packageNames.joinToString()}${if (replacing) " (update)" else ""}")
        }

        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {
            packageNames.forEach { pkg -> packageKey(pkg, user)?.let { removalReports.onUnavailable(it) } }
            refreshApps("packages unavailable: ${packageNames.joinToString()}${if (replacing) " (update)" else ""}")
        }
    }

    /** [AppIds.packageKey] for a callback's package, or null if its profile can't be identified. */
    private fun packageKey(pkg: String, user: UserHandle): String? {
        if (user == Process.myUserHandle()) return pkg
        val serial = try {
            ctx.getSystemService(UserManager::class.java).getSerialNumberForUser(user)
        } catch (_: Exception) {
            -1L
        }
        return if (serial < 0) null else AppIds.packageKey(pkg, serial)
    }

    private val bridgeHost = object : BridgeHost {
        override fun welcome(): JSONObject = JSONObject()
            .put("type", "welcome")
            .put("protocol", 1)
            .put("app", "win95-launcher")
            .put("version", "0.1")
            .put("device", JSONObject().put("name", Build.MODEL).put("sdk", Build.VERSION.SDK_INT))

        override fun layout(): JSONObject? = layoutJson
        override fun items(): List<BridgeItem> = bridgeItems()
        override fun config(): LauncherConfig = currentConfig()
        override fun applyRemote(config: LauncherConfig) = applyRemoteConfig(config)
        override fun launch(id: String) = openShortcut(id)
        override fun onClientCount(count: Int) {
            bridgeClients = count
            bridgeGuard.recovery.clientsChanged(count)
        }

        override fun onBriefcaseConnected(id: String, reports: Boolean) = copying.briefcaseConnected(id, reports)
        override fun onBriefcasePaused(paused: Boolean) {
            copying.paused = paused
        }
    }

    init {
        IconRes.resources = ctx.resources // app icon overrides decode bundled art while loading apps
        loadConfig()
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            SYSTEM_IDS.forEach { addShortcut(it) }
        } else if (!prefs.getBoolean(KEY_NETWORK_ADDED, false) && desktop.none { it.id == SYS_NETWORK }) {
            // Desktops made before Network Neighborhood existed get it once, under My Documents.
            val docs = desktop.firstOrNull { it.id == SYS_DOCS && it.col >= 0 }
            val cell = if (docs != null) nearestFree(docs.col, docs.row + 1, takenCells()) else firstFree(takenCells())
            desktop.add(DesktopSlot(SYS_NETWORK, cell?.first ?: -1, cell?.second ?: -1))
            persist()
        }
        prefs.edit().putBoolean(KEY_NETWORK_ADDED, true).apply()
        if (!prefs.getBoolean(KEY_BRIEFCASE_ADDED, false)) {
            // Desktops made before My Briefcase existed get it once, under My Documents.
            if (desktop.none { it.id == SYS_BRIEFCASE }) {
                val docs = desktop.firstOrNull { it.id == SYS_DOCS && it.col >= 0 }
                val cell = if (docs != null) nearestFree(docs.col, docs.row + 1, takenCells()) else firstFree(takenCells())
                desktop.add(DesktopSlot(SYS_BRIEFCASE, cell?.first ?: -1, cell?.second ?: -1))
                persist()
            }
            prefs.edit().putBoolean(KEY_BRIEFCASE_ADDED, true).apply()
        }
        if (!prefs.getBoolean(KEY_REMOTE_ADDED, false)) {
            // Desktops made before PC Remote existed get it once, under Network Neighborhood.
            if (desktop.none { it.id == SYS_REMOTE }) {
                val network = desktop.firstOrNull { it.id == SYS_NETWORK && it.col >= 0 }
                val cell = if (network != null) nearestFree(network.col, network.row + 1, takenCells()) else firstFree(takenCells())
                desktop.add(DesktopSlot(SYS_REMOTE, cell?.first ?: -1, cell?.second ?: -1))
                persist()
            }
            prefs.edit().putBoolean(KEY_REMOTE_ADDED, true).apply()
        }
        if (desktop.removeAll { it.id in RETIRED_IDS }) persist()
        // (Older versions kept it with the other settings: move it over once.)
        prefs.getString(KEY_BRIDGE_TOKEN, null)?.let { old ->
            if (secrets.getString(KEY_BRIDGE_TOKEN, null) == null) secrets.edit().putString(KEY_BRIDGE_TOKEN, old).commit()
            prefs.edit().remove(KEY_BRIDGE_TOKEN).apply()
        }
        tokenRaw = secrets.getString(KEY_BRIDGE_TOKEN, null) ?: Bridge.newToken().also {
            secrets.edit().putString(KEY_BRIDGE_TOKEN, it).apply()
        }
        bridgeToken = tokenRaw
        aliasName = prefs.getString(KEY_BRIDGE_ALIAS, null) ?: ""
        iconScale = prefs.getFloat(KEY_ICON_SCALE, 1f)
        programsBarSwipe = !prefs.getBoolean(KEY_PROGRAMS_BAR_ALWAYS, false)
        programsBarFull = prefs.getBoolean(KEY_PROGRAMS_BAR_FULL, false)
        programsBar = ProgramsBar.entries.firstOrNull { it.name == prefs.getString(KEY_PROGRAMS_BAR, null) } ?: ProgramsBar.Off
        programsMenuStyle = ProgramsMenuStyle.entries.firstOrNull { it.name == prefs.getString(KEY_PROGRAMS_MENU, null) }
            ?: if (prefs.getBoolean(KEY_NARROW_SUBMENUS, false)) ProgramsMenuStyle.Narrow else ProgramsMenuStyle.Wide
        iconStyle = IconStyle.entries.firstOrNull { it.name == prefs.getString(KEY_ICON_STYLE, null) } ?: IconStyle.Win95
        PastelSkin.on = iconStyle == IconStyle.Pastel
        try {
            val j = JSONObject(prefs.getString(KEY_APP_ICON_STYLES, null) ?: "{}")
            j.keys().forEach { id -> IconStyle.entries.firstOrNull { it.name == j.optString(id) }?.let { appIconStyles[id] = it } }
        } catch (_: Exception) {
        }
        Diag.d("ViewModel created (process up ${Diag.uptime()}, ${desktop.size} slots, ${folders.size} folders)")
        // The start-up sound, once after the phone itself has started.
        val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, 0)
        if (prefs.getInt(KEY_SOUND_BOOT, -1) != boot) {
            prefs.edit().putInt(KEY_SOUND_BOOT, boot).apply()
            sounds.play(SoundEvent.Startup)
        }
        restoreActiveDesktop()
        // The catalogue from the last run, so app shortcuts draw with their names at once instead
        // of only the system icons being visible while PackageManager is being read.
        restoreCachedCatalogue()
        refreshApps("startup")
        launcherApps.registerCallback(packageCallback)
        // After a crash while starting, leave the extras off this once so the launcher always opens.
        if (prefs.getBoolean(KEY_BRIDGE_ON, false) && !CrashLog.safeMode) resumeBridge()
        CrashLog.take(ctx)?.let { report ->
            message(
                "Win95 Launcher",
                "Win95 Launcher closed unexpectedly last time." +
                    (if (CrashLog.safeMode) " The PC connection and lock screen were left off; switch them back on in Start > Settings." else "") +
                    "\n\n" + report.lineSequence().take(4).joinToString("\n"),
                MsgIcon.Error,
            )
        }
    }

    override fun onCleared() {
        saveNotepad()
        sounds.stop()
        launcherApps.unregisterCallback(packageCallback)
        // Not disable(): the user's switch and the trusted network stay for the next start.
        bridgeGuard.release()
        bridge?.stop()
        bridge = null
        mdns?.stop()
        mdns = null
    }

    // ------------------------------------------------------------------ config (single source of truth)

    fun currentConfig(): LauncherConfig = LauncherConfig(theme, desktop.toList(), labels, iconB64, folders)

    private fun loadConfig() {
        val saved = prefs.getString(KEY_CONFIG, null)?.let { LauncherConfig.parse(it) }
        val cfg = saved ?: migrateLegacy()
        theme = cfg.theme
        labels = cfg.labels
        setIcons(cfg.icons)
        folders = cfg.folders
        desktop.clear()
        desktop.addAll(cfg.desktop)
    }

    private fun migrateLegacy(): LauncherConfig {
        val wallpaper = prefs.getInt(LEGACY_WALLPAPER, Theme().wallpaper)
        val slots = ArrayList<DesktopSlot>()
        prefs.getString(LEGACY_DESKTOP, null)?.lineSequence()?.forEach { line ->
            val p = line.split('\t')
            val c = p.getOrNull(1)?.toIntOrNull()
            val r = p.getOrNull(2)?.toIntOrNull()
            if (p.size == 3 && c != null && r != null) slots.add(DesktopSlot(p[0], c, r))
        }
        return LauncherConfig(theme = Theme(wallpaper = wallpaper), desktop = slots)
    }

    /** Save to disk and tell any connected PC. Call after every change to the config. */
    private fun persist() {
        settleAuto()
        val cfg = currentConfig()
        prefs.edit().putString(KEY_CONFIG, cfg.toJson().toString()).apply()
        bridge?.broadcastConfig(cfg)
    }

    /** A config pushed from the PC: apply, normalise to the grid, save, and echo the result back. */
    private fun applyRemoteConfig(cfg: LauncherConfig) {
        // A colour picked on the PC has to show, whichever style is on.
        if (cfg.theme.wallpaper != theme.wallpaper && iconStyle == IconStyle.Pastel) keepPastelWallpaper(cfg.theme.wallpaper)
        theme = cfg.theme
        labels = cfg.labels
        setIcons(cfg.icons)
        folders = cfg.folders
        val known = knownIds()
        if (known != null) folders = folders.map { f -> f.copy(items = f.items.filter { it in known }) }
        val slots = cfg.desktop.filter { known == null || it.id in known }
        desktop.clear()
        desktop.addAll(slots)
        fitToGrid(gridCols, gridRows)
        persist()
    }

    /** Ids that exist right now, or null if the app list hasn't loaded yet (then accept anything). */
    private fun knownIds(): Set<String>? {
        if (apps.isEmpty()) return null
        val out = HashSet<String>(SYSTEM_IDS)
        apps.forEach { out.add(it.id) }
        folders.forEach { out.add(it.id) }
        return out
    }

    fun updateTheme(change: (Theme) -> Theme) {
        theme = change(theme)
        persist()
    }

    fun setWallpaper(color: Color) {
        if (iconStyle == IconStyle.Pastel) keepPastelWallpaper(color.toArgb())
        else updateTheme { it.copy(wallpaper = color.toArgb()) }
    }

    private fun keepPastelWallpaper(argb: Int) {
        pastelWallpaper = argb
        prefs.edit().putInt(KEY_PASTEL_WALLPAPER, argb).apply()
    }

    private fun setIcons(map: Map<String, String>) {
        iconB64 = map
        val decoded = HashMap<String, ImageBitmap>()
        for ((id, b64) in map) decodeIcon(b64)?.let { decoded[id] = it }
        iconBitmaps = decoded
        iconCache.keys.retainAll(map.values.toSet())
    }

    private fun decodeIcon(b64: String): ImageBitmap? {
        iconCache[b64]?.let { return it }
        return try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth !in 1..1024 || bounds.outHeight !in 1..1024) return null
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val scaled = Bitmap.createScaledBitmap(bmp, ICON_PX, ICON_PX, true).asImageBitmap()
            iconCache[b64] = scaled
            scaled
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    // ------------------------------------------------------------------ apps

    /**
     * Rereads the installed apps. [reason] says who asked (startup, a package event, the desktop
     * menu) and is what makes the log show the actual trigger of any refresh. Loads are
     * coordinated: a newer request cancels the one in flight instead of stacking jobs, a failed
     * or empty load never replaces the catalogue, and only the newest result commits — together
     * these are what stop the "only the system icons are visible" refresh.
     */
    fun refreshApps(reason: String) {
        val hadPending = refreshJob?.isActive == true
        if (hadPending) Diag.d("refresh superseded while running: $reason")
        refreshJob?.cancel()
        val gen = ++refreshGen
        val previous = apps
        val placed = placedApps() + quickLaunch
        val removed = removalReports.removedNow()
        val unavailable = removalReports.unavailableNow()
        refreshJob = viewModelScope.launch {
            val t0 = SystemClock.elapsedRealtime()
            val load = try {
                withContext(Dispatchers.Default) { loadApps(previous, placed, removed, unavailable) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Diag.w("app load failed after ${SystemClock.elapsedRealtime() - t0}ms ($reason); keeping ${apps.size} entries", e)
                return@launch
            }
            val took = SystemClock.elapsedRealtime() - t0
            if (gen != refreshGen) {
                Diag.d("stale app load (gen $gen of $refreshGen) discarded after ${took}ms")
                return@launch
            }
            if (load.fresh.isEmpty() && apps.isNotEmpty()) {
                // A list that comes back empty is a PackageManager hiccup (locked user, profile
                // switch), not an empty phone: keep what we had instead of hiding every app icon.
                Diag.w("app load came back empty after ${took}ms ($reason); keeping ${apps.size} entries")
                return@launch
            }
            apps = load.apps
            // Only a full read of your own apps ends the first-refresh protection.
            if (load.mainComplete) refreshCount++
            load.fresh.forEach { removalReports.onPresent(AppIds.packageKey(it)) }
            saveCatalogueCache(load.apps)
            onAppsLoaded(load, firstRefresh = refreshCount <= 1, reason = reason)
            Diag.d("catalogue updated: ${load.apps.size} apps (${load.apps.size - load.fresh.size} carried over) in ${took}ms (refresh #$refreshCount, $reason)")
            bridge?.broadcastItems(bridgeItems())
        }
    }

    /**
     * Brings back the catalogue saved by the previous process, so the desktop shows apps with
     * their names immediately after a restart instead of showing only the system icons until the
     * real load finishes. Cached apps carry the bundled stand-in icon (and, where there is one,
     * their Windows 95 art) until [refreshApps] decodes the real ones.
     */
    private fun restoreCachedCatalogue() {
        val t0 = SystemClock.elapsedRealtime()
        val cached = AppCatalog.fromJson(prefs.getString(KEY_APP_CACHE, null))
        if (cached.isEmpty()) return
        val overrides = appIconOverrides(ctx)
        val pastel = appPastelOverrides(ctx)
        val um = ctx.getSystemService(UserManager::class.java)
        val placeholder = Art.programs.base
        val entries = cached.mapNotNull { c ->
            val comp = ComponentName.unflattenFromString(c.componentFlat) ?: return@mapNotNull null
            AppEntry(
                id = c.id,
                label = c.label,
                component = comp,
                pixelIcon = placeholder,
                originalIcon = placeholder,
                win95Art = overrides[comp.packageName],
                pastelArt = pastel[comp.packageName],
                user = userForSerial(um, c.userSerial),
                installed = c.installed,
            )
        }
        if (entries.isNotEmpty()) {
            apps = entries.sortedBy { it.label.lowercase() }
            Diag.d("catalogue restored from cache: ${entries.size} apps in ${SystemClock.elapsedRealtime() - t0}ms (icons pending)")
        }
    }

    private fun userForSerial(um: UserManager?, serial: Long): UserHandle? {
        if (um == null || serial <= 0L) return null
        return try {
            um.getUserForSerialNumber(serial)
        } catch (_: Exception) {
            null
        }
    }

    /** Saves the names and components of the loaded catalogue for the next process (AppCatalog). */
    private fun saveCatalogueCache(list: List<AppEntry>) {
        // The serial comes from the id: it is right even while the profile itself can't be reached.
        val cached = list.map { a ->
            CachedApp(a.id, a.label, a.component.flattenToString(), AppIds.serialOf(a.id), a.installed)
        }
        prefs.edit().putString(KEY_APP_CACHE, AppCatalog.toJson(cached)).apply()
    }

    private fun onAppsLoaded(load: AppLoad, firstRefresh: Boolean, reason: String) {
        if (apps.isEmpty()) return
        if (!prefs.getBoolean(KEY_SEEDED, false)) {
            // First run: Phone, Messages, browser, Camera along the bottom row, like a dock.
            val wanted = defaultPackages(ctx).mapNotNull { pkg -> apps.firstOrNull { it.pkg == pkg } }
            wanted.forEachIndexed { col, app ->
                if (desktop.none { it.id == app.id }) desktop.add(DesktopSlot(app.id, col, ROW_BOTTOM))
            }
            if (layoutKnown) fitToGrid(gridCols, gridRows)
            prefs.edit().putBoolean(KEY_SEEDED, true).apply()
        } else {
            // Drop shortcuts to apps that are really gone. A short catalogue is not proof of an
            // uninstall, so only a confirmed removal counts (AppPrune); every other shortcut keeps
            // its place on the grid and in its folder.
            val missing = placedApps().filter { it !in load.fresh }
            val prunable = AppPrune.prunable(missing, firstRefresh) { load.presence[it] ?: AppPresence.UNKNOWN }
            if (missing.isNotEmpty()) {
                Diag.d(
                    "catalogue is missing ${missing.size} shortcut(s) ($reason): " +
                        "${missing.size - prunable.size} kept, ${prunable.size} pruned"
                )
            }
            if (prunable.isNotEmpty()) {
                Diag.d("pruning shortcuts confirmed uninstalled: $prunable")
                desktop.removeAll { it.id in prunable }
                folders = folders.map { f -> f.copy(items = f.items.filter { it !in prunable }) }
                persist()
            }
        }
    }

    /** Ids of the apps on the desktop and in its folders. */
    private fun placedApps(): Set<String> =
        (desktop.map { it.id } + folders.flatMap { it.items }).filterTo(LinkedHashSet()) { it.startsWith("app:") }

    /** Asks about one package in one profile ([user] null: your own). Not for the main thread. */
    private fun probePackage(pkg: String, user: UserHandle?): PackageProbe = try {
        // With this flag hidden apps, and apps on unplugged storage, are found as well.
        val flags = PackageManager.MATCH_UNINSTALLED_PACKAGES
        val info = if (user == null) ctx.packageManager.getApplicationInfo(pkg, flags)
        else launcherApps.getApplicationInfo(pkg, flags, user)
        when {
            info.flags and ApplicationInfo.FLAG_INSTALLED != 0 -> PackageProbe.INSTALLED
            Build.VERSION.SDK_INT >= 35 && info.isArchived -> PackageProbe.FAILED
            else -> PackageProbe.NOT_INSTALLED
        }
    } catch (_: PackageManager.NameNotFoundException) {
        PackageProbe.NOT_INSTALLED
    } catch (e: Exception) {
        Diag.w("couldn't ask about $pkg; its shortcut stays", e)
        PackageProbe.FAILED
    }

    /**
     * One read of the installed apps. [apps] is the catalogue to show: the [fresh] ids plus the
     * entries carried over from before. [presence] covers every known id that is not in [fresh].
     */
    private class AppLoad(
        val apps: List<AppEntry>,
        val fresh: Set<String>,
        val mainComplete: Boolean,
        val presence: Map<String, AppPresence>,
    )

    /** Reads every profile, then works out what became of the known apps that weren't listed. */
    private fun loadApps(
        previous: List<AppEntry>,
        placed: Set<String>,
        removed: Set<String>,
        unavailable: Set<String>,
    ): AppLoad {
        val um = ctx.getSystemService(UserManager::class.java)
        val reads = HashMap<Long, ProfileRead>()
        val fresh = readProfiles(reads)
        val freshIds = fresh.mapTo(HashSet()) { it.id }
        val known = (previous.map { it.id } + placed).distinct().filter { it.startsWith("app:") }
        // A profile that wasn't listed is either out of reach for now or deleted from the phone.
        val profileOf = { serial: Long ->
            reads.getOrPut(serial) {
                try {
                    if (um.getUserForSerialNumber(serial) == null) ProfileRead.NO_PROFILE else ProfileRead.UNCERTAIN
                } catch (_: Exception) {
                    ProfileRead.UNCERTAIN
                }
            }
        }
        val presence = known.filter { it !in freshIds }.associateWith { id ->
            val serial = AppIds.serialOf(id)
            AppPrune.presence(id, profileOf(serial), removed, unavailable) {
                val user = userForSerial(um, serial)
                if (serial >= 0 && user == null) PackageProbe.FAILED else probePackage(AppIds.packageOf(id), user)
            }
        }
        val byId = previous.associateBy { it.id }
        val overrides = appIconOverrides(ctx)
        val carried = AppPrune.carriedOver(known, freshIds, placed, profileOf) { presence[it] ?: AppPresence.UNKNOWN }
            .mapNotNull { id ->
                val user = userForSerial(um, AppIds.serialOf(id))
                byId[id]?.let { it.copy(user = it.user ?: user) } ?: standInEntry(id, user, overrides)
            }
        return AppLoad(
            apps = (fresh + carried).sortedBy { it.label.lowercase() },
            fresh = freshIds,
            mainComplete = reads[-1L] == ProfileRead.COMPLETE,
            presence = presence,
        )
    }

    /** For a shortcut whose app was never listed: something to see, and to delete by hand. */
    private fun standInEntry(id: String, user: UserHandle?, overrides: Map<String, PixelArt>): AppEntry? {
        val comp = ComponentName.unflattenFromString(id.removePrefix("app:").substringBefore('@')) ?: return null
        val icon = Art.programs.base
        return AppEntry(id, comp.packageName, comp, icon, icon, overrides[comp.packageName], user, pastelArt = appPastelOverrides(ctx)[comp.packageName])
    }

    /**
     * Your apps plus those of a work profile, if the phone has one. Work apps get "(Work)" after their
     * name and the briefcase badge on their own icon, and ids of their own so both copies of an app
     * can sit on the desktop. (Samsung's Secure Folder keeps its apps to itself: they can't be listed.)
     * [reads] gets how it went for each profile, by serial (-1: your own).
     */
    private fun readProfiles(reads: MutableMap<Long, ProfileRead>): List<AppEntry> {
        val fallbackIcon = ctx.packageManager.defaultActivityIcon
        val overrides = appIconOverrides(ctx)
        val pastel = appPastelOverrides(ctx)
        val me = Process.myUserHandle()
        val profiles = try {
            launcherApps.profiles
        } catch (e: SecurityException) {
            listOf(me)
        }
        val userManager = ctx.getSystemService(android.os.UserManager::class.java)
        return profiles.flatMap { user ->
            val own = user == me
            val serial = if (own) -1L else userManager.getSerialNumberForUser(user)
            val list = try {
                launcherApps.getActivityList(null, user)
            } catch (e: Exception) {
                Diag.w("getActivityList failed for ${if (own) "main profile" else "a work profile"}; keeping its known apps", e)
                emptyList()
            }
            // No profile is really empty (yours has this launcher), so an empty list proves nothing.
            reads[serial] = if (list.isNotEmpty() && (own || isRunning(userManager, user))) ProfileRead.COMPLETE
            else ProfileRead.UNCERTAIN
            list.filter { !own || it.componentName.packageName != ctx.packageName }.map { info ->
                val plain = info.getIcon(0) ?: fallbackIcon
                val drawable = if (own) plain else ctx.packageManager.getUserBadgedIcon(plain, user)
                val label = info.label?.toString() ?: info.componentName.shortClassName
                AppEntry(
                    id = "app:" + info.componentName.flattenToString() +
                        (if (own) "" else "@$serial"),
                    label = if (own) label else "$label (Work)",
                    component = info.componentName,
                    pixelIcon = drawable.toPixelBitmap(ICON_PX),
                    originalIcon = drawable.toPixelBitmap(ORIGINAL_ICON_PX),
                    // Work apps keep their own (badged) icon, so they can be told apart.
                    win95Art = if (own) overrides[info.componentName.packageName] else null,
                    pastelArt = if (own) pastel[info.componentName.packageName] else null,
                    user = if (own) null else user,
                    // (For a work app Android may answer with the date of your own copy.)
                    installed = if (own) info.firstInstallTime.coerceAtLeast(0) else 0,
                )
            }
        }
    }

    /** False for a work profile that is paused or locked, or that won't say. */
    private fun isRunning(um: UserManager, user: UserHandle): Boolean = try {
        !um.isQuietModeEnabled(user) && um.isUserUnlocked(user)
    } catch (_: Exception) {
        false
    }

    private fun baseArt(id: String): PixelArt = when (id) {
        SYS_COMPUTER -> Art.computer
        SYS_DOCS -> Art.folder
        SYS_BRIEFCASE -> ResArt(R.drawable.w95_folder_briefcase)
        SYS_NETWORK -> Art.network
        SYS_REMOTE -> Art.remotePc
        else -> if (files.binItems.isEmpty()) Art.bin else Art.binFull
    }

    private fun baseLabel(id: String): String? = when (id) {
        SYS_COMPUTER -> "My Computer"
        SYS_DOCS -> "My Documents"
        SYS_BRIEFCASE -> "My Briefcase"
        SYS_BIN -> "Recycle Bin"
        SYS_NETWORK -> "Network Neighborhood"
        SYS_REMOTE -> "PC Remote"
        else -> if (isFolderId(id)) folderOf(id)?.name else apps.firstOrNull { it.id == id }?.label
    }

    /** What the desktop shows under an icon: the PC-set name if there is one. */
    fun labelOf(id: String): String? = baseLabel(id)?.let { labels[id] ?: it }

    fun visualOf(id: String): Visual? {
        iconBitmaps[id]?.let { return Visual.Img(if (PastelSkin.on) PastelSkin.image(it) else it) }
        return when (id) {
            in SYSTEM_IDS -> Visual.Art(baseArt(id))
            else -> if (isFolderId(id)) folderOf(id)?.let { Visual.Art(folderArt(it.icon)) } else apps.firstOrNull { it.id == id }?.let { appVisual(it) }
        }
    }

    private fun bridgeItems(): List<BridgeItem> {
        val sys = SYSTEM_IDS.map { id -> BridgeItem(id, baseLabel(id) ?: id, baseArt(id).image.asAndroidBitmap(), "sys") }
        val installed = apps.map { BridgeItem(it.id, it.label, appImage(it).asAndroidBitmap(), "app") }
        val dirs = folders.map { BridgeItem(it.id, it.name, folderArt(it.icon).image.asAndroidBitmap(), "folder") }
        return sys + dirs + installed
    }

    // ------------------------------------------------------------------ desktop grid

    // The placement rules themselves are in DesktopGrid (pure, unit-tested).
    private fun cellKey(col: Int, row: Int): Long = DesktopGrid.cellKey(col, row)

    private fun firstFree(taken: Set<Long>): Pair<Int, Int>? = DesktopGrid.firstFree(gridCols, gridRows, taken)

    private fun covered(page: Int): Set<Long> = pages.covered(page, gridCols, gridRows)

    private fun nearestFree(col: Int, row: Int, taken: Set<Long>): Pair<Int, Int> =
        DesktopGrid.nearestFree(col, row, gridCols, gridRows, taken)

    private fun takenCells(page: Int = 0): Set<Long> {
        val out = HashSet<Long>(covered(page))
        for (s in desktop) if (s.col >= 0 && s.page == page) out.add(cellKey(s.col, s.row))
        return out
    }

    /** A new icon near [near] on the page being looked at, else on the first page with room. */
    private fun newSlot(id: String, near: Pair<Int, Int>? = null): DesktopSlot {
        for (page in listOf(pages.current) + (0 until pages.count)) {
            val taken = takenCells(page)
            val cell = if (near != null && page == pages.current) nearestFree(near.first, near.second, taken) else firstFree(taken)
            if (cell != null && cellKey(cell.first, cell.second) !in taken) return DesktopSlot(id, cell.first, cell.second, page)
        }
        return DesktopSlot(id, -1, -1)
    }

    /** Called by the desktop whenever its size (and so its grid) changes. */
    /** fromScreen: called by the desktop with its real grid size (otherwise it may be a guess). */
    fun fitToGrid(cols: Int, rows: Int, fromScreen: Boolean = false) {
        gridCols = cols
        gridRows = rows
        if (fromScreen) layoutKnown = true
        // First-run "bottom row" shortcuts wait for the real grid, then go to its last row.
        if (!layoutKnown && desktop.any { it.row == ROW_BOTTOM }) return
        if (fromScreen) {
            // The grid changed size (icon size, screen size): carry the arrangement over instead of
            // re-flowing it. Each grid size keeps its own arrangement, so switching back restores it.
            val key = "${cols}x$rows"
            // The grid size the current arrangement belongs to. It must be recorded from the very first
            // layout: without it, the first rotation can't tell it left portrait and squashes the icons.
            val stored = prefs.getString(KEY_LAST_GRID, null)
            val prev = stored ?: key
            if (prev != key && desktop.none { it.row == ROW_BOTTOM }) carryLayout(prev, cols, rows)
            if (stored != key) prefs.edit().putString(KEY_LAST_GRID, key).apply()
        }
        var pinned = false
        for (i in desktop.indices) {
            val s = desktop[i]
            if (s.row == ROW_BOTTOM) {
                desktop[i] = s.copy(row = rows - 1)
                pinned = true
            }
        }
        val taken = Array(MAX_PAGES) { HashSet<Long>(covered(it)) }
        val keep = HashMap<String, DesktopSlot>()
        for (s in desktop) {
            if (s.col in 0 until cols && s.row in 0 until rows && taken[s.page].add(cellKey(s.col, s.row))) keep[s.id] = s
        }
        var changed = false
        val result = desktop.toList().map { s ->
            keep[s.id] ?: run {
                // On its own page if there is room, else on another one there already is.
                val page = (listOf(s.page) + (0 until pages.count)).firstOrNull { firstFree(taken[it]) != null }
                val free = page?.let { firstFree(taken[it]) }
                if (page != null && free != null) {
                    taken[page].add(cellKey(free.first, free.second))
                    changed = true
                    DesktopSlot(s.id, free.first, free.second, page)
                } else {
                    if (s.col != -1 || s.row != -1) changed = true
                    s.copy(col = -1, row = -1)
                }
            }
        }
        if (changed) {
            desktop.clear()
            desktop.addAll(result)
            val hidden = result.count { it.col < 0 }
            Diag.d("fitToGrid(${cols}x$rows, fromScreen=$fromScreen): reflowed ${result.count { keep[it.id] == null }} icon(s), $hidden without room")
        }
        if (settleAuto() || changed || pinned) persist()
    }

    /** With Auto Arrange on, closes the gaps. True if an icon moved. */
    private fun settleAuto(): Boolean {
        // (Before the desktop has been measured the grid is only a guess.)
        if (!autoArrange || !layoutKnown || desktop.any { it.row == ROW_BOTTOM }) return false
        return place(compacted())
    }

    private fun compacted() = DesktopGrid.perPage(desktop.toList()) { page, on -> DesktopGrid.compact(on, gridCols, gridRows, covered(page)) }

    /** Widgets moved or grew: icons under them find another place. */
    fun makeWayForWidgets() {
        fitToGrid(gridCols, gridRows)
        persist()
    }

    /** Page [removed] (empty) is gone: icons behind it come one page forward. */
    fun closeUpPages(removed: Int) {
        for (i in desktop.indices) if (desktop[i].page > removed) desktop[i] = desktop[i].copy(page = desktop[i].page - 1)
        persist()
    }

    /** Sends an icon to another page, into its first free cell. */
    fun moveToPage(id: String, page: Int) {
        val i = desktop.indexOfFirst { it.id == id }
        if (i < 0 || desktop[i].page == page) return
        val cell = firstFree(takenCells(page)) ?: return message("Desktop", "There is no room on page ${page + 1}.")
        desktop[i] = DesktopSlot(id, cell.first, cell.second, page)
        pages.current = page
        persist()
    }

    /** Puts the icons at [slots]; false if they all are there already. */
    private fun place(slots: List<DesktopSlot>): Boolean {
        if (slots.toSet() == desktop.toSet()) return false
        desktop.clear()
        desktop.addAll(slots)
        return true
    }

    private fun loadGridLayouts() = parseGridLayouts(prefs.getString(KEY_GRID_LAYOUTS, null))

    private fun parseGridLayouts(text: String?): MutableMap<String, Map<String, Pair<Int, Int>>> {
        val out = HashMap<String, Map<String, Pair<Int, Int>>>()
        try {
            val j = JSONObject(text ?: "{}")
            for (grid in j.keys()) {
                val g = j.getJSONObject(grid)
                out[grid] = g.keys().asSequence().associateWith { id ->
                    val a = g.getJSONArray(id)
                    a.getInt(0) to a.getInt(1)
                }
            }
        } catch (_: Exception) {
        }
        return out
    }

    /**
     * Moves the icons from the [prevKey] grid ("4x6") onto a cols x rows one: icons get the place they
     * had last time this grid size was used; others are mapped across proportionally, with icons in
     * the lower half kept the same distance from the bottom (so a bottom "dock" row stays at the bottom).
     */
    private fun carryLayout(prevKey: String, cols: Int, rows: Int) {
        val (pc, pr) = prevKey.split("x").mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 } ?: return
        val layouts = loadGridLayouts()
        layouts[prevKey] = desktop.filter { it.col >= 0 }.associate { it.id to (it.col to it.row) }
        val moved = DesktopGrid.carry(desktop.toList(), pc, pr, cols, rows, layouts["${cols}x$rows"] ?: emptyMap()) { pages.covered(it, cols, rows) }
        for (i in desktop.indices) desktop[i] = moved[i]
        prefs.edit().putString(KEY_GRID_LAYOUTS, LayoutBackup.layoutsToJson(layouts).toString()).apply()
        persist()
    }

    /** Tell connected PCs how the desktop is laid out, so their preview matches. */
    fun reportLayout(widthDp: Float, heightDp: Float, topDp: Float, navDp: Float, padXDp: Float, cellWDp: Float, cellHDp: Float, cols: Int, rows: Int) {
        val j = JSONObject()
            .put("type", "layout")
            .put("desktopW", widthDp.toDouble())
            .put("desktopH", heightDp.toDouble())
            .put("top", topDp.toDouble())
            .put("nav", navDp.toDouble())
            .put("padX", padXDp.toDouble())
            .put("cellW", cellWDp.toDouble())
            .put("cellH", cellHDp.toDouble())
            .put("taskbar", TASKBAR_DP)
            .put("cols", cols)
            .put("rows", rows)
            // A docked Programs bar sits beside the desktop: the editor draws it so the preview lines up.
            .put("barSide", if (programsBarDocked) programsBar.name.lowercase() else "")
            .put("barW", if (programsBarDocked) PROGRAMS_BAR_DP.toDouble() else 0.0)
        if (j.toString() != layoutJson?.toString()) {
            layoutJson = j
            bridge?.broadcastLayout(j)
        }
    }

    fun addShortcut(id: String) {
        if (desktop.any { it.id == id }) return
        desktop.add(newSlot(id))
        persist()
    }

    fun removeShortcut(id: String) {
        desktop.removeAll { it.id == id }
        persist()
    }

    /**
     * Drop a dragged icon on a cell. On an empty cell it moves there; on another icon the two trade
     * places. An app dropped on a folder goes into it; an app or folder dropped on the Recycle Bin is
     * deleted (the program stays installed).
     */
    fun dropIcon(id: String, col: Int, row: Int) {
        val from = desktop.firstOrNull { it.id == id } ?: return
        val occupant = desktop.firstOrNull { it.id != id && it.page == from.page && it.col == col && it.row == row }
        if (occupant?.id == SYS_BIN && (id.startsWith("app:") || isFolderId(id))) {
            if (isFolderId(id)) openWindow(WinKind.FolderDelete(id)) else removeShortcut(id)
            return
        }
        if (occupant != null && isFolderId(occupant.id) && id.startsWith("app:")) {
            addToFolder(occupant.id, listOf(id))
            return
        }
        val moved = DesktopGrid.drop(desktop.toList(), id, col, row, gridCols, gridRows, covered(from.page))
        desktop.clear()
        desktop.addAll(moved)
        persist()
    }

    /**
     * Moves an icon one cell, trading places like [dropIcon] but never into a folder or the Recycle Bin:
     * those have menu commands. Returns its new cell, or null at the edge.
     */
    fun moveIcon(id: String, dCol: Int, dRow: Int): Pair<Int, Int>? {
        val slot = desktop.firstOrNull { it.id == id } ?: return null
        val from = slot.col to slot.row
        val moved = DesktopGrid.step(desktop.toList(), id, dCol, dRow, gridCols, gridRows, covered(slot.page)) ?: return null
        desktop.clear()
        desktop.addAll(moved)
        persist()
        // Auto Arrange can have sent it straight back.
        return desktop.first { it.id == id }.let { it.col to it.row }.takeIf { it != from }
    }

    // ------------------------------------------------------------------ folders

    fun folderOf(id: String): DesktopFolder? = folders.firstOrNull { it.id == id }

    /** The programs in a folder that are installed right now, in the folder's order. */
    fun folderApps(id: String): List<AppEntry> {
        val f = folderOf(id) ?: return emptyList()
        val byId = apps.associateBy { it.id }
        return f.items.mapNotNull { byId[it] }
    }

    private fun changeFolder(id: String, change: (DesktopFolder) -> DesktopFolder) {
        folders = folders.map { if (it.id == id) change(it) else it }
        persist()
    }

    /** Desktop > New Folder: a "New Folder" near (col, row), then its Rename box. */
    fun createFolder(col: Int?, row: Int?) {
        val id = FOLDER_PREFIX + java.util.UUID.randomUUID().toString().take(8)
        val name = newFolderName(folders.map { it.name })
        folders = folders + DesktopFolder(id, name)
        desktop.add(newSlot(id, if (col != null && row != null) col to row else null))
        persist()
        openWindow(WinKind.FolderRename(id))
    }

    fun renameFolder(id: String, name: String): String? {
        val clean = name.trim()
        if (clean.isEmpty()) return "You must type a name."
        if (clean.length > 60) return "The name is too long."
        labels = labels - id // the folder's own name is what shows
        changeFolder(id) { it.copy(name = clean) }
        bridge?.broadcastItems(bridgeItems())
        return null
    }

    fun setFolderIcon(id: String, key: String) {
        if (iconB64.containsKey(id)) setIcons(iconB64 - id) // a picture from the PC would hide the choice
        changeFolder(id) { it.copy(icon = key) }
        bridge?.broadcastItems(bridgeItems())
    }

    /** Puts apps into a folder, taking them off the desktop and out of any other folder. */
    fun addToFolder(folderId: String, appIds: List<String>) {
        val add = appIds.filter { !isFolderId(it) }
        if (add.isEmpty() || folderOf(folderId) == null) return
        folders = folders.map { f ->
            if (f.id == folderId) f.copy(items = f.items + add.filter { it !in f.items })
            else f.copy(items = f.items - add.toSet())
        }
        desktop.removeAll { it.id in add }
        persist()
    }

    /** Takes an app out of a folder; with [toDesktop] it gets a desktop shortcut instead. */
    fun removeFromFolder(folderId: String, appId: String, toDesktop: Boolean) {
        folders = folders.map { f -> if (f.id == folderId) f.copy(items = f.items - appId) else f }
        if (toDesktop && desktop.none { it.id == appId }) desktop.add(newSlot(appId))
        persist()
    }

    /** Deletes a folder and the shortcuts in it. The programs themselves stay installed. */
    fun deleteFolder(id: String) {
        folders = folders.filter { it.id != id }
        desktop.removeAll { it.id == id }
        labels = labels - id
        if (iconB64.containsKey(id)) setIcons(iconB64 - id)
        windows.removeAll { w ->
            when (val k = w.kind) {
                is WinKind.Folder -> k.id == id
                is WinKind.FolderRename -> k.id == id
                is WinKind.FolderIcon -> k.id == id
                is WinKind.FolderAdd -> k.id == id
                else -> false
            }
        }
        persist()
        bridge?.broadcastItems(bridgeItems())
    }

    /** What a window is called: a folder's window carries the folder's name. */
    fun titleOf(kind: WinKind): String = when (kind) {
        is WinKind.Folder -> labelOf(kind.id) ?: kind.title
        is WinKind.Copying -> copying[kind.id]?.title ?: kind.title
        WinKind.FindFiles -> find.titleOfWindow()
        else -> kind.title
    }

    // ------------------------------------------------------------------ Arrange Icons

    private fun sortInfo(id: String): DesktopGrid.Info {
        val app = apps.firstOrNull { it.id == id }
        return DesktopGrid.Info(
            label = labelOf(id) ?: id,
            system = SYSTEM_IDS.indexOf(id),
            folder = isFolderId(id),
            work = AppIds.serialOf(id) >= 0,
            installed = app?.installed ?: 0,
        )
    }

    fun arrangeIcons(order: DesktopGrid.Order) =
        rearrange { DesktopGrid.perPage(desktop.toList()) { page, on -> DesktopGrid.arrange(on, order, gridCols, gridRows, covered(page), ::sortInfo) } }

    fun toggleAutoArrange() {
        if (autoArrange) {
            autoArrange = false // everything stays where it is
            prefs.edit().putBoolean(KEY_AUTO_ARRANGE, false).apply()
        } else {
            rearrange {
                autoArrange = true
                prefs.edit().putBoolean(KEY_AUTO_ARRANGE, true).apply()
                compacted()
            }
        }
    }

    fun lineUp() {
        val out = DesktopGrid.perPage(desktop.toList()) { page, on -> DesktopGrid.lineUp(on, gridCols, gridRows, covered(page)) }
        if (out == desktop.toList()) {
            message("Line Up Icons", "The icons are lined up already.\n\nTo close the gaps between them, hold the desktop and choose Arrange Icons, Auto Arrange.")
        } else rearrange { out }
    }

    /** Moves the icons, keeping how they were for Undo Arrange. */
    private fun rearrange(to: () -> List<DesktopSlot>) {
        val before = arrangement()
        val was = desktop.toList()
        val auto = autoArrange
        place(to())
        if (was.toSet() == desktop.toSet() && auto == autoArrange) return
        // Trying one order after another: Undo goes back to the desktop before the first of them.
        val last = undoArrangement()
        val after = positions()
        val undo = if (last != null && last.optJSONObject("after")?.toString() == LayoutBackup.layoutsToJson(mapOf("" to was.positions())).toString()) last else before
        prefs.edit().putString(KEY_ARRANGE_UNDO, undo.put("after", after).toString()).apply()
        canUndoArrange = true
        persist()
    }

    private fun List<DesktopSlot>.positions() = filter { it.col >= 0 }.sortedBy { it.id }.associate { it.id to (it.col to it.row) }
    private fun positions(): JSONObject = LayoutBackup.layoutsToJson(mapOf("" to desktop.toList().positions()))

    private fun undoArrangement(): JSONObject? = try {
        prefs.getString(KEY_ARRANGE_UNDO, null)?.let { JSONObject(it) }
    } catch (_: org.json.JSONException) {
        null
    }

    /** Where the icons are now, on this grid and on the others. */
    private fun arrangement(): JSONObject = JSONObject()
        .put("auto", autoArrange)
        .put("grids", LayoutBackup.layoutsToJson(loadGridLayouts() + ("${gridCols}x$gridRows" to desktop.toList().positions())))

    /** Undo Arrange: icons go back to their places; ones added since stay. Undoing again returns. */
    fun undoArrange() {
        val undo = undoArrangement() ?: return
        val now = arrangement()
        val grids = parseGridLayouts(undo.optJSONObject("grids")?.toString())
        autoArrange = undo.optBoolean("auto")
        place(DesktopGrid.carry(desktop.toList(), gridCols, gridRows, gridCols, gridRows, grids["${gridCols}x$gridRows"] ?: emptyMap()) { covered(it) })
        prefs.edit()
            .putBoolean(KEY_AUTO_ARRANGE, autoArrange)
            .putString(KEY_GRID_LAYOUTS, LayoutBackup.layoutsToJson(loadGridLayouts() + grids).toString())
            .putString(KEY_ARRANGE_UNDO, now.toString())
            .apply()
        fitToGrid(gridCols, gridRows)
        persist()
    }

    private fun arrangeMenu(): List<MenuEntry> = listOf(
        MenuItem("By Name") { arrangeIcons(DesktopGrid.Order.Name) },
        MenuItem("By Type") { arrangeIcons(DesktopGrid.Order.Type) },
        MenuItem("By Date", enabled = apps.any { it.installed > 0 }) { arrangeIcons(DesktopGrid.Order.Date) },
        MenuSeparator,
        MenuItem("Auto Arrange", checked = autoArrange) { toggleAutoArrange() },
        MenuItem("Line Up Icons", enabled = !autoArrange) { lineUp() },
        MenuSeparator,
        MenuItem("Undo Arrange", enabled = canUndoArrange) { undoArrange() },
    )

    // ------------------------------------------------------------------ layout backup

    /** The desktop as it is now, for a backup file or for going back to. */
    internal fun layoutNow(): LayoutBackup {
        val (cols, rows) = LayoutBackup.parseGrid(prefs.getString(KEY_LAST_GRID, null) ?: "") ?: (gridCols to gridRows)
        return LayoutBackup(
            created = java.time.LocalDate.now().toString(),
            cols = cols,
            rows = rows,
            desktop = desktop.toList(),
            layouts = loadGridLayouts(),
            folders = folders,
            labels = labels,
            icons = iconB64,
            iconStyle = iconStyle,
            iconStyles = appIconStyles.toMap(),
            iconScale = iconScale,
            autoArrange = autoArrange,
            quickLaunch = quickLaunch,
            names = apps.associate { it.id to it.label },
        ).tidy()
    }

    internal fun layoutBeforeRestore(): LayoutBackup? = try {
        prefs.getString(KEY_LAYOUT_UNDO, null)?.let { LayoutBackup.read(it) }
    } catch (_: LayoutBackup.Unusable) {
        null
    }

    /** For programs in [b] that this phone doesn't have (yet): icons to see, move and delete. */
    internal fun standIns(b: LayoutBackup): List<AppEntry> {
        val here = apps.mapTo(HashSet()) { it.id }
        return b.ids.filter { it.startsWith("app:") && it !in here }
            .mapNotNull { id -> standInEntry(id, null, emptyMap())?.let { it.copy(label = b.names[id] ?: it.label) } }
    }

    /**
     * Replaces the desktop's layout with [b]. Everything is worked out and saved in one go, with the
     * present layout beside it for Undo Restore, before anything on screen changes. False: nothing was.
     */
    internal fun applyLayout(b: LayoutBackup): Boolean {
        val keys = listOf(KEY_CONFIG, KEY_GRID_LAYOUTS, KEY_LAST_GRID, KEY_ACTIVE_QUICK, KEY_ICON_STYLE, KEY_APP_ICON_STYLES, KEY_LAYOUT_UNDO)
        val old = keys.associateWith { prefs.getString(it, null) }
        val oldScale = iconScale
        val oldAuto = autoArrange
        val ids = b.ids
        // The details of icons that aren't part of the layout stay.
        fun <T> merged(now: Map<String, T>, new: Map<String, T>) = now.filterKeys { it !in ids && !isFolderId(it) } + new
        val config: LauncherConfig
        val styles: Map<String, IconStyle>
        val missing: List<AppEntry>
        try {
            val before = LayoutBackup.write(layoutNow())
            missing = standIns(b)
            val here = b.onGrid(gridCols, gridRows)
            config = LauncherConfig(theme, here.desktop, merged(labels, b.labels), merged(iconB64, b.icons), b.folders)
            styles = merged(appIconStyles.toMap(), b.iconStyles)
            val saved = prefs.edit()
                .putString(KEY_CONFIG, config.toJson().toString())
                .putString(KEY_GRID_LAYOUTS, LayoutBackup.layoutsToJson(here.layouts).toString())
                .putString(KEY_LAST_GRID, here.grid)
                .putString(KEY_ACTIVE_QUICK, ActiveDesktopConfig.idsToJson(b.quickLaunch))
                .putString(KEY_ICON_STYLE, b.iconStyle.name)
                .putString(KEY_APP_ICON_STYLES, JSONObject().also { j -> styles.forEach { (id, s) -> j.put(id, s.name) } }.toString())
                .putString(KEY_LAYOUT_UNDO, before)
                .putFloat(KEY_ICON_SCALE, b.iconScale)
                .putBoolean(KEY_AUTO_ARRANGE, b.autoArrange)
                .commit()
            if (!saved) throw java.io.IOException("not saved")
        } catch (e: Exception) {
            Diag.w("layout not applied", e)
            // A failed commit still changes what later reads see.
            val back = prefs.edit().putFloat(KEY_ICON_SCALE, oldScale).putBoolean(KEY_AUTO_ARRANGE, oldAuto)
            old.forEach { (k, v) -> back.putString(k, v) }
            back.apply()
            return false
        }
        // An uninstall seen earlier must not take the restored icons away again (AppPrune).
        missing.forEach { removalReports.onPresent(AppIds.packageKey(it.id)) }
        apps = (apps + missing).sortedBy { it.label.lowercase() }
        labels = config.labels
        setIcons(config.icons)
        folders = config.folders
        autoArrange = b.autoArrange
        iconScale = b.iconScale
        iconStyle = b.iconStyle
        PastelSkin.on = iconStyle == IconStyle.Pastel
        appIconStyles.clear()
        appIconStyles.putAll(styles)
        quickLaunch = b.quickLaunch
        canUndoRestore = true
        selectedId = null
        desktop.clear()
        desktop.addAll(config.desktop)
        if (pages.widgets.isNotEmpty()) makeWayForWidgets()
        windows.removeAll { w ->
            val id = when (val k = w.kind) {
                is WinKind.Folder -> k.id
                is WinKind.FolderRename -> k.id
                is WinKind.FolderIcon -> k.id
                is WinKind.FolderAdd -> k.id
                is WinKind.FolderDelete -> k.id
                else -> null
            }
            id != null && folderOf(id) == null
        }
        fitToGrid(gridCols, gridRows) // icons without a place, if there is room here
        persist()
        bridge?.broadcastItems(bridgeItems())
        refreshApps("layout restored")
        return true
    }

    // ------------------------------------------------------------------ PC bridge

    fun toggleBridge(on: Boolean) {
        bridgeError = null
        if (!on) return bridgeGuard.disable()
        if (!bridgeGuard.enableHere()) bridgeError = "Couldn't open a network port."
        // Again, for when it was on already.
        saveTrustedNetwork()
    }

    /** Null (nothing to go back to) when it was switched on without Wi-Fi. */
    private fun saveTrustedNetwork() =
        secrets.edit().putString(KEY_BRIDGE_HOME, bridgeGuard.recovery.home?.encode()).apply()

    /** Tries again after the launcher gave up on the PC. */
    fun retryBridge() = bridgeGuard.recovery.tryAgain()

    /** The launcher came to the front. */
    fun nudgeBridge() = bridgeGuard.recovery.nudge()

    /** At start: only ever opens again on the network it was switched on for. */
    private fun resumeBridge() {
        val home = LocalNetwork.decode(secrets.getString(KEY_BRIDGE_HOME, null))
        if (home == null) {
            prefs.edit().putBoolean(KEY_BRIDGE_ON, false).apply()
            bridgeError = "The PC connection is off: it doesn't know which Wi-Fi to trust. Turn it on again at home."
            return
        }
        bridgeGuard.resume(home)
    }

    private fun bridgeStateChanged(state: BridgeState) {
        Diag.d("PC connection: $state")
        bridgeState = state
        prefs.edit().putBoolean(KEY_BRIDGE_ON, state != BridgeState.OFF).apply()
        if (state == BridgeState.OFF) bridgeGuard.unwatch()
        // Trust moves along with a new connection once that has been proved.
        if (state == BridgeState.ON || state == BridgeState.OFF) saveTrustedNetwork()
    }

    /** The PC paired earlier, or null (the name is only saved once pairing has worked). */
    private fun savedPc(): LinkedPc? {
        val name = secrets.getString(KEY_PC_NAME, null) ?: return null
        val (host, port) = dev.win95.launcher.remote.PcLink.parseAddress(pcAddress) ?: return null
        return if (pcCode.isEmpty()) null else LinkedPc(name, host, port, pcCode)
    }

    /**
     * Links with the PC paired earlier, over the Wi-Fi the phone is on and nothing else. Its answer
     * is signed with the pairing code over a random number made for this question, so an old answer
     * is no use; the bridge's own code travels encrypted. The PC learns this phone's address again.
     */
    private fun askSavedPc(bridgePort: Int, done: (BridgeRecovery.Proof) -> Unit) {
        val pc = savedPc() ?: return done(BridgeRecovery.Proof.NO_ANSWER)
        val token = bridgeToken
        val network = bridgeGuard.localNetwork() ?: return done(BridgeRecovery.Proof.NO_ANSWER)
        val via = object : dev.win95.launcher.remote.PcLink.Via {
            override fun socket() = java.net.Socket().also { network.bindSocket(it) }
            override fun resolve(host: String): java.net.InetAddress = network.getByName(host)
        }
        viewModelScope.launch {
            val proof = withContext(Dispatchers.IO) {
                try {
                    val key = runCatching { dev.win95.launcher.remote.DeviceKey.publicKey }.getOrNull()
                    dev.win95.launcher.remote.PcLink.link(pc.host, pc.port, pc.code, bridgePort, token, key, Build.MODEL, via)
                    BridgeRecovery.Proof.CONFIRMED
                } catch (e: dev.win95.launcher.remote.PcLink.Refused) {
                    BridgeRecovery.Proof.REFUSED
                } catch (e: Exception) {
                    BridgeRecovery.Proof.NO_ANSWER
                }
            }
            done(proof)
        }
    }

    /** After reopening by itself: tells the paired PC where the phone is now, so it connects again. */
    private fun announceBridge() {
        val b = bridge ?: return
        val pc = savedPc() ?: return
        askSavedPc(b.port) { if (it == BridgeRecovery.Proof.CONFIRMED && bridge === b) linkedPc = pc }
    }

    private fun openBridge(): Boolean {
        if (bridge != null) return true
        val reopening = bridgeState != BridgeState.OFF
        val b = Bridge(bridgeHost, ctx.assets) { tokenRaw }
        b.files = dev.win95.launcher.bridge.FileTransfer(
            root = { if (files.hasFileAccess()) files.storageRoot else null },
            onChanged = { viewModelScope.launch { files.explorerDir?.let { files.browse(it) }; files.refreshRecycleBin() } },
            transfers = copying.log,
        )
        b.briefcase = dev.win95.launcher.bridge.BriefcaseWatcher(
            root = { if (files.hasFileAccess()) files.briefcaseDir else null },
            onChanged = { changed ->
                // Invalidate before nudging the PC, so its rescan re-hashes what changed.
                changed.forEach { b.files?.invalidateHash(files.storageRoot, it) }
                b.broadcastBriefcaseChanged()
            },
        )
        if (!b.start(Bridge.DEFAULT_PORT)) {
            b.stop()
            return false
        }
        bridge = b
        startAlias()
        bridgeEnabled = true
        bridgeError = null
        refreshBridgeAddress()
        if (reopening) announceBridge()
        return true
    }

    /** (Re)starts the briefcase watcher — e.g. after file access is granted mid-session. */
    fun restartBriefcaseWatcher() {
        bridge?.briefcase?.start()
    }

    /** Closes the server and everything on it. Pairing, code and the user's switch are untouched. */
    private fun closeBridge() {
        bridge?.stop()
        bridge = null
        stopAlias()
        bridgeEnabled = false
        bridgeClients = 0
        bridgeAddress = ""
        linkedPc = null
    }

    fun setAlias(raw: String) {
        aliasName = MdnsResponder.cleanName(raw) ?: ""
        prefs.edit().putString(KEY_BRIDGE_ALIAS, aliasName).apply()
        if (bridge != null) startAlias()
    }

    private fun startAlias() {
        stopAlias()
        if (aliasName.isEmpty()) return
        val host = "$aliasName.local"
        val m = MdnsResponder(ctx, host)
        if (m.start()) {
            mdns = m
            bridgeAlias = host
            MiniWebSocketServer.aliasHost = host
        }
    }

    private fun stopAlias() {
        mdns?.stop()
        mdns = null
        bridgeAlias = null
        MiniWebSocketServer.aliasHost = null
    }

    /** Re-reads the phone's Wi-Fi address (it changes when you switch networks). */
    fun refreshBridgeAddress() {
        val b = bridge
        val ip = Bridge.localAddresses().firstOrNull()
        bridgeAddress = when {
            b == null -> ""
            ip == null -> "(not on Wi-Fi)"
            else -> "$ip:${b.port}"
        }
    }

    /** New pairing code; anyone already connected is kicked off. */
    fun regenerateToken() {
        val t = Bridge.newToken()
        tokenRaw = t
        bridgeToken = t
        secrets.edit().putString(KEY_BRIDGE_TOKEN, t).apply()
        bridge?.kickAll()
    }

    // ------------------------------------------------------------------ the PC (Network Neighborhood)

    val pcAddress: String get() = secrets.getString(KEY_PC_ADDRESS, null) ?: ""
    val pcCode: String get() = secrets.getString(KEY_PC_CODE, null) ?: ""

    /** A paired PC that can be reached from away: kept when the phone leaves the Wi-Fi. */
    data class AwayPc(val name: String, val pcKey: String, val cloud: String)

    var awayPc by mutableStateOf<AwayPc?>(null)
        private set

    /** null while asking; otherwise whether [awayPc] is online. */
    var awayOnline by mutableStateOf<Boolean?>(null)
        private set
    var awayError by mutableStateOf<String?>(null)
        private set

    fun loadAwayPc() {
        val key = secrets.getString(KEY_PC_KEY, null).orEmpty()
        val cloud = secrets.getString(KEY_PC_CLOUD, null).orEmpty()
        awayPc = if (key.isEmpty() || cloud.isEmpty()) null else AwayPc(secrets.getString(KEY_PC_NAME, null) ?: "PC", key, cloud)
    }

    /** The PC has dropped this phone from its list: only pairing again on its Wi-Fi puts it back. */
    var pcForgot by mutableStateOf(secrets.getBoolean(KEY_PC_FORGOT, false))
        private set

    private var pairCheckedAt: Long? = null

    /** Asked now and then from the desktop, so it's found out at home and not when the remote fails. */
    fun checkStillPaired() {
        loadAwayPc()
        val now = android.os.SystemClock.elapsedRealtime()
        if (awayPc == null || pcForgot || pairCheckedAt?.let { now - it < PAIR_CHECK_MS } == true) return
        pairCheckedAt = now
        checkAwayPc()
    }

    private fun notePcForgot(forgot: Boolean) {
        if (forgot == pcForgot) return
        pcForgot = forgot
        secrets.edit().putBoolean(KEY_PC_FORGOT, forgot).apply()
        if (forgot) message(
            "Network Neighborhood",
            "${awayPc?.name ?: "Your PC"} has forgotten this phone.\n\nOn the same Wi-Fi as the PC, open Network Neighborhood and press Connect. Until then the remote won't work away from home.",
            MsgIcon.Warning,
        )
    }

    fun checkAwayPc() {
        val pc = awayPc ?: return
        awayOnline = null
        awayError = null
        viewModelScope.launch {
            try {
                awayOnline = withContext(Dispatchers.IO) {
                    dev.win95.launcher.remote.Anywhere(pc.cloud, pc.pcKey, dev.win95.launcher.remote.DeviceKey).status().online
                }
                // An offline PC can't say who it allows, so only "online" clears the warning.
                if (awayOnline == true) notePcForgot(false)
            } catch (e: Exception) {
                awayOnline = false
                // Refused for good: the service doesn't find this phone on the PC's list.
                if (e is dev.win95.launcher.remote.PcLink.Refused && !e.retry) notePcForgot(true)
                awayError = if (e is dev.win95.launcher.remote.PcLink.Refused) e.message else "No internet connection, or the service is down."
            }
        }
    }

    /** Away from the Wi-Fi: control the PC through the service (the Wi-Fi route is still tried first). */
    fun controlAwayPc() {
        val pc = awayPc ?: return
        val (host, port) = dev.win95.launcher.remote.PcLink.parseAddress(pcAddress) ?: return
        start(RemoteActivity.intent(ctx, host, port, pcCode, pc.pcKey, pc.cloud), "Remote PC")
    }

    /** The name of the PC this phone knows how to wake, if any. */
    var wakeName by mutableStateOf<String?>(null)
        private set
    var wakeNote by mutableStateOf<String?>(null)
        private set

    private val pcMacs: List<String> get() = secrets.getString(KEY_PC_MACS, null).orEmpty().split(',').filter { it.isNotEmpty() }

    fun loadWake() {
        wakeNote = null
        wakeName = if (pcMacs.isEmpty()) null else secrets.getString(KEY_PC_NAME, null) ?: "PC"
    }

    /** Wake-on-LAN: only reaches a PC on the same network as the phone. */
    fun wakePc() {
        val macs = pcMacs
        wakeNote = "Sending..."
        viewModelScope.launch {
            val sent = withContext(Dispatchers.IO) { runCatching { dev.win95.launcher.remote.PcLink.wake(macs) }.getOrDefault(false) }
            wakeNote = if (sent) {
                "Wake-up sent. Give it half a minute, then try connecting."
            } else {
                "Couldn't send it. Is this phone on the PC's Wi-Fi?"
            }
        }
    }

    /** Drops this phone's memory of the PC. To stop the phone being allowed at all, remove it on the PC. */
    fun forgetPc() {
        secrets.edit().remove(KEY_PC_CODE).remove(KEY_PC_KEY).remove(KEY_PC_CLOUD).remove(KEY_PC_NAME).remove(KEY_PC_MACS).apply()
        notePcForgot(false)
        awayPc = null
        wakeName = null
        unlinkPc()
    }

    /**
     * The one connection to the PC: opens this phone's bridge and tells the PC (signed, and the
     * bridge's password encrypted) where it is. Remembered, so next time it's one tap.
     */
    fun linkPc(address: String, name: String, host: String, port: Int, code: String) {
        if (linking) return
        secrets.edit().putString(KEY_PC_ADDRESS, address.trim()).putString(KEY_PC_CODE, code).apply()
        val wasOn = bridgeEnabled
        toggleBridge(true)
        val b = bridge
        if (b == null) {
            linkError = bridgeError
            return
        }
        linking = true
        linkError = null
        viewModelScope.launch {
            try {
                val paired = withContext(Dispatchers.IO) {
                    val key = runCatching { dev.win95.launcher.remote.DeviceKey.publicKey }.getOrNull()
                    dev.win95.launcher.remote.PcLink.link(host, port, code, b.port, bridgeToken, key, Build.MODEL)
                }
                secrets.edit()
                    .putString(KEY_PC_NAME, name)
                    .putString(KEY_PC_KEY, paired?.pcKey.orEmpty())
                    .putString(KEY_PC_CLOUD, paired?.cloud.orEmpty())
                    .putString(KEY_PC_MACS, paired?.macs.orEmpty().joinToString(","))
                    .apply()
                loadAwayPc()
                loadWake()
                notePcForgot(false)
                if (bridge === b) linkedPc = LinkedPc(name, host, port, code)
            } catch (e: Exception) {
                linkError = if (e is dev.win95.launcher.remote.PcLink.Refused) e.message else
                    "Can't reach the PC. Check it's on the same Wi-Fi and allows your phone to connect."
                if (!wasOn) toggleBridge(false)
            } finally {
                linking = false
            }
        }
    }

    /** See and control the linked PC's screen. */
    fun controlPc() {
        val pc = linkedPc ?: return
        start(RemoteActivity.intent(ctx, pc.host, pc.port, pc.code, awayPc?.pcKey.orEmpty(), awayPc?.cloud.orEmpty()), "Remote PC")
    }

    /** PC Remote (desktop icon, Quick Settings tile): straight to the remote pad of the paired PC. */
    fun openRemote() {
        closeMenus()
        val address = dev.win95.launcher.remote.PcLink.parseAddress(pcAddress)
        if (address == null || pcCode.isEmpty()) return openWindow(WinKind.Network) // pair first
        loadAwayPc()
        val (host, port) = address
        start(RemoteActivity.intent(ctx, host, port, pcCode, awayPc?.pcKey.orEmpty(), awayPc?.cloud.orEmpty(), pad = true), "PC Remote")
    }

    fun unlinkPc() {
        linkError = null
        toggleBridge(false)
    }

    // ------------------------------------------------------------------ menus

    fun showContext(at: Offset, entries: List<MenuEntry>) {
        contextMenu = ContextMenu(at, entries)
    }

    /** Shows the menu of one line of the context menu beside it, or puts it away again. */
    fun openContextSub(item: MenuItem?) {
        contextMenu = contextMenu?.let { it.copy(open = if (item === it.open) null else item) }
    }

    fun closeContext() {
        contextMenu = null
    }

    fun closeMenus() {
        contextMenu = null
        startOpen = false
        startSub = null
    }

    fun toggleStart() {
        contextMenu = null
        if (startOpen) closeMenus() else {
            startOpen = true
            startSub = null
        }
    }

    /** The desktop's own menu; [cell] is where it was opened, so a new folder appears there. */
    fun desktopMenu(cell: Pair<Int, Int>? = null): List<MenuEntry> = listOf(
        MenuItem("New Folder", Art.folder) {
            closeMenus()
            createFolder(cell?.first, cell?.second)
        },
        MenuItem("Add Widget...") { openWindow(WinKind.AddWidget) },
        MenuSeparator,
        MenuItem("New Page") {
            closeMenus()
            pages.add()
        },
        MenuItem("Remove Page", enabled = pages.count > 1 && pages.isEmpty(pages.current)) {
            closeMenus()
            pages.removeCurrent()
        },
        MenuSeparator,
        MenuItem("Arrange Icons", sub = arrangeMenu()) { },
        MenuItem("Refresh") { refreshApps("desktop menu") },
        MenuItem("Active Desktop") { toggleActiveDesktop() },
        MenuSeparator,
        MenuItem("Properties", bold = true) { openWindow(WinKind.Display) },
    )

    fun iconMenu(id: String): List<MenuEntry> {
        val on = desktop.firstOrNull { it.id == id }?.page
        if (on == null || pages.count < 2) return ownMenu(id)
        return ownMenu(id) + MenuSeparator + MenuItem("Move to Page", sub = (0 until pages.count).map { p ->
            MenuItem("Page ${p + 1}", enabled = p != on) { moveToPage(id, p) }
        }) { }
    }

    private fun ownMenu(id: String): List<MenuEntry> {
        val open = MenuItem("Open", bold = true) { openShortcut(id) }
        return when {
            id == SYS_COMPUTER -> listOf(
                open,
                MenuSeparator,
                MenuItem("Properties") { start(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS), "My Computer") },
            )
            id.startsWith("sys:") -> listOf(open)
            isFolderId(id) -> listOf(
                open,
                MenuItem("Add Programs...") { openWindow(WinKind.FolderAdd(id)) },
                MenuSeparator,
                MenuItem("Rename") { openWindow(WinKind.FolderRename(id)) },
                MenuItem("Change Icon...") { openWindow(WinKind.FolderIcon(id)) },
                MenuItem("Delete") { openWindow(WinKind.FolderDelete(id)) },
            )
            else -> {
                val app = apps.firstOrNull { it.id == id }
                listOf(
                    open,
                    quickPinEntry(id),
                    MenuSeparator,
                    MenuItem("Delete") { removeShortcut(id) },
                    MenuItem("Uninstall...") { app?.let { uninstall(it) } },
                    MenuSeparator,
                    MenuItem("Change Icon", enabled = app != null, sub = app?.let { iconChoices(it) }.orEmpty()) { },
                    MenuItem("Properties") { app?.let { appInfo(it) } },
                )
            }
        }
    }

    /** The styles one program can be given, ticked where it is now; Default follows the general style. */
    private fun iconChoices(app: AppEntry): List<MenuEntry> {
        val own = appIconStyles[app.id]
        val styles = listOf<IconStyle?>(null) + IconStyle.entries.filter { it != IconStyle.Win95 || app.win95Art != null }
        return styles.map { style ->
            MenuItem(style?.label ?: "Default (${iconStyle.label})", checked = own == style) {
                changeAppIconStyle(app, style)
                closeMenus()
            }
        }
    }

    fun programMenu(app: AppEntry): List<MenuEntry> = listOf(
        MenuItem("Open", bold = true) { launch(app) },
        MenuSeparator,
        quickPinEntry(app.id),
        MenuItem("Create Shortcut") {
            addShortcut(app.id)
            closeMenus()
        },
        MenuItem("Uninstall...") { uninstall(app) },
        MenuSeparator,
        MenuItem("Properties") { appInfo(app) },
    )

    // ------------------------------------------------------------------ launching things

    fun openShortcut(id: String) {
        closeMenus()
        when (id) {
            SYS_COMPUTER -> openWindow(WinKind.MyComputer)
            SYS_DOCS -> files.openExplorer()
            SYS_BRIEFCASE -> files.openBriefcase()
            SYS_NETWORK -> openWindow(WinKind.Network)
            SYS_REMOTE -> openRemote()
            SYS_BIN -> files.openRecycleBin()
            else -> if (isFolderId(id)) {
                if (folderOf(id) != null) openWindow(WinKind.Folder(id))
            } else apps.firstOrNull { it.id == id }?.let { launch(it) }
        }
    }

    /** Whether swiping down opens the launcher's notification window rather than Android's shade. */
    var win95Notices by mutableStateOf(prefs.getBoolean(KEY_WIN95_NOTICES, true))
        private set

    fun toggleWin95Notices(on: Boolean) {
        win95Notices = on
        prefs.edit().putBoolean(KEY_WIN95_NOTICES, on).apply()
    }

    /** Swiping down: the launcher's window if it may read notifications, else Android's shade. */
    fun showNotifications() {
        refreshBadgeAccess()
        if (win95Notices && badgeAccess && Notices.connected) openWindow(WinKind.Notifications) else expandNotifications()
    }

    /** Pulls down Android's notification shade, like swiping down on the stock home screen does. */
    @android.annotation.SuppressLint("WrongConstant")
    fun expandNotifications() {
        try {
            val bar = ctx.getSystemService("statusbar") ?: return
            Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(bar)
        } catch (_: Throwable) {
            // Not offered on this phone: swiping from the very top still works.
        }
    }

    /** Says so when a work app's profile can't be found, so its copy in your own profile isn't used instead. */
    private fun profileUnreachable(app: AppEntry): Boolean {
        if (app.user != null || AppIds.serialOf(app.id) < 0) return false
        message(app.label, "Cannot find ${app.label}.\n\nIts work profile is not available.", MsgIcon.Error)
        return true
    }

    fun launch(app: AppEntry) {
        closeMenus()
        noteRecent(app.id)
        if (profileUnreachable(app)) return
        app.user?.let { user ->
            // Work apps open through the system, which asks to turn work apps on if they're paused.
            try {
                launcherApps.startMainActivity(app.component, user, null, null)
            } catch (e: Exception) {
                message(app.label, "Cannot open ${app.label}.\n\nThe work profile may be turned off.", MsgIcon.Error)
            }
            return
        }
        val intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_LAUNCHER)
            .setComponent(app.component)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        start(intent, app.label)
    }

    fun openDownloads() {
        closeMenus()
        start(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS), "My Documents")
    }

    // ------------------------------------------------------------------ lock screen

    /** The Windows 95 logon screen in front of Android's lock screen (see lock/LockService). */
    var lockScreenOn by mutableStateOf(false)
        private set
    /** Waiting for the user to allow "Display over other apps" before switching it on. */
    private var lockAwaitingPermission = false
    var lockWallpaperStatus by mutableStateOf<String?>(null)
        private set

    fun refreshLockScreen() {
        if (CrashLog.safeMode) {
            lockScreenOn = dev.win95.launcher.lock.LockService.isOn(ctx)
            return
        }
        if (lockAwaitingPermission && Settings.canDrawOverlays(ctx)) {
            lockAwaitingPermission = false
            dev.win95.launcher.lock.LockService.setOn(ctx, true)
        }
        // Permission withdrawn in Settings: it can't work any more, so it's off.
        if (dev.win95.launcher.lock.LockService.isOn(ctx) && !Settings.canDrawOverlays(ctx)) {
            dev.win95.launcher.lock.LockService.setOn(ctx, false)
        }
        lockScreenOn = dev.win95.launcher.lock.LockService.isOn(ctx)
        dev.win95.launcher.lock.LockService.startIfOn(ctx)
    }

    fun toggleLockScreen(on: Boolean) {
        if (on && !Settings.canDrawOverlays(ctx)) {
            lockAwaitingPermission = true
            start(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)),
                "Lock Screen",
            )
            return
        }
        lockAwaitingPermission = false
        dev.win95.launcher.lock.LockService.setOn(ctx, on)
        lockScreenOn = on
    }

    fun applyLockWallpaper() {
        lockWallpaperStatus = "Drawing the wallpaper..."
        viewModelScope.launch {
            lockWallpaperStatus = try {
                withContext(Dispatchers.Default) { dev.win95.launcher.lock.LockWallpaper.apply(ctx) }
                "Done. Lock your phone to see it."
            } catch (e: Exception) {
                "Android didn't accept the wallpaper: ${e.message ?: e.javaClass.simpleName}"
            }
        }
    }

    fun openAndroidSettings() {
        closeMenus()
        start(Intent(Settings.ACTION_SETTINGS), "Control Panel")
    }

    /**
     * The way to Android's Wireless debugging, which lets the PC's Control Phone in; it is buried deep.
     * Only the user can switch it on, so this opens the right page and a toast says what to press there.
     */
    fun openPcControlSettings() {
        closeMenus()
        val developer = Settings.Global.getInt(ctx.contentResolver, Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0
        val wireless = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val hint: String
        val page: Intent
        if (developer) {
            hint = if (wireless) "Tap the words Wireless debugging, then Pair device with QR code" else "Turn on USB debugging, then plug in the cable"
            page = Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)
            // Not official, but Settings scrolls to this line and lights it up; where it doesn't, the page just opens.
            val line = if (wireless) "toggle_adb_wireless" else "enable_adb"
            page.putExtra(":settings:fragment_args_key", line)
            page.putExtra(":settings:show_fragment_args", Bundle().apply { putString(":settings:fragment_args_key", line) })
        } else {
            hint = "Tap Build number 7 times (Samsung: in Software information). Then come back and press the button again"
            page = Intent(Settings.ACTION_DEVICE_INFO_SETTINGS)
        }
        if (start(page, "Developer options")) Toast.makeText(ctx, hint, Toast.LENGTH_LONG).show()
    }

    fun openHomeSettings() {
        closeMenus()
        start(Intent(Settings.ACTION_HOME_SETTINGS), "Taskbar Properties")
    }

    // ------------------------------------------------------------------ default Home app

    /** Set by MainActivity: shows Android's "make this your default Home app" dialog. */
    var requestHomeRole: (() -> Unit)? = null
    private var askedForHome = false

    fun isDefaultHome(): Boolean {
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val r = ctx.packageManager.resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY)
        return r?.activityInfo?.packageName == ctx.packageName
    }

    /** Each time we come to the front: offer (once per run) to become the Home app until we are. */
    fun checkDefaultHome() {
        if (isDefaultHome()) {
            windows.removeAll { it.kind == WinKind.SetHome }
            return
        }
        if (!askedForHome) {
            askedForHome = true
            openWindow(WinKind.SetHome)
        }
    }

    fun makeDefaultHome() {
        closeMenus()
        windows.removeAll { it.kind == WinKind.SetHome }
        requestHomeRole?.invoke() ?: openHomeSettings()
    }

    private fun uninstall(app: AppEntry) {
        closeMenus()
        if (profileUnreachable(app)) return
        val intent = Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}"))
        app.user?.let { intent.putExtra(Intent.EXTRA_USER, it) }
        start(intent, app.label)
    }

    fun appInfo(app: AppEntry) {
        closeMenus()
        if (profileUnreachable(app)) return
        app.user?.let { user ->
            try {
                launcherApps.startAppDetailsActivity(app.component, user, null, null)
            } catch (e: Exception) {
                message(app.label, "Cannot show the details of ${app.label}.", MsgIcon.Error)
            }
            return
        }
        start(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")),
            app.label,
        )
    }

    internal fun start(intent: Intent, name: String): Boolean = try {
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        true
    } catch (e: Exception) {
        message(name, "Cannot start $name.\n\nThere is no program associated with this action.", MsgIcon.Error)
        false
    }

    /** The Run box. Returns true if the command did something. */
    fun runCommand(raw: String): Boolean {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return false
        when (cmd.lowercase()) {
            "cmd", "command", "command.com", "dos" -> {
                dosMode()
                return true
            }
            "explorer", "explorer.exe", ".", "c:", "c:\\" -> {
                openWindow(WinKind.MyComputer)
                return true
            }
            "control", "control.exe" -> {
                openAndroidSettings()
                return true
            }
            "calc", "calc.exe", "calculator" -> {
                openWindow(WinKind.Calculator)
                return true
            }
            "charmap", "charmap.exe", "character map" -> {
                openWindow(WinKind.CharMap)
                return true
            }
            "winver" -> {
                about()
                return true
            }
        }
        val app = apps.firstOrNull { it.label.equals(cmd, ignoreCase = true) }
            ?: apps.firstOrNull { it.label.startsWith(cmd, ignoreCase = true) }
        if (app != null) {
            launch(app)
            return true
        }
        if (!cmd.contains(' ') && (cmd.contains("://") || cmd.contains('.'))) {
            val url = if (cmd.contains("://")) cmd else "https://$cmd"
            return start(Intent(Intent.ACTION_VIEW, Uri.parse(url)), cmd)
        }
        message(
            cmd,
            "Cannot find the file '$cmd' (or one of its components). Make sure the path and filename are correct and that all required libraries are available.",
            MsgIcon.Error,
        )
        return false
    }

    fun about() {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        val freeKb = String.format("%,d", mi.availMem / 1024)
        message(
            "About Windows",
            "Win95 Launcher\nVersion ${BuildConfig.VERSION_NAME} (Build 950)\n\nThis product is licensed to: you\n\nPhysical memory available to Windows: $freeKb KB",
            MsgIcon.Info,
        )
    }

    // ------------------------------------------------------------------ windows

    fun openWindow(kind: WinKind) {
        closeMenus()
        if (kind is WinKind.Delete || kind is WinKind.FolderDelete) sounds.play(SoundEvent.Question)
        val idx = windows.indexOfFirst { it.kind == kind }
        if (idx >= 0) {
            val w = windows.removeAt(idx)
            windows.add(w.copy(minimized = false))
        } else {
            windows.add(Win(nextWinId++, kind))
        }
    }

    fun message(caption: String, text: String, icon: MsgIcon = MsgIcon.Info) {
        closeMenus() // a message box opened from the Start menu would otherwise sit behind it
        sounds.play(
            when (icon) {
                MsgIcon.Info -> SoundEvent.Info
                MsgIcon.Warning -> SoundEvent.Warning
                MsgIcon.Error -> SoundEvent.Error
                MsgIcon.Question -> SoundEvent.Question
            }
        )
        windows.add(Win(nextWinId++, WinKind.Message(caption, text, icon)))
    }

    fun closeWindow(id: Int) {
        windows.filter { it.id == id }.forEach { letGo(it.kind) }
        windows.removeAll { it.id == id }
    }

    /** What some windows keep while they are open, minimized or not. */
    private fun letGo(kind: WinKind) = when (kind) {
        WinKind.FindFiles -> find.close()
        WinKind.Calculator -> calculator.close()
        WinKind.CharMap -> charMap.close()
        else -> Unit
    }

    fun minimizeWindow(id: Int) {
        val idx = windows.indexOfFirst { it.id == id }
        if (idx >= 0) windows[idx] = windows[idx].copy(minimized = true)
    }

    fun bringToFront(id: Int) {
        if (focusedId == id) return
        val idx = windows.indexOfFirst { it.id == id }
        if (idx < 0) return
        val w = windows.removeAt(idx)
        windows.add(w.copy(minimized = false))
    }

    /** Taskbar button behaviour: restore, minimise the active one, or just raise. */
    fun toggleWindow(id: Int) {
        closeMenus()
        val idx = windows.indexOfFirst { it.id == id }
        if (idx < 0) return
        val w = windows[idx]
        when {
            w.minimized -> bringToFront(id)
            focusedId == id -> minimizeWindow(id)
            else -> bringToFront(id)
        }
    }

    // ------------------------------------------------------------------ power

    fun shutDown() {
        closeMenus()
        windows.forEach { letGo(it.kind) }
        windows.clear()
        screen = ScreenMode.SafeToTurnOff
        sounds.play(SoundEvent.Shutdown)
    }

    fun restart() {
        closeMenus()
        windows.forEach { letGo(it.kind) }
        windows.clear()
        screen = ScreenMode.Booting
        sounds.play(SoundEvent.Startup)
        viewModelScope.launch {
            delay(2600)
            if (screen == ScreenMode.Booting) screen = ScreenMode.Desktop
        }
    }

    fun dosMode() {
        closeMenus()
        windows.forEach { letGo(it.kind) }
        windows.clear()
        screen = ScreenMode.Dos
    }

    fun wake() {
        screen = ScreenMode.Desktop
    }

    // ------------------------------------------------------------------ navigation

    fun onBack() {
        when {
            saverShown -> saverShown = false
            contextMenu?.open != null -> openContextSub(null)
            contextMenu != null -> contextMenu = null
            programsBarShown -> programsBarShown = false
            activeDesktopShown -> activeDesktopShown = false
            startSub?.contains('/') == true -> startSub = startSub?.substringBefore('/')
            startOpen -> closeMenus()
            screen == ScreenMode.Booting -> Unit
            screen != ScreenMode.Desktop -> wake()
            else -> focusedId?.let { closeWindow(it) }
        }
    }

    fun onHomePressed() {
        closeMenus()
        saverShown = false
        programsBarShown = false
        activeDesktopShown = false
        selectedId = null
        pages.current = 0
    }
}
