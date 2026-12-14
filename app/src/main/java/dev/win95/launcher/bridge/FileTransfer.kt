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
 * My Briefcase sync (desktop/briefcase) reuses the same messages with extras:
 *  - fs.scan lists a folder recursively with SHA-256 hashes, for the PC's three-way
 *    comparison against its last agreed state. Hashes are cached by size+mtime;
 *    verify:true bypasses the cache, and the reply reports complete/errors so an
 *    unreadable folder is never mistaken for an empty one.
 *  - Every sync message carries briefcase:true, and then every operation — read,
 *    write, scan, mkdir, delete, rename — is refused anywhere outside
 *    "Documents/My Briefcase" (requireBriefcase), defence in depth on top of the
 *    PC engine's own scoping, so a sync bug cannot reach the rest of storage.
 *  - fs.write with briefcase:true stages to "<name>.briefcase-part" instead, and with
 *    replace:true commits over the target on the last chunk (old file kept as
 *    "<name>.briefcase-backup" until the staged file is in place), not a new file.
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
        /** Suffix of the previous-version backup kept during a sync replace (see [write]). */
        const val BACKUP_SUFFIX = ".briefcase-backup"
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

    private fun cachedHash(f: File, verify: Boolean = false): Triple<Long, Long, String> {
        val size = f.length()
        val mtime = f.lastModified()
        val key = f.canonicalPath
        if (!verify) hashCache[key]?.let { if (it.first == size && it.second == mtime) return it }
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

    /**
     * Forget cached hashes at/under the briefcase-relative [rel] (null = the whole
     * briefcase). The folder watcher calls this for every change it sees: an edit
     * that preserves size+mtime must still be re-hashed on the next scan.
     */
    internal fun invalidateHash(base: File, rel: String?) {
        val root = briefcaseRoot(base).canonicalPath
        val prefix = if (rel.isNullOrEmpty()) root else root + File.separator + rel.split('/').joinToString(File.separator)
        for (k in hashCache.keys) {
            if (k == prefix || k.startsWith(prefix + File.separator)) hashCache.remove(k)
        }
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
                "fs.read" -> read(base, rel, msg.optLong("offset"), briefcase = msg.optBoolean("briefcase"))
                "fs.write" -> write(
                    base, rel, msg.optLong("offset"), msg.optString("data"), msg.optBoolean("last"),
                    replace = msg.optBoolean("replace"), briefcase = msg.optBoolean("briefcase"),
                )
                "fs.mkdir" -> mkdir(base, rel, briefcase = msg.optBoolean("briefcase"))
                "fs.delete" -> delete(base, rel, briefcase = msg.optBoolean("briefcase"))
                "fs.scan" -> scan(base, rel, briefcase = msg.optBoolean("briefcase"), verify = msg.optBoolean("verify"))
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
        if (rel.contains('\u0000')) throw IOException("Bad file name.")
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

    internal fun read(base: File, rel: String, offset: Long, briefcase: Boolean = false): JSONObject {
        val f = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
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
     *
     * The reply carries `complete` and `errors`: if any folder could not be listed
     * or any file could not be hashed, complete is false and the PC must not treat
     * the listing as authoritative (an unreadable folder is not an empty one).
     * With [briefcase], [rel] must be inside My Briefcase; with [verify], hashes
     * are recomputed ignoring the cache (the PC's periodic stronger check).
     */
    internal fun scan(base: File, rel: String, briefcase: Boolean = false, verify: Boolean = false): JSONObject {
        val dir = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (!dir.exists()) dir.mkdirs()
        if (!dir.isDirectory) throw IOException("That folder no longer exists.")
        val arr = JSONArray()
        val errors = JSONArray()
        fun walk(d: File, prefix: String) {
            val children = d.listFiles()
            if (children == null) {
                errors.put(prefix.ifEmpty { "(briefcase)" })
                return
            }
            for (f in children.sortedBy { it.name.lowercase() }) {
                if (f.name.startsWith(".") || f.name.endsWith(PART_SUFFIX) || f.name.endsWith(BACKUP_SUFFIX)) continue
                val childRel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                if (f.isDirectory) {
                    arr.put(
                        JSONObject().put("path", childRel).put("dir", true).put("size", 0)
                            .put("mtime", f.lastModified()).put("hash", "")
                    )
                    walk(f, childRel)
                } else if (f.isFile) {
                    val hashed = try {
                        cachedHash(f, verify)
                    } catch (e: IOException) {
                        errors.put(childRel)
                        Triple(f.length(), f.lastModified(), "")
                    }
                    arr.put(
                        JSONObject().put("path", childRel).put("dir", false).put("size", hashed.first)
                            .put("mtime", hashed.second).put("hash", hashed.third)
                    )
                } else {
                    errors.put(childRel)
                }
            }
        }
        walk(dir, "")
        return JSONObject().put("type", "fs.scan").put("path", relOf(base, dir)).put("entries", arr)
            .put("complete", errors.length() == 0).put("errors", errors)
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
        if (briefcase) {
            invalidateHash(base, relOf(briefcaseRoot(base), src))
            invalidateHash(base, relOf(briefcaseRoot(base), dst))
        }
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
                // A sync update with a commit gap no wider than two renames: the old
                // file moves aside to "<name>.briefcase-backup", the staged file takes
                // its place, and only then is the backup deleted. A crash in between
                // leaves the old version (as the backup) or the new one — never nothing.
                if (target.isDirectory) throw IOException("${target.name} is a folder.")
                val backup = File(dir, target.name + BACKUP_SUFFIX)
                backup.delete()
                val hadOld = target.exists()
                if (hadOld && !target.renameTo(backup)) throw IOException("Could not save ${target.name}.")
                if (!part.renameTo(target)) {
                    if (hadOld) backup.renameTo(target)
                    throw IOException("Could not save ${target.name}.")
                }
                if (hadOld) backup.delete()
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

    internal fun mkdir(base: File, rel: String, briefcase: Boolean = false): JSONObject {
        val f = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (f.exists()) {
            // Sync mkdirs must be idempotent (a retried pass re-creates folders).
            if (briefcase && f.isDirectory) return JSONObject().put("type", "fs.ok").put("path", relOf(base, f))
            throw IOException("${f.name} already exists.")
        }
        if (!f.mkdirs()) throw IOException("Could not create ${f.name}.")
        onChanged()
        return JSONObject().put("type", "fs.ok").put("path", relOf(base, f))
    }

    internal fun delete(base: File, rel: String, briefcase: Boolean = false): JSONObject {
        val f = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (f == base.canonicalFile) throw IOException("You can't delete the whole drive.")
        if (briefcase && f == briefcaseRoot(base)) throw IOException("You can't delete My Briefcase itself.")
        val bin = dev.win95.launcher.RecycleBin(base)
        if (bin.contains(f)) throw IOException("That is in the phone's Recycle Bin; empty it on the phone.")
        // Into the phone's Recycle Bin, so a delete from the PC can be undone on the phone.
        bin.recycle(f)
        if (briefcase) invalidateHash(base, relOf(briefcaseRoot(base), f))
        onChanged()
        return JSONObject().put("type", "fs.ok")
    }
}
