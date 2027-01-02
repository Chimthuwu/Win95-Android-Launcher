package dev.win95.launcher.ui

import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.state.ToggleableState
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.IconStyle
import dev.win95.launcher.ProgramsBar
import dev.win95.launcher.ProgramsMenuStyle
import dev.win95.launcher.LauncherViewModel
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.zIndex
import dev.win95.launcher.AppEntry
import dev.win95.launcher.R
import dev.win95.launcher.ICON_SCALES
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MsgIcon
import dev.win95.launcher.WALLPAPERS
import dev.win95.launcher.Transfers
import dev.win95.launcher.WinKind
import dev.win95.launcher.asBytes
import dev.win95.launcher.asGb
import dev.win95.launcher.diskInfo
import java.time.LocalDate
import java.time.YearMonth
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.io.File
import kotlin.math.roundToInt

fun WinKind.art(): PixelArt = when (this) {
    WinKind.MyComputer -> Art.computer
    WinKind.Display -> Art.computer
    WinKind.Notifications -> Art.info
    WinKind.Run -> Art.run
    WinKind.Find, WinKind.FindFiles -> Art.find
    WinKind.FindBrowse -> Art.folder
    WinKind.Calculator -> Art.calculator
    WinKind.CharMap -> Art.charMap
    WinKind.ShutDown -> Art.shutdown
    WinKind.DateTime -> Art.controlPanel
    WinKind.Network -> Art.network
    WinKind.SetHome -> Art.flag
    WinKind.Update -> Art.computer
    WinKind.Help -> Art.help
    WinKind.LayoutRestore -> Art.help
    is WinKind.Copying -> if (id == Transfers.UPDATE) Art.fileApk else if (id.startsWith(Transfers.SYNC)) ResArt(R.drawable.w95_folder_briefcase) else Art.folder
    WinKind.Icons -> Art.controlPanel
    WinKind.Explorer -> Art.folder
    WinKind.Briefcase -> ResArt(R.drawable.w95_folder_briefcase)
    WinKind.RecycleBin -> Art.bin
    WinKind.LockScreen -> Art.logonKey
    WinKind.Sounds -> Art.controlPanel
    WinKind.ScreenSaver -> Art.computer
    WinKind.AddWidget -> Art.programs
    WinKind.Minesweeper -> Art.mine
    WinKind.Solitaire -> Art.cards
    WinKind.Notepad -> Art.fileText
    WinKind.ActiveDesktopProps -> Art.programs
    is WinKind.Message -> icon.art()
    is WinKind.Rename -> fileArt(File(path))
    is WinKind.Delete -> Art.warning
    is WinKind.Folder, is WinKind.FolderRename, is WinKind.FolderAdd -> Art.folder
    is WinKind.FolderIcon -> Art.folder
    is WinKind.FolderDelete -> Art.warning
}

fun MsgIcon.art(): PixelArt = when (this) {
    MsgIcon.Info -> Art.info
    MsgIcon.Warning -> Art.warning
    MsgIcon.Error -> Art.error
    MsgIcon.Question -> Art.help
}

/** A box that is all about its one message: a screen reader starts with that, not with the title. */
private val WinKind.startsAtText get() = this is WinKind.LayoutRestore || this is WinKind.Message || this is WinKind.Delete || this is WinKind.FolderDelete || this is WinKind.Help

