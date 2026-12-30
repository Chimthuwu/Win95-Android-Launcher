package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.dismiss
import androidx.activity.compose.BackHandler
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import dev.win95.launcher.ProgramsBar
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import android.app.Activity
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import dev.win95.launcher.R
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import dev.win95.launcher.ScreenMode
import java.text.DateFormat
import java.util.Date

@Composable
fun LauncherApp(vm: LauncherViewModel) {
    BackHandler { vm.onBack() }
    val t = vm.theme
    // The phone's own clock and icons turn dark over a Mac's light menu bar.
    val view = LocalView.current
    val darkIcons = Skins.mac && vm.screen == ScreenMode.Desktop
    SideEffect {
        (view.context as? Activity)?.window?.let { WindowCompat.getInsetsController(it, view).isAppearanceLightStatusBars = darkIcons }
    }
    val soft = Skins.soft
    val uiTheme = remember(t, soft) {
        if (soft) W95Theme(XP.BlueLight, XP.Blue, W95.White, XP.Highlight)
        else W95Theme(Color(t.titleStart), Color(t.titleEnd), Color(t.label), Color(t.highlight))
    }
    CompositionLocalProvider(LocalW95Theme provides uiTheme) {
        // Over everything, so it is drawn last.
        Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().crtFringe()) {
        when (vm.screen) {
            ScreenMode.Desktop -> ProvideScreenReader(
                Layer.top(vm.contextMenu != null, vm.startOpen, vm.startSub, vm.focusedId, vm.activeDesktopShown, vm.programsBarShown, vm.contextMenu?.open != null)
            ) { DesktopScreen(vm) }
            ScreenMode.SafeToTurnOff -> SafeToTurnOffScreen(vm)
            ScreenMode.Booting -> BootScreen()
            ScreenMode.Dos -> DosScreen(vm)
        }
        }
        SaverLayer(vm)
        CrtLayer(vm.screen)
        }
    }
}

