package dev.win95.launcher

import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * Copying and moving for Cut, Copy and Paste. Nothing is ever overwritten: a taken name gets a number.
 * A copy is made under a hidden name, which the briefcase skips, and gets its real name when complete.
 */
object FileMoves {
    /** Always the same name, so whatever an interrupted copy left behind is replaced by the next one. */
    const val STAGE = ".paste.briefcase-part"

    /** [name] in [dir], or "name (2)" and so on when something there has it, whatever its capitals. */
    fun freeName(dir: File, name: String, isFolder: Boolean = false): File {
        val taken = (dir.list() ?: throw IOException("${dir.name} can't be opened.")).mapTo(HashSet()) { it.lowercase() }
        val dot = if (isFolder) -1 else name.lastIndexOf('.')
        val stem = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var n = 1
        var free = name
        while (free.lowercase() in taken) free = "$stem (${++n})$ext"
        return File(dir, free)
    }

    /** Copies [f] into [dir] and returns the copy. */
    fun copy(f: File, dir: File): File {
        check(f, dir)
        return staged(dir, f.name, f.isDirectory) { stage -> copyTree(f, stage) }
    }

    /** Moves [f] into [dir] and returns where it is now. The original only goes once all of it has arrived. */
    fun move(f: File, dir: File, rename: (File, File) -> Boolean = File::renameTo): File {
        check(f, dir)
        if (f.parentFile?.canonicalFile == dir.canonicalFile) return f
        val to = freeName(dir, f.name, f.isDirectory)
        if (rename(f, to)) return to
        // Another storage, such as an SD card.
        val copy = copy(f, dir)
        val gone = if (f.isDirectory) f.deleteRecursively() else f.delete()
        if (!gone) throw IOException("${f.name} was copied, but the original couldn't be removed.")
        return copy
    }

    /** Saves what [from] gives as a file called [name] in [dir]. */
    fun save(from: InputStream, name: String, dir: File): File =
        staged(dir, safeName(name), false) { stage -> stage.outputStream().use { from.copyTo(it) } }

    /** Another app's idea of a file name, made harmless. */
    fun safeName(name: String): String =
        name.map { if (it in "/\\:*?\"<>|" || it < ' ') '_' else it }.joinToString("").trim().trimStart('.').take(120).ifEmpty { "File" }

    private fun check(f: File, dir: File) {
        if (!f.exists()) throw IOException("${f.name} isn't there any more.")
        if (!dir.isDirectory) throw IOException("The folder ${dir.name} isn't there any more.")
        if (f.isDirectory && dir.canonicalFile.startsWith(f.canonicalFile)) {
            throw IOException("Cannot put the folder ${f.name} inside itself.")
        }
    }

    private fun staged(dir: File, name: String, isFolder: Boolean, fill: (File) -> Unit): File {
        val stage = File(dir, STAGE)
        if (stage.exists() && !stage.deleteRecursively()) throw IOException("Cannot write to ${dir.name}: access is denied.")
        try {
            fill(stage)
            val to = freeName(dir, name, isFolder)
            if (!stage.renameTo(to)) throw IOException("Cannot create ${to.name}: access is denied.")
            return to
        } catch (e: Exception) {
            stage.deleteRecursively()
            throw e
        }
    }

    private fun copyTree(from: File, to: File) {
        if (from.isDirectory) {
            val inside = from.listFiles() ?: throw IOException("${from.name} can't be opened.")
            if (!to.mkdir()) throw IOException("Cannot create the folder ${from.name}.")
            inside.forEach { copyTree(it, File(to, it.name)) }
        } else {
            val size = from.length()
            val copied = from.inputStream().use { i -> to.outputStream().use { o -> i.copyTo(o) } }
            if (copied != size || to.length() != size) throw IOException("${from.name} changed while it was being copied. Try again.")
        }
        to.setLastModified(from.lastModified())
    }
}
