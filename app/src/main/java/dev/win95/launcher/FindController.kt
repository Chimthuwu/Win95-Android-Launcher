package dev.win95.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Start > Find > Files or Folders: what is filled in there, and its search (FindSession). */
class FindController(private val vm: LauncherViewModel) {
    enum class Dates { All, Between, Months, Days }
    enum class Sizes(val label: String) { Any("Any size"), AtLeast("At least"), AtMost("At most") }

    private val engine get() = FileFind(vm.files.storageRoot)
    val session = FindSession(vm.viewModelScope) { q, run, cancelled -> engine.search(q, run, cancelled) }

    var tab by mutableStateOf(0)
    var named by mutableStateOf("")
    /** "C:\Download"; typed, chosen or browsed to. */
    var lookIn by mutableStateOf("C:\\")
    var subfolders by mutableStateOf(true)
    var dates by mutableStateOf(Dates.All)
    var from by mutableStateOf("")
    var to by mutableStateOf("")
    var months by mutableStateOf("1")
    var days by mutableStateOf("1")
    var type by mutableStateOf(FileType.All)
    var extension by mutableStateOf("")
    var sizes by mutableStateOf(Sizes.Any)
    var kb by mutableStateOf("")
    var text by mutableStateOf("")
    private var title by mutableStateOf("Find: All Files")
    private var checking: Job? = null

    init {
        reset()
    }

    fun titleOfWindow() = title

    private fun reset() {
        named = ""
        subfolders = true
        dates = Dates.All
        val today = LocalDate.now()
        from = today.minusMonths(1).toString()
        to = today.toString()
        months = "1"
        days = "1"
        type = FileType.All
        extension = ""
        sizes = Sizes.Any
        kb = ""
        text = ""
        tab = 0
        title = "Find: All Files"
    }

    /** Opens the window; from a folder's menu with that folder filled in. */
    fun open(folder: File? = null) {
        vm.closeMenus()
        vm.files.refreshFileAccess()
        if (folder != null) {
            checking?.cancel()
            session.clear()
            lookIn = vm.files.dosPath(folder)
            tab = 0
        }
        vm.openWindow(WinKind.FindFiles)
    }

    /** The window is gone: so is its search. */
    fun close() {
        checking?.cancel()
        session.clear()
        reset()
        lookIn = "C:\\"
    }

    fun newSearch() {
        checking?.cancel()
        session.clear()
        reset()
    }

    fun findNow() {
        val dir = vm.files.fromDosPath(lookIn)
        val a = FindDates.parse(from)
        val b = FindDates.parse(to)
        val n = (if (dates == Dates.Months) months else days).trim().toIntOrNull()
        val size = kb.trim().toLongOrNull()?.takeIf { it in 0..1_000_000_000L }?.times(1024)
        when {
            dir == null -> return wrong(0, "'$lookIn' is not a folder on this phone.")
            dates == Dates.Between && (a == null || b == null) -> return wrong(1, "Type both dates as year-month-day, for example ${LocalDate.now()}.")
            (dates == Dates.Months || dates == Dates.Days) && (n == null || n !in 1..9999) -> return wrong(1, "Type a number from 1 to 9999.")
            sizes != Sizes.Any && size == null -> return wrong(2, "Type the size as a number of kilobytes (KB).")
        }
        val today = LocalDate.now()
        val between = if (dates == Dates.Between) FindDates.between(a!!, b!!) else null
        val q = FindQuery(
            root = dir!!, named = named, subfolders = subfolders,
            from = when (dates) {
                Dates.All -> null
                Dates.Between -> between!!.first
                Dates.Months -> FindDates.previousMonths(n!!, today)
                Dates.Days -> FindDates.previousDays(n!!, today)
            },
            until = between?.second,
            type = type, extension = extension,
            minSize = size.takeIf { sizes == Sizes.AtLeast }, maxSize = size.takeIf { sizes == Sizes.AtMost },
            text = text,
        )
        checking?.cancel()
        session.clear()
        checking = vm.viewModelScope.launch {
            // Asks the storage, so not on the screen's thread.
            val ok = withContext(Dispatchers.IO) { engine.allows(dir) }
            if (!ok) return@launch wrong(0, "'$lookIn' can't be searched. It isn't there, or belongs to another program.")
            title = if (named.isBlank()) "Find: All Files" else "Find: Files named ${named.trim()}"
            session.start(q)
        }
    }

    private fun wrong(tab: Int, text: String) {
        this.tab = tab
        vm.message("Find", text, MsgIcon.Warning)
    }

    /** Places worth a line in the "Look in" list. Reads the storage. */
    fun places(): List<Pair<String, File>> {
        val root = vm.files.storageRoot
        return listOf("(C:)" to root, "My Briefcase" to vm.files.briefcaseDir) +
            listOf("Documents", "Download", "DCIM", "Pictures", "Music", "Movies").map { it to File(root, it) }.filter { it.second.isDirectory }
    }

    // ------------------------------------------------------------------ Results

    /** Does [then] if the file is still there; else says so and takes it off the list. */
    private fun ifThere(hit: FindHit, then: (File) -> Unit) {
        vm.viewModelScope.launch {
            val f = File(hit.path)
            val now = withContext(Dispatchers.IO) { FindHit.of(f) }
            if (now == null) {
                session.gone(f)
                vm.message("Find", "'${hit.name}' is no longer there. It was moved, renamed or deleted.", MsgIcon.Warning)
            } else {
                if (now != hit) session.update(now)
                then(f)
            }
        }
    }

    fun openHit(hit: FindHit) = ifThere(hit, ::openFound)
    fun openFolderOf(hit: FindHit) = ifThere(hit) { vm.files.showInExplorer(it) }
    fun menu(hit: FindHit, show: (List<MenuEntry>) -> Unit) = ifThere(hit) { f ->
        show(vm.files.fileMenu(f, open = ::openFound, containing = true))
    }

    private fun openFound(f: File) {
        if (f.isDirectory) vm.files.showFolder(f) else vm.files.openFile(f)
    }
}
