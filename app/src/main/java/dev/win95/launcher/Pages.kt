package dev.win95.launcher

import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.win95.launcher.ui.CELL_H_DP
import dev.win95.launcher.ui.CELL_W_DP
import dev.win95.launcher.widgets.DeskWidget
import dev.win95.launcher.widgets.WidgetGrid
import dev.win95.launcher.widgets.WidgetHost
import kotlin.math.ceil

private const val KEY_PAGES = "desktop_pages"
private const val KEY_WIDGETS = "desktop_widgets"

/** The desktop's pages and the widgets on them. Where the icons are stays with the view model. */
class Pages(private val vm: LauncherViewModel, context: Context, private val prefs: SharedPreferences) {
    val host = WidgetHost(context)

    var widgets by mutableStateOf(WidgetGrid.fromJson(prefs.getString(KEY_WIDGETS, null)))
        private set
    /** Pages asked for, so an empty one stays. */
    private var wanted by mutableIntStateOf(prefs.getInt(KEY_PAGES, 1))
    private var shownPage by mutableIntStateOf(0)

    val count: Int
        get() = maxOf(wanted, (vm.desktop.maxOfOrNull { it.page } ?: 0) + 1, (widgets.maxOfOrNull { it.page } ?: 0) + 1).coerceIn(1, MAX_PAGES)

    var current: Int
        get() = shownPage.coerceAtMost(count - 1)
        set(value) {
            shownPage = value.coerceIn(0, count - 1)
            vm.selectedId = null
        }

    private fun keep(pages: Int = wanted, list: List<DeskWidget> = widgets) {
        wanted = pages.coerceIn(1, MAX_PAGES)
        widgets = list
        prefs.edit().putInt(KEY_PAGES, wanted).putString(KEY_WIDGETS, WidgetGrid.toJson(widgets)).apply()
    }

    fun add() {
        if (count >= MAX_PAGES) return vm.message("Desktop", "There is room for $MAX_PAGES pages.")
        keep(pages = count + 1)
        current = count - 1
    }

    fun isEmpty(page: Int) = vm.desktop.none { it.page == page } && widgets.none { it.page == page }

    /** Takes an empty page away; the ones after it move up. */
    fun removeCurrent() {
        val page = current
        if (count < 2 || !isEmpty(page)) return
        val left = count - 1
        keep(pages = left, list = widgets.map { if (it.page > page) it.copy(page = it.page - 1) else it })
        vm.closeUpPages(page)
        current = page.coerceAtMost(left - 1)
    }

    /** The cells of [page] that widgets cover. */
    fun covered(page: Int, cols: Int, rows: Int): Set<Long> = WidgetGrid.covered(widgets, page, cols, rows)

    // ---- widgets

    fun label(w: DeskWidget): String = host.info(w.id)?.loadLabel(vm.packageManager) ?: "Widget"

    fun addWidget(provider: AppWidgetProviderInfo) {
        val density = vm.density
        val minWidth = provider.minWidth / density
        val minHeight = provider.minHeight / density
        host.add(provider) { id, info ->
            val (cols, rows) = vm.grid
            val w = ceil(minWidth / (CELL_W_DP * vm.iconScale)).toInt().coerceIn(1, cols)
            val h = ceil(minHeight / (CELL_H_DP * vm.iconScale)).toInt().coerceIn(1, rows)
            put(DeskWidget(id, current, 0, 0, w, h))
            Diag.d("widget added: ${info.provider.flattenToShortString()} ${w}x$h")
        }
    }

    /**
     * Puts a new widget on its page: in free cells if there are any; else over icons, which make way;
     * else, where other widgets leave no room, on a new page.
     */
    private fun put(widget: DeskWidget) {
        val (cols, rows) = vm.grid
        val icons = vm.desktop.filter { it.page == widget.page && it.col >= 0 }.mapTo(HashSet()) { DesktopGrid.cellKey(it.col, it.row) }
        val others = covered(widget.page, cols, rows)
        val spot = WidgetGrid.freeSpot(cols, rows, widget.w, widget.h, others + icons)
            ?: WidgetGrid.freeSpot(cols, rows, widget.w, widget.h, others)
        if (spot != null) {
            keep(list = widgets + widget.copy(col = spot.first, row = spot.second))
        } else {
            val page = count
            if (page >= MAX_PAGES) {
                host.remove(widget.id)
                return vm.message("Add Widget", "There is no room left on the desktop.", MsgIcon.Warning)
            }
            keep(pages = page + 1, list = widgets + widget.copy(page = page, col = 0, row = 0))
            current = page
        }
        vm.makeWayForWidgets()
    }

    fun remove(id: Int) {
        host.remove(id)
        keep(list = widgets.filter { it.id != id })
    }

    /** Moves or resizes to [to], if that hits no other widget. */
    private fun change(to: DeskWidget): Boolean {
        val (cols, rows) = vm.grid
        val fitted = WidgetGrid.fit(to, cols, rows)
        val others = WidgetGrid.covered(widgets, fitted.page, cols, rows, except = fitted.id)
        val spot = WidgetGrid.freeSpot(cols, rows, fitted.w, fitted.h, others, fitted.col, fitted.row) ?: return false
        val placed = fitted.copy(col = spot.first, row = spot.second)
        keep(list = widgets.map { if (it.id == to.id) placed else it })
        vm.makeWayForWidgets()
        return true
    }

    fun move(id: Int, col: Int, row: Int) {
        widgets.firstOrNull { it.id == id }?.let { change(it.copy(col = col, row = row)) }
    }

    fun menu(w: DeskWidget): List<MenuEntry> {
        val (cols, rows) = vm.grid
        val on = WidgetGrid.fit(w, cols, rows)
        fun resize(dw: Int, dh: Int) {
            if (!change(on.copy(w = on.w + dw, h = on.h + dh))) vm.message("Widget", "Another widget is in the way.")
        }
        return listOfNotNull(
            MenuItem("Wider", enabled = on.w < cols) { resize(1, 0) },
            MenuItem("Narrower", enabled = on.w > 1) { resize(-1, 0) },
            MenuItem("Taller", enabled = on.h < rows) { resize(0, 1) },
            MenuItem("Shorter", enabled = on.h > 1) { resize(0, -1) },
            MenuSeparator,
            if (count < 2) null else MenuItem("Move to Page", sub = (0 until count).map { p ->
                MenuItem("Page ${p + 1}", enabled = p != w.page) {
                    if (change(on.copy(page = p))) current = p else vm.message("Widget", "There is no room for it on that page.")
                }
            }) { },
            MenuItem("Remove") { remove(w.id) },
        )
    }
}
