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
        val p = vm.update.updateProgress
        W95Text(
            when {
                p == null -> "A newer version of Win95 Launcher is available (0.1.${vm.update.latestVersionCode})." +
                    "\n\nInstall it now? Your desktop stays as it is." +
                    "\n\nThe first time, Android asks you to allow updates; after that they install by themselves."
                p <= 100 -> "Downloading 0.1.${vm.update.latestVersionCode}...  $p%"
                else -> "Installing... Windows will restart in a moment."
            },
            maxLines = 14,
            modifier = Modifier.weight(1f),
        )
    }
    val p = vm.update.updateProgress
    if (p != null && p <= 100) {
        Spacer(Modifier.height(6.dp))
        Box(Modifier.fillMaxWidth().height(20.dp).bevel(raised = false, thin = true).padding(2.dp)) {
            Box(Modifier.fillMaxWidth(p / 100f).fillMaxHeight().background(LocalW95Theme.current.highlight))
        }
    }
    Spacer(Modifier.height(8.dp))
    if (p == null) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
            W95Button(onClick = { vm.update.installUpdate() }, isDefault = true) { W95Text("Update") }
            W95Button(onClick = { vm.update.declineUpdate() }) { W95Text("Later") }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Display Properties (pick the desktop colour)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun DisplayContent(vm: LauncherViewModel, close: () -> Unit) {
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
            W95Checkbox(!vm.programsBarSwipe, "Always show", { vm.toggleProgramsBarAlwaysShow(it) })
            if (vm.programsBarSwipe) {
                W95Text("Swipe $toward on the desktop to show it.", size = 12.sp, color = W95.Shadow, maxLines = 2)
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    W95Text("Size:", size = 13.sp)
                    listOf(false to "Mini", true to "Full size").forEach { (full, name) ->
                        W95Button(onClick = { vm.changeProgramsBarFull(full) }, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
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
// Network (the PC bridge)
// ---------------------------------------------------------------------------------------------

@Composable
internal fun NetworkContent(vm: LauncherViewModel, close: () -> Unit) {
    androidx.compose.runtime.LaunchedEffect(vm.bridgeEnabled) { vm.refreshBridgeAddress() }

    // The other computers on the network: tap to see and control one (ui/PcWindow.kt).
    Row(
        Modifier
            .fillMaxWidth()
            .bevel(raised = false, fill = W95.White)
            .clickable { vm.openWindow(dev.win95.launcher.WinKind.RemotePc) }
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixelIcon(Art.remotePc, 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text("Remote PC - control your computer", size = 13.sp, maxLines = 2, modifier = Modifier.weight(1f))
    }
    Spacer(Modifier.height(8.dp))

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
            "Only use this on a network you trust. The connection is not encrypted, so it turns " +
                "itself off if the phone changes network or no PC connects for 30 minutes.",
            size = 12.sp,
            maxLines = 5,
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