/** All open windows, stacked in order (last = on top). Minimised ones are simply not drawn. */
@Composable
fun WindowsLayer(vm: LauncherViewModel, statusTop: Dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(top = statusTop + 8.dp, bottom = 8.dp)) {
        val focused = vm.focusedId
        val dialog = vm.windows.any { it.id == focused && it.kind.isDialog }
        for ((index, win) in vm.windows.toList().withIndex()) {
            key(win.id) {
                // lives outside the `if` so a window keeps its position across minimise/restore
                // (These are as big as the screen lets them be: no room for stepping aside)
                var offset by remember { mutableStateOf(if (win.kind == WinKind.FindFiles || win.kind == WinKind.CharMap || win.kind == WinKind.Calculator) IntOffset.Zero else IntOffset((win.id % 3 - 1) * 10, (win.id % 4) * 26 - 30)) }
                if (!win.minimized) {
                    val close = { vm.closeWindow(win.id) }
                    W95Window(
                        title = vm.titleOf(win.kind),
                        icon = if (win.kind is WinKind.Folder) vm.folderOf(win.kind.id)?.let { dev.win95.launcher.folderArt(it.icon) } ?: Art.folder else win.kind.art(),
                        active = win.id == focused,
                        onClose = close,
                        onMinimize = { vm.minimizeWindow(win.id) },
                        onTitleDrag = { d -> offset += IntOffset(d.x.roundToInt(), d.y.roundToInt()) },
                        onRaise = { vm.bringToFront(win.id) },
                        startAt = if (win.kind.startsAtText) null else Layer.window(win.id),
                        modifier = Modifier
                            .align(Alignment.Center)
                            .unread(dialog && win.id != focused)
                            .offset { offset }
                            // Some have a second layout for where there is room.
                            .widthIn(
                                max = when (win.kind) {
                                    WinKind.FindFiles, WinKind.CharMap -> 760.dp
                                    WinKind.Calculator -> if (vm.calculator.machine.scientific) 620.dp else 300.dp
                                    WinKind.Help -> 520.dp
                                    else -> 380.dp
                                }
                            )
                            .fillMaxWidth(0.94f)
                            .pointerInput(win.id) {
                                // any touch inside a window raises it (and doesn't consume the touch)
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = false)
                                    vm.bringToFront(win.id)
                                }
                            },
                    ) {
                        when (val k = win.kind) {
                            WinKind.MyComputer -> MyComputerContent(vm)
                            WinKind.Display -> DisplayContent(vm, close)
                            WinKind.Notifications -> NotificationsContent(vm, close)
                            WinKind.Run -> RunContent(vm, close)
                            WinKind.Find -> FindContent(vm)
                            WinKind.FindFiles -> FindFilesContent(vm)
                            WinKind.Calculator -> CalculatorContent(vm)
                            WinKind.CharMap -> CharMapContent(vm)
                            WinKind.FindBrowse -> FindBrowseContent(vm, close)
                            WinKind.ShutDown -> ShutDownContent(vm, close)
                            WinKind.DateTime -> DateTimeContent(close)
                            WinKind.Network -> NetworkContent(vm, close)
                            WinKind.SetHome -> SetHomeContent(vm, close)
                            WinKind.Update -> UpdateContent(vm, close)
                            WinKind.Help -> HelpContent(vm, close)
                            WinKind.LayoutRestore -> LayoutRestoreContent(vm, Layer.window(win.id), close)
                            WinKind.Icons -> IconsContent(vm, close)
                            WinKind.Explorer -> ExplorerContent(vm)
                            WinKind.Briefcase -> BriefcaseContent(vm)
                            WinKind.RecycleBin -> RecycleBinContent(vm)
                            WinKind.LockScreen -> LockScreenContent(vm, close)
                            WinKind.Sounds -> SoundsContent(vm, close)
                            WinKind.ScreenSaver -> ScreenSaverContent(vm, close)
                            WinKind.AddWidget -> AddWidgetContent(vm, close)
                            WinKind.Minesweeper -> MinesweeperContent(vm)
                            WinKind.Solitaire -> SolitaireContent(vm)
                            WinKind.Notepad -> NotepadWindowContent(vm, close)
                            WinKind.ActiveDesktopProps -> ActiveDesktopPropsContent(vm, close)
                            is WinKind.Copying -> CopyingContent(vm, k.id, close)
                            is WinKind.Message -> MessageContent(k, Layer.window(win.id), close)
                            is WinKind.Rename -> RenameContent(vm, File(k.path), close)
                            is WinKind.Delete -> DeleteContent(vm, File(k.path), Layer.window(win.id), close)
                            is WinKind.Folder -> FolderContent(vm, k.id)
                            is WinKind.FolderRename -> FolderRenameContent(vm, k.id, close)
                            is WinKind.FolderIcon -> FolderIconContent(vm, k.id, close)
                            is WinKind.FolderAdd -> FolderAddContent(vm, k.id, close)
                            is WinKind.FolderDelete -> FolderDeleteContent(vm, k.id, Layer.window(win.id), close)
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Message box
// ---------------------------------------------------------------------------------------------

@Composable
private fun MessageContent(k: WinKind.Message, layer: String, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(k.icon.art(), 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(k.text, maxLines = 14, modifier = Modifier.weight(1f).readerStart(layer))
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        W95Button(onClick = close, isDefault = true) { W95Text("OK") }
    }
}

// ---------------------------------------------------------------------------------------------
// Become the default Home app
// ---------------------------------------------------------------------------------------------

@Composable
private fun SetHomeContent(vm: LauncherViewModel, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.flag, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            "Win95 Launcher is not your Home screen yet, so the Home button still opens your old one." +
                "\n\nMake it the default to always come back to Windows.",
            maxLines = 14,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        W95Button(onClick = { vm.makeDefaultHome() }, isDefault = true) { W95Text("Make default") }
        W95Button(onClick = close) { W95Text("Not now") }
    }
}

// ---------------------------------------------------------------------------------------------
// My Computer
// ---------------------------------------------------------------------------------------------

@Composable
private fun MyComputerContent(vm: LauncherViewModel) {
    // My Computer doubles as the app drawer: the drives and Control Panel, then every installed app.
    // File > Choose Desktop Icons... turns on tick boxes for putting apps on the desktop.
    var choosing by remember { mutableStateOf(false) }
    var fileMenu by remember { mutableStateOf(false) }

    ReturnFocus(fileMenu)
    Box {
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .background(if (fileMenu) LocalW95Theme.current.highlight else Color.Transparent)
                        .press(clickLabel = if (fileMenu) "Close menu" else "Open menu") {
                            fileMenu = !fileMenu
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) { W95Text("File", size = 13.sp, color = if (fileMenu) W95.White else W95.Black) }
                listOf("Edit", "View", "Help").forEach {
                    Box(Modifier.unread().padding(horizontal = 6.dp, vertical = 2.dp)) { W95Text(it, size = 13.sp) } // for show
                }
            }
            if (choosing) {
                W95Text("Tick the programs you want on the desktop.", size = 13.sp, maxLines = 2)
                Spacer(Modifier.height(4.dp))
            }
            LazyVerticalGrid(
                columns = GridCells.Adaptive(84.dp),
                modifier = Modifier.fillMaxWidth().height(360.dp).bevel(raised = false, fill = W95.White).padding(4.dp),
            ) {
                if (!choosing) {
                    item {
                        ComputerItem("3½ Floppy (A:)", Art.floppy) {
                            vm.message("Exploring - A:\\", "A:\\ is not accessible.\n\nThe device is not ready.", MsgIcon.Error)
                        }
                    }
                    item {
                        ComputerItem("(C:)", Art.drive) {
                            val d = diskInfo()
                            vm.message(
                                "Local Disk (C:)",
                                "Used space:  ${d.used.asBytes()}  ${d.used.asGb()}\n" +
                                    "Free space:  ${d.free.asBytes()}  ${d.free.asGb()}\n" +
                                    "Capacity:  ${d.total.asBytes()}  ${d.total.asGb()}",
                                MsgIcon.Info,
                            )
                        }
                    }
                    item { ComputerItem("Control Panel", Art.controlPanel) { vm.openAndroidSettings() } }
                }
                items(vm.apps, key = { it.id }) { app ->
                    val onDesktop = vm.desktop.any { it.id == app.id }
                    AppItem(vm, app, choosing = choosing, checked = onDesktop)
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
                val onDesk = vm.apps.count { app -> vm.desktop.any { it.id == app.id } }
                W95Text(
                    if (choosing) "$onDesk of ${vm.apps.size} program(s) on the desktop" else "${vm.apps.size + 3} object(s)",
                    size = 13.sp,
                )
            }
            if (choosing) {
                Spacer(Modifier.height(6.dp))
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                    W95Button(onClick = { choosing = false }, isDefault = true) { W95Text("Done") }
                }
            }
        }
        if (fileMenu) {
            W95MenuList(
                listOf(
                    MenuItem(if (choosing) "Stop Choosing" else "Choose Desktop Icons...", Art.computer) {
                        choosing = !choosing
                        fileMenu = false
                    },
                    MenuItem("Line Up Desktop Icons") {
                        vm.lineUp()
                        fileMenu = false
                    },
                ),
                onDismiss = { fileMenu = false },
                modifier = Modifier.offset(y = 26.dp).zIndex(5f),
            )
        }
    }
}

/** A program in My Computer: tap opens it (or ticks it when choosing desktop icons); long-press for more. */
@Composable
private fun AppItem(vm: LauncherViewModel, app: AppEntry, choosing: Boolean, checked: Boolean) {
    val origin = remember { arrayOf(Offset.Zero) }
    Column(
        Modifier
            .width(84.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    role = if (choosing) Role.Checkbox else Role.Button,
                    clickLabel = if (choosing) null else "Open",
                    onClick = {
                        when {
                            !choosing -> vm.launch(app)
                            checked -> vm.removeShortcut(app.id)
                            else -> vm.addShortcut(app.id)
                        }
                    },
                    onMenu = if (choosing) null else ({ vm.showContext(origin[0] + Offset(40f, 40f), vm.programMenu(app)) }),
                )
            )
            .then(if (choosing) Modifier.semantics { toggleableState = ToggleableState(checked) } else Modifier)
            .pointerInput(app.id, choosing, checked) {
                detectTapGestures(
                    onTap = {
                        when {
                            !choosing -> vm.launch(app)
                            checked -> vm.removeShortcut(app.id)
                            else -> vm.addShortcut(app.id)
                        }
                    },
                    onLongPress = { at -> if (!choosing) vm.showContext(origin[0] + at, vm.programMenu(app)) },
                )
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box {
            VisualIcon(vm.appVisual(app), 40.dp)
            if (choosing) {
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 6.dp, y = 4.dp)
                        .size(18.dp)
                        .bevel(raised = false, thin = true, fill = W95.White),
                    contentAlignment = Alignment.Center,
                ) { if (checked) W95Text("✓", size = 13.sp, bold = true, modifier = Modifier.unread()) }
            }
        }
        Spacer(Modifier.height(4.dp))
        W95Text(app.label, size = 12.sp, maxLines = 2, align = TextAlign.Center)
    }
}

