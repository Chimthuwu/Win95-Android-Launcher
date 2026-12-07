package dev.win95.launcher.ui

import androidx.activity.compose.BackHandler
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
import dev.win95.launcher.ScreenMode
import java.text.DateFormat
import java.util.Date

@Composable
fun LauncherApp(vm: LauncherViewModel) {
    BackHandler { vm.onBack() }
    val t = vm.theme
    val uiTheme = remember(t) {
        W95Theme(Color(t.titleStart), Color(t.titleEnd), Color(t.label), Color(t.highlight))
    }
    CompositionLocalProvider(LocalW95Theme provides uiTheme) {
        when (vm.screen) {
            ScreenMode.Desktop -> DesktopScreen(vm)
            ScreenMode.SafeToTurnOff -> SafeToTurnOffScreen(vm)
            ScreenMode.Booting -> BootScreen()
            ScreenMode.Dos -> DosScreen(vm)
        }
    }
}

@Composable
private fun DesktopScreen(vm: LauncherViewModel) {
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    Column(Modifier.fillMaxSize().background(vm.wallpaper).imePadding()) {
        // "screen": everything above the taskbar. Menus and windows are layered inside it.
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Row(Modifier.fillMaxSize()) {
                if (vm.programsBar == ProgramsBar.Left) ProgramsBarStrip(vm, statusTop)
                Desktop(vm, Modifier.weight(1f).fillMaxHeight())
                if (vm.programsBar == ProgramsBar.Right) ProgramsBarStrip(vm, statusTop)
            }
            WindowsLayer(vm, statusTop)
            if (vm.startOpen) StartMenuLayer(vm, statusTop)
            ContextMenuLayer(vm)
        }
        Taskbar(vm)
    }
}

@Composable
private fun SafeToTurnOffScreen(vm: LauncherViewModel) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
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
                    modifier = Modifier.weight(1f).focusRequester(focus),
                )
            }
        }
    }
}
