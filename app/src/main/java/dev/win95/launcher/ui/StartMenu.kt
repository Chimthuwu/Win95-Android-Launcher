package dev.win95.launcher.ui

import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.AppEntry
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MenuSeparator
import dev.win95.launcher.MsgIcon
import dev.win95.launcher.R
import dev.win95.launcher.WinKind
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import dev.win95.launcher.ProgramsMenuStyle
import dev.win95.launcher.Visual
import kotlin.math.roundToInt

private val MAIN_WIDTH = 230.dp
private val MAIN_COMPACT = 52.dp
private val MAIN_ROW = 54.dp
private val SUB_ROW = 46.dp
private val XP_MENU = 330.dp
private val XP_SIDE = Color(0xFFD3E5FA)
private const val ACCESSORIES = "programs/accessories"
private val ACCESSORIES_ICON = ResArt(R.drawable.w95_folder_programs)

const val HELP_TEXT = "Tap an icon to open it.\n\n" +
    "Press and hold an icon, then drag it to move it. Let go without dragging to get its menu.\n\n" +
    "Drop a shortcut on the Recycle Bin to remove it from the desktop.\n\n" +
    "Start > Programs lists every app. Press and hold one to make a shortcut.\n\n" +
    "Press and hold the desktop for Properties."

/**
 * The Start menu and its cascading submenus. Lives inside the "screen" area (everything above the
 * taskbar), so the area's bottom edge is the top of the taskbar.
 */
@Composable
fun StartMenuLayer(vm: LauncherViewModel, statusTop: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val topLimitPx = with(density) { statusTop.toPx() }.roundToInt()
    val itemTops = remember { mutableStateMapOf<String, Float>() }
    var mainWidth by remember { mutableIntStateOf(0) }
    // Where a submenu's own submenu goes: its right edge and its top.
    val beside = remember { intArrayOf(0, 0) }

    // How far down the screen this layer starts: under a Mac's menu bar, not at the very top.
    var layerTop by remember { mutableFloatStateOf(0f) }
    val mac = Skins.mac
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { layerTop = it.positionInRoot().y }
            .pointerInput(Unit) { detectTapGestures(onTap = { vm.closeMenus() }) }
    ) {
        // ---- main column
        if (Skins.xp) {
            XpStartMenu(vm, itemTops, Modifier.align(Alignment.BottomStart).onSizeChanged { mainWidth = it.width })
        } else Row(
            Modifier
                .align(if (mac) Alignment.TopStart else Alignment.BottomStart)
                .readerPane("Start menu")
                .onSizeChanged { mainWidth = it.width }
                .bevel(raised = true)
                .height(IntrinsicSize.Min)
                .pointerInput(Unit) { detectTapGestures { /* swallow taps on the menu chrome */ } }
        ) {
            if (!mac) StartBanner(Modifier.width(34.dp).fillMaxHeight())
            // Narrow style: while a submenu is open, the Start menu shrinks to its icons to make room.
            val compact = vm.programsMenuStyle == ProgramsMenuStyle.Narrow && vm.startSub != null
            Column(Modifier.width(if (compact) MAIN_COMPACT else MAIN_WIDTH)) {
                StartRow(vm, itemTops, "programs", if (mac) "Applications" else "Programs", Art.programs, hasSub = true)
                StartRow(vm, itemTops, "settings", if (mac) "Preferences" else "Settings", Art.controlPanel, hasSub = true)
                StartRow(vm, itemTops, "documents", "Documents", Art.doc, hasSub = false) { vm.files.openExplorer() }
                StartRow(vm, itemTops, "find", "Find", Art.find, hasSub = true)
                StartRow(vm, itemTops, "help", "Help", Art.help, hasSub = false) {
                    vm.message("Windows Help", HELP_TEXT, MsgIcon.Question)
                }
                StartRow(vm, itemTops, "run", "Run...", Art.run, hasSub = false) {
                    vm.openWindow(WinKind.Run)
                }
                MenuSeparatorLine()
                StartRow(vm, itemTops, "shutdown", "Shut Down...", Art.shutdown, hasSub = false) {
                    vm.openWindow(WinKind.ShutDown)
                }
            }
        }

        // ---- submenu, placed beside the item that opened it and clamped to the screen. Wide style: it
        // keeps its full width and slides left over the main menu where needed, as Windows 95 did at
        // the screen edge. Narrow: it always sits beside the Start menu.
        val sub = vm.startSub?.substringBefore('/')
        val narrow = !Skins.soft && vm.programsMenuStyle != ProgramsMenuStyle.Wide
        if (sub != null) {
            Box(
                Modifier.readerPane(null, order = 1f).layout { measurable, c ->
                    val placeable = measurable.measure(
                        c.copy(
                            minWidth = 0,
                            minHeight = 0,
                            maxWidth = if (narrow) (c.maxWidth - mainWidth).coerceAtLeast(0) else c.maxWidth,
                            maxHeight = (c.maxHeight - topLimitPx).coerceAtLeast(0),
                        )
                    )
                    val itemTop = ((itemTops[sub] ?: 0f) - layerTop).roundToInt()
                    val y = minOf(itemTop, c.maxHeight - placeable.height).coerceAtLeast(topLimitPx)
                    val x = if (narrow) mainWidth else minOf(mainWidth, c.maxWidth - placeable.width).coerceAtLeast(0)
                    beside[0] = x + placeable.width
                    beside[1] = y
                    layout(c.maxWidth, c.maxHeight) { placeable.place(x, y) }
                }
            ) {
                Box(Modifier.unread(vm.startSub != sub)) { SubMenu(vm, sub) }
            }
        }
        if (vm.startSub == ACCESSORIES) {
            // Beside Programs, or over it as far right as it goes.
            Box(
                Modifier.layout { measurable, c ->
                    val p = measurable.measure(c.copy(minWidth = 0, minHeight = 0))
                    layout(c.maxWidth, c.maxHeight) {
                        p.place(minOf(beside[0], c.maxWidth - p.width).coerceAtLeast(0), minOf(beside[1], c.maxHeight - p.height).coerceAtLeast(0))
                    }
                }
            ) {
                W95MenuList(
                    listOf(
                        MenuItem("Calculator", Art.calculator) { vm.openWindow(WinKind.Calculator) },
                        MenuItem("Character Map", Art.charMap) { vm.openWindow(WinKind.CharMap) },
                    ),
                    onDismiss = {},
                    rowHeight = SUB_ROW,
                    layer = Layer.submenu(ACCESSORIES),
                )
            }
        }
    }
}

