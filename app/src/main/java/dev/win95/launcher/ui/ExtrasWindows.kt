package dev.win95.launcher.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.saver.SaverKind
import dev.win95.launcher.saver.SaverView
import dev.win95.launcher.sound.SoundEvent

/** Start > Settings > Sounds: each event's sound, the built-in one or a file of your own. */
@Composable
internal fun SoundsContent(vm: LauncherViewModel, close: () -> Unit) {
    val sounds = vm.sounds
    Column {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            W95Checkbox(sounds.on, "Play sounds", { sounds.turnOn(it) })
            W95Text("Silent and vibrate mode keep them quiet.", size = 12.sp, color = W95.Shadow, maxLines = 2)
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(horizontal = 6.dp, vertical = 2.dp)) {
                SoundEvent.entries.forEach { e ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            W95Checkbox(sounds.muted[e] != true, e.label, { sounds.setEnabled(e, it) })
                            sounds.own[e]?.let { W95Text(it, size = 11.sp, color = W95.Shadow, maxLines = 1) }
                        }
                        W95Button(onClick = { sounds.preview(e) }, minWidth = 40.dp, name = "Play ${e.label}") { W95Text("\u25B6", size = 13.sp) }
                        Spacer(Modifier.width(4.dp))
                        W95Button(onClick = { vm.browseSound(e) }, minWidth = 40.dp, name = "Choose a file for ${e.label}") { W95Text("...", size = 13.sp, bold = true) }
                        if (sounds.own[e] != null) {
                            Spacer(Modifier.width(4.dp))
                            W95Button(onClick = { sounds.useBuiltIn(e) }, minWidth = 40.dp, name = "Built-in sound for ${e.label}") { W95Text("\u21BA", size = 13.sp) }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = close, isDefault = true) { W95Text("OK") }
        }
    }
}

/** Display Properties > Screen Saver. */
@Composable
internal fun ScreenSaverContent(vm: LauncherViewModel, close: () -> Unit) {
    Column {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            W95Text("Screen saver:", size = 13.sp)
            Spacer(Modifier.height(4.dp))
            SaverKind.entries.forEach { kind ->
                W95Radio(vm.saverKind == kind, kind.label, { vm.changeSaver(kind) })
            }
            Spacer(Modifier.height(8.dp))
            W95Text("Starts while charging, when the desktop is left alone for:", size = 13.sp, maxLines = 3)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(1, 2, 5, 10).forEach { minutes ->
                    W95Button(onClick = { vm.changeSaverWait(minutes) }, chosen = vm.saverWait == minutes, minWidth = 0.dp, modifier = Modifier.weight(1f)) {
                        W95Text("$minutes min", size = 13.sp, bold = vm.saverWait == minutes, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            W95Button(onClick = { vm.previewSaver() }, enabled = vm.saverKind != SaverKind.None) { W95Text("Preview", size = 13.sp) }
            Spacer(Modifier.height(8.dp))
            W95Text(
                "To run it over other apps and the lock screen too, choose Win95 Launcher in Android's own screen saver setting, where your phone has one.",
                size = 12.sp, maxLines = 5,
            )
            Spacer(Modifier.height(4.dp))
            W95Button(onClick = { vm.openDreamSettings() }) { W95Text("Android screen saver...", size = 13.sp) }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = close, isDefault = true) { W95Text("OK") }
        }
    }
}

/** The screen saver over the launcher. Any touch puts it away. */
@Composable
fun SaverLayer(vm: LauncherViewModel) {
    if (!vm.saverShown) return
    val view = LocalView.current
    androidx.compose.runtime.DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    // Left on all night it would wear the screen and warm the phone: after a while the screen may sleep.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(30 * 60_000L)
        view.keepScreenOn = false
    }
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown().consume()
                vm.saverShown = false
            }
        }
    ) {
        AndroidView(factory = { SaverView(it, vm.saverKind) }, modifier = Modifier.fillMaxSize())
    }
}

/** Start > Help: a categorized help window like classic Windows Help. */
@Composable
internal fun HelpContent(vm: LauncherViewModel, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(W95.Face)) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(12.dp)) {
            HelpSection("Getting Started") {
                HelpItem("Tap an icon", "Opens the app, folder, or window.")
                HelpItem("Press and hold", "Shows the item's menu (rename, delete, properties...). Drag to move.")
                HelpItem("Drop on Recycle Bin", "Removes a shortcut from the desktop (does not uninstall the app).")
                HelpItem("Press and hold desktop", "Opens Display Properties for wallpaper, icons, screen saver.")
            }
            HelpSection("Start Menu") {
                HelpItem("Programs", "All installed apps. Press and hold one to create a desktop shortcut.")
                HelpItem("Settings", "Control Panel, Display, Icons, Lock Screen, Sounds, Network, Default Home, Windows Update, About.")
                HelpItem("Documents", "Opens the file explorer at your Documents folder.")
                HelpItem("Find", "Search for files/folders or programs by name.")
                HelpItem("Run...", "Type a command (e.g. \"cmd\", \"calc\", \"notepad\", a URL, or a package name) and press Enter to launch it.")
                HelpItem("Help", "Opens this help window.")
                HelpItem("Shut Down...", "Restart, shut down, or exit the launcher.")
            }
            HelpSection("Network Neighborhood") {
                HelpItem("What it is", "Shows nearby devices on your local network (PC Remote, other phones, servers).")
                HelpItem("PC Remote", "Pair this phone with the Windows desktop app to transfer files, type on the phone from the PC, and mirror notifications.")
                HelpItem("Pairing", "Open Network Neighborhood, tap a device, enter the code shown on the other screen.")
            }
            HelpSection("Desktop & Icons") {
                HelpItem("Arrange", "Drag icons anywhere. Press and hold the background > Properties > Icons to change size or layout.")
                HelpItem("Change Icon", "Press and hold a shortcut > Properties > Change Icon... to pick a pastel or classic icon.")
                HelpItem("Pastel style", "Start > Settings > Icons > Icon style: Pastel gives every icon a cohesive hand-drawn look.")
                HelpItem("CRT screen", "Display Properties > Icons > CRT screen for scanlines and dark corners.")
            }
            HelpSection("Tips") {
                HelpItem("Quick Settings", "Swipe down from the status bar (or Start > Run > type \"quicksettings\").")
                HelpItem("Screen saver", "Starts while charging after the idle timeout. Tap to dismiss.")
                HelpItem("Briefcase", "Sync a folder with your PC over the local network.")
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = close, isDefault = true) { W95Text("OK") }
        }
    }
}

@Composable
private fun HelpSection(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        W95Text(title, size = 14.sp, bold = true, color = W95.Black)
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(8.dp)) {
            content()
        }
    }
}

@Composable
private fun HelpItem(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        W95Text(title, size = 13.sp, bold = true, color = W95.Black)
        W95Text(description, size = 12.sp, color = W95.Black, maxLines = 3)
    }
}
