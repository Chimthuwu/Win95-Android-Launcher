@file:OptIn(ExperimentalLayoutApi::class)

package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import dev.win95.launcher.ActiveModule
import dev.win95.launcher.ActiveModuleState
import dev.win95.launcher.AppEntry
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.bridge.BridgeState
import dev.win95.launcher.MenuItem
import dev.win95.launcher.SYS_BRIEFCASE
import dev.win95.launcher.Visual
import dev.win95.launcher.WinKind
import dev.win95.launcher.asGb
import dev.win95.launcher.diskInfo
import dev.win95.launcher.media.MediaSessions
import dev.win95.launcher.media.clockText
import dev.win95.launcher.media.sliderFraction
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

// The CD Player's green-on-black display.
private val LCD = Color(0xFF33FF33)
private val LCD_DIM = Color(0xFF1FA81F)

/**
 * The Active Desktop panel: a strip of miniature Windows 95 utilities (Quick Launch, Recent
 * Programs, a CD Player, Notepad, System Monitor, and the optional extras) that slides over the
 * desktop without moving a single icon. Which modules are on, in what order, is set in Active
 * Desktop Properties and survives process death (LauncherViewModel.restoreActiveDesktop).
 */
@Composable
fun ActiveDesktopPanel(
    vm: LauncherViewModel,
    statusTop: Dp,
    modifier: Modifier = Modifier,
    onPicked: () -> Unit = {},
) {
    val theme = LocalW95Theme.current
    Column(
        modifier
            .readerPane("Active Desktop")
            .fillMaxHeight()
            .fillMaxWidth(0.88f)
            .widthIn(max = 420.dp)
            .background(W95.Face)
            .bevel(raised = true)
    ) {
        // The title bar runs up behind the status-bar icons: white Android status icons stay
        // readable on the navy, the way a maximised Win95 window meets the top of the screen.
        Row(
            Modifier
                .fillMaxWidth()
                .background(Brush.horizontalGradient(listOf(theme.titleStart, theme.titleEnd)))
                .padding(top = statusTop)
                .height(22.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(Art.programs, 13.dp)
            Spacer(Modifier.width(4.dp))
            W95Text("Active Desktop", color = W95.White, bold = true, size = 12.sp, modifier = Modifier.weight(1f).readerStart(Layer.ACTIVE_DESKTOP).semantics { heading() })
            MiniTitleButton("Props", "Active Desktop Properties") { vm.openWindow(WinKind.ActiveDesktopProps) }
            Spacer(Modifier.width(2.dp))
            MiniTitleButton("X", "Close Active Desktop") { onPicked() }
        }
        MenuSeparatorLine()

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 3.dp, vertical = 3.dp),
        ) {
            var shown = 0
            for (state in vm.activeModules) {
                if (!state.enabled) continue
                shown++
                key(state.module) {
                    ActiveModuleCard(vm, state, onPicked)
                }
                Spacer(Modifier.height(4.dp))
            }
            if (shown == 0) {
                W95Text("All modules are off. Properties turns them back on.", size = 11.sp, maxLines = 2, modifier = Modifier.padding(4.dp))
            }
            Spacer(Modifier.height(2.dp))
            W95Text(
                "Swipe away, tap outside, or press Back to close.",
                size = 10.sp,
                color = W95.Shadow,
                maxLines = 1,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** One module: a thin navy caption bar (icon, name, fold button) over its content. */
@Composable
private fun ActiveModuleCard(vm: LauncherViewModel, state: ActiveModuleState, onPicked: () -> Unit) {
    val theme = LocalW95Theme.current
    Column(Modifier.fillMaxWidth().bevel(raised = true)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(Brush.horizontalGradient(listOf(theme.titleStart, theme.titleEnd)))
                .padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(artOf(state.module), 11.dp)
            Spacer(Modifier.width(4.dp))
            W95Text(state.module.label, color = W95.White, bold = true, size = 11.sp, modifier = Modifier.weight(1f).semantics { heading() })
            MiniTitleButton(if (state.collapsed) "+" else "-", (if (state.collapsed) "Unfold " else "Fold ") + state.module.label) {
                vm.setActiveModuleCollapsed(state.module, !state.collapsed)
            }
        }
        if (!state.collapsed) {
            Column(Modifier.padding(4.dp)) {
                when (state.module) {
                    ActiveModule.QuickLaunch -> QuickLaunchBody(vm, onPicked)
                    ActiveModule.Recent -> RecentBody(vm, onPicked)
                    ActiveModule.MediaPlayer -> MediaPlayerBody()
                    ActiveModule.Notepad -> NotepadBody(vm, onPicked)
                    ActiveModule.SysMon -> SysMonBody()
                    ActiveModule.PcLink -> PcLinkBody(vm, onPicked)
                    ActiveModule.Calendar -> CalendarBody()
                    ActiveModule.ControlPanel -> ControlPanelBody(vm, onPicked)
                    ActiveModule.Games -> GamesBody(vm, onPicked)
                }
            }
        }
    }
}

private fun artOf(module: ActiveModule): PixelArt = when (module) {
    ActiveModule.QuickLaunch -> Art.programs
    ActiveModule.Recent -> Art.appClock
    ActiveModule.MediaPlayer -> Art.fileAudio
    ActiveModule.Notepad -> Art.fileText
    ActiveModule.SysMon -> Art.computer
    ActiveModule.PcLink -> Art.network
    ActiveModule.Calendar -> Art.appCalendar
    ActiveModule.ControlPanel -> Art.controlPanel
    ActiveModule.Games -> Art.cards
}

/** A small bevelled title-bar button (Props, close, fold). 24x18dp: small, but an easy touch. */
@Composable
private fun MiniTitleButton(label: String, name: String, onClick: () -> Unit) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    Box(
        Modifier
            .widthIn(min = 24.dp)
            .height(18.dp)
            .press(interactions, onClick = onClick)
            .semantics { contentDescription = name }
            .bevel(raised = !pressed),
        contentAlignment = Alignment.Center,
    ) {
        W95Text(label, size = 10.sp, bold = true, modifier = Modifier.unread())
    }
}

/** A sunken white status line, the way Win95 dialog pages list values. */
@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        Modifier
            .semantics(mergeDescendants = true) { }
            .fillMaxWidth()
            .bevel(raised = false, thin = true, fill = W95.White)
            .padding(horizontal = 4.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        W95Text(label, size = 10.sp, bold = true, modifier = Modifier.width(52.dp))
        W95Text(value, size = 10.sp, maxLines = 1, modifier = Modifier.weight(1f))
    }
}

