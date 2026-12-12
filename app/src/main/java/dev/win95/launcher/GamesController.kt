package dev.win95.launcher

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.win95.launcher.games.Klondike
import dev.win95.launcher.games.MineLevel
import dev.win95.launcher.games.MineStatus
import dev.win95.launcher.games.Minefield

private const val KEY_MINES = "game_mines"
private const val KEY_SOLITAIRE = "game_solitaire"
private const val KEY_BEST = "game_mines_best_"
private const val UNDO_LIMIT = 200

/** The games in progress. Saved after every move, so closing the window or the phone loses nothing. */
class GamesController(private val prefs: SharedPreferences) {

    var minefield = prefs.getString(KEY_MINES, null)?.let { Minefield.restore(it) } ?: Minefield(MineLevel.Beginner)
        private set
    /** Bumped on every change to [minefield], which is mutable, so the board redraws. */
    var mineVersion by mutableIntStateOf(0)
        private set

    fun newMines(level: MineLevel = minefield.level) {
        minefield = Minefield(level)
        changedMines()
    }

    fun playMine(cell: Int, flag: Boolean) {
        val field = minefield
        val before = field.status
        if (flag && !field.isOpen(cell)) field.toggleFlag(cell) else field.reveal(cell)
        if (before != MineStatus.Won && field.status == MineStatus.Won) {
            val best = bestSeconds(field.level)
            if (best == null || field.seconds < best) prefs.edit().putInt(KEY_BEST + field.level.name, field.seconds).apply()
        }
        changedMines()
    }

    /** Called once a second while the board is on screen, so the clock only runs while you can see it. */
    fun tickMines() {
        if (minefield.status == MineStatus.Playing && minefield.seconds < 999) {
            minefield.seconds++
            changedMines()
        }
    }

    fun bestSeconds(level: MineLevel): Int? = prefs.getInt(KEY_BEST + level.name, -1).takeIf { it >= 0 }

    private fun changedMines() {
        mineVersion++
        prefs.edit().putString(KEY_MINES, minefield.save()).apply()
    }

    var solitaire by mutableStateOf(prefs.getString(KEY_SOLITAIRE, null)?.let { Klondike.restore(it) } ?: Klondike.deal(false))
        private set
    private val history = ArrayList<Klondike>()
    var canUndo by mutableStateOf(false)
        private set

    fun newSolitaire(drawThree: Boolean = solitaire.drawThree) {
        history.clear()
        canUndo = false
        show(Klondike.deal(drawThree))
    }

    fun playSolitaire(next: Klondike?) {
        if (next == null || next == solitaire) return
        history.add(solitaire)
        if (history.size > UNDO_LIMIT) history.removeAt(0)
        canUndo = true
        show(next)
    }

    fun undoSolitaire() {
        val last = history.removeLastOrNull() ?: return
        canUndo = history.isNotEmpty()
        show(last)
    }

    private fun show(game: Klondike) {
        solitaire = game
        prefs.edit().putString(KEY_SOLITAIRE, game.save()).apply()
    }
}
