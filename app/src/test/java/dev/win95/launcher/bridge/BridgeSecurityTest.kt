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
        val scanned = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
        assertEquals(0, scanned.getJSONArray("entries").length())
        assertTrue(File(tmp.root, "Documents/My Briefcase").isDirectory)
    }

    @Test(expected = IOException::class)
    fun scanOutsideBriefcaseDoesNotCreateFolders() {
        ft.scan(tmp.root, "Documents/Other")
    }

    /** Windows lets only administrators and developer mode make links: then, and only there, the test is skipped. */
    private fun symlink(link: File, to: File) {
        try {
            java.nio.file.Files.createSymbolicLink(link.toPath(), to.toPath())
        } catch (e: java.nio.file.FileSystemException) {
            if (File.separatorChar == '\\') org.junit.Assume.assumeNoException("this Windows account can't make symbolic links", e)
            throw e
        }
    }

    @Test fun scanRefusesSymlinksAndReportsIncomplete() {
        briefcaseFile("real.txt").writeText("hello")
        symlink(File(tmp.root, "Documents/My Briefcase/link"), File(tmp.root, "Documents"))
        val scanned = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
        assertFalse(scanned.getBoolean("complete"))
        val paths = (0 until scanned.getJSONArray("entries").length())
            .map { scanned.getJSONArray("entries").getJSONObject(it).getString("path") }
        assertEquals(listOf("real.txt"), paths) // the link is neither followed nor listed
    }

    @Test fun scanRestoresAStrandedBackup() {
        // A commit interrupted between its two renames leaves only the backup.
        val backup = briefcaseFile("a.txt.briefcase-backup")
        backup.writeText("previous version")
        ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true)
        assertEquals("previous version", File(tmp.root, "Documents/My Briefcase/a.txt").readText())
        assertFalse(backup.exists())
    }

    @Test(expected = IOException::class)
    fun replaceWithoutBriefcaseIsRefused() {
        ft.write(tmp.root, "Documents/a.txt", 0, "", true, replace = true, briefcase = false)
    }

    @Test fun listHidesStagingFiles() {
        briefcaseFile("keep.txt").writeText("x")
        briefcaseFile("up.briefcase-part").writeText("half")
        briefcaseFile("old.briefcase-backup").writeText("prev")
        val entries = ft.list(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true).getJSONArray("entries")
        val names = (0 until entries.length()).map { entries.getJSONObject(it).getString("name") }
        assertEquals(listOf("keep.txt"), names)
    }

    @Test fun renameStaysInsideTheBriefcase() {
        val f = briefcaseFile("a.txt"); f.writeText("x")
        ft.rename(tmp.root, "Documents/My Briefcase/a.txt", "Documents/My Briefcase/b.txt", briefcase = true, expectSrc = fileExpect(f))
        assertTrue(File(tmp.root, "Documents/My Briefcase/b.txt").exists())
        assertFalse(File(tmp.root, "Documents/My Briefcase/a.txt").exists())
    }

    @Test fun renameCanChangeOnlyTheCapitals() {
        val dir = File(tmp.root, "Documents/My Briefcase")
        val f = briefcaseFile("docs/notes.txt"); f.writeText("x")
        val done = ft.rename(tmp.root, "Documents/My Briefcase/docs/notes.txt", "Documents/My Briefcase/docs/Notes.txt", briefcase = true, expectSrc = fileExpect(f))
        assertEquals("Documents/My Briefcase/docs/Notes.txt", done.getString("path"))
        assertEquals(listOf("Notes.txt"), File(dir, "docs").list()!!.toList())
        ft.rename(tmp.root, "Documents/My Briefcase/docs", "Documents/My Briefcase/Docs")
        val entries = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true).getJSONArray("entries")
        assertEquals(listOf("Docs", "Docs/Notes.txt"), (0 until entries.length()).map { entries.getJSONObject(it).getString("path") })
    }

    @Test fun capitalsDontGetARenameOutOfTheBriefcase() {
        val f = briefcaseFile("a.txt"); f.writeText("x")
        for (to in listOf("Documents/A.txt", "Documents/My Briefcase/../A.txt")) {
            org.junit.Assert.assertThrows(IOException::class.java) {
                ft.rename(tmp.root, "Documents/My Briefcase/a.txt", to, briefcase = true, expectSrc = fileExpect(f))
            }
        }
        assertEquals(listOf("a.txt"), File(tmp.root, "Documents/My Briefcase").list()!!.toList())
    }

    @Test fun scanPutsBackAnInterruptedRename() {
        briefcaseFile("music.briefcase-backup/a.txt").writeText("a")
        val entries = ft.scan(tmp.root, FileTransfer.BRIEFCASE_REL, briefcase = true).getJSONArray("entries")
        assertEquals(listOf("music", "music/a.txt"), (0 until entries.length()).map { entries.getJSONObject(it).getString("path") })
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

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fileExpect(f: File) = org.json.JSONObject()
        .put("kind", "file").put("hash", sha256Hex(f.readBytes())).put("size", f.length()).put("mtime", f.lastModified())

    @Test fun briefcaseDeleteWithMatchingExpectationRecycles() {
        val f = briefcaseFile("a.txt"); f.writeText("hello")
        ft.delete(tmp.root, "Documents/My Briefcase/a.txt", briefcase = true, expect = fileExpect(f))
        assertFalse(f.exists()) // recycled, not in the briefcase any more
    }

    @Test fun briefcaseDeleteWithStaleExpectationPreservesNewerContent() {
        val f = briefcaseFile("a.txt"); f.writeText("hello")
        val expect = fileExpect(f)
        f.writeText("edited after the scan!") // same path, newer content
        try {
            ft.delete(tmp.root, "Documents/My Briefcase/a.txt", briefcase = true, expect = expect)
            throw AssertionError("stale delete was accepted")
        } catch (expected: IOException) {
            assertEquals("STALE: a.txt changed while syncing", expected.message)
        }
        assertEquals("edited after the scan!", f.readText())
    }

    @Test fun briefcaseDeleteWithoutExpectationIsRefused() {
        val f = briefcaseFile("a.txt"); f.writeText("hello")
        try {
            ft.delete(tmp.root, "Documents/My Briefcase/a.txt", briefcase = true)
            throw AssertionError("unconditional briefcase delete was accepted")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.startsWith("STALE:"))
        }
        assertTrue(f.exists())
    }

    @Test fun briefcaseDeleteOfAbsentFileIsAlreadySatisfied() {
        val f = briefcaseFile("a.txt"); f.writeText("hello")
        val expect = fileExpect(f)
        f.delete() // a parent replacement earlier in the pass already removed it
        ft.delete(tmp.root, "Documents/My Briefcase/a.txt", briefcase = true, expect = expect) // no throw
    }

    @Test fun briefcaseRenameWithStaleSourceIsRefused() {
        val f = briefcaseFile("a.txt"); f.writeText("hello")
        val expect = fileExpect(f)
        f.writeText("changed!")
        try {
            ft.rename(tmp.root, "Documents/My Briefcase/a.txt", "Documents/My Briefcase/b.txt", briefcase = true, expectSrc = expect)
            throw AssertionError("stale rename was accepted")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.startsWith("STALE:"))
        }
        assertEquals("changed!", f.readText())
        assertFalse(File(tmp.root, "Documents/My Briefcase/b.txt").exists())
    }

    @Test fun briefcaseDirDeleteValidatesFingerprint() {
        val dir = File(tmp.root, "Documents/My Briefcase/thing")
        File(dir, "inner.txt").apply { parentFile.mkdirs(); writeText("inner") }
        fun fingerprintOf(): String {
            val lines = dir.walkTopDown().filter { it != dir }
                .map { val rel = it.relativeTo(dir).path.replace(File.separatorChar, '/')
                    "$rel:${if (it.isDirectory) "dir:0" else "${sha256Hex(it.readBytes())}:${it.length()}"}" }
                .sorted()
            return sha256Hex(lines.joinToString("\n").toByteArray())
        }
        val good = org.json.JSONObject().put("kind", "dir").put("fingerprint", fingerprintOf())
        File(dir, "inner.txt").writeText("tampered after scan")
        try {
            ft.delete(tmp.root, "Documents/My Briefcase/thing", briefcase = true, expect = good)
            throw AssertionError("stale dir delete was accepted")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.startsWith("STALE:"))
        }
        assertEquals("tampered after scan", File(dir, "inner.txt").readText())
        // And the fresh fingerprint deletes cleanly.
        val fresh = org.json.JSONObject().put("kind", "dir").put("fingerprint", fingerprintOf())
        ft.delete(tmp.root, "Documents/My Briefcase/thing", briefcase = true, expect = fresh)
        assertFalse(dir.exists())
    }

    @Test fun validateExpectAbsentKind() {
        val missing = File(tmp.root, "Documents/My Briefcase/nope.txt")
        ft.validateExpect(missing, org.json.JSONObject().put("kind", "absent"))
        missing.parentFile.mkdirs(); missing.writeText("arrived")
        try {
            ft.validateExpect(missing, org.json.JSONObject().put("kind", "absent"))
            throw AssertionError("appeared file accepted as absent")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.startsWith("STALE:"))
        }
    }

    @Test fun subnets() {
        assertEquals("192.168.0.0/24", BridgeGuard.subnetOf(byteArrayOf(192.toByte(), 168.toByte(), 0, 81), 24))
        assertEquals("10.1.0.0/16", BridgeGuard.subnetOf(byteArrayOf(10, 1, 2, 3), 16))
    }
}
