package dev.win95.launcher.bridge

import dev.win95.launcher.Renames
import dev.win95.launcher.Transfers
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.Base64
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
 * fs.write may add {size, batch:{id,files,bytes,done}}: the file's size, and the group it is copied with
 * (bytes of the whole group, and of the files before this one). It is only for showing progress.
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
    transfers: Transfers = Transfers(),
) {
    /** What is being copied, for the Copying... window. */
    val tracker = TransferTracker(transfers)

    /** Unfinished uploads and the connection each belongs to. Only touched on this class's thread. */
    private val parts = HashMap<File, Any>()

    companion object {
        /** Raw bytes per chunk; base64 makes it ~350 KB, well under the socket's message cap. */
        const val CHUNK = 256 * 1024
        /** My Briefcase, relative to the storage root: the one folder sync may touch. */
        const val BRIEFCASE_REL = "Documents/My Briefcase"
        /** Temp suffix for sync uploads; scans skip these so a half file is never synced. */
        const val PART_SUFFIX = ".briefcase-part"
        /** Suffix of the previous-version backup kept during a sync replace (see [write]). */
        const val BACKUP_SUFFIX = ".briefcase-backup"
        /** Scan caps: beyond these the scan reports incomplete instead of growing without bound. */
        const val MAX_SCAN_ENTRIES = 50000
        const val MAX_SCAN_DEPTH = 64
        private const val NO_ROOM = "There is not enough free space on the phone."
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
        // Re-stat after reading: a file edited mid-hash must not cache a torn hash
        // under its old metadata (a later invalidateHash during the read would
        // otherwise be overwritten by this very store).
        if (f.length() != size || f.lastModified() != mtime) throw IOException("${f.name} changed while hashing.")
        val out = Triple(size, mtime, md.digest().joinToString("") { "%02x".format(it) })
        hashCache[key] = out
        return out
    }

    /**
     * Forget cached hashes at/under the briefcase-relative [rel] (null = the whole
     * briefcase). The folder watcher calls this for every change it sees: an edit
     * that preserves size+mtime must still be re-hashed on the next scan.
     */
    /**
     * Subtree fingerprint, byte-identical to the PC's (manifest.fingerprintEntries):
     * sorted "rel:hash-or-dir:size" lines under [dir], SHA-256 hex. A symlink or an
     * unreadable entry is a change (STALE), never silently skipped.
     */
    private fun fingerprint(dir: File): String {
        val lines = mutableListOf<Pair<String, String>>()
        fun walk(d: File, prefix: String, depth: Int) {
            if (depth > MAX_SCAN_DEPTH) throw IOException("STALE: folder changed while syncing")
            val children = d.listFiles() ?: throw IOException("STALE: folder changed while syncing")
            for (f in children) {
                if (f.name.startsWith(".") || f.name.endsWith(PART_SUFFIX) || f.name.endsWith(BACKUP_SUFFIX)) continue
                val rel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                if (Files.isSymbolicLink(f.toPath())) throw IOException("STALE: $rel changed while syncing")
                if (f.isDirectory) {
                    lines.add(rel to "$rel:dir:0")
                    walk(f, rel, depth + 1)
                } else if (f.isFile) {
                    // Fresh hash, never the cache: this fingerprint gates a mutation.
                    lines.add(rel to "$rel:${cachedHash(f, verify = true).third}:${f.length()}")
                } else {
                    throw IOException("STALE: $rel changed while syncing")
                }
                if (lines.size > MAX_SCAN_ENTRIES) throw IOException("STALE: folder changed while syncing")
            }
        }
        walk(dir, "", 0)
        val text = lines.sortedBy { it.first }.joinToString("\n") { it.second }
        return MessageDigest.getInstance("SHA-256").digest(text.toByteArray())
            .joinToString("") { "%02x".format(it) }
    }

    /**
     * Conditional-destruction check (v0.5.4): [expect] is the destination state the
     * PC planned against — {kind:file,hash,size,mtime} | {kind:dir,fingerprint} |
     * {kind:absent}. Hash is authoritative. Any mismatch refuses the mutation as
     * STALE before anything is touched; a missing expectation is refused outright
     * for briefcase mutations, never downgraded to unconditional.
     */
    internal fun validateExpect(target: File, expect: JSONObject?) {
        if (expect == null) throw IOException("STALE: missing expected state")
        when (expect.optString("kind")) {
            "absent" -> if (target.exists()) throw IOException("STALE: ${target.name} appeared while syncing")
            "file" -> {
                if (!target.isFile) throw IOException("STALE: ${target.name} changed while syncing")
                // Fresh hash, never the cache: a same-size+mtime edit since the
                // scan is exactly what this precondition exists to catch.
                if (cachedHash(target, verify = true).third != expect.optString("hash") || target.length() != expect.optLong("size")) {
                    throw IOException("STALE: ${target.name} changed while syncing")
                }
            }
            "dir" -> {
                if (!target.isDirectory) throw IOException("STALE: ${target.name} changed while syncing")
                if (fingerprint(target) != expect.optString("fingerprint")) {
                    throw IOException("STALE: contents of ${target.name} changed while syncing")
                }
            }
            else -> throw IOException("STALE: unknown expected state")
        }
    }

    internal fun invalidateHash(base: File, rel: String?) {
        val root = briefcaseRoot(base).canonicalPath
        val prefix = if (rel.isNullOrEmpty()) root else root + File.separator + rel.split('/').joinToString(File.separator)
        for (k in hashCache.keys) {
            if (k == prefix || k.startsWith(prefix + File.separator)) hashCache.remove(k)
        }
    }

    fun stop() {
        // Let an in-flight commit finish (bounded), so a stop never lands between
        // the two renames of a replace; queued work is then dropped.
        io.shutdown()
        try {
            if (!io.awaitTermination(300, java.util.concurrent.TimeUnit.MILLISECONDS)) io.shutdownNow()
        } catch (e: InterruptedException) {
            io.shutdownNow()
            Thread.currentThread().interrupt()
        }
        tracker.closeAll()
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
        // Queued work for a client that has gone away must not execute later:
        // a delete/write landing after the PC gave up (and possibly retried) is a hazard.
        if (c.isClosed) return
        val (reply, sent) = answer(c, type, msg)
        try {
            c.send(reply.toString())
            sent()
        } catch (e: IOException) {
            c.close()
        }
    }

    /** Carries out one request of [who]. The second part is to be called once the reply has gone out. */
    internal fun answer(who: Any, type: String, msg: JSONObject): Pair<JSONObject, () -> Unit> {
        var copy: String? = null
        var sent = {}
        val reply = try {
            copy = tracker.before(who, type, msg)
            val base = root() ?: throw IOException(NO_ACCESS)
            val rel = msg.optString("path")
            when (type) {
                "fs.list" -> list(base, rel, briefcase = msg.optBoolean("briefcase"))
                "fs.read" -> read(base, rel, msg.optLong("offset"), briefcase = msg.optBoolean("briefcase"))
                "fs.write" -> upload(who, base, rel, msg)
                "fs.mkdir" -> mkdir(base, rel, briefcase = msg.optBoolean("briefcase"))
                "fs.delete" -> delete(base, rel, briefcase = msg.optBoolean("briefcase"), expect = msg.optJSONObject("expect"))
                "fs.scan" -> scan(base, rel, briefcase = msg.optBoolean("briefcase"), verify = msg.optBoolean("verify"))
                "fs.rename" -> rename(base, rel, msg.optString("to"), briefcase = msg.optBoolean("briefcase"), expectSrc = msg.optJSONObject("expect"))
                else -> throw IOException("Unknown request.")
            }.also { done -> copy?.let { id -> sent = { tracker.after(id, who, type, msg, done) } } }
        } catch (e: Exception) {
            val why = e.message ?: e.javaClass.simpleName
            copy?.let { tracker.failed(it, who, why) }
            JSONObject().put("type", "fs.error").put("message", why)
        }
        reply.put("req", msg.opt("req"))
        return reply to sent
    }

    /** [write], keeping track of the unfinished file so it doesn't stay behind when this goes wrong. */
    private fun upload(who: Any, base: File, rel: String, msg: JSONObject): JSONObject {
        val briefcase = msg.optBoolean("briefcase")
        val part = partOf(if (briefcase) requireBriefcase(base, rel) else resolve(base, rel), briefcase)
        val offset = msg.optLong("offset")
        // Someone else's upload of the same name: starting over takes it, going on with it is out of step.
        if (offset == 0L || part !in parts) parts[part] = who
        try {
            val size = msg.optLong("size", -1)
            if (offset == 0L && size > 0 && (part.parentFile?.usableSpace ?: 0) < size) throw IOException(NO_ROOM)
            val out = write(
                base, rel, offset, msg.optString("data"), msg.optBoolean("last"),
                replace = msg.optBoolean("replace"), briefcase = briefcase, expect = msg.optJSONObject("expect"),
                size = size,
            )
            if (msg.optBoolean("last")) parts.remove(part)
            return out
        } catch (e: Exception) {
            dropParts { file, owner -> file == part && owner === who }
            throw e
        }
    }

    private fun partOf(target: File, briefcase: Boolean) =
        File(target.parentFile, target.name + if (briefcase) PART_SUFFIX else ".part")

    private fun dropParts(which: (File, Any) -> Boolean) {
        parts.entries.filter { which(it.key, it.value) }.forEach {
            it.key.delete()
            parts.remove(it.key)
        }
    }

    /** Stops a copy made in the PC's Explorer. In line with its pieces, so it is either whole or gone. */
    fun cancel(id: String) = later {
        val who = tracker.ownerOf(id)
        tracker.cancelled(id)
        if (who != null) dropParts { file, owner -> owner === who && !file.name.endsWith(PART_SUFFIX) }
    }

    /** "briefcase.progress" from the PC's sync. */
    fun report(who: Any, msg: JSONObject) {
        if (tracker.report(who, msg)) later { dropParts { file, owner -> owner === who && file.name.endsWith(PART_SUFFIX) } }
    }

    /** The connection of [who] has closed: its copies have failed, and their unfinished files go. */
    fun closed(who: Any) {
        tracker.closed(who)
        later { dropParts { _, owner -> owner === who } }
    }

    private fun later(work: () -> Unit) {
        try {
            io.execute(work)
        } catch (e: RejectedExecutionException) {
            // Stopping; an unfinished upload is overwritten by the next one of that name.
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

    internal fun list(base: File, rel: String, briefcase: Boolean = false): JSONObject {
        val dir = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (!dir.isDirectory) throw IOException("That folder no longer exists.")
        val arr = JSONArray()
        (dir.listFiles() ?: emptyArray())
            // Hidden files and sync staging/backup files never show as deletable entries.
            .filter { !it.name.startsWith(".") && !it.name.endsWith(PART_SUFFIX) && !it.name.endsWith(BACKUP_SUFFIX) }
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
            .put("bytes", buf.size)
            .put("data", Base64.getEncoder().encodeToString(buf))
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
    /**
     * Recover stranded replace backups under the briefcase root: "<name>.briefcase-backup"
     * with no "<name>" beside it is the only surviving copy of a file whose commit was
     * interrupted — put it back. With the destination present, the backup is debris.
     * Runs before scans so an orphan can never be read as a deletion.
     */
    private fun recoverBackups(rootDir: File) {
        fun walk(d: File) {
            val children = d.listFiles() ?: return
            for (f in children) {
                if (Files.isSymbolicLink(f.toPath())) continue
                if (f.isDirectory) {
                    // A folder gets this name only while its capitals change (see Renames).
                    val dest = File(f.parentFile, f.name.removeSuffix(BACKUP_SUFFIX))
                    if (dest != f && !dest.exists() && f.renameTo(dest)) walk(dest) else walk(f)
                } else if (f.name.endsWith(BACKUP_SUFFIX)) {
                    val dest = File(f.parentFile, f.name.dropLast(BACKUP_SUFFIX.length))
                    try {
                        if (dest.exists()) f.delete() else f.renameTo(dest)
                    } catch (e: IOException) {
                        // best effort; the scan below reports what it can see
                    }
                }
            }
        }
        walk(rootDir)
    }

    internal fun scan(base: File, rel: String, briefcase: Boolean = false, verify: Boolean = false): JSONObject {
        val dir = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (!dir.exists()) {
            // Creating on a read is a sync-only convenience (first sync landing place).
            if (!briefcase) throw IOException("That folder no longer exists.")
            dir.mkdirs()
        }
        if (!dir.isDirectory) throw IOException("That folder no longer exists.")
        if (dir.canonicalFile == briefcaseRoot(base).canonicalFile) recoverBackups(dir)
        val arr = JSONArray()
        val errors = JSONArray()
        var truncated = false
        fun walk(d: File, prefix: String, depth: Int) {
            if (truncated) return
            val children = d.listFiles()
            if (children == null) {
                errors.put(prefix.ifEmpty { "(briefcase)" })
                return
            }
            for (f in children.sortedBy { it.name.lowercase() }) {
                if (truncated) return
                if (f.name.startsWith(".") || f.name.endsWith(PART_SUFFIX) || f.name.endsWith(BACKUP_SUFFIX)) continue
                val childRel = if (prefix.isEmpty()) f.name else "$prefix/${f.name}"
                // Never follow links: a cycle would recurse forever (only depth-capped
                // by the stack) and outside trees would leak into the listing. Like the
                // PC scanner, a symlink makes the scan incomplete instead of vanishing.
                if (Files.isSymbolicLink(f.toPath())) {
                    errors.put(childRel)
                    continue
                }
                if (f.isDirectory) {
                    arr.put(
                        JSONObject().put("path", childRel).put("dir", true).put("size", 0)
                            .put("mtime", f.lastModified()).put("hash", "")
                    )
                    if (depth >= MAX_SCAN_DEPTH) errors.put(childRel) else walk(f, childRel, depth + 1)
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
                if (arr.length() >= MAX_SCAN_ENTRIES) {
                    truncated = true
                    errors.put("(too many files)")
                }
            }
        }
        walk(dir, "", 0)
        return JSONObject().put("type", "fs.scan").put("path", relOf(base, dir)).put("entries", arr)
            .put("complete", errors.length() == 0).put("errors", errors)
    }

    /** Move/rename a file or folder. With [briefcase], both ends must stay in My Briefcase. */
    internal fun rename(base: File, rel: String, to: String, briefcase: Boolean = false, expectSrc: JSONObject? = null): JSONObject {
        val src = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        var dst = if (briefcase) requireBriefcase(base, to) else resolve(base, to)
        // Only the capitals change: resolving may have given the new name the old capitals back.
        val wanted = to.replace('\\', '/').trim('/').substringAfterLast('/')
        val capitals = dst.parentFile == src.parentFile && wanted != src.name && wanted.equals(src.name, ignoreCase = true)
        if (capitals) dst = File(src.parentFile, wanted)
        if (briefcase && src == briefcaseRoot(base)) throw IOException("You can't rename My Briefcase itself.")
        if (!src.exists()) throw IOException("${src.name} no longer exists.")
        if (briefcase) validateExpect(src, expectSrc)
        fun taken(): Nothing = throw IOException(if (briefcase) "STALE: ${dst.name} appeared while syncing" else "${dst.name} already exists.")
        if (!capitals && dst.exists()) taken()
        if (dst.name.isEmpty() || dst.name.any { it in "/\\:*?\"<>|" }) throw IOException("Bad file name.")
        val parent = dst.parentFile ?: throw IOException("Bad file name.")
        if (!parent.isDirectory) throw IOException("The folder no longer exists.")
        if (src.isDirectory && dst.path.startsWith(src.path + File.separator)) throw IOException("A folder can't be moved into itself.")
        val moved = if (capitals) Renames.rename(src, wanted) else if (src.renameTo(dst)) Renames.Result.Done else Renames.Result.Failed
        if (moved == Renames.Result.Taken) taken()
        if (moved != Renames.Result.Done) throw IOException("Could not move ${src.name}.")
        if (briefcase) {
            invalidateHash(base, relOf(briefcaseRoot(base), src))
            invalidateHash(base, relOf(briefcaseRoot(base), dst))
        }
        onChanged()
        return JSONObject().put("type", "fs.ok").put("path", relOf(base, dst))
    }

    internal fun write(
        base: File, rel: String, offset: Long, data: String, last: Boolean,
        replace: Boolean = false, briefcase: Boolean = false, expect: JSONObject? = null,
        /** How big the PC says the file is, or -1. */
        size: Long = -1,
    ): JSONObject {
        // Overwrite-in-place semantics exist only for briefcase sync; the manual
        // Explorer upload keeps its never-clobber "(2)" behaviour.
        if (replace && !briefcase) throw IOException("replace is only for briefcase sync.")
        val target = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        val dir = target.parentFile ?: throw IOException("Bad file name.")
        if (!dir.isDirectory) throw IOException("The folder no longer exists.")
        if (target.name.isEmpty() || target.name.any { it in "/\\:*?\"<>|" }) throw IOException("Bad file name.")
        val part = partOf(target, briefcase)
        val bytes = Base64.getMimeDecoder().decode(data)
        if (offset == 0L) part.delete() else if (part.length() != offset) throw IOException("The upload got out of step. Try again.")
        try {
            FileOutputStream(part, true).use { it.write(bytes) }
        } catch (e: IOException) {
            throw if (dir.usableSpace < bytes.size) IOException(NO_ROOM) else e
        }
        if (last && size >= 0 && part.length() != size) throw IOException("${target.name} did not arrive complete. Try again.")
        val out = JSONObject().put("type", "fs.ok").put("offset", offset + bytes.size)
        if (last) {
            val final: File
            if (replace) {
                // A sync update with a commit gap no wider than two renames: the old
                // file moves aside to "<name>.briefcase-backup", the staged file takes
                // its place, and only then is the backup deleted. A crash in between
                // leaves the old version (as the backup) or the new one — never nothing.
                // The commit is conditional: the destination must still match the
                // state the PC planned against, checked here inside the serialized op.
                if (briefcase) validateExpect(target, expect)
                if (target.isDirectory && expect?.optString("kind") != "dir") throw IOException("${target.name} is a folder.")
                val backup = File(dir, target.name + BACKUP_SUFFIX)
                // A stranded backup from an interrupted earlier commit is the only
                // surviving copy when the target is missing: restore it first,
                // never blindly delete it. (expect was validated against the target
                // as found; a restored backup means the target was absent, which
                // validateExpect already accounted for.)
                if (backup.exists() && !target.exists()) backup.renameTo(target)
                val hadOld = target.exists()
                if (hadOld) {
                    backup.deleteRecursively()
                    if (!target.renameTo(backup)) throw IOException("Could not save ${target.name}.")
                }
                if (!part.renameTo(target)) {
                    if (hadOld && !backup.renameTo(target)) {
                        throw IOException("Could not save ${target.name} (previous version kept as ${backup.name}).")
                    }
                    throw IOException("Could not save ${target.name}.")
                }
                if (hadOld) backup.deleteRecursively()
                final = target
            } else {
                final = freeName(target)
                if (!part.renameTo(final)) throw IOException("Could not save ${final.name}.")
            }
            out.put("path", relOf(base, final))
            if (briefcase) {
                hashCache.remove(final.canonicalPath)
                // If the file changed again under us, omit the hash fields: the PC
                // treats a missing hash as unverified and retries, never as success.
                try {
                    val (size, mtime, hash) = cachedHash(final)
                    out.put("size", size).put("mtime", mtime).put("hash", hash)
                } catch (e: IOException) {
                    // committed, but unverifiable right now
                }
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

    internal fun delete(base: File, rel: String, briefcase: Boolean = false, expect: JSONObject? = null): JSONObject {
        val f = if (briefcase) requireBriefcase(base, rel) else resolve(base, rel)
        if (f == base.canonicalFile) throw IOException("You can't delete the whole drive.")
        if (briefcase && f == briefcaseRoot(base)) throw IOException("You can't delete My Briefcase itself.")
        val bin = dev.win95.launcher.RecycleBin(base)
        if (bin.contains(f)) throw IOException("That is in the phone's Recycle Bin; empty it on the phone.")
        // Conditional: a briefcase delete only recycles the exact state it planned
        // against. Already-absent is the goal state (e.g. a parent replacement
        // earlier in the pass removed it) — satisfied, not stale.
        if (briefcase && expect == null) throw IOException("STALE: missing expected state")
        if (briefcase && !f.exists() && expect?.optString("kind") != "absent") {
            return JSONObject().put("type", "fs.ok")
        }
        if (briefcase) validateExpect(f, expect)
        // Into the phone's Recycle Bin, so a delete from the PC can be undone on the phone.
        bin.recycle(f)
        if (briefcase) invalidateHash(base, relOf(briefcaseRoot(base), f))
        onChanged()
        return JSONObject().put("type", "fs.ok")
    }
}
