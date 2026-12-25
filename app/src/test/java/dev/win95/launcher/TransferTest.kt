package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransferTest {
    private var clock = 1_000_000L
    private val log = Transfers { clock }

    private fun start(id: String = "files:1:a", total: Long? = 1000, files: Int? = 1) =
        log.begin(Transfer(id, TransferKind.Files, totalBytes = total, totalFiles = files, canCancel = true))

    private fun arrive(bytes: Long, id: String = "files:1:a", files: Int = 0) =
        log.update(id) { it.copy(phase = TransferPhase.Transferring, bytes = bytes, files = files) }

    @Test fun onlyAFinishedCopyIsFull() {
        start()
        arrive(500)
        assertEquals(0.5f, log["files:1:a"]!!.fraction!!, 0.001f)
        arrive(1000)
        assertTrue(log["files:1:a"]!!.fraction!! < 1f)
        log.update("files:1:a") { it.copy(phase = TransferPhase.Verifying) }
        assertTrue(log["files:1:a"]!!.fraction!! < 1f)
        log.finish("files:1:a", TransferPhase.Done, "ok")
        assertEquals(1f, log["files:1:a"]!!.fraction!!, 0f)
    }

    @Test fun unknownTotalsHaveNoFraction() {
        start(total = null)
        arrive(5000)
        assertNull(log["files:1:a"]!!.fraction)
        assertNull(log["files:1:a"]!!.secondsLeft(clock))
        assertNull(Transfer("x", TransferKind.Sync, totalBytes = 10).fraction) // still looking
    }

    @Test fun emptyFilesCountAsFiles() {
        start(total = 0, files = 4)
        arrive(0, files = 1)
        assertEquals(0.25f, log["files:1:a"]!!.fraction!!, 0.001f)
        arrive(0, files = 4)
        assertTrue(log["files:1:a"]!!.fraction!! < 1f)
    }

    @Test fun hugeCopies() {
        val tb = 3L shl 40
        start(total = tb, files = 50_000)
        arrive(tb / 3, files = 20_000)
        assertEquals(0.333f, log["files:1:a"]!!.fraction!!, 0.001f)
    }

    @Test fun repeatedAndLateNewsChangesNothing() {
        start()
        arrive(600)
        arrive(600)
        arrive(200)
        assertEquals(600, log["files:1:a"]!!.bytes)
        arrive(5000, files = 9)
        assertEquals(1000, log["files:1:a"]!!.bytes)
        assertEquals(1, log["files:1:a"]!!.files)
        log.finish("files:1:a", TransferPhase.Failed, "broken")
        arrive(1000)
        log.finish("files:1:a", TransferPhase.Done, "ok")
        assertEquals(TransferPhase.Failed, log["files:1:a"]!!.phase)
    }

    @Test fun timeLeftNeedsTimeAndMovement() {
        start(total = 100_000)
        arrive(0)
        clock += 1000; arrive(1000)
        assertNull("too early", log["files:1:a"]!!.secondsLeft(clock))
        repeat(4) { clock += 1000; arrive(log["files:1:a"]!!.bytes + 1000) }
        assertEquals(95L, log["files:1:a"]!!.secondsLeft(clock))
        clock += 6000
        assertNull("stuck", log["files:1:a"]!!.secondsLeft(clock))
        assertFalse(log["files:1:a"]!!.moving(clock))
        arrive(6000)
        assertNull("just moving again", log["files:1:a"]!!.secondsLeft(clock))
        assertTrue(log["files:1:a"]!!.moving(clock))
    }

    @Test fun wordsForTime() {
        assertEquals("A few seconds left", timeLeftWords(0))
        assertEquals("About 15 seconds left", timeLeftWords(12))
        assertEquals("About a minute left", timeLeftWords(61))
        assertEquals("About 2 minutes left", timeLeftWords(100))
        assertEquals("More than an hour left", timeLeftWords(4000))
    }

    @Test fun operationsAreIndependent() {
        start("files:1:a")
        start("files:2:b")
        arrive(300, "files:1:a")
        assertTrue(log.cancel("files:1:a"))
        assertFalse("twice", log.cancel("files:1:a"))
        assertEquals(0, log["files:2:b"]!!.bytes)
        assertFalse(log["files:2:b"]!!.cancelling)
        assertFalse("already running", start("files:2:b"))
    }

    @Test fun noCancellingAfterThePointOfNoReturn() {
        start("a")
        assertTrue(log.pointOfNoReturn("a"))
        assertFalse(log.cancel("a"))
        start("b")
        assertTrue(log.cancel("b"))
        assertFalse(log.pointOfNoReturn("b"))
    }

    @Test fun finishedOnesAreForgottenRunningOnesNot() {
        start("running")
        repeat(20) { start("f$it"); log.finish("f$it", TransferPhase.Done, "") }
        assertTrue(log["running"]!!.active)
        assertTrue(log.all.value.size <= 6)
    }

    @Test fun waitingSyncGoesOnUnderThePcsId() {
        log.begin(Transfer(Transfers.SYNC_WAITING, TransferKind.Sync, TransferPhase.Waiting))
        assertTrue(log.rename(Transfers.SYNC_WAITING, "sync:7"))
        assertNull(log[Transfers.SYNC_WAITING])
        assertEquals(TransferPhase.Waiting, log["sync:7"]!!.phase)
        assertFalse(log.rename(Transfers.SYNC_WAITING, "sync:8"))
    }

    @Test fun abandonedCopiesEnd() {
        start("files:1:a")
        log.begin(Transfer("sync:1", TransferKind.Sync))
        clock += 100_000
        log.expire()
        assertEquals(TransferPhase.Failed, log["files:1:a"]!!.phase)
        assertTrue("a phone can be hashing for minutes", log["sync:1"]!!.active)
    }

    @Test fun aSyncIsNotReadOutFileByFile() {
        val t = Transfer("sync:1", TransferKind.Sync, TransferPhase.Transferring, name = "a.txt")
        assertEquals(t.spoken, t.copy(name = "b.txt", bytes = 5, phase = TransferPhase.Verifying).spoken)
        assertEquals("over", t.copy(phase = TransferPhase.Done, result = "over").spoken)
    }

    @Test fun aReceivedAppIsNotCalledInstalled() {
        val t = Transfer("files:1:a", TransferKind.App, TransferPhase.Transferring, place = "Download")
        assertEquals("Receiving Application...", t.title)
        assertFalse(t.doing.contains("nstall"))
    }
}
