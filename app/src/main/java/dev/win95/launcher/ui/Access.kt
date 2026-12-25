package dev.win95.launcher.ui

import android.view.View
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.traversalIndex
import dev.win95.launcher.media.clockWords
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

// What screen readers (TalkBack) get to know. Nothing here changes how anything looks, or what a
// finger does without one: the gestures stay where they were, and these say the same in words.

// ---------------------------------------------------------------------------------------------
// Where a screen reader is
// ---------------------------------------------------------------------------------------------

/** What the screen is showing on top: the desktop, a panel, a window or a menu. */
object Layer {
    const val DESKTOP = "desktop"
    const val PROGRAMS_BAR = "programs bar"
    const val ACTIVE_DESKTOP = "active desktop"
    const val START = "start"
    const val CONTEXT = "context"
    const val CONTEXT_SUB = "context sub"

    fun window(id: Int) = "window $id"
    fun submenu(key: String) = "$START $key"

    fun top(context: Boolean, startOpen: Boolean, startSub: String?, window: Int?, activeDesktop: Boolean, programsBar: Boolean, contextSub: Boolean = false) = when {
        contextSub -> CONTEXT_SUB
        context -> CONTEXT
        startOpen -> if (startSub != null) submenu(startSub) else START
        window != null -> window(window)
        activeDesktop -> ACTIVE_DESKTOP
        programsBar -> PROGRAMS_BAR
        else -> DESKTOP
    }
}

/** Remembers, for each layer that something was opened from, the control that opened it. */
class LayerHistory<T : Any>(first: String) {
    private inner class Entry(val layer: String, var used: T?)
    private val entries = arrayListOf(Entry(first, null))

    /** Now on [layer], leaving the last one by way of [used]. Returns where to go on: null = its start. */
    fun enter(layer: String, used: T?): T? {
        val i = entries.indexOfFirst { it.layer == layer }
        if (i == entries.lastIndex) return used
        if (i >= 0) {
            while (entries.lastIndex > i) entries.removeAt(entries.lastIndex)
            return entries[i].used
        }
        entries.last().used = used
        entries.add(Entry(layer, null))
        return null
    }
}

/**
 * Moves a screen reader along when a menu, panel or window opens (to its beginning) or closes (back to
 * what opened it). It follows the input focus, which touch doesn't use here, so all of this is only
 * switched [on] while one is exploring the screen.
 */
class ScreenReader {
    var on by mutableStateOf(false)
        internal set

    /** The control pressed last. */
    internal var used: FocusRequester? = null
    private val starts = HashMap<String, FocusRequester>()
    private val history = LayerHistory<FocusRequester>(Layer.DESKTOP)
    internal var layer = Layer.DESKTOP
        private set

    internal fun register(layer: String, at: FocusRequester) {
        starts[layer] = at
    }

    internal fun unregister(layer: String, at: FocusRequester) {
        if (starts[layer] === at) starts.remove(layer)
    }

    internal suspend fun moveTo(next: String) {
        if (next == layer) return
        val back = history.enter(next, used)
        used = null
        layer = next
        if (!on) return
        // What just appeared can take a few frames to be there.
        repeat(12) { frame ->
            withFrameNanos { }
            if (frame < 2) return@repeat
            if (back != null && focus(back)) return
            if (frame > 4 && starts[next]?.let(::focus) == true) return
        }
    }

    /** A small menu inside a window closed: back to the word that opened it, if nothing else opened. */
    internal suspend fun backTo(at: FocusRequester?, from: String) {
        withFrameNanos { }
        withFrameNanos { }
        if (on && layer == from && at != null) focus(at)
    }

    /** False if that control isn't on the screen any more. */
    internal fun focus(at: FocusRequester): Boolean = try {
        at.requestFocus()
        true
    } catch (_: IllegalStateException) {
        false
    }
}

val LocalScreenReader = staticCompositionLocalOf { ScreenReader() }

