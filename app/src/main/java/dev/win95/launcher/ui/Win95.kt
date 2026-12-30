package dev.win95.launcher.ui

import androidx.compose.ui.semantics.text
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.MenuEntry
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MenuSeparator

/** The Windows 95 system colours. */
object W95 {
    val Face: Color get() = if (Skins.xp) XP.Face else if (Skins.mac) Color(0xFFECECEC) else Color(0xFFC0C0C0)
    val Light: Color get() = if (Skins.xp) Color(0xFFF6F4EA) else if (Skins.mac) Color(0xFFF8F8F8) else Color(0xFFDFDFDF)
    val Shadow: Color get() = if (Skins.xp) Color(0xFF8A8778) else if (Skins.mac) Color(0xFF8F8F8F) else Color(0xFF808080)
    /** The background of menus: XP made them white. */
    val Menu: Color get() = if (Skins.soft) Color(0xFFFFFFFF) else Color(0xFFC0C0C0)
    val White = Color(0xFFFFFFFF)
    val Black = Color(0xFF000000)
    val Navy = Color(0xFF000080)
    val NavyBright = Color(0xFF1084D0)

    /**
     * Swap this for a real bitmap-style font to get closer to the original, e.g. drop a TTF in
     * res/font/ and use FontFamily(Font(R.font.w95fa)).
     */
    val Font: FontFamily = FontFamily.SansSerif
}

/** The colours the PC editor can change. Provided once at the root. */
data class W95Theme(
    val titleStart: Color = W95.Navy,
    val titleEnd: Color = W95.NavyBright,
    val label: Color = W95.White,
    val highlight: Color = W95.Navy,
)

val LocalW95Theme = compositionLocalOf { W95Theme() }

// ---------------------------------------------------------------------------------------------
// Bevels
// ---------------------------------------------------------------------------------------------

/**
 * The classic 3D border. [raised] = buttons and windows, otherwise sunken = text fields and wells.
 * Each line is 1dp, so on a phone the 2-pixel Win95 border comes out as a chunky 2dp.
 */
fun DrawScope.drawBevel(raised: Boolean, thin: Boolean = false) {
    val t = 1.dp.toPx()
    val w = size.width
    val h = size.height
    if (Skins.soft) {
        // One soft line, rounded; a raised thing also catches the light along its top.
        val corner = androidx.compose.ui.geometry.CornerRadius((if (Skins.mac) 7.dp else 3.dp).toPx())
        drawRoundRect(
            if (Skins.mac) W95.Shadow else XP.Edge, Offset(t / 2, t / 2), Size(w - t, h - t), corner,
            style = androidx.compose.ui.graphics.drawscope.Stroke(t),
        )
        if (raised && !thin) drawRect(W95.White.copy(alpha = 0.8f), Offset(6 * t, t), Size(w - 12 * t, t))
        return
    }
    if (thin) {
        val tl = if (raised) W95.White else W95.Shadow
        val br = if (raised) W95.Shadow else W95.White
        drawRect(tl, Offset.Zero, Size(w - t, t))
        drawRect(tl, Offset.Zero, Size(t, h - t))
        drawRect(br, Offset(0f, h - t), Size(w, t))
        drawRect(br, Offset(w - t, 0f), Size(t, h))
        return
    }
    val outerTl = if (raised) W95.White else W95.Shadow
    val outerBr = if (raised) W95.Black else W95.White
    val innerTl = if (raised) W95.Light else W95.Black
    val innerBr = if (raised) W95.Shadow else W95.Light
    // outer ring
    drawRect(outerTl, Offset.Zero, Size(w - t, t))
    drawRect(outerTl, Offset.Zero, Size(t, h - t))
    drawRect(outerBr, Offset(0f, h - t), Size(w, t))
    drawRect(outerBr, Offset(w - t, 0f), Size(t, h))
    // inner ring
    drawRect(innerTl, Offset(t, t), Size(w - 3 * t, t))
    drawRect(innerTl, Offset(t, t), Size(t, h - 3 * t))
    drawRect(innerBr, Offset(t, h - 2 * t), Size(w - 2 * t, t))
    drawRect(innerBr, Offset(w - 2 * t, t), Size(t, h - 2 * t))
}

