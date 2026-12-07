package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class RecycleBinTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun recycleAndRestore() {
        val root = tmp.root
        val f = File(root, "Download/photo.jpg").apply { parentFile!!.mkdirs(); writeText("x") }
        val bin = RecycleBin(root)
        val item = bin.recycle(f)
        assertFalse(f.exists())
        assertEquals(listOf("photo.jpg"), bin.items().map { it.name })
        assertEquals("Download${File.separator}photo.jpg", item.from)
        val back = bin.restore(item.id)
        assertEquals(f.canonicalPath, back.canonicalPath)
        assertEquals("x", back.readText())
        assertTrue(bin.items().isEmpty())
    }

    @Test fun restoreDoesNotOverwrite() {
        val root = tmp.root
        val f = File(root, "a.txt").apply { writeText("old") }
        val bin = RecycleBin(root)
        val item = bin.recycle(f)
        File(root, "a.txt").writeText("new")
        val back = bin.restore(item.id)
        assertEquals("a (2).txt", back.name)
        assertEquals("new", File(root, "a.txt").readText())
    }

    @Test fun foldersAndEmpty() {
        val root = tmp.root
        val dir = File(root, "Music").apply { mkdirs() }
        File(dir, "song.mp3").writeText("12345")
        val bin = RecycleBin(root)
        val item = bin.recycle(dir)
        assertTrue(item.isDir)
        assertEquals(5L, item.size)
        bin.empty()
        assertTrue(bin.items().isEmpty())
        assertFalse(File(root, RecycleBin.DIR).listFiles()!!.any { it.name != "index.json" })
    }

    @Test(expected = IOException::class)
    fun refusesTheBinItself() {
        val bin = RecycleBin(tmp.root)
        bin.recycle(File(tmp.root, "x").apply { writeText("x") })
        bin.recycle(File(tmp.root, RecycleBin.DIR))
    }
}
