package dev.win95.launcher

import android.app.ActivityManager
import android.app.Application
import android.app.DownloadManager
import android.Manifest
import android.os.Environment
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserHandle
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
import dev.win95.launcher.bridge.BridgeHost
import dev.win95.launcher.bridge.BridgeItem
import dev.win95.launcher.bridge.MdnsResponder
import dev.win95.launcher.bridge.MiniWebSocketServer
import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.IconRes
import dev.win95.launcher.ui.PixelArt
import dev.win95.launcher.ui.TASKBAR_DP
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

private const val KEY_CONFIG = "config"
private const val KEY_SEEDED = "seeded"
private const val KEY_NETWORK_ADDED = "network_icon_added"
private const val KEY_BRIDGE_ON = "bridge_enabled"
private const val KEY_BRIDGE_TOKEN = "bridge_token"
private const val KEY_BRIDGE_ALIAS = "bridge_alias"
private const val SITE_URL = "https://windows-95.pages.dev"
private const val KEY_ICON_SCALE = "icon_scale"
private const val KEY_NARROW_SUBMENUS = "narrow_submenus" // old on/off setting, read once
private const val KEY_PROGRAMS_MENU = "programs_menu_style"
private const val KEY_PROGRAMS_BAR = "programs_bar"
private const val KEY_PROGRAMS_BAR_SWIPE = "programs_bar_swipe"

/** Width of the Programs bar (icon cell + border), in dp. The PC editor draws it too. */
const val PROGRAMS_BAR_DP = 68f
private const val KEY_LAST_GRID = "last_grid"
private const val KEY_GRID_LAYOUTS = "grid_layouts"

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
private val SYSTEM_IDS = listOf(SYS_COMPUTER, SYS_DOCS, SYS_NETWORK, SYS_BIN)

/** Row marker for "the bottom row, whichever that turns out to be" (resolved in fitToGrid). */
private const val ROW_BOTTOM = -2

class LauncherViewModel(app: Application) : AndroidViewModel(app) {

    private val ctx: Context = app.applicationContext
    private val launcherApps: LauncherApps = ctx.getSystemService(LauncherApps::class.java)
    private val prefs = ctx.getSharedPreferences("win95", Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ state
    // (all properties are declared before `init` on purpose: initialisers run in order)

    var apps by mutableStateOf<List<AppEntry>>(emptyList())
        private set

    /** Shortcuts on the desktop, in no particular order. Each carries its grid cell. */
    val desktop = mutableStateListOf<DesktopSlot>()

    var theme by mutableStateOf(Theme())
        private set
    var labels by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    private var iconB64: Map<String, String> = emptyMap()
    private var iconBitmaps by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
    private val iconCache = HashMap<String, ImageBitmap>()

    val wallpaper: Color get() = Color(theme.wallpaper)

    var screen by mutableStateOf(ScreenMode.Desktop)
        private set

    val windows = mutableStateListOf<Win>()

    var startOpen by mutableStateOf(false)
        private set
    var startSub by mutableStateOf<String?>(null)
    var contextMenu by mutableStateOf<ContextMenu?>(null)
        private set
    var selectedId by mutableStateOf<String?>(null)

    private var nextWinId = 1
    private var gridCols = 4
    private var gridRows = 7
    private var layoutKnown = false

    // PC bridge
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

    /** Size of desktop icons and their grid cells (1 = normal). Smaller fits more icons. */
    var iconScale by mutableStateOf(1f)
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

    /** Hide the Programs bar until a swipe brings it out (instead of keeping it docked). */
    var programsBarSwipe by mutableStateOf(false)
        private set

    /** In swipe mode: whether the bar is out right now. */
    var programsBarShown by mutableStateOf(false)

    fun toggleProgramsBarSwipe(on: Boolean) {
        programsBarSwipe = on
        programsBarShown = false
        prefs.edit().putBoolean(KEY_PROGRAMS_BAR_SWIPE, on).apply()
    }

    /** The bar takes desktop space only when it's docked and always shown. */
    val programsBarDocked: Boolean get() = programsBar != ProgramsBar.Off && !programsBarSwipe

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
        IconStyle.Win95 -> app.win95Art?.let { Visual.Art(it) } ?: Visual.Img(app.pixelIcon)
        IconStyle.Pixel -> Visual.Img(app.pixelIcon)
        IconStyle.Original -> Visual.Img(app.originalIcon, smooth = true)
    }