@Composable
fun ProvideScreenReader(layer: String, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val reader = remember { ScreenReader() }
    DisposableEffect(ctx) {
        val manager = ctx.getSystemService(AccessibilityManager::class.java)
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { reader.on = it }
        reader.on = manager?.isTouchExplorationEnabled == true
        manager?.addTouchExplorationStateChangeListener(listener)
        onDispose { manager?.removeTouchExplorationStateChangeListener(listener) }
    }
    CompositionLocalProvider(LocalScreenReader provides reader, content = content)
    LaunchedEffect(layer) { reader.moveTo(layer) }
}

@Composable
private fun Modifier.readerFocusable(at: FocusRequester): Modifier =
    if (LocalScreenReader.current.on) focusRequester(at).focusable() else this

/**
 * One control's place for the focus. A control must have only one, or they contradict each other about
 * having it: so one that is also where a layer starts is told here, by [start].
 */
@Composable
private fun rememberFocusPlace(start: String?): FocusRequester {
    val reader = LocalScreenReader.current
    val at = remember { FocusRequester() }
    DisposableEffect(reader, start) {
        if (start != null && start != START_NOW) reader.register(start, at)
        onDispose { if (start != null) reader.unregister(start, at) }
    }
    if (start == START_NOW) LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        if (reader.on) reader.focus(at)
    }
    return at
}

/** For the first item of a menu inside a window: a screen reader goes there at once. See [ReturnFocus]. */
const val START_NOW = "now"

/** A title or message where a screen reader starts when [layer] opens. Controls have a start of their own. */
@Composable
fun Modifier.readerStart(layer: String?): Modifier =
    if (layer == null) this else readerFocusable(rememberFocusPlace(layer))

/** Sends a screen reader back to what was pressed before, once [open] is false again. */
@Composable
fun ReturnFocus(open: Boolean) {
    val reader = LocalScreenReader.current
    val from = remember { arrayOfNulls<Any>(2) }
    LaunchedEffect(open) {
        if (open) {
            from[0] = reader.used
            from[1] = reader.layer
        } else if (from[1] != null) {
            reader.backTo(from[0] as FocusRequester?, from[1] as String)
        }
    }
}

/** Tells a screen reader the outcome of something it can't see; silent without one. */
@Suppress("DEPRECATION") // its replacement, a live region, stays silent for text that has just appeared
fun View.say(text: String) = announceForAccessibility(text)

/** Says [text] when it appears or changes: errors and connection states that show up by themselves. */
@Composable
fun Announce(text: String?) {
    val view = LocalView.current
    val reader = LocalScreenReader.current
    LaunchedEffect(text) {
        if (text != null && reader.on) view.say(text)
    }
}

// ---------------------------------------------------------------------------------------------
// Semantics
// ---------------------------------------------------------------------------------------------

/** What a control says and does for a screen reader. Without [name] its own text is read. */
class ReaderItem(
    val name: String? = null,
    val state: String? = null,
    val selected: Boolean? = null,
    val role: Role? = Role.Button,
    val clickLabel: String? = null,
    val onClick: (() -> Unit)? = null,
    /** What pressing and holding does. */
    val menuLabel: String = "Show menu",
    val onMenu: (() -> Unit)? = null,
    /** Replaces dragging and swiping: listed under TalkBack's Actions. */
    val actions: List<Pair<String, () -> Unit>> = emptyList(),
    /** The [Layer] that starts here. */
    val start: String? = null,
)

fun SemanticsPropertyReceiver.describe(item: ReaderItem) {
    item.name?.let { contentDescription = it }
    item.state?.let { stateDescription = it }
    item.selected?.let { selected = it }
    item.role?.let { role = it }
    item.onClick?.let { f -> onClick(item.clickLabel) { f(); true } }
    item.onMenu?.let { f -> onLongClick(item.menuLabel) { f(); true } }
    if (item.actions.isNotEmpty()) {
        customActions = item.actions.map { (label, f) -> CustomAccessibilityAction(label) { f(); true } }
    }
}

