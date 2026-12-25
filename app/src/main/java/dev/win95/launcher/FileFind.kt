package dev.win95.launcher

import dev.win95.launcher.bridge.FileTransfer
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.file.DirectoryIteratorException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.time.LocalDate
import java.time.ZoneId

/** Kinds of file, by extension. The icons (fileArt) go by the same lists. */
enum class FileType(val label: String, vararg val extensions: String) {
    All("All Files and Folders"),
    Folders("Folders"),
    Documents("Documents", "txt", "md", "log", "csv", "json", "xml", "html", "htm", "pdf", "doc", "docx"),
    Pictures("Pictures", "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif"),
    Music("Music and Sounds", "mp3", "wav", "ogg", "flac", "m4a", "aac", "opus", "mid", "midi"),
    Video("Video Clips", "mp4", "mkv", "mov", "avi", "webm", "3gp"),
    Compressed("Compressed Files", "zip", "rar", "7z", "tar", "gz"),
    Programs("Android Programs", "apk", "apks", "xapk"),
}

/** What to look for. Nothing filled in finds everything. */
data class FindQuery(
    val root: File,
    val named: String = "",
    val subfolders: Boolean = true,
    /** Modified at or after, and before; in milliseconds. */
    val from: Long? = null,
    val until: Long? = null,
    val type: FileType = FileType.All,
    /** Without the dot; empty for any. */
    val extension: String = "",
    val minSize: Long? = null,
    val maxSize: Long? = null,
    val text: String = "",
)

/** Something that was found, as it was then. */
data class FindHit(val path: String, val name: String, val isFolder: Boolean, val size: Long, val modified: Long) {
    val folder: String get() = path.dropLast(name.length + 1)
    val type: String
        get() = if (isFolder) "File Folder" else name.substringAfterLast('.', "").let { if (it.isEmpty()) "File" else "${it.uppercase()} File" }

    companion object {
        /** null if there is nothing there (any more). */
        fun of(f: File): FindHit? = try {
            val a = Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            FindHit(f.path, f.name, a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
        } catch (_: IOException) {
            null
        }
    }
}

enum class FindColumn(val label: String) { Name("Name"), Folder("In Folder"), Size("Size"), Type("Type"), Modified("Modified") }

data class FindOrder(val column: FindColumn, val descending: Boolean = false) {
    /** Never leaves two different results equal, so the same results always come out the same way. */
    val comparator: Comparator<FindHit>
        get() {
            val by: Comparator<FindHit> = when (column) {
                FindColumn.Name -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }
                FindColumn.Folder -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.folder }
                FindColumn.Size -> compareBy { if (it.isFolder) -1L else it.size }
                FindColumn.Type -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.type }
                FindColumn.Modified -> compareBy { it.modified }
            }
            return (if (descending) by.reversed() else by).thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.path }
        }
}

/**
 * "Named": part of a name, a pattern with * and ?, or an exact name in quotes; several with ; between
 * them. Capitals make no difference.
 */
class NamePattern(named: String) {
    private class Part(val text: String, val exact: Boolean)

    private val parts = split(named)

    fun matches(name: String): Boolean = parts.isEmpty() || parts.any { p ->
        when {
            p.exact -> name.equals(p.text, ignoreCase = true)
            p.text == "*.*" -> true // as in DOS: everything, also without a dot
            p.text.any { it == '*' || it == '?' } -> wild(p.text, name)
            else -> name.contains(p.text, ignoreCase = true)
        }
    }

    private fun split(s: String): List<Part> {
        val out = ArrayList<Part>()
        val now = StringBuilder()
        var quoted = false
        var exact = false
        fun end() {
            val t = if (exact) now.toString() else now.toString().trim()
            if (t.isNotEmpty()) out += Part(t, exact)
            now.clear()
            exact = false
        }
        for (c in s) when {
            c == '"' -> {
                if (!quoted && now.isBlank()) { now.clear(); exact = true }
                quoted = !quoted
            }
            c == ';' && !quoted -> end()
            exact && !quoted -> Unit // blanks after the closing quote
            else -> now.append(c)
        }
        end()
        return out
    }

    /** Goes back only to the last *, so no pattern can make it slow. */
    private fun wild(p: String, s: String): Boolean {
        var i = 0
        var j = 0
        var star = -1
        var from = 0
        while (i < s.length) {
            when {
                j < p.length && p[j] == '*' -> { star = j++; from = i }
                j < p.length && (p[j] == '?' || p[j].equals(s[i], ignoreCase = true)) -> { i++; j++ }
                star >= 0 -> { j = star + 1; i = ++from }
                else -> return false
            }
        }
        while (j < p.length && p[j] == '*') j++
        return j == p.length
    }
}

