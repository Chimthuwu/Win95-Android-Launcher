package dev.win95.launcher

/**
 * Decides when Notepad's text goes to storage: when typing pauses for a moment, at least every few
 * seconds while it doesn't, and at once on [flush] (the launcher leaves the screen or closes). Only
 * the newest text is ever written, and nothing when it hasn't changed. Main thread only.
 *
 * [later] runs something after so many milliseconds and returns how to call it off.
 */
class NoteSaver(
    private val later: (Long, () -> Unit) -> (() -> Unit),
    private val write: (String) -> Unit,
) {
    companion object {
        const val PAUSE_MS = 500L
        /** Typing without a pause is saved this often: Android can kill the launcher without a word. */
        const val AT_MOST_MS = 3000L
    }

    private var saved: String? = null
    private var pending: String? = null
    private var cancelPause: (() -> Unit)? = null
    private var cancelAtMost: (() -> Unit)? = null

    /** What storage holds already. */
    fun loaded(text: String) {
        saved = text
    }

    fun edit(text: String) {
        pending = text
        cancelPause?.invoke()
        cancelPause = later(PAUSE_MS, ::flush)
        if (cancelAtMost == null) cancelAtMost = later(AT_MOST_MS, ::flush)
    }

    fun flush() {
        cancelPause?.invoke()
        cancelAtMost?.invoke()
        cancelPause = null
        cancelAtMost = null
        val text = pending ?: return
        pending = null
        if (text == saved) return
        write(text)
        saved = text
    }
}