/** A classic menu-strip word; highlights navy while its menu is open. */
@Composable
private fun MenuWord(label: String, open: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .background(if (open) LocalW95Theme.current.highlight else Color.Transparent)
            .press(clickLabel = if (open) "Close menu" else "Open menu", onClick = onClick)
            .padding(horizontal = 5.dp, vertical = 2.dp),
    ) {
        W95Text(label, size = 11.sp, color = if (open) W95.White else W95.Black)
    }
}

// -----------------------------------------------------------------------------------------
// Quick Launch
// -----------------------------------------------------------------------------------------

/** Pinned programs as a desktop-style icon grid; long-press one for unpin/rearrange. */
@Composable
private fun QuickLaunchBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    val pinned = vm.quickLaunch.mapNotNull { id -> vm.apps.firstOrNull { it.id == id } }
    if (pinned.isEmpty()) {
        W95Text(
            "Nothing pinned. Long-press a program for \"Pin to Quick Launch\".",
            size = 11.sp,
            maxLines = 2,
            modifier = Modifier.padding(2.dp),
        )
        Spacer(Modifier.height(3.dp))
    }
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        pinned.forEach { app -> QuickLaunchCell(vm, app, onPicked) }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        W95Button(onClick = { onPicked(); vm.openWindow(WinKind.MyComputer) }, minWidth = 0.dp) {
            W95Text("Add Program...", size = 10.sp)
        }
    }
}

