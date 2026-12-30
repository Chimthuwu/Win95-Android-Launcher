package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.platform.LocalView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.isImeVisible
import dev.win95.launcher.PROGRAMS_BAR_DP
import kotlinx.coroutines.delay
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.zIndex
import androidx.compose.foundation.layout.Spacer
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.fillMaxWidth
import dev.win95.launcher.Diag
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.SYS_BIN
import dev.win95.launcher.Visual
import kotlin.math.floor
import kotlin.math.roundToInt

/** Grid geometry, shared with the PC editor via the bridge so its preview matches. */
const val CELL_W_DP = 84
const val CELL_H_DP = 100
const val TASKBAR_DP = 50

/**
 * One solved grid layout: where cells start and how big they are. The desktop draws with the
 * *settled* geometry while a size change is settling, so a transient change (the keyboard, a
 * transition) moves and hides nothing — see Desktop.
 */
private data class GridGeo(val cols: Int, val rows: Int, val cellWpx: Float, val cellHpx: Float, val padX: Float, val topPx: Float)

/** Dragging an icon, one cell at a time: a screen reader's actions. */
private val MOVES = listOf(Triple("left", -1, 0), Triple("right", 1, 0), Triple("up", 0, -1), Triple("down", 0, 1))

private val SELECTED_TINT = Color(0x990000A8)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Desktop(
    vm: LauncherViewModel,
    modifier: Modifier = Modifier,
    /** What swiping sideways opens, as actions for screen readers. */
    swipeActions: List<Pair<String, () -> Unit>> = emptyList(),
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val statusTop = if (Skins.mac) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val topPad = statusTop + 6.dp
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // Display Properties > Icon size scales the cells, the icons and their labels together.
    val scale = vm.iconScale
    val cellW = (CELL_W_DP * scale).dp
    val cellH = (CELL_H_DP * scale).dp

    var dragId by remember { mutableStateOf<String?>(null) }
    var dragDelta by remember { mutableStateOf(Offset.Zero) }
    // Where the desktop sits on screen: menus are placed in screen coordinates, and a docked
    // Programs bar on the left moves the desktop to the right.
    val origin = remember { arrayOf(Offset.Zero) }
    // The grid as last drawn (padX, top, cell width, cell height, cols, rows), for the desktop menu's
    // "New Folder", which appears in the cell that was pressed.
    val geo = remember { FloatArray(6) }
    // The keyboard (Rename, Run...) shrinks the desktop for a moment. The grid keeps the height it
    // had without it, so the icons don't get shuffled into fewer rows and back.
    val imeOpen = WindowInsets.isImeVisible
    val heldHeight = remember { arrayOf(0.dp) }
    val swipeDown = with(density) { 56.dp.toPx() }

    BoxWithConstraints(
        modifier
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .background(if (Skins.soft) Color.Transparent else vm.wallpaper)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = {
                        vm.selectedId = null
                        vm.closeMenus()
                    },
                    onLongPress = { at ->
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        vm.selectedId = null
                        val cell = if (geo[2] > 0f && geo[3] > 0f) {
                            val c = floor((at.x - geo[0]) / geo[2]).toInt().coerceIn(0, geo[4].toInt() - 1)
                            val r = floor((at.y - geo[1]) / geo[3]).toInt().coerceIn(0, geo[5].toInt() - 1)
                            c to r
                        } else null
                        vm.showContext(origin[0] + at, vm.desktopMenu(cell))
                    },
                )
            }
            .pointerInput(Unit) {
                // Swipe down anywhere on the desktop: Android's notifications and quick settings.
                var total = 0f
                var fired = false
                detectVerticalDragGestures(
                    onDragStart = {
                        total = 0f
                        fired = false
                    },
                    onVerticalDrag = { change, dy ->
                        total += dy
                        if (!fired && total > swipeDown) {
                            fired = true
                            change.consume()
                            vm.closeMenus()
                            vm.expandNotifications()
                        }
                    },
                )
            }
    ) {
        if (!imeOpen || heldHeight[0] == 0.dp) heldHeight[0] = maxHeight
        val gridHeight = if (imeOpen) heldHeight[0] else maxHeight
        // A docked Programs bar takes its width from the desktop. The grid is sized as if it weren't
        // there and the cells are narrowed to fit, so docking or hiding the bar never moves an icon.
        val fullWidth = maxWidth + if (vm.programsBarDocked) PROGRAMS_BAR_DP.dp else 0.dp
        val cols = floor(fullWidth / cellW).toInt().coerceAtLeast(1)
        val rows = floor((gridHeight - topPad) / cellH).toInt().coerceAtLeast(1)
        val cellWpx = minOf(with(density) { cellW.toPx() }, with(density) { maxWidth.toPx() } / cols)
        // Stretch the rows to use the full height, so the bottom row sits right above the taskbar
        // instead of leaving a gap of up to one row there.
        val cellHpx = maxOf(with(density) { cellH.toPx() }, with(density) { (gridHeight - topPad).toPx() } / rows)
        val topPx = with(density) { topPad.toPx() }
        // spread leftover width evenly so the grid is centred
        val padX = ((with(density) { maxWidth.toPx() } - cols * cellWpx) / 2f).coerceAtLeast(0f)

        // The geometry computed from the constraints right now...
        val geoNow = GridGeo(cols, rows, cellWpx, cellHpx, padX, topPx)
        // ...and the one that is actually drawn with. `settled` is the geometry the icon positions
        // are reconciled to; `active` is what's on screen. When the computed geometry changes, the
        // last settled one keeps being drawn for a moment, so a size that only lasts an instant (a
        // window resizing, a transition, the keyboard) never moves an icon, never hides one —
        // icons used to vanish for up to the whole settle delay when the new grid was drawn before
        // their positions had been reconciled to it. If the change holds, reconcile once.
        var settled by remember { mutableStateOf<GridGeo?>(null) }
        var active by remember { mutableStateOf<GridGeo?>(null) }
        val show = active ?: geoNow
        geo[0] = show.padX; geo[1] = show.topPx; geo[2] = show.cellWpx; geo[3] = show.cellHpx; geo[4] = show.cols.toFloat(); geo[5] = show.rows.toFloat()

        LaunchedEffect(geoNow) {
            val s = settled
            when {
                // The very first layout: reconcile straight away (first-run bottom-row icons and
                // saved arrangements need the real grid before anything is drawn).
                s == null -> {
                    settled = geoNow
                    active = geoNow
                    Diag.d("desktop grid: first layout ${geoNow.cols}x${geoNow.rows}")
                    vm.fitToGrid(geoNow.cols, geoNow.rows, fromScreen = true)
                }
                // Back to the reconciled geometry (a transient change ended): draw with it again.
                geoNow == s -> active = geoNow
                else -> {
                    delay(400)
                    // Re-check: the change may have reverted while we waited.
                    if (settled == s) {
                        settled = geoNow
                        active = geoNow
                        Diag.d("desktop grid: size change settled at ${geoNow.cols}x${geoNow.rows}, reconciling icons")
                        vm.fitToGrid(geoNow.cols, geoNow.rows, fromScreen = true)
                    }
                }
            }
        }
        // Icons added while the grid is known (seeding, new shortcuts) get their cells without
        // touching the arrangement.
        LaunchedEffect(vm.desktop.size, show) {
            vm.fitToGrid(show.cols, show.rows, fromScreen = false)
        }
        LaunchedEffect(show, maxWidth, maxHeight, navBottom, scale) {
            vm.reportLayout(
                widthDp = maxWidth.value,
                heightDp = maxHeight.value,
                topDp = topPad.value,
                navDp = navBottom.value,
                padXDp = with(density) { show.padX.toDp().value },
                cellWDp = cellW.value,
                cellHDp = with(density) { show.cellHpx.toDp().value },
                cols = show.cols,
                rows = show.rows,
            )
        }

        val iconCellW = with(density) { show.cellWpx.toDp() }
        // The empty desktop, for screen readers: its menu and its swipes.
        Box(
            Modifier.matchParentSize().readerPane(null, order = -1f).readerItem(
                ReaderItem(
                    name = "Desktop",
                    start = Layer.DESKTOP,
                    role = null,
                    clickLabel = "Show menu",
                    onClick = {
                        vm.selectedId = null
                        vm.showContext(origin[0] + Offset(show.cellWpx * 0.5f, show.topPx + show.cellHpx), vm.desktopMenu())
                    },
                    actions = swipeActions + ("Open Android notifications" to { vm.closeMenus(); vm.expandNotifications() }),
                )
            )
        )
        // One log line per icon that can't be drawn, to say exactly what was missing when the
        // reported refresh happens.
        val hiddenLogged = remember { HashSet<String>() }
        Box(Modifier.matchParentSize().readerPane(null)) {
            DesktopWidgets(vm, show.cols, show.rows, show.cellWpx, show.cellHpx, show.padX, show.topPx) { origin[0] + it }
            PageDots(vm, Modifier.align(Alignment.BottomCenter))
            for (slot in vm.desktop.toList()) {
                if (slot.page != vm.pages.current || slot.col < 0 || slot.col >= show.cols || slot.row < 0 || slot.row >= show.rows) continue
                val label = vm.labelOf(slot.id)
                val visual = if (label == null) null else vm.visualOf(slot.id)
                if (label == null || visual == null) {
                    if (hiddenLogged.add(slot.id)) {
                        Diag.w("desktop: '${slot.id}' not drawn (${if (label == null) "no label yet" else "no visual yet"}); catalogue=${vm.apps.size}")
                    }
                    continue
                }
                hiddenLogged.remove(slot.id)
                key(slot.id) {
                    val dragging = dragId == slot.id
                    val baseX = show.padX + slot.col * show.cellWpx
                    val baseY = show.topPx + slot.row * show.cellHpx
                    val x = baseX + if (dragging) dragDelta.x else 0f
                    val y = baseY + if (dragging) dragDelta.y else 0f

                    DesktopIcon(
                        label = label,
                        visual = visual,
                        badge = vm.badgeCount(slot.id),
                        selected = vm.selectedId == slot.id,
                        scale = scale,
                        cellWidth = iconCellW,
                        modifier = Modifier
                            .readerItem(
                                ReaderItem(
                                    selected = if (vm.selectedId == slot.id) true else null,
                                    clickLabel = "Open",
                                    onClick = { vm.openShortcut(slot.id) },
                                    onMenu = {
                                        vm.selectedId = slot.id
                                        vm.showContext(
                                            origin[0] + Offset(baseX + cellWpx * 0.55f, baseY + cellHpx * 0.55f),
                                            vm.iconMenu(slot.id),
                                        )
                                    },
                                    actions = MOVES.map { (name, dc, dr) ->
                                        "Move $name" to {
                                            val at = vm.moveIcon(slot.id, dc, dr)
                                            view.say(if (at == null) "Edge of the desktop" else "$label, column ${at.first + 1}, row ${at.second + 1}")
                                        }
                                    },
                                )
                            )
                            .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                            .zIndex(if (dragging) 10f else 0f)
                            .iconGestures(
                                onDown = {
                                    vm.closeMenus()
                                    vm.selectedId = slot.id
                                },
                                onTap = { vm.openShortcut(slot.id) },
                                onLongPress = {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    dragId = slot.id
                                    dragDelta = Offset.Zero
                                },
                                onDrag = { dragDelta += it },
                                onDragEnd = { total ->
                                    val moved = total.getDistance() > with(density) { 12.dp.toPx() }
                                    if (moved) {
                                        val cx = baseX + dragDelta.x + show.cellWpx / 2f - show.padX
                                        val cy = baseY + dragDelta.y + show.cellHpx / 2f - show.topPx
                                        val col = floor(cx / show.cellWpx).toInt().coerceIn(0, show.cols - 1)
                                        val row = floor(cy / show.cellHpx).toInt().coerceIn(0, show.rows - 1)
                                        // Pushed well past the side of the screen: over to the next page there.
                                        val past = show.cellWpx * 0.15f
                                        val turn = if (cx < past) -1 else if (cx > show.cols * show.cellWpx - past) 1 else 0
                                        if (turn != 0 && slot.page + turn in 0 until vm.pages.count) vm.moveToPage(slot.id, slot.page + turn)
                                        else vm.dropIcon(slot.id, col, row)
                                    } else {
                                        // long-press without dragging -> context menu
                                        vm.showContext(
                                            origin[0] + Offset(baseX + cellWpx * 0.55f, baseY + cellHpx * 0.55f),
                                            vm.iconMenu(slot.id),
                                        )
                                    }
                                    dragId = null
                                    dragDelta = Offset.Zero
                                },
                            ),
                    )
                }
            }
        }
    }
}

