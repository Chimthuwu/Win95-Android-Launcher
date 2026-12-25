package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class OneUpdateTest {
    private val updates = OneUpdate()
    private val log: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun run(
        name: String = "",
        cancelled: () -> Boolean = { false },
        download: () -> String = { "apk" },
        check: (String) -> Unit = {},
        install: (String) -> Unit = {},
        cleanUp: () -> Unit = {},
    ) = updates.run(
        cancelled,
        { log += "download$name"; download() },
        { log += "check$name"; check(it) },
        { log += "install$name"; install(it) },
        { log += "clean$name"; cleanUp() },
    )

    private val whole = listOf("download", "check", "install", "clean")

    /** The next update must work as if nothing had happened. */
    private fun nextOneWorks() {
        log.clear()
        assertTrue(run())
        assertEquals(whole, log)
    }

    @Test fun aSecondRequestDoesNothingDuringAnyStep() {
        val pool = Executors.newSingleThreadExecutor()
        try {
            for (step in whole) {
                log.clear()
                val reached = CountDownLatch(1)
                val goOn = CountDownLatch(1)
                fun hold(at: String) {
                    if (at != step) return
                    reached.countDown()
                    check(goOn.await(10, TimeUnit.SECONDS))
                }
                val first = pool.submit<Boolean> {
                    run(download = { hold("download"); "apk" }, check = { hold("check") }, install = { hold("install") }, cleanUp = { hold("clean") })
                }
                assertTrue(reached.await(10, TimeUnit.SECONDS))
                assertFalse("second one during $step", run(name = " 2"))
                goOn.countDown()
                assertTrue(first.get(10, TimeUnit.SECONDS))
                assertEquals(whole, log)
                nextOneWorks()
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun manyAtOnceInstallOnceAndOnlyWhatWasChecked() {
        val n = 16
        val pool = Executors.newFixedThreadPool(n)
        try {
            repeat(50) {
                log.clear()
                val answered = CountDownLatch(n - 1)
                val start = CountDownLatch(1)
                val number = AtomicInteger()
                val checked = Collections.synchronizedSet(mutableSetOf<String>())
                val installed: MutableList<String> = Collections.synchronizedList(mutableListOf())
                val all = (1..n).map {
                    pool.submit<Boolean> {
                        start.await()
                        val ran = run(
                            // The one that got in holds on until all the others have been turned away.
                            download = { check(answered.await(10, TimeUnit.SECONDS)); "apk ${number.incrementAndGet()}" },
                            check = { checked += it },
                            install = { assertTrue(it in checked); installed += it },
                        )
                        if (!ran) answered.countDown()
                        ran
                    }
                }
                start.countDown()
                assertEquals(1, all.count { it.get(20, TimeUnit.SECONDS) })
                assertEquals(listOf("apk 1"), installed)
                assertEquals(whole, log)
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun aFailedDownloadLetsTheNextOneIn() {
        assertThrows(IOException::class.java) { run(download = { throw IOException("lost") }) }
        assertEquals(listOf("download", "clean"), log)
        nextOneWorks()
    }

    @Test fun aRefusedFileIsNotInstalled() {
        assertThrows(UpdateDownload.Refused::class.java) { run(check = { throw UpdateDownload.Refused("no") }) }
        assertEquals(listOf("download", "check", "clean"), log)
        nextOneWorks()
    }

    @Test fun cancellingStopsBeforeTheInstaller() {
        assertThrows(UpdateDownload.Refused::class.java) { run(cancelled = { true }) }
        assertEquals(listOf("download", "check", "clean"), log)
        nextOneWorks()
    }

    @Test fun aFailedInstallOrCleanUpLetsTheNextOneIn() {
        assertThrows(IllegalStateException::class.java) { run(install = { error("installer") }) }
        assertEquals(whole, log)
        nextOneWorks()
        assertThrows(IllegalStateException::class.java) { run(cleanUp = { error("disk") }) }
        nextOneWorks()
    }
}
