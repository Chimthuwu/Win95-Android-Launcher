package dev.win95.launcher.ui

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.TrafficStats
import android.os.BatteryManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.ActiveModule
import dev.win95.launcher.ActiveModuleState
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.asGb
import dev.win95.launcher.diskInfo
import dev.win95.launcher.media.MediaSessions
import dev.win95.launcher.WinKind
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * The Active Desktop panel: a Windows 95-styled strip of modules (Quick Launch, Recent Programs,
 * Media Player, Notepad, System Monitor, and the optional extras) that slides over the desktop
 * without moving a single icon. Which modules are on, in what order, is set in Active Desktop
 * Properties and survives process death (LauncherViewModel.restoreActiveDesktop).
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
            .fillMaxHeight()
            .fillMaxWidth(0.88f)
            .widthIn(max = 420.dp)
            .background(W95.Face)
            .bevel(raised = true)
            .padding(top = statusTop + 2.dp, start = 3.dp, end = 3.dp, bottom = 3.dp)
    ) {
        // ---- title bar, like every window: navy gradient, Properties and close on the right
        Row(
            Modifier
                .fillMaxWidth()
                .height(30.dp)
                .background(Brush.horizontalGradient(listOf(theme.titleStart, theme.titleEnd)))
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(Art.programs, 18.dp)
            Spacer(Modifier.width(6.dp))
            W95Text("Active Desktop", color = W95.White, bold = true, size = 14.sp, modifier = Modifier.weight(1f))
            MiniTitleButton("Properties") { vm.openWindow(WinKind.ActiveDesktopProps) }
            Spacer(Modifier.width(3.dp))
            MiniTitleButton("X") { onPicked() }
        }
        MenuSeparatorLine()

        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(4.dp)
        ) {
            var shown = 0
            for (state in vm.activeModules) {
                if (!state.enabled) continue
                shown++
                key(state.module) {
                    ActiveModuleCard(vm, state, onPicked)
                }
                Spacer(Modifier.height(6.dp))
            }
            if (shown == 0) {
                W95Text(
                    "Every module is switched off. Open Properties to turn some back on.",
                    size = 13.sp,
                    maxLines = 3,
                    modifier = Modifier.padding(8.dp),
                )
            }
            Spacer(Modifier.height(2.dp))
            W95Text(
                "Swipe the panel towards its edge, tap outside it, or press Back to put it away.",
                size = 11.sp,
                color = W95.Shadow,
                maxLines = 2,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
    }
}

/** One module: a raised box with a caption bar (icon, name, collapse button) and its content. */
@Composable
private fun ActiveModuleCard(vm: LauncherViewModel, state: ActiveModuleState, onPicked: () -> Unit) {
    Column(Modifier.fillMaxWidth().bevel(raised = true)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(28.dp)
                .background(W95.Shadow)
                .padding(horizontal = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(artOf(state.module), 14.dp)
            Spacer(Modifier.width(6.dp))
            W95Text(state.module.label, bold = true, size = 13.sp, modifier = Modifier.weight(1f))
            MiniTitleButton(if (state.collapsed) "+" else "-") {
                vm.setActiveModuleCollapsed(state.module, !state.collapsed)
            }
        }
        if (!state.collapsed) {
            Column(Modifier.padding(6.dp)) {
                when (state.module) {
                    ActiveModule.QuickLaunch -> QuickLaunchBody(vm, onPicked)
                    ActiveModule.Recent -> RecentBody(vm, onPicked)
                    ActiveModule.MediaPlayer -> MediaPlayerBody()
                    ActiveModule.Notepad -> NotepadBody(vm)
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
    ActiveModule.PcLink -> Art.remotePc
    ActiveModule.Calendar -> Art.appCalendar
    ActiveModule.ControlPanel -> Art.controlPanel
    ActiveModule.Games -> Art.cards
}

/** A small bevelled title-bar-sized button (the panel's Properties, close and collapse buttons). */
@Composable
private fun MiniTitleButton(label: String, onClick: () -> Unit) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .widthIn(min = 34.dp)
            .height(24.dp)
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)
            .bevel(raised = !pressed),
        contentAlignment = Alignment.Center,
    ) {
        W95Text(label, size = 11.sp, bold = true)
    }
}

/** A sunken white status line, the way Win95 dialog pages list values. */
@Composable
private fun StatusLine(label: String, value: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .bevel(raised = false, thin = true, fill = W95.White)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        W95Text(label, size = 12.sp, bold = true, modifier = Modifier.width(72.dp))
        W95Text(value, size = 12.sp, modifier = Modifier.weight(1f))
    }
}

// -----------------------------------------------------------------------------------------
// Quick Launch
// -----------------------------------------------------------------------------------------

