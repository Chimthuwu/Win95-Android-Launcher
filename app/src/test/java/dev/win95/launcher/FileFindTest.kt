package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

class FileFindTest {
    @get:Rule val tmp = TemporaryFolder()
    private val base by lazy { tmp.newFolder("storage") }

    private fun put(path: String, text: String = "x", at: Long? = null) = File(base, path).apply {
        parentFile!!.mkdirs()
        writeText(text)
        if (at != null) setLastModified(at)
    }

    private var last = FindRun()
    private fun find(q: FindQuery, limits: FileFind.Limits = FileFind.Limits(), cancelled: () -> Boolean = { false }): List<FindHit> {
        last = FindRun()
        FileFind(base, limits).search(q, last, cancelled)
        return last.take()
    }

    private fun names(q: FindQuery) = find(q).map { it.name }.sorted()
    private fun q(named: String = "") = FindQuery(base, named)

    // ------------------------------------------------------------------ Names

    @Test fun partsOfNamesInAnyCapitals() {
        val p = NamePattern("report")
        assertTrue(p.matches("Annual REPORT 2025.pdf"))
        assertFalse(p.matches("repo.txt"))
        assertTrue(NamePattern("  ").matches("anything"))
        assertTrue(NamePattern("ÉTÉ").matches("été.txt"))
    }

    @Test fun exactNamesInQuotes() {
        val p = NamePattern("\"Notes.txt\"")
        assertTrue(p.matches("notes.TXT"))
        assertFalse(p.matches("My notes.txt"))
        assertTrue(NamePattern("\"a;b.txt\"").matches("a;b.txt"))
        assertFalse("a * in quotes is no wildcard", NamePattern("\"*\"").matches("a"))
        assertTrue("still typing", NamePattern("\"no").matches("no"))
    }

    @Test fun wildcardsCoverTheWholeName() {
        assertTrue(NamePattern("*.jpg").matches("Beach.JPG"))
        assertFalse(NamePattern("*.jpg").matches("Beach.jpg.txt"))
        assertTrue(NamePattern("IMG_????.jpg").matches("IMG_0042.jpg"))
        assertFalse(NamePattern("IMG_????.jpg").matches("IMG_42.jpg"))
        assertTrue(NamePattern("a*b*c").matches("aXbYbZc"))
        assertFalse(NamePattern("a*b*c").matches("aXbYbZ"))
        assertTrue("*.* finds names without a dot, as in DOS", NamePattern("*.*").matches("README"))
    }

    @Test fun severalNames() {
        val p = NamePattern("*.txt; *.doc ;")
        assertTrue(p.matches("a.txt") && p.matches("a.doc"))
        assertFalse(p.matches("a.pdf"))
    }

    @Test fun signsThatMeanSomethingElsewhereMeanThemselves() {
        assertTrue(NamePattern("a+b (1) [x].t").matches("A+B (1) [x].txt"))
        assertFalse(NamePattern("a.b").matches("aXb"))
        assertTrue(NamePattern("*\\d$*").matches("a\\d$"))
        assertTrue(NamePattern("*(1).*").matches("copy (1).txt"))
    }

    @Test(timeout = 2000) fun aNastyPatternIsNotSlow() {
        assertFalse(NamePattern("*a".repeat(60) + "b").matches("a".repeat(250)))
    }

    // ------------------------------------------------------------------ Where

    @Test fun withAndWithoutSubfolders() {
        put("a.txt"); put("one/b.txt"); put("one/two/c.txt")
        assertEquals(listOf("a.txt", "b.txt", "c.txt"), names(q("*.txt")))
        assertEquals(listOf("a.txt"), names(q("*.txt").copy(subfolders = false)))
        assertEquals(listOf("b.txt", "c.txt"), names(q("*.txt").copy(root = File(base, "one"))))
    }

    @Test fun filesAndFolders() {
        put("Music/song.mp3"); put("music.txt")
        assertEquals(listOf("Music", "music.txt"), names(q("music")))
        val folder = find(q("music")).first { it.isFolder }
        assertEquals("File Folder", folder.type)
        assertEquals(base.path, folder.folder)
        assertEquals(listOf("Music"), names(q("music").copy(type = FileType.Folders)))
    }

    @Test fun hiddenOnesAndOtherProgramsFoldersAreLeftOut() {
        put(".secret/a.txt"); put(".b.txt"); put(".Win95RecycleBin/c.txt"); put("d.txt.briefcase-part")
        put("Android/data/com.x/e.txt"); put("Android/obb/f.txt"); put("Android/media/g.txt")
        assertEquals(listOf("g.txt"), names(q("*.txt")))
        assertFalse(FileFind(base).allows(File(base, "Android/data/com.x")))
        assertFalse(FileFind(base).allows(File(base, ".secret")))
        assertThrows(IOException::class.java) { find(q().copy(root = File(base, "Android/data"))) }
    }

