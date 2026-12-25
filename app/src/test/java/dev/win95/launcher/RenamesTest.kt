package dev.win95.launcher

import dev.win95.launcher.Renames.Result
import dev.win95.launcher.bridge.FileTransfer
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Runs on both kinds of filesystem: Windows ignores capitals, Linux (CI) doesn't. */
class RenamesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(name: String, text: String = "x") = File(tmp.root, name).apply { writeText(text) }
    private fun names() = tmp.root.list()!!.sorted()
    private val ignoresCapitals: Boolean by lazy {
        val probe = file("probe")
        File(tmp.root, "PROBE").exists().also { probe.delete() }
    }

    @Test fun onlyCapitalsChange() {
        assertEquals(Result.Done, Renames.rename(file("notes.txt", "hello"), "Notes.txt"))
        assertEquals(listOf("Notes.txt"), names())
        assertEquals("hello", File(tmp.root, "Notes.txt").readText())
    }

    @Test fun folderKeepsItsContents() {
        File(tmp.root, "music/sub").mkdirs()
        File(tmp.root, "music/sub/a.txt").writeText("a")
        assertEquals(Result.Done, Renames.rename(File(tmp.root, "music"), "Music"))
        assertEquals(listOf("Music"), names())
        assertEquals("a", File(tmp.root, "Music/sub/a.txt").readText())
    }

    @Test fun anotherFileIsNeverOverwritten() {
        val a = file("a.txt", "a")
        file("b.txt", "b")
        assertEquals(Result.Taken, Renames.rename(a, "b.txt"))
        assertEquals("a", a.readText())
        assertEquals("b", File(tmp.root, "b.txt").readText())
    }

    @Test fun aDifferentFileWithOtherCapitalsIsAConflict() {
        assumeTrue("needs a filesystem that tells capitals apart", !ignoresCapitals)
        val a = file("a.txt", "small")
        file("A.txt", "capital")
        assertEquals(Result.Taken, Renames.rename(a, "A.txt"))
        assertEquals("small", a.readText())
        assertEquals("capital", File(tmp.root, "A.txt").readText())
        // Two names of one file (hard links) are still two entries.
        java.nio.file.Files.createLink(File(tmp.root, "B.txt").toPath(), file("b.txt").toPath())
        assertEquals(Result.Taken, Renames.rename(File(tmp.root, "b.txt"), "B.txt"))
    }

    /** Says yes to changing only the capitals but doesn't do it, as some Android storage does. */
    private fun lazy(real: (File, File) -> Boolean = File::renameTo) = { a: File, b: File ->
        if (a.name.equals(b.name, ignoreCase = true)) true else real(a, b)
    }

    @Test fun goesThroughAnotherNameWhenTheFilesystemIgnoresTheRename() {
        assertEquals(Result.Done, Renames.rename(file("notes.txt", "hello"), "Notes.txt", lazy()))
        assertEquals(listOf("Notes.txt"), names())
        assertEquals("hello", File(tmp.root, "Notes.txt").readText())
    }

    @Test fun theOldNameComesBackWhenTheSecondStepFails() {
        val move = lazy { a, b -> if (b.name == "Notes.txt") false else a.renameTo(b) }
        assertEquals(Result.Failed, Renames.rename(file("notes.txt", "hello"), "Notes.txt", move))
        assertEquals(listOf("notes.txt"), names())
        assertEquals("hello", File(tmp.root, "notes.txt").readText())
    }

    @Test fun aFailedFirstStepChangesNothing() {
        assertEquals(Result.Failed, Renames.rename(file("notes.txt", "hello"), "Notes.txt") { _, _ -> false })
        assertEquals(listOf("notes.txt"), names())
    }

    @Test fun anExistingStepFileIsLeftAlone() {
        file("notes.txt" + Renames.STEP_SUFFIX, "someone else's")
        assertEquals(Result.Failed, Renames.rename(file("notes.txt", "hello"), "Notes.txt", lazy()))
        assertEquals("hello", File(tmp.root, "notes.txt").readText())
        assertEquals("someone else's", File(tmp.root, "notes.txt" + Renames.STEP_SUFFIX).readText())
    }

    @Test fun theBriefcaseKnowsTheStepName() = assertEquals(FileTransfer.BACKUP_SUFFIX, Renames.STEP_SUFFIX)
}