/** Pinned apps as a row of icons; long-press a program anywhere for "Pin to Quick Launch". */
@Composable
private fun QuickLaunchBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    val pinned = vm.quickLaunch.mapNotNull { id -> vm.apps.firstOrNull { it.id == id } }
    if (pinned.isEmpty()) {
        W95Text(
            "Nothing pinned yet. Press and hold a program and choose \"Pin to Quick Launch\".",
            size = 12.sp,
            maxLines = 3,
            modifier = Modifier.padding(4.dp),
        )
        return
    }
    Row(Modifier.fillMaxWidth()) {
        pinned.forEach { app ->
            Column(
                Modifier
                    .weight(1f)
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                        onPicked()
                        vm.launch(app)
                    }
                    .padding(vertical = 4.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                VisualIcon(vm.appVisual(app), 32.dp)
                Spacer(Modifier.height(2.dp))
                W95Text(app.label, size = 10.sp, maxLines = 1)
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// Recent Programs
// -----------------------------------------------------------------------------------------

/** The last programs opened, newest first. Opened ones stay; vanished ones quietly drop off. */
@Composable
private fun RecentBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    val recent = vm.recentPrograms.mapNotNull { id -> vm.apps.firstOrNull { it.id == id } }
    if (recent.isEmpty()) {
        W95Text("No programs have been opened yet.", size = 12.sp, modifier = Modifier.padding(4.dp))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        recent.take(6).forEach { app ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null) {
                        onPicked()
                        vm.launch(app)
                    }
                    .padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                VisualIcon(vm.appVisual(app), 22.dp)
                Spacer(Modifier.width(8.dp))
                W95Text(app.label, size = 13.sp, modifier = Modifier.weight(1f))
            }
        }
    }
}

// -----------------------------------------------------------------------------------------
// Media Player
// -----------------------------------------------------------------------------------------

@Composable
private fun MediaPlayerBody() {
    val ctx = LocalContext.current
    // Keeps the readout (and the permission state) fresh while the panel is open.
    LaunchedEffect(Unit) {
        while (true) {
            MediaSessions.refresh(ctx)
            delay(1000)
        }
    }
    if (!MediaSessions.granted) {
        W95Text(
            "To show what's playing, this needs \"Device & app notifications\" access. " +
                "It is only used to read the current media session.",
            size = 12.sp,
            maxLines = 4,
            modifier = Modifier.padding(4.dp),
        )
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            W95Button(onClick = { MediaSessions.openSettings(ctx) }) { W95Text("Allow access...") }
        }
        return
    }
    val title = MediaSessions.title
    val artist = MediaSessions.artist
    val app = MediaSessions.appName
    if (title == null) {
        W95Text("Nothing is playing.", size = 12.sp, modifier = Modifier.padding(4.dp))
        return
    }
    Column(Modifier.fillMaxWidth()) {
        W95Text(title, size = 14.sp, bold = true, maxLines = 1)
        W95Text(
            listOfNotNull(artist, app).joinToString(" - ").ifEmpty { " " },
            size = 12.sp,
            color = W95.Shadow,
            maxLines = 1,
        )
        Spacer(Modifier.height(6.dp))
        SeekBar(MediaSessions)
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            W95Button(onClick = { MediaSessions.previous() }, enabled = MediaSessions.canPrev, minWidth = 56.dp) {
                W95Text("|<", size = 13.sp, color = if (MediaSessions.canPrev) W95.Black else W95.Shadow)
            }
            W95Button(onClick = { MediaSessions.playPause() }, isDefault = true, minWidth = 56.dp) {
                W95Text(if (MediaSessions.playing) "II" else ">", size = 13.sp, bold = true)
            }
            W95Button(onClick = { MediaSessions.next() }, enabled = MediaSessions.canNext, minWidth = 56.dp) {
                W95Text(">|", size = 13.sp, color = if (MediaSessions.canNext) W95.Black else W95.Shadow)
            }
        }
    }
}

/** A sunken progress well; tapping inside seeks (when the session has a length). */
@Composable
private fun SeekBar(media: MediaSessions) {
    var nowMs by remember { mutableStateOf(media.positionNow()) }
    LaunchedEffect(Unit) {
        while (true) {
            nowMs = media.positionNow()
            delay(400)
        }
    }
    fun fmt(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return "%d:%02d".format(s / 60, s % 60)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        W95Text(fmt(nowMs), size = 11.sp)
        Spacer(Modifier.width(6.dp))
        Box(
            Modifier
                .weight(1f)
                .height(16.dp)
                .bevel(raised = false, thin = true, fill = W95.White)
                .pointerInput(media.durationMs) {
                    detectTapGestures { at ->
                        val w = size.width
                        if (media.durationMs > 0 && w > 0) {
                            media.seekTo((at.x / w * media.durationMs).toLong().coerceIn(0, media.durationMs))
                        }
                    }
                }
                .padding(2.dp)
        ) {
            val frac = if (media.durationMs > 0) (nowMs.toFloat() / media.durationMs).coerceIn(0f, 1f) else 0f
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .fillMaxHeight()
                    .background(LocalW95Theme.current.highlight)
            )
        }
        Spacer(Modifier.width(6.dp))
        W95Text(fmt(media.durationMs), size = 11.sp)
    }
}

