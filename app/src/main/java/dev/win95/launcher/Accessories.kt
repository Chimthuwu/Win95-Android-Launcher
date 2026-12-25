package dev.win95.launcher

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Text to and from Android's clipboard, only when the user asks for it. */
interface Clipboard {
    fun copy(label: String, text: String): Boolean
    /** null if there is no text. */
    fun paste(): String?
}

class AndroidClipboard(private val ctx: Context) : Clipboard {
    private val manager get() = ctx.getSystemService(ClipboardManager::class.java)

    override fun copy(label: String, text: String): Boolean = try {
        manager.setPrimaryClip(ClipData.newPlainText(label, text))
        true
    } catch (e: RuntimeException) { // refused by the phone's policy, or its clipboard service is in trouble
        Diag.w("copying to the clipboard failed", e)
        false
    }

    override fun paste(): String? = try {
        manager.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
    } catch (e: RuntimeException) {
        Diag.w("reading the clipboard failed", e)
        null
    }
}

private const val KEY_SCIENTIFIC = "calc_scientific"

/** Start > Programs > Accessories > Calculator. The sum stays while the window is open, minimized or not. */
class CalculatorController(private val prefs: SharedPreferences, private val clipboard: Clipboard, private val tell: (String, MsgIcon) -> Unit) {
    private var version by mutableIntStateOf(0)
    /** Mutable: whatever draws something of it must ask for it here, to be drawn again when it changes. */
    var machine = Calculator()
        get() {
            version
            return field
        }
        private set

    init {
        close()
    }

    fun press(key: CalcKey) = change { press(key) }
    fun choose(angle: AngleUnit) = change { this.angle = angle }

    fun choose(scientific: Boolean) {
        change { choose(scientific) }
        prefs.edit().putBoolean(KEY_SCIENTIFIC, scientific).apply()
    }

    private fun change(what: Calculator.() -> Unit) {
        machine.what()
        version++
    }

    fun copy(): Boolean {
        val ok = machine.copied?.let { clipboard.copy("Calculator", it) } ?: return false
        if (!ok) tell("Android didn't let the number be copied.", MsgIcon.Error)
        return ok
    }

    fun paste() {
        var ok = false
        change { ok = paste(clipboard.paste()) }
        if (!ok && machine.error == null) tell("There is no number on the clipboard that Calculator can use.", MsgIcon.Warning)
    }

    /** The window is gone: the next one starts at 0, in the same mode. */
    fun close() {
        machine = Calculator().apply { choose(prefs.getBoolean(KEY_SCIENTIFIC, false)) }
        version++
    }
}

/** Start > Programs > Accessories > Character Map. */
class CharMapController(private val clipboard: Clipboard) {
    /** Place in the list of fonts (ui/Fonts.kt). */
    var font by mutableIntStateOf(0)
    var group by mutableStateOf(Characters.GROUPS[0])
        private set
    var selected by mutableIntStateOf('A'.code)
        private set
    /** Bumped when the grid has to go to [selected]. */
    var jump by mutableIntStateOf(0)
        private set
    var toCopy by mutableStateOf("")
        private set
    var goTo by mutableStateOf("")
    /** The line at the bottom: what the last thing did. */
    var status by mutableStateOf("")
        private set

    fun show(g: CharGroup) {
        group = g
        if (selected !in g.codes) selected = g.codes.firstOrNull() ?: selected
        status = ""
        jump++
    }

    /** The next group, or the one before; round at the ends. */
    fun step(by: Int) {
        val at = Characters.GROUPS.indexOfFirst { it.first >= group.first }.let { if (it < 0) Characters.GROUPS.lastIndex else it }
        show(Characters.GROUPS[Math.floorMod(at + by, Characters.GROUPS.size)])
    }

    fun select(code: Int) {
        if (Characters.shows(code)) selected = code
        status = ""
    }

    fun findTyped() {
        val code = Characters.find(goTo)
        if (code == null) {
            status = "'${goTo.trim().take(20)}' is not a character that can be shown."
            return
        }
        group = Characters.groupOf(code)
        selected = code
        status = ""
        jump++
    }

    /** The Select button: adds [selected] to what will be copied. */
    fun add() = edit(toCopy + Characters.text(selected))

    fun edit(text: String) {
        toCopy = Characters.bounded(text)
        status = if (toCopy.length < text.length) "No more than ${Characters.MOST_COPIED} characters fit." else ""
    }

    fun copy() {
        if (toCopy.isEmpty()) return
        val n = Characters.count(toCopy)
        status = if (clipboard.copy("Character Map", toCopy)) "$n character(s) copied." else "Android didn't let them be copied."
    }

    fun close() {
        show(Characters.GROUPS[0])
        selected = 'A'.code
        toCopy = ""
        goTo = ""
        font = 0
        status = ""
    }
}