/** One pinned program: a desktop-style cell (icon over label). */
@Composable
private fun QuickLaunchCell(vm: LauncherViewModel, app: AppEntry, onPicked: () -> Unit) {
    val origin = remember { arrayOf(Offset.Zero) }
    Column(
        Modifier
            .width(58.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    clickLabel = "Open",
                    onClick = { onPicked(); vm.launch(app) },
                    onMenu = { vm.showContext(origin[0] + Offset(40f, 40f), vm.quickMenu(app)) },
                )
            )
            .pointerInput(app.id) {
                detectTapGestures(
                    onTap = {
                        onPicked()
                        vm.launch(app)
                    },
                    onLongPress = { at -> vm.showContext(origin[0] + at, vm.quickMenu(app)) },
                )
            }
            .padding(vertical = 1.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        VisualIcon(vm.appVisual(app), 28.dp)
        W95Text(app.label, size = 9.sp, maxLines = 1, align = TextAlign.Center)
    }
}

// -----------------------------------------------------------------------------------------
// Recent Programs
// -----------------------------------------------------------------------------------------

/** The last programs opened, newest first, like the classic Programs menu. */
@Composable
private fun RecentBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    val recent = vm.recentPrograms.mapNotNull { id -> vm.apps.firstOrNull { it.id == id } }
    if (recent.isEmpty()) {
        W95Text("No programs have been opened yet.", size = 11.sp, modifier = Modifier.padding(2.dp))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        recent.take(8).forEach { app ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .press {
                        onPicked()
                        vm.launch(app)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VisualIcon(vm.appVisual(app), 18.dp)
                Spacer(Modifier.width(6.dp))
                W95Text(app.label, size = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
            }
        }
        Spacer(Modifier.height(2.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            W95Text("${recent.size} program(s)", size = 10.sp, color = W95.Shadow, modifier = Modifier.weight(1f))
            W95Button(onClick = { vm.clearRecent() }, minWidth = 0.dp) { W95Text("Clear", size = 10.sp) }
        }
    }
}

// -----------------------------------------------------------------------------------------
// Media Player (a miniature CD Player)
// -----------------------------------------------------------------------------------------

@Composable
private fun MediaPlayerBody() {
    val ctx = LocalContext.current
    // Keeps the readout (and the permission state) fresh while the panel is open.
    LaunchedEffect(Unit) {
        while (true) {
            MediaSessions.refresh(ctx)
            MediaSessions.timeline.settle()
            delay(1000)
        }
    }
    if (!MediaSessions.granted) {
        Row(Modifier.fillMaxWidth().padding(2.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelIcon(Art.fileAudio, 26.dp)
            Spacer(Modifier.width(6.dp))
            W95Text(
                "Notification access is needed to read the phone's active media sessions.",
                size = 11.sp,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = { MediaSessions.openSettings(ctx) }, minWidth = 0.dp) {
                W95Text("Allow access...", size = 11.sp)
            }
        }
        return
    }
    val appLabel = remember(MediaSessions.appName) {
        MediaSessions.appName?.let { pkg ->
            runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
        }
    }
    // Some players (radio, mostly) play without saying what.
    val title = MediaSessions.title ?: if (MediaSessions.active) "Unknown track" else null
    if (title == null) {
        Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true, fill = W95.Black).padding(horizontal = 6.dp, vertical = 5.dp)) {
            W95Text("Stopped", size = 11.sp, color = LCD_DIM)
        }
        return
    }
    val length = MediaSessions.timeline.playback.durationMs
    Column(Modifier.fillMaxWidth()) {
        // The display: green on black, track and artist, elapsed and total.
        Row(
            Modifier.fillMaxWidth().bevel(raised = false, thin = true, fill = W95.Black).padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val art = MediaSessions.albumArt
            if (art != null) {
                VisualIcon(Visual.Img(art, smooth = true), 34.dp)
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                W95Text(title, size = 12.sp, bold = true, color = LCD, maxLines = 1)
                W95Text(
                    listOfNotNull(appLabel, MediaSessions.artist).joinToString(" - ").ifEmpty { " " },
                    size = 10.sp,
                    color = LCD_DIM,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.semantics(mergeDescendants = true) { }, horizontalAlignment = Alignment.End) {
                PositionText(14.sp)
                if (length > 0) W95Text("of " + clockText(length), size = 9.sp, color = LCD_DIM)
            }
        }
        // (No length, as with live radio: only the elapsed time.)
        if (length > 0) SeekBar() else Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
            W95Button(onClick = { MediaSessions.previous() }, enabled = MediaSessions.canPrev, minWidth = 42.dp, name = "Previous track") {
                W95Text("|<", size = 12.sp, color = if (MediaSessions.canPrev) W95.Black else W95.Shadow)
            }
            W95Button(onClick = { MediaSessions.playPause() }, isDefault = true, minWidth = 42.dp, name = if (MediaSessions.playing) "Pause" else "Play") {
                W95Text(if (MediaSessions.playing) "II" else ">", size = 12.sp, bold = true)
            }
            if (MediaSessions.canStop) {
                W95Button(onClick = { MediaSessions.stop() }, minWidth = 42.dp, name = "Stop") { W95Text("[]", size = 12.sp) }
            }
            W95Button(onClick = { MediaSessions.next() }, enabled = MediaSessions.canNext, minWidth = 42.dp, name = "Next track") {
                W95Text(">|", size = 12.sp, color = if (MediaSessions.canNext) W95.Black else W95.Shadow)
            }
        }
        Spacer(Modifier.height(3.dp))
        VolumeSlider()
    }
}

