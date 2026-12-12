package dev.win95.launcher.games

import kotlin.random.Random

/**
 * Klondike solitaire. A card is 0..51: suit = card / 13 (clubs, diamonds, hearts, spades),
 * rank = card % 13 (0 = ace). Each pile lists its cards bottom to top. No Android classes: unit-tested.
 */
data class Klondike(
    val stock: List<Int>,
    val waste: List<Int>,
    val foundations: List<List<Int>>,
    val tableau: List<List<Int>>,
    /** How many cards at the bottom of each tableau pile are face down. */
    val down: List<Int>,
    val drawThree: Boolean,
    val score: Int = 0,
) {
    sealed interface Pile {
        data object Waste : Pile
        data class Foundation(val index: Int) : Pile
        data class Tableau(val index: Int) : Pile
    }

    val won: Boolean get() = foundations.sumOf { it.size } == 52

    fun cards(pile: Pile): List<Int> = when (pile) {
        Pile.Waste -> waste
        is Pile.Foundation -> foundations[pile.index]
        is Pile.Tableau -> tableau[pile.index]
    }

    /** Turn cards from the stock; when it's empty, the waste goes back under. */
    fun draw(): Klondike {
        if (stock.isEmpty()) {
            if (waste.isEmpty()) return this
            return copy(stock = waste.reversed(), waste = emptyList(), score = maxOf(0, score - if (drawThree) 20 else 100))
        }
        val n = minOf(if (drawThree) 3 else 1, stock.size)
        return copy(stock = stock.dropLast(n), waste = waste + stock.takeLast(n).reversed())
    }

    /** May the top [count] cards of [from] go onto [to]? */
    fun canMove(from: Pile, count: Int, to: Pile): Boolean {
        val source = cards(from)
        if (from == to || count < 1 || count > source.size) return false
        if (count > 1 && (from !is Pile.Tableau || count > source.size - down[from.index])) return false
        if (from is Pile.Tableau && count > source.size - down[from.index]) return false
        val card = source[source.size - count]
        return when (to) {
            Pile.Waste -> false
            is Pile.Foundation -> {
                val top = foundations[to.index].lastOrNull()
                count == 1 && if (top == null) rank(card) == 0 else suit(card) == suit(top) && rank(card) == rank(top) + 1
            }
            is Pile.Tableau -> {
                val top = tableau[to.index].lastOrNull()
                if (top == null) rank(card) == 12 else red(card) != red(top) && rank(card) == rank(top) - 1
            }
        }
    }

    /** The new position, or null if the move isn't allowed. */
    fun move(from: Pile, count: Int, to: Pile): Klondike? {
        if (!canMove(from, count, to)) return null
        val moving = cards(from).takeLast(count)
        var next = with(from, cards(from).dropLast(count))
        next = next.with(to, next.cards(to) + moving)
        var points = when {
            to is Pile.Foundation -> 10
            from == Pile.Waste -> 5
            from is Pile.Foundation -> -15
            else -> 0
        }
        // turn over the card that was uncovered
        if (from is Pile.Tableau) {
            val left = next.tableau[from.index].size
            if (left > 0 && next.down[from.index] >= left) {
                next = next.copy(down = next.down.replaced(from.index, left - 1))
                points += 5
            }
        }
        return next.copy(score = maxOf(0, score + points))
    }

    private fun with(pile: Pile, cards: List<Int>): Klondike = when (pile) {
        Pile.Waste -> copy(waste = cards)
        is Pile.Foundation -> copy(foundations = foundations.replaced(pile.index, cards))
        is Pile.Tableau -> copy(tableau = tableau.replaced(pile.index, cards))
    }

    /** A tap: the best place for these cards (a foundation first, then another column), or null. */
    fun auto(from: Pile, count: Int): Klondike? {
        if (count == 1 && from !is Pile.Foundation) {
            for (f in 0 until 4) move(from, 1, Pile.Foundation(f))?.let { return it }
        }
        for (t in 0 until 7) {
            // moving a king that's already at the bottom of its column to an empty one achieves nothing
            if (from is Pile.Tableau && tableau[t].isEmpty() && count == tableau[from.index].size) continue
            move(from, count, Pile.Tableau(t))?.let { return it }
        }
        return null
    }

    /** Sends everything that can go up to the foundations. */
    fun finish(): Klondike {
        var game = this
        while (true) {
            val sources = listOf<Pile>(Pile.Waste) + (0 until 7).map { Pile.Tableau(it) }
            game = sources.firstNotNullOfOrNull { from ->
                (0 until 4).firstNotNullOfOrNull { game.move(from, 1, Pile.Foundation(it)) }
            } ?: return game
        }
    }

    fun save(): String = (
        listOf(if (drawThree) "3" else "1", score.toString(), down.joinToString(",")) +
            (listOf(stock, waste) + foundations + tableau).map { it.joinToString(",") }
        ).joinToString(";")

    companion object {
        fun suit(card: Int) = card / 13
        fun rank(card: Int) = card % 13
        fun red(card: Int) = suit(card) == 1 || suit(card) == 2

        private fun <T> List<T>.replaced(index: Int, value: T): List<T> = toMutableList().also { it[index] = value }

        fun deal(drawThree: Boolean, random: Random = Random.Default): Klondike {
            val deck = (0 until 52).shuffled(random)
            var at = 0
            val tableau = (0 until 7).map { n -> deck.subList(at, at + n + 1).toList().also { at += n + 1 } }
            return Klondike(deck.drop(at), emptyList(), List(4) { emptyList() }, tableau, List(7) { it }, drawThree)
        }

        fun restore(text: String): Klondike? {
            val p = text.split(";")
            if (p.size != 16) return null
            val piles = p.map { part -> if (part.isEmpty()) emptyList() else part.split(",").map { it.toIntOrNull() ?: return null } }
            val cards = piles.subList(3, 16)
            if (cards.flatten().sorted() != (0 until 52).toList()) return null
            val down = piles[2]
            if (down.size != 7 || (0 until 7).any { down[it] !in 0..cards[6 + it].size }) return null
            return Klondike(
                cards[0], cards[1], cards.subList(2, 6), cards.subList(6, 13), down,
                drawThree = p[0] == "3", score = p[1].toIntOrNull() ?: return null,
            )
        }
    }
}
