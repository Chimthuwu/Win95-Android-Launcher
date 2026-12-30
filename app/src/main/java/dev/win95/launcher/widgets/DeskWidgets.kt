package dev.win95.launcher.widgets

import dev.win95.launcher.DesktopGrid
import dev.win95.launcher.MAX_PAGES
import org.json.JSONArray
import org.json.JSONObject

/**
 * An Android widget on the desktop: [id] is Android's number for it, and it covers [w] x [h] cells
 * of a page, from (col, row). Widgets belong to this phone: they aren't in layout backups.
 */
data class DeskWidget(val id: Int, val page: Int, val col: Int, val row: Int, val w: Int, val h: Int)

/** Where widgets go. Plain functions, tested in WidgetGridTest. */
object WidgetGrid {

    /** The widget as it is drawn on a cols x rows grid: cut down and moved in until it fits. */
    fun fit(w: DeskWidget, cols: Int, rows: Int): DeskWidget {
        val wide = w.w.coerceIn(1, cols)
        val tall = w.h.coerceIn(1, rows)
        return w.copy(w = wide, h = tall, col = w.col.coerceIn(0, cols - wide), row = w.row.coerceIn(0, rows - tall))
    }

    fun cells(w: DeskWidget): List<Long> = (w.col until w.col + w.w).flatMap { c -> (w.row until w.row + w.h).map { r -> DesktopGrid.cellKey(c, r) } }

    /** The cells under the widgets of [page]. */
    fun covered(widgets: List<DeskWidget>, page: Int, cols: Int, rows: Int, except: Int = -1): Set<Long> =
        widgets.filter { it.page == page && it.id != except }.flatMapTo(HashSet()) { cells(fit(it, cols, rows)) }

    /** The top left corner nearest (col, row) where a [w] x [h] rectangle misses [taken], or null. */
    fun freeSpot(cols: Int, rows: Int, w: Int, h: Int, taken: Set<Long>, col: Int = 0, row: Int = 0): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var distance = Int.MAX_VALUE
        for (r in 0..rows - h) for (c in 0..cols - w) {
            if (cells(DeskWidget(0, 0, c, r, w, h)).any { it in taken }) continue
            val d = (c - col) * (c - col) + (r - row) * (r - row)
            if (d < distance) {
                distance = d
                best = c to r
            }
        }
        return best
    }

    fun toJson(widgets: List<DeskWidget>): String = JSONArray().also { a ->
        widgets.forEach { a.put(JSONObject().put("id", it.id).put("page", it.page).put("col", it.col).put("row", it.row).put("w", it.w).put("h", it.h)) }
    }.toString()

    fun fromJson(text: String?): List<DeskWidget> = try {
        val a = JSONArray(text ?: "[]")
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            DeskWidget(
                o.getInt("id"), o.getInt("page").coerceIn(0, MAX_PAGES - 1),
                o.getInt("col").coerceIn(0, 99), o.getInt("row").coerceIn(0, 99),
                o.getInt("w").coerceIn(1, 99), o.getInt("h").coerceIn(1, 99),
            )
        }.distinctBy { it.id }
    } catch (_: org.json.JSONException) {
        emptyList()
    }
}