@Composable
private fun DesktopScreen(vm: LauncherViewModel) {
    // A Mac's menu bar has already stepped clear of the status bar.
    val statusTop = if (Skins.mac) 0.dp else WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    // What is under a menu or a dialog box isn't read. The taskbar stays: it switches windows.
    val menu = vm.contextMenu != null
    val covered = menu || vm.startOpen
    val dialog = vm.windows.any { it.id == vm.focusedId && it.kind.isDialog }
    Box(Modifier.fillMaxSize().background(vm.wallpaper)) {
    // XP's rolling hills, cut to fit the screen.
    if (Skins.xp) {
        Image(painterResource(R.drawable.xp_bliss), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
    if (Skins.mac) AquaWallpaper()
    Column(Modifier.fillMaxSize().imePadding()) {
        if (Skins.mac) MacMenuBar(vm, Modifier.unread(menu).readerPane(null, order = 4f))
        // "screen": everything above the taskbar. Menus and windows are layered inside it.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val docked = vm.programsBarDocked
            val swipes = swipePlan(vm)
            Row(Modifier.fillMaxSize().unread(covered || dialog || vm.activeDesktopShown || vm.programsBarShown).readerPane(null, order = 2f)) {
                if (docked && vm.programsBar == ProgramsBar.Left) ProgramsBarStrip(vm, statusTop)
                Desktop(vm, Modifier.weight(1f).fillMaxHeight().then(desktopSwipes(vm, swipes)), pageActions(vm) + swipeActions(vm, swipes))
                if (docked && vm.programsBar == ProgramsBar.Right) ProgramsBarStrip(vm, statusTop)
            }
            Box(Modifier.fillMaxSize().unread(covered || dialog).readerPane(null, order = 1f)) {
                ProgramsBarPopout(vm, statusTop)
                ActiveDesktopPopout(vm, statusTop, swipes)
            }
            WindowsLayer(vm, statusTop, Modifier.unread(covered).readerPane(null))
            if (vm.startOpen) StartMenuLayer(vm, statusTop, Modifier.unread(menu))
            ContextMenuLayer(vm)
        }
        val bar = Modifier.unread(menu).readerPane(null, order = 3f)
        if (Skins.mac) MacDock(vm, bar) else Taskbar(vm, bar)
    }
    }
}

/**
 * The desktop's one horizontal-gesture plan. The Programs bar keeps its original gesture (a swipe
 * away from its edge); Active Desktop takes the other horizontal direction, except that with no
 * drawer at all it takes the leftwards swipe. So: drawer on the left or no drawer, swipe right
 * opens the drawer and swipe left opens Active Desktop; drawer on the right keeps its leftwards
 * gesture and Active Desktop moves to the rightwards one. One pointer listener handles both, so
 * the two panels never fight each other.
 */
data class SwipePlan(
    val drawerLeftward: Boolean,
    val drawerRightward: Boolean,
    /** Which direction opens Active Desktop: leftwards (panel on the right edge) or rightwards. */
    val activeDesktopLeftward: Boolean,
)

@Composable
private fun swipePlan(vm: LauncherViewModel): SwipePlan {
    val drawerOn = vm.programsBar != ProgramsBar.Off && vm.programsBarSwipe
    val fromRight = vm.programsBar == ProgramsBar.Right
    val drawerLeftward = drawerOn && fromRight
    val drawerRightward = drawerOn && !fromRight
    return SwipePlan(
        drawerLeftward = drawerLeftward,
        drawerRightward = drawerRightward,
        activeDesktopLeftward = if (drawerOn) !drawerLeftward else true,
    )
}

/**
 * The one horizontal-swipe listener for the desktop, covering both the Programs bar drawer and
 * Active Desktop (see [SwipePlan]). Not an edge swipe, so it doesn't fight Android's Back gesture.
 */
@Composable
private fun desktopSwipes(vm: LauncherViewModel, plan: SwipePlan): Modifier {
    val threshold = with(LocalDensity.current) { 48.dp.toPx() }
    return Modifier.pointerInput(plan) {
        var total = 0f
        var fired = false
        detectHorizontalDragGestures(
            onDragStart = {
                total = 0f
                fired = false
            },
            onHorizontalDrag = { change, amount ->
                total += amount
                if (fired) return@detectHorizontalDragGestures
                val page = vm.pages.current
                when {
                    (total < -threshold && page < vm.pages.count - 1) || (total > threshold && page > 0) -> {
                        change.consume()
                        vm.closeMenus()
                        vm.pages.current = if (total < 0) page + 1 else page - 1
                        fired = true
                    }
                    total < -threshold && plan.drawerLeftward -> {
                        change.consume()
                        vm.closeMenus()
                        vm.programsBarShown = true
                        fired = true
                    }
                    // Swipe left: Active Desktop (when it isn't open already - the panel's own
                    // swipe/tap/Back handling puts it away).
                    total < -threshold && plan.activeDesktopLeftward && !vm.activeDesktopShown -> {
                        change.consume()
                        vm.toggleActiveDesktop()
                        fired = true
                    }
                    total > threshold && plan.drawerRightward -> {
                        change.consume()
                        vm.closeMenus()
                        vm.programsBarShown = true
                        fired = true
                    }
                    // Mirrored setup: the drawer on the right keeps the leftwards swipe, so the
                    // rightwards one opens Active Desktop (its panel then sits on the left edge).
                    total > threshold && !plan.activeDesktopLeftward && !vm.activeDesktopShown -> {
                        change.consume()
                        vm.toggleActiveDesktop()
                        fired = true
                    }
                    else -> Unit
                }
            },
        )
    }
}

/** The same two swipes, as actions on the desktop for screen readers. */
private fun swipeActions(vm: LauncherViewModel, plan: SwipePlan): List<Pair<String, () -> Unit>> = buildList {
    add("Open Active Desktop" to { if (!vm.activeDesktopShown) vm.toggleActiveDesktop() })
    if (plan.drawerLeftward || plan.drawerRightward) {
        add("Open Programs bar" to { vm.closeMenus(); vm.programsBarShown = true })
    }
}

private fun pageActions(vm: LauncherViewModel): List<Pair<String, () -> Unit>> = buildList {
    if (vm.pages.current < vm.pages.count - 1) add("Next page" to { vm.pages.current++ })
    if (vm.pages.current > 0) add("Previous page" to { vm.pages.current-- })
}

/** Swipe mode: the bar slides over the desktop; picking an app (or tapping away) puts it back. */
@Composable
private fun ProgramsBarPopout(vm: LauncherViewModel, statusTop: androidx.compose.ui.unit.Dp) {
    if (vm.programsBar == ProgramsBar.Off || !vm.programsBarSwipe) return
    val fromRight = vm.programsBar == ProgramsBar.Right
    val hideThreshold = with(LocalDensity.current) { 32.dp.toPx() }
    if (vm.programsBarShown) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { vm.programsBarShown = false }
            }
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = if (fromRight) Alignment.CenterEnd else Alignment.CenterStart) {
        AnimatedVisibility(
            visible = vm.programsBarShown,
            enter = slideInHorizontally(tween(160)) { if (fromRight) it else -it },
            exit = slideOutHorizontally(tween(140)) { if (fromRight) it else -it },
        ) {
            // Swiping it back towards its edge also hides it.
            val hideSwipe = Modifier.pointerInput(fromRight) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onHorizontalDrag = { _, amount ->
                            total += amount
                            if ((fromRight && total > hideThreshold) || (!fromRight && total < -hideThreshold)) {
                                vm.programsBarShown = false
                            }
                        },
                    )
                }
            if (vm.programsBarFull) {
                ProgramsBarPanel(vm, statusTop, modifier = hideSwipe.semantics { dismiss { vm.programsBarShown = false; true } }, onPicked = { vm.programsBarShown = false })
            } else {
                ProgramsBarStrip(vm, statusTop, modifier = hideSwipe.semantics { dismiss { vm.programsBarShown = false; true } }, onPicked = { vm.programsBarShown = false })
            }
        }
    }
}

