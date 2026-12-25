package dev.win95.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where desktop icons go: free cells, the nearest free cell, and carrying an arrangement across to
 * a grid of another size. Plain functions with no Android in them, so they're unit-tested
 * (app/src/test/.../DesktopGridTest.kt).
 */
object DesktopGrid {

    fun cellKey(col: Int, row: Int): Long = (col.toLong() shl 32) or (row.toLong() and 0xFFFFFFFFL)

    /** The first free cell, filling columns top to bottom from the left, or null if the grid is full. */
    fun firstFree(cols: Int, rows: Int, taken: Set<Long>): Pair<Int, Int>? {
        for (c in 0 until cols) for (r in 0 until rows) {
            if (cellKey(c, r) !in taken) return c to r
        }
        return null
    }

    /** The free cell closest to (col, row); (col, row) itself if the grid is full. */
    fun nearestFree(col: Int, row: Int, cols: Int, rows: Int, taken: Set<Long>): Pair<Int, Int> {
        var best: Pair<Int, Int>? = null
        var bestDist = Int.MAX_VALUE
        for (c in 0 until cols) for (r in 0 until rows) {
            if (cellKey(c, r) in taken) continue
            val d = abs(c - col) * abs(c - col) + abs(r - row) * abs(r - row)
            if (d < bestDist) {
                bestDist = d
                best = c to r
            }
        }
        return best ?: (col to row)
    }

    /**
     * [id] dropped on (col, row): onto an empty cell it simply moves; onto another icon the two trade
     * places (the other one goes where the dragged icon came from, or to the nearest free cell if the
     * dragged icon had no place). Returns the new slots, in the same order.
     */
    fun drop(slots: List<DesktopSlot>, id: String, col: Int, row: Int, cols: Int, rows: Int): List<DesktopSlot> {
        val from = slots.firstOrNull { it.id == id } ?: return slots
        if (from.col == col && from.row == row) return slots
        val occupant = slots.firstOrNull { it.id != id && it.col == col && it.row == row }
        return slots.map { s ->
            when {
                s.id == id -> DesktopSlot(id, col, row)
                s === occupant -> {
                    if (from.col in 0 until cols && from.row in 0 until rows) DesktopSlot(s.id, from.col, from.row)
                    else {
                        val taken = HashSet<Long>()
                        for (o in slots) if (o.id != s.id && o.col >= 0) taken.add(cellKey(o.col, o.row))
                        taken.add(cellKey(col, row))
                        val cell = nearestFree(col, row, cols, rows, taken)
                        if (cellKey(cell.first, cell.second) in taken) DesktopSlot(s.id, -1, -1) else DesktopSlot(s.id, cell.first, cell.second)
                    }
                }
                else -> s
            }
        }
    }

    /** [id] one cell further, trading places like [drop]; null at the edge of the grid. */
    fun step(slots: List<DesktopSlot>, id: String, dCol: Int, dRow: Int, cols: Int, rows: Int): List<DesktopSlot>? {
        val from = slots.firstOrNull { it.id == id } ?: return null
        val col = from.col + dCol
        val row = from.row + dRow
        if (col !in 0 until cols || row !in 0 until rows) return null
        return drop(slots, id, col, row, cols, rows)
    }

    /**
     * Moves [slots] from a prevCols x prevRows grid onto a cols x rows one. Icons get the place they
     * had last time this size was used ([saved]); others are mapped across proportionally, with icons
     * in the lower half kept the same distance from the bottom (so a bottom "dock" row stays at the
     * bottom). Hidden icons (col < 0) stay hidden. Returns the new slots, in the same order.
     */
    fun carry(
        slots: List<DesktopSlot>,
        prevCols: Int,
        prevRows: Int,
        cols: Int,
        rows: Int,
        saved: Map<String, Pair<Int, Int>>,
    ): List<DesktopSlot> {
        val taken = HashSet<Long>()
        val placed = HashMap<String, DesktopSlot>()
        for (s in slots) {
            val p = saved[s.id] ?: continue
            if (p.first in 0 until cols && p.second in 0 until rows && taken.add(cellKey(p.first, p.second))) {
                placed[s.id] = DesktopSlot(s.id, p.first, p.second)
            }
        }
        for (s in slots) {
            if (s.id in placed || s.col < 0) continue
            val c = if (prevCols <= 1) 0 else (s.col * (cols - 1).toFloat() / (prevCols - 1)).roundToInt()
            val r = if (s.row * 2 >= prevRows) rows - (prevRows - s.row) else s.row
            val cell = nearestFree(c.coerceIn(0, cols - 1), r.coerceIn(0, rows - 1), cols, rows, taken)
            if (taken.add(cellKey(cell.first, cell.second))) placed[s.id] = DesktopSlot(s.id, cell.first, cell.second)
        }
        // No room left on the new grid: hidden until there is (it gets its place back on the old size).
        return slots.map { placed[it.id] ?: if (it.col < 0) it else DesktopSlot(it.id, -1, -1) }
    }
}
