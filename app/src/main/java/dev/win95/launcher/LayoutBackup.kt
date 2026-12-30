package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.util.Base64
import kotlin.math.abs

/**
 * The desktop's layout as a file: what is on it, where, and how it is arranged. Nothing else goes
 * in: no pairing code or keys, no notes, files, recent programs, colours or lock screen.
 *
 * The file is one JSON object (README, "Layout backup files"):
 *
 *     format       "win95-launcher-layout"
 *     v            1
 *     created      "2026-12-26"
 *     grid         "4x7": the columns and rows that `desktop` is for
 *     desktop      [{id, col, row}]; -1, -1 is an icon without room
 *     layouts      {"9x3": {id: [col, row]}}: the arrangement for other screen sizes (landscape)
 *     folders      [{id, name, icon, items: [id]}]
 *     labels       {id: name}: names given to icons
 *     icons        {id: base64 picture}: pictures given to icons
 *     iconStyle, iconStyles {id: style}, iconScale, autoArrange
 *     quickLaunch  [id]
 *     names        {id: name}: what the programs are called, for phones that don't have them
 *
 * Ids: "sys:..." (built in), "folder:...", "app:package/activity", with "@serial" for a work profile.
 *
 * Anyone can hand you such a file, so [read] takes all of it or nothing, and nothing in it is ever
 * run, opened or installed: an id that isn't an installed program is only an icon that can't start.
 */
