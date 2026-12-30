package dev.win95.launcher.ui

import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.Win
import dev.win95.launcher.WinKind
import java.util.Date

@Composable
fun Taskbar(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (Skins.xp) Modifier.background(Brush.verticalGradient(colorStops = XP.taskbar)) else Modifier.background(W95.Face))
            .drawBehind {
                if (Skins.xp) return@drawBehind
                val t = 1.dp.toPx()
                drawRect(W95.Light, Offset.Zero, Size(size.width, t))
                drawRect(W95.White, Offset(0f, t), Size(size.width, t))
            }
            .navigationBarsPadding()
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(TASKBAR_DP.dp)
                .padding(start = if (Skins.xp) 0.dp else 4.dp, end = 4.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StartButton(open = vm.startOpen, onClick = { vm.toggleStart() })
            Spacer(Modifier.width(6.dp))
            if (!Skins.xp) Grip()
            Spacer(Modifier.width(6.dp))

            BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                val n = vm.windows.size
                if (n > 0) {
                    val gap = 3.dp
                    val w: Dp = minOf(150.dp, (maxWidth - gap * (n - 1)) / n).coerceAtLeast(36.dp)
                    Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(gap)) {
                        val focused = vm.focusedId
                        for (win in vm.windows.toList().sortedBy { it.id }) {
                            TaskButton(win, vm.titleOf(win.kind), active = win.id == focused, width = w, onClose = { vm.closeWindow(win.id) }) { vm.toggleWindow(win.id) }
                        }
                    }
                }
            }

            Spacer(Modifier.width(6.dp))
            Tray(connected = vm.bridgeClients > 0, onClick = { vm.openWindow(WinKind.DateTime) })
        }
    }
}

@Composable
private fun StartButton(open: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val down = open || pressed
    if (Skins.xp) {
        val round = RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp)
        Box(
            Modifier
                .height(40.dp)
                .press(source, onClick = onClick)
                .semantics { stateDescription = if (open) "Menu open" else "Menu closed" }
                .clip(round)
                .background(Brush.verticalGradient(colorStops = XP.start))
                .background(if (down) Color(0x44000000) else Color.Transparent)
                .padding(start = 10.dp, end = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelIcon(Art.flag, 22.dp)
                Spacer(Modifier.width(6.dp))
                W95Text("start", color = W95.White, bold = true, italic = true, size = 19.sp, shadow = true)
            }
        }
        return
    }
    Box(
        Modifier
            .height(40.dp)
            .then(if (down) Modifier.border(1.dp, W95.Black) else Modifier)
            .press(source, onClick = onClick)
            .semantics { stateDescription = if (open) "Menu open" else "Menu closed" }
            .bevel(raised = !down)
            .then(if (down) Modifier.focusDots() else Modifier)
            .padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.offset(x = if (down) 1.dp else 0.dp, y = if (down) 1.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixelIcon(Art.flag, 24.dp)
            Spacer(Modifier.width(6.dp))
            W95Text("Start", bold = true, size = 17.sp)
        }
    }
}

/** The little raised handle next to the Start button. */
@Composable
private fun Grip() {
    Row(Modifier.height(36.dp)) {
        Box(Modifier.width(1.dp).fillMaxHeight().background(W95.Shadow))
        Box(Modifier.width(1.dp).fillMaxHeight().background(W95.White))
    }
}

@Composable
private fun TaskButton(win: Win, title: String, active: Boolean, width: Dp, onClose: () -> Unit, onClick: () -> Unit) {
    Box(
        Modifier
            .width(width)
            .height(38.dp)
            .press(clickLabel = if (active) "Minimize" else "Switch to it", onClick = onClick)
            .semantics {
                stateDescription = taskState(win.minimized, active)
                customActions = listOf(CustomAccessibilityAction("Close window") { onClose(); true })
            }
            .then(
                if (Skins.xp) {
                    Modifier.clip(RoundedCornerShape(3.dp))
                        .background(if (active) Color(0xFF1A4F9E) else XP.BlueLight)
                        .border(1.dp, Color(0xFF6CA6E8), RoundedCornerShape(3.dp))
                } else {
                    Modifier.bevel(raised = !active, fill = if (active) W95.Light else W95.Face)
                }
            )
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PixelIcon(win.kind.art(), 18.dp)
            Spacer(Modifier.width(5.dp))
            W95Text(title, bold = active, size = 13.sp, color = if (Skins.xp) W95.White else W95.Black)
        }
    }
}

