package dev.win95.launcher

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Where desktop icons go: free cells, the nearest free cell, and carrying an arrangement across to
 * a grid of another size. Plain functions with no Android in them, so they're unit-tested
 * (app/src/test/.../DesktopGridTest.kt).
 *
 * The rules work on one page of icons ([perPage] applies one to all of them). [blocked] cells are
 * under a widget: no icon goes there.
 */
object DesktopGrid {

    /** What Arrange Icons sorts by. */
    enum class Order { Name, Type, Date }

    /** An icon, as far as sorting goes. Built-in icons have a [system] rank and always come first. */
    data class Info(
        val label: String,
        val system: Int = -1,
        val folder: Boolean = false,
        val work: Boolean = false,
        /** When the program was installed; 0 if nobody knows (folders, work programs). */
        val installed: Long = 0,
    )

    /** [rule] applied to each page's icons by itself; the list keeps its order. */
    fun perPage(slots: List<DesktopSlot>, rule: (page: Int, List<DesktopSlot>) -> List<DesktopSlot>): List<DesktopSlot> {
        val done = slots.groupBy { it.page }.flatMap { (page, on) -> rule(page, on) }.associateBy { it.id }
        return slots.map { done.getValue(it.id) }
    }

    /**
     * Arrange Icons: every icon in order, from the top left down. By Type: folders, programs, work
     * programs. By Date: the newest program first, and after them what has no date. Ties go by name,
     * then id, so the same desktop always comes out the same.
     */
    fun arrange(slots: List<DesktopSlot>, order: Order, cols: Int, rows: Int, blocked: Set<Long> = emptySet(), info: (String) -> Info): List<DesktopSlot> {
        val known = slots.associate { it.id to info(it.id) }
        fun of(s: DesktopSlot) = known.getValue(s.id)
        val sorted = slots.sortedWith(
            compareBy<DesktopSlot> { of(it).system < 0 }
                .thenBy { of(it).system }
                .thenBy {
                    when (order) {
                        Order.Name -> 0L
                        Order.Type -> if (of(it).folder) 0L else if (of(it).work) 2L else 1L
                        Order.Date -> -of(it).installed
                    }
                }
                .thenBy { of(it).label.lowercase(java.util.Locale.ROOT) }
                .thenBy { of(it).label }
                .thenBy { it.id }
        )
        return flow(sorted, cols, rows, blocked)
    }

    /** Auto Arrange: closes the gaps, keeping the order the icons are in. Without a gap nothing moves. */
    fun compact(slots: List<DesktopSlot>, cols: Int, rows: Int, blocked: Set<Long> = emptySet()): List<DesktopSlot> {
        val at = flow(slots.filter { it.col >= 0 }.sortedWith(compareBy({ it.col }, { it.row })) + slots.filter { it.col < 0 }, cols, rows, blocked)
            .associateBy { it.id }
        return slots.map { at.getValue(it.id) }
    }

    /** One after the other, column by column; those without room are hidden, never dropped. */
    private fun flow(slots: List<DesktopSlot>, cols: Int, rows: Int, blocked: Set<Long>): List<DesktopSlot> {
        val free = (0 until cols).flatMap { c -> (0 until rows).map { r -> c to r } }.filter { cellKey(it.first, it.second) !in blocked }
        return slots.mapIndexed { i, s -> free.getOrNull(i)?.let { s.copy(col = it.first, row = it.second) } ?: s.copy(col = -1, row = -1) }
    }