/** The playhead, a few times a second and whenever it is moved. */
@Composable
private fun playhead(): Long {
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(400)
            MediaSessions.timeline.settle()
            tick++
        }
    }
    return key(tick) { MediaSessions.timeline.position() }
}

/** The elapsed time, ticking; the CD Player's big green readout. Shows where a held playhead would go. */
@Composable
private fun PositionText(size: TextUnit) {
    W95Text(clockText(playhead()), size = size, bold = true, color = LCD)
}

private val SEEK_THUMB = 10.dp

/**
 * A trackbar: a sunken groove with a raised thumb to drag; a tap jumps there. For players that show a
 * length but can't seek it is only a gauge: no thumb, dimmed.
 */
@Composable
private fun SeekBar() {
    val media = MediaSessions
    val line = media.timeline
    val now = playhead()
    val length = line.playback.durationMs
    val can = line.playback.canSeek
    val frac = if (length > 0) (now.toFloat() / length).coerceIn(0f, 1f) else 0f
    // The panel can close under a finger that is still down.
    DisposableEffect(Unit) { onDispose { line.letGo() } }

    val spoken = line.spoken()
    var bar = Modifier.fillMaxWidth().height(22.dp).semantics {
        timeline(spoken, length, line.steps, if (can) { to -> line.holdSpoken(to); media.release() } else null)
    }
    if (can) {
        // Not keyed by the track: the timeline itself lets go when that changes.
        bar = bar
            .pointerInput(Unit) {
                detectTapGestures { at -> line.hold(seekTarget(at.x)); media.release() }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { at -> line.hold(seekTarget(at.x)) },
                    onDragEnd = { media.release() },
                    onDragCancel = { line.letGo() },
                ) { change, _ -> line.move(seekTarget(change.position.x)) }
            }
    }
    Box(bar) {
        Box(
            Modifier.align(Alignment.Center).fillMaxWidth().height(if (can) 6.dp else 8.dp)
                .bevel(raised = false, thin = true, fill = W95.Black).padding(1.dp),
        ) {
            Box(Modifier.align(AbsoluteAlignment.CenterLeft).fillMaxWidth(frac).fillMaxHeight().background(if (can) LCD else LCD_DIM))
        }
        if (can) {
            Box(
                Modifier.align(BiasAbsoluteAlignment(frac * 2 - 1, 0f)).width(SEEK_THUMB).height(16.dp)
                    .bevel(raised = !line.dragging, fill = W95.Face),
            )
        }
    }
}

/** The time that belongs to a finger at [x] on the trackbar. */
private fun PointerInputScope.seekTarget(x: Float): Long =
    (sliderFraction(x, size.width.toFloat(), SEEK_THUMB.toPx()).toDouble() * MediaSessions.timeline.playback.durationMs).toLong()