    @Test fun nothingOutsideTheStorage() {
        put("in/a.txt")
        val out = tmp.newFolder("elsewhere").also { File(it, "b.txt").writeText("x") }
        for (dir in listOf(out, tmp.root, File(base, "../elsewhere"), File(base, "in/../../elsewhere"), File(base, "missing"), File(base, "in/a.txt"))) {
            assertFalse(dir.path, FileFind(base).allows(dir))
            assertThrows(IOException::class.java) { find(q().copy(root = dir)) }
        }
        assertFalse("storage2 only begins the same", FileFind(base).allows(File(tmp.root, "storage2").apply { mkdir() }))
    }

    @Test(timeout = 10_000) fun linksAreNotFollowed() {
        put("a/real.txt")
        val out = tmp.newFolder("private").also { File(it, "real secret.txt").writeText("x") }
        try {
            Files.createSymbolicLink(File(base, "a/loop").toPath(), base.toPath())
            Files.createSymbolicLink(File(base, "a/out").toPath(), out.toPath())
            Files.createSymbolicLink(File(base, "a/real link.txt").toPath(), File(out, "real secret.txt").toPath())
        } catch (e: Exception) {
            assumeTrue("this computer doesn't let us make links: $e", false)
        }
        assertEquals(listOf("real.txt"), names(q("real")))
        assertFalse(FileFind(base).allows(File(base, "a/out")))
        assertThrows(IOException::class.java) { find(q().copy(root = File(base, "a/out"))) }
    }