@Composable
private fun ComputerItem(label: String, art: PixelArt, onClick: () -> Unit) {
    Column(
        Modifier
            .width(92.dp)
            .press(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PixelIcon(art, 40.dp)
        Spacer(Modifier.height(4.dp))
        W95Text(label, size = 12.sp, maxLines = 2, align = TextAlign.Center)
    }
}

// -----------------------------------------------------------------------------------------
// Active Desktop Properties
// -----------------------------------------------------------------------------------------

/** Tick a module to show it; Up/Down set the order. Changes apply at once and are saved. */
@Composable
private fun ActiveDesktopPropsContent(vm: LauncherViewModel, close: () -> Unit) {
    W95Text(
        "Choose which parts Active Desktop shows. Up and Down set their order.",
        size = 13.sp,
        maxLines = 2,
    )
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(4.dp)) {
        for (state in vm.activeModules) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(34.dp)
                    .padding(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                W95Checkbox(
                    checked = state.enabled,
                    label = state.module.label,
                    onChange = { on -> vm.setActiveModuleEnabled(state.module, on) },
                    modifier = Modifier.weight(1f),
                )
                W95Button(onClick = { vm.moveActiveModule(state.module, true) }, minWidth = 40.dp, name = "Move ${state.module.label} up") {
                    W95Text("Up", size = 11.sp)
                }
                Spacer(Modifier.width(4.dp))
                W95Button(onClick = { vm.moveActiveModule(state.module, false) }, minWidth = 40.dp, name = "Move ${state.module.label} down") {
                    W95Text("Down", size = 11.sp)
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    W95Text(
        "New modules appear here after an update; tick them to switch them on. " +
            "The + and - on each module remembers whether it was folded.",
        size = 12.sp,
        color = W95.Shadow,
        maxLines = 3,
    )
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        W95Button(onClick = { vm.resetActiveModules() }, minWidth = 100.dp) { W95Text("Restore Defaults", size = 12.sp) }
        W95Button(onClick = close, isDefault = true, minWidth = 76.dp) { W95Text("OK") }
    }
}

// -----------------------------------------------------------------------------------------
// Notepad (full window, from the panel note's File menu)
// -----------------------------------------------------------------------------------------

/** A classic menu-strip word (File, Edit...) that highlights while its menu is open. */
@Composable
private fun MenuStripLabel(label: String, open: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (open) LocalW95Theme.current.highlight else Color.Transparent)
            .press(clickLabel = if (open) "Close menu" else "Open menu", onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        W95Text(label, size = 12.sp, color = if (open) W95.White else W95.Black)
    }
}

/** Untitled - Notepad: the panel's note in a real editing window, still saved as you type. */
@Composable
private fun NotepadWindowContent(vm: LauncherViewModel, close: () -> Unit) {
    var fileMenu by remember { mutableStateOf(false) }
    ReturnFocus(fileMenu)
    Box {
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                MenuStripLabel("File", fileMenu) { fileMenu = !fileMenu }
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .bevel(raised = false, fill = W95.White)
                    .padding(4.dp),
            ) {
                androidx.compose.foundation.text.BasicTextField(
                    value = vm.notepadText,
                    onValueChange = { vm.setNotepad(it) },
                    textStyle = androidx.compose.ui.text.TextStyle(
                        color = W95.Black,
                        fontSize = 14.sp,
                        fontFamily = W95.Font,
                    ),
                    cursorBrush = SolidColor(W95.Black),
                    modifier = Modifier.fillMaxSize().semantics(mergeDescendants = true) { },
                    decorationBox = { field -> FieldLabel("Note", field) },
                )
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
                W95Text("${vm.notepadText.length} character(s) - saved as you type", size = 12.sp)
            }
        }
        if (fileMenu) {
            W95MenuList(
                listOf(
                    MenuItem("New") {
                        vm.setNotepad("")
                        fileMenu = false
                    },
                    MenuItem("Exit") {
                        fileMenu = false
                        close()
                    },
                ),
                onDismiss = { fileMenu = false },
                modifier = Modifier.offset(y = 26.dp).zIndex(5f),
            )
        }
    }
}