/** XP's Start menu: a blue head, programs on white, places on light blue, and the way out below. */
@Composable
private fun XpStartMenu(vm: LauncherViewModel, itemTops: MutableMap<String, Float>, modifier: Modifier) {
    val shape = RoundedCornerShape(topStart = 9.dp, topEnd = 9.dp)
    Column(
        modifier
            .readerPane("Start menu")
            .width(XP_MENU)
            .clip(shape)
            .background(Color.White)
            .border(1.dp, XP.BlueDark, shape)
            .pointerInput(Unit) { detectTapGestures { /* swallow taps on the menu chrome */ } }
    ) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).background(Brush.verticalGradient(colorStops = XP.title)).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(42.dp).background(Color.White).padding(2.dp).background(Color(0xFF8FC8F5)), contentAlignment = Alignment.Center) {
                PixelIcon(Art.flag, 30.dp)
            }
            Spacer(Modifier.width(10.dp))
            W95Text("Windows XP", color = Color.White, bold = true, size = 17.sp, shadow = true)
        }
        Row(Modifier.height(IntrinsicSize.Min)) {
            Column(Modifier.weight(1.08f).padding(3.dp)) {
                StartRow(vm, itemTops, "programs", "All Programs", Art.programs, hasSub = true)
                StartRow(vm, itemTops, "run", "Run...", Art.run, hasSub = false) { vm.openWindow(WinKind.Run) }
                StartRow(vm, itemTops, "find", "Search", Art.find, hasSub = true)
                StartRow(vm, itemTops, "help", "Help", Art.help, hasSub = false) {
                    vm.message("Windows Help", HELP_TEXT, MsgIcon.Question)
                }
            }
            Column(Modifier.weight(0.92f).fillMaxHeight().background(XP_SIDE).padding(3.dp)) {
                StartRow(vm, itemTops, "documents", "Documents", Art.doc, hasSub = false, fill = XP_SIDE) { vm.files.openExplorer() }
                StartRow(vm, itemTops, "settings", "Settings", Art.controlPanel, hasSub = true, fill = XP_SIDE)
            }
        }
        Row(
            Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color(0xFF3F86D4), Color(0xFF154E9E)))).padding(7.dp),
            horizontalArrangement = Arrangement.End,
        ) {
            val orange = RoundedCornerShape(4.dp)
            Box(
                Modifier
                    .press(onClick = { vm.startSub = null; vm.openWindow(WinKind.ShutDown) })
                    .clip(orange)
                    .background(Brush.verticalGradient(listOf(Color(0xFFFFC46A), Color(0xFFD26D12))))
                    .border(1.dp, Color(0xFF8E4700), orange)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) { W95Text("Turn Off Computer", color = Color.White, bold = true, size = 14.sp) }
        }
    }
}

