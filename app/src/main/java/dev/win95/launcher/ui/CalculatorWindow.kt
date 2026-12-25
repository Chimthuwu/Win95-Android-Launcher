package dev.win95.launcher.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.utf16CodePoint
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.AngleUnit
import dev.win95.launcher.CalcKey
import dev.win95.launcher.CalcKey.*
import dev.win95.launcher.Calculator
import dev.win95.launcher.CalculatorController
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MenuSeparator
import dev.win95.launcher.MsgIcon
import dev.win95.launcher.WinKind

private const val HELP =
    "Standard works from left to right: 2 + 3 * 4 = 20.\nScientific does * and / first: 2 + 3 * 4 = 14.\n\n" +
        "Press = again to repeat the last step.\n200 + 5 % takes 5% of 200.\n\n" +
        "Inv turns the next function round: sin becomes asin, x^2 becomes a root. Hyp makes it hyperbolic.\n\n" +
        "+ - * / and roots keep 40 digits and show 16; sin, log and the like are good for 15."

private val RED = Color(0xFFFF0000)
private val BLUE = Color(0xFF0000FF)
private val PURPLE = Color(0xFF800080)

/** The colours of the original: numbers blue, operators and memory red, functions purple. */
private val CalcKey.color: Color
    get() = when (this) {
        MC, MR, MS, MPlus, Add, Sub, Mul, Div, Mod, Equals, Back, CE, C -> RED
        Sqrt, Percent, Reciprocal, Whole, Pi -> W95.Navy
        else -> if (digit >= 0 || this == Point || this == Sign) BLUE else PURPLE
    }

private val STANDARD = listOf(
    listOf(MC, D7, D8, D9, Div, Sqrt), listOf(MR, D4, D5, D6, Mul, Percent),
    listOf(MS, D1, D2, D3, Sub, Reciprocal), listOf(MPlus, D0, Sign, Point, Add, Equals),
)
/** Scientific side by side, as it was; null is an empty place. */
private val WIDE = listOf(
    listOf(FE, Open, Close, MC, D7, D8, D9, Div, Mod), listOf(Dms, Exp, Ln, MR, D4, D5, D6, Mul, Whole),
    listOf(Sin, Pow, Log, MS, D1, D2, D3, Sub, Pi), listOf(Cos, Cube, Factorial, MPlus, D0, Sign, Point, Add, Equals),
    listOf(Tan, Square, Reciprocal, null, null, null, null, null, null),
)
/** The same buttons for an upright phone. */
private val TALL = listOf(
    listOf(FE, Dms, Sin, Cos, Tan), listOf(Open, Exp, Pow, Cube, Square), listOf(Close, Ln, Log, Factorial, Reciprocal),
    listOf(MC, D7, D8, D9, Div, Mod), listOf(MR, D4, D5, D6, Mul, Whole),
    listOf(MS, D1, D2, D3, Sub, Pi), listOf(MPlus, D0, Sign, Point, Add, Equals),
)

@Composable
fun CalculatorContent(vm: LauncherViewModel) {
    val calc = vm.calculator
    val m = calc.machine
    val view = LocalView.current
    val reader = LocalScreenReader.current
    fun say(text: String) { if (reader.on) view.say(text) }
    fun press(k: CalcKey) {
        val before = m.display
        calc.press(k)
        // Digits say their own names; what comes out of a step has to be told.
        val typing = k.digit >= 0 || k == Point || k == Exp || k == Inv || k == Hyp
        if (!typing && (k == Equals || k == Back || m.display != before)) say(Calculator.spoken(m.display))
    }

    // Keys of a real keyboard come here while this is the window in front.
    val keys = remember { FocusRequester() }
    val front = vm.windows.firstOrNull { it.id == vm.focusedId }?.kind == WinKind.Calculator && vm.contextMenu == null && !vm.startOpen
    LaunchedEffect(front, reader.on) { if (front && !reader.on) runCatching { keys.requestFocus() } }

    Column(
        Modifier
            .onPreviewKeyEvent { e -> front && typed(e, m.scientific, ::press, copy = { calc.copy() }, paste = calc::paste) }
            .then(if (reader.on) Modifier else Modifier.focusRequester(keys).focusable())
    ) {
        MenuStrip(
            vm,
            "Edit" to listOf(
                MenuItem("Copy", enabled = m.copied != null) { if (calc.copy()) say("Copied") },
                MenuItem("Paste", enabled = m.error == null) { calc.paste() },
            ),
            "View" to listOf(
                MenuItem("Standard", checked = !m.scientific) { calc.choose(scientific = false) },
                MenuItem("Scientific", checked = m.scientific) { calc.choose(scientific = true) },
            ),
            "Help" to listOf(MenuItem("Help Topics") { vm.message("Calculator", HELP, MsgIcon.Question) }, MenuSeparator, MenuItem("About Windows...") { vm.about() }),
        )
        Display(calc)
        Spacer(Modifier.height(6.dp))
        BoxWithConstraints {
            val wide = m.scientific && maxWidth > 540.dp
            val rows = if (!m.scientific) STANDARD else if (wide) WIDE else TALL
            val lines = rows.size + 1 + if (m.scientific && !wide) 1 else 0
            // As tall as is comfortable, lower where the screen is, and scrolling below that.
            val high = ((maxHeight - 4.dp * lines) / lines).coerceIn(27.dp, 40.dp)
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (m.scientific && !wide) Units(vm, high)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (wide) Row(Modifier.weight(5f)) { Units(vm, high) }
                    Lamp(if (m.hasMemory) "M" else "", if (m.hasMemory) "Number in memory" else null, high)
                    if (m.scientific) Lamp(if (m.parentheses > 0) "(=${m.parentheses}" else "", if (m.parentheses > 0) "${m.parentheses} open parentheses" else null, high)
                    for (k in listOf(Back, CE, C)) Button(k, calc, high) { press(k) }
                }
                for (row in rows) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (k in row) if (k == null) Spacer(Modifier.weight(1f)) else Button(k, calc, high) { press(k) }
                }
            }
        }
    }
}