/** STREAM_MUSIC volume as a slim fader, the way the CD Player offers a volume control. */
@Composable
private fun VolumeSlider() {
    val ctx = LocalContext.current
    val am = remember { ctx.getSystemService(AudioManager::class.java) }
    val max = remember { am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 0 }
    if (am == null || max <= 0) return
    var vol by remember { mutableStateOf(am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()) }
    fun setVolume(frac: Float) {
        val v = (frac.coerceIn(0f, 1f) * max).roundToInt()
        am.setStreamVolume(AudioManager.STREAM_MUSIC, v, 0)
        vol = v.toFloat()
    }
    // The phone's own volume keys and other apps move it too.
    LaunchedEffect(Unit) {
        while (true) {
            vol = am.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
            delay(1000)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Text("Vol", size = 10.sp, bold = true, modifier = Modifier.unread())
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .weight(1f)
                .height(14.dp)
                .bevel(raised = false, thin = true, fill = W95.Black)
                .semantics { slider("Volume", vol, max.toFloat(), max) { setVolume(it / max) } }
                .pointerInput(max) {
                    detectTapGestures { at -> setVolume(at.x / size.width) }
                }
                .pointerInput(max) {
                    detectHorizontalDragGestures { change, _ ->
                        setVolume(change.position.x / size.width)
                    }
                }
                .padding(1.dp),
        ) {
            Box(Modifier.fillMaxWidth(vol / max).fillMaxHeight().background(LCD_DIM))
        }
    }
}

// -----------------------------------------------------------------------------------------
// Notepad
// -----------------------------------------------------------------------------------------

