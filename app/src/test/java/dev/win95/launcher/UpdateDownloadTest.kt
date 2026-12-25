package dev.win95.launcher

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CyclicBarrier
import kotlin.concurrent.thread

private const val SITE = "https://site.example"
private const val APK_URL = "$SITE/win95-launcher.apk"

class UpdateDownloadTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(300_000) { (it * 31).toByte() }
    private val info = UpdateInfo(200, sha(bytes), bytes.size.toLong())

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it.toInt() and 0xff) }

    private class Reply(
        val code: Int = 200,
        val body: InputStream = ByteArrayInputStream(ByteArray(0)),
        val length: Long = -1,
        val location: String? = null,
    )

    private val visited = ArrayList<String>()

    /** A website that needs no network. */
    private fun http(now: () -> Long = { 0L }, site: (String) -> Reply) = UpdateDownload(now) { url ->
        synchronized(visited) { visited += url.toString() }
        val reply = site(url.toString())
        object : HttpURLConnection(url) {
            override fun connect() = Unit
            override fun disconnect() = Unit
            override fun usingProxy() = false
            override fun getResponseCode() = reply.code
            override fun getInputStream() = reply.body
            override fun getContentLengthLong() = reply.length
            override fun getHeaderField(name: String?) = if (name == "Location") reply.location else null
        }
    }

    private fun serving(b: ByteArray, length: Long = -1) = http { Reply(body = ByteArrayInputStream(b), length = length) }

    private fun leftovers() = tmp.root.listFiles()!!.map { it.name }

    private fun refused(http: UpdateDownload, info: UpdateInfo = this.info): String {
        val e = assertThrows(UpdateDownload.Refused::class.java) { http.apk(APK_URL, info, tmp.root) }
        assertEquals("nothing may stay behind", emptyList<String>(), leftovers())
        return e.message!!
    }

    @Test fun aCompleteDownloadArrives() {
        val seen = ArrayList<Long>()
        val apk = serving(bytes, bytes.size.toLong()).apk(APK_URL, info, tmp.root) { seen += it }
        assertArrayEquals(bytes, apk.readBytes())
        assertEquals(listOf(apk.name), leftovers())
        assertEquals(bytes.size.toLong(), seen.last())
        assertEquals(seen.sorted(), seen)
    }

    @Test fun changedBytesAreRefused() {
        refused(serving(bytes.copyOf().also { it[1234]++ }))
    }

    @Test fun aShortDownloadIsRefused() {
        refused(serving(bytes.copyOf(bytes.size - 1)))
        refused(serving(ByteArray(0)))
    }

    @Test fun tooManyBytesAreRefusedWithoutReadingThemAll() {
        var read = 0L
        val endless = object : InputStream() {
            override fun read() = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = len.also { read += it }
        }
        refused(http { Reply(body = endless) })
        assertTrue("read $read", read < bytes.size + 200_000)
    }

    @Test fun aWrongLengthIsRefusedBeforeReading() {
        val untouched = object : InputStream() {
            override fun read(): Int = throw AssertionError("read anyway")
        }
        refused(http { Reply(body = untouched, length = bytes.size + 1L) })
    }

    @Test fun anAbsurdSizeIsNotEvenAskedFor() {
        refused(serving(bytes), info.copy(size = UpdateDownload.MAX_APK + 1))
        assertTrue(visited.isEmpty())
    }

    @Test fun aLostConnectionLeavesNothingAndTheNextTryWorks() {
        val breaks = object : InputStream() {
            var left = 100_000
            override fun read() = throw IOException("reset")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) throw IOException("reset")
                return minOf(len, left).also { left -= it }
            }
        }
        assertThrows(IOException::class.java) { http { Reply(body = breaks) }.apk(APK_URL, info, tmp.root) }
        assertTrue(leftovers().isEmpty())
        assertArrayEquals(bytes, serving(bytes).apk(APK_URL, info, tmp.root).readBytes())
    }

    @Test fun stoppingAndDawdlingEndIt() {
        assertThrows(UpdateDownload.Refused::class.java) { serving(bytes).apk(APK_URL, info, tmp.root, cancelled = { true }) }
        var clock = 0L
        refused(http(now = { clock.also { clock += 10 * 60_000L } }) { Reply(body = ByteArrayInputStream(bytes)) })
        assertTrue(leftovers().isEmpty())
    }

    @Test fun twoDownloadsAtOnceDoNotMix() {
        val other = ByteArray(300_000) { (it * 7).toByte() }
        val start = CyclicBarrier(2)
        val got = arrayOfNulls<File>(2)
        listOf(bytes, other).mapIndexed { n, b ->
            thread {
                start.await()
                got[n] = serving(b).apk(APK_URL, UpdateInfo(200, sha(b), b.size.toLong()), tmp.root)
            }
        }.forEach { it.join() }
        assertArrayEquals(bytes, got[0]!!.readBytes())
        assertArrayEquals(other, got[1]!!.readBytes())
    }

    // --------------------------------------------------------------------- redirects

    @Test fun aRedirectOnTheSameSiteIsFollowed() {
        val http = http { if (it == APK_URL) Reply(302, location = "/files/a.apk") else Reply(body = ByteArrayInputStream(bytes)) }
        assertArrayEquals(bytes, http.apk(APK_URL, info, tmp.root).readBytes())
        assertEquals(listOf(APK_URL, "$SITE/files/a.apk"), visited)
    }

    @Test fun unsafeRedirectsAreNotVisited() {
        for (to in listOf("http://site.example/a.apk", "https://evil.example/a.apk", "https://site.example:8443/a.apk", "file:///etc/hosts", "nonsense://x")) {
            visited.clear()
            refused(http { Reply(302, location = to) })
            assertEquals(to, listOf(APK_URL), visited)
        }
        refused(http { Reply(302) })
    }

    @Test fun endlessRedirectsEnd() {
        refused(http { Reply(301, location = APK_URL) })
        assertTrue(visited.size <= 4)
    }

    @Test fun plainHttpIsRefused() {
        assertThrows(UpdateDownload.Refused::class.java) { serving(bytes).apk("http://site.example/a.apk", info, tmp.root) }
        assertTrue(visited.isEmpty())
    }

    @Test fun otherAnswersAreRefused() {
        for (code in listOf(204, 206, 404, 500)) refused(http { Reply(code, ByteArrayInputStream(bytes)) })
    }

    // --------------------------------------------------------------------- version.json

    @Test fun readsTheNewVersionFile() {
        val text = """{"versionCode":200,"versionName":"0.1.200","sha256":"${info.sha256}","size":${info.size}}"""
        assertEquals(info, serving(text.toByteArray()).info("$SITE/version.json"))
    }

    @Test fun theOldVersionFileTellsTheVersionButIsNoReasonToDownload() {
        val old = UpdateDownload.parse("""{"versionCode":134,"versionName":"0.1.134"}""")
        assertEquals(134, old.versionCode)
        refused(serving(bytes), old)
        refused(serving(bytes), old.copy(sha256 = info.sha256))
        refused(serving(bytes), info.copy(sha256 = "xyz"))
        assertTrue(visited.isEmpty())
    }

    @Test fun junkVersionFilesAreRefused() {
        for (junk in listOf("", "<html>", "{}", """{"versionCode":-3}""")) {
            assertThrows(junk, UpdateDownload.Refused::class.java) { UpdateDownload.parse(junk) }
        }
        assertThrows(UpdateDownload.Refused::class.java) { serving(ByteArray(1_000_000)).info("$SITE/version.json") }
    }

    // --------------------------------------------------------------------- what may be installed

    private val installed = ApkFacts("dev.win95.launcher", 134, setOf("key1"))
    private val update = installed.copy(versionCode = 200)
    private fun problem(apk: ApkFacts, from: ApkFacts = installed) = UpdateDownload.problem(apk, from, info)

    @Test fun aNewerApkWithTheSameKeyIsFine() = assertNull(problem(update))

    @Test fun anotherAppIsRefused() = assertNotNull(problem(update.copy(packageName = "com.evil")))

    @Test fun olderSameOrUnannouncedVersionsAreRefused() {
        for (code in listOf(1L, 133L, 134L, 199L, 201L)) assertNotNull("$code", problem(update.copy(versionCode = code)))
    }

    @Test fun anotherKeyIsRefused() {
        assertNotNull(problem(ApkFacts(update.packageName, 200, setOf("key2"))))
        assertNotNull(problem(ApkFacts(update.packageName, 200, emptySet())))
        assertNotNull(problem(ApkFacts(update.packageName, 200, emptySet()), ApkFacts(update.packageName, 134, emptySet())))
        assertNotNull(problem(ApkFacts(update.packageName, 200, setOf("key1", "key2"))))
    }

    @Test fun aKeyThatWasHandedOverIsFineButNotTheWayBack() {
        val rotated = ApkFacts(update.packageName, 200, setOf("key2"), setOf("key1", "key2"))
        assertNull(problem(rotated))
        assertNotNull(problem(update, from = rotated.copy(versionCode = 134)))
    }
}