// -----------------------------------------------------------------------------------------
// Run
// -----------------------------------------------------------------------------------------

@Composable
private fun RunContent(vm: LauncherViewModel, close: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val go = {
        val cmd = text
        if (cmd.isNotBlank()) {
            close()
            vm.runCommand(cmd)
        }
    }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.run, 40.dp)
        Spacer(Modifier.width(12.dp))
        W95Text(
            "Type the name of a program, folder, or Internet resource, and Windows will open it for you.",
            maxLines = 5,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Text("Open:", modifier = Modifier.unread())
        Spacer(Modifier.width(8.dp))
        W95TextField(text, { text = it }, Modifier.weight(1f), onDone = { go() }, label = "Open")
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(onClick = { go() }, isDefault = true, enabled = text.isNotBlank(), minWidth = 76.dp) {
            W95Text("OK", color = if (text.isNotBlank()) W95.Black else W95.Shadow)
        }
        W95Button(onClick = close, minWidth = 76.dp) { W95Text("Cancel") }
        W95Button(onClick = {}, enabled = false, minWidth = 76.dp) { W95Text("Browse...", color = W95.Shadow) }
    }
}

// ---------------------------------------------------------------------------------------------
// Find
// ---------------------------------------------------------------------------------------------

@Composable
private fun FindContent(vm: LauncherViewModel) {
    var query by remember { mutableStateOf("") }
    val results = remember(query, vm.apps) {
        if (query.isBlank()) vm.apps else vm.apps.filter { it.label.contains(query.trim(), ignoreCase = true) }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Text("Named:", modifier = Modifier.unread())
        Spacer(Modifier.width(8.dp))
        W95TextField(query, { query = it }, Modifier.weight(1f), label = "Program name")
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(230.dp).bevel(raised = false, fill = W95.White)) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.id }) { app ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .press {
                            vm.launch(app)
                        }
                        .padding(horizontal = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    VisualIcon(vm.appVisual(app), 28.dp)
                    Spacer(Modifier.width(8.dp))
                    W95Text(app.label, size = 14.sp, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text("${results.size} file(s) found", size = 13.sp)
    }
}

// ---------------------------------------------------------------------------------------------
// Shut Down
// ---------------------------------------------------------------------------------------------

@Composable
private fun ShutDownContent(vm: LauncherViewModel, close: () -> Unit) {
    var choice by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.shutdown, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            W95Text("What do you want the computer to do?", maxLines = 3)
            Spacer(Modifier.height(6.dp))
            W95Radio(choice == 0, "Shut down the computer?", { choice = 0 })
            W95Radio(choice == 1, "Restart the computer?", { choice = 1 })
            W95Radio(choice == 2, "Restart the computer in MS-DOS mode?", { choice = 2 })
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        W95Button(
            onClick = {
                when (choice) {
                    0 -> vm.shutDown()
                    1 -> vm.restart()
                    else -> vm.dosMode()
                }
            },
            isDefault = true,
            minWidth = 80.dp,
        ) { W95Text("Yes") }
        W95Button(onClick = close, minWidth = 80.dp) { W95Text("No") }
        W95Button(
            onClick = { vm.message("Windows Help", dev.win95.launcher.ui.HELP_TEXT, MsgIcon.Question) },
            minWidth = 80.dp,
        ) { W95Text("Help") }
    }
}

