package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** The layout file: all of a good one comes back, and nothing of a bad one gets in. */
class LayoutBackupTest {
    private val mail = "app:com.mail/com.mail.Main"
    private val game = "app:com.game/com.game.Main\$Alias"
    private val work = "app:com.mail/com.mail.Main@10"

    private val full = LayoutBackup(
        created = "2026-12-26",
        cols = 4,
        rows = 7,
        desktop = listOf(DesktopSlot(SYS_COMPUTER, 0, 0), DesktopSlot(mail, 3, 6), DesktopSlot(work, 1, 2), DesktopSlot("folder:ab12", -1, -1)),
        layouts = mapOf("9x3" to mapOf(SYS_COMPUTER to (8 to 2), mail to (0 to 0))),
        folders = listOf(DesktopFolder("folder:ab12", "Games", listOf(game), "games")),
        labels = mapOf(mail to "Post"),
        icons = mapOf(mail to "iVBORw0KGgo="),
        iconStyle = IconStyle.entries.last(),
        iconStyles = mapOf(work to IconStyle.entries.first()),
        iconScale = 1.25f,
        autoArrange = true,
        quickLaunch = listOf(mail, game),
        names = mapOf(game to "Game"),
    )

    private fun refused(text: String): String = try {
        LayoutBackup.read(text)
        fail("accepted: " + text.take(200))
        ""
    } catch (e: LayoutBackup.Unusable) {
        e.message!!
    }

    private fun changed(change: JSONObject.() -> Unit) = JSONObject(LayoutBackup.write(full)).apply(change).toString()
    private fun JSONObject.icon(i: Int): JSONObject = getJSONArray("desktop").getJSONObject(i)

    @Test fun everythingComesBack() = assertEquals(full, LayoutBackup.read(LayoutBackup.write(full)))

    @Test fun onlyLayoutKeysAreInTheFile() {
        val keys = JSONObject(LayoutBackup.write(full)).keys().asSequence().toSet()
        assertEquals(
            setOf("format", "v", "created", "grid", "desktop", "layouts", "folders", "labels", "icons", "iconStyle", "iconStyles", "iconScale", "autoArrange", "quickLaunch", "names"),
            keys,
        )
    }

    @Test fun programsThatAreNotInTheLayoutAreNotNamed() {
        val other = "app:com.secret/com.secret.Main"
        val text = LayoutBackup.write(
            full.copy(
                labels = full.labels + (other to "Hidden"), icons = full.icons + (other to "AAAA"),
                iconStyles = full.iconStyles + (other to IconStyle.Win95), names = full.names + (other to "Secret"),
                layouts = mapOf("9x3" to mapOf(other to (0 to 0))),
            )
        )
        assertFalse(text.contains("secret", ignoreCase = true))
        assertFalse(text.contains("Hidden"))
    }

    @Test fun smallInconsistenciesAreSettledWhenWriting() {
        val messy = full.copy(
            desktop = listOf(DesktopSlot(mail, 0, 0), DesktopSlot(SYS_BIN, 0, 0), DesktopSlot(work, 0, 40)),
            layouts = mapOf("9x3" to mapOf(mail to (1 to 1), SYS_BIN to (1 to 1)), "4x7" to mapOf(mail to (2 to 2)), "junk" to mapOf(mail to (0 to 0))),
        )
        val back = LayoutBackup.read(LayoutBackup.write(messy))
        assertEquals(listOf(DesktopSlot(mail, 0, 0), DesktopSlot(SYS_BIN, -1, -1), DesktopSlot(work, -1, -1), DesktopSlot("folder:ab12", -1, -1)), back.desktop)
        assertEquals(mapOf("9x3" to mapOf(mail to (1 to 1))), back.layouts)
    }

    @Test fun otherFilesAndVersionsAreRefused() {
        for (t in listOf("", "hello", "[]", "{}", "{\"format\":\"win95-launcher-layout\"", "[".repeat(50_000))) refused(t)
        refused(LauncherConfig().toJson().toString())
        assertTrue(refused(changed { put("v", 2) }).contains("newer"))
        refused(changed { put("v", 0) })
        refused(changed { put("v", "1") })
        assertTrue(refused(" ".repeat(LayoutBackup.MAX_BYTES + 1)).contains("too big"))
    }

    @Test fun aMissingPartIsRefused() {
        for (key in JSONObject(LayoutBackup.write(full)).keys().asSequence().toList()) refused(changed { remove(key) })
    }

    @Test fun badIdsAreRefused() {
        for (id in listOf("", "sys:nothing", "app:", "app:com.mail", "app:../../etc/passwd", "app:a b/c", "file:///sdcard/x", "cmd /c", "folder:", "folder:../x", "app:a/b@x", "app:a/" + "b".repeat(400)))
            refused(changed { icon(1).put("id", id) })
        refused(changed { icon(1).put("id", 7) })
        refused(changed { icon(1).put("id", SYS_COMPUTER) }) // twice
    }