/**
 * Active Desktop slides over the desktop from its edge without touching the grid or the icons.
 * Tapping the desktop outside it puts it away, and so does swiping it back towards that edge.
 */
@Composable
private fun ActiveDesktopPopout(
    vm: LauncherViewModel,
    statusTop: androidx.compose.ui.unit.Dp,
    plan: SwipePlan,
) {
    val fromRight = plan.activeDesktopLeftward // swipe left => panel reveals from the right edge
    val hideThreshold = with(LocalDensity.current) { 32.dp.toPx() }
    if (vm.activeDesktopShown) {
        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                detectTapGestures { vm.activeDesktopShown = false }
            }
        )
    }
    Box(Modifier.fillMaxSize(), contentAlignment = if (fromRight) Alignment.CenterEnd else Alignment.CenterStart) {
        AnimatedVisibility(
            visible = vm.activeDesktopShown,
            enter = slideInHorizontally(tween(160)) { if (fromRight) it else -it },
            exit = slideOutHorizontally(tween(140)) { if (fromRight) it else -it },
        ) {
            // Swiping the panel towards its edge also puts it away.
            val hideSwipe = Modifier.pointerInput(fromRight) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onHorizontalDrag = { _, amount ->
                        total += amount
                        if ((fromRight && total > hideThreshold) || (!fromRight && total < -hideThreshold)) {
                            vm.activeDesktopShown = false
                        }
                    },
                )
            }
            ActiveDesktopPanel(vm, statusTop, modifier = hideSwipe.semantics { dismiss { vm.activeDesktopShown = false; true } }, onPicked = { vm.activeDesktopShown = false })
        }
    }
}

@Composable
private fun SafeToTurnOffScreen(vm: LauncherViewModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .readerItem(ReaderItem(role = null, clickLabel = "Turn on", onClick = { vm.wake() }))
            .pointerInput(Unit) { detectTapGestures { vm.wake() } },
        contentAlignment = Alignment.Center,
    ) {
        BasicText(
            "It's now safe to turn off\nyour computer.",
            style = TextStyle(
                color = Color(0xFFFF8C00),
                fontSize = 24.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            ),
        )
        BasicText(
            "(tap anywhere to turn it back on)",
            modifier = Modifier.padding(top = 140.dp),
            style = TextStyle(color = Color(0xFF555555), fontSize = 12.sp, fontFamily = FontFamily.Monospace),
        )
    }
}

