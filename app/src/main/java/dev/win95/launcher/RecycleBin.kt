package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The Recycle Bin for the phone's files: deleting (on the phone or from the PC) moves things into a
 * hidden folder at the top of the storage, from where they can be restored or deleted for good.
 * Moving is a rename, so it's instant and needs no extra space. Hidden folders (".name") don't show
 * in the Explorer or on the PC, so the bin's folder stays out of the way.
 *
 * One lock for all instances (callers create a fresh RecycleBin per call, so a
 * per-instance lock would exclude nobody): the index read-modify-write and the
 * file move are one critical section. The index entry is written *before* the
 * file moves, so a crash in between leaves an index row that load() filters out
 * (its file isn't in the bin yet) instead of an orphaned, unfindable file.
 */
class RecycleBin(private val root: File) {

    data class Item(
        val id: String,
        val name: String,
        /** Where it was, relative to the storage root. */
        val from: String,
        val deletedAt: Long,
        val isDir: Boolean,
        val size: Long,
    )

    companion object {
        const val DIR = ".Win95RecycleBin"
        private const val INDEX = "index.json"
        private val LOCK = Any()
    }

    private val dir get() = File(root, DIR)
    private val index get() = File(dir, INDEX)

    fun contains(f: File): Boolean {
        val bin = dir.canonicalPath
        val p = f.canonicalPath
        return p == bin || p.startsWith(bin + File.separator)
    }

    fun items(): List<Item> = synchronized(LOCK) { loadLocked().sortedByDescending { it.deletedAt } }

    /** What's in the bin (for its window and the full/empty desktop icon). */
    val isEmpty: Boolean get() = items().isEmpty()

    /** Moves [f] to the Recycle Bin. Throws if it can't (e.g. it's on a different card). */
    fun recycle(f: File, now: Long = System.currentTimeMillis()): Item {
        synchronized(LOCK) {
            if (!f.exists()) throw IOException("${f.name} no longer exists.")
            if (contains(f)) throw IOException("That is already in the Recycle Bin.")
            dir.mkdirs()
            var id = now.toString(36)
            var n = 0
            while (File(dir, id).exists()) id = now.toString(36) + "-" + (++n) + "-" + (Math.random() * 1000).toInt()
            val size = if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length()
            val item = Item(id, f.name, relative(f), now, f.isDirectory, size)
            // Index first: a crash here leaves a filtered-out row, never an orphan.
            saveLocked(loadLocked() + item)
            if (!f.renameTo(File(dir, id))) {
                saveLocked(loadLocked().filter { it.id != id })
                throw IOException("${f.name} can't be moved to the Recycle Bin.")
            }
            return item
        }
    }

    /** Puts [id] back where it was (as "name (2)" if that name is taken now). Returns the file. */
    fun restore(id: String): File {
        synchronized(LOCK) {
            val all = loadLocked()
            val item = all.firstOrNull { it.id == id } ?: throw IOException("That item is gone.")
            val stored = File(dir, id)
            if (!stored.exists()) {
                saveLocked(all - item)
                throw IOException("${item.name} is no longer in the Recycle Bin.")
            }
            val target = freeName(File(root, item.from))
            target.parentFile?.mkdirs()
            if (!stored.renameTo(target)) throw IOException("${item.name} can't be restored.")
            saveLocked(loadLocked().filter { it.id != id })
            return target
        }
    }

    /** Deletes [id] for good. */
    fun purge(id: String) {
        synchronized(LOCK) {
            val item = loadLocked().firstOrNull { it.id == id } ?: return
            File(dir, id).deleteRecursively()
            saveLocked(loadLocked().filter { it.id != id })
        }
    }

    fun empty() {
        synchronized(LOCK) {
            dir.listFiles()?.forEach { if (it.name != INDEX) it.deleteRecursively() }
            saveLocked(emptyList())
        }
    }

    private fun loadLocked(): List<Item> {
        if (!index.exists()) return emptyList()
        val items = try {
            val arr = JSONArray(index.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Item(o.getString("id"), o.getString("name"), o.getString("from"), o.getLong("at"), o.optBoolean("dir"), o.optLong("size"))
            }.filter { File(dir, it.id).exists() }
        } catch (e: Exception) {
            // Corrupt index: quarantine it instead of silently discarding it on the
            // next save (which would orphan every binned file permanently).
            try {
                Renames.replace(index, File(dir, "$INDEX.bad"))
            } catch (_: Exception) {
            }
            return emptyList()
        }
        return items
    }

    private fun saveLocked(items: List<Item>) {
        dir.mkdirs()
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("from", it.from).put("at", it.deletedAt)
                .put("dir", it.isDir).put("size", it.size))
        }
        val tmp = File(dir, "$INDEX.tmp")
        tmp.writeText(arr.toString())
        // Replaces in one go: no delete-index-first window.
        try {
            Renames.replace(tmp, index)
        } catch (e: IOException) {
            throw IOException("Could not update the Recycle Bin index.", e)
        }
    }

    private fun relative(f: File): String =
        f.canonicalPath.removePrefix(root.canonicalPath).trimStart(File.separatorChar)

    private fun freeName(f: File): File {
        if (!f.exists()) return f
        val dot = f.name.lastIndexOf('.').takeIf { it > 0 && !f.isDirectory } ?: f.name.length
        val stem = f.name.substring(0, dot)
        val ext = f.name.substring(dot)
        var n = 2
        while (true) {
            val c = File(f.parentFile, "$stem ($n)$ext")
            if (!c.exists()) return c
            n++
        }
    }
}
