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

    private val main = "app:com.example/.Main"
    private val work = "app:com.example/.Main@10"
    private val reports = RemovalReports()

    private fun presence(id: String, probe: PackageProbe, profile: ProfileRead = ProfileRead.COMPLETE) =
        AppPrune.presence(id, profile, reports.removedNow(), reports.unavailableNow()) { probe }

    private fun pruned(id: String, probe: PackageProbe, profile: ProfileRead = ProfileRead.COMPLETE) =
        id in AppPrune.prunable(listOf(id), firstRefresh = false) { presence(it, probe, profile) }

    @Test fun idsNameTheirPackageAndProfile() {
        assertEquals("com.example", AppIds.packageKey(main))
        assertEquals("com.example@10", AppIds.packageKey(work))
        assertEquals(-1L, AppIds.serialOf(main))
        assertEquals(10L, AppIds.serialOf(work))
    }

    @Test fun nothingIsPrunedOnTheFirstRefresh() {
        val out = AppPrune.prunable(listOf(main), firstRefresh = true) { AppPresence.CONFIRMED_REMOVED }
        assertTrue(out.isEmpty())
    }

    @Test fun nothingMissingPrunesNothing() {
        assertTrue(AppPrune.prunable(emptyList(), firstRefresh = false) { AppPresence.CONFIRMED_REMOVED }.isEmpty())
    }

    @Test fun aConfirmedUninstallLeavesAtOnce() {
        reports.onRemoved("com.example")
        assertEquals(AppPresence.CONFIRMED_REMOVED, presence(main, PackageProbe.NOT_INSTALLED))
        assertTrue(pruned(main, PackageProbe.NOT_INSTALLED))
    }

    @Test fun noNumberOfMissesPrunesAnInstalledApp() {
        // Also what a disabled or hidden app looks like: installed, but without launcher activities.
        repeat(50) { assertFalse(pruned(main, PackageProbe.INSTALLED)) }
        repeat(50) { assertFalse(pruned(work, PackageProbe.INSTALLED)) }
    }

    @Test fun anUpdateThatDropsTheLauncherIconKeepsTheShortcut() {
        // The updated app still exists, but Android no longer lets this launcher see it.
        reports.onUnavailable("com.example")
        reports.onPresent("com.example")
        for (id in listOf(main, work)) repeat(50) {
            assertEquals(AppPresence.UNKNOWN, presence(id, PackageProbe.NOT_INSTALLED))
            assertFalse(pruned(id, PackageProbe.NOT_INSTALLED))
        }
    }

    @Test fun aRenamedLauncherActivityKeepsTheOldShortcut() {
        val renamed = "app:com.example/.NewMain"
        assertFalse(pruned(main, PackageProbe.INSTALLED))
        assertEquals(setOf(main), carried(listOf(main), fresh = setOf(renamed), placed = setOf(main), presence = AppPresence.PRESENT))
    }

    @Test fun aHiddenAppReportedAsRemovedStays() {
        // Android reports "removed" when a device policy hides an app; the probe still finds it.
        reports.onRemoved("com.example")
        reports.onRemoved("com.example@10")
        assertFalse(pruned(main, PackageProbe.INSTALLED))
        assertFalse(pruned(work, PackageProbe.INSTALLED))
    }

    @Test fun aFailedQueryIsNotAnUninstall() {
        reports.onRemoved("com.example@10")
        assertEquals(AppPresence.UNKNOWN, presence(main, PackageProbe.FAILED))
        assertFalse(pruned(main, PackageProbe.FAILED))
        assertFalse(pruned(work, PackageProbe.FAILED))
    }

    @Test fun pausedAndUnreachableProfilesKeepTheirShortcuts() {
        reports.onRemoved("com.example@10")
        for (state in listOf(ProfileRead.UNCERTAIN, ProfileRead.NO_PROFILE)) {
            val seen = AppPrune.presence(work, state, reports.removedNow(), emptySet()) {
                throw AssertionError("a profile in state $state must not be asked")
            }
            assertEquals(AppPresence.UNKNOWN, seen)
        }
    }

    @Test fun anActiveWorkProfileWithoutTheAppIsNotProof() {
        assertEquals(AppPresence.UNKNOWN, presence(work, PackageProbe.NOT_INSTALLED))
        repeat(50) { assertFalse(pruned(work, PackageProbe.NOT_INSTALLED)) }
    }

    @Test fun aReportedWorkRemovalLeavesOnlyThatProfile() {
        reports.onRemoved("com.example@10")
        assertTrue(pruned(work, PackageProbe.NOT_INSTALLED))
        assertFalse(pruned("app:com.example/.Main@11", PackageProbe.NOT_INSTALLED))
        assertFalse(pruned(main, PackageProbe.INSTALLED))
    }

    @Test fun aMainRemovalLeavesTheWorkCopy() {
        reports.onRemoved("com.example")
        assertTrue(pruned(main, PackageProbe.NOT_INSTALLED))
        assertFalse(pruned(work, PackageProbe.NOT_INSTALLED))
    }

    @Test fun aReplacedPackageKeepsItsShortcut() {
        reports.onUnavailable("com.example")
        reports.onUnavailable("com.example@10")
        assertFalse(pruned(main, PackageProbe.NOT_INSTALLED))
        assertFalse(pruned(work, PackageProbe.NOT_INSTALLED))
        reports.onPresent("com.example")
        reports.onPresent("com.example@10")
        assertFalse(pruned(main, PackageProbe.INSTALLED))
        assertFalse(pruned(work, PackageProbe.NOT_INSTALLED))
    }

    @Test fun reappearingCancelsAnEarlierRemoval() {
        reports.onRemoved("com.example@10")
        reports.onPresent("com.example@10")
        assertFalse(pruned(work, PackageProbe.NOT_INSTALLED))
    }

    // --------------------------------------------------------------------- incomplete catalogues

    private fun carried(
        previous: List<String>,
        fresh: Set<String> = emptySet(),
        placed: Set<String> = emptySet(),
        mainRead: ProfileRead = ProfileRead.COMPLETE,
        workRead: ProfileRead = ProfileRead.COMPLETE,
        presence: AppPresence = AppPresence.UNKNOWN,
    ) = AppPrune.carriedOver(previous, fresh, placed, { if (it < 0) mainRead else workRead }) { presence }

    @Test fun aFailedProfileKeepsAllItsEntriesAndOnlyThose() {
        assertEquals(setOf(work), carried(listOf(main, work), workRead = ProfileRead.UNCERTAIN))
        assertEquals(setOf(main), carried(listOf(main, work), mainRead = ProfileRead.UNCERTAIN))
    }

    @Test fun aCompleteReadKeepsOnlyPlacedEntries() {
        assertEquals(setOf(work), carried(listOf(main, work), placed = setOf(work)))
        assertEquals(setOf(work), carried(listOf(main, work), placed = setOf(work), workRead = ProfileRead.NO_PROFILE))
    }

    @Test fun aRemovedAppIsNotCarriedOver() {
        assertTrue(carried(listOf(main), placed = setOf(main), presence = AppPresence.CONFIRMED_REMOVED).isEmpty())
    }

    @Test fun aReappearingAppIsNotListedTwice() {
        assertTrue(carried(listOf(main), fresh = setOf(main), placed = setOf(main)).isEmpty())
    }
}
