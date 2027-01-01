package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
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

// The windows under Start > Settings (and Display Properties). Split from Windows.kt.

// ---------------------------------------------------------------------------------------------
// Icons: the style for all programs, and per program
// ---------------------------------------------------------------------------------------------

@Composable
internal fun IconsContent(vm: LauncherViewModel, close: () -> Unit) {
    W95Text("Show program icons as:", size = 13.sp)
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        IconStyle.entries.forEach { style ->
            W95Button(onClick = { vm.changeIconStyle(style) }, chosen = vm.iconStyle == style, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                W95Text(style.label, size = 12.sp, bold = vm.iconStyle == style, maxLines = 1)
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    if (vm.iconStyle == IconStyle.Pastel) {
        W95Checkbox(vm.pastelWindows, "Put app logos in little windows", { vm.togglePastelWindows(it) })
    }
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
                    name = "Icon style of ${app.label}: ${own?.label ?: "Default"}",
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
internal fun LockScreenContent(vm: LauncherViewModel, close: () -> Unit) {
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
internal fun UpdateContent(vm: LauncherViewModel, close: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.computer, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            "A newer version of Win95 Launcher is available (0.1.${vm.update.latestVersionCode})." +
                "\n\nInstall it now? Your desktop stays as it is." +
                "\n\nThe first time, Android asks you to allow updates; after that they install by themselves.",
            maxLines = 14,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        W95Button(onClick = { vm.update.installUpdate() }, isDefault = true) { W95Text("Update") }
        W95Button(onClick = { vm.update.declineUpdate() }) { W95Text("Later") }
    }
}

/** Asks before a backed up layout replaces the desktop. */
@Composable
internal fun LayoutRestoreContent(vm: LauncherViewModel, layer: String, close: () -> Unit) {
    val b = vm.layout.pending ?: return
    val text = remember(b) { vm.layout.question(b) }
    Column {
        Row(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(8.dp), verticalAlignment = Alignment.Top) {
            PixelIcon(Art.help, 40.dp)
            Spacer(Modifier.width(14.dp))
            W95Text(text, maxLines = 24, modifier = Modifier.weight(1f).readerStart(layer))
        }
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            W95Button(onClick = { close(); vm.layout.confirm() }, isDefault = true) { W95Text("Yes") }
            W95Button(onClick = close) { W95Text("No") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Display Properties (pick the desktop colour)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun DisplayContent(vm: LauncherViewModel, close: () -> Unit) {
    var pending by remember { mutableStateOf(vm.wallpaper) }

    var tab by remember { mutableStateOf(0) }
    Row(Modifier.padding(start = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        listOf("Background", "Icons").forEachIndexed { i, name ->
            Box(
                Modifier
                    .press(role = Role.Tab) { tab = i }
                    .semantics { selected = tab == i }
                    .bevel(raised = true)
                    .padding(horizontal = 12.dp, vertical = if (tab == i) 6.dp else 4.dp),
            ) { W95Text(name, size = 13.sp, bold = tab == i) }
        }
    }
    if (tab == 1) {
        Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp).verticalScroll(rememberScrollState())) {
            IconsContent(vm, close)
        }
        return
    }

    // On its side the phone is too low for all of it: the buttons stay, the rest scrolls.
    Column {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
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
                                    .press(role = Role.RadioButton) {
                                        pending = c
                                    }
                                    .semantics { selected = pending == c }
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
                        W95Button(onClick = { vm.changeIconScale(scale) }, chosen = vm.iconScale == scale, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                            W95Text(name, size = 13.sp, bold = vm.iconScale == scale)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                W95Text("Programs bar:", size = 13.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProgramsBar.entries.forEach { side ->
                        W95Button(onClick = { vm.changeProgramsBar(side) }, chosen = vm.programsBar == side, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                            W95Text(side.label, size = 13.sp, bold = vm.programsBar == side, maxLines = 1)
                        }
                    }
                }
                if (vm.programsBar != ProgramsBar.Off) {
                    Spacer(Modifier.height(4.dp))
                    val toward = if (vm.programsBar == ProgramsBar.Right) "left" else "right"
                    W95Checkbox(!vm.programsBarSwipe, "Always show", { vm.toggleProgramsBarAlwaysShow(it) })
                    if (vm.programsBarSwipe) {
                        W95Text("Swipe $toward on the desktop to show it.", size = 12.sp, color = W95.Shadow, maxLines = 2)
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            W95Text("Size:", size = 13.sp)
                            listOf(false to "Mini", true to "Full size").forEach { (full, name) ->
                                W95Button(onClick = { vm.changeProgramsBarFull(full) }, chosen = vm.programsBarFull == full, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                                    W95Text(name, size = 13.sp, bold = vm.programsBarFull == full, maxLines = 1)
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                W95Text("Programs menu:", size = 13.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ProgramsMenuStyle.entries.forEach { style ->
                        W95Button(onClick = { vm.changeProgramsMenuStyle(style) }, chosen = vm.programsMenuStyle == style, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                            W95Text(style.label, size = 13.sp, bold = vm.programsMenuStyle == style, maxLines = 1)
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp)) {
                W95Checkbox(CrtMode.crt, "CRT screen (scanlines, dark corners)", { vm.setCrt(it) })
                if (CrtMode.crt) W95Checkbox(CrtMode.flicker, "Rolling flicker", { vm.setCrtFlicker(it) })
                W95Checkbox(vm.badgesOn, "Notification badges on icons", { vm.toggleBadges(it) })
                if (vm.badgesOn && !vm.badgeAccess) {
                    W95Text("Android has to let the launcher see your notifications. Badges only count them.", size = 12.sp, maxLines = 3)
                    Spacer(Modifier.height(4.dp))
                    W95Button(onClick = { vm.openBadgeAccess() }) { W95Text("Allow access...", size = 13.sp) }
                }
                W95Checkbox(vm.win95Notices, "Swipe down shows a Windows 95 notification window", { vm.toggleWin95Notices(it) })
                if (vm.win95Notices && !vm.badgeAccess) {
                    W95Text("It needs the same access as the badges; until then you get Android's shade.", size = 12.sp, maxLines = 3)
                    Spacer(Modifier.height(4.dp))
                    W95Button(onClick = { vm.openBadgeAccess() }) { W95Text("Allow access...", size = 13.sp) }
                }
                Spacer(Modifier.height(6.dp))
                W95Button(onClick = { vm.openWindow(WinKind.ScreenSaver) }, modifier = Modifier.fillMaxWidth()) { W95Text("Screen Saver...", size = 13.sp) }
            }
            Spacer(Modifier.height(8.dp))
            Column(Modifier.fillMaxWidth().bevel(raised = true).padding(10.dp)) {
                W95Text("Desktop layout:", size = 13.sp)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    W95Button(onClick = { vm.layout.backUp() }, minWidth = 0.dp, modifier = Modifier.weight(1f), name = "Back up the desktop layout") { W95Text("Back Up...", size = 13.sp, maxLines = 1) }
                    W95Button(onClick = { vm.layout.restore() }, minWidth = 0.dp, modifier = Modifier.weight(1f), name = "Restore a desktop layout") { W95Text("Restore...", size = 13.sp, maxLines = 1) }
                }
                if (vm.canUndoRestore) {
                    Spacer(Modifier.height(6.dp))
                    W95Button(onClick = { vm.layout.undo() }, minWidth = 0.dp, modifier = Modifier.fillMaxWidth()) { W95Text("Undo Restore", size = 13.sp) }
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
}