    /** Line Up Icons: whatever is in a cell of its own stays; the rest goes to the nearest free one. */
    fun lineUp(slots: List<DesktopSlot>, cols: Int, rows: Int, blocked: Set<Long> = emptySet()): List<DesktopSlot> {
        val taken = HashSet<Long>(blocked)
        val stays = slots.filter { it.col in 0 until cols && it.row in 0 until rows && taken.add(cellKey(it.col, it.row)) }.mapTo(HashSet()) { it.id }
        return slots.map { s ->
            if (s.id in stays) return@map s
            val cell = if (s.col < 0 || s.row < 0) firstFree(cols, rows, taken) else nearestFree(s.col, s.row, cols, rows, taken)
            if (cell != null && taken.add(cellKey(cell.first, cell.second))) s.copy(col = cell.first, row = cell.second) else s.copy(col = -1, row = -1)
        }
    }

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
    fun drop(slots: List<DesktopSlot>, id: String, col: Int, row: Int, cols: Int, rows: Int, blocked: Set<Long> = emptySet()): List<DesktopSlot> {
        val from = slots.firstOrNull { it.id == id } ?: return slots
        if (from.col == col && from.row == row || cellKey(col, row) in blocked) return slots
        val occupant = slots.firstOrNull { it.id != id && it.page == from.page && it.col == col && it.row == row }
        return slots.map { s ->
            when {
                s.id == id -> s.copy(col = col, row = row)
                s === occupant -> {
                    if (from.col in 0 until cols && from.row in 0 until rows) s.copy(col = from.col, row = from.row)
                    else {
                        val taken = HashSet<Long>(blocked)
                        for (o in slots) if (o.id != s.id && o.page == from.page && o.col >= 0) taken.add(cellKey(o.col, o.row))
                        taken.add(cellKey(col, row))
                        val cell = nearestFree(col, row, cols, rows, taken)
                        if (cellKey(cell.first, cell.second) in taken) s.copy(col = -1, row = -1) else s.copy(col = cell.first, row = cell.second)
                    }
                }
                else -> s
            }
        }
    }

    /** [id] one cell further, trading places like [drop]; null at the edge of the grid. */
    fun step(slots: List<DesktopSlot>, id: String, dCol: Int, dRow: Int, cols: Int, rows: Int, blocked: Set<Long> = emptySet()): List<DesktopSlot>? {
        val from = slots.firstOrNull { it.id == id } ?: return null
        val col = from.col + dCol
        val row = from.row + dRow
        if (col !in 0 until cols || row !in 0 until rows || cellKey(col, row) in blocked) return null
        return drop(slots, id, col, row, cols, rows, blocked)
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
        blocked: (page: Int) -> Set<Long> = { emptySet() },
    ): List<DesktopSlot> = perPage(slots) { page, on -> carryPage(on, prevCols, prevRows, cols, rows, saved, blocked(page)) }

    private fun carryPage(
        slots: List<DesktopSlot>,
        prevCols: Int,
        prevRows: Int,
        cols: Int,
        rows: Int,
        saved: Map<String, Pair<Int, Int>>,
        blocked: Set<Long>,
    ): List<DesktopSlot> {
        val taken = HashSet<Long>(blocked)
        val placed = HashMap<String, DesktopSlot>()
        for (s in slots) {
            val p = saved[s.id] ?: continue
            if (p.first in 0 until cols && p.second in 0 until rows && taken.add(cellKey(p.first, p.second))) {
                placed[s.id] = s.copy(col = p.first, row = p.second)
            }
        }
        for (s in slots) {
            if (s.id in placed || s.col < 0) continue
            val c = if (prevCols <= 1) 0 else (s.col * (cols - 1).toFloat() / (prevCols - 1)).roundToInt()
            val r = if (s.row * 2 >= prevRows) rows - (prevRows - s.row) else s.row
            val cell = nearestFree(c.coerceIn(0, cols - 1), r.coerceIn(0, rows - 1), cols, rows, taken)
            if (taken.add(cellKey(cell.first, cell.second))) placed[s.id] = s.copy(col = cell.first, row = cell.second)
        }
        // No room left on the new grid: hidden until there is (it gets its place back on the old size).
        return slots.map { placed[it.id] ?: if (it.col < 0) it else it.copy(col = -1, row = -1) }
    }
}