data class LayoutBackup(
    val created: String,
    val cols: Int,
    val rows: Int,
    val desktop: List<DesktopSlot>,
    val layouts: Map<String, Map<String, Pair<Int, Int>>> = emptyMap(),
    val folders: List<DesktopFolder> = emptyList(),
    val labels: Map<String, String> = emptyMap(),
    val icons: Map<String, String> = emptyMap(),
    val iconStyle: IconStyle = IconStyle.Win95,
    val iconStyles: Map<String, IconStyle> = emptyMap(),
    val iconScale: Float = 1f,
    val autoArrange: Boolean = false,
    val quickLaunch: List<String> = emptyList(),
    val names: Map<String, String> = emptyMap(),
) {
    val grid: String get() = "${cols}x$rows"

    /** Every icon the layout knows: on the desktop, in folders and in Quick Launch. */
    val ids: Set<String>
        get() = desktop.mapTo(LinkedHashSet()) { it.id }.apply { folders.forEach { addAll(it.items) }; addAll(quickLaunch) }

    /**
     * Only what belongs in a file: details of icons that aren't in the layout are left out (they may
     * name other programs), and small inconsistencies that a running launcher lives with are settled.
     */
    fun tidy(): LayoutBackup {
        val folders = folders.map { f -> f.copy(items = f.items.distinct()) }
        val seen = HashSet<Pair<Int, Long>>()
        val placed = desktop.distinctBy { it.id }.map { s ->
            if (s.col in 0 until cols && s.row in 0 until rows && seen.add(s.page to DesktopGrid.cellKey(s.col, s.row))) s else s.copy(col = -1, row = -1)
        }
        val all = placed + folders.filter { f -> placed.none { it.id == f.id } }.map { DesktopSlot(it.id, -1, -1) }
        val onDesktop = all.mapTo(HashSet()) { it.id }
        val out = copy(desktop = all, folders = folders, quickLaunch = quickLaunch.distinct())
        val known = out.ids
        val pageOf = all.associate { it.id to it.page }
        return out.copy(
            layouts = layouts.filterKeys { it != grid && parseGrid(it) != null }.mapValues { (key, m) ->
                val (c, r) = parseGrid(key)!!
                val used = HashSet<Pair<Int?, Long>>()
                m.filter { (id, p) -> id in onDesktop && p.first in 0 until c && p.second in 0 until r && used.add(pageOf[id] to DesktopGrid.cellKey(p.first, p.second)) }
            }.filterValues { it.isNotEmpty() },
            labels = labels.filterKeys { it in known },
            icons = icons.filterKeys { it in known },
            iconStyles = iconStyles.filterKeys { it in known },
            names = names.filterKeys { it in known }.mapValues { it.value.take(MAX_NAME) }.filterValues { it.isNotBlank() },
        )
    }

    /** The same layout on a phone (or with an icon size) whose grid is [cols] x [rows]. No icon is lost. */
    fun onGrid(cols: Int, rows: Int): LayoutBackup {
        if (cols == this.cols && rows == this.rows) return this
        // This one stays with its own size, for when that comes back.
        val kept = layouts + (grid to desktop.filter { it.col >= 0 }.associate { it.id to (it.col to it.row) })
        val key = "${cols}x$rows"
        return copy(
            cols = cols,
            rows = rows,
            desktop = DesktopGrid.carry(desktop, this.cols, this.rows, cols, rows, kept[key] ?: emptyMap()),
            layouts = kept - key,
        )
    }

    /**
     * A work profile's number differs from phone to phone. A work program that isn't [installed] under
     * its old number, but is under exactly one other, gets that one; the rest stay as they are.
     */
    fun matchWorkProfile(installed: Set<String>): LayoutBackup {
        val ids = ids
        val swap = HashMap<String, String>()
        for (id in ids) {
            if (AppIds.serialOf(id) < 0 || id in installed) continue
            val component = id.substringBeforeLast('@')
            val to = installed.filter { AppIds.serialOf(it) >= 0 && it.substringBeforeLast('@') == component }.singleOrNull() ?: continue
            if (to !in ids && to !in swap.values) swap[id] = to
        }
        if (swap.isEmpty()) return this
        fun to(id: String) = swap[id] ?: id
        return copy(
            desktop = desktop.map { it.copy(id = to(it.id)) },
            layouts = layouts.mapValues { (_, m) -> m.mapKeys { to(it.key) } },
            folders = folders.map { f -> f.copy(items = f.items.map(::to)) },
            labels = labels.mapKeys { to(it.key) },
            icons = icons.mapKeys { to(it.key) },
            iconStyles = iconStyles.mapKeys { to(it.key) },
            quickLaunch = quickLaunch.map(::to),
            names = names.mapKeys { to(it.key) },
        )
    }

    private fun toJson(): JSONObject = JSONObject()
        .put("format", FORMAT)
        // A file with more than one page is a newer kind: an older app must not put the pages on top of each other.
        .put("v", if (desktop.any { it.page > 0 }) PAGED else VERSION)
        .put("created", created)
        .put("grid", grid)
        .put("desktop", JSONArray().also { a -> desktop.forEach { a.put(JSONObject().put("id", it.id).put("col", it.col).put("row", it.row).apply { if (it.page > 0) put("page", it.page) }) } })
        .put("layouts", layoutsToJson(layouts))
        .put("folders", JSONArray().also { a ->
            folders.forEach { f ->
                a.put(JSONObject().put("id", f.id).put("name", f.name).put("icon", f.icon).put("items", JSONArray().also { i -> f.items.forEach { i.put(it) } }))
            }
        })
        .put("labels", JSONObject().also { o -> labels.forEach { (k, v) -> o.put(k, v) } })
        .put("icons", JSONObject().also { o -> icons.forEach { (k, v) -> o.put(k, v) } })
        .put("iconStyle", iconStyle.name)
        .put("iconStyles", JSONObject().also { o -> iconStyles.forEach { (k, v) -> o.put(k, v.name) } })
        .put("iconScale", iconScale.toDouble())
        .put("autoArrange", autoArrange)
        .put("quickLaunch", JSONArray().also { a -> quickLaunch.forEach { a.put(it) } })
        .put("names", JSONObject().also { o -> names.forEach { (k, v) -> o.put(k, v) } })

    /** Why a file can't be used, in words for a message box. */
    class Unusable(message: String) : Exception(message)

    companion object {
        const val FORMAT = "win95-launcher-layout"
        const val VERSION = 1
        /** The version of a file whose desktop has more than one page. */
        const val PAGED = 2
        /** Pictures are most of a file. */
        const val MAX_BYTES = 8 * 1024 * 1024
        private const val MAX_ICONS = 300
        private const val MAX_FOLDERS = 60
        private const val MAX_ID = 300
        private const val MAX_LABEL = 60
        private const val MAX_NAME = 100
        private const val MAX_PICTURE = 120_000
        private const val MAX_GRIDS = 60
        private const val MAX_SIDE = 99
        private val SYSTEM = setOf(SYS_COMPUTER, SYS_DOCS, SYS_BRIEFCASE, SYS_NETWORK, SYS_REMOTE, SYS_BIN)
        private val APP = Regex("app:[A-Za-z0-9_.]+/[^\\s/@]+(@[0-9]{1,18})?")
        private val FOLDER = Regex("folder:[A-Za-z0-9_-]{1,64}")
        private val GRID = Regex("([1-9][0-9]?)x([1-9][0-9]?)")

        fun layoutsToJson(layouts: Map<String, Map<String, Pair<Int, Int>>>) = JSONObject().also { j ->
            layouts.forEach { (grid, m) ->
                j.put(grid, JSONObject().also { g -> m.forEach { (id, p) -> g.put(id, JSONArray().put(p.first).put(p.second)) } })
            }
        }

        /** The file for [layout]. Throws [Unusable] rather than making one that couldn't be read again. */
        fun write(layout: LayoutBackup): String {
            val text = layout.tidy().toJson().toString(1)
            try {
                read(text)
            } catch (e: Unusable) {
                throw Unusable("This desktop can't be put in a file: " + e.message)
            }
            return text
        }

        fun parseGrid(text: String): Pair<Int, Int>? =
            GRID.matchEntire(text)?.let { it.groupValues[1].toInt() to it.groupValues[2].toInt() }

        /** Reads a file, checking everything. Throws [Unusable]. */
        fun read(text: String): LayoutBackup = try {
            if (text.length > MAX_BYTES) throw Unusable("it is too big.")
            parse(JSONObject(text))
        } catch (e: JSONException) {
            throw Unusable("it is damaged, or not a layout backup.")
        } catch (e: StackOverflowError) { // brackets in brackets, thousands deep
            throw Unusable("it is damaged, or not a layout backup.")
        }

        private fun bad(what: String): Nothing = throw Unusable("it is damaged ($what).")

        private fun text(v: Any?, what: String, max: Int): String =
            (v as? String)?.takeIf { it.isNotBlank() && it.length <= max } ?: bad(what)

        private fun whole(v: Any?, what: String): Int {
            val d = (v as? Number)?.toDouble() ?: bad(what)
            if (d != Math.rint(d) || abs(d) > 1_000_000) bad(what)
            return d.toInt()
        }

        private fun icon(v: Any?): String {
            val id = text(v, "an icon's id", MAX_ID)
            return if (id in SYSTEM || APP.matches(id) || FOLDER.matches(id)) id else bad("an icon's id")
        }

        private fun JSONArray.all(max: Int, what: String): List<Any?> = if (length() > max) bad(what) else (0 until length()).map { get(it) }

        private fun <T> JSONObject.each(max: Int, what: String, known: Set<String>, value: (Any?) -> T): Map<String, T> {
            if (length() > max) bad(what)
            return keys().asSequence().associateWith { id ->
                if (id !in known) bad(what)
                value(get(id))
            }
        }

        private fun style(v: Any?) = IconStyle.entries.firstOrNull { it.name == v } ?: bad("an icon style")

        /** Positions on one grid: inside it, one icon to a cell, or (-1, -1) where [hidden] is allowed. */
        private class Cells(val cols: Int, val rows: Int, val hidden: Boolean) {
            private val taken = HashSet<Pair<Int, Long>>()
            fun check(col: Int, row: Int, page: Int = 0) {
                if (hidden && col == -1 && row == -1) return
                if (col !in 0 until cols || row !in 0 until rows) bad("an icon is off the grid")
                if (!taken.add(page to DesktopGrid.cellKey(col, row))) bad("two icons in one place")
            }
        }

        private fun parse(o: JSONObject): LayoutBackup {
            if (o.opt("format") != FORMAT) throw Unusable("it is not a layout backup.")
            val v = whole(o.opt("v"), "its version")
            if (v > PAGED) throw Unusable("it was made by a newer version of Win95 Launcher.")
            if (v != VERSION && v != PAGED) bad("its version")
            val (cols, rows) = parseGrid(text(o.get("grid"), "its grid", 5)) ?: bad("its grid")

            val cells = Cells(cols, rows, hidden = true)
            val desktop = o.getJSONArray("desktop").all(MAX_ICONS, "too many icons").map {
                val s = it as? JSONObject ?: bad("an icon")
                val page = if (s.has("page")) whole(s.get("page"), "a page") else 0
                if (page !in 0 until MAX_PAGES) bad("a page")
                DesktopSlot(icon(s.get("id")), whole(s.get("col"), "a position"), whole(s.get("row"), "a position"), page).also { p -> cells.check(p.col, p.row, p.page) }
            }
            val onDesktop = desktop.mapTo(HashSet()) { it.id }
            if (onDesktop.size != desktop.size) bad("an icon is there twice")

            val folders = o.getJSONArray("folders").all(MAX_FOLDERS, "too many folders").map {
                val f = it as? JSONObject ?: bad("a folder")
                val items = f.getJSONArray("items").all(MAX_ICONS, "too many icons").map(::icon)
                if (items.any(::isFolderId) || items.toSet().size != items.size) bad("a folder's contents")
                val id = icon(f.get("id"))
                if (!isFolderId(id)) bad("a folder's id")
                DesktopFolder(id, text(f.get("name"), "a folder's name", MAX_LABEL), items, text(f.get("icon"), "a folder's icon", 40))
            }
            val folderIds = folders.mapTo(HashSet()) { it.id }
            if (folderIds.size != folders.size) bad("a folder is there twice")
            if (folderIds != onDesktop.filterTo(HashSet(), ::isFolderId)) bad("its folders don't match the desktop")

            val quick = o.getJSONArray("quickLaunch").all(ActiveDesktopConfig.MAX_QUICK, "Quick Launch").map(::icon)
            if (quick.any(::isFolderId) || quick.toSet().size != quick.size) bad("Quick Launch")

            val all = onDesktop + folders.flatMap { it.items } + quick
            val most = all.size

            val saved = o.getJSONObject("layouts")
            if (saved.length() > MAX_GRIDS) bad("too many screen sizes")
            val pageOf = desktop.associate { it.id to it.page }
            val layouts = saved.keys().asSequence().associateWith { key ->
                val (c, r) = parseGrid(key) ?: bad("a screen size")
                val on = Cells(c, r, hidden = false)
                saved.getJSONObject(key).each(MAX_ICONS, "an icon in another arrangement", onDesktop) { p ->
                    val a = p as? JSONArray ?: bad("a position")
                    if (a.length() != 2) bad("a position")
                    whole(a.get(0), "a position") to whole(a.get(1), "a position")
                }.also { m -> m.forEach { (id, at) -> on.check(at.first, at.second, pageOf.getValue(id)) } }
            }
            val scale = (o.get("iconScale") as? Number)?.toFloat() ?: bad("the icon size")
            return LayoutBackup(
                created = text(o.get("created"), "its date", 10).also { if (!Regex("\\d{4}-\\d\\d-\\d\\d").matches(it)) bad("its date") },
                cols = cols,
                rows = rows,
                desktop = desktop,
                layouts = layouts,
                folders = folders,
                labels = o.getJSONObject("labels").each(most, "a name", all) { text(it, "a name", MAX_LABEL) },
                icons = o.getJSONObject("icons").each(most, "a picture", all) {
                    text(it, "a picture", MAX_PICTURE).also { b64 ->
                        try {
                            Base64.getMimeDecoder().decode(b64)
                        } catch (_: IllegalArgumentException) {
                            bad("a picture")
                        }
                    }
                },
                iconStyle = style(o.get("iconStyle")),
                iconStyles = o.getJSONObject("iconStyles").each(most, "an icon style", all, ::style),
                iconScale = ICON_SCALES.firstOrNull { abs(it.second - scale) < 0.001f }?.second ?: bad("the icon size"),
                autoArrange = o.get("autoArrange") as? Boolean ?: bad("Auto Arrange"),
                quickLaunch = quick,
                names = o.getJSONObject("names").each(most, "a program's name", all) { text(it, "a program's name", MAX_NAME) },
            )
        }
    }
}