    private fun appImage(app: AppEntry): ImageBitmap = when (val v = appVisual(app)) {
        is Visual.Art -> v.art.image
        is Visual.Img -> v.image
    }

    fun changeIconStyle(style: IconStyle) {
        iconStyle = style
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

    private val packageCallback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) = refreshApps()
        override fun onPackageAdded(packageName: String, user: UserHandle) = refreshApps()
        override fun onPackageChanged(packageName: String, user: UserHandle) = refreshApps()
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            refreshApps()
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) =
            refreshApps()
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
        tokenRaw = prefs.getString(KEY_BRIDGE_TOKEN, null) ?: Bridge.newToken().also {
            prefs.edit().putString(KEY_BRIDGE_TOKEN, it).apply()
        }
        bridgeToken = tokenRaw
        aliasName = prefs.getString(KEY_BRIDGE_ALIAS, null) ?: ""
        iconScale = prefs.getFloat(KEY_ICON_SCALE, 1f)
        programsBarSwipe = prefs.getBoolean(KEY_PROGRAMS_BAR_SWIPE, false)
        programsBar = ProgramsBar.entries.firstOrNull { it.name == prefs.getString(KEY_PROGRAMS_BAR, null) } ?: ProgramsBar.Off
        programsMenuStyle = ProgramsMenuStyle.entries.firstOrNull { it.name == prefs.getString(KEY_PROGRAMS_MENU, null) }
            ?: if (prefs.getBoolean(KEY_NARROW_SUBMENUS, false)) ProgramsMenuStyle.Narrow else ProgramsMenuStyle.Wide
        iconStyle = IconStyle.entries.firstOrNull { it.name == prefs.getString(KEY_ICON_STYLE, null) } ?: IconStyle.Win95
        try {
            val j = JSONObject(prefs.getString(KEY_APP_ICON_STYLES, null) ?: "{}")
            j.keys().forEach { id -> IconStyle.entries.firstOrNull { it.name == j.optString(id) }?.let { appIconStyles[id] = it } }
        } catch (_: Exception) {
        }
        refreshApps()
        launcherApps.registerCallback(packageCallback)
        if (prefs.getBoolean(KEY_BRIDGE_ON, false)) startBridge()
    }

    override fun onCleared() {
        launcherApps.unregisterCallback(packageCallback)
        bridge?.stop()
        bridge = null
        mdns?.stop()
        mdns = null
    }

    // ------------------------------------------------------------------ config (single source of truth)

    fun currentConfig(): LauncherConfig = LauncherConfig(theme, desktop.toList(), labels, iconB64)

    private fun loadConfig() {
        val saved = prefs.getString(KEY_CONFIG, null)?.let { LauncherConfig.parse(it) }
        val cfg = saved ?: migrateLegacy()
        theme = cfg.theme
        labels = cfg.labels
        setIcons(cfg.icons)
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
        val cfg = currentConfig()
        prefs.edit().putString(KEY_CONFIG, cfg.toJson().toString()).apply()
        bridge?.broadcastConfig(cfg)
    }

    /** A config pushed from the PC: apply, normalise to the grid, save, and echo the result back. */
    private fun applyRemoteConfig(cfg: LauncherConfig) {
        theme = cfg.theme
        labels = cfg.labels
        setIcons(cfg.icons)
        val known = knownIds()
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
        return out
    }

    fun updateTheme(change: (Theme) -> Theme) {
        theme = change(theme)
        persist()
    }

    fun setWallpaper(color: Color) = updateTheme { it.copy(wallpaper = color.toArgb()) }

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

    fun refreshApps() {
        viewModelScope.launch {
            val list = withContext(Dispatchers.Default) { loadApps() }
            apps = list
            onAppsLoaded()
            bridge?.broadcastItems(bridgeItems())
        }
    }

    private fun loadApps(): List<AppEntry> {
        val fallbackIcon = ctx.packageManager.defaultActivityIcon
        val overrides = appIconOverrides(ctx)
        return launcherApps.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != ctx.packageName }
            .map { info ->
                val drawable = info.getIcon(0) ?: fallbackIcon
                AppEntry(
                    id = "app:" + info.componentName.flattenToString(),
                    label = info.label?.toString() ?: info.componentName.shortClassName,
                    component = info.componentName,
                    pixelIcon = drawable.toPixelBitmap(ICON_PX),
                    originalIcon = drawable.toPixelBitmap(ORIGINAL_ICON_PX),
                    win95Art = overrides[info.componentName.packageName],
                )
            }
            .sortedBy { it.label.lowercase() }
    }

    private fun onAppsLoaded() {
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
            // Drop shortcuts to apps that have been uninstalled.
            val installed = HashSet<String>()
            apps.forEach { installed.add(it.id) }
            val gone = desktop.filter { it.id.startsWith("app:") && it.id !in installed }
            if (gone.isNotEmpty()) {
                desktop.removeAll(gone)
                persist()
            }
        }
    }

    private fun baseArt(id: String): PixelArt = when (id) {
        SYS_COMPUTER -> Art.computer
        SYS_DOCS -> Art.folder
        SYS_NETWORK -> Art.network
        else -> Art.bin
    }

    private fun baseLabel(id: String): String? = when (id) {
        SYS_COMPUTER -> "My Computer"
        SYS_DOCS -> "My Documents"
        SYS_BIN -> "Recycle Bin"
        SYS_NETWORK -> "Network Neighborhood"
        else -> apps.firstOrNull { it.id == id }?.label
    }

    /** What the desktop shows under an icon: the PC-set name if there is one. */
    fun labelOf(id: String): String? = baseLabel(id)?.let { labels[id] ?: it }

    fun visualOf(id: String): Visual? {
        iconBitmaps[id]?.let { return Visual.Img(it) }
        return when (id) {
            SYS_COMPUTER, SYS_DOCS, SYS_BIN, SYS_NETWORK -> Visual.Art(baseArt(id))
            else -> apps.firstOrNull { it.id == id }?.let { appVisual(it) }
        }
    }

    private fun bridgeItems(): List<BridgeItem> {
        val sys = SYSTEM_IDS.map { id -> BridgeItem(id, baseLabel(id) ?: id, baseArt(id).image.asAndroidBitmap(), "sys") }
        val installed = apps.map { BridgeItem(it.id, it.label, appImage(it).asAndroidBitmap(), "app") }
        return sys + installed
    }

    // ------------------------------------------------------------------ desktop grid

    private fun cellKey(col: Int, row: Int): Long = (col.toLong() shl 32) or (row.toLong() and 0xFFFFFFFFL)

    private fun firstFree(taken: Set<Long>): Pair<Int, Int>? {
        for (c in 0 until gridCols) for (r in 0 until gridRows) {
            if (cellKey(c, r) !in taken) return c to r
        }
        return null
    }

    private fun nearestFree(col: Int, row: Int, taken: Set<Long>): Pair<Int, Int> {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (c in 0 until gridCols) for (r in 0 until gridRows) {
            if (cellKey(c, r) in taken) continue
            val d = abs(c - col) * abs(c - col) + abs(r - row) * abs(r - row)
            if (d < bestDist) {
                bestDist = d
                best = c to r
            }
        }
        return best ?: (col to row)
    }

    private fun takenCells(except: String? = null): Set<Long> {
        val out = HashSet<Long>()
        for (s in desktop) if (s.col >= 0 && s.id != except) out.add(cellKey(s.col, s.row))
        return out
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
            val prev = prefs.getString(KEY_LAST_GRID, null) ?: key
            if (prev != key && desktop.none { it.row == ROW_BOTTOM }) carryLayout(prev, cols, rows)
            if (prev != key) prefs.edit().putString(KEY_LAST_GRID, key).apply()
        }
        var pinned = false
        for (i in desktop.indices) {
            val s = desktop[i]
            if (s.row == ROW_BOTTOM) {
                desktop[i] = s.copy(row = rows - 1)
                pinned = true
            }
        }
        val taken = HashSet<Long>()
        val keep = HashMap<String, DesktopSlot>()
        for (s in desktop) {
            if (s.col in 0 until cols && s.row in 0 until rows && taken.add(cellKey(s.col, s.row))) keep[s.id] = s
        }
        var changed = false
        val result = desktop.toList().map { s ->
            keep[s.id] ?: run {
                val free = firstFree(taken)
                if (free != null) {
                    taken.add(cellKey(free.first, free.second))
                    changed = true
                    DesktopSlot(s.id, free.first, free.second)
                } else {
                    if (s.col != -1 || s.row != -1) changed = true
                    DesktopSlot(s.id, -1, -1)
                }
            }
        }
        if (changed) {
            desktop.clear()
            desktop.addAll(result)
        }
        if (changed || pinned) persist()
    }

    private fun loadGridLayouts(): MutableMap<String, Map<String, Pair<Int, Int>>> {
        val out = HashMap<String, Map<String, Pair<Int, Int>>>()
        try {
            val j = JSONObject(prefs.getString(KEY_GRID_LAYOUTS, null) ?: "{}")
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
        val saved = layouts["${cols}x$rows"] ?: emptyMap()
        val taken = HashSet<Long>()
        val placed = HashMap<String, DesktopSlot>()
        for (s in desktop) {
            val p = saved[s.id] ?: continue
            if (p.first in 0 until cols && p.second in 0 until rows && taken.add(cellKey(p.first, p.second))) {
                placed[s.id] = DesktopSlot(s.id, p.first, p.second)
            }
        }
        for (s in desktop) {
            if (s.id in placed || s.col < 0) continue
            val c = if (pc <= 1) 0 else (s.col * (cols - 1).toFloat() / (pc - 1)).roundToInt()
            val r = if (s.row * 2 >= pr) rows - (pr - s.row) else s.row
            val cell = nearestFree(c.coerceIn(0, cols - 1), r.coerceIn(0, rows - 1), taken)
            if (taken.add(cellKey(cell.first, cell.second))) placed[s.id] = DesktopSlot(s.id, cell.first, cell.second)
        }
        for (i in desktop.indices) placed[desktop[i].id]?.let { desktop[i] = it }
        val j = JSONObject()
        layouts.forEach { (grid, m) ->
            val g = JSONObject()
            m.forEach { (id, p) -> g.put(id, org.json.JSONArray().put(p.first).put(p.second)) }
            j.put(grid, g)
        }
        prefs.edit().putString(KEY_GRID_LAYOUTS, j.toString()).apply()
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
        val cell = firstFree(takenCells())
        desktop.add(DesktopSlot(id, cell?.first ?: -1, cell?.second ?: -1))
        persist()
    }

    fun removeShortcut(id: String) {
        desktop.removeAll { it.id == id }
        persist()
    }

    /** Drop a dragged icon on a cell. Dropping an app on the Recycle Bin deletes the shortcut. */
    fun dropIcon(id: String, col: Int, row: Int) {
        val idx = desktop.indexOfFirst { it.id == id }
        if (idx < 0) return
        val occupant = desktop.firstOrNull { it.id != id && it.col == col && it.row == row }
        if (occupant?.id == SYS_BIN && id.startsWith("app:")) {
            removeShortcut(id)
            return
        }
        val taken = takenCells(except = id)
        val target = if (cellKey(col, row) !in taken) col to row else nearestFree(col, row, taken)
        desktop[idx] = DesktopSlot(id, target.first, target.second)
        persist()
    }

    fun lineUp() {
        val ordered = desktop.filter { it.col >= 0 }.sortedWith(compareBy<DesktopSlot>({ it.col }, { it.row })) +
            desktop.filter { it.col < 0 }
        val out = ordered.mapIndexed { i, s ->
            val c = i / gridRows
            if (c < gridCols) DesktopSlot(s.id, c, i % gridRows) else DesktopSlot(s.id, -1, -1)
        }
        desktop.clear()
        desktop.addAll(out)
        persist()
    }

    // ------------------------------------------------------------------ PC bridge

    fun toggleBridge(on: Boolean) {
        prefs.edit().putBoolean(KEY_BRIDGE_ON, on).apply()
        if (on) startBridge() else stopBridge()
    }

    private fun startBridge() {
        if (bridge != null) return
        val b = Bridge(bridgeHost, ctx.assets) { tokenRaw }
        b.files = dev.win95.launcher.bridge.FileTransfer(
            root = { if (hasFileAccess()) storageRoot else null },
            onChanged = { viewModelScope.launch { explorerDir?.let { browse(it) } } },
        )
        if (b.start(Bridge.DEFAULT_PORT)) {
            bridge = b
            startAlias()
            bridgeEnabled = true
            bridgeError = null
            refreshBridgeAddress()
        } else {
            bridgeEnabled = false
            bridgeError = "Couldn't open a network port."
            prefs.edit().putBoolean(KEY_BRIDGE_ON, false).apply()
        }
    }

    private fun stopBridge() {
        bridge?.stop()
        bridge = null
        stopAlias()
        bridgeEnabled = false
        bridgeClients = 0
        bridgeAddress = ""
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
        prefs.edit().putString(KEY_BRIDGE_TOKEN, t).apply()
        bridge?.kickAll()
    }

    // ------------------------------------------------------------------ menus

    fun showContext(at: Offset, entries: List<MenuEntry>) {
        contextMenu = ContextMenu(at, entries)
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

    fun desktopMenu(): List<MenuEntry> = listOf(
        MenuItem("Line Up Icons") { lineUp() },
        MenuItem("Refresh") { refreshApps() },
        MenuSeparator,
        MenuItem("Properties", bold = true) { openWindow(WinKind.Display) },
    )

    fun iconMenu(id: String): List<MenuEntry> {
        val open = MenuItem("Open", bold = true) { openShortcut(id) }
        return when {
            id == SYS_COMPUTER -> listOf(
                open,
                MenuSeparator,
                MenuItem("Properties") { start(Intent(Settings.ACTION_DEVICE_INFO_SETTINGS), "My Computer") },
            )
            id.startsWith("sys:") -> listOf(open)
            else -> {
                val app = apps.firstOrNull { it.id == id }
                listOf(
                    open,
                    MenuSeparator,
                    MenuItem("Delete") { removeShortcut(id) },
                    MenuItem("Uninstall...") { app?.let { uninstall(it) } },
                    MenuSeparator,
                    MenuItem("Properties") { app?.let { appInfo(it) } },
                )
            }
        }
    }

    fun programMenu(app: AppEntry): List<MenuEntry> = listOf(
        MenuItem("Open", bold = true) { launch(app) },
        MenuSeparator,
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
            SYS_DOCS -> openExplorer()
            SYS_NETWORK -> openWindow(WinKind.Network)
            SYS_BIN -> message(
                "Recycle Bin",
                "The Recycle Bin is empty.\n\nDrag a shortcut onto it to remove the shortcut from the desktop.",
                MsgIcon.Info,
            )
            else -> apps.firstOrNull { it.id == id }?.let { launch(it) }
        }
    }

    fun launch(app: AppEntry) {
        closeMenus()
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

    // ------------------------------------------------------------------ Explorer (My Documents)

    /** The phone's shared storage, shown as C:\ */
    val storageRoot: File get() = Environment.getExternalStorageDirectory()

    var fileAccess by mutableStateOf(false)
        private set
    var explorerDir by mutableStateOf<File?>(null)
        private set
    var explorerEntries by mutableStateOf<List<File>>(emptyList())
        private set

    /** Re-checked whenever we come back to the front, e.g. after granting access in Settings. */
    /** Safe from any thread (the PC file transfer asks from its own). */
    fun hasFileAccess(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun refreshFileAccess() {
        fileAccess = hasFileAccess()
        if (fileAccess && windows.any { it.kind == WinKind.Explorer }) browse(explorerDir ?: storageRoot)
    }

    fun openExplorer() {
        closeMenus()
        refreshFileAccess()
        openWindow(WinKind.Explorer)
        if (fileAccess) browse(explorerDir ?: storageRoot)
    }

    fun requestFileAccess() {
        val pkg = Uri.parse("package:" + ctx.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            start(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg), "Explorer")
        } else {
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg), "Explorer")
        }
    }

    fun browse(dir: File) {
        explorerDir = dir
        viewModelScope.launch {
            explorerEntries = withContext(Dispatchers.IO) {
                (dir.listFiles()?.toList() ?: emptyList())
                    .filter { !it.name.startsWith(".") }
                    .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            }
        }
    }

    fun explorerUp() {
        val dir = explorerDir ?: return
        if (dir.absolutePath != storageRoot.absolutePath) dir.parentFile?.let { browse(it) }
    }

    /** "C:\Download\Music" style path for the address bar. */
    fun dosPath(dir: File?): String {
        val rel = dir?.absolutePath?.removePrefix(storageRoot.absolutePath)?.trim('/') ?: ""
        return "C:\\" + rel.replace('/', '\\')
    }

    private fun fileUri(f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    private fun mimeOf(f: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

    fun openFile(f: File) {
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(fileUri(f), mimeOf(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, "Open With"), f.name)
    }

    fun shareFile(f: File) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeOf(f))
            .putExtra(Intent.EXTRA_STREAM, fileUri(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, "Send To"), f.name)
    }

    /** Returns null when done, or what went wrong. */
    fun renameFile(f: File, newName: String): String? {
        val name = newName.trim()
        if (name.isEmpty()) return "You must type a file name."
        if (name.any { it in "/\\:*?\"<>|" }) return "A file name cannot contain any of these characters:\n/ \\ : * ? \" < > |"
        if (name == f.name) return null
        val target = File(f.parentFile, name)
        if (target.exists()) return "Cannot rename ${f.name}: a file with the name you specified already exists."
        if (!f.renameTo(target)) return "Cannot rename ${f.name}: access is denied."
        explorerDir?.let { browse(it) }
        return null
    }

    /** Deletes for good (folders with everything in them). Returns null when done, or what went wrong. */
    fun deleteFile(f: File): String? {
        val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
        explorerDir?.let { browse(it) }
        return if (ok) null else "Cannot delete ${f.name}: access is denied, or it is in use."
    }

    fun fileMenu(f: File): List<MenuEntry> = listOf(
        MenuItem("Open", bold = true) { closeMenus(); if (f.isDirectory) browse(f) else openFile(f) },
        MenuItem("Send To...") { closeMenus(); shareFile(f) },
        MenuSeparator,
        MenuItem("Delete") { closeMenus(); openWindow(WinKind.Delete(f.absolutePath)) },
        MenuItem("Rename") { closeMenus(); openWindow(WinKind.Rename(f.absolutePath)) },
        MenuSeparator,
        MenuItem("Properties") {
            val kind = if (f.isDirectory) "File Folder" else (f.extension.uppercase().ifEmpty { "No" } + " File")
            val size = if (f.isDirectory) "" else "Size:  ${f.length().asBytes()}\n"
            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(f.lastModified()))
            message(f.name, "Type:  $kind\nLocation:  ${dosPath(f.parentFile)}\n${size}Modified:  $date", MsgIcon.Info)
        },
    )

    fun openAndroidSettings() {
        closeMenus()
        start(Intent(Settings.ACTION_SETTINGS), "Control Panel")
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

    // ------------------------------------------------------------------ updates

    /** Build number of the newest APK on the website, once we've seen one newer than ours. */
    var latestVersionCode by mutableStateOf(0)
        private set
    /** null: idle; 0..100: downloading; 101: handing it to Android's installer. */
    var updateProgress by mutableStateOf<Int?>(null)
        private set
    private var lastUpdateCheck = 0L
    /** A version the user said "Later" to: not offered again, only newer ones. */
    private var declinedVersionCode = 0
    /** The user went to allow "Install unknown apps"; carry on when they come back. */
    private var installAfterPermission = false

    /**
     * Each time the launcher comes to the front, at most every 5 minutes: is there a newer APK on the
     * website? If the launcher installed the current copy itself, the update goes in silently;
     * otherwise the Windows Update box asks. [manual]: from Start > Settings > Windows Update...
     */
    fun checkForUpdate(manual: Boolean = false) {
        if (installAfterPermission && Updater.allowed(ctx)) {
            installAfterPermission = false
            installUpdate()
            return
        }
        if (!manual && BuildConfig.VERSION_NAME.endsWith("-dev")) return
        val now = System.currentTimeMillis()
        if (!manual && now - lastUpdateCheck < 5 * 60 * 1000L) return
        lastUpdateCheck = now
        if (manual) closeMenus()
        viewModelScope.launch {
            val latest = withContext(Dispatchers.IO) {
                try {
                    val conn = java.net.URL("$SITE_URL/version.json").openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 5000
                    conn.readTimeout = 5000
                    conn.useCaches = false
                    conn.setRequestProperty("Cache-Control", "no-cache")
                    conn.inputStream.bufferedReader().use { JSONObject(it.readText()).optInt("versionCode", 0) }
                } catch (e: Exception) {
                    -1
                }
            }
            when {
                latest > BuildConfig.VERSION_CODE && (manual || latest > declinedVersionCode) -> {
                    latestVersionCode = latest
                    if (!manual && updateProgress == null && Updater.canInstallSilently(ctx)) {
                        installUpdate(silent = true)
                    } else if (windows.none { it.kind == WinKind.Update }) {
                        openWindow(WinKind.Update)
                    }
                }
                !manual -> Unit
                latest < 0 -> message("Windows Update", "Could not reach the update server.\n\nCheck your connection and try again.", MsgIcon.Warning)
                else -> message("Windows Update", "You have the latest version of Win95 Launcher (${BuildConfig.VERSION_NAME}).", MsgIcon.Info)
            }
        }
    }

    fun declineUpdate() {
        declinedVersionCode = latestVersionCode
        windows.removeAll { it.kind == WinKind.Update }
    }

    /** Downloads the new APK and installs it over this one. The desktop and settings are kept. */
    fun installUpdate(silent: Boolean = false) {
        if (updateProgress != null) return
        if (!Updater.allowed(ctx)) {
            // Android needs "Install unknown apps" for the launcher once; checkForUpdate resumes after.
            installAfterPermission = true
            start(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + ctx.packageName)),
                "Windows Update",
            )
            return
        }
        Updater.onError = { why ->
            viewModelScope.launch {
                updateProgress = null
                message("Windows Update", "The update could not be installed.\n\n$why", MsgIcon.Error)
            }
        }
        updateProgress = 0
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val apk = Updater.download(ctx, "$SITE_URL/win95-launcher.apk") { pct ->
                        viewModelScope.launch { if (updateProgress in 0..100) updateProgress = pct }
                    }
                    updateProgress = 101
                    Updater.install(ctx, apk)
                }
                if (!silent) windows.removeAll { it.kind == WinKind.Update }
            } catch (e: Exception) {
                message("Windows Update", "The update could not be downloaded.\n\n${e.message ?: e.javaClass.simpleName}", MsgIcon.Error)
            } finally {
                updateProgress = null
            }
        }
    }

    fun makeDefaultHome() {
        closeMenus()
        windows.removeAll { it.kind == WinKind.SetHome }
        requestHomeRole?.invoke() ?: openHomeSettings()
    }

    private fun uninstall(app: AppEntry) {
        closeMenus()
        start(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.pkg}")), app.label)
    }

    private fun appInfo(app: AppEntry) {
        closeMenus()
        start(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${app.pkg}")),
            app.label,
        )
    }

    private fun start(intent: Intent, name: String): Boolean = try {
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
        windows.add(Win(nextWinId++, WinKind.Message(caption, text, icon)))
    }

    fun closeWindow(id: Int) {
        windows.removeAll { it.id == id }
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
        windows.clear()
        screen = ScreenMode.SafeToTurnOff
    }

    fun restart() {
        closeMenus()
        windows.clear()
        screen = ScreenMode.Booting
        viewModelScope.launch {
            delay(2600)
            if (screen == ScreenMode.Booting) screen = ScreenMode.Desktop
        }
    }

    fun dosMode() {
        closeMenus()
        windows.clear()
        screen = ScreenMode.Dos
    }

    fun wake() {
        screen = ScreenMode.Desktop
    }

    // ------------------------------------------------------------------ navigation

    fun onBack() {
        when {
            contextMenu != null -> contextMenu = null
            programsBarShown -> programsBarShown = false
            startOpen -> closeMenus()
            screen == ScreenMode.Booting -> Unit
            screen != ScreenMode.Desktop -> wake()
            else -> focusedId?.let { closeWindow(it) }
        }
    }

    fun onHomePressed() {
        closeMenus()
        programsBarShown = false
        selectedId = null
    }
}
