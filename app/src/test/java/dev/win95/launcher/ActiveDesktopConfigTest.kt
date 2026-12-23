package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the Active Desktop panel's saved settings: which modules are on, in what
 * order (Active Desktop Properties), and the pinned/recent program lists. These must survive
 * process death and restart, and a bad or missing save must never lose the panel.
 */
class ActiveDesktopConfigTest {

    @Test
    fun `defaults are the five built-ins on and the extras off`() {
        val on = ActiveDesktopConfig.defaults().filter { it.enabled }.map { it.module }
        assertEquals(
            listOf(ActiveModule.QuickLaunch, ActiveModule.Recent, ActiveModule.MediaPlayer, ActiveModule.Notepad, ActiveModule.SysMon),
            on,
        )
        assertFalse(ActiveDesktopConfig.defaults().first { it.module == ActiveModule.Games }.enabled)
    }

    @Test
    fun `module order, ticks and collapse state round-trip`() {
        val states = listOf(
            ActiveModuleState(ActiveModule.SysMon, enabled = true, collapsed = false),
            ActiveModuleState(ActiveModule.Notepad, enabled = false, collapsed = false),
            ActiveModuleState(ActiveModule.Games, enabled = true, collapsed = true),
        )
        val back = ActiveDesktopConfig.modulesFromJson(ActiveDesktopConfig.modulesToJson(states))
        // The saved three keep their order and settings; the rest are appended in enum order.
        assertEquals(ActiveModule.SysMon, back[0].module)
        assertEquals(ActiveModule.Notepad, back[1].module)
        assertEquals(ActiveModule.Games, back[2].module)
        assertTrue(back[2].collapsed)
        assertFalse(back[1].enabled)
        assertEquals(ActiveModule.entries.size, back.size)
        // Appended modules come in with their own defaults (the built-ins ticked, extras not).
        val saved = states.map { it.module }.toSet()
        for (s in back) {
            if (s.module !in saved) {
                assertEquals(s.module.defaultOn, s.enabled)
                assertFalse(s.collapsed)
            }
        }
    }

    @Test
    fun `garbage or missing settings fall back to defaults`() {
        assertNull(ActiveDesktopConfig.modulesFromJson(null).firstOrNull { !it.enabled && it.module.defaultOn })
        assertEquals(ActiveDesktopConfig.defaults(), ActiveDesktopConfig.modulesFromJson("not json at all"))
        assertEquals(ActiveDesktopConfig.defaults(), ActiveDesktopConfig.modulesFromJson("[12345]"))
    }

    @Test
    fun `unknown module ids are dropped and new modules appear after an update`() {
        val json = """[{"id":"QuickLaunch","on":true},{"id":"WentAway","on":true},{"id":"Games","on":true}]"""
        val back = ActiveDesktopConfig.modulesFromJson(json)
        assertEquals(ActiveModule.QuickLaunch, back[0].module)
        assertEquals(ActiveModule.Games, back[1].module)
        assertTrue(back.none { it.module.name == "WentAway" })
        // Every real module is still present exactly once (new ones after an update included).
        assertEquals(ActiveModule.entries.map { it.name }.sorted(), back.map { it.module.name }.sorted())
    }

    @Test
    fun `pinned and recent id lists round-trip`() {
        val ids = listOf("app:com.example/.Main", "sys:computer", "app:com.work/.Main@2")
        assertEquals(ids, ActiveDesktopConfig.idsFromJson(ActiveDesktopConfig.idsToJson(ids)))
    }

    @Test
    fun `id lists ignore junk and unrelated entries`() {
        assertTrue(ActiveDesktopConfig.idsFromJson(null).isEmpty())
        assertTrue(ActiveDesktopConfig.idsFromJson("]").isEmpty())
        assertTrue(ActiveDesktopConfig.idsFromJson("""["folder:abc","app:com.example/.Main"]""") == listOf("app:com.example/.Main"))
    }
}
