package dev.win95.launcher.bridge

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/**
 * File transfer between the PC and the phone's shared storage, over the bridge's already
 * authenticated WebSocket. Every path is relative to the storage root and must stay inside it.
 *
 * PC -> phone messages ("req" is echoed back so the PC can match replies):
 *   fs.list   {path}                         -> fs.list  {path, entries:[{name,dir,size,mtime}]}
 *   fs.read   {path, offset}                 -> fs.data  {offset, size, data(base64), eof, mtime}
 *   fs.write  {path, offset, data, last}     -> fs.ok    {offset, path}   (path: final name on last)
 *   fs.mkdir  {path}                         -> fs.ok
 *   fs.delete {path}                         -> fs.ok
 *   fs.scan   {path}                         -> fs.scan  {path, entries:[{path,dir,size,mtime,hash}]}
 *   fs.rename {path, to, briefcase}          -> fs.ok    {path}
 * Failures answer fs.error {message}.
 *
 * Uploads go to "<name>.part" and are renamed when the last chunk lands, to "<name> (2).ext" etc.
 * if the name is taken, so a broken transfer never leaves a half file under the real name.
 *
 * My Briefcase sync (desktop/briefcase) reuses the same messages with two extras:
 *  - fs.scan lists a folder recursively with SHA-256 hashes, for the PC's three-way
 *    comparison against its last agreed state. Hashes are cached by size+mtime.
 *  - fs.write with briefcase:true stages to "<name>.briefcase-part" instead, and with
 *    replace:true overwrites the target on the last chunk (a sync update, not a new
 *    file). fs.rename with briefcase:true moves within the briefcase. Both are
 *    refused anywhere outside "Documents/My Briefcase" — defence in depth on top of
 *    the PC engine's own scoping, so a sync bug cannot reach the rest of storage.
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
        /** My Briefcase, relative to the storage root: the one folder sync may touch. */
        const val BRIEFCASE_REL = "Documents/My Briefcase"
        /** Temp suffix for sync uploads; scans skip these so a half file is never synced. */
        const val PART_SUFFIX = ".briefcase-part"
        private const val NO_ACCESS =
            "The launcher can't see the phone's files yet. On the phone, open My Documents and press Allow."
    }

    private val io: ExecutorService = Executors.newSingleThreadExecutor { r ->
        Thread(r, "win95-files").apply { isDaemon = true }
    }

    /** path -> (size, mtime, sha256): unchanged files are not re-hashed on every sync scan. */
    private val hashCache = ConcurrentHashMap<String, Triple<Long, Long, String>>()

    internal fun briefcaseRoot(base: File): File = resolve(base, BRIEFCASE_REL)

    /** Like [resolve], but the result must be My Briefcase itself or inside it. */
    internal fun requireBriefcase(base: File, rel: String): File {
        val root = briefcaseRoot(base)
        val f = resolve(base, rel)
        if (f != root && !f.path.startsWith(root.path + File.separator)) throw IOException("My Briefcase sync may only touch the My Briefcase folder.")
        return f
    }

    private fun cachedHash(f: File): Triple<Long, Long, String> {
        val size = f.length()
        val mtime = f.lastModified()
        val key = f.canonicalPath
        hashCache[key]?.let { if (it.first == size && it.second == mtime) return it }
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        val out = Triple(size, mtime, md.digest().joinToString("") { "%02x".format(it) })
        hashCache[key] = out
        return out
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
                "fs.write" -> write(
                    base, rel, msg.optLong("offset"), msg.optString("data"), msg.optBoolean("last"),
                    replace = msg.optBoolean("replace"), briefcase = msg.optBoolean("briefcase"),
                )
                "fs.mkdir" -> mkdir(base, rel)
                "fs.delete" -> delete(base, rel)
                "fs.scan" -> scan(base, rel)
                "fs.rename" -> rename(base, rel, msg.optString("to"), briefcase = msg.optBoolean("briefcase"))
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
            .put("mtime", f.lastModified())
            .put("data", Base64.encodeToString(buf, Base64.NO_WRAP))
            .put("eof", offset + buf.size >= size)
    }

    /**
     * Recursive listing for sync: every folder and file under [rel] (relative to it),
     * with SHA-256 hashes. Dotfiles and in-flight ".briefcase-part" uploads are
     * skipped. A missing folder is created empty, so a first sync has somewhere
     * to land; anything else missing is an error, like [list].
     */
    internal fun scan(base: File, rel: String): JSONObject {
        val dir = resolve(base, rel)
        if (!dir.exists()) dir.mkdirs()
        if (!dir.isDirectory) throw IOException("That folder no longer exists.")
        val arr = JSONArray()
        dir.walkTopDown()
            // onEnter prunes hidden folders; the filter also drops hidden files.
            .onEnter { it.name.isEmpty() || !it.name.startsWith(".") }
            .filter { it != dir && !it.name.startsWith(".") && !it.name.endsWith(PART_SUFFIX) }
            .sortedBy { relOf(dir, it) }
            .forEach { f ->
                val e = JSONObject()
                    .put("path", relOf(dir, f))
                    .put("dir", f.isDirectory)
                    .put("size", if (f.isDirectory) 0 else f.length())
                    .put("mtime", f.lastModified())
                if (!f.isDirectory) {
                    // An unreadable file (mid-write by another app) reports no hash rather
                    // than failing the whole scan; sync then compares size+mtime for it.
                    e.put("hash", try { cachedHash(f).third } catch (e: IOException) { "" })
                } else e.put("hash", "")
                arr.put(e)
            }
        return JSONObject().put("type", "fs.scan").put("path", relOf(base, dir)).put("entries", arr)
    }

    /** Move/rename a file or folder. With [briefcase], both ends must stay in My Briefcase. */
    internal fun rename(base: File, rel: String, to: String, briefcase: Boolean = false): JSONObject {
        val src = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        val dst = if (briefcase) requireBriefcase(base, to) else resolve(base, to)
        if (briefcase && src == briefcaseRoot(base)) throw IOException("You can't rename My Briefcase itself.")
        if (!src.exists()) throw IOException("${src.name} no longer exists.")
        if (dst.exists()) throw IOException("${dst.name} already exists.")
        if (dst.name.isEmpty() || dst.name.any { it in "/\\:*?\"<>|" }) throw IOException("Bad file name.")
        val parent = dst.parentFile ?: throw IOException("Bad file name.")
        if (!parent.isDirectory) throw IOException("The folder no longer exists.")
        if (src.isDirectory && dst.path.startsWith(src.path + File.separator)) throw IOException("A folder can't be moved into itself.")
        if (!src.renameTo(dst)) throw IOException("Could not move ${src.name}.")
        onChanged()
        return JSONObject().put("type", "fs.ok").put("path", relOf(base, dst))
    }

    internal fun write(
        base: File, rel: String, offset: Long, data: String, last: Boolean,
        replace: Boolean = false, briefcase: Boolean = false,
    ): JSONObject {
        val target = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        val dir = target.parentFile ?: throw IOException("Bad file name.")
        if (!dir.isDirectory) throw IOException("The folder no longer exists.")
        if (target.name.isEmpty() || target.name.any { it in "/\\:*?\"<>|" }) throw IOException("Bad file name.")
        val part = File(dir, target.name + if (briefcase) PART_SUFFIX else ".part")
        val bytes = Base64.decode(data, Base64.DEFAULT)
        if (offset == 0L) part.delete() else if (part.length() != offset) throw IOException("The upload got out of step. Try again.")
        FileOutputStream(part, true).use { it.write(bytes) }
        val out = JSONObject().put("type", "fs.ok").put("offset", offset + bytes.size)
        if (last) {
            val final: File
            if (replace) {
                // A sync update: the staged file takes the target's place.
                if (target.isDirectory) throw IOException("${target.name} is a folder.")
                if (target.exists() && !target.delete()) throw IOException("Could not save ${target.name}.")
                if (!part.renameTo(target)) throw IOException("Could not save ${target.name}.")
                final = target
            } else {
                final = freeName(target)
                if (!part.renameTo(final)) throw IOException("Could not save ${final.name}.")
            }
            out.put("path", relOf(base, final))
            if (briefcase) {
                hashCache.remove(final.canonicalPath)
                val (size, mtime, hash) = cachedHash(final)
                out.put("size", size).put("mtime", mtime).put("hash", hash)
            }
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