/** For controls with gestures of their own (pointerInput), which a screen reader can't see. */
@Composable
fun Modifier.readerItem(item: ReaderItem): Modifier {
    val reader = LocalScreenReader.current
    val at = rememberFocusPlace(item.start)
    fun noting(f: () -> Unit) = { reader.used = at; f() }
    val noted = ReaderItem(
        item.name, item.state, item.selected, item.role, item.clickLabel, item.onClick?.let(::noting),
        item.menuLabel, item.onMenu?.let(::noting), item.actions.map { (label, f) -> label to noting(f) },
    )
    return readerFocusable(at).semantics(mergeDescendants = true) { describe(noted) }
}

/** A plain press without ripple, as everything here is drawn by hand. */
@Composable
fun Modifier.press(
    source: MutableInteractionSource? = null,
    enabled: Boolean = true,
    role: Role? = Role.Button,
    clickLabel: String? = null,
    /** The [Layer] that starts here. */
    start: String? = null,
    onClick: () -> Unit,
): Modifier {
    val reader = LocalScreenReader.current
    val at = rememberFocusPlace(start)
    return readerFocusable(at).clickable(
        interactionSource = source ?: remember { MutableInteractionSource() },
        indication = null,
        enabled = enabled,
        onClickLabel = clickLabel,
        role = role,
    ) {
        reader.used = at
        onClick()
    }
}

/** Read as [text], whatever is drawn inside. */
fun Modifier.readAs(text: String): Modifier = clearAndSetSemantics { contentDescription = text }

/** Decoration, or covered by something modal: skipped by screen readers. */
fun Modifier.unread(skip: Boolean = true): Modifier = if (skip) clearAndSetSemantics { } else this

/** Read as one piece, in [order] among its neighbours (lowest first); [pane] is said when it appears. */
fun Modifier.readerPane(pane: String?, order: Float = 0f): Modifier = semantics {
    isTraversalGroup = true
    traversalIndex = order
    if (pane != null) paneTitle = pane
}

/** A hand-drawn slider: [value] in 0..[max], moved in [steps] equal steps. */
fun SemanticsPropertyReceiver.slider(name: String, value: Float, max: Float, steps: Int, set: (Float) -> Unit) {
    contentDescription = name
    val n = steps.coerceAtLeast(1)
    // Whole steps only, so a moving one isn't read out all the time.
    val at = if (max > 0f) (value / max * n).roundToInt().coerceIn(0, n) * max / n else 0f
    progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..max.coerceAtLeast(0f), n - 1)
    setProgress { to -> set(to.coerceIn(0f, max.coerceAtLeast(0f))); true }
}

/** The playhead of a track. Without [set] it can be read but not moved. */
fun SemanticsPropertyReceiver.timeline(positionMs: Long, durationMs: Long, steps: Int, set: ((Long) -> Unit)?) {
    contentDescription = "Position in track"
    stateDescription = clockWords(positionMs) + " of " + clockWords(durationMs)
    progressBarRangeInfo = ProgressBarRangeInfo(positionMs.toFloat(), 0f..durationMs.toFloat(), steps - 1)
    if (set == null) disabled() else setProgress { to -> set(to.toLong()); true }
}

// ---------------------------------------------------------------------------------------------
// Words
// ---------------------------------------------------------------------------------------------

fun batteryWords(percent: Int, charging: Boolean): String? =
    if (percent < 0) null else "Battery $percent percent" + if (charging) ", charging" else ""

fun trayWords(time: String, percent: Int, charging: Boolean, connected: Boolean): String =
    listOfNotNull(time, batteryWords(percent, charging), if (connected) "PC connected" else null).joinToString(", ")

fun taskState(minimized: Boolean, active: Boolean) = when {
    minimized -> "Minimized"
    active -> "In front"
    else -> "Open"
}

fun dayWords(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): String =
    "${day.dayOfWeek.getDisplayName(TextStyle.FULL, locale)} ${day.dayOfMonth}" + if (day == today) ", today" else ""

/** A code letter by letter: "AB2D-EF" is read "A B 2 D, E F". */
fun spelled(code: String): String = code.split('-').joinToString(", ") { it.toList().joinToString(" ") }
