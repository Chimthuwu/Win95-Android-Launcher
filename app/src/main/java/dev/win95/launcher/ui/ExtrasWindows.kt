package dev.win95.launcher.ui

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
