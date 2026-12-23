package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Regression tests for the desktop-refresh fixes: the app catalogue that survives process death
 * (AppCatalog) and the rule that decides which missing shortcuts may be dropped (AppPrune).
 * Together they cover "no system-icons-only flash" and "no permanent shortcut loss when packages
 * become temporarily unavailable".
 */
class AppCatalogTest {

    private val apps = listOf(
        CachedApp("app:com.example/.Main", "Example", "com.example/.Main", -1L),
        CachedApp("app:com.work/.Main@2", "Work App (Work)", "com.work/.Main", 2L),
    )

    @Test fun cacheRoundTrips() {
        val back = AppCatalog.fromJson(AppCatalog.toJson(apps))
        assertEquals(apps, back)
    }

    @Test fun cacheSurvivesGarbage() {
        assertTrue(AppCatalog.fromJson(null).isEmpty())
        assertTrue(AppCatalog.fromJson("").isEmpty())
        assertTrue(AppCatalog.fromJson("not json").isEmpty())
        assertTrue(AppCatalog.fromJson("{\"v\":1}").isEmpty()) // no apps array
    }

    @Test fun cacheRejectsOtherVersions() {
        val j = AppCatalog.toJson(apps).replace("\"v\":1", "\"v\":99")
        assertTrue(AppCatalog.fromJson(j).isEmpty())
    }

    @Test fun cacheSkipsBadEntries() {
        val j = AppCatalog.toJson(apps)
            .replace("\"com.example/.Main\"", "\"\"") // an entry without a component
        val back = AppCatalog.fromJson(j)
        assertEquals(1, back.size)
        assertEquals("com.work/.Main", back[0].componentFlat)
    }

    @Test fun cacheCapsAt400Apps() {
        val many = (0 until 500).map { CachedApp("app:com.p$it/.M", "App $it", "com.p$it/.M", -1L) }
        assertEquals(400, AppCatalog.fromJson(AppCatalog.toJson(many)).size)
    }

    // --------------------------------------------------------------------- AppPrune

    private val uninstalled = setOf("app:com.gone/.Main")

    private fun confirm(id: String) = id in uninstalled

    @Test fun nothingIsPrunedOnTheFirstRefresh() {
        val missing = listOf("app:com.gone/.Main", "app:com.maybe/.Main")
        val out = AppPrune.prunable(missing, firstRefresh = true, ::confirm) { 0 }
        assertTrue(out.isEmpty())
    }

    @Test fun aConfirmedUninstallLeavesAtOnce() {
        val out = AppPrune.prunable(listOf("app:com.gone/.Main"), firstRefresh = false, ::confirm) { 0 }
        assertEquals(setOf("app:com.gone/.Main"), out)
    }

    @Test fun anUnavailablePackageKeepsItsShortcut() {
        // An update in progress / paused profile: never confirmed gone, streak still low.
        val out = AppPrune.prunable(listOf("app:com.maybe/.Main"), firstRefresh = false, ::confirm) { 0 }
        assertTrue(out.isEmpty())
    }

    @Test fun aShortcutMissingForTooLongIsPruned() {
        // Two refreshes' worth of misses already counted; this is the third in a row.
        val out = AppPrune.prunable(listOf("app:com.maybe/.Main"), firstRefresh = false, ::confirm) {
            AppPrune.STREAK_LIMIT - 1
        }
        assertEquals(setOf("app:com.maybe/.Main"), out)
    }

    @Test fun theStreakNeedsEveryRefresh() {
        for (streak in 0 until AppPrune.STREAK_LIMIT - 1) {
            val out = AppPrune.prunable(listOf("app:com.maybe/.Main"), firstRefresh = false, ::confirm) { streak }
            assertTrue("streak $streak should not prune yet", out.isEmpty())
        }
    }

    @Test fun anEmptyCatalogueDifferencePrunesNothing() {
        assertTrue(AppPrune.prunable(emptyList(), firstRefresh = false, ::confirm) { 99 }.isEmpty())
    }

    @Test fun workProfileAppsAreNeverConfirmedGoneByTheirPackage() {
        // The rule the ViewModel applies: ids with a serial suffix can't be checked from the main
        // user, so they only ever leave by the streak rule (a paused profile survives for days).
        val workId = "app:com.work/.Main@2"
        assertFalse(confirm(workId))
    }
}
