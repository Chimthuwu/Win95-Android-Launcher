package dev.win95.launcher.ui

import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import dev.win95.launcher.ICON_SCALES
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MsgIcon
import dev.win95.launcher.WALLPAPERS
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
    WinKind.Run -> Art.run
    WinKind.Find -> Art.find
    WinKind.ShutDown -> Art.shutdown
    WinKind.DateTime -> Art.controlPanel
    WinKind.Network -> Art.network
    WinKind.SetHome -> Art.flag
    WinKind.Update -> Art.computer
    WinKind.Icons -> Art.controlPanel
    WinKind.Explorer -> Art.folder
    WinKind.LockScreen -> Art.logonKey
    is WinKind.Message -> icon.art()
    is WinKind.Rename -> fileArt(File(path))
    is WinKind.Delete -> Art.warning
}

fun MsgIcon.art(): PixelArt = when (this) {
    MsgIcon.Info -> Art.info
    MsgIcon.Warning -> Art.warning
    MsgIcon.Error -> Art.error
    MsgIcon.Question -> Art.help
}

/** All open windows, stacked in order (last = on top). Minimised ones are simply not drawn. */
@Composable
fun WindowsLayer(vm: LauncherViewModel, statusTop: Dp, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(top = statusTop + 8.dp, bottom = 8.dp)) {
        val focused = vm.focusedId
        for ((index, win) in vm.windows.toList().withIndex()) {
            key(win.id) {
                // lives outside the `if` so a window keeps its position across minimise/restore
                var offset by remember { mutableStateOf(IntOffset((win.id % 4) * 22, (win.id % 4) * 26 - 30)) }
                if (!win.minimized) {
                    val close = { vm.closeWindow(win.id) }
                    W95Window(
                        title = win.kind.title,
                        icon = win.kind.art(),
                        active = win.id == focused,
                        onClose = close,
                        onMinimize = { vm.minimizeWindow(win.id) },
                        onTitleDrag = { d -> offset += IntOffset(d.x.roundToInt(), d.y.roundToInt()) },
                        modifier = Modifier
                            .align(Alignment.Center)
                            .offset { offset }
                            .widthIn(max = 380.dp)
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
                            WinKind.Run -> RunContent(vm, close)
                            WinKind.Find -> FindContent(vm)
                            WinKind.ShutDown -> ShutDownContent(vm, close)
                            WinKind.DateTime -> DateTimeContent(close)
                            WinKind.Network -> NetworkContent(vm, close)
                            WinKind.SetHome -> SetHomeContent(vm, close)
                            WinKind.Update -> UpdateContent(vm, close)
                            WinKind.Icons -> IconsContent(vm, close)
                            WinKind.Explorer -> ExplorerContent(vm)
                            WinKind.LockScreen -> LockScreenContent(vm, close)
                            is WinKind.Message -> MessageContent(k, close)
                            is WinKind.Rename -> RenameContent(vm, File(k.path), close)
                            is WinKind.Delete -> DeleteContent(vm, File(k.path), close)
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
private fun MessageContent(k: WinKind.Message, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(k.icon.art(), 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(k.text, maxLines = 14, modifier = Modifier.weight(1f))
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
// Icons: the style for all programs, and per program
// ---------------------------------------------------------------------------------------------

@Composable
private fun IconsContent(vm: LauncherViewModel, close: () -> Unit) {
    W95Text("Show program icons as:", size = 13.sp)
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconStyle.entries.forEach { style ->
            W95Button(onClick = { vm.changeIconStyle(style) }, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                W95Text(style.label, size = 12.sp, bold = vm.iconStyle == style, maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    W95Text("Tap a program's button to give it its own style.", size = 12.sp, maxLines = 2)
    Spacer(Modifier.height(4.dp))
    LazyColumn(Modifier.fillMaxWidth().height(320.dp).bevel(raised = false, fill = W95.White)) {
        items(vm.apps, key = { it.id }) { app ->
            val own = vm.appIconStyles[app.id]
            // Cycle: follow the general style -> each style in turn (Windows 95 only if the app has one)
            val choices = listOf<IconStyle?>(null) + IconStyle.entries.filter { it != IconStyle.Win95 || app.win95Art != null }
            Row(
                Modifier.fillMaxWidth().height(46.dp).padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VisualIcon(vm.appVisual(app), 30.dp)
                Spacer(Modifier.width(8.dp))
                W95Text(app.label, size = 14.sp, modifier = Modifier.weight(1f))
                W95Button(
                    onClick = { vm.changeAppIconStyle(app, choices[(choices.indexOf(own) + 1) % choices.size]) },
                    minWidth = 96.dp,
                ) { W95Text(own?.label ?: "Default", size = 12.sp, bold = own != null, maxLines = 1) }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        W95Button(onClick = close, isDefault = true) { W95Text("OK") }
    }
}

// ---------------------------------------------------------------------------------------------
// Lock Screen Properties
// ---------------------------------------------------------------------------------------------

@Composable
private fun LockScreenContent(vm: LauncherViewModel, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp)) {
        W95Text("Logon screen", size = 13.sp, bold = true)
        Spacer(Modifier.height(4.dp))
        W95Checkbox(vm.lockScreenOn, "Show \"Welcome to Windows\" when the phone wakes", { vm.toggleLockScreen(it) })
        Spacer(Modifier.height(4.dp))
        W95Text(
            "Press OK on it to get to your PIN or fingerprint, which stay Android's own. " +
                "Needs \"Display over other apps\" and shows a small notification while on.",
            size = 12.sp, maxLines = 6,
        )
    }
    Spacer(Modifier.height(8.dp))
    Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp)) {
        W95Text("Lock screen wallpaper", size = 13.sp, bold = true)
        Spacer(Modifier.height(4.dp))
        W95Text("A Windows 95 sky with the flag, behind Android's own lock screen.", size = 12.sp, maxLines = 4)
        Spacer(Modifier.height(6.dp))
        W95Button(onClick = { vm.applyLockWallpaper() }) { W95Text("Use Windows 95 wallpaper") }
        vm.lockWallpaperStatus?.let {
            Spacer(Modifier.height(4.dp))
            W95Text(it, size = 12.sp, maxLines = 4)
        }
    }
    Spacer(Modifier.height(10.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        W95Button(onClick = close, isDefault = true) { W95Text("OK") }
    }
}

// ---------------------------------------------------------------------------------------------
// Windows Update
// ---------------------------------------------------------------------------------------------

@Composable
private fun UpdateContent(vm: LauncherViewModel, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.computer, 40.dp)
        Spacer(Modifier.width(14.dp))
        val p = vm.updateProgress
        W95Text(
            when {
                p == null -> "A newer version of Win95 Launcher is available (0.1.${vm.latestVersionCode})." +
                    "\n\nInstall it now? Your desktop stays as it is." +
                    "\n\nThe first time, Android asks you to allow updates; after that they install by themselves."
                p <= 100 -> "Downloading 0.1.${vm.latestVersionCode}...  $p%"
                else -> "Installing... Windows will restart in a moment."
            },
            maxLines = 14,
            modifier = Modifier.weight(1f),
        )
    }
    val p = vm.updateProgress
    if (p != null && p <= 100) {
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(20.dp).bevel(raised = false, thin = true).padding(2.dp)) {
            Box(Modifier.fillMaxWidth(p / 100f).fillMaxHeight().background(LocalW95Theme.current.highlight))
        }
    }
    Spacer(Modifier.height(8.dp))
    if (p == null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            W95Button(onClick = { vm.installUpdate() }, isDefault = true) { W95Text("Update") }
            W95Button(onClick = { vm.declineUpdate() }) { W95Text("Later") }
        }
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

    Box {
        Column {
            Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(
                    Modifier
                        .background(if (fileMenu) LocalW95Theme.current.highlight else Color.Transparent)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            fileMenu = !fileMenu
                        }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                ) { W95Text("File", size = 13.sp, color = if (fileMenu) W95.White else W95.Black) }
                listOf("Edit", "View", "Help").forEach {
                    Box(Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) { W95Text(it, size = 13.sp) }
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
                ) { if (checked) W95Text("✓", size = 13.sp, bold = true) }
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
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        PixelIcon(art, 40.dp)
        Spacer(Modifier.height(4.dp))
        W95Text(label, size = 12.sp, maxLines = 2, align = TextAlign.Center)
    }
}

// ---------------------------------------------------------------------------------------------
// Display Properties (pick the desktop colour)
// ---------------------------------------------------------------------------------------------

@Composable
private fun DisplayContent(vm: LauncherViewModel, close: () -> Unit) {
    var pending by remember { mutableStateOf(vm.wallpaper) }

    Box(Modifier.padding(start = 6.dp).bevel(raised = true).padding(horizontal = 10.dp, vertical = 4.dp)) {
        W95Text("Background", size = 13.sp)
    }
    Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        // little monitor
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(150.dp).height(110.dp).bevel(raised = true).padding(7.dp)) {
                Box(Modifier.fillMaxSize().bevel(raised = false, thin = true, fill = pending))
            }
            Box(Modifier.width(50.dp).height(8.dp).background(W95.Shadow))
            Box(Modifier.width(80.dp).height(6.dp).bevel(raised = true, thin = true))
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth()) { W95Text("Desktop colour:", size = 13.sp) }
        Spacer(Modifier.height(4.dp))
        WALLPAPERS.chunked(4).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                rowItems.forEach { (name, argb) ->
                    val c = Color(argb)
                    Column(
                        Modifier
                            .width(70.dp)
                            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                                pending = c
                            }
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier
                                .size(34.dp)
                                .bevel(raised = pending != c, thin = pending == c, fill = c)
                        )
                        Spacer(Modifier.height(3.dp))
                        W95Text(
                            name,
                            size = 11.sp,
                            bold = pending == c,
                            maxLines = 1,
                            align = TextAlign.Center,
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    // These two apply straight away.
    Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp)) {
        W95Text("Desktop icon size:", size = 13.sp)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ICON_SCALES.forEach { (name, scale) ->
                W95Button(onClick = { vm.changeIconScale(scale) }, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                    W95Text(name, size = 13.sp, bold = vm.iconScale == scale)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        W95Text("Programs bar:", size = 13.sp)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProgramsBar.entries.forEach { side ->
                W95Button(onClick = { vm.changeProgramsBar(side) }, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                    W95Text(side.label, size = 13.sp, bold = vm.programsBar == side, maxLines = 1)
                }
            }
        }
        if (vm.programsBar != ProgramsBar.Off) {
            Spacer(Modifier.height(4.dp))
            val toward = if (vm.programsBar == ProgramsBar.Right) "left" else "right"
            W95Checkbox(vm.programsBarSwipe, "Hide it: swipe $toward on the desktop to show it", { vm.toggleProgramsBarSwipe(it) })
        }
        Spacer(Modifier.height(8.dp))
        W95Text("Programs menu:", size = 13.sp)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ProgramsMenuStyle.entries.forEach { style ->
                W95Button(onClick = { vm.changeProgramsMenuStyle(style) }, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                    W95Text(style.label, size = 13.sp, bold = vm.programsMenuStyle == style, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(
            onClick = {
                vm.setWallpaper(pending)
                close()
            },
            isDefault = true,
            minWidth = 72.dp,
        ) { W95Text("OK") }
        W95Button(onClick = close, minWidth = 72.dp) { W95Text("Cancel") }
        W95Button(onClick = { vm.setWallpaper(pending) }, minWidth = 72.dp) { W95Text("Apply") }
    }
}

// ---------------------------------------------------------------------------------------------
// Run
// ---------------------------------------------------------------------------------------------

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
        W95Text("Open:")
        Spacer(Modifier.width(8.dp))
        W95TextField(text, { text = it }, Modifier.weight(1f), onDone = { go() })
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
        W95Text("Named:")
        Spacer(Modifier.width(8.dp))
        W95TextField(query, { query = it }, Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth().height(230.dp).bevel(raised = false, fill = W95.White)) {
        LazyColumn(Modifier.fillMaxSize()) {
            items(results, key = { it.id }) { app ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(42.dp)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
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
// Network (the PC bridge)
// ---------------------------------------------------------------------------------------------

@Composable
private fun NetworkContent(vm: LauncherViewModel, close: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(vm.bridgeEnabled) { vm.refreshBridgeAddress() }

    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.network, 40.dp)
        Spacer(Modifier.width(12.dp))
        W95Text(
            "Let the Win95 desktop app on your PC arrange this launcher and change its colours and icons.",
            maxLines = 5,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(6.dp))
    W95Checkbox(vm.bridgeEnabled, "Allow my PC to connect", { vm.toggleBridge(it) })

    if (vm.bridgeEnabled) {
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(10.dp)) {
            W95Text("Open this in your PC's browser", size = 12.sp, color = W95.Shadow)
            val alias = vm.bridgeAlias
            val port = vm.bridgeAddress.substringAfterLast(':', "")
            if (alias != null && !vm.bridgeAddress.startsWith("(")) {
                W95Text("http://$alias:$port", size = 17.sp, bold = true, maxLines = 2)
                W95Text("or http://" + vm.bridgeAddress, size = 13.sp, maxLines = 2)
            } else {
                W95Text(
                    if (vm.bridgeAddress.startsWith("(")) vm.bridgeAddress else "http://" + vm.bridgeAddress,
                    size = 17.sp, bold = true, maxLines = 2,
                )
            }
            Spacer(Modifier.height(8.dp))
            W95Text("(or type the address into the desktop app)", size = 12.sp, color = W95.Shadow, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            W95Text("Pairing code", size = 12.sp, color = W95.Shadow)
            W95Text(vm.bridgeToken, size = 22.sp, bold = true)
            Spacer(Modifier.height(8.dp))
            W95Text(
                if (vm.bridgeClients == 0) "No PC connected." else "${vm.bridgeClients} PC connected.",
                size = 13.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        W95Text("Name for this phone (optional; only you see it)", size = 12.sp, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        var name by remember { mutableStateOf(vm.aliasName) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            W95TextField(name, { name = it }, Modifier.weight(1f), onDone = { vm.setAlias(name) })
            Spacer(Modifier.width(4.dp))
            W95Text(".local")
            Spacer(Modifier.width(6.dp))
            W95Button(onClick = { vm.setAlias(name) }) { W95Text("Set") }
        }
        Spacer(Modifier.height(8.dp))
        W95Text(
            "Only use this on a network you trust. The connection is not encrypted.",
            size = 12.sp,
            maxLines = 3,
        )
    }
    vm.bridgeError?.let {
        Spacer(Modifier.height(6.dp))
        W95Text(it, size = 13.sp, color = Color(0xFFB00000), maxLines = 3)
    }

    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        if (vm.bridgeEnabled) {
            W95Button(onClick = { vm.regenerateToken() }, minWidth = 100.dp) { W95Text("New code") }
        }
        W95Button(onClick = close, isDefault = true, minWidth = 76.dp) { W95Text("OK") }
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

    W95Text("$monthName ${month.year}", bold = true, modifier = Modifier.padding(bottom = 6.dp))
    Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(6.dp)) {
        Row(Modifier.fillMaxWidth()) {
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
                            W95Text(day.toString(), size = 13.sp, color = if (isToday) W95.White else W95.Black)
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