// -----------------------------------------------------------------------------------------
// Notepad
// -----------------------------------------------------------------------------------------

/** One persistent note, saved as you type (process death and reboots keep it). */
@Composable
private fun NotepadBody(vm: LauncherViewModel) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(150.dp)
            .bevel(raised = false, fill = W95.White)
            .padding(4.dp)
    ) {
        BasicTextField(
            value = vm.notepadText,
            onValueChange = { vm.setNotepad(it) },
            textStyle = TextStyle(color = W95.Black, fontSize = 13.sp, fontFamily = W95.Font),
            cursorBrush = SolidColor(W95.Black),
            modifier = Modifier.fillMaxSize(),
        )
    }
}

// -----------------------------------------------------------------------------------------
// System Monitor
// -----------------------------------------------------------------------------------------

/** Battery, memory, storage and network, refreshed every couple of seconds while open. */
@Composable
private fun SysMonBody() {
    val ctx = LocalContext.current
    var battery by remember { mutableStateOf("Reading...") }
    var memory by remember { mutableStateOf("") }
    var drive by remember { mutableStateOf("") }
    var network by remember { mutableStateOf("") }
    val rx0 = remember { TrafficStats.getTotalRxBytes() }
    val tx0 = remember { TrafficStats.getTotalTxBytes() }

    LaunchedEffect(Unit) {
        while (true) {
            battery = batteryText(ctx)
            val mi = ActivityManager.MemoryInfo()
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
            memory = "${mi.availMem.asGb()} free of ${mi.totalMem.asGb()}"
            val d = diskInfo()
            drive = "${d.free.asGb()} free of ${d.total.asGb()}"
            network = networkText(ctx, TrafficStats.getTotalRxBytes() - rx0, TrafficStats.getTotalTxBytes() - tx0)
            delay(2000)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        StatusLine("Battery", battery)
        Spacer(Modifier.height(3.dp))
        StatusLine("Memory", memory)
        Spacer(Modifier.height(3.dp))
        StatusLine("Drive C:", drive)
        Spacer(Modifier.height(3.dp))
        StatusLine("Network", network)
    }
}

private fun batteryText(ctx: Context): String {
    return try {
        val intent = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = intent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        when {
            pct < 0 -> "Unknown"
            charging -> "$pct% (charging)"
            else -> "$pct%"
        }
    } catch (_: Exception) {
        "Unknown"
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

// -----------------------------------------------------------------------------------------
// PC Connection (optional)
// -----------------------------------------------------------------------------------------

@Composable
private fun PcLinkBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    val pc = vm.linkedPc
    if (pc == null) {
        W95Text(
            "No PC is linked. Start > Settings > Network links one, and this module can wake it.",
            size = 12.sp,
            maxLines = 3,
            modifier = Modifier.padding(4.dp),
        )
        return
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PixelIcon(Art.remotePc, 22.dp)
            Spacer(Modifier.width(8.dp))
            W95Text(pc.name, size = 13.sp, bold = true, maxLines = 1, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
            W95Button(onClick = { vm.wakePc() }, minWidth = 76.dp) { W95Text("Wake") }
            W95Button(onClick = { onPicked(); vm.controlPc() }, minWidth = 76.dp) { W95Text("Control") }
        }
        vm.wakeNote?.let {
            Spacer(Modifier.height(4.dp))
            W95Text(it, size = 12.sp, maxLines = 2)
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
    Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(6.dp)) {
        W95Text("$monthName ${month.year}", bold = true, size = 13.sp, modifier = Modifier.padding(bottom = 2.dp))
        Row(Modifier.fillMaxWidth()) {
            listOf("S", "M", "T", "W", "T", "F", "S").forEach {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { W95Text(it, bold = true, size = 11.sp) }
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
                            .height(22.dp)
                            .background(if (day in 1..days && isToday) W95.Navy else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (day in 1..days) {
                            W95Text(day.toString(), size = 11.sp, color = if (isToday) W95.White else W95.Black)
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
            .height(36.dp)
            .clickable(interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, indication = null, onClick = onClick)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PixelIcon(art, 20.dp)
        Spacer(Modifier.width(8.dp))
        W95Text(label, size = 13.sp)
    }
}

// -----------------------------------------------------------------------------------------
// Games (optional)
// -----------------------------------------------------------------------------------------

@Composable
private fun GamesBody(vm: LauncherViewModel, onPicked: () -> Unit) {
    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
        W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Minesweeper) }, minWidth = 100.dp) {
            W95Text("Minesweeper", size = 12.sp)
        }
        W95Button(onClick = { onPicked(); vm.openWindow(WinKind.Solitaire) }, minWidth = 100.dp) {
            W95Text("Solitaire", size = 12.sp)
        }
    }
}