    @Test fun badPlacesAreRefused() {
        for ((c, r) in listOf(4 to 0, 0 to 7, -1 to 0, -2 to -2, 0 to 0)) refused(changed { icon(1).put("col", c).put("row", r) })
        refused(changed { icon(1).put("col", 0.5) })
        refused(changed { icon(1).put("col", "1") })
        refused(changed { icon(1).put("col", 1e300) })
        for (g in listOf("0x5", "4x700", "-4x7", "4", "axb")) refused(changed { put("grid", g) })
        fun other(at: JSONArray) = changed { getJSONObject("layouts").getJSONObject("9x3").put(mail, at) }
        refused(other(JSONArray().put(8).put(2))) // taken
        refused(other(JSONArray().put(9).put(0)))
        refused(other(JSONArray().put(1)))
        refused(changed { getJSONObject("layouts").getJSONObject("9x3").put(SYS_BIN, JSONArray().put(1).put(1)) }) // not on the desktop
    }

    @Test fun foldersMustMatchTheDesktop() {
        refused(changed { put("folders", JSONArray()) }) // the desktop has one
        refused(changed { getJSONArray("desktop").remove(3) }) // a folder nobody can see
        refused(changed { getJSONArray("folders").let { it.put(it.get(0)) } })
        fun items(vararg ids: String) = changed { getJSONArray("folders").getJSONObject(0).put("items", JSONArray(ids.toList())) }
        refused(items("folder:ab12"))
        refused(items(game, game))
    }

    @Test fun badDetailsAreRefused() {
        refused(changed { getJSONObject("labels").put(mail, "x".repeat(61)) })
        refused(changed { getJSONObject("labels").put("app:not.here/x", "x") })
        refused(changed { getJSONObject("icons").put(mail, "x".repeat(130_000)) })
        refused(changed { getJSONObject("icons").put(mail, "abc=def=g") })
        refused(changed { put("iconScale", 40) })
        refused(changed { put("iconStyle", "Material") })
        refused(changed { put("autoArrange", "yes") })
        refused(changed { put("quickLaunch", JSONArray(List(13) { "app:a/b$it" })) })
    }

    @Test fun tooManyIconsAreRefused() {
        refused(changed { getJSONArray("desktop").let { a -> repeat(300) { a.put(JSONObject().put("id", "app:a/b$it").put("col", -1).put("row", -1)) } } })
        try {
            LayoutBackup.write(full.copy(desktop = List(301) { DesktopSlot("app:a/b$it", -1, -1) }))
            fail("made a file that can't be restored")
        } catch (_: LayoutBackup.Unusable) {
        }
    }

    @Test fun anotherGridKeepsEveryIconAndTheOriginal() {
        val b = full.copy(desktop = (0 until 28).map { DesktopSlot("app:a/b$it", it / 7, it % 7) }, layouts = emptyMap(), folders = emptyList(), quickLaunch = emptyList())
        val small = b.onGrid(3, 4)
        assertEquals("3x4", small.grid)
        assertEquals(b.desktop.map { it.id }, small.desktop.map { it.id })
        val seen = small.desktop.filter { it.col >= 0 }
        assertEquals(12, seen.size)
        assertEquals(12, seen.map { it.col to it.row }.toSet().size)
        assertTrue(seen.all { it.col < 3 && it.row < 4 })
        assertEquals("back on its own size", b.desktop, small.onGrid(4, 7).desktop)
    }

    @Test fun theOtherOrientationUsesItsOwnArrangement() {
        val wide = full.onGrid(9, 3)
        assertEquals(DesktopSlot(SYS_COMPUTER, 8, 2), wide.desktop.first { it.id == SYS_COMPUTER })
        assertEquals(DesktopSlot(mail, 0, 0), wide.desktop.first { it.id == mail })
        assertFalse(wide.layouts.containsKey("9x3"))
        assertEquals(3 to 6, wide.layouts.getValue("4x7")[mail])
    }

    @Test fun aWorkProgramFindsItsNewProfileButNeverYourOwn() {
        assertEquals("only the personal copy is here", full, full.matchWorkProfile(setOf(mail)))
        assertEquals("already here", full, full.matchWorkProfile(setOf(work)))
        assertEquals("two to choose from", full, full.matchWorkProfile(setOf("$mail@11", "$mail@12")))
        val moved = full.matchWorkProfile(setOf(mail, "$mail@11"))
        assertEquals(DesktopSlot("$mail@11", 1, 2), moved.desktop[2])
        assertEquals(DesktopSlot(mail, 3, 6), moved.desktop[1])
        assertEquals(setOf("$mail@11"), moved.iconStyles.keys)
    }
}