// ---------------------------------------------------------------------------------------------
// Date/Time
// ---------------------------------------------------------------------------------------------

@Composable
private fun DateTimeContent(close: () -> Unit) {
    val ctx = LocalContext.current
    val today = remember { LocalDate.now() }
    val month = YearMonth.from(today)
    val leading = month.atDay(1).dayOfWeek.value % 7 // Sunday-first grid
    val days = month.lengthOfMonth()
    val monthName = month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())

    W95Text("$monthName ${month.year}", bold = true, modifier = Modifier.padding(bottom = 6.dp).semantics { heading() })
    Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(6.dp)) {
        Row(Modifier.fillMaxWidth().unread()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { W95Text(it, bold = true, size = 13.sp) }
            }
        }
        for (week in 0 until 6) {
            Row(Modifier.fillMaxWidth()) {
                for (col in 0 until 7) {
                    val day = week * 7 + col - leading + 1
                    val isToday = day == today.dayOfMonth
                    Box(
                        Modifier
                            .weight(1f)
                            .height(30.dp)
                            .background(if (day in 1..days && isToday) W95.Navy else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day in 1..days) {
                            W95Text(
                                day.toString(),
                                size = 13.sp,
                                color = if (isToday) W95.White else W95.Black,
                                modifier = Modifier.readAs(dayWords(month.atDay(day), today)),
                            )
                        }
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.bevel(raised = false, fill = W95.White).padding(horizontal = 10.dp, vertical = 6.dp)) {
            W95Text(DateFormat.getTimeFormat(ctx).format(Date()), size = 18.sp, bold = true)
        }
        Spacer(Modifier.width(10.dp))
        W95Text(TimeZone.getDefault().id, size = 12.sp, maxLines = 2, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        W95Button(onClick = close, isDefault = true) { W95Text("OK") }
    }
}
