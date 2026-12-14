package dev.win95.launcher.bridge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.security.MessageDigest

class BridgeSecurityTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun onlyAddressesAndTheAliasAreAccepted() {
        assertTrue(MiniWebSocketServer.hostAllowed("192.168.0.81:8095"))
        assertTrue(MiniWebSocketServer.hostAllowed("localhost:8095"))
        // A website's own name (DNS rebinding) must not get in.
        assertFalse(MiniWebSocketServer.hostAllowed("evil.example:8095"))
        assertFalse(MiniWebSocketServer.hostAllowed(null))
    }

    @Test fun otherSitesCantOpenTheSocket() {
        assertTrue(MiniWebSocketServer.originAllowed("http://192.168.0.81:8095", "192.168.0.81:8095"))
        assertTrue(MiniWebSocketServer.originAllowed(null, "192.168.0.81:8095")) // desktop app / no browser
        assertFalse(MiniWebSocketServer.originAllowed("https://evil.example", "192.168.0.81:8095"))
    }

    @Test fun lockoutIsPerDevice() {
        assertEquals("192.168.0.5", Bridge.remoteHost("/192.168.0.5:51234"))
        assertEquals("192.168.0.5", Bridge.remoteHost("phone.lan/192.168.0.5:51234"))
    }

    private val ft = FileTransfer(root = { tmp.root }, onChanged = {})

    @Test fun pathsStayInsideStorage() {
        val root = tmp.root.canonicalFile
        assertEquals(File(root, "Download"), ft.resolve(tmp.root, "Download"))
        assertEquals(root, ft.resolve(tmp.root, ""))
    }

    @Test(expected = IOException::class)
    fun dotDotIsRefused() {
        ft.resolve(tmp.root, "../outside")
    }

    @Test(expected = IOException::class)
    fun backslashDotDotIsRefused() {
        ft.resolve(tmp.root, "Download\\..\\..\\outside")
    }

    private fun briefcaseFile(rel: String): File {
        val f = File(tmp.root, "Documents/My Briefcase/$rel")
        f.parentFile!!.mkdirs()
        return f
    }

    @Test fun briefcasePathsStayInsideTheBriefcase() {
        val root = tmp.root.canonicalFile
        assertEquals(File(root, "Documents/My Briefcase").canonicalFile, ft.requireBriefcase(tmp.root, FileTransfer.BRIEFCASE_REL))
        assertEquals(File(root, "Documents/My Briefcase/a.txt").canonicalFile, ft.requireBriefcase(tmp.root, "Documents/My Briefcase/a.txt"))
        assertEquals(File(root, "Documents/My Briefcase").canonicalFile, ft.requireBriefcase(tmp.root, "Documents\\My Briefcase"))
    }

    @Test(expected = IOException::class)
    fun briefcaseSyncRefusesTheRestOfStorage() {
        ft.requireBriefcase(tmp.root, "Documents/Other.txt")
    }

    @Test(expected = IOException::class)
    fun briefcaseSyncRefusesDotDot() {
        ft.requireBriefcase(tmp.root, "Documents/My Briefcase/../../outside")
    }

    @Test fun scanListsTheBriefcaseRecursivelyWithHashes() {
        briefcaseFile("a/b.txt").writeText("hello")
        briefcaseFile(".hidden.txt").writeText("nope")
        briefcaseFile("draft.briefcase-part").writeText("half")
        val entries = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL).getJSONArray("entries")
        val byPath = (0 until entries.length()).associate { entries.getJSONObject(it).getString("path") to entries.getJSONObject(it) }
        assertEquals(setOf("a", "a/b.txt"), byPath.keys)
        assertTrue(byPath.getValue("a").getBoolean("dir"))
        val expect = MessageDigest.getInstance("SHA-256").digest("hello".toByteArray())
            .joinToString("") { "%02x".format(it) }
        assertEquals(expect, byPath.getValue("a/b.txt").getString("hash"))
        assertEquals(5L, byPath.getValue("a/b.txt").getLong("size"))
    }

    @Test fun scanCreatesAMissingBriefcase() {
        val scanned = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL)
        assertEquals(0, scanned.getJSONArray("entries").length())
        assertTrue(File(tmp.root, "Documents/My Briefcase").isDirectory)
    }

    @Test fun renameStaysInsideTheBriefcase() {
        briefcaseFile("a.txt").writeText("x")
        ft.rename(tmp.root, "Documents/My Briefcase/a.txt", "Documents/My Briefcase/b.txt", briefcase = true)
        assertTrue(File(tmp.root, "Documents/My Briefcase/b.txt").exists())
        assertFalse(File(tmp.root, "Documents/My Briefcase/a.txt").exists())
    }

    @Test(expected = IOException::class)
    fun renameOutOfTheBriefcaseIsRefused() {
        briefcaseFile("a.txt").writeText("x")
        try {
            ft.rename(tmp.root, "Documents/My Briefcase/a.txt", "Documents/Other.txt", briefcase = true)
        } finally {
            assertTrue(File(tmp.root, "Documents/My Briefcase/a.txt").exists())
        }
    }

    @Test(expected = IOException::class)
    fun renameOntoAnExistingFileIsRefused() {
        briefcaseFile("a.txt").writeText("x")
        briefcaseFile("b.txt").writeText("y")
        ft.rename(tmp.root, "Documents/My Briefcase/a.txt", "Documents/My Briefcase/b.txt", briefcase = true)
    }

    @Test fun scanReportsCompleteness() {
        briefcaseFile("a.txt").writeText("hello")
        val scanned = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
        assertTrue(scanned.getBoolean("complete"))
        assertEquals(0, scanned.getJSONArray("errors").length())
    }

    @Test(expected = IOException::class)
    fun briefcaseScanRefusesOutsideTheBriefcase() {
        ft.scan(tmp.root, "Documents/Other", briefcase = true)
    }

    @Test(expected = IOException::class)
    fun briefcaseReadRefusesOutsideTheBriefcase() {
        File(tmp.root, "Documents/secret.txt").apply { parentFile.mkdirs(); writeText("s") }
        ft.read(tmp.root, "Documents/secret.txt", 0, briefcase = true)
    }

    @Test(expected = IOException::class)
    fun briefcaseMkdirRefusesOutsideTheBriefcase() {
        ft.mkdir(tmp.root, "Documents/Other", briefcase = true)
    }

    @Test fun briefcaseMkdirIsIdempotent() {
        ft.mkdir(tmp.root, "Documents/My Briefcase/sub", briefcase = true)
        ft.mkdir(tmp.root, "Documents/My Briefcase/sub", briefcase = true)
        assertTrue(File(tmp.root, "Documents/My Briefcase/sub").isDirectory)
    }

    @Test(expected = IOException::class)
    fun briefcaseDeleteRefusesOutsideTheBriefcase() {
        File(tmp.root, "Documents/secret.txt").apply { parentFile.mkdirs(); writeText("s") }
        try {
            ft.delete(tmp.root, "Documents/secret.txt", briefcase = true)
        } finally {
            assertTrue(File(tmp.root, "Documents/secret.txt").exists())
        }
    }

    @Test(expected = IOException::class)
    fun briefcaseDeleteRefusesTheBriefcaseItself() {
        briefcaseFile("a.txt").writeText("x")
        ft.delete(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
    }

    @Test fun backslashAndDrivePathsStayInsideOrAreRefused() {
        assertEquals(
            File(tmp.root, "Documents/My Briefcase/a.txt").canonicalFile,
            ft.requireBriefcase(tmp.root, "Documents\\My Briefcase\\a.txt"),
        )
        try {
            ft.requireBriefcase(tmp.root, "Documents\\My Briefcase\\..\\..\\outside")
            throw AssertionError("backslash traversal accepted")
        } catch (expected: IOException) {
            // refused
        }
        try {
            ft.requireBriefcase(tmp.root, "C:\\outside")
            throw AssertionError("drive path accepted")
        } catch (expected: IOException) {
            // refused
        }
    }

    @Test fun metadataPreservingEditIsFoundAfterInvalidation() {
        val f = briefcaseFile("a.txt")
        f.writeText("hello")
        fun scannedHash() = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
            .getJSONArray("entries").let { arr -> (0 until arr.length()).map { arr.getJSONObject(it) }.first { it.getString("path") == "a.txt" }.getString("hash") }
        val before = scannedHash()
        val mtime = f.lastModified()
        f.writeText("HELLO") // same size…
        f.setLastModified(mtime) // …and the same mtime back
        assertEquals(before, scannedHash()) // the size+mtime cache cannot see this edit
        ft.invalidateHash(tmp.root, "a.txt") // …but the folder watcher's invalidation can
        assertFalse(before == scannedHash())
    }

    @Test fun subnets() {
        assertEquals("192.168.0.0/24", BridgeGuard.subnetOf(byteArrayOf(192.toByte(), 168.toByte(), 0, 81), 24))
        assertEquals("10.1.0.0/16", BridgeGuard.subnetOf(byteArrayOf(10, 1, 2, 3), 16))
    }
}