    @Test fun aFolderThatWontOpenDoesNotEndTheSearch() {
        put("shut/a.txt"); put("z/b.txt")
        val shut = File(base, "shut").toPath()
        val ok = runCatching { Files.setPosixFilePermissions(shut, emptySet()) }.isSuccess
        assumeTrue("needs a system with Unix permissions, and not to be root", ok && !Files.isReadable(shut))
        try {
            assertEquals(listOf("b.txt"), names(q("*.txt")))
            assertEquals(1, last.closed)
        } finally {
            Files.setPosixFilePermissions(shut, java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
        }
    }

    // ------------------------------------------------------------------ Filters

    @Test fun dates() {
        val zone = ZoneId.of("Europe/Amsterdam")
        fun at(s: String) = java.time.LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
        put("old.txt", at = at("2025-11-30T23:59:59")); put("first.txt", at = at("2025-12-01T00:00:00"))
        put("last.txt", at = at("2025-12-31T23:59:59")); put("new.txt", at = at("2026-01-01T00:00:00"))
        val (from, until) = FindDates.between(LocalDate.of(2025, 12, 31), LocalDate.of(2025, 12, 1), zone)
        assertEquals(listOf("first.txt", "last.txt"), names(q().copy(from = from, until = until)))
        val today = LocalDate.of(2026, 1, 1)
        assertEquals(listOf("last.txt", "new.txt"), names(q().copy(from = FindDates.previousDays(1, today, zone))))
        assertEquals(listOf("first.txt", "last.txt", "new.txt"), names(q().copy(from = FindDates.previousMonths(1, today, zone))))
    }

    @Test fun typedDays() {
        assertEquals(LocalDate.of(2026, 1, 5), FindDates.parse(" 2026-1-05 "))
        for (s in listOf("", "2026-02-30", "26-1-5", "yesterday", "2026-1")) assertNull(s, FindDates.parse(s))
    }

    @Test fun typesAndExtensions() {
        put("a.JPG"); put("b.png"); put("c.txt"); put("d.tar.gz"); put("png"); put("dir.png/e.pdf")
        assertEquals(listOf("a.JPG", "b.png"), names(q().copy(type = FileType.Pictures)))
        assertEquals(listOf("b.png"), names(q().copy(extension = "*.PNG")))
        assertEquals(listOf("d.tar.gz"), names(q().copy(extension = ".tar.gz")))
        assertEquals(listOf("c.txt", "e.pdf"), names(q().copy(type = FileType.Documents)))
    }

    @Test fun sizes() {
        put("empty", ""); put("small", "x".repeat(1024)); put("big", "x".repeat(5000)); put("dir/x", "xx")
        assertEquals(listOf("big", "small"), names(q().copy(minSize = 1024)))
        assertEquals(listOf("empty", "small", "x"), names(q().copy(maxSize = 1024)))
    }

    // ------------------------------------------------------------------ Text

    private fun text(s: String, limits: FileFind.Limits = FileFind.Limits()) = find(q().copy(text = s), limits).map { it.name }.sorted()

    @Test fun textInFiles() {
        put("a.txt", "Dear Sir,\nthe INVOICE is here"); put("b.html", "<b>invoice</b>"); put("c.txt", "nothing"); put("d.jpg", "invoice"); put("invoice/e", "invoice")
        assertEquals(listOf("a.txt", "b.html"), text("Invoice"))
        assertEquals(listOf("a.txt"), text("sir,\nthe"))
        assertEquals(listOf("a.txt"), find(q("a*").copy(text = "invoice")).map { it.name })
    }

    @Test fun textInOtherEncodings() {
        fun raw(n: String, b: ByteArray) = File(base, n).writeBytes(b)
        raw("utf8.txt", "één café".toByteArray())
        raw("bom.txt", byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "café".toByteArray())
        raw("le.txt", byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "café".toByteArray(Charsets.UTF_16LE))
        raw("be.txt", byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "café".toByteArray(Charsets.UTF_16BE))
        raw("old.txt", "café".toByteArray(charset("windows-1252")))
        assertEquals(listOf("be.txt", "bom.txt", "le.txt", "old.txt", "utf8.txt"), text("CAFÉ"))
    }

    @Test fun binaryFilesAreSkipped() {
        File(base, "a.txt").writeBytes("invoice".toByteArray() + ByteArray(20) + "invoice".toByteArray())
        assertEquals(emptyList<String>(), text("invoice"))
    }

    @Test fun ofBigFilesOnlyTheBeginningIsRead() {
        put("early.txt", "invoice" + "x".repeat(500)); put("late.txt", "x".repeat(500) + "invoice"); put("cut.txt", "invoice" + "é".repeat(200))
        val limits = FileFind.Limits(textPerFile = 100)
        assertEquals(listOf("cut.txt", "early.txt"), text("invoice", limits))
        assertEquals(1, last.partly)
        assertEquals("still UTF-8 where it was cut off", listOf("cut.txt"), text("éé", limits))
    }

    @Test fun allTextTogetherHasALimit() {
        repeat(20) { put("$it.txt", "x".repeat(100)) }
        text("nothing", FileFind.Limits(textTotal = 500))
        assertEquals(FindRun.Limit.Text, last.limit)
    }

    // ------------------------------------------------------------------ Limits

    @Test fun itStopsAtSoManyResults() {
        repeat(20) { put("$it.txt") }
        assertEquals(7, find(q(), FileFind.Limits(results = 7)).size)
        assertEquals(FindRun.Limit.Results, last.limit)
        assertEquals(20, find(q()).size)
        assertNull(last.limit)
    }

    @Test fun itStopsAfterSoManyFilesAndSoDeep() {
        repeat(20) { put("$it.txt") }
        assertEquals(0, find(q("zzz"), FileFind.Limits(files = 10)).size)
        assertEquals(FindRun.Limit.Files, last.limit)
        put("1/2/3/4/deep.md"); put("side/near.md")
        assertEquals(listOf("near.md"), find(q("*.md"), FileFind.Limits(depth = 3)).map { it.name })
        assertEquals(FindRun.Limit.Files, last.limit)
    }

    @Test fun cancellingStopsTheWalk() {
        repeat(50) { put("$it/a.txt") }
        var asked = 0
        val hits = find(q("a.txt")) { ++asked > 60 }
        assertTrue("${hits.size}", hits.size < 50)
        assertEquals(61, asked)
        assertTrue(find(q()) { true }.isEmpty())
    }

    @Test fun whatDisappearsMeanwhileIsNoProblem() {
        repeat(30) { put("$it/a.txt") }
        var n = 0
        find(q("a.txt")) { if (++n == 40) base.listFiles()!!.forEach { it.deleteRecursively() }; false }
        assertEquals("gone is not the same as closed", 0, last.closed)
        assertNull(FindHit.of(File(base, "0/a.txt")))
    }

    // ------------------------------------------------------------------ Sorting

    @Test fun everyColumnSortsTheSameWayEachTime() {
        val hits = listOf(
            FindHit("/s/b/x.txt", "x.txt", false, 5, 30), FindHit("/s/a/x.txt", "x.txt", false, 5, 10),
            FindHit("/s/Y.jpg", "Y.jpg", false, 900, 20), FindHit("/s/a", "a", true, 0, 40),
        )
        fun by(c: FindColumn, down: Boolean = false): List<String> {
            val one = hits.sortedWith(FindOrder(c, down).comparator)
            assertEquals(one, hits.reversed().sortedWith(FindOrder(c, down).comparator))
            return one.map { it.path }
        }
        assertEquals(listOf("/s/a", "/s/a/x.txt", "/s/b/x.txt", "/s/Y.jpg"), by(FindColumn.Name))
        assertEquals(listOf("/s/Y.jpg", "/s/a/x.txt", "/s/b/x.txt", "/s/a"), by(FindColumn.Name, true))
        assertEquals(listOf("/s/a", "/s/a/x.txt", "/s/b/x.txt", "/s/Y.jpg"), by(FindColumn.Size))
        assertEquals(listOf("/s/a", "/s/b/x.txt", "/s/Y.jpg", "/s/a/x.txt"), by(FindColumn.Modified, true))
        assertEquals("/s/a", by(FindColumn.Type).first())
        assertEquals("/s/b/x.txt", by(FindColumn.Folder).last())
    }
}
