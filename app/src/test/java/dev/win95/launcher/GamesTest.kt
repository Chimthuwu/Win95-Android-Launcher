package dev.win95.launcher

import dev.win95.launcher.games.Klondike
import dev.win95.launcher.games.Klondike.Pile
import dev.win95.launcher.games.MineLevel
import dev.win95.launcher.games.MineStatus
import dev.win95.launcher.games.Minefield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class GamesTest {

    @Test fun theFirstTapIsAlwaysSafeAndOpensAnArea() {
        for (seed in 0 until 200) {
            for (level in MineLevel.entries) {
                val field = Minefield(level, Random(seed))
                val first = Random(seed).nextInt(field.size)
                field.reveal(first)
                assertFalse(field.isMine(first))
                assertEquals(0, field.count(first))
                assertEquals(level.mines, (0 until field.size).count { field.isMine(it) })
            }
        }
    }

    @Test fun openingEverySafeCellWinsAndAMineLoses() {
        val won = Minefield(MineLevel.Beginner, Random(1))
        won.reveal(0)
        for (i in 0 until won.size) if (!won.isMine(i)) won.reveal(i)
        assertEquals(MineStatus.Won, won.status)
        assertEquals(0, won.minesLeft)

        val lost = Minefield(MineLevel.Beginner, Random(1))
        lost.reveal(0)
        val mine = (0 until lost.size).first { lost.isMine(it) }
        lost.toggleFlag(mine)
        lost.reveal(mine)
        assertEquals("a flag protects the cell", MineStatus.Playing, lost.status)
        lost.toggleFlag(mine)
        lost.reveal(mine)
        assertEquals(MineStatus.Lost, lost.status)
        assertEquals(mine, lost.boom)
    }

    @Test fun aSatisfiedNumberUncoversItsNeighbours() {
        val field = Minefield(MineLevel.Beginner, Random(3))
        field.reveal(40)
        val number = (0 until field.size).first { i ->
            field.isOpen(i) && field.neighbours(i).any { !field.isOpen(it) && !field.isMine(it) }
        }
        field.neighbours(number).filter { field.isMine(it) }.forEach { field.toggleFlag(it) }
        field.reveal(number)
        assertTrue(field.neighbours(number).all { field.isOpen(it) || field.isFlag(it) })
        assertTrue(field.status != MineStatus.Lost)
    }

    @Test fun aSavedMinefieldComesBackAsItWas() {
        val field = Minefield(MineLevel.Intermediate, Random(5))
        field.reveal(100)
        field.toggleFlag((0 until field.size).first { !field.isOpen(it) })
        field.seconds = 42
        assertEquals(field.save(), Minefield.restore(field.save())!!.save())
        assertNull(Minefield.restore("nonsense"))
    }

    private fun card(suit: Int, rank: Int) = suit * 13 + rank

    private fun empty() = Klondike(emptyList(), emptyList(), List(4) { emptyList() }, List(7) { emptyList() }, List(7) { 0 }, false)

    @Test fun theDealHasEveryCardOnce() {
        val game = Klondike.deal(false, Random(7))
        assertEquals((1..7).toList(), game.tableau.map { it.size })
        assertEquals((0..6).toList(), game.down)
        assertEquals(24, game.stock.size)
        assertEquals((0 until 52).toList(), (game.stock + game.tableau.flatten()).sorted())
    }

    @Test fun drawingGoesRoundInTheSameOrder() {
        for (three in listOf(false, true)) {
            var game = Klondike.deal(three, Random(9))
            val stock = game.stock
            while (game.stock.isNotEmpty()) game = game.draw()
            assertEquals(stock.reversed(), game.waste)
            assertEquals(stock, game.draw().stock)
        }
    }

    @Test fun theRulesOfWhereCardsGo() {
        val redQueen = card(2, 11)
        val game = empty().copy(
            waste = listOf(card(0, 0)),
            tableau = listOf(listOf(card(1, 5), card(3, 12)), listOf(redQueen), emptyList(), emptyList(), emptyList(), emptyList(), emptyList()),
            down = listOf(1, 0, 0, 0, 0, 0, 0),
        )
        assertTrue("ace to a foundation", game.canMove(Pile.Waste, 1, Pile.Foundation(2)))
        assertFalse("only a king on an empty column", game.canMove(Pile.Tableau(1), 1, Pile.Tableau(2)))
        assertTrue("red queen on black king", game.canMove(Pile.Tableau(1), 1, Pile.Tableau(0)))
        assertFalse("face-down cards don't move", game.canMove(Pile.Tableau(0), 2, Pile.Tableau(2)))

        val moved = game.move(Pile.Tableau(0), 1, Pile.Tableau(2))!!
        assertEquals("the uncovered card turns over", 0, moved.down[0])
        assertEquals(5, moved.score)
        assertNull("a king already at the bottom stays put", moved.copy(waste = emptyList()).auto(Pile.Tableau(2), 1))
        assertNotNull(moved.auto(Pile.Waste, 1))
    }

    @Test fun sendingEverythingUpWinsAFinishedDeal() {
        val game = empty().copy(tableau = List(4) { s -> (12 downTo 0).map { card(s, it) } } + List(3) { emptyList() })
        assertTrue(game.finish().won)
    }

    @Test fun randomPlayNeverLosesOrCopiesACard() {
        val random = Random(11)
        val piles = listOf<Pile>(Pile.Waste) + (0 until 4).map { Pile.Foundation(it) } + (0 until 7).map { Pile.Tableau(it) }
        repeat(50) {
            var game = Klondike.deal(random.nextBoolean(), random)
            repeat(600) {
                val from = piles.random(random)
                game = if (random.nextInt(5) == 0) game.draw()
                else game.move(from, 1 + random.nextInt(3), piles.random(random)) ?: game.auto(from, 1) ?: game
            }
            val all = game.stock + game.waste + game.foundations.flatten() + game.tableau.flatten()
            assertEquals((0 until 52).toList(), all.sorted())
            assertEquals(game, Klondike.restore(game.save()))
        }
    }
}
