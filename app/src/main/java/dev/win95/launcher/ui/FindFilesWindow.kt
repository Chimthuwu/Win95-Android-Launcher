package dev.win95.launcher.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.win95.launcher.FileFind
import dev.win95.launcher.FileType
import dev.win95.launcher.FindColumn
import dev.win95.launcher.FindController.Dates
import dev.win95.launcher.FindController.Sizes
import dev.win95.launcher.FindHit
import dev.win95.launcher.FindSession
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuEntry
import dev.win95.launcher.MenuItem
import dev.win95.launcher.WinKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private val TABS = listOf("Name & Location", "Date Modified", "Advanced")
private val NUMBERS = KeyboardOptions(keyboardType = KeyboardType.Number)

/** Find: All Files, after the one in Windows 95. The search itself is in vm.find, so it goes on without it. */
@Composable
fun FindFilesContent(vm: LauncherViewModel) {
    if (!vm.files.fileAccess) return AllowFiles(vm, Art.find, "Find")
    val s = vm.find.session
    val used = s.state != FindSession.State.Idle
    Announce(
        when (s.state) {
            FindSession.State.Idle -> null
            FindSession.State.Searching -> "Searching"
            else -> (listOf(s.summary) + s.notes).joinToString(" ")
        }
    )
    BoxWithConstraints {
        val room = maxHeight
        if (maxWidth > 540.dp) {
            Row(Modifier.height(minOf(room, 420.dp))) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    Criteria(vm)
                    Spacer(Modifier.height(8.dp))
                    Buttons(vm)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1.1f).fillMaxHeight()) { Results(vm, Modifier.weight(1f)) }
            }
        } else {
            Column {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { Criteria(vm) }
                Spacer(Modifier.height(8.dp))
                Buttons(vm)
                if (used) {
                    Spacer(Modifier.height(8.dp))
                    Results(vm, Modifier.height((room * 0.42f).coerceIn(110.dp, 300.dp)))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// What to look for
// ---------------------------------------------------------------------------------------------

@Composable
private fun Criteria(vm: LauncherViewModel) {
    val f = vm.find
    W95Tabs(TABS, f.tab, { f.tab = it }) {
        when (f.tab) {
            0 -> NameAndLocation(vm)
            1 -> DateModified(vm)
            else -> Advanced(vm)
        }
    }
}

@Composable
private fun NameAndLocation(vm: LauncherViewModel) {
    val f = vm.find
    val scope = rememberCoroutineScope()
    Caption("Named:")
    W95TextField(f.named, { f.named = it }, Modifier.fillMaxWidth(), onDone = f::findNow, label = "Named")
    W95Text("Part of a name, *.jpg, or \"an exact name\"", size = 12.sp, color = W95.Shadow, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    Caption("Look in:")
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95TextField(f.lookIn, { f.lookIn = it }, Modifier.weight(1f), onDone = f::findNow, label = "Look in")
        DropButton(vm, "Choose where to look") { show ->
            scope.launch {
                val places = withContext(Dispatchers.IO) { f.places() }
                show(places.map { (name, dir) ->
                    val path = vm.files.dosPath(dir)
                    MenuItem(name, if (path == "C:\\") Art.drive else Art.folder, checked = path == f.lookIn) { f.lookIn = path }
                })
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Checkbox(f.subfolders, "Include subfolders", { f.subfolders = it }, Modifier.weight(1f))
        W95Button(onClick = { vm.openWindow(WinKind.FindBrowse) }) { W95Text("Browse...") }
    }
}

@Composable
private fun DateModified(vm: LauncherViewModel) {
    val f = vm.find
    W95Radio(f.dates == Dates.All, "All files", { f.dates = Dates.All })
    W95Radio(f.dates == Dates.Between, "Between (year-month-day)", { f.dates = Dates.Between })
    Row(Modifier.padding(start = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        W95TextField(f.from, { f.from = it; f.dates = Dates.Between }, Modifier.weight(1f), keyboard = DATE, label = "First day, as year, month, day")
        W95Text(" and ", modifier = Modifier.unread())
        W95TextField(f.to, { f.to = it; f.dates = Dates.Between }, Modifier.weight(1f), keyboard = DATE, label = "Last day, as year, month, day")
    }
    Previous("month(s)", f.dates == Dates.Months, f.months, { f.dates = Dates.Months }) { f.months = it }
    Previous("day(s)", f.dates == Dates.Days, f.days, { f.dates = Dates.Days }) { f.days = it }
}

private val DATE = KeyboardOptions(keyboardType = KeyboardType.Text)

@Composable
private fun Previous(unit: String, on: Boolean, value: String, choose: () -> Unit, set: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Radio(on, "During the previous", choose, Modifier.weight(1f).semantics { contentDescription = "During the previous $unit" })
        W95TextField(value, { set(it); choose() }, Modifier.width(52.dp), keyboard = NUMBERS, label = "Number of $unit")
        W95Text(" $unit", modifier = Modifier.width(68.dp).unread())
    }
}

@Composable
private fun Advanced(vm: LauncherViewModel) {
    val f = vm.find
    Row(verticalAlignment = Alignment.Bottom) {
        Column(Modifier.weight(1f)) {
            Caption("Of type:")
            Choice(vm, "Of type", f.type.label, FileType.entries.map { t -> MenuItem(t.label, checked = t == f.type) { f.type = t } })
        }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.width(84.dp)) {
            Caption("Extension:")
            W95TextField(f.extension, { f.extension = it }, Modifier.fillMaxWidth(), onDone = f::findNow, label = "Extension")
        }
    }
    Spacer(Modifier.height(6.dp))
    Caption("Containing text:")
    W95TextField(f.text, { f.text = it }, Modifier.fillMaxWidth(), onDone = f::findNow, label = "Containing text")
    W95Text("Only in plain text files (txt, csv, html...), first 1 MB of each", size = 12.sp, color = W95.Shadow, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Text("Size is:", modifier = Modifier.width(58.dp).unread())
        Box(Modifier.weight(1f)) {
            Choice(vm, "Size is", f.sizes.label, Sizes.entries.map { z -> MenuItem(z.label, checked = z == f.sizes) { f.sizes = z } })
        }
        Spacer(Modifier.width(6.dp))
        W95TextField(
            f.kb, { f.kb = it; if (f.sizes == Sizes.Any) f.sizes = Sizes.AtLeast }, Modifier.width(70.dp),
            onDone = f::findNow, keyboard = NUMBERS, label = "Size in kilobytes",
        )
        W95Text(" KB", modifier = Modifier.unread())
    }
}

@Composable
private fun Buttons(vm: LauncherViewModel) {
    val s = vm.find.session
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        W95Button(onClick = vm.find::findNow, modifier = Modifier.weight(1.1f), isDefault = true, minWidth = 0.dp) { W95Text("Find Now") }
        W95Button(onClick = s::stop, modifier = Modifier.weight(0.8f), enabled = s.state == FindSession.State.Searching, minWidth = 0.dp) {
            W95Text("Stop", color = if (s.state == FindSession.State.Searching) W95.Black else W95.Shadow)
        }
        W95Button(onClick = vm.find::newSearch, modifier = Modifier.weight(1.2f), minWidth = 0.dp) { W95Text("New Search") }
    }
}

// ---------------------------------------------------------------------------------------------
// What was found
// ---------------------------------------------------------------------------------------------

private val FindColumn.width: Dp
    get() = when (this) {
        FindColumn.Name -> 170.dp
        FindColumn.Folder -> 170.dp
        FindColumn.Size -> 74.dp
        FindColumn.Type -> 92.dp
        FindColumn.Modified -> 134.dp
    }
private val TABLE = FindColumn.entries.fold(0.dp) { sum, c -> sum + c.width }

@Composable
private fun Results(vm: LauncherViewModel, modifier: Modifier, side: ScrollState = rememberScrollState()) {
    val s = vm.find.session
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Box(modifier.fillMaxWidth().bevel(raised = false, fill = W95.White)) {
        Column(Modifier.horizontalScroll(side).width(TABLE).fillMaxHeight()) {
            Row {
                for (c in FindColumn.entries) {
                    val by = s.order?.takeIf { it.column == c }
                    Box(
                        Modifier
                            .width(c.width)
                            .press(clickLabel = "Sort") { s.sortBy(c) }
                            .semantics { if (by != null) stateDescription = if (by.descending) "Sorted, descending" else "Sorted, ascending" }
                            .bevel(raised = true, thin = true)
                            .padding(horizontal = 6.dp, vertical = 6.dp)
                    ) { W95Text(c.label, size = 13.sp) }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(s.shown, key = { it.path }) { hit -> HitRow(vm, hit, dates.format(Date(hit.modified))) }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    Column(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text(if (s.state == FindSession.State.Idle) "Fill in what to look for, then press Find Now." else s.summary, size = 13.sp)
        if (s.state == FindSession.State.Searching) W95Text("Searching ${vm.files.dosPath(File(s.where))}", size = 12.sp)
        s.notes.forEach { W95Text(it, size = 12.sp, maxLines = 3) }
    }
}

@Composable
private fun HitRow(vm: LauncherViewModel, hit: FindHit, date: String) {
    val origin = remember { arrayOf(Offset.Zero) }
    val folder = vm.files.dosPath(File(hit.folder))
    val size = if (hit.isFolder) "" else sizeText(hit.size)
    fun menu(at: Offset) = vm.find.menu(hit) { vm.showContext(origin[0] + at, it) }
    Row(
        Modifier
            .height(36.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    name = listOf(hit.name, hit.type, "in $folder", size, "modified $date").filter { it.isNotEmpty() }.joinToString(", "),
                    clickLabel = "Open",
                    onClick = { vm.find.openHit(hit) },
                    onMenu = { menu(Offset(40f, 40f)) },
                    actions = listOf("Open containing folder" to { vm.find.openFolderOf(hit) }),
                )
            )
            .pointerInput(hit) { detectTapGestures(onTap = { vm.find.openHit(hit) }, onLongPress = ::menu) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.width(FindColumn.Name.width).padding(horizontal = 4.dp).unread(), verticalAlignment = Alignment.CenterVertically) {
            PixelIcon(fileArt(hit.name, hit.isFolder), 22.dp)
            Spacer(Modifier.width(6.dp))
            W95Text(hit.name, size = 13.sp)
        }
        Cell(FindColumn.Folder, folder)
        Cell(FindColumn.Size, size)
        Cell(FindColumn.Type, hit.type)
        Cell(FindColumn.Modified, date)
    }
}

@Composable
private fun Cell(c: FindColumn, text: String) =
    W95Text(text, size = 13.sp, modifier = Modifier.width(c.width).padding(horizontal = 6.dp).unread())

// ---------------------------------------------------------------------------------------------
// Browse for Folder
// ---------------------------------------------------------------------------------------------

@Composable
fun FindBrowseContent(vm: LauncherViewModel, close: () -> Unit) {
    val root = vm.files.storageRoot
    var dir by remember { mutableStateOf(vm.files.fromDosPath(vm.find.lookIn) ?: root) }
    var folders by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(dir) {
        val found = withContext(Dispatchers.IO) {
            if (!dir.isDirectory) null else dir.listFiles { f -> f.isDirectory && !FileFind.hidden(f.name) }.orEmpty().sortedBy { it.name.lowercase() }
        }
        if (found == null) dir = root else folders = found
    }
    Announce(vm.files.dosPath(dir))
    W95Text("Select where you want the search to begin.", maxLines = 2)
    Spacer(Modifier.height(6.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Button(onClick = { dir = dir.parentFile ?: root }, enabled = dir != root, minWidth = 44.dp, name = "Up one folder") { PixelIcon(Art.folder, 20.dp) }
        Spacer(Modifier.width(6.dp))
        W95Text(vm.files.dosPath(dir), size = 13.sp, bold = true, maxLines = 2, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(6.dp))
    Column {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(min = 60.dp, max = 260.dp).bevel(raised = false, fill = W95.White)) {
            items(folders, key = { it.path }) { f ->
                Row(
                    Modifier.fillMaxWidth().height(38.dp).press(clickLabel = "Open") { dir = f }.padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PixelIcon(Art.folder, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    W95Text(f.name, modifier = Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
            W95Button(onClick = { vm.find.lookIn = vm.files.dosPath(dir); close() }, isDefault = true) { W95Text("OK") }
            W95Button(onClick = close) { W95Text("Cancel") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Controls
// ---------------------------------------------------------------------------------------------

/** A field's caption; the field says it itself to a screen reader. */
@Composable
private fun Caption(text: String) = W95Text(text, size = 13.sp, modifier = Modifier.padding(bottom = 2.dp).unread())

/** The arrow button of a drop-down list, which opens as a menu under it. */
@Composable
private fun DropButton(vm: LauncherViewModel, name: String, open: ((List<MenuEntry>) -> Unit) -> Unit) {
    val below = remember { arrayOf(Offset.Zero) }
    W95Button(
        onClick = { open { vm.showContext(below[0], it) } },
        modifier = Modifier.width(34.dp).onGloballyPositioned { below[0] = it.positionInRoot() + Offset(0f, it.size.height.toFloat()) },
        minWidth = 0.dp,
        name = name,
    ) { W95Text("▼", size = 10.sp) }
}

/** One of a few, in a drop-down list. */
@Composable
private fun Choice(vm: LauncherViewModel, name: String, value: String, entries: List<MenuEntry>) {
    val below = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .onGloballyPositioned { below[0] = it.positionInRoot() + Offset(0f, it.size.height.toFloat()) }
            .press(role = Role.DropdownList, clickLabel = "Choose") { vm.showContext(below[0], entries) }
            .semantics { contentDescription = name; stateDescription = value }
            .bevel(raised = false, fill = W95.White),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        W95Text(value, modifier = Modifier.weight(1f).padding(horizontal = 4.dp).unread())
        Box(Modifier.width(26.dp).fillMaxHeight().bevel(raised = true).unread(), contentAlignment = Alignment.Center) { W95Text("▼", size = 10.sp) }
    }
}

/** The classic tabs: the chosen one a little higher, and open to the page below. */
@Composable
private fun W95Tabs(names: List<String>, chosen: Int, choose: (Int) -> Unit, page: @Composable ColumnScope.() -> Unit) {
    Column {
        // In front of the page, whose upper edge the chosen tab covers.
        Row(Modifier.zIndex(1f).fillMaxWidth().height(34.dp), verticalAlignment = Alignment.Bottom) {
            names.forEachIndexed { i, name ->
                val on = i == chosen
                Box(
                    Modifier
                        .padding(bottom = if (on) 0.dp else 2.dp)
                        .height(if (on) 34.dp else 28.dp)
                        .press(role = Role.Tab) { choose(i) }
                        .semantics { selected = on }
                        .drawBehind {
                            val t = 1.dp.toPx()
                            val c = 2 * t // the cut corners
                            val h = size.height
                            drawRect(W95.Face, Offset(0f, c), Size(size.width, h - c))
                            drawRect(W95.White, Offset(0f, c), Size(t, h - c))
                            drawRect(W95.White, Offset(t, t), Size(t, t))
                            drawRect(W95.White, Offset(c, 0f), Size(size.width - 2 * c, t))
                            drawRect(W95.Shadow, Offset(size.width - 2 * t, c), Size(t, h - c))
                            drawRect(W95.Black, Offset(size.width - t, c), Size(t, h - c))
                            drawRect(W95.Black, Offset(size.width - 2 * t, t), Size(t, t))
                        }
                        .padding(horizontal = 7.dp),
                    contentAlignment = Alignment.Center,
                ) { W95Text(name, size = 13.sp) }
            }
        }
        Column(Modifier.offset(y = (-2).dp).fillMaxWidth().bevel(raised = true).padding(8.dp).heightIn(min = 158.dp), content = page)
    }
}
