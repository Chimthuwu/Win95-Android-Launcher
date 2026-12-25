package dev.win95.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * The search of the Find window and what it has found. One at a time: a new one takes the place of the
 * last, whose results can't get in any more. Used from [scope]'s thread; [search] runs on [io].
 */
class FindSession(
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val search: (FindQuery, FindRun, () -> Boolean) -> Unit,
) {
    enum class State { Idle, Searching, Done, Stopped, Failed }

    var state by mutableStateOf(State.Idle)
        private set
    /** The results in [order]; as they came in, until a column is chosen. */
    var shown by mutableStateOf<List<FindHit>>(emptyList())
        private set
    var order by mutableStateOf<FindOrder?>(null)
        private set
    /** The folder it is looking in. */
    var where by mutableStateOf("")
        private set
    /** What there is to say about a search that has ended, besides how much it found. */
    var notes by mutableStateOf<List<String>>(emptyList())
        private set

    private var all: List<FindHit> = emptyList()
    private val known = HashSet<String>()
    private var run = FindRun()
    private var number = 0
    private var job: Job? = null

    fun start(q: FindQuery) {
        clear()
        state = State.Searching
        where = q.root.path
        val mine = run
        job = scope.launch {
            val work = async(io) { runCatching { search(q, mine) { !isActive } } }
            while (!work.isCompleted) {
                withTimeoutOrNull(250) { work.join() }
                take(mine)
                show()
            }
            val error = work.await().exceptionOrNull()
            notes = notesOf(mine, error)
            state = if (error == null) State.Done else State.Failed
        }
    }

    fun stop() {
        if (state != State.Searching) return
        job?.cancel()
        take(run)
        notes = emptyList()
        state = State.Stopped
        scope.launch { show() }
    }

    /** Forgets everything; what is still searching stops. */
    fun clear() {
        job?.cancel()
        number++
        run = FindRun()
        known.clear()
        all = emptyList()
        shown = emptyList()
        notes = emptyList()
        where = ""
        state = State.Idle
    }

    /** By [column]; once more turns it round. */
    fun sortBy(column: FindColumn) {
        order = FindOrder(column, descending = order.let { it?.column == column && !it.descending })
        scope.launch { show() }
    }

    /** [f] isn't there any more, nor what was in it. */
    fun gone(f: File) = change { h -> h.takeUnless { it.path == f.path || it.path.startsWith(f.path + File.separator) } }

    fun renamed(from: File, to: File) = change { h ->
        when {
            h.path == from.path -> h.copy(path = to.path, name = to.name)
            h.path.startsWith(from.path + File.separator) -> h.copy(path = to.path + h.path.drop(from.path.length))
            else -> h
        }
    }

    /** It has another size or date than when it was found. */
    fun update(now: FindHit) = change { if (it.path == now.path) now else it }

    private fun change(f: (FindHit) -> FindHit?) {
        if (all.isEmpty()) return
        all = all.mapNotNull(f).distinctBy { it.path }
        shown = shown.mapNotNull(f).distinctBy { it.path }
        all.forEach { known += it.path }
        if (order != null) scope.launch { show() }
    }

    private fun take(from: FindRun) {
        val new = from.take().filter { known.add(it.path) }
        if (new.isNotEmpty()) all = all + new
        where = from.where
    }

    /** Sorts away from the screen's thread, again if something changed meanwhile. */
    private suspend fun show() {
        val n = number
        while (n == number) {
            val hits = all
            val by = order
            val sorted = if (by == null) hits else withContext(io) { hits.sortedWith(by.comparator) }
            if (n == number && hits === all && by == order) {
                shown = sorted
                return
            }
        }
    }

    private fun notesOf(r: FindRun, error: Throwable?): List<String> = listOfNotNull(
        error?.let { it.message ?: "Something went wrong." },
        when (r.limit) {
            FindRun.Limit.Results -> "There may be more: it stops at ${all.size}. Narrow the search to see the rest."
            FindRun.Limit.Files -> "There are too many files to look at all of them. Choose a smaller folder."
            FindRun.Limit.Text -> "There is too much text to read all of it. Choose a smaller folder or a name."
            null -> null
        },
        if (r.closed > 0) "${r.closed} item(s) could not be opened." else null,
        if (r.partly > 0) "Of ${r.partly} large file(s), only the beginning was read." else null,
    )

    /** How it stands, in words. */
    val summary: String
        get() = when (state) {
            State.Idle -> ""
            State.Searching -> "${shown.size} item(s) found so far"
            State.Failed -> "The search failed."
            State.Stopped -> "Stopped. ${shown.size} item(s) found"
            State.Done -> if (shown.isEmpty()) "Nothing was found." else "${shown.size} item(s) found"
        }
}