/** Fills with [fill] (if not null), draws a bevel, and insets content so it doesn't overlap the border. */
fun Modifier.bevel(raised: Boolean = true, thin: Boolean = false, fill: Color? = W95.Face): Modifier =
    this
        .drawBehind {
            if (fill != null) {
                drawRect(fill)
                // XP's buttons shade from light to face colour.
                if (Skins.soft && raised && fill == W95.Face) drawRect(Brush.verticalGradient(listOf(W95.White, W95.Face)))
            }
            drawBevel(raised, thin)
        }
        .padding(if (thin) 1.dp else 2.dp)

/** A dotted focus rectangle. */
fun Modifier.focusDots(color: Color = W95.Black): Modifier = drawBehind {
    val t = 1.dp.toPx()
    val inset = 3.dp.toPx()
    val dash = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(t, t))
    drawRect(
        color = color,
        topLeft = Offset(inset, inset),
        size = Size(size.width - 2 * inset, size.height - 2 * inset),
        style = androidx.compose.ui.graphics.drawscope.Stroke(width = t, pathEffect = dash),
    )
}

// ---------------------------------------------------------------------------------------------
// Text
// ---------------------------------------------------------------------------------------------

@Composable
fun W95Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = W95.Black,
    size: TextUnit = 14.sp,
    bold: Boolean = false,
    maxLines: Int = 1,
    italic: Boolean = false,
    align: TextAlign = TextAlign.Start,
    /** A dark drop shadow, for writing on a picture. */
    shadow: Boolean = false,
) {
    BasicText(
        text = text,
        modifier = modifier,
        style = TextStyle(
            color = color,
            fontSize = size,
            fontFamily = W95.Font,
            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (italic) androidx.compose.ui.text.font.FontStyle.Italic else null,
            textAlign = align,
            shadow = if (shadow) androidx.compose.ui.graphics.Shadow(W95.Black, Offset(2f, 2f), 4f) else null,
        ),
        maxLines = maxLines,
        overflow = TextOverflow.Ellipsis,
    )
}

// ---------------------------------------------------------------------------------------------
// Buttons & inputs
// ---------------------------------------------------------------------------------------------

@Composable
fun W95Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    isDefault: Boolean = false,
    minWidth: Dp = 84.dp,
    /** What a screen reader says, for buttons whose content isn't words. */
    name: String? = null,
    /** For a button that is one choice of several: whether it is the chosen one. */
    chosen: Boolean? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val down = pressed && enabled
    Box(
        modifier
            .defaultMinSize(minWidth = minWidth, minHeight = 34.dp)
            .then(if (isDefault) Modifier.border(1.dp, W95.Black) else Modifier)
            .padding(1.dp)
            .press(source, enabled, role = if (chosen != null) Role.RadioButton else Role.Button, onClick = onClick)
            .semantics {
                if (name != null) contentDescription = name
                if (chosen != null) selected = chosen
            }
            .bevel(raised = !down)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.offset(x = if (down) 1.dp else 0.dp, y = if (down) 1.dp else 0.dp).unread(name != null),
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

@Composable
fun W95TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    onDone: (() -> Unit)? = null,
    keyboard: KeyboardOptions = KeyboardOptions.Default,
    visual: VisualTransformation = VisualTransformation.None,
    /** What the field is for, said by screen readers along with what is in it. */
    label: String? = null,
) {
    Box(modifier.bevel(raised = false, fill = W95.White).padding(horizontal = 4.dp, vertical = 7.dp)) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(color = W95.Black, fontSize = 15.sp, fontFamily = W95.Font),
            cursorBrush = SolidColor(W95.Black),
            keyboardOptions = keyboard.copy(imeAction = ImeAction.Done),
            visualTransformation = visual,
            keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
            modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) { },
            decorationBox = { field -> FieldLabel(label, field) },
        )
    }
}