@Composable
private fun DesktopIcon(
    label: String,
    visual: Visual,
    badge: Int,
    selected: Boolean,
    scale: Float,
    cellWidth: Dp,
    modifier: Modifier = Modifier,
) {
    val theme = LocalW95Theme.current
    Column(
        modifier
            .width(cellWidth)
            .height((CELL_H_DP * scale).dp)
            .padding(top = 6.dp, start = 2.dp, end = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Badged(badge) { VisualIcon(visual, (48 * scale).dp, tint = if (selected) SELECTED_TINT else null) }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier
                .background(if (selected) theme.highlight else Color.Transparent)
                .padding(horizontal = 3.dp, vertical = 1.dp)
        ) {
            W95Text(
                label,
                color = theme.label,
                size = (12 * scale).sp,
                maxLines = 2,
                align = TextAlign.Center,
                shadow = Skins.soft,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** [content] with the number of waiting notifications on its top right corner; none for 0. */
@Composable
fun Badged(count: Int, content: @Composable () -> Unit) {
    Box {
        content()
        if (count > 0) {
            val said = if (count == 1) "1 notification" else "$count notifications"
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .offset(x = 8.dp, y = (-4).dp)
                    .defaultMinSize(minWidth = 18.dp)
                    .background(Color(0xFFD00000))
                    .border(1.dp, Color.White)
                    .padding(horizontal = 3.dp)
                    .semantics { contentDescription = said },
                contentAlignment = Alignment.Center,
            ) {
                W95Text(if (count > 99) "99+" else count.toString(), color = Color.White, size = 11.sp, bold = true, maxLines = 1)
            }
        }
    }
}

@Composable
fun VisualIcon(visual: Visual, iconSize: Dp, modifier: Modifier = Modifier, tint: Color? = null) {
    when (visual) {
        is Visual.Art -> PixelIcon(visual.art, iconSize, modifier, tint)
        is Visual.Img -> PixelImage(visual.image, iconSize, modifier, tint, smooth = visual.smooth)
    }
}

/**
 * Tap = open. Press-and-hold = pick up the icon; drag to move it, or release in place for its menu.
 * (A single pointerInput handles all of it so taps, long-presses and drags never fight each other.)
 */
@Composable
private fun Modifier.iconGestures(
    onDown: () -> Unit,
    onTap: () -> Unit,
    onLongPress: () -> Unit,
    onDrag: (Offset) -> Unit,
    onDragEnd: (total: Offset) -> Unit,
): Modifier {
    val cDown = rememberUpdatedState(onDown)
    val cTap = rememberUpdatedState(onTap)
    val cLong = rememberUpdatedState(onLongPress)
    val cDrag = rememberUpdatedState(onDrag)
    val cEnd = rememberUpdatedState(onDragEnd)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            down.consume() // keep the desktop background from also seeing this touch
            cDown.value()

            var outcome = 0 // 0 = long press, 1 = tap, 2 = cancelled
            withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                while (true) {
                    val event = awaitPointerEvent()
                    val c = event.changes.firstOrNull { it.id == down.id }
                    if (c == null) {
                        outcome = 2
                        break
                    }
                    if (c.changedToUpIgnoreConsumed()) {
                        c.consume()
                        outcome = 1
                        break
                    }
                    if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) {
                        outcome = 2
                        break
                    }
                }
            }

            when (outcome) {
                1 -> cTap.value()
                0 -> {
                    cLong.value()
                    var total = Offset.Zero
                    drag(down.id) { change ->
                        val d = change.positionChange()
                        total += d
                        change.consume()
                        cDrag.value(d)
                    }
                    cEnd.value(total)
                }
                else -> Unit
            }
        }
    }
}

