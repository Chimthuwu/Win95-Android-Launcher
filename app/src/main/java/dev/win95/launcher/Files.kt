package dev.win95.launcher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * My Documents (the Explorer over the phone's shared storage, shown as C:\) and the Recycle Bin.
 * Split from LauncherViewModel: the UI reaches it as vm.files.
 */
class FilesController(private val vm: LauncherViewModel, private val ctx: Context) {

    // What these need from the rest of the launcher.
    private val viewModelScope get() = vm.viewModelScope
    private val windows get() = vm.windows
    private fun closeMenus() = vm.closeMenus()
    private fun openWindow(kind: WinKind) = vm.openWindow(kind)
    private fun message(caption: String, text: String, icon: MsgIcon = MsgIcon.Info) = vm.message(caption, text, icon)
    private fun start(intent: Intent, name: String): Boolean = vm.start(intent, name)

    // ------------------------------------------------------------------ Explorer (My Documents)

    /** The phone's shared storage, shown as C:\ */
    val storageRoot: File get() = Environment.getExternalStorageDirectory()

    /**
     * My Briefcase: "Documents/My Briefcase" in shared storage, so every file
     * manager on the phone sees the same folder the PC syncs with. The path is
     * BRIEFCASE_REL in bridge/FileTransfer.kt — keep them in step.
     */
    val briefcaseDir: File get() = File(storageRoot, dev.win95.launcher.bridge.FileTransfer.BRIEFCASE_REL)

    fun openBriefcase() {
        closeMenus()
        refreshFileAccess()
        if (fileAccess) briefcaseDir.mkdirs()
        openWindow(WinKind.Briefcase)
    }

    var fileAccess by mutableStateOf(false)
        private set
    var explorerDir by mutableStateOf<File?>(null)
        private set
    var explorerEntries by mutableStateOf<List<File>>(emptyList())
        private set

    /** Re-checked whenever we come back to the front, e.g. after granting access in Settings. */
    /** Safe from any thread (the PC file transfer asks from its own). */
    fun hasFileAccess(): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        Environment.isExternalStorageManager()
    } else {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun refreshFileAccess() {
        fileAccess = hasFileAccess()
        if (fileAccess) briefcaseDir.mkdirs()
        // Access may have been granted after the bridge started: the watcher
        // (started only when the folder was reachable) gets another chance here.
        vm.restartBriefcaseWatcher()
        refreshRecycleBin()
        if (fileAccess && windows.any { it.kind == WinKind.Explorer }) browse(explorerDir ?: storageRoot)
    }

    fun openExplorer() {
        closeMenus()
        refreshFileAccess()
        openWindow(WinKind.Explorer)
        if (fileAccess) browse(explorerDir ?: storageRoot)
    }

    fun requestFileAccess() {
        val pkg = Uri.parse("package:" + ctx.packageName)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            start(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg), "Explorer")
        } else {
            start(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg), "Explorer")
        }
    }

    /** The file Explorer was opened to show. */
    var explorerSelected by mutableStateOf<File?>(null)
        private set

    /** Opens Explorer on [dir]. */
    fun showFolder(dir: File, selected: File? = null) {
        openWindow(WinKind.Explorer)
        browse(dir, selected)
    }

    /** Opens Explorer where [f] is, with [f] selected. */
    fun showInExplorer(f: File) = showFolder(f.parentFile ?: storageRoot, f)

    fun browse(dir: File, selected: File? = explorerSelected?.takeIf { it.parentFile == dir }) {
        explorerDir = dir
        explorerSelected = selected
        viewModelScope.launch {
            val entries = withContext(Dispatchers.IO) {
                (dir.listFiles()?.toList() ?: emptyList())
                    .filter { !it.name.startsWith(".") }
                    .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            }
            if (explorerDir == dir) explorerEntries = entries // else another folder was opened meanwhile
        }
    }

    fun explorerUp() {
        val dir = explorerDir ?: return
        if (dir.absolutePath != storageRoot.absolutePath) dir.parentFile?.let { browse(it) }
    }

    /** "C:\Download\Music" style path for the address bar. */
    fun dosPath(dir: File?): String {
        val rel = dir?.absolutePath?.removePrefix(storageRoot.absolutePath)?.trim('/') ?: ""
        return "C:\\" + rel.replace('/', '\\')
    }

    /** The folder meant by "C:\Download", also typed with other slashes; null if it can't be one. */
    fun fromDosPath(path: String): File? {
        val parts = path.trim().replace('\\', '/').replace(Regex("^[cC]:"), "").split('/').map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.any { it == ".." || it == "." || ':' in it }) return null
        return parts.fold(storageRoot) { dir, name -> File(dir, name) }
    }

    private fun fileUri(f: File): Uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    private fun mimeOf(f: File): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: "*/*"

    fun openFile(f: File) {
        start(viewing(f), f.name)
    }

    /** Asks which app every time; [openFile] uses the one chosen as "Always". */
    private fun openWith(f: File) {
        start(Intent.createChooser(viewing(f), "Open With"), f.name)
    }

    private fun viewing(f: File) = Intent(Intent.ACTION_VIEW)
        .setDataAndType(fileUri(f), mimeOf(f))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    // ------------------------------------------------------------------ Cut, Copy and Paste

    /** What Cut or Copy was pressed on. */
    data class Clip(val file: File, val cut: Boolean)

    var clip by mutableStateOf<Clip?>(null)
        private set

    /** What is being copied right now, for the windows to say; one thing at a time. */
    var pasting by mutableStateOf<String?>(null)
        private set

    /** Goes up when files were added or moved, so My Briefcase looks again at once. */
    var changes by mutableStateOf(0)
        private set

    /** Android's file picker for My Briefcase; the activity sets it and it answers through [addPicked]. */
    var pickFiles: (() -> Unit)? = null
    private var pickedFor: File? = null

    fun select(f: File) { explorerSelected = f }

    fun cut(f: File) {
        closeMenus()
        if (briefcaseDir.startsWith(f)) return message(f.name, "Cannot move ${f.name}: My Briefcase has to stay where it is.", MsgIcon.Error)
        clip = Clip(f, cut = true)
    }

    fun copy(f: File) {
        closeMenus()
        clip = Clip(f, cut = false)
    }

    fun paste(dir: File) {
        val c = clip ?: return
        work(if (c.cut) "Moving ${c.file.name}..." else "Copying ${c.file.name}...") {
            val to = if (c.cut) FileMoves.move(c.file, dir) else FileMoves.copy(c.file, dir)
            withContext(Dispatchers.Main) {
                if (c.cut) {
                    if (clip == c) clip = null
                    vm.find.session.gone(c.file)
                }
                if (explorerDir == dir) explorerSelected = to
            }
        }
    }

    fun sendToBriefcase(f: File) = work("Copying ${f.name}...") {
        briefcaseDir.mkdirs()
        FileMoves.copy(f, briefcaseDir)
    }

    /** Add Files...: into [dir]. */
    fun addFiles(dir: File) {
        closeMenus()
        pickedFor = dir
        try {
            pickFiles?.invoke()
        } catch (e: Exception) {
            message("My Briefcase", "This phone has no app for choosing files.", MsgIcon.Error)
        }
    }

    fun addPicked(uris: List<Uri>) {
        if (uris.isEmpty()) return // cancelled
        val dir = pickedFor?.takeIf { it.isDirectory } ?: briefcaseDir
        work(if (uris.size == 1) "Adding 1 file..." else "Adding ${uris.size} files...") {
            dir.mkdirs()
            for (uri in uris) {
                val name = ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: "File"
                val input = ctx.contentResolver.openInputStream(uri) ?: throw IOException("$name can't be opened.")
                input.use { FileMoves.save(it, name, dir) }
            }
        }
    }

    private fun work(what: String, block: suspend () -> Unit) {
        closeMenus()
        if (pasting != null) return message("My Computer", "Still busy: $pasting\n\nTry again when that is done.", MsgIcon.Info)
        pasting = what
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    block()
                    null
                } catch (e: IOException) {
                    if ("ENOSPC" in e.message.orEmpty()) "There is not enough free space on this phone." else e.message ?: "Something went wrong."
                } catch (e: RuntimeException) { // another app's files: anything can come back
                    "That file can't be opened."
                }
            }
            pasting = null
            changes++
            explorerDir?.let { browse(it) }
            if (error != null) message("Error Copying File", error, MsgIcon.Error)
        }
    }

    fun shareFile(f: File) {
        val intent = Intent(Intent.ACTION_SEND)
            .setType(mimeOf(f))
            .putExtra(Intent.EXTRA_STREAM, fileUri(f))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        start(Intent.createChooser(intent, "Send To"), f.name)
    }

    /** Returns null when done, or what went wrong. */
    fun renameFile(f: File, newName: String): String? {
        val name = newName.trim()
        if (name.isEmpty()) return "You must type a file name."
        if (name.any { it in "/\\:*?\"<>|" }) return "A file name cannot contain any of these characters:\n/ \\ : * ? \" < > |"
        if (name == f.name) return null
        val result = Renames.rename(f, name)
        changes++
        explorerDir?.let { browse(it) }
        return when (result) {
            Renames.Result.Done -> {
                vm.find.session.renamed(f, File(f.parentFile, name))
                null
            }
            Renames.Result.Taken -> "Cannot rename ${f.name}: a file with the name you specified already exists."
            Renames.Result.Failed -> "Cannot rename ${f.name}: access is denied."
        }
    }

    /** Deletes for good (folders with everything in them). Returns null when done, or what went wrong. */
    /** Deletes [f] for good. Returns an error message, or null. */
    fun deleteFile(f: File): String? {
        val ok = if (f.isDirectory) f.deleteRecursively() else f.delete()
        changes++
        explorerDir?.let { browse(it) }
        if (ok) vm.find.session.gone(f)
        return if (ok) null else "Cannot delete ${f.name}: access is denied, or it is in use."
    }

    // ------------------------------------------------------------------ Recycle Bin

    val recycleBin: RecycleBin get() = RecycleBin(storageRoot)

    /** What's in the bin (for its window and the full/empty desktop icon). */
    var binItems by mutableStateOf<List<RecycleBin.Item>>(emptyList())
        private set

    fun refreshRecycleBin() {
        if (!hasFileAccess()) {
            binItems = emptyList()
            return
        }
        viewModelScope.launch { binItems = withContext(Dispatchers.IO) { recycleBin.items() } }
    }

    /** Moves [f] to the Recycle Bin. Returns an error message, or null. */
    fun recycleFile(f: File): String? {
        val error = try {
            recycleBin.recycle(f)
            null
        } catch (e: IOException) {
            e.message ?: "${f.name} can't be moved to the Recycle Bin."
        }
        changes++
        explorerDir?.let { browse(it) }
        refreshRecycleBin()
        if (error == null) vm.find.session.gone(f)
        return error
    }

    fun openRecycleBin() {
        closeMenus()
        refreshRecycleBin()
        openWindow(WinKind.RecycleBin)
    }

    fun restoreFromBin(item: RecycleBin.Item) = binAction {
        recycleBin.restore(item.id)
    }

    fun purgeFromBin(item: RecycleBin.Item) = binAction { recycleBin.purge(item.id) }

    fun emptyRecycleBin() {
        vm.sounds.play(dev.win95.launcher.sound.SoundEvent.Recycle)
        binAction { recycleBin.empty() }
    }

    private fun binAction(block: () -> Unit) {
        closeMenus()
        viewModelScope.launch {
            val error = withContext(Dispatchers.IO) {
                try {
                    block()
                    null
                } catch (e: IOException) {
                    e.message ?: "Something went wrong."
                }
            }
            refreshRecycleBin()
            explorerDir?.let { browse(it) }
            if (error != null) message("Recycle Bin", error, MsgIcon.Error)
        }
    }

    fun binItemMenu(item: RecycleBin.Item): List<MenuEntry> = listOf(
        MenuItem("Restore", bold = true) { restoreFromBin(item) },
        MenuSeparator,
        MenuItem("Delete") { purgeFromBin(item) },
        MenuSeparator,
        MenuItem("Properties") {
            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(item.deletedAt))
            val from = dosPath(File(storageRoot, item.from).parentFile)
            message(item.name, "Original location:  $from\nDeleted:  $date\nSize:  ${item.size.asBytes()}", MsgIcon.Info)
        },
    )

    /** [containing]: also offers to show the folder it is in, for lists from everywhere. */
    fun fileMenu(
        f: File,
        open: (File) -> Unit = { if (it.isDirectory) browse(it) else openFile(it) },
        containing: Boolean = false,
    ): List<MenuEntry> = listOfNotNull(
        MenuItem("Open", bold = true) { closeMenus(); open(f) },
        if (containing) MenuItem("Open Containing Folder") { closeMenus(); showInExplorer(f) } else null,
        if (f.isDirectory) MenuItem("Find...") { vm.find.open(f) } else null,
        if (f.isDirectory) null else MenuItem("Open With...") { closeMenus(); openWith(f) },
        if (f.isDirectory) null else MenuItem("Send To...") { closeMenus(); shareFile(f) },
        if (f.startsWith(briefcaseDir) || briefcaseDir.startsWith(f)) null else MenuItem("Send To My Briefcase") { sendToBriefcase(f) },
        MenuSeparator,
        MenuItem("Cut") { cut(f) },
        MenuItem("Copy") { copy(f) },
        if (f.isDirectory && clip != null) MenuItem("Paste") { paste(f) } else null,
        MenuSeparator,
        MenuItem("Delete") { closeMenus(); openWindow(WinKind.Delete(f.absolutePath)) },
        MenuItem("Rename") { closeMenus(); openWindow(WinKind.Rename(f.absolutePath)) },
        MenuSeparator,
        MenuItem("Properties") {
            val kind = if (f.isDirectory) "File Folder" else (f.extension.uppercase().ifEmpty { "No" } + " File")
            val size = if (f.isDirectory) "" else "Size:  ${f.length().asBytes()}\n"
            val date = java.text.DateFormat.getDateTimeInstance().format(java.util.Date(f.lastModified()))
            message(f.name, "Type:  $kind\nLocation:  ${dosPath(f.parentFile)}\n${size}Modified:  $date", MsgIcon.Info)
        },
    )
}
