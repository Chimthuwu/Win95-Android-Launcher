package dev.win95.launcher

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Renaming within one folder, also when only capitals change. */
object Renames {
    enum class Result { Done, Taken, Failed }

    /**
     * The name a file has for a moment when a filesystem won't change only its capitals. The
     * briefcase already looks for "<name>[STEP_SUFFIX]" without a "<name>" and puts it back, so an
     * interrupted rename there repairs itself. (FileTransfer.BACKUP_SUFFIX; keep them the same.)
     */
    const val STEP_SUFFIX = ".briefcase-backup"

    /**
     * Gives [f] the name [name]. Phone storage usually ignores capitals, so "Notes.txt" seems to
     * exist while renaming notes.txt; the folder's own listing tells whether it's a different file.
     */
    fun rename(f: File, name: String, move: (File, File) -> Boolean = File::renameTo): Result {
        val to = File(f.parentFile, name)
        if (!name.equals(f.name, ignoreCase = true)) {
            return if (present(to)) Result.Taken else if (move(f, to)) Result.Done else Result.Failed
        }
        if (name == f.name) return Result.Done
        fun listed(n: String) = f.parentFile?.list()?.contains(n)
        when (listed(name)) {
            null -> return Result.Failed // can't tell, so don't risk another file
            true -> return if (listed(f.name) == false) Result.Done else Result.Taken
            false -> Unit
        }
        // Some filesystems say yes and change nothing: only the listing counts.
        if (move(f, to) && listed(name) == true) return Result.Done
        if (!present(f)) return Result.Failed

        val step = File(f.parentFile, f.name + STEP_SUFFIX)
        if (present(step) || !move(f, step)) return Result.Failed
        if (!present(to) && move(step, to)) return Result.Done
        // Back to the old name, unless something else has taken it: then the step name keeps it safe.
        if (!present(f)) move(step, f)
        return Result.Failed
    }

    /** Puts [from] in place of [to] in one go. Throws an IOException if it can't. */
    fun replace(from: File, to: File) {
        try {
            Files.move(from.toPath(), to.toPath(), REPLACE_EXISTING, ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), REPLACE_EXISTING)
        }
    }

    private fun present(f: File) = f.exists() || Files.isSymbolicLink(f.toPath())
}