/** A text field's inside with an unseen label. (A description on the field itself would hide its text.) */
@Composable
fun FieldLabel(label: String?, field: @Composable () -> Unit) {
    Box(propagateMinConstraints = true) {
        field()
        if (label != null) Box(Modifier.matchParentSize().semantics { text = AnnotatedString(label) })
    }
}

@Composable
fun W95Radio(selected: Boolean, label: String, onSelect: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .selectable(selected, remember { MutableInteractionSource() }, indication = null, role = Role.RadioButton) { onSelect() }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val r = size.minDimension / 2f
            drawCircle(W95.White, radius = r)
            drawCircle(W95.Shadow, radius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx() * 1.5f))
            if (selected) drawCircle(W95.Black, radius = r * 0.42f)
        }
        Spacer(Modifier.width(8.dp))
        W95Text(label, size = 14.sp)
    }
}

/** The tick of a checkbox, and of a menu line that is switched on. */
@Composable
fun CheckMark(color: Color) {
    Canvas(Modifier.size(10.dp)) {
        val s = 2.dp.toPx()
        drawLine(color, Offset(0f, size.height * 0.5f), Offset(size.width * 0.4f, size.height), s)
        drawLine(color, Offset(size.width * 0.4f, size.height), Offset(size.width, 0f), s)
    }
}

@Composable
fun W95Checkbox(checked: Boolean, label: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .toggleable(checked, remember { MutableInteractionSource() }, indication = null, role = Role.Checkbox) {
                onChange(it)
            }
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(20.dp).bevel(raised = false, fill = W95.White), contentAlignment = Alignment.Center) {
            if (checked) {
                CheckMark(W95.Black)
            }
        }
        Spacer(Modifier.width(8.dp))
        W95Text(label, size = 14.sp, maxLines = 3, modifier = Modifier.weight(1f))
    }
}

// ---------------------------------------------------------------------------------------------
// Window frame
// ---------------------------------------------------------------------------------------------