@Composable
private fun BootScreen() {
    Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PixelIcon(Art.flag, 96.dp)
            Spacer(Modifier.height(20.dp))
            BasicText(
                "Starting Windows 95...",
                style = TextStyle(color = Color(0xFFC0C0C0), fontSize = 16.sp, fontFamily = FontFamily.Monospace),
            )
        }
    }
}

private val DOS_STYLE = TextStyle(
    color = Color(0xFFC0C0C0),
    fontSize = 15.sp,
    fontFamily = FontFamily.Monospace,
)

/** "Restart in MS-DOS mode": a tiny fake prompt. `exit` goes back to Windows. */
@Composable
private fun DosScreen(vm: LauncherViewModel) {
    val lines = remember {
        mutableStateListOf(
            "Microsoft(R) Windows 95",
            "   (C)Copyright Microsoft Corp 1981-1995.",
            "",
            "Type HELP for a list of commands, EXIT to return to Windows.",
            "",
        )
    }
    var input by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current

    LaunchedEffect(Unit) {
        runCatching { focus.requestFocus() }
        keyboard?.show()
    }
    LaunchedEffect(lines.size) {
        withFrameNanos { }
        scroll.scrollTo(scroll.maxValue)
    }

    fun execute(raw: String) {
        lines.add("C:\\>$raw")
        val cmd = raw.trim()
        val lower = cmd.lowercase()
        when {
            cmd.isEmpty() -> Unit
            lower == "exit" || lower == "win" -> vm.wake()
            lower == "cls" -> lines.clear()
            lower == "ver" -> {
                lines.add("")
                lines.add("Windows 95. [Version 4.00.950]")
            }
            lower == "help" -> {
                lines.add("DIR      list installed programs")
                lines.add("START x  run program x")
                lines.add("VER      show version")
                lines.add("DATE     show date")
                lines.add("TIME     show time")
                lines.add("ECHO x   print x")
                lines.add("CLS      clear the screen")
                lines.add("EXIT     return to Windows")
            }
            lower == "dir" -> {
                lines.add(" Volume in drive C is ANDROID")
                lines.add(" Directory of C:\\PROGRA~1")
                lines.add("")
                vm.apps.forEach { lines.add(it.label.uppercase().take(24).padEnd(26) + "<APP>") }
                lines.add("        ${vm.apps.size} file(s)")
            }
            lower == "date" -> lines.add("Current date is " + DateFormat.getDateInstance(DateFormat.FULL).format(Date()))
            lower == "time" -> lines.add("Current time is " + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date()))
            lower.startsWith("echo") -> lines.add(cmd.drop(4).trim())
            lower.startsWith("start ") -> {
                val name = cmd.drop(6).trim()
                val app = vm.apps.firstOrNull { it.label.equals(name, ignoreCase = true) }
                    ?: vm.apps.firstOrNull { it.label.startsWith(name, ignoreCase = true) }
                if (app != null) vm.launch(app) else lines.add("Bad command or file name")
            }
            else -> lines.add("Bad command or file name")
        }
        if (cmd.isNotEmpty()) lines.add("")
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .imePadding()
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        Column(Modifier.weight(1f).verticalScroll(scroll).padding(10.dp)) {
            lines.forEach { BasicText(it.ifEmpty { " " }, style = DOS_STYLE) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                BasicText("C:\\>", style = DOS_STYLE)
                BasicTextField(
                    value = input,
                    onValueChange = { input = it },
                    singleLine = true,
                    textStyle = DOS_STYLE,
                    cursorBrush = SolidColor(Color(0xFFC0C0C0)),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            execute(input)
                            input = ""
                            runCatching { focus.requestFocus() }
                        }
                    ),
                    modifier = Modifier.weight(1f).focusRequester(focus).semantics(mergeDescendants = true) { },
                    decorationBox = { field -> FieldLabel("MS-DOS command", field) },
                )
            }
        }
    }
}
