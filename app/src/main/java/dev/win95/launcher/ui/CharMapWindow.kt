package dev.win95.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.Characters
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuItem

private val CELL = 34.dp

@Composable
fun CharMapContent(vm: LauncherViewModel) {
    val c = vm.charMap
    val font = SystemFonts.all.getOrElse(c.font) { SystemFonts.all[0] }
    Announce(c.status.ifEmpty { null })
    BoxWithConstraints {
        val room = maxHeight
        if (maxWidth > 540.dp) {
            Row(Modifier.height(minOf(room, 420.dp))) {
                Column(Modifier.weight(1.2f)) {
                    Choosers(vm)
                    Spacer(Modifier.height(6.dp))
                    Grid(vm, font, Modifier.weight(1f))
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Below(vm, font) }
            }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Choosers(vm)
                Spacer(Modifier.height(6.dp))
                Grid(vm, font, Modifier.height((room - 330.dp).coerceIn(CELL * 3 + 4.dp, CELL * 8 + 4.dp)))
                Spacer(Modifier.height(6.dp))
                Below(vm, font)
            }
        }
    }
}

@Composable
private fun Choosers(vm: LauncherViewModel) {
    val c = vm.charMap
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Line("Font:") {
            Box(Modifier.weight(1f)) {
                Choice(vm, "Font", SystemFonts.all.getOrElse(c.font) { SystemFonts.all[0] }.label, SystemFonts.all.mapIndexed { i, f -> MenuItem(f.label, checked = i == c.font) { c.font = i } })
            }
        }
        Line("Group:") {
            Box(Modifier.weight(1f)) {
                Choice(vm, "Group of characters", c.group.name, Characters.GROUPS.map { g -> MenuItem(g.name, checked = g == c.group) { c.show(g) } })
            }
            Spacer(Modifier.width(4.dp))
            W95Button(onClick = { c.step(-1) }, minWidth = 34.dp, name = "Previous group") { W95Text("◄", size = 11.sp) }
            W95Button(onClick = { c.step(1) }, minWidth = 34.dp, name = "Next group") { W95Text("►", size = 11.sp) }
        }
        Line("Go to:") {
            W95TextField(c.goTo, { c.goTo = it.take(20) }, Modifier.weight(1f), onDone = c::findTyped, label = "Go to: a code such as U+20AC, or a character")
            Spacer(Modifier.width(4.dp))
            W95Button(onClick = c::findTyped, minWidth = 72.dp) { W95Text("Find") }
        }
    }
}

@Composable
private fun Line(caption: String, content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Text(caption, size = 13.sp, modifier = Modifier.width(48.dp).unread())
        content()
    }
}

@Composable
private fun Grid(vm: LauncherViewModel, font: SystemFont, modifier: Modifier) {
    val c = vm.charMap
    val codes = c.group.codes
    val state = rememberLazyGridState()
    LaunchedEffect(c.jump, c.group) {
        val at = codes.indexOf(c.selected)
        if (at < 0) return@LaunchedEffect
        // Scrolls only as far as needed to have it in sight.
        if (state.layoutInfo.visibleItemsInfo.none { it.index == at } || at == 0) state.scrollToItem(at)
    }
    Box(modifier.fillMaxWidth().bevel(raised = false, fill = W95.White)) {
        LazyVerticalGrid(GridCells.Adaptive(CELL), state = state) {
            items(codes, key = { it }) { code -> Cell(vm, font, code, code == c.selected) }
        }
    }
}

@Composable
private fun Cell(vm: LauncherViewModel, font: SystemFont, code: Int, selected: Boolean) {
    val c = vm.charMap
    val drawn = remember(font, code) { font.draws(code) }
    val last = remember { longArrayOf(0) }
    Box(
        Modifier
            .height(CELL)
            .background(if (selected) LocalW95Theme.current.highlight else Color.Transparent)
            .drawBehind {
                val t = 1.dp.toPx()
                drawRect(W95.Face, Offset(size.width - t, 0f), Size(t, size.height))
                drawRect(W95.Face, Offset(0f, size.height - t), Size(size.width, t))
            }
            .readerItem(
                ReaderItem(
                    name = (Characters.name(code) ?: Characters.label(code)) + if (drawn) "" else ", not on this phone",
                    selected = selected, clickLabel = "Select", onClick = { c.select(code) },
                    actions = listOf("Add to the characters to copy" to { c.select(code); c.add() }),
                )
            )
            .pointerInput(code) {
                // A second tap soon after adds it, as a double click did; the first one needn't wait for that.
                detectTapGestures(onTap = {
                    val now = System.currentTimeMillis()
                    if (now - last[0] < 400 && c.selected == code) c.add() else c.select(code)
                    last[0] = now
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        if (drawn) Glyph(code, font, 19.sp, if (selected) W95.White else W95.Black)
        else Box(Modifier.size(10.dp).bevel(raised = false, thin = true)) // no drawing for it on this phone
    }
}

@Composable
private fun Glyph(code: Int, font: SystemFont, size: TextUnit, color: Color) =
    BasicText(Characters.drawn(code), Modifier.unread(), TextStyle(color = color, fontSize = size, fontFamily = font.family), maxLines = 1)

@Composable
private fun Below(vm: LauncherViewModel, font: SystemFont) {
    val c = vm.charMap
    val code = c.selected
    val source = remember(font, code) { font.source(code) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp).bevel(raised = false, fill = W95.White), contentAlignment = Alignment.Center) {
            if (font.draws(code)) Glyph(code, font, 40.sp, W95.Black)
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            W95Text(Characters.label(code), bold = true)
            Characters.name(code)?.let { W95Text(it, size = 13.sp, maxLines = 2) }
            W95Text(source, size = 12.sp, maxLines = 2)
        }
    }
    Spacer(Modifier.height(6.dp))
    W95Text("Characters to copy:", size = 13.sp, modifier = Modifier.padding(bottom = 2.dp).unread())
    W95TextField(c.toCopy, c::edit, Modifier.fillMaxWidth(), label = "Characters to copy")
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        W95Button(onClick = c::add, modifier = Modifier.weight(1f), isDefault = true, minWidth = 0.dp) { W95Text("Select") }
        val some = c.toCopy.isNotEmpty()
        W95Button(onClick = c::copy, modifier = Modifier.weight(1f), enabled = some, minWidth = 0.dp) { W95Text("Copy", color = if (some) W95.Black else W95.Shadow) }
        W95Button(onClick = { c.edit("") }, modifier = Modifier.weight(1f), enabled = some, minWidth = 0.dp) { W95Text("Clear", color = if (some) W95.Black else W95.Shadow) }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text(c.status.ifEmpty { "${c.group.codes.size} characters in this group" }, size = 12.sp, maxLines = 2)
    }
}