@Composable
fun W95Window(
    title: String,
    icon: PixelArt,
    active: Boolean,
    onClose: () -> Unit,
    onMinimize: () -> Unit,
    onTitleDrag: (Offset) -> Unit,
    modifier: Modifier = Modifier,
    /** Brings a window that isn't [active] to the front, for screen readers. */
    onRaise: () -> Unit = {},
    /** Where a screen reader starts when the window opens: its title, unless the content has a better place. */
    startAt: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val currentDrag by rememberUpdatedState(onTitleDrag)
    val theme = LocalW95Theme.current
    val xp = Skins.xp
    val mac = Skins.mac
    val frame = if (mac) {
        Modifier.clip(RoundedCornerShape(8.dp)).background(W95.Face).border(1.dp, Color(0x55000000), RoundedCornerShape(8.dp)).padding(1.dp)
    } else if (xp) {
        Modifier.clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp, bottomStart = 3.dp, bottomEnd = 3.dp))
            .background(if (active) XP.Blue else Color(0xFF7A96DF)).padding(start = 3.dp, end = 3.dp, bottom = 3.dp)
    } else {
        Modifier.bevel(raised = true).padding(1.dp)
    }
    Column(modifier.readerPane(title, order = if (active) 0f else 1f).then(frame)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(32.dp)
                .background(
                    when {
                        mac -> Brush.verticalGradient(listOf(Color(0xFFF4F4F4), Color(0xFFD2D2D2), if (active) Color(0xFFBDBDBD) else Color(0xFFE4E4E4)))
                        xp && active -> Brush.verticalGradient(colorStops = XP.title)
                        xp -> Brush.verticalGradient(listOf(Color(0xFF9DB9EB), Color(0xFF7A96DF)))
                        active -> Brush.horizontalGradient(listOf(theme.titleStart, theme.titleEnd))
                        else -> Brush.horizontalGradient(listOf(W95.Shadow, Color(0xFFB5B5B5)))
                    }
                )
                .pointerInput(Unit) {
                    detectDragGestures { change, drag ->
                        change.consume()
                        currentDrag(drag)
                    }
                }
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // A Mac's buttons are on the left: close, then minimise.
            if (mac) {
                TrafficLight("Close", Color(0xFFFF5F57), active, onClose)
                TrafficLight("Minimize", Color(0xFFFEBC2E), active, onMinimize)
                Spacer(Modifier.width(6.dp))
            }
            PixelIcon(icon, 20.dp)
            Spacer(Modifier.width(6.dp))
            W95Text(
                title,
                color = if (!mac) W95.White else if (active) Color(0xFF2B2B2B) else Color(0xFF6D6D6D),
                bold = true,
                modifier = Modifier.weight(1f).readerStart(startAt).semantics {
                    heading()
                    if (!active) onClick("Bring to front") { onRaise(); true }
                },
            )
            if (!mac) {
            TitleButton("Minimize", onMinimize) {
                Box(Modifier.offset(y = 4.dp).size(width = 10.dp, height = 3.dp).background(if (Skins.xp) W95.White else W95.Black))
            }
            Spacer(Modifier.width(2.dp))
            TitleButton("Close", onClose, red = true) {
                Canvas(Modifier.size(10.dp)) {
                    val s = 2.dp.toPx()
                    val ink = if (Skins.xp) W95.White else W95.Black
                    drawLine(ink, Offset(0f, 0f), Offset(size.width, size.height), s)
                    drawLine(ink, Offset(size.width, 0f), Offset(0f, size.height), s)
                }
            }
            }
        }
        // Only the window in front is read past its title: the others are mostly covered by it.
        Column(Modifier.unread(!active).then(if (xp) Modifier.background(XP.Face) else Modifier).padding(8.dp), content = content)
    }
}

/** One of Aqua's glass buttons; the whole tap area is bigger than the bead. */
@Composable
private fun TrafficLight(name: String, color: Color, active: Boolean, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Box(
        Modifier.size(width = 26.dp, height = 30.dp).press(source, onClick = onClick).semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(16.dp)) {
            val bead = if (active) color else Color(0xFFCECECE)
            drawCircle(bead)
            drawCircle(Color(0x55000000), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
            drawOval(Color.White.copy(alpha = 0.65f), Offset(size.width * 0.22f, size.height * 0.08f), Size(size.width * 0.56f, size.height * 0.34f))
        }
    }
}

@Composable
private fun TitleButton(name: String, onClick: () -> Unit, red: Boolean = false, glyph: @Composable () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier
            .size(width = 30.dp, height = 26.dp)
            .press(source, onClick = onClick)
            .semantics { contentDescription = name }
            .then(
                if (Skins.xp) {
                    val colours = if (red) listOf(Color(0xFFF28B73), Color(0xFFD83621)) else listOf(Color(0xFF74B8F5), Color(0xFF2873C9))
                    Modifier.clip(RoundedCornerShape(4.dp))
                        .background(Brush.verticalGradient(if (pressed) colours.reversed() else colours))
                        .border(1.dp, Color(0xFFE9F5FF), RoundedCornerShape(4.dp))
                } else {
                    Modifier.bevel(raised = !pressed)
                }
            ),
        contentAlignment = Alignment.Center,
    ) { glyph() }
}

// ---------------------------------------------------------------------------------------------
// Menus
// ---------------------------------------------------------------------------------------------

@Composable
fun SubmenuArrow(color: Color) {
    Canvas(Modifier.size(width = 7.dp, height = 11.dp)) {
        val p = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, size.height / 2f)
            lineTo(0f, size.height)
            close()
        }
        drawPath(p, color)
    }
}