private fun typed(e: KeyEvent, scientific: Boolean, press: (CalcKey) -> Unit, copy: () -> Unit, paste: () -> Unit): Boolean {
    val key = when (e.key) {
        Key.Enter, Key.NumPadEnter -> Equals
        Key.Escape -> C
        Key.Backspace -> Back
        Key.Delete -> CE
        Key.F9 -> Sign
        else -> null
    }
    if (e.isCtrlPressed) {
        val does: (() -> Unit) = when (e.key) {
            Key.C, Key.Insert -> copy
            Key.V -> paste
            Key.M -> { -> press(MS) }
            Key.P -> { -> press(MPlus) }
            Key.R -> { -> press(MR) }
            Key.L -> { -> press(MC) }
            else -> return false
        }
        if (e.type == KeyEventType.KeyDown) does()
        return true
    }
    val k = key ?: e.utf16CodePoint.takeIf { it in 33..126 }?.let { Calculator.keyFor(it.toChar(), scientific) } ?: return false
    if (e.type == KeyEventType.KeyDown) press(k)
    return true
}

@Composable
private fun Display(calc: CalculatorController) {
    val m = calc.machine
    val text = m.display
    Box(
        Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = "Display"
                stateDescription = Calculator.spoken(text)
            }
            .bevel(raised = false, fill = W95.White)
            .height(36.dp)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        W95Text(
            text, size = if (m.error != null) 15.sp else if (text.length > 20) 17.sp else 20.sp,
            align = if (m.error != null) TextAlign.Start else TextAlign.End, modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun Units(vm: LauncherViewModel, high: Dp) {
    val calc = vm.calculator
    val m = calc.machine
    Row(Modifier.fillMaxWidth().height(high), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        for (a in AngleUnit.entries) {
            W95Radio(m.angle == a, a.label, { calc.choose(a) }, Modifier.weight(1.1f).semantics { contentDescription = a.spoken })
        }
        for ((k, on) in listOf(Inv to m.inverse, Hyp to m.hyperbolic)) {
            W95Checkbox(on, k.label, { calc.press(k) }, Modifier.weight(1f).semantics { contentDescription = k.spoken })
        }
    }
}

/** The small sunken boxes that light up. */
@Composable
private fun RowScope.Lamp(text: String, spoken: String?, high: Dp) {
    Box(
        Modifier.weight(0.7f).height(high).then(if (spoken == null) Modifier.unread() else Modifier.readAs(spoken)).bevel(raised = false, thin = true),
        contentAlignment = Alignment.Center,
    ) { W95Text(text, size = 13.sp) }
}

@Composable
private fun RowScope.Button(k: CalcKey, calc: CalculatorController, high: Dp, onClick: () -> Unit) {
    val m = calc.machine
    val source = remember { MutableInteractionSource() }
    val down by source.collectIsPressedAsState()
    val turned = m.inverse && k.inverse != null
    val hyp = m.hyperbolic && (k == Sin || k == Cos || k == Tan)
    val label = (if (turned) k.inverse!! else k.label) + if (hyp) "h" else ""
    Box(
        Modifier
            .weight(1f)
            .height(high)
            .press(source, onClick = onClick)
            .semantics {
                contentDescription = (if (hyp) "Hyperbolic " else "") + if (turned) k.inverseSpoken!! else k.spoken
                if (k == FE) toggleableState = ToggleableState(m.exponents)
            }
            .bevel(raised = !(down || k == FE && m.exponents)),
        contentAlignment = Alignment.Center,
    ) {
        W95Text(label, color = k.color, size = if (label.length > 4) 11.sp else if (label.length > 1) 13.sp else 16.sp, modifier = Modifier.offset(x = if (down) 1.dp else 0.dp, y = if (down) 1.dp else 0.dp).unread())
    }
}
