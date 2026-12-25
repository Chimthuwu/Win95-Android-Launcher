package dev.win95.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.games.MineLevel
import dev.win95.launcher.games.MineStatus
import dev.win95.launcher.games.Minefield
import kotlinx.coroutines.delay

private val CELL = 30.dp
private val NUMBER_COLORS = listOf(
    Color(0xFF0000FF), Color(0xFF008000), Color(0xFFFF0000), Color(0xFF000080),
    Color(0xFF800000), Color(0xFF008080), Color(0xFF000000), Color(0xFF808080),
)

/** Tap to uncover, press and hold to flag (or switch Flag on and tap). */
@Composable
fun MinesweeperContent(vm: LauncherViewModel) {
    val games = vm.games
    var flagging by remember { mutableStateOf(false) }
    val version = games.mineVersion
    val field = games.minefield
    // shorter in landscape, so the window still fits (the board scrolls)
    val boardMax = (LocalConfiguration.current.screenHeightDp - 250).coerceIn(120, 340).dp

    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            games.tickMines()
        }
    }

    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
        for (level in MineLevel.entries) {
            W95Button(onClick = { games.newMines(level) }, isDefault = field.level == level, chosen = field.level == level, minWidth = 0.dp) {
                W95Text(level.label, size = 12.sp)
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(
        Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Counter("mines left", field.minesLeft)
        W95Button(onClick = { games.newMines() }, minWidth = 40.dp, name = "New game") { Face(field.status) }
        W95Button(onClick = { flagging = !flagging }, isDefault = flagging, minWidth = 40.dp) {
            W95Text(if (flagging) "Flag: ON" else "Flag: off", size = 12.sp, bold = flagging)
        }
        Counter("seconds", field.seconds)
    }
    Spacer(Modifier.height(6.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .heightIn(max = boardMax)
            .bevel(raised = false)
            .horizontalScroll(rememberScrollState())
            .verticalScroll(rememberScrollState())
    ) {
        Canvas(
            Modifier
                .size(CELL * field.cols, CELL * field.rows)
                .readAs("Minesweeper board. It can't be played with a screen reader yet.")
                .pointerInput(field) {
                    val cellAt = { at: Offset ->
                        val c = (at.x / CELL.toPx()).toInt().coerceIn(0, field.cols - 1)
                        val r = (at.y / CELL.toPx()).toInt().coerceIn(0, field.rows - 1)
                        r * field.cols + c
                    }
                    detectTapGestures(
                        onTap = { games.playMine(cellAt(it), flagging) },
                        onLongPress = { games.playMine(cellAt(it), !flagging) },
                    )
                }
        ) {
            version.let { } // redraw after every move
            val s = CELL.toPx()
            for (i in 0 until field.size) {
                translate((i % field.cols) * s, (i / field.cols) * s) { cell(field, i, s) }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    val best = games.bestSeconds(field.level)?.let { "Best ${field.level.label}: ${it}s" } ?: "No best time yet"
    W95Text(
        when (field.status) {
            MineStatus.Won -> "You win! ${field.seconds} seconds."
            MineStatus.Lost -> "Boom. Tap the face to try again."
            else -> best
        },
        size = 13.sp,
    )
}

@Composable
private fun Counter(name: String, value: Int) {
    Box(Modifier.readAs("$value $name").background(Color.Black).padding(horizontal = 6.dp, vertical = 2.dp)) {
        W95Text(value.coerceIn(-99, 999).toString().padStart(3, '0'), size = 20.sp, bold = true, color = Color.Red)
    }
}

@Composable
private fun Face(status: MineStatus) {
    Canvas(Modifier.size(22.dp)) {
        val r = size.minDimension / 2f
        val line = r * 0.13f
        drawCircle(Color.Yellow, r)
        drawCircle(Color.Black, r, style = Stroke(line))
        for (side in listOf(-1f, 1f)) {
            val eye = center + Offset(side * r * 0.35f, -r * 0.25f)
            if (status == MineStatus.Lost) {
                val d = r * 0.14f
                drawLine(Color.Black, eye + Offset(-d, -d), eye + Offset(d, d), line)
                drawLine(Color.Black, eye + Offset(d, -d), eye + Offset(-d, d), line)
            } else {
                drawCircle(Color.Black, r * (if (status == MineStatus.Won) 0.2f else 0.12f), eye)
            }
        }
        // smile, or a frown after stepping on a mine
        val frown = status == MineStatus.Lost
        drawArc(
            Color.Black,
            startAngle = if (frown) 210f else 30f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = Offset(r * 0.45f, if (frown) r * 1.25f else r * 0.45f),
            size = Size(r * 1.1f, r * 1.1f),
            style = Stroke(line),
        )
    }
}

private fun DrawScope.cell(field: Minefield, i: Int, s: Float) {
    val lost = field.status == MineStatus.Lost
    val showMine = lost && field.isMine(i) && !field.isFlag(i)
    if (field.isOpen(i) || showMine) {
        drawRect(if (i == field.boom) Color.Red else W95.Face, size = Size(s, s))
        drawRect(W95.Shadow, size = Size(s, 1.dp.toPx()))
        drawRect(W95.Shadow, size = Size(1.dp.toPx(), s))
        if (field.isMine(i)) {
            mine(s)
        } else {
            val n = field.count(i)
            if (n > 0) number(n, s)
        }
        return
    }
    drawRect(W95.Face, size = Size(s, s))
    val t = 2.dp.toPx()
    drawRect(W95.White, size = Size(s - t, t))
    drawRect(W95.White, size = Size(t, s - t))
    drawRect(W95.Shadow, Offset(0f, s - t), Size(s, t))
    drawRect(W95.Shadow, Offset(s - t, 0f), Size(t, s))
    if (field.isFlag(i)) {
        drawRect(W95.Black, Offset(s * 0.52f, s * 0.22f), Size(s * 0.07f, s * 0.52f))
        drawRect(W95.Black, Offset(s * 0.34f, s * 0.72f), Size(s * 0.44f, s * 0.1f))
        val cloth = Path().apply {
            moveTo(s * 0.55f, s * 0.2f)
            lineTo(s * 0.24f, s * 0.34f)
            lineTo(s * 0.55f, s * 0.48f)
            close()
        }
        drawPath(cloth, Color.Red)
        if (lost && !field.isMine(i)) { // flagged the wrong square
            drawLine(W95.Black, Offset(s * 0.15f, s * 0.15f), Offset(s * 0.85f, s * 0.85f), t)
            drawLine(W95.Black, Offset(s * 0.85f, s * 0.15f), Offset(s * 0.15f, s * 0.85f), t)
        }
    }
}

private fun DrawScope.mine(s: Float) {
    val mid = Offset(s / 2f, s / 2f)
    val w = s * 0.07f
    drawLine(W95.Black, Offset(s * 0.14f, mid.y), Offset(s * 0.86f, mid.y), w)
    drawLine(W95.Black, Offset(mid.x, s * 0.14f), Offset(mid.x, s * 0.86f), w)
    drawLine(W95.Black, Offset(s * 0.25f, s * 0.25f), Offset(s * 0.75f, s * 0.75f), w)
    drawLine(W95.Black, Offset(s * 0.75f, s * 0.25f), Offset(s * 0.25f, s * 0.75f), w)
    drawCircle(W95.Black, s * 0.24f, mid)
    drawCircle(W95.White, s * 0.07f, Offset(s * 0.43f, s * 0.43f))
}

private fun DrawScope.number(n: Int, s: Float) {
    drawIntoCanvas { canvas ->
        val paint = android.graphics.Paint().apply {
            isAntiAlias = true
            color = NUMBER_COLORS[n - 1].toArgb()
            textSize = s * 0.68f
            textAlign = android.graphics.Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.nativeCanvas.drawText(n.toString(), s / 2f, s / 2f - (paint.ascent() + paint.descent()) / 2f, paint)
    }
}