private data class BatteryInfo(val percent: Int, val charging: Boolean)

private fun batteryInfo(intent: Intent): BatteryInfo {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
    val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
    // Some phones go on reporting "full" for a while after the charger is pulled out.
    val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, -1) != 0
    return BatteryInfo(
        percent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
        charging = plugged &&
            (status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL),
    )
}

/** The charging bolt, one character per pixel: Y yellow, # its black outline. */
private val CHARGING_BOLT = listOf(
    "...####.",
    "..#YY#..",
    ".#YY#...",
    "#YYY###.",
    "#YYYYY#.",
    ".##YYY#.",
    "..#YY#..",
    ".#YY#...",
    ".####...",
)

private fun formatTime(ctx: Context): String = android.text.format.DateFormat.getTimeFormat(ctx).format(Date())

/** Sunken system tray: battery and clock. Tapping it opens Date/Time Properties. */
@Composable
internal fun Tray(connected: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    var timeText by remember { mutableStateOf(formatTime(ctx)) }
    var battery by remember { mutableStateOf(BatteryInfo(-1, false)) }

    DisposableEffect(ctx) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action == Intent.ACTION_BATTERY_CHANGED) {
                    battery = batteryInfo(intent)
                } else {
                    timeText = formatTime(context)
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        // The battery broadcast is sticky: registering hands back the current state, so the tray is
        // right from the first frame instead of from the next battery change.
        ContextCompat.registerReceiver(ctx, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            ?.takeIf { it.action == Intent.ACTION_BATTERY_CHANGED }
            ?.let { battery = batteryInfo(it) }
        timeText = formatTime(ctx)
        onDispose { ctx.unregisterReceiver(receiver) }
    }

    Row(
        Modifier
            .height(if (Skins.mac) 30.dp else 38.dp)
            .press(clickLabel = "Open Date/Time", onClick = onClick)
            .semantics { contentDescription = trayWords(timeText, battery.percent, battery.charging, connected) }
            .then(if (Skins.xp) Modifier.background(Color(0xFF1290E8)) else if (Skins.mac) Modifier else Modifier.bevel(raised = false, thin = true))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.unread(), verticalAlignment = Alignment.CenterVertically) {
            if (connected) {
                PixelIcon(Art.network, 20.dp)
                Spacer(Modifier.width(8.dp))
            }
            if (battery.percent >= 0) {
                BatteryGlyph(battery.percent, battery.charging)
                Spacer(Modifier.width(3.dp))
                W95Text("${battery.percent}%", size = 13.sp, color = if (Skins.xp) W95.White else W95.Black)
                Spacer(Modifier.width(8.dp))
            }
            W95Text(timeText, size = 14.sp, color = if (Skins.xp) W95.White else W95.Black)
        }
    }
}

@Composable
private fun BatteryGlyph(percent: Int, charging: Boolean) {
    Canvas(Modifier.size(width = 20.dp, height = 11.dp)) {
        val px = 1.dp.toPx()
        val nub = 2.dp.toPx()
        val bodyW = size.width - nub
        drawRect(W95.Black, Offset.Zero, Size(bodyW, size.height))
        drawRect(W95.White, Offset(px, px), Size(bodyW - 2 * px, size.height - 2 * px))
        val frac = percent.coerceIn(0, 100) / 100f
        val fill = if (percent <= 20 && !charging) Color(0xFFFF0000) else Color(0xFF008000)
        drawRect(fill, Offset(2 * px, 2 * px), Size((bodyW - 4 * px) * frac, size.height - 4 * px))
        drawRect(W95.Black, Offset(bodyW, size.height * 0.3f), Size(nub, size.height * 0.4f))
        if (charging) {
            CHARGING_BOLT.forEachIndexed { row, line ->
                line.forEachIndexed { col, c ->
                    if (c != '.') {
                        val color = if (c == 'Y') Color(0xFFFFFF00) else W95.Black
                        drawRect(color, Offset((5 + col) * px, (1 + row) * px), Size(px, px))
                    }
                }
            }
        }
    }
}