/** The Date Modified tab, as the times a query needs. */
object FindDates {
    private val DATE = Regex("""\s*(\d{4})\D(\d{1,2})\D(\d{1,2})\s*""")

    /** "2026-12-26"; null if it isn't a day. */
    fun parse(s: String): LocalDate? {
        val (y, m, d) = DATE.matchEntire(s)?.destructured ?: return null
        return runCatching { LocalDate.of(y.toInt(), m.toInt(), d.toInt()) }.getOrNull()
    }

    /** Both days included, whichever comes first. */
    fun between(a: LocalDate, b: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> =
        start(minOf(a, b), zone) to start(maxOf(a, b).plusDays(1), zone)

    fun previousDays(n: Int, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()) = start(today.minusDays(n.toLong()), zone)
    fun previousMonths(n: Int, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()) = start(today.minusMonths(n.toLong()), zone)

    private fun start(d: LocalDate, zone: ZoneId) = d.atStartOfDay(zone).toInstant().toEpochMilli()
}

/** One search going on: filled by the thread that searches, emptied by the window. */
class FindRun {
    enum class Limit { Results, Files, Text }

    private val waiting = ArrayList<FindHit>()
    @Volatile var where = ""
    /** Why it ended early. */
    @Volatile var limit: Limit? = null
    /** Folders and files that wouldn't open. */
    @Volatile var closed = 0
    /** Files of which only the beginning was read for the text. */
    @Volatile var partly = 0

    @Synchronized fun add(h: FindHit) { waiting += h }
    @Synchronized fun take(): List<FindHit> = waiting.toList().also { waiting.clear() }
}

/**
 * Looks through folders of the phone's shared storage ([base]), nothing else: hidden files are left
 * out as in Explorer, links are never followed, and the folders of other programs are skipped.
 * It runs on the caller's thread until it is done, has reached a limit, or is cancelled.
 */
class FileFind(private val base: File, private val limits: Limits = Limits()) {
    data class Limits(
        val results: Int = 5_000,
        val files: Int = 500_000,
        val depth: Int = 64,
        val pending: Int = 50_000,
        /** Text is looked for in so much of each file, and of all files together. */
        val textPerFile: Int = 1 shl 20,
        val textTotal: Long = 256L shl 20,
    )

    companion object {
        val TEXT = setOf(
            "txt", "md", "log", "csv", "tsv", "json", "xml", "html", "htm", "css", "js", "ini", "cfg", "conf", "properties",
            "yaml", "yml", "bat", "sh", "py", "java", "kt", "srt", "vtt", "url", "vcf", "ics",
        )
        private val PRIVATE = listOf("Android/data", "Android/obb")

        fun hidden(name: String) =
            name.startsWith(".") || name.endsWith(FileTransfer.PART_SUFFIX) || name.endsWith(FileTransfer.BACKUP_SUFFIX)
    }

    /** A folder that may be searched: really inside [base], and not one of another program's. */
    fun allows(dir: File): Boolean = try {
        val top = base.canonicalFile
        val real = dir.canonicalFile
        real.isDirectory && real.startsWith(top) && real.relativeTo(top).invariantSeparatorsPath.let { rel ->
            PRIVATE.none { "$rel/".startsWith("$it/", ignoreCase = true) } && rel.split('/').none { it.startsWith(".") }
        }
    } catch (_: IOException) {
        false
    }

    private class Dir(val path: Path, val depth: Int)

