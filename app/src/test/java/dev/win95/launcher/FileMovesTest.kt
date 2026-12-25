package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import dev.win95.launcher.bridge.FileTransfer
import java.io.File
import java.io.IOException
import java.io.InputStream

class FileMovesTest {
    @get:Rule val tmp = TemporaryFolder()
    private fun dir(name: String) = File(tmp.root, name).apply { mkdirs() }
    private fun file(path: String, text: String) = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun names(d: File) = d.list()!!.sorted()
    private val otherStorage = { _: File, _: File -> false }

    @Test fun copyKeepsTheOriginal() {
        val f = file("a/x.txt", "hello").apply { setLastModified(1_600_000_000_000) }
        val c = FileMoves.copy(f, dir("b"))
        assertEquals("hello", c.readText())
        assertEquals("hello", f.readText())
        assertEquals(1_600_000_000_000, c.lastModified())
        assertEquals(listOf("x.txt"), names(dir("b")))
    }

    @Test fun nothingIsOverwritten() {
        val f = file("a/x.txt", "new")
        file("b/X.TXT", "old"); file("b/x (2).txt", "old2")
        assertEquals("x (3).txt", FileMoves.copy(f, dir("b")).name)
        assertEquals("x (4).txt", FileMoves.move(f, dir("b")).name)
        assertEquals("old", File(tmp.root, "b/X.TXT").readText())
        assertEquals("old2", File(tmp.root, "b/x (2).txt").readText())
        assertFalse(f.exists())
    }

    @Test fun copyInTheSameFolderMakesASecondOne() {
        assertEquals("x (2).txt", FileMoves.copy(file("a/x.txt", "1"), dir("a")).name)
        dir("a/v1.0")
        assertEquals("v1.0 (2)", FileMoves.copy(dir("a/v1.0"), dir("a")).name)
    }

    @Test fun cutAndPasteInTheSameFolderChangesNothing() {
        val f = file("a/x.txt", "1")
        assertEquals(f, FileMoves.move(f, dir("a")))
        assertEquals(listOf("x.txt"), names(dir("a")))
    }

    @Test fun foldersGoWithEverythingInThem() {
        file("a/d/sub/x.txt", "deep"); file("a/d/.hidden", "h"); dir("a/d/empty")
        FileMoves.copy(File(tmp.root, "a/d"), dir("b"))
        val moved = FileMoves.move(File(tmp.root, "a/d"), dir("c"), otherStorage)
        for (d in listOf(File(tmp.root, "b/d"), moved)) {
            assertEquals("deep", File(d, "sub/x.txt").readText())
            assertEquals(listOf(".hidden", "empty", "sub"), names(d))
        }
        assertFalse(File(tmp.root, "a/d").exists())
    }

    @Test fun aFolderCannotGoInsideItself() {
        file("a/d/x.txt", "1"); dir("a/d2")
        for (to in listOf("a/d", "a/d/sub")) {
            assertThrows(IOException::class.java) { FileMoves.copy(File(tmp.root, "a/d"), dir(to)) }
            assertThrows(IOException::class.java) { FileMoves.move(File(tmp.root, "a/d"), dir(to)) }
        }
        assertEquals("1", File(tmp.root, "a/d/x.txt").readText())
        FileMoves.move(File(tmp.root, "a/d"), dir("a/d2")) // only starts with the same letters
        assertEquals("1", File(tmp.root, "a/d2/d/x.txt").readText())
    }

    @Test fun aFailedCopyLeavesNothingAndKeepsTheOriginal() {
        val broken = object : InputStream() {
            var n = 0
            override fun read(): Int = if (n++ < 10) 1 else throw IOException("gone")
        }
        assertThrows(IOException::class.java) { FileMoves.save(broken, "x.bin", dir("b")) }
        assertEquals(emptyList<String>(), names(dir("b")))
        assertThrows(IOException::class.java) { FileMoves.move(File(tmp.root, "nope"), dir("b")) }
        val f = file("a/x.txt", "1")
        assertThrows(IOException::class.java) { FileMoves.move(f, File(tmp.root, "missing")) }
        assertEquals("1", f.readText())
    }

    @Test fun leftoversOfAnInterruptedCopyAreReplacedAndNeverSynced() {
        file("b/${FileMoves.STAGE}", "half")
        FileMoves.copy(file("a/x.txt", "whole"), dir("b"))
        assertEquals(listOf("x.txt"), names(dir("b")))
        assertTrue(FileMoves.STAGE.startsWith(".") && FileMoves.STAGE.endsWith(FileTransfer.PART_SUFFIX))
    }

    @Test fun namesFromOtherAppsCannotEscapeTheFolder() {
        assertEquals("_.._x.txt", FileMoves.safeName("../../x.txt").removePrefix("_").let { "_$it" })
        val f = FileMoves.save("1".byteInputStream(), "../../evil.txt", dir("b"))
        assertEquals(dir("b"), f.parentFile)
        assertEquals("File", FileMoves.safeName("..."))
    }
}
