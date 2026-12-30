package dev.win95.launcher.ui

import android.appwidget.AppWidgetProviderInfo
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.zIndex
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.widgets.DeskWidget
import dev.win95.launcher.widgets.WidgetGrid
import kotlin.math.roundToInt

/** The widgets of the page on show, each in a little window over the cells it covers. */
@Composable
internal fun DesktopWidgets(
    vm: LauncherViewModel,
    cols: Int,
    rows: Int,
    cellW: Float,
    cellH: Float,
    padX: Float,
    top: Float,
    /** Where a point on the desktop is on the screen, for menus. */
    onScreen: (Offset) -> Offset,
) {
    vm.pages.widgets.filter { it.page == vm.pages.current }.forEach { widget ->
        key(widget.id) {
            val at = WidgetGrid.fit(widget, cols, rows)
            DeskWidgetWindow(vm, widget, at, cellW, cellH, padX + at.col * cellW, top + at.row * cellH, onScreen) { dx, dy ->
                vm.pages.move(widget.id, at.col + (dx / cellW).roundToInt(), at.row + (dy / cellH).roundToInt())
            }
        }
    }
}

@Composable
private fun DeskWidgetWindow(
    vm: LauncherViewModel,
    widget: DeskWidget,
    at: DeskWidget,
    cellW: Float,
    cellH: Float,
    x: Float,
    y: Float,
    onScreen: (Offset) -> Offset,
    onMoved: (Float, Float) -> Unit,
) {
    val density = LocalDensity.current
    val theme = LocalW95Theme.current
    val info = remember(widget.id) { vm.pages.host.info(widget.id) }
    val name = remember(widget.id) { vm.pages.label(widget) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    val moved by rememberUpdatedState(onMoved)
    val width = with(density) { (at.w * cellW).toDp() } - 4.dp
    val height = with(density) { (at.h * cellH).toDp() } - 4.dp
    val here = remember { arrayOf(Offset.Zero) }
    val current by rememberUpdatedState(widget)
    fun menu(point: Offset) = vm.showContext(point, vm.pages.menu(current))

    Column(
        Modifier
            .offset { IntOffset((x + (drag?.x ?: 0f)).roundToInt(), (y + (drag?.y ?: 0f)).roundToInt()) }
            .zIndex(if (drag != null) 9f else 0f)
            .padding(2.dp)
            .size(width, height)
            // A touch on a widget is the widget's: the desktop underneath leaves it alone.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } }
            .bevel(raised = true)
            .padding(2.dp)
    ) {
        // The title bar: hold and drag to move; hold, or tap the button, for the menu.
        Row(
            Modifier
                .fillMaxWidth()
                .height(20.dp)
                .background(theme.titleStart)
                .onGloballyPositioned { here[0] = it.positionInRoot() }
                .pointerInput(widget.id) {
                    var total = Offset.Zero
                    detectDragGesturesAfterLongPress(
                        onDragStart = {
                            total = Offset.Zero
                            drag = Offset.Zero
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            total += amount
                            drag = total
                        },
                        onDragEnd = {
                            drag = null
                            if (total.getDistance() > 12.dp.toPx()) moved(total.x, total.y) else menu(here[0])
                        },
                        onDragCancel = { drag = null },
                    )
                }
                .padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            W95Text(name, color = W95.White, size = 11.sp, bold = true, maxLines = 1, modifier = Modifier.weight(1f))
            Box(
                Modifier
                    .width(24.dp)
                    .height(18.dp)
                    .press { menu(here[0]) }
                    .semantics { contentDescription = "Menu for $name widget" }
                    .bevel(raised = true, thin = true),
                contentAlignment = Alignment.Center,
            ) { W95Text("▾", size = 11.sp, maxLines = 1, modifier = Modifier.unread()) }
        }
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (info == null) {
                W95Text("This widget's program is not available.", size = 12.sp, maxLines = 4, color = Color.Black)
            } else {
                val wide = (width - 8.dp).value.roundToInt()
                val tall = (height - 28.dp).value.roundToInt()
                AndroidView(
                    factory = { context -> vm.pages.host.host.createView(context, widget.id, info) },
                    update = { view ->
                        @Suppress("DEPRECATION")
                        view.updateAppWidgetSize(Bundle(), wide, tall, wide, tall)
                    },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

/** With more than one page: which one this is. */
@Composable
internal fun PageDots(vm: LauncherViewModel, modifier: Modifier = Modifier) {
    if (vm.pages.count < 2) return
    Row(
        modifier.padding(bottom = 1.dp).semantics { contentDescription = "Page ${vm.pages.current + 1} of ${vm.pages.count}" },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        repeat(vm.pages.count) { p ->
            val here = p == vm.pages.current
            Box(Modifier.size(7.dp).bevel(raised = !here, thin = true, fill = if (here) W95.White else W95.Face))
        }
    }
}

/** Desktop menu > Add Widget: what the installed programs offer. */
@Composable
internal fun AddWidgetContent(vm: LauncherViewModel, close: () -> Unit) {
    val pm = vm.packageManager
    val offered: List<Pair<String, AppWidgetProviderInfo>> = remember {
        vm.pages.host.providers().map { p ->
            val program = try {
                pm.getApplicationLabel(pm.getApplicationInfo(p.provider.packageName, 0)).toString()
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                p.provider.packageName
            }
            program to p
        }.sortedWith(compareBy({ it.first.lowercase() }, { it.second.loadLabel(pm) }))
    }
    Column {
        W95Text("Choose a widget for page ${vm.pages.current + 1}:", size = 13.sp, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).height(380.dp).bevel(raised = false, fill = W95.White)) {
            items(offered) { (program, provider) ->
                val label = provider.loadLabel(pm)
                Column(
                    Modifier
                        .fillMaxWidth()
                        .press {
                            close()
                            vm.pages.addWidget(provider)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                ) {
                    W95Text(label, size = 14.sp, maxLines = 1)
                    W95Text(program, size = 11.sp, color = W95.Shadow, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = close) { W95Text("Cancel") }
        }
    }
}
