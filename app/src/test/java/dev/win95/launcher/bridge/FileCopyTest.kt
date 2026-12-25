package dev.win95.launcher.bridge

import dev.win95.launcher.TransferPhase
import dev.win95.launcher.Transfers
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** Copies as the PC asks for them, message by message, and what the Copying... window gets to know. */
class FileCopyTest {
    @get:Rule val tmp = TemporaryFolder()
    private val log = Transfers()
    private val ft by lazy { FileTransfer({ tmp.root }, {}, log) }
    private val pc = "pc"
    private val other = "other pc"

    @Before fun connect() {
        ft.tracker.peer(pc)
        ft.tracker.peer(other)
    }

    private fun ask(type: String, msg: JSONObject, who: Any = pc): JSONObject {
        val (reply, sent) = ft.answer(who, type, msg)
        sent()
        return reply
    }

    private fun piece(path: String, text: String, offset: Int = 0, last: Boolean = true) = JSONObject()
        .put("path", path).put("offset", offset).put("last", last).put("data", Base64.getEncoder().encodeToString(text.toByteArray()))

    private fun batch(id: String, files: Int, bytes: Int, done: Int) =
        JSONObject().put("id", id).put("files", files).put("bytes", bytes).put("done", done)

    private fun file(rel: String) = File(tmp.root, rel)
    private fun only() = log.all.value.single()
    private fun waitFor(what: () -> Boolean) {
        val end = System.currentTimeMillis() + 5000
        while (!what()) { assertTrue("too long", System.currentTimeMillis() < end); Thread.sleep(5) }
    }

    @Test fun aBatchIsCountedAsOne() {
        ask("fs.write", piece("a.txt", "12345", last = false).put("size", 8).put("batch", batch("b", 3, 10, 0)))
        assertEquals(5, only().bytes)
        assertEquals(10L, only().totalBytes)
        ask("fs.write", piece("a.txt", "678", 5).put("size", 8).put("batch", batch("b", 3, 10, 0)))
        ask("fs.write", piece("empty.txt", "").put("size", 0).put("batch", batch("b", 3, 10, 8)))
        assertEquals(2, only().files)
        assertTrue(only().active)
        ask("fs.write", piece("c.txt", "90").put("size", 2).put("batch", batch("b", 3, 10, 8)))
        assertEquals(TransferPhase.Done, only().phase)
        assertEquals("12345678", file("a.txt").readText())
        assertEquals(0, file("empty.txt").length())
    }

    @Test fun anOlderPcStillCopiesWithoutTotals() {
        ask("fs.write", piece("a.txt", "123", last = false))
        assertNull(only().totalBytes)
        assertEquals(3, only().bytes)
        ask("fs.write", piece("a.txt", "45", 3))
        assertEquals(TransferPhase.Done, only().phase)
        assertEquals("12345", file("a.txt").readText())
    }

    @Test fun sendingToThePcKnowsTheSize() {
        file("big.bin").writeBytes(ByteArray(FileTransfer.CHUNK + 10))
        val first = ask("fs.read", JSONObject().put("path", "big.bin").put("offset", 0))
        assertFalse(first.getBoolean("eof"))
        assertEquals((FileTransfer.CHUNK + 10).toLong(), only().totalBytes)
        assertFalse(only().toPhone)
        ask("fs.read", JSONObject().put("path", "big.bin").put("offset", FileTransfer.CHUNK))
        assertEquals(TransferPhase.Done, only().phase)
    }

    @Test fun cancellingStopsTheCopyAndRemovesTheUnfinishedFile() {
        val b = batch("b", 2, 9, 0)
        ask("fs.write", piece("a.txt", "12345").put("batch", b))
        ask("fs.write", piece("b.txt", "12", last = false).put("batch", batch("b", 2, 9, 5)))
        ask("fs.write", piece("b.txt", "theirs", last = false).put("path", "c.txt"), other)
        val id = log.all.value.first { it.bytes == 7L }.id
        assertTrue(log.cancel(id))
        ft.cancel(id)
        waitFor { log[id]!!.phase == TransferPhase.Cancelled }
        waitFor { !file("b.txt.part").exists() }
        val reply = ask("fs.write", piece("b.txt", "34", 2).put("batch", batch("b", 2, 9, 5)))
        assertEquals(TransferTracker.CANCELLED, reply.getString("message"))
        assertFalse(file("b.txt").exists())
        assertEquals("what was whole stays", "12345", file("a.txt").readText())
        assertTrue("the other copy goes on", file("c.txt.part").exists())
        assertEquals(TransferPhase.Transferring, log.all.value.first { it.id != id }.phase)
    }

    @Test fun anOlderPcCanCopyTheSameFileAgainAfterACancel() {
        ask("fs.write", piece("a.txt", "12", last = false))
        ft.cancel(only().id)
        waitFor { !only().active }
        assertEquals("fs.error", ask("fs.write", piece("a.txt", "34", 2)).getString("type"))
        assertEquals("fs.ok", ask("fs.write", piece("a.txt", "1234")).getString("type"))
        assertEquals("1234", file("a.txt").readText())
    }

    @Test fun aLostConnectionFailsItsOwnCopiesOnly() {
        ask("fs.write", piece("a.txt", "12", last = false))
        ask("fs.write", piece("b.txt", "12", last = false), other)
        ft.closed(pc)
        assertEquals(1, log.all.value.count { it.phase == TransferPhase.Failed })
        waitFor { !file("a.txt.part").exists() }
        assertTrue(file("b.txt.part").exists())
    }

