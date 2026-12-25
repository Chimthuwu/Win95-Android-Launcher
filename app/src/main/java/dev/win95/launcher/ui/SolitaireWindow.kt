package dev.win95.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.games.Klondike
import dev.win95.launcher.games.Klondike.Pile

private val RANKS = listOf("A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")

/** Where everything sits on a board [width] x [height] pixels. */
private class Table(private val game: Klondike, width: Float, private val height: Float) {
    val gap = width * 0.015f
    val cardW = minOf((width - 8 * gap) / 7f, height / 4.6f)
    val cardH = cardW * 1.45f

    private fun column(i: Int) = gap + i * (cardW + gap)

    val stock = Rect(Offset(column(0), gap), Size(cardW, cardH))
    val waste = Rect(Offset(column(1), gap), Size(cardW, cardH))
    fun foundation(i: Int) = Rect(Offset(column(3 + i), gap), Size(cardW, cardH))
    private val top = gap * 3 + cardH

    /** The cards of a column, bottom to top; long columns are squeezed to stay on the board. */
    fun column(t: Int, empty: Boolean): List<Rect> {
        val cards = game.tableau[t]
        if (empty || cards.isEmpty()) return listOf(Rect(Offset(column(t), top), Size(cardW, cardH)))
        val hidden = game.down[t]
        val steps = cards.indices.map { if (it < hidden) 0.13f * cardH else 0.33f * cardH }.dropLast(1)
        val room = height - gap - top - cardH
        val squeeze = if (steps.sum() > room) room / steps.sum() else 1f
        var y = top
        return cards.indices.map { i ->
            Rect(Offset(column(t), y), Size(cardW, cardH)).also { y += (steps.getOrElse(i) { 0f }) * squeeze }
        }
    }

    /** The face-up cards under a finger: which pile, and how many cards would move. */
    fun pick(at: Offset): Pair<Pile, Int>? {
        if (game.waste.isNotEmpty() && waste.contains(at)) return Pile.Waste to 1
        for (f in 0 until 4) if (game.foundations[f].isNotEmpty() && foundation(f).contains(at)) return Pile.Foundation(f) to 1
        for (t in 0 until 7) {
            val rects = column(t, false)
            for (i in game.tableau[t].indices.reversed()) {
                if (rects[i].contains(at)) return if (i >= game.down[t]) Pile.Tableau(t) to (game.tableau[t].size - i) else null
            }
        }
        return null
    }

    /** The pile a dragged card was let go over. */
    fun target(at: Offset): Pile? {
        for (f in 0 until 4) if (foundation(f).inflate(gap).contains(at)) return Pile.Foundation(f)
        for (t in 0 until 7) {
            if (at.x in column(t) - gap..column(t) + cardW + gap && at.y >= top - cardH / 2) return Pile.Tableau(t)
        }
        return null
    }
}

private data class Drag(val from: Pile, val count: Int, val grab: Offset, val at: Offset)

