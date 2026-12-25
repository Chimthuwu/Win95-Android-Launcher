package dev.win95.launcher.ui

import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.R
import dev.win95.launcher.Transfer
import dev.win95.launcher.TransferKind
import dev.win95.launcher.TransferPhase
import dev.win95.launcher.timeLeftWords
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

private val BRIEFCASE = ResArt(R.drawable.w95_folder_briefcase)

/** The sheet of paper that flies across, flat and caught by the wind. */
private val SHEETS = listOf(
    PixelArt(
        listOf(
            "................", "...kkkkkkkk.....", "...kwwwwwwkk....", "...kwddddwkwk...", "...kwwwwwwkkkk..", "...kwddddwwwwk..",
            "...kwwwwwwwwwk..", "...kwddddddwwk..", "...kwwwwwwwwwk..", "...kwddddddwwk..", "...kwwwwwwwwwk..", "...kwddddwwwwk..",
            "...kwwwwwwwwwk..", "...kkkkkkkkkkk..", "................", "................",
        )
    ),
    PixelArt(
        listOf(
            "................", "................", "......kkkkkkkk..", ".....kwwwwwwkk..", ".....kwddddwwk..", "....kwwwwwwwk...",
            "....kwddddwwk...", "...kwwwwwwwk....", "...kwddddwwk....", "..kwwwwwwwk.....", "..kwwwwwwwk.....", "..kkkkkkkkk.....",
            "................", "................", "................", "................",
        )
    ),
)

/**
 * The Copying... window, after the one Windows 95 shows: paper flying from one side to the other, what
 * is being copied, and a bar of blue blocks. It only looks at the operation: closing it stops nothing.
 */