/** Overlay that shows a context menu at a point and dismisses on any outside tap. */
@Composable
fun ContextMenuLayer(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    val menu = vm.contextMenu ?: return
    Box(
        modifier
            .fillMaxSize()
            .semantics { dismiss { vm.closeContext(); true } }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { vm.closeContext() }, onLongPress = { vm.closeContext() })
            }
    ) {
        val open = menu.open
        // How far down the line with the open menu is.
        var lineAt by remember { mutableStateOf(0f) }
        Layout(content = {
            // A list longer than the screen scrolls.
            Box(Modifier.verticalScroll(rememberScrollState())) {
                W95MenuList(
                    menu.entries,
                    onDismiss = { vm.closeContext() },
                    // Behind its submenu it can still be tapped, but a screen reader stays in the submenu.
                    modifier = Modifier.unread(open != null),
                    layer = Layer.CONTEXT,
                    open = open,
                    onSub = { vm.openContextSub(it) },
                    subAt = { lineAt = it },
                )
            }
            if (open?.sub != null) Box { W95MenuList(open.sub, onDismiss = { vm.closeContext() }, layer = Layer.CONTEXT_SUB) }
        }) { measurables, c ->
            val fit = c.copy(minWidth = 0, minHeight = 0)
            val main = measurables[0].measure(fit)
            val sub = measurables.getOrNull(1)?.measure(fit)
            fun inside(at: Int, size: Int, room: Int) = at.coerceIn(0, (room - size).coerceAtLeast(0))
            val x = inside(menu.at.x.roundToInt(), main.width, c.maxWidth)
            val y = inside(menu.at.y.roundToInt(), main.height, c.maxHeight)
            layout(c.maxWidth, c.maxHeight) {
                main.place(x, y)
                if (sub != null) {
                    // To the right of its line, else to the left, else over the menu as far right as it goes.
                    val lap = 3.dp.roundToPx()
                    val right = x + main.width - lap
                    val left = x - sub.width + lap
                    val sx = if (right + sub.width <= c.maxWidth) right else if (left >= 0) left else inside(right, sub.width, c.maxWidth)
                    sub.place(sx, inside(y + lineAt.roundToInt(), sub.height, c.maxHeight))
                }
            }
        }
    }
}
