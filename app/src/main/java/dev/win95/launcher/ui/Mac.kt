package dev.win95.launcher.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.WinKind

/** Aqua's blue, on the desktop: the gradients of Desktop Time Machine's Mac skin. */
@Composable
fun AquaWallpaper() {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.linearGradient(listOf(Color(0xFF5B9FE6), Color(0xFF2F6FBC), Color(0xFF17457C)), Offset.Zero, Offset(size.width, size.height)))
        drawRect(Brush.radialGradient(listOf(Color(0x4DFFFFFF), Color.Transparent), Offset(size.width * 0.28f, size.height * 0.18f), size.width * 0.9f))
        drawRect(Brush.radialGradient(listOf(Color(0x8C002350), Color.Transparent), Offset(size.width * 0.78f, size.height * 0.82f), size.width))
    }
}

private val APPLE = PathParser().parsePathString(
    "M44.6 22.2c-3.1-3.7-7.9-5.9-12.6-5.9-6.3 0-9.1 3-12.6 3s-6.7-3-12.6-3c-5.7 0-11.8 3.9-15.3 10.3-5 9.1-2.4 22.4 3.9 31.9 3.6 5.4 7.6 8.7 12.1 8.7 4.7 0 6.9-3 12.6-3s7.9 3 12.6 3c4.5 0 8.5-3.3 12.1-8.7 3.9-5.8 5.4-11.9 5.6-12.5-8.3-4-9.4-15.5-5.8-23.8z"
).toPath()

@Composable
fun AppleLogo(size: Dp, color: Color) {
    Canvas(Modifier.size(size)) {
        // The path spans about -12..51 by 0..68; the leaf is drawn on its own above it.
        val k = this.size.height / 70f
        scale(k, k, Offset.Zero) {
            drawContext.transform.translate(14f, 1f)
            drawPath(APPLE, color)
            drawOval(color, Offset(17f, 0f), androidx.compose.ui.geometry.Size(8f, 14f))
        }
    }
}

/** The menu bar: the Apple menu (which is the Start menu) and the clock and battery. */
@Composable
fun MacMenuBar(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    Column(
        modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color(0xFFFBFBFB), Color(0xFFE6E6E6), Color(0xFFD2D2D2))))
            .statusBarsPadding()
    ) {
        Row(Modifier.fillMaxWidth().height(30.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .height(30.dp)
                    .press(onClick = { vm.toggleStart() })
                    .semantics {
                        contentDescription = "Apple menu"
                        stateDescription = if (vm.startOpen) "Menu open" else "Menu closed"
                    }
                    .background(if (vm.startOpen) XP.Highlight else Color.Transparent)
                    .padding(horizontal = 14.dp),
                contentAlignment = Alignment.Center,
            ) { AppleLogo(18.dp, if (vm.startOpen) Color.White else Color(0xFF222222)) }
            Spacer(Modifier.width(6.dp))
            W95Text(
                vm.windows.firstOrNull { it.id == vm.focusedId && !it.minimized }?.let { vm.titleOf(it.kind) } ?: "Finder",
                bold = true, size = 14.sp, modifier = Modifier.weight(1f),
            )
            Tray(connected = vm.bridgeClients > 0, onClick = { vm.openWindow(WinKind.DateTime) })
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFA8A8A8)))
    }
}

/** The Dock: a few places that stay, then whatever is open. */
@Composable
fun MacDock(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)
    Box(modifier.fillMaxWidth().navigationBarsPadding().height(TASKBAR_DP.dp), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier
                .clip(shape)
                .background(Color(0x66FFFFFF))
                .border(1.dp, Color(0x99FFFFFF), shape)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DockIcon("Finder", Art.computer) { vm.openWindow(WinKind.MyComputer) }
            DockIcon("Applications", Art.programs) { vm.openPrograms() }
            DockIcon("Documents", Art.doc) { vm.files.openExplorer() }
            DockIcon("System Preferences", Art.controlPanel) { vm.openAndroidSettings() }
            if (vm.windows.isNotEmpty()) Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(34.dp).background(Color(0x99FFFFFF)))
            for (win in vm.windows.toList().sortedBy { it.id }) {
                DockIcon(vm.titleOf(win.kind), win.kind.art(), running = true) { vm.toggleWindow(win.id) }
            }
        }
    }
}

@Composable
private fun DockIcon(name: String, art: PixelArt, running: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Column(
        Modifier.width(46.dp).height(TASKBAR_DP.dp).press(source, onClick = onClick).semantics { contentDescription = name },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(6.dp))
        PixelIcon(art, 36.dp)
        Spacer(Modifier.height(2.dp))
        if (running) Box(Modifier.size(4.dp).clip(CircleShape).background(Color(0xFF111111)))
    }
}