/** A miniature Notepad: a File menu strip, a white page, and the note saved as you type. */
@Composable
private fun NotepadBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    var fileMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            MenuWord("File", fileMenu) { fileMenu = !fileMenu }
            Spacer(Modifier.weight(1f))
            W95Text("Saved as you type", size = 9.sp, color = W95.Shadow)
        }
        Box(
            Modifier
                .fillMaxWidth()
                .height(84.dp)
                .bevel(raised = false, fill = W95.White)
                .padding(3.dp),
        ) {
            BasicTextField(
                value = vm.notepadText,
                onValueChange = { vm.setNotepad(it) },
                textStyle = TextStyle(color = W95.Black, fontSize = 12.sp, fontFamily = W95.Font),
                cursorBrush = SolidColor(W95.Black),
                modifier = Modifier.fillMaxSize().semantics(mergeDescendants = true) { },
                decorationBox = { field -> FieldLabel("Note", field) },
            )
        }
        if (fileMenu) {
            val y = with(LocalDensity.current) { 16.dp.roundToPx() }
            Popup(alignment = Alignment.TopStart, offset = IntOffset(0, y), onDismissRequest = { fileMenu = false }) {
                W95MenuList(
                    listOf(
                        MenuItem("Larger window...") {
                            fileMenu = false
                            onPicked()
                            vm.openWindow(WinKind.Notepad)
                        },
                        MenuItem("Clear") {
                            fileMenu = false
                            vm.setNotepad("")
                        },
                    ),
                    onDismiss = { fileMenu = false },
                )
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// System Monitor
// -----------------------------------------------------------------------------------------

/** Battery, memory, storage and network as segmented meters, refreshed every couple of seconds. */
@Composable
private fun SysMonBody() {
    val ctx = LocalContext.current
    var battery by remember { mutableStateOf<BatteryReadout?>(null) }
    var memoryFrac by remember { mutableStateOf(0f) }
    var memoryText by remember { mutableStateOf("Reading...") }
    var driveFrac by remember { mutableStateOf(0f) }
    var driveText by remember { mutableStateOf("") }
    var network by remember { mutableStateOf("") }
    val rx0 = remember { TrafficStats.getTotalRxBytes() }
    val tx0 = remember { TrafficStats.getTotalTxBytes() }

    LaunchedEffect(Unit) {
        while (true) {
            battery = batteryInfo(ctx)
            val mi = ActivityManager.MemoryInfo()
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            memoryFrac = if (mi.totalMem > 0) ((mi.totalMem - mi.availMem).toFloat() / mi.totalMem).coerceIn(0f, 1f) else 0f
            memoryText = "${mi.availMem.asGb()} free"
            val d = diskInfo()
            driveFrac = if (d.total > 0) (d.used.toFloat() / d.total).coerceIn(0f, 1f) else 0f
            driveText = "${d.free.asGb()} free"
            network = networkText(ctx, TrafficStats.getTotalRxBytes() - rx0, TrafficStats.getTotalTxBytes() - tx0)
            delay(2000)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        val b = battery
        MeterRow("Battery", b?.text ?: "Unknown", b?.frac ?: 0f, b?.words)
        MeterRow("Memory", memoryText, memoryFrac)
        MeterRow("Drive C:", driveText, driveFrac)
        Row(Modifier.semantics(mergeDescendants = true) { }.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            W95Text("Network", size = 10.sp, bold = true, modifier = Modifier.width(48.dp))
            W95Text(network, size = 10.sp, maxLines = 1, modifier = Modifier.weight(1f))
        }
    }
}

/** One battery reading: its fraction and label. */
private data class BatteryReadout(val frac: Float, val text: String, val words: String)

private fun batteryInfo(ctx: Context): BatteryReadout? {
    return try {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (pct < 0) null else BatteryReadout(pct / 100f, "$pct%${if (charging) " chg" else ""}", batteryWords(pct, charging).orEmpty())
    } catch (_: Exception) {
        null
    }
}

private fun networkText(ctx: Context, rxBytes: Long, txBytes: Long): String {
    val kind = try {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        when {
            caps == null -> "No connection"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile data"
            else -> "Connected"
        }
    } catch (_: Exception) {
        "Connected"
    }
    val down = rxBytes.coerceAtLeast(0) / (1024 * 1024)
    val up = txBytes.coerceAtLeast(0) / (1024 * 1024)
    return if (down + up > 0) "$kind ($down MB down / $up MB up)" else kind
}

/** Label, a segmented meter in a sunken well, and the value: the System Monitor's gauge look. */
@Composable
private fun MeterRow(label: String, value: String, frac: Float, words: String? = null) {
    val theme = LocalW95Theme.current
    Row(
        Modifier.readAs(words ?: "$label $value").fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        W95Text(label, size = 10.sp, bold = true, modifier = Modifier.width(48.dp))
        Box(Modifier.weight(1f).height(13.dp).bevel(raised = false, thin = true, fill = W95.White).padding(1.dp)) {
            val segments = 14
            val filled = (frac.coerceIn(0f, 1f) * segments).roundToInt()
            Row(Modifier.fillMaxHeight()) {
                repeat(segments) { i ->
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .padding(horizontal = 0.5.dp)
                            .background(if (i < filled) theme.highlight else Color.Transparent),
                    )
                }
            }
        }
        Spacer(Modifier.width(6.dp))
        W95Text(value, size = 9.sp, maxLines = 1, modifier = Modifier.width(64.dp), align = TextAlign.End)
    }
}

// -----------------------------------------------------------------------------------------
// Network Neighborhood (optional)
// -----------------------------------------------------------------------------------------

/** The paired PC: name, status, and what the existing PC bridge can do from here. */
@Composable
private fun PcLinkBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    LaunchedEffect(Unit) {
        if (vm.linkedPc == null) {
            vm.loadAwayPc()
            vm.checkAwayPc()
        }
        vm.loadWake()
    }
    val pc = vm.linkedPc
    val away = vm.awayPc
    if (pc == null && away == null) {
        W95Text("No computer is paired with this phone.", size = 11.sp, maxLines = 2, modifier = Modifier.padding(2.dp))
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Network) }, minWidth = 0.dp) {
                W95Text("Set up...", size = 10.sp)
            }
        }
        return
    }
    Column(Modifier.fillMaxWidth()) {
        StatusLine("Computer", pc?.name ?: away?.name ?: "PC")
        Spacer(Modifier.height(2.dp))
        StatusLine(
            "Status",
            when {
                pc != null && vm.bridgeClients > 0 -> "PC is browsing this phone"
                vm.bridgeState == BridgeState.RECONNECTING -> "Reconnecting..."
                vm.bridgeState != BridgeState.OFF && vm.bridgeState != BridgeState.ON -> "Disconnected"
                pc != null -> "Paired"
                vm.pcForgot -> "Reconnect on Wi-Fi"
                vm.awayOnline == true -> "Online (away)"
                vm.awayOnline == false -> "Offline (away)"
                else -> "Checking..."
            },
        )
        Spacer(Modifier.height(4.dp))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val remoteOn = pc != null || vm.awayOnline == true
            W95Button(onClick = { onPicked(); if (pc != null) vm.controlPc() else vm.controlAwayPc() }, enabled = remoteOn, minWidth = 0.dp) {
                W95Text("Remote", size = 10.sp, color = if (remoteOn) W95.Black else W95.Shadow)
            }
            if (vm.wakeName != null) {
                W95Button(onClick = { vm.wakePc() }, minWidth = 0.dp) { W95Text("Wake", size = 10.sp) }
            }
            W95Button(onClick = { onPicked(); vm.openShortcut(SYS_BRIEFCASE) }, minWidth = 0.dp) {
                W95Text("Briefcase", size = 10.sp)
            }
            W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Network) }, minWidth = 0.dp) {
                W95Text("Network...", size = 10.sp)
            }
        }
        Announce(vm.wakeNote)
        vm.wakeNote?.let {
            Spacer(Modifier.height(2.dp))
            W95Text(it, size = 10.sp, maxLines = 2)
        }
    }
}

