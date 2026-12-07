package dev.win95.launcher.bridge

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * File transfer between the PC and the phone's shared storage, over the bridge's already
 * authenticated WebSocket. Every path is relative to the storage root and must stay inside it.
 *
 * PC -> phone messages ("req" is echoed back so the PC can match replies):
 *   fs.list   {path}                         -> fs.list  {path, entries:[{name,dir,size,mtime}]}
 *   fs.read   {path, offset}                 -> fs.data  {offset, size, data(base64), eof}
 *   fs.write  {path, offset, data, last}     -> fs.ok    {offset, path}   (path: final name on last)
 *   fs.mkdir  {path}                         -> fs.ok
 *   fs.delete {path}                         -> fs.ok
 * Failures answer fs.error {message}.
 *
 * Uploads go to "<name>.part" and are renamed when the last chunk lands, to "<name> (2).ext" etc.
 * if the name is taken, so a broken transfer never leaves a half file under the real name.
 */
class FileTransfer(
    /** The storage root, or null when the user hasn't given the launcher file access. */
    private val root: () -> File?,
    /** Called (on this class's thread) after files change, so the phone's Explorer can refresh. */
    private val onChanged: () -> Unit,
) {
    companion object {
        /** Raw bytes per chunk; base64 makes it ~350 KB, well under the socket's message cap. */
        const val CHUNK = 256 * 1024
        private const val NO_ACCESS =
            "The launcher can't see the phone's files yet. On the phone, open My Documents and press Allow."
    }

    private val io: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "win95-files").apply { isDaemon = true }
    }

    fun stop() {
        io.shutdownNow()
    }

    /** True if [type] is a file message (handled here, off the socket thread). */
    fun handle(c: MiniWebSocketServer.Connection, type: String, msg: JSONObject): Boolean {
        if (!type.startsWith("fs.")) return false
        try {
            io.execute { run(c, type, msg) }
        } catch (e: RejectedExecutionException) {
            // bridge stopped
        }
        return true
    }

    private fun run(c: MiniWebSocketServer.Connection, type: String, msg: JSONObject) {
        val req = msg.opt("req")
        val reply = try {
            val base = root() ?: throw IOException(NO_ACCESS)
            val rel = msg.optString("path")
            when (type) {
                "fs.list" -> list(base, rel)
                "fs.read" -> read(base, rel, msg.optLong("offset"))
                "fs.write" -> write(base, rel, msg.optLong("offset"), msg.optString("data"), msg.optBoolean("last"))
                "fs.mkdir" -> mkdir(base, rel)
                "fs.delete" -> delete(base, rel)
                else -> throw IOException("Unknown request.")
            }
        } catch (e: Exception) {
            JSONObject().put("type", "fs.error").put("message", e.message ?: e.javaClass.simpleName)
        }
        reply.put("req", req)
        try {
            c.send(reply.toString())
        } catch (e: IOException) {
            c.close()
        }
    }

    /** [rel] resolved under [base]; refuses anything that would step outside it. */
    internal fun resolve(base: File, rel: String): File {
        val root = base.canonicalFile
        val clean = rel.replace('\\', '/').trim('/')
        val f = if (clean.isEmpty()) root else File(root, clean).canonicalFile
        if (f != root && !f.path.startsWith(root.path + File.separator)) throw IOException("That path is outside the phone's storage.")
        return f
    }

    private fun relOf(base: File, f: File): String =
        f.canonicalPath.removePrefix(base.canonicalPath).trim(File.separatorChar).replace(File.separatorChar, '/')

    private fun list(base: File, rel: String): JSONObject {
        val dir = resolve(base, rel)
        if (!dir.isDirectory) throw IOException("That folder no longer exists.")
        val arr = JSONArray()
        (dir.listFiles() ?: emptyArray())
            .filter { !it.name.startsWith(".") }
            .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            .forEach {
                arr.put(
                    JSONObject()
                        .put("name", it.name)
                        .put("dir", it.isDirectory)
                        .put("size", if (it.isDirectory) 0 else it.length())
                        .put("mtime", it.lastModified())
                )
            }
        return JSONObject().put("type", "fs.list").put("path", relOf(base, dir)).put("entries", arr)
    }

    private fun read(base: File, rel: String, offset: Long): JSONObject {
        val f = resolve(base, rel)
        if (!f.isFile) throw IOException("That file no longer exists.")
        val size = f.length()
        val buf: ByteArray
        RandomAccessFile(f, "r").use { raf ->
            raf.seek(offset.coerceIn(0, size))
            val n = minOf(CHUNK.toLong(), (size - offset).coerceAtLeast(0)).toInt()
            buf = ByteArray(n)
            raf.readFully(buf)
        }
        return JSONObject()
            .put("type", "fs.data")
            .put("offset", offset)
            .put("size", size)
            .put("data", Base64.encodeToString(buf, Base64.NO_WRAP))
            .put("eof", offset + buf.size >= size)
    }

    private fun write(base: File, rel: String, offset: Long, data: String, last: Boolean): JSONObject {
        val target = resolve(base, rel)
        val dir = target.parentFile ?: throw IOException("Bad file name.")
        if (!dir.isDirectory) throw IOException("The folder no longer exists.")
        if (target.name.isEmpty() || target.name.any { it in "/\\:*?\"<>|" }) throw IOException("Bad file name.")
        val part = File(dir, target.name + ".part")
        val bytes = Base64.decode(data, Base64.DEFAULT)
        if (offset == 0L) part.delete() else if (part.length() != offset) throw IOException("The upload got out of step. Try again.")
        FileOutputStream(part, true).use { it.write(bytes) }
        val out = JSONObject().put("type", "fs.ok").put("offset", offset + bytes.size)
        if (last) {
            val final = freeName(target)
            if (!part.renameTo(final)) throw IOException("Could not save ${final.name}.")
            out.put("path", relOf(base, final))
            onChanged()
        }
        return out
    }

    /** [f] itself if free, else "name (2).ext", "name (3).ext"... */
    private fun freeName(f: File): File {
        if (!f.exists()) return f
        val dot = f.name.lastIndexOf('.').takeIf { it > 0 } ?: f.name.length
        val stem = f.name.substring(0, dot)
        val ext = f.name.substring(dot)
        var n = 2
        while (true) {
            val c = File(f.parentFile, "$stem ($n)$ext")
            if (!c.exists()) return c
            n++
        }
    }

    private fun mkdir(base: File, rel: String): JSONObject {
        val f = resolve(base, rel)
        if (f.exists()) throw IOException("${f.name} already exists.")
        if (!f.mkdirs()) throw IOException("Could not create ${f.name}.")
        onChanged()
        return JSONObject().put("type", "fs.ok").put("path", relOf(base, f))
    }

    private fun delete(base: File, rel: String): JSONObject {
        val f = resolve(base, rel)
        if (f == base.canonicalFile) throw IOException("You can't delete the whole drive.")
        val bin = dev.win95.launcher.RecycleBin(base)
        if (bin.contains(f)) throw IOException("That is in the phone's Recycle Bin; empty it on the phone.")
        // Into the phone's Recycle Bin, so a delete from the PC can be undone on the phone.
        bin.recycle(f)
        onChanged()
        return JSONObject().put("type", "fs.ok")
    }
}