@Composable
fun CopyingContent(vm: LauncherViewModel, id: String, close: () -> Unit) {
    val t = vm.copying[id]
    if (t == null) { // long finished and forgotten
        LaunchedEffect(id) { close() }
        return
    }
    // Bytes that stay away bring no news, so look at the clock as well.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(t.active) {
        while (t.active) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    val moving = t.moving(maxOf(now, t.touchedAt))
    val searching = t.active && t.fraction == null && t.phase != TransferPhase.Waiting && !t.cancelling
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(moving || searching) {
        while (moving || searching) {
            delay(80)
            withInfiniteAnimationFrameMillis { } // stands still while the launcher isn't on the screen
            frame++
        }
    }
    Announce(t.spoken)
    Column {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
            FlyingPaper(t, frame, moving)
            Spacer(Modifier.height(10.dp))
            if (t.active) {
                W95Text(if (t.cancelling) "Cancelling..." else t.doing, size = 13.sp, maxLines = 2)
                W95Text(t.name.substringAfterLast('/'), size = 14.sp, bold = true, maxLines = 1)
                fromTo(t)?.let { W95Text(it, size = 13.sp, maxLines = 2) }
            } else {
                W95Text(t.result, size = 14.sp, maxLines = 10)
            }
            Spacer(Modifier.height(8.dp))
            BlockBar(t, frame)
            Spacer(Modifier.height(6.dp))
            amounts(t)?.let { W95Text(it, size = 13.sp, maxLines = 2) }
            if (t.active) {
                // Keeps its line, so the window doesn't jump when the time is known.
                W95Text(t.secondsLeft(maxOf(now, t.touchedAt))?.let(::timeLeftWords) ?: if (t.phase == TransferPhase.Transferring && !moving && !t.cancelling) "Waiting for more..." else "", size = 13.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            if (t.active) {
                if (t.canCancel) W95Button(onClick = { vm.copying.cancel(id) }, enabled = !t.cancelling) { W95Text("Cancel") }
                else W95Button(onClick = close, name = "Hide this window") { W95Text("Hide") }
            } else {
                W95Button(onClick = close, isDefault = true) { W95Text("Close") }
            }
        }
    }
}

private fun fromTo(t: Transfer): String? = when {
    t.phase == TransferPhase.Preparing || t.phase == TransferPhase.Waiting -> null
    t.kind == TransferKind.Sync -> null // said above it already
    t.place.isEmpty() -> "From the Win95 Launcher website"
    t.toPhone -> "From the PC to '${t.place}'"
    else -> "From '${t.place}' to the PC"
}

internal fun amounts(t: Transfer): String? {
    if (t.phase == TransferPhase.Waiting || t.phase == TransferPhase.Preparing) return null
    val total = t.totalBytes
    val size = if (total != null && total > 0) "${sizeText(t.bytes)} of ${sizeText(total)}" else if (t.bytes > 0) sizeText(t.bytes) else null
    val n = t.totalFiles
    val files = when {
        n == null -> if (t.files > 0) "${t.files} file(s) done" else null
        n > 1 -> "${t.files} of $n files, ${n - t.files} to go"
        else -> null
    }
    return listOfNotNull(files, size).joinToString("\n").ifEmpty { null }
}

@Composable
private fun FlyingPaper(t: Transfer, frame: Int, moving: Boolean) {
    val phone = when (t.kind) {
        TransferKind.Sync -> BRIEFCASE
        TransferKind.App -> if (t.toPhone) Art.fileApk else Art.folder
        TransferKind.Files -> Art.folder
    }
    val from = if (t.toPhone) Art.computer else phone
    val to = if (t.toPhone) phone else Art.computer
    // Decoration: the words below say the same.
    Box(Modifier.fillMaxWidth().height(64.dp).unread()) {
        PixelIcon(from, 40.dp, Modifier.align(Alignment.BottomStart).padding(start = 20.dp).width(60.dp))
        PixelIcon(to, 40.dp, Modifier.align(Alignment.BottomEnd).padding(end = 20.dp).width(60.dp))
        if (moving) {
            Canvas(Modifier.fillMaxSize()) {
                val s = 26.dp.toPx()
                val x0 = 40.dp.toPx()
                val x1 = size.width - 40.dp.toPx() - s
                for (k in 0 until 3) {
                    val p = ((frame + k * STEPS / 3) % STEPS) / STEPS.toFloat()
                    val x = x0 + (x1 - x0) * p
                    val y = (size.height - s) * (1f - sin(p * PI).toFloat() * 0.95f)
                    drawImage(
                        SHEETS[(frame / 3 + k) % 2].image,
                        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
                        dstSize = IntSize(s.roundToInt(), s.roundToInt()),
                        filterQuality = FilterQuality.None,
                    )
                }
            }
        }
    }
}

private const val STEPS = 24

/** Blue blocks; with nothing to go by, a few of them wander along. */
@Composable
private fun BlockBar(t: Transfer, frame: Int) {
    val color = LocalW95Theme.current.highlight
    val f = t.fraction
    val busy = t.active && f == null && t.phase != TransferPhase.Waiting
    Canvas(
        Modifier.fillMaxWidth().height(22.dp).clearAndSetSemantics {
            contentDescription = "Progress"
            if (f != null) {
                // In steps, so it isn't read out all the time.
                val pct = if (f >= 1f) 100 else (f * 20).toInt() * 5
                progressBarRangeInfo = ProgressBarRangeInfo(pct / 100f, 0f..1f)
                stateDescription = "$pct percent"
            } else if (busy) {
                progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
                stateDescription = "Busy"
            }
        }.bevel(raised = false, thin = true, fill = W95.White).padding(3.dp)
    ) {
        val w = 9.dp.toPx()
        val step = w + 2.dp.toPx()
        val n = floor((size.width + 2.dp.toPx()) / step).toInt().coerceAtLeast(1)
        fun block(i: Int) = drawRect(color, Offset(i * step, 0f), Size(w, size.height))
        if (f != null) {
            val done = if (f >= 1f) n else (f * n).toInt().coerceAtLeast(if (f > 0f) 1 else 0).coerceAtMost(n - 1)
            for (i in 0 until done) block(i)
        } else if (busy) {
            for (i in 0 until 4) ((frame / 2 + i) % n).let(::block)
        }
    }
}

/** One line in Explorer and My Briefcase about what is being copied there, with a way to its window. */
@Composable
fun CopyingStrip(vm: LauncherViewModel, note: String? = null, which: (Transfer) -> Boolean) {
    val t = vm.copying.list.lastOrNull { which(it) && it.active } ?: vm.copying.list.lastOrNull(which)?.takeIf { it.phase == TransferPhase.Failed }
    if (t == null && note == null) return
    // Its window tells it as well.
    if (t != null && vm.windows.none { it.kind == dev.win95.launcher.WinKind.Copying(t.id) && !it.minimized }) Announce(t.spoken)
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).bevel(raised = false, thin = true).padding(start = 6.dp, top = 2.dp, bottom = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val pct = t?.fraction?.let { " ${(it * 100).toInt()}%" } ?: ""
        W95Text(
            when {
                t == null -> note!!
                t.active -> (if (t.cancelling) "Cancelling..." else if (t.name.isEmpty()) t.doing else "${t.doing}: ${t.name.substringAfterLast('/')}") + pct
                else -> t.result.substringBefore('\n')
            },
            size = 13.sp, maxLines = 2, modifier = Modifier.weight(1f),
        )
        if (t != null) {
            Spacer(Modifier.width(6.dp))
            W95Button(onClick = { vm.copying.show(t.id) }, minWidth = 0.dp, name = "Show the copying window") { W95Text("Details", size = 13.sp, maxLines = 1) }
        }
    }
}