@Composable
private fun StartRow(
    vm: LauncherViewModel,
    tops: MutableMap<String, Float>,
    key: String,
    label: String,
    icon: PixelArt,
    hasSub: Boolean,
    fill: Color? = null,
    onClick: () -> Unit = {},
) {
    val open = vm.startSub?.substringBefore('/')
    val compact = !Skins.soft && vm.programsMenuStyle == ProgramsMenuStyle.Narrow && open != null
    MenuRow(
        label = if (compact) "" else label,
        icon = icon,
        iconSize = if (Skins.xp) 26.dp else 32.dp,
        rowHeight = MAIN_ROW,
        textSize = if (Skins.xp) 14.sp else 17.sp,
        fill = fill,
        hasArrow = hasSub && !compact,
        highlighted = open == key,
        name = if (compact) label else null,
        start = if (key == "programs") Layer.START else null,
        state = if (!hasSub) null else if (open == key) "Submenu open" else "Submenu closed",
        modifier = Modifier.onGloballyPositioned { tops[key] = it.positionInRoot().y },
        onClick = {
            if (hasSub) {
                vm.startSub = if (open == key) null else key
            } else {
                vm.startSub = null
                onClick()
            }
        },
    )
}

@Composable
private fun StartBanner(modifier: Modifier) {
    Canvas(modifier) {
        drawRect(Brush.verticalGradient(listOf(Color(0xFF000000), Color(0xFF808080))))
        drawIntoCanvas { canvas ->
            val native = canvas.nativeCanvas
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                color = android.graphics.Color.WHITE
                textSize = 25.sp.toPx()
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            }
            native.save()
            native.translate(size.width - 8.dp.toPx(), size.height - 12.dp.toPx())
            native.rotate(-90f)
            native.drawText("Windows", 0f, 0f, paint)
            val w = paint.measureText("Windows")
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            paint.color = 0xFFDFDFDF.toInt()
            native.drawText("95", w + 6.dp.toPx(), 0f, paint)
            native.restore()
        }
    }
}

@Composable
private fun SubMenu(vm: LauncherViewModel, key: String) {
    when (key) {
        "programs" -> ProgramsMenu(vm)
        "find" -> W95MenuList(
            listOf(
                MenuItem("Files or Folders...", Art.find) { vm.find.open() },
                MenuItem("Programs...", Art.programs) { vm.openWindow(WinKind.Find) },
            ),
            onDismiss = {},
            rowHeight = SUB_ROW,
            layer = Layer.submenu(key),
        )
        "settings" -> W95MenuList(
            listOf(
                MenuItem("Control Panel", Art.controlPanel) { vm.openAndroidSettings() },
                MenuItem("Display...", Art.computer) { vm.openWindow(WinKind.Display) },
                MenuItem("Icons...", Art.programs) { vm.openWindow(WinKind.Icons) },
                MenuItem("Lock Screen...", Art.logonKey) { vm.openWindow(WinKind.LockScreen) },
                MenuItem("Sounds...", Art.controlPanel) { vm.openWindow(WinKind.Sounds) },
                MenuItem("Network...", Art.network) { vm.openWindow(WinKind.Network) },
                MenuItem("Default Home App...", Art.flag) { vm.makeDefaultHome() },
                MenuItem("Windows Update...", Art.computer) { vm.update.checkForUpdate(manual = true) },
                MenuSeparator,
                MenuItem("About Windows...", Art.info) { vm.about() },
            ),
            onDismiss = {},
            rowHeight = SUB_ROW,
            layer = Layer.submenu(key),
        )
    }
}

@Composable
private fun ProgramsMenu(vm: LauncherViewModel) {
    Column(Modifier.readerPane("Programs").bevel(raised = true, fill = W95.Menu).width(272.dp)) {
        val open = vm.startSub == ACCESSORIES
        MenuRow(
            "Accessories", start = Layer.submenu("programs"), icon = ACCESSORIES_ICON, iconSize = 28.dp, rowHeight = SUB_ROW, hasArrow = true,
            highlighted = open, state = if (open) "Submenu open" else "Submenu closed",
        ) { vm.startSub = if (open) "programs" else ACCESSORIES }
        MenuRow("Windows Explorer", icon = Art.computer, iconSize = 28.dp, rowHeight = SUB_ROW) {
            vm.openWindow(WinKind.MyComputer)
        }
        MenuRow("MS-DOS Prompt", icon = Art.dos, iconSize = 28.dp, rowHeight = SUB_ROW) { vm.dosMode() }
        MenuRow("Minesweeper", icon = Art.mine, iconSize = 28.dp, rowHeight = SUB_ROW) { vm.openWindow(WinKind.Minesweeper) }
        MenuRow("Solitaire", icon = Art.cards, iconSize = 28.dp, rowHeight = SUB_ROW) { vm.openWindow(WinKind.Solitaire) }
        MenuSeparatorLine()
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            items(vm.apps, key = { it.id }) { app -> ProgramRow(vm, app) }
        }
    }
}