// -----------------------------------------------------------------------------------------
// Calendar (optional)
// -----------------------------------------------------------------------------------------

@Composable
private fun CalendarBody() {
    val today = remember { LocalDate.now() }
    val month = YearMonth.from(today)
    val leading = month.atDay(1).dayOfWeek.value % 7 // Sunday-first grid
    val days = month.lengthOfMonth()
    val monthName = month.month.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())
    Column(Modifier.readAs("$monthName ${month.year}. ${dayWords(today, today)}").fillMaxWidth().bevel(raised = false, fill = W95.White).padding(4.dp)) {
        W95Text("$monthName ${month.year}", bold = true, size = 12.sp, modifier = Modifier.padding(bottom = 2.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { W95Text(it, bold = true, size = 10.sp) }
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
                            .height(20.dp)
                            .background(if (day in 1..days && isToday) W95.Navy else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day in 1..days) {
                            W95Text(day.toString(), size = 10.sp, color = if (isToday) W95.White else W95.Black)
                        }
                    }
                }
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// Control Panel (optional)
// -----------------------------------------------------------------------------------------

@Composable
private fun ControlPanelBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PanelRow(Art.controlPanel, "Control Panel") { onPicked(); vm.openAndroidSettings() }
        PanelRow(Art.computer, "Display...") { onPicked(); vm.openWindow(WinKind.Display) }
        PanelRow(Art.programs, "Icons...") { onPicked(); vm.openWindow(WinKind.Icons) }
        PanelRow(Art.logonKey, "Lock Screen...") { onPicked(); vm.openWindow(WinKind.LockScreen) }
        PanelRow(Art.network, "Network...") { onPicked(); vm.openWindow(WinKind.Network) }
        PanelRow(Art.computer, "Windows Update...") { onPicked(); vm.update.checkForUpdate(manual = true) }
    }
}

@Composable
private fun PanelRow(art: PixelArt, label: String, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(30.dp)
            .press(onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixelIcon(art, 16.dp)
        Spacer(Modifier.width(8.dp))
        W95Text(label, size = 11.sp)
    }
}

// -----------------------------------------------------------------------------------------
// Games (optional)
// -----------------------------------------------------------------------------------------

@Composable
private fun GamesBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Minesweeper) }, minWidth = 84.dp) {
            W95Text("Minesweeper", size = 11.sp)
        }
        W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Solitaire) }, minWidth = 84.dp) {
            W95Text("Solitaire", size = 11.sp)
        }
    }
}