    fun search(q: FindQuery, run: FindRun, cancelled: () -> Boolean) {
        if (!allows(q.root)) throw IOException("This folder can't be searched.")
        val name = NamePattern(q.named)
        val extension = q.extension.trim().removePrefix("*").removePrefix(".")
        val others = PRIVATE.map { File(base, it).path }
        val next = ArrayDeque(listOf(Dir(q.root.toPath(), 0)))
        var files = 0
        var found = 0
        var skipped = false
        var text = 0L
        val buffer by lazy { ByteArray(limits.textPerFile) }

        fun wanted(h: FindHit): Boolean {
            if (!name.matches(h.name)) return false
            val ext = h.name.substringAfterLast('.', "").lowercase()
            when (q.type) {
                FileType.All -> Unit
                FileType.Folders -> if (!h.isFolder) return false
                else -> if (h.isFolder || ext !in q.type.extensions) return false
            }
            if (extension.isNotEmpty() && (h.isFolder || !h.name.endsWith(".$extension", ignoreCase = true))) return false
            if (q.from != null && h.modified < q.from) return false
            if (q.until != null && h.modified >= q.until) return false
            if ((q.minSize != null || q.maxSize != null) && h.isFolder) return false
            if (q.minSize != null && h.size < q.minSize) return false
            if (q.maxSize != null && h.size > q.maxSize) return false
            if (q.text.isEmpty()) return true
            if (h.isFolder || ext !in TEXT || h.size == 0L) return false
            if (text >= limits.textTotal) {
                run.limit = FindRun.Limit.Text
                return false
            }
            return try {
                val n = File(h.path).inputStream().use { fill(it, buffer, cancelled) }
                text += n
                val whole = n < buffer.size || h.size <= buffer.size
                val found = !cancelled() && decode(buffer, n, whole)?.contains(q.text, ignoreCase = true) == true
                if (!found && !whole) run.partly++
                found
            } catch (_: IOException) {
                if (File(h.path).exists()) run.closed++ // else it has just gone
                false
            }
        }

        while (next.isNotEmpty()) {
            if (cancelled()) return
            val dir = next.removeFirst()
            run.where = dir.path.toString()
            try {
                if (dir.depth > 0 && Files.isSymbolicLink(dir.path)) continue // swapped since we saw it
                Files.newDirectoryStream(dir.path).use { all ->
                    for (p in all) {
                        if (cancelled()) return
                        if (hidden(p.fileName.toString())) continue
                        if (++files > limits.files) {
                            run.limit = FindRun.Limit.Files
                            return
                        }
                        val a = try {
                            Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                        } catch (_: NoSuchFileException) {
                            continue
                        } catch (_: IOException) {
                            run.closed++
                            continue
                        }
                        // Links (and pipes and such) are not ours to follow.
                        if (!a.isDirectory && !a.isRegularFile || a.isSymbolicLink) continue
                        val h = FindHit(p.toString(), p.fileName.toString(), a.isDirectory, if (a.isDirectory) 0 else a.size(), a.lastModifiedTime().toMillis())
                        if (a.isDirectory && others.any { it.equals(h.path, ignoreCase = true) }) continue
                        if (wanted(h)) {
                            run.add(h)
                            found++
                        }
                        if (run.limit != null) return
                        if (found >= limits.results) {
                            run.limit = FindRun.Limit.Results
                            return
                        }
                        if (a.isDirectory && q.subfolders) {
                            if (dir.depth + 1 >= limits.depth || next.size >= limits.pending) skipped = true
                            else next.addLast(Dir(p, dir.depth + 1))
                        }
                    }
                }
            } catch (_: NoSuchFileException) {
                if (dir.depth == 0) throw IOException("This folder is no longer there.")
            } catch (e: IOException) {
                if (dir.depth == 0) throw IOException("This folder can't be opened.", e)
                run.closed++
            } catch (_: DirectoryIteratorException) {
                run.closed++
            }
        }
        if (skipped) run.limit = FindRun.Limit.Files
    }

    private fun fill(from: InputStream, into: ByteArray, cancelled: () -> Boolean): Int {
        var n = 0
        while (n < into.size && !cancelled()) {
            val got = from.read(into, n, minOf(64 * 1024, into.size - n))
            if (got < 0) break
            n += got
        }
        return n
    }

    /** null for something that isn't text after all. */
    private fun decode(b: ByteArray, n: Int, whole: Boolean): CharSequence? {
        fun at(i: Int) = if (i < n) b[i].toInt() and 0xFF else -1
        if (at(0) == 0xFF && at(1) == 0xFE) return String(b, 2, n - 2, Charsets.UTF_16LE)
        if (at(0) == 0xFE && at(1) == 0xFF) return String(b, 2, n - 2, Charsets.UTF_16BE)
        for (i in 0 until n) if (b[i] == 0.toByte()) return null
        val skip = if (at(0) == 0xEF && at(1) == 0xBB && at(2) == 0xBF) 3 else 0
        val out = CharBuffer.allocate(n - skip)
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        // A file cut off in the middle of a letter is still UTF-8.
        val r = utf8.decode(ByteBuffer.wrap(b, skip, n - skip), out, whole)
        return if (r.isError) String(b, 0, n, Charset.forName("windows-1252")) else out.apply { flip() }
    }
}