/** The always-open Programs bar: every program as an icon, scrolling, docked on one edge. */
@Composable
fun ProgramsBarStrip(vm: LauncherViewModel, topInset: Dp, modifier: Modifier = Modifier, onPicked: () -> Unit = {}) {
    val cell = (dev.win95.launcher.PROGRAMS_BAR_DP - 8f).dp
    Column(modifier.readerPane("Programs bar").width(cell + 8.dp).background(W95.Face).fillMaxHeight().bevel(raised = true).padding(top = topInset + 2.dp, start = 4.dp, end = 4.dp, bottom = 4.dp)) {
        IconCell("My Computer", cell, { VisualIcon(Visual.Art(Art.computer), 36.dp) }, start = Layer.PROGRAMS_BAR) {
            onPicked()
            vm.openWindow(WinKind.MyComputer)
        }
        MenuSeparatorLine()
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(vm.apps, key = { it.id }) { app ->
                val origin = remember { arrayOf(Offset.Zero) }
                IconCell(
                    app.label, cell, { VisualIcon(vm.appVisual(app), 36.dp) },
                    modifier = Modifier.onGloballyPositioned { origin[0] = it.positionInRoot() },
                    onLongPress = { at -> vm.showContext(origin[0] + at, vm.programMenu(app)) },
                ) {
                    onPicked()
                    vm.launch(app)
                }
            }
        }
    }
}

/** The swiped-out Programs bar at full size: every program with its name, like the Programs menu. */
@Composable
fun ProgramsBarPanel(vm: LauncherViewModel, topInset: Dp, modifier: Modifier = Modifier, onPicked: () -> Unit = {}) {
    Column(
        modifier
            .readerPane("Programs bar")
            .fillMaxHeight()
            .fillMaxWidth(0.82f)
            .widthIn(max = 380.dp)
            .background(W95.Face)
            .bevel(raised = true)
            .padding(top = topInset + 2.dp, start = 3.dp, end = 3.dp, bottom = 3.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().height(SUB_ROW).press(start = Layer.PROGRAMS_BAR) {
                onPicked()
                vm.openWindow(WinKind.MyComputer)
            }.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VisualIcon(Visual.Art(Art.computer), 30.dp)
            Spacer(Modifier.width(10.dp))
            W95Text("My Computer", size = 15.sp, bold = true, modifier = Modifier.weight(1f))
        }
        MenuSeparatorLine()
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            items(vm.apps, key = { it.id }) { app -> ProgramRow(vm, app, onPicked) }
        }
    }
}

@Composable
private fun IconCell(
    label: String,
    size: Dp,
    icon: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    onLongPress: ((Offset) -> Unit)? = null,
    start: String? = null,
    onTap: () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .background(if (pressed) LocalW95Theme.current.highlight else W95.Face)
            .readerItem(
                ReaderItem(name = label, clickLabel = "Open", onClick = onTap, onMenu = onLongPress?.let { f -> { f(Offset.Zero) } }, start = start)
            )
            .pointerInput(label) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = { onTap() },
                    onLongPress = onLongPress?.let { f -> { at: Offset -> f(at) } },
                )
            },
        contentAlignment = Alignment.Center,
    ) { icon() }
}

@Composable
private fun ProgramRow(vm: LauncherViewModel, app: AppEntry, onPicked: () -> Unit = {}) {
    var pressed by remember { mutableStateOf(false) }
    val origin = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(SUB_ROW)
            .background(if (pressed) LocalW95Theme.current.highlight else W95.Menu)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    clickLabel = "Open",
                    onClick = { onPicked(); vm.launch(app) },
                    onMenu = { vm.showContext(origin[0], vm.programMenu(app)) },
                )
            )
            .pointerInput(app.id) {
                detectTapGestures(
                    onPress = {
                        pressed = true
                        tryAwaitRelease()
                        pressed = false
                    },
                    onTap = {
                        onPicked()
                        vm.launch(app)
                    },
                    onLongPress = { at -> vm.showContext(origin[0] + at, vm.programMenu(app)) },
                )
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VisualIcon(vm.appVisual(app), 30.dp)
        Spacer(Modifier.width(10.dp))
        W95Text(
            app.label,
            color = if (pressed) W95.White else W95.Black,
            size = 15.sp,
            modifier = Modifier.weight(1f),
        )
    }
}