@Composable
fun MenuSeparatorLine() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp, vertical = 3.dp)) {
        Box(Modifier.fillMaxWidth().height(1.dp).background(W95.Shadow))
        Box(Modifier.fillMaxWidth().height(1.dp).background(W95.White))
    }
}

/** One selectable row in a menu: navy highlight while pressed (or [highlighted]). */
@Composable
fun MenuRow(
    label: String,
    modifier: Modifier = Modifier,
    icon: PixelArt? = null,
    iconSize: Dp = 20.dp,
    rowHeight: Dp = 38.dp,
    textSize: TextUnit = 15.sp,
    bold: Boolean = false,
    enabled: Boolean = true,
    hasArrow: Boolean = false,
    highlighted: Boolean = false,
    /** A tick in front, on or off; null for a line without. [tickRoom]: another line of this menu can have one. */
    checked: Boolean? = null,
    tickRoom: Boolean = false,
    /** What a screen reader says instead of [label], and the state it adds. */
    name: String? = null,
    state: String? = null,
    /** The [Layer] that starts here. */
    start: String? = null,
    /** The row's background, where it isn't the menu's. */
    fill: Color? = null,
    onClick: () -> Unit,
) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val hot = (pressed || highlighted) && enabled
    val highlightColor = LocalW95Theme.current.highlight
    val fg = when {
        !enabled -> W95.Shadow
        hot -> W95.White
        else -> W95.Black
    }
    Row(
        modifier
            .fillMaxWidth()
            .height(rowHeight)
            .background(if (hot) highlightColor else fill ?: W95.Menu)
            .press(source, enabled, start = start, onClick = onClick)
            .semantics {
                if (name != null) contentDescription = name
                if (state != null) stateDescription = state
                if (checked != null) toggleableState = ToggleableState(checked)
            }
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (tickRoom) {
            Box(Modifier.width(18.dp)) { if (checked == true) CheckMark(fg) }
        }
        if (icon != null) {
            PixelIcon(icon, iconSize)
            Spacer(Modifier.width(10.dp))
        }
        W95Text(label, color = fg, size = textSize, bold = bold, modifier = Modifier.weight(1f))
        if (hasArrow) {
            Spacer(Modifier.width(12.dp))
            SubmenuArrow(fg)
        }
    }
}

/** A standard drop-down / context menu. [onDismiss] is called before an item's action runs. */
@Composable
fun W95MenuList(
    entries: List<MenuEntry>,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    rowHeight: Dp = 40.dp,
    /** The [Layer] this menu is; null for a menu inside a window. */
    layer: String? = null,
    /** The line whose own menu is showing, and what a tap on such a line does; [subAt]: how far down it is. */
    open: MenuItem? = null,
    onSub: (MenuItem) -> Unit = {},
    subAt: (Float) -> Unit = {},
) {
    val first = entries.firstOrNull { it is MenuItem && it.enabled }
    val ticks = entries.any { it is MenuItem && it.checked != null }
    Column(modifier.readerPane("Menu", order = -1f).width(IntrinsicSize.Max).defaultMinSize(minWidth = 190.dp).bevel(raised = true, fill = W95.Menu)) {
        for (e in entries) {
            when (e) {
                is MenuItem -> MenuRow(
                    label = e.label,
                    icon = e.icon,
                    rowHeight = rowHeight,
                    bold = e.bold,
                    enabled = e.enabled,
                    start = if (e === first) layer ?: START_NOW else null,
                    checked = e.checked,
                    tickRoom = ticks,
                    hasArrow = e.sub != null,
                    highlighted = e === open,
                    state = if (e.sub == null) null else if (e === open) "Expanded" else "Submenu",
                    modifier = if (e === open) Modifier.onGloballyPositioned { subAt(it.positionInParent().y) } else Modifier,
                    onClick = {
                        if (e.sub != null) onSub(e) else {
                            onDismiss()
                            e.onClick()
                        }
                    },
                )
                MenuSeparator -> MenuSeparatorLine()
            }
        }
    }
}