    @Test fun aReconnectedPcKeepsWhatItStartedAnew() {
        ask("fs.write", piece("a.txt", "12", last = false))
        ask("fs.write", piece("a.txt", "12", last = false), other) // the same PC, on its next connection
        ft.closed(pc)
        Thread.sleep(50)
        ask("fs.write", piece("a.txt", "34", 2), other)
        assertEquals("1234", file("a.txt").readText())
    }

    @Test fun aFileThatArrivesShortIsRefused() {
        val reply = ask("fs.write", piece("a.txt", "123").put("size", 10))
        assertEquals("fs.error", reply.getString("type"))
        assertEquals(TransferPhase.Failed, only().phase)
        assertEquals("nothing is left", 0, tmp.root.listFiles()!!.size)
    }

    @Test fun aFileThatCannotFitIsRefusedBeforeItStarts() {
        val reply = ask("fs.write", piece("a.txt", "123", last = false).put("size", Long.MAX_VALUE))
        assertTrue(reply.getString("message").contains("free space"))
        assertEquals(0, tmp.root.listFiles()!!.size)
    }

    @Test fun aFailedReplaceKeepsTheOldFile() {
        val old = file("Documents/My Briefcase/a.txt").apply { parentFile!!.mkdirs(); writeText("old") }
        val msg = piece("Documents/My Briefcase/a.txt", "new").put("briefcase", true).put("replace", true)
            .put("expect", JSONObject().put("kind", "absent"))
        assertTrue(ask("fs.write", msg).getString("message").startsWith("STALE"))
        assertEquals("old", old.readText())
        assertEquals(listOf("a.txt"), old.parentFile!!.list()!!.toList())
    }

    @Test fun anApkIsReceivedNotInstalled() {
        ask("fs.write", piece("Download.apk", "PK"))
        assertTrue(only().result.contains("not installed"))
    }

    // ------------------------------------------------------------------ My Briefcase

    private fun news(phase: String, run: String = "p1", vararg more: Pair<String, Any>) =
        JSONObject().put("id", run).put("phase", phase).also { j -> more.forEach { (k, v) -> j.put(k, v) } }

    @Test fun thePcSaysHowASyncGoes() {
        ft.report(pc, news("scan"))
        assertEquals(TransferPhase.Preparing, only().phase)
        ft.report(pc, news("copy", "p1", "bytes" to 50, "totalBytes" to 200, "files" to 1, "totalFiles" to 4, "name" to "x/a.txt", "to" to "pc"))
        assertEquals(0.25f, only().fraction!!, 0.001f)
        assertFalse(only().toPhone)
        // Its own files passing by aren't a second operation.
        file("Documents/My Briefcase").mkdirs()
        ask("fs.write", piece("Documents/My Briefcase/b.txt", "b").put("briefcase", true).put("replace", true).put("expect", JSONObject().put("kind", "absent")))
        assertEquals(1, log.all.value.size)
        ft.report(pc, news("done", "p1", "files" to 4, "conflicts" to 1))
        assertEquals(TransferPhase.Done, only().phase)
        assertTrue(only().result.contains("both sides"))
        ft.report(pc, news("copy")) // late
        assertEquals(TransferPhase.Done, only().phase)
        ft.report(pc, news("scan", "p2"))
        assertTrue(only().active)
        assertEquals(0, only().bytes)
    }

    @Test fun nonsenseInAReportIsHarmless() {
        ft.report(pc, news("copy", "p1", "bytes" to -5, "totalBytes" to "many", "files" to -1, "name" to "n".repeat(5000)))
        assertEquals(0, only().bytes)
        assertNull(only().totalBytes)
        assertTrue(only().name.length <= 300)
        ft.report(pc, news("dance"))
        assertTrue(only().active)
    }

    @Test fun anUnfinishedSyncIsNeverCalledUpToDate() {
        ft.report(pc, news("copy", "p1", "bytes" to 200, "totalBytes" to 200))
        ft.closed(pc)
        assertEquals(TransferPhase.Failed, only().phase)
        ft.report(other, news("cancelled", "q"))
        assertEquals(TransferPhase.Cancelled, log.all.value.last().phase)
        assertFalse(log.all.value.any { it.result.contains("up to date") })
    }

    @Test fun anOlderPcAppsSyncShowsItsFiles() {
        file("Documents/My Briefcase").mkdirs()
        fun scan() = ask("fs.scan", JSONObject().put("path", FileTransfer.BRIEFCASE_REL).put("briefcase", true))
        fun put(name: String, last: Boolean) = ask("fs.write", piece("Documents/My Briefcase/$name", "12", last = last)
            .put("briefcase", true).put("replace", true).put("expect", JSONObject().put("kind", "absent")))
        scan()
        assertEquals("a check isn't worth a word", 0, log.all.value.size)
        put("a.txt", true)
        put("b.txt", true)
        assertEquals(2, only().files)
        assertNull(only().totalBytes)
        assertFalse(only().canCancel)
        scan()
        assertEquals(TransferPhase.Done, only().phase)
        put("c.txt", false)
        scan()
        assertEquals(TransferPhase.Failed, only().phase)
    }
}
