package dev.win95.launcher.games

import kotlin.random.Random

/** Board sizes. Expert is the classic 30x16 turned on its side, to suit a phone. */
enum class MineLevel(val label: String, val cols: Int, val rows: Int, val mines: Int) {
    Beginner("Beginner", 9, 9, 10),
    Intermediate("Intermediate", 16, 16, 40),
    Expert("Expert", 16, 30, 99),
}

enum class MineStatus { Ready, Playing, Won, Lost }

/** The rules of Minesweeper. Cells are numbered row by row. No Android classes: unit-tested. */
class Minefield(val level: MineLevel, private val random: Random = Random.Default) {
    val cols = level.cols
    val rows = level.rows
    val size = cols * rows

    private val mine = BooleanArray(size)
    private val open = BooleanArray(size)
    private val flag = BooleanArray(size)

    var status = MineStatus.Ready
        private set
    /** The mine that was stepped on. */
    var boom = -1
        private set
    var seconds = 0

    val over: Boolean get() = status == MineStatus.Won || status == MineStatus.Lost
    val minesLeft: Int get() = level.mines - flag.count { it }

    fun isMine(i: Int) = mine[i]
    fun isOpen(i: Int) = open[i]
    fun isFlag(i: Int) = flag[i]

    fun neighbours(i: Int): List<Int> {
        val c = i % cols
        val r = i / cols
        val out = ArrayList<Int>(8)
        for (dr in -1..1) {
            for (dc in -1..1) {
                if ((dr != 0 || dc != 0) && c + dc in 0 until cols && r + dr in 0 until rows) out.add((r + dr) * cols + c + dc)
            }
        }
        return out
    }

    fun count(i: Int): Int = neighbours(i).count { mine[it] }

    /** Mines go down on the first move, never on or around that cell, so it always opens an area. */
    private fun lay(first: Int) {
        val safe = neighbours(first).toHashSet().apply { add(first) }
        (0 until size).filter { it !in safe }.shuffled(random).take(level.mines).forEach { mine[it] = true }
        status = MineStatus.Playing
    }

    fun toggleFlag(i: Int) {
        if (!over && !open[i]) flag[i] = !flag[i]
    }

    /** Uncover a cell. On an open number whose flags are all placed, uncovers the rest around it. */
    fun reveal(i: Int) {
        if (over || flag[i]) return
        if (status == MineStatus.Ready) lay(i)
        if (open[i]) {
            val around = neighbours(i)
            if (around.count { flag[it] } != count(i)) return
            flood(around.filter { !open[it] && !flag[it] })
        } else {
            flood(listOf(i))
        }
        if (status == MineStatus.Playing && (0 until size).all { open[it] || mine[it] }) {
            status = MineStatus.Won
            for (j in 0 until size) if (mine[j]) flag[j] = true
        }
    }

    private fun flood(start: List<Int>) {
        val todo = ArrayDeque(start)
        while (todo.isNotEmpty()) {
            val i = todo.removeLast()
            if (open[i] || flag[i]) continue
            open[i] = true
            if (mine[i]) {
                status = MineStatus.Lost
                boom = i
                continue
            }
            if (count(i) == 0) todo.addAll(neighbours(i))
        }
    }

    fun save(): String = listOf(
        level.name,
        status.name,
        boom.toString(),
        seconds.toString(),
        (0 until size).joinToString("") { ((if (mine[it]) 1 else 0) + (if (open[it]) 2 else 0) + (if (flag[it]) 4 else 0)).toString() },
    ).joinToString(";")

    companion object {
        fun restore(text: String): Minefield? {
            val p = text.split(";")
            if (p.size != 5) return null
            val level = MineLevel.entries.firstOrNull { it.name == p[0] } ?: return null
            val f = Minefield(level)
            if (p[4].length != f.size) return null
            f.status = MineStatus.entries.firstOrNull { it.name == p[1] } ?: return null
            f.boom = p[2].toIntOrNull() ?: return null
            f.seconds = p[3].toIntOrNull() ?: return null
            for (i in 0 until f.size) {
                val bits = p[4][i].digitToIntOrNull() ?: return null
                f.mine[i] = bits and 1 != 0
                f.open[i] = bits and 2 != 0
                f.flag[i] = bits and 4 != 0
            }
            return f
        }
    }
}