/** Tap the stock to draw; tap a card to send it where it fits, or drag it there. */
@Composable
fun SolitaireContent(vm: LauncherViewModel) {
    val games = vm.games
    val game = games.solitaire
    var drag by remember { mutableStateOf<Drag?>(null) }
    // shorter in landscape, so the window still fits (long columns squeeze to match)
    val boardHeight = (LocalConfiguration.current.screenHeightDp - 200).coerceIn(180, 400).dp

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        W95Button(onClick = { games.newSolitaire() }, minWidth = 0.dp) { W95Text("Deal", size = 12.sp) }
        W95Button(onClick = { games.undoSolitaire() }, enabled = games.canUndo, minWidth = 0.dp) {
            W95Text("Undo", size = 12.sp, color = if (games.canUndo) W95.Black else W95.Shadow)
        }
        W95Button(onClick = { games.playSolitaire(game.finish()) }, minWidth = 0.dp) { W95Text("To piles", size = 12.sp) }
        W95Button(onClick = { games.newSolitaire(!game.drawThree) }, minWidth = 0.dp) {
            W95Text(if (game.drawThree) "Draw 3" else "Draw 1", size = 12.sp)
        }
    }
    Spacer(Modifier.height(6.dp))
    Canvas(
        Modifier
            .readAs("Solitaire table. It can't be played with a screen reader yet.")
            .fillMaxWidth()
            .height(boardHeight)
            .bevel(raised = false, fill = Color(0xFF008000))
            .clipToBounds()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val start = games.solitaire
                    val table = Table(start, size.width.toFloat(), size.height.toFloat())
                    val picked = table.pick(down.position)
                    val corner = picked?.let { (pile, count) ->
                        when (pile) {
                            Pile.Waste -> table.waste.topLeft
                            is Pile.Foundation -> table.foundation(pile.index).topLeft
                            is Pile.Tableau -> table.column(pile.index, false)[start.tableau[pile.index].size - count].topLeft
                        }
                    }
                    var moved = false
                    var at = down.position
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            break
                        }
                        at = change.position
                        if (!moved && (at - down.position).getDistance() > viewConfiguration.touchSlop) moved = true
                        if (change.positionChange() != Offset.Zero) change.consume()
                        if (moved && picked != null && corner != null) {
                            drag = Drag(picked.first, picked.second, down.position - corner, at)
                        }
                    }
                    drag = null
                    val now = games.solitaire
                    if (now != start) return@awaitEachGesture // the game changed under the finger
                    if (!moved) {
                        if (table.stock.contains(down.position)) games.playSolitaire(now.draw())
                        else if (picked != null) games.playSolitaire(now.auto(picked.first, picked.second))
                    } else if (picked != null && corner != null) {
                        // where the middle of the dragged card's top half ended up
                        val drop = at - (down.position - corner) + Offset(table.cardW / 2f, table.cardH / 4f)
                        table.target(drop)?.let { games.playSolitaire(now.move(picked.first, picked.second, it)) }
                    }
                }
            }
    ) {
        val table = Table(game, size.width, size.height)
        val held = drag
        // cards being dragged are left out of their pile
        fun left(pile: Pile) = game.cards(pile).size - if (held?.from == pile) held.count else 0

        if (game.stock.isEmpty()) {
            slot(table.stock)
            drawCircle(W95.White, table.cardW * 0.25f, table.stock.center, style = Stroke(2.dp.toPx()))
        } else {
            back(table.stock)
        }
        val wasteCount = left(Pile.Waste)
        if (wasteCount == 0) slot(table.waste) else face(table.waste, game.waste[wasteCount - 1])
        for (f in 0 until 4) {
            val n = left(Pile.Foundation(f))
            if (n == 0) {
                slot(table.foundation(f))
                label("A", table.foundation(f).center, table.cardW * 0.5f, Color(0x80FFFFFF))
            } else {
                face(table.foundation(f), game.foundations[f][n - 1])
            }
        }
        for (t in 0 until 7) {
            val n = left(Pile.Tableau(t))
            if (n == 0) {
                slot(table.column(t, true)[0])
                continue
            }
            val rects = table.column(t, false)
            for (i in 0 until n) {
                if (i < game.down[t]) back(rects[i]) else face(rects[i], game.tableau[t][i])
            }
        }
        if (held != null) {
            game.cards(held.from).takeLast(held.count).forEachIndexed { i, card ->
                face(Rect(held.at - held.grab + Offset(0f, i * table.cardH * 0.33f), Size(table.cardW, table.cardH)), card)
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    W95Text(if (game.won) "You win! Score ${game.score}. Tap Deal to play again." else "Score: ${game.score}", size = 13.sp)
}

private fun DrawScope.corner() = CornerRadius(4.dp.toPx())

private fun DrawScope.slot(r: Rect) = drawRoundRect(Color(0xFF00A000), r.topLeft, r.size, corner(), Stroke(2.dp.toPx()))

private fun DrawScope.back(r: Rect) {
    drawRoundRect(W95.White, r.topLeft, r.size, corner())
    val inset = r.width * 0.1f
    val inner = r.deflate(inset)
    drawRect(W95.Navy, inner.topLeft, inner.size)
    val step = inner.width / 4f
    for (i in 0..3) {
        var y = inner.top + step / 2
        while (y < inner.bottom - step / 2) {
            drawRect(Color(0xFF1084D0), Offset(inner.left + i * step + step * 0.3f, y), Size(step * 0.4f, step * 0.4f))
            y += step
        }
    }
    drawRoundRect(W95.Black, r.topLeft, r.size, corner(), Stroke(1.dp.toPx()))
}

private fun DrawScope.face(r: Rect, card: Int) {
    drawRoundRect(W95.White, r.topLeft, r.size, corner())
    drawRoundRect(W95.Black, r.topLeft, r.size, corner(), Stroke(1.dp.toPx()))
    val color = if (Klondike.red(card)) Color(0xFFD00000) else W95.Black
    val rank = RANKS[Klondike.rank(card)]
    // rank and small suit along the top, so they show in a fanned column; big suit below
    label(rank, Offset(r.left + r.width * 0.3f, r.top + r.width * 0.22f), r.width * 0.38f, color)
    pip(Klondike.suit(card), Offset(r.right - r.width * 0.23f, r.top + r.width * 0.22f), r.width * 0.3f, color)
    pip(Klondike.suit(card), Offset(r.center.x, r.top + r.height * 0.65f), r.width * 0.6f, color)
}

private fun DrawScope.label(text: String, center: Offset, height: Float, color: Color) {
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            this.color = color.toArgb()
            textSize = height
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.nativeCanvas.drawText(text, center.x, center.y - (paint.ascent() + paint.descent()) / 2f, paint)
    }
}

/** Clubs, diamonds, hearts, spades, drawn as shapes so every phone shows them the same. */
private fun DrawScope.pip(suit: Int, c: Offset, s: Float, color: Color) {
    fun at(x: Float, y: Float) = c + Offset(x * s, y * s)
    fun path(points: List<Offset>) = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (p in points.drop(1)) lineTo(p.x, p.y)
        close()
    }
    val stem = path(listOf(at(0f, 0f), at(0.17f, 0.5f), at(-0.17f, 0.5f)))
    when (suit) {
        0 -> {
            drawCircle(color, s * 0.23f, at(0f, -0.24f))
            drawCircle(color, s * 0.23f, at(-0.25f, 0.1f))
            drawCircle(color, s * 0.23f, at(0.25f, 0.1f))
            drawPath(stem, color)
        }
        1 -> drawPath(path(listOf(at(0f, -0.52f), at(0.4f, 0f), at(0f, 0.52f), at(-0.4f, 0f))), color)
        2 -> {
            drawCircle(color, s * 0.26f, at(-0.22f, -0.18f))
            drawCircle(color, s * 0.26f, at(0.22f, -0.18f))
            drawPath(path(listOf(at(-0.46f, -0.07f), at(0f, -0.2f), at(0.46f, -0.07f), at(0f, 0.48f))), color)
        }
        else -> {
            drawCircle(color, s * 0.24f, at(-0.23f, 0.08f))
            drawCircle(color, s * 0.24f, at(0.23f, 0.08f))
            drawPath(path(listOf(at(0f, -0.52f), at(0.45f, 0f), at(0f, 0.2f), at(-0.45f, 0f))), color)
            drawPath(stem, color)
        }
    }
}
