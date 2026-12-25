package dev.win95.launcher

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.time.LocalDate

/**
 * Display Properties > Desktop layout: backing the layout up to a file and restoring it. The file is
 * picked in Android's own file picker, so no storage permission is needed.
 */
class LayoutController(private val vm: LauncherViewModel, private val ctx: Context) {
    /** Android's file pickers; the activity sets them. They answer through [exportTo] and [importFrom]. */
    var pickExport: ((String) -> Unit)? = null
    var pickImport: (() -> Unit)? = null

    /** A file that has been read and checked, waiting for a Yes. */
    var pending by mutableStateOf<LayoutBackup?>(null)
        private set

    private fun box(text: String, icon: MsgIcon = MsgIcon.Info) = vm.message("Desktop Layout", text, icon)

    private fun pick(open: (() -> Unit)?) {
        vm.closeMenus()
        try {
            open?.invoke()
        } catch (e: Exception) {
            box("This phone has no app for choosing files.", MsgIcon.Error)
        }
    }

    fun backUp() = pick(pickExport?.let { f -> { f("Win95 desktop layout ${LocalDate.now()}.json") } })
    fun restore() = pick(pickImport)

    fun exportTo(uri: Uri?) {
        if (uri == null) return // cancelled
        val text = try {
            LayoutBackup.write(vm.layoutNow())
        } catch (e: LayoutBackup.Unusable) {
            return box("The layout was not backed up.\n\n${e.message}", MsgIcon.Error)
        }
        vm.viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    val out = ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    out.use { it.write(text.toByteArray()) }
                    null
                } catch (e: Exception) {
                    Diag.w("layout backup failed", e)
                    "The file couldn't be written, so there is no usable backup. Try another place."
                }
            }
            if (error != null) box(error, MsgIcon.Error)
            else box("The desktop layout is backed up.\n\nThe file holds icon places, folders, names and pictures. It holds no pairing code and none of your files.")
        }
    }

    fun importFrom(uri: Uri?) {
        if (uri == null) return
        vm.viewModelScope.launch {
            val installed = vm.apps.mapTo(HashSet()) { it.id }
            val result = withContext(Dispatchers.IO) {
                try {
                    Result.success(LayoutBackup.read(load(uri)).matchWorkProfile(installed))
                } catch (e: LayoutBackup.Unusable) {
                    Result.failure(e)
                } catch (e: Exception) {
                    Diag.w("layout file couldn't be read", e)
                    Result.failure(LayoutBackup.Unusable("it couldn't be opened."))
                }
            }
            result.onSuccess {
                pending = it
                vm.openWindow(WinKind.LayoutRestore)
            }.onFailure { box("This file can't be restored: ${it.message}\n\nYour desktop has not been changed.", MsgIcon.Error) }
        }
    }

    private fun load(uri: Uri): String {
        val out = ByteArrayOutputStream()
        (ctx.contentResolver.openInputStream(uri) ?: throw IOException()).use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > LayoutBackup.MAX_BYTES) throw LayoutBackup.Unusable("it is too big.")
            }
        }
        return out.toString("UTF-8")
    }

    /** What the restore box asks. */
    fun question(b: LayoutBackup): String {
        val programs = b.ids.filter { it.startsWith("app:") }
        val missing = missing(b)
        return "Replace the desktop with the layout of ${b.created}?\n\n" +
            "It has ${b.desktop.size} icon(s) and ${b.folders.size} folder(s). It replaces icon places, folders, names, " +
            "pictures, icon size, Auto Arrange and Quick Launch. Colours, programs and files stay as they are." +
            (if (missing > 0) "\n\n$missing of its ${programs.size} program(s) can't be found on this phone. Their icons are kept, and work once the program is there." else "") +
            "\n\nYou can go back with Undo Restore in Display Properties."
    }

    private fun missing(b: LayoutBackup): Int = vm.standIns(b).size

    fun confirm() {
        val b = pending ?: return
        pending = null
        apply(b, "The layout has been restored.")
    }

    fun undo() {
        val before = vm.layoutBeforeRestore() ?: return
        apply(before, "The desktop is back as it was before.")
    }

    private fun apply(b: LayoutBackup, done: String) {
        if (vm.applyLayout(b)) {
            val hidden = vm.desktop.count { it.col < 0 }
            box(done + if (hidden > 0) "\n\n$hidden icon(s) don't fit on this screen. They are kept, and show when there is room: remove icons, or choose a smaller icon size." else "")
        } else {
            box("The layout could not be saved. Your desktop has not been changed.", MsgIcon.Error)
        }
    }
}
