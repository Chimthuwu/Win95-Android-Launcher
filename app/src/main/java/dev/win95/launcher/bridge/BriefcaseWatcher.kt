package dev.win95.launcher.bridge

import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import java.io.File

/**
 * Watches My Briefcase (recursively, one FileObserver per folder) so a change made
 * on the phone itself — in Explorer, My Briefcase, or any file manager — both
 * invalidates the affected hash-cache entries (see FileTransfer.invalidateHash)
 * and nudges the connected PC to reconcile straight away instead of waiting for
 * its next poll. Changes made while no PC is connected need no watcher at all:
 * the PC's next three-way scan finds them against its saved base state, and its
 * periodic full rehash (fs.scan verify) covers metadata-preserving edits.
 *
 * Sync's own writes to the folder also fire events; that is harmless — the PC
 * re-scans, finds both sides equal to its new base, and does nothing.
 */
class BriefcaseWatcher(
    /** The briefcase folder, or null without file access. */
    private val root: () -> File?,
    /** Briefcase-relative paths that changed ("" = the whole folder), debounced. */
    private val onChanged: (Set<String>) -> Unit,
) {
    private val observers = mutableListOf<FileObserver>()
    private val pending = linkedSetOf<String>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var running = false
    private var rootDir: File? = null

    private companion object {
        const val Q_OVERFLOW = 0x4000
    }

    private val CRUNCH = Runnable {
        val changed = synchronized(pending) {
            val copy = pending.toSet()
            pending.clear()
            copy
        }
        if (changed.isNotEmpty()) onChanged(changed)
    }

    fun start() {
        synchronized(observers) {
            if (running) return
            val dir = root() ?: return
            dir.mkdirs()
            if (!dir.isDirectory) return
            running = true
            rootDir = dir
            val t = HandlerThread("win95-briefcase").apply { start() }
            thread = t
            handler = Handler(t.looper)
            watch(dir, mutableSetOf())
        }
    }

    fun stop() {
        synchronized(observers) {
            if (!running) return
            running = false
            handler?.removeCallbacks(CRUNCH)
            synchronized(pending) { pending.clear() }
            observers.forEach { it.stopWatching() }
            observers.clear()
            thread?.quitSafely()
            thread = null
            handler = null
            rootDir = null
        }
    }

    /** Briefcase-relative path of [child] inside watched [dir], for cache invalidation. */
    private fun relOf(dir: File, child: String?): String {
        val base = rootDir?.absolutePath?.trimEnd('/') ?: ""
        val relDir = dir.absolutePath.removePrefix(base).trim('/').replace(File.separatorChar, '/')
        val parts = listOf(relDir, child.orEmpty()).filter { it.isNotEmpty() }
        return parts.joinToString("/")
    }

    private fun watch(dir: File, visited: MutableSet<String>) {
        // Never follow links or revisit a directory: a link cycle would recurse
        // forever, and an outside tree would exhaust inotify watches.
        if (!visited.add(dir.canonicalPath)) return
        // FileObserver.Q_OVERFLOW (0x4000) is not exposed in the compile stub we target.
        val mask = FileObserver.MODIFY or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or
            FileObserver.DELETE_SELF or FileObserver.MOVE_SELF or Q_OVERFLOW
        val observer = object : FileObserver(dir.absolutePath, mask) {
            override fun onEvent(event: Int, path: String?) {
                val h = handler ?: return
                if (event and Q_OVERFLOW != 0) {
                    // Events were dropped: invalidate everything rather than guessing.
                    synchronized(pending) { pending.add("") }
                    h.removeCallbacks(CRUNCH)
                    h.postDelayed(CRUNCH, 300)
                    return
                }
                if (path == null && event and (FileObserver.DELETE_SELF or FileObserver.MOVE_SELF) != 0 &&
                    dir.canonicalPath == rootDir?.canonicalPath
                ) {
                    // The briefcase root itself moved/was deleted: re-install watches
                    // (the folder may be recreated at the same path).
                    h.post {
                        synchronized(observers) {
                            if (!running) return@post
                            observers.forEach { it.stopWatching() }
                            observers.clear()
                            rootDir?.let { watch(it, mutableSetOf()) }
                        }
                    }
                    synchronized(pending) { pending.add("") }
                    h.removeCallbacks(CRUNCH)
                    h.postDelayed(CRUNCH, 300)
                    return
                }
                if (path != null && (path.startsWith(".") || path.endsWith(FileTransfer.PART_SUFFIX) ||
                        path.endsWith(FileTransfer.BACKUP_SUFFIX))
                ) return
                // A new (or moved-in) folder needs its own watcher for what happens inside it.
                if (path != null && event and (FileObserver.CREATE or FileObserver.MOVED_TO) != 0) {
                    val child = File(dir, path)
                    if (child.isDirectory && !java.nio.file.Files.isSymbolicLink(child.toPath())) {
                        synchronized(observers) { if (running) watch(child, visited) }
                    }
                }
                synchronized(pending) { pending.add(relOf(dir, path)) }
                // Coalesce a burst (a file copy fires many events) into one nudge.
                h.removeCallbacks(CRUNCH)
                h.postDelayed(CRUNCH, 300)
            }
        }
        observer.startWatching()
        observers.add(observer)
        dir.listFiles()?.filter {
            it.isDirectory && !it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath())
        }?.forEach { watch(it, visited) }
    }
}
