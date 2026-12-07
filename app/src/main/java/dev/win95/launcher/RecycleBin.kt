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
    }

    private val dir get() = File(root, DIR)
    private val index get() = File(dir, INDEX)

    /** True if [f] is the bin itself or inside it. */
    fun contains(f: File): Boolean {
        val bin = dir.canonicalPath
        val p = f.canonicalPath
        return p == bin || p.startsWith(bin + File.separator)
    }

    @Synchronized
    fun items(): List<Item> = load().sortedByDescending { it.deletedAt }

    val isEmpty: Boolean get() = items().isEmpty()

    /** Moves [f] into the bin. Throws if it can't (e.g. it's on a different card). */
    @Synchronized
    fun recycle(f: File, now: Long = System.currentTimeMillis()): Item {
        if (!f.exists()) throw IOException("${f.name} no longer exists.")
        if (contains(f)) throw IOException("That is already in the Recycle Bin.")
        dir.mkdirs()
        var id = now.toString(36)
        var n = 0
        while (File(dir, id).exists()) id = now.toString(36) + "-" + (++n)
        val size = if (f.isDirectory) f.walkBottomUp().filter { it.isFile }.sumOf { it.length() } else f.length()
        val item = Item(id, f.name, relative(f), now, f.isDirectory, size)
        if (!f.renameTo(File(dir, id))) throw IOException("${f.name} can't be moved to the Recycle Bin.")
        save(load() + item)
        return item
    }

    /** Puts [id] back where it was (as "name (2)" if that name is taken now). Returns the file. */
    @Synchronized
    fun restore(id: String): File {
        val all = load()
        val item = all.firstOrNull { it.id == id } ?: throw IOException("That item is gone.")
        val stored = File(dir, id)
        if (!stored.exists()) {
            save(all - item)
            throw IOException("${item.name} is no longer in the Recycle Bin.")
        }
        val target = freeName(File(root, item.from))
        target.parentFile?.mkdirs()
        if (!stored.renameTo(target)) throw IOException("${item.name} can't be restored.")
        save(all - item)
        return target
    }

    /** Deletes [id] for good. */
    @Synchronized
    fun purge(id: String) {
        val all = load()
        val item = all.firstOrNull { it.id == id } ?: return
        File(dir, id).deleteRecursively()
        save(all - item)
    }

    /** Empties the bin. */
    @Synchronized
    fun empty() {
        dir.listFiles()?.forEach { if (it.name != INDEX) it.deleteRecursively() }
        save(emptyList())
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

    private fun load(): List<Item> {
        if (!index.exists()) return emptyList()
        return try {
            val arr = JSONArray(index.readText())
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Item(o.getString("id"), o.getString("name"), o.getString("from"), o.getLong("at"), o.optBoolean("dir"), o.optLong("size"))
            }.filter { File(dir, it.id).exists() }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(items: List<Item>) {
        dir.mkdirs()
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.id).put("name", it.name).put("from", it.from).put("at", it.deletedAt)
                .put("dir", it.isDir).put("size", it.size))
        }
        val tmp = File(dir, "$INDEX.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(index)) {
            index.delete()
            tmp.renameTo(index)
        }
    }
}
