package dev.win95.launcher.bridge

import android.os.FileObserver
import android.os.Handler
import android.os.HandlerThread
import java.io.File

/**
 * Watches My Briefcase (recursively, one FileObserver per folder) so a change made
 * on the phone itself — in Explorer, My Briefcase, or any file manager — nudges the
 * connected PC to reconcile straight away instead of waiting for its next poll.
 * Changes made while no PC is connected need no watcher at all: the PC's next
 * three-way scan finds them against its saved base state.
 *
 * Sync's own writes to the folder also fire events; that is harmless — the PC
 * re-scans, finds both sides equal to its new base, and does nothing.
 */
class BriefcaseWatcher(
    /** The briefcase folder, or null without file access. */
    private val root: () -> File?,
    private val onChanged: () -> Unit,
) {
    private val observers = mutableListOf<FileObserver>()
    private var thread: HandlerThread? = null
    private var handler: Handler? = null
    private var running = false

    private val CRUNCH = Runnable { onChanged() }

    fun start() {
        synchronized(observers) {
            if (running) return
            val dir = root() ?: return
            dir.mkdirs()
            if (!dir.isDirectory) return
            running = true
            val t = HandlerThread("win95-briefcase").apply { start() }
            thread = t
            handler = Handler(t.looper)
            watch(dir)
        }
    }

    fun stop() {
        synchronized(observers) {
            if (!running) return
            running = false
            handler?.removeCallbacks(CRUNCH)
            observers.forEach { it.stopWatching() }
            observers.clear()
            thread?.quitSafely()
            thread = null
            handler = null
        }
    }

    private fun watch(dir: File) {
        val mask = FileObserver.MODIFY or FileObserver.CREATE or FileObserver.DELETE or
            FileObserver.MOVED_FROM or FileObserver.MOVED_TO or FileObserver.CLOSE_WRITE or
            FileObserver.DELETE_SELF or FileObserver.MOVE_SELF
        val observer = object : FileObserver(dir.absolutePath, mask) {
            override fun onEvent(event: Int, path: String?) {
                if (path != null && (path.startsWith(".") || path.endsWith(FileTransfer.PART_SUFFIX))) return
                // A new (or moved-in) folder needs its own watcher for what happens inside it.
                if (path != null && event and (FileObserver.CREATE or FileObserver.MOVED_TO) != 0) {
                    val child = File(dir, path)
                    if (child.isDirectory) {
                        synchronized(observers) { if (running) watch(child) }
                    }
                }
                // Coalesce a burst (a file copy fires many events) into one nudge.
                val h = handler ?: return
                h.removeCallbacks(CRUNCH)
                h.postDelayed(CRUNCH, 300)
            }
        }
        observer.startWatching()
        observers.add(observer)
        dir.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.forEach { watch(it) }
    }
}
