package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * The parts of the app catalogue that survive process death, kept as plain strings so they can be
 * cached in SharedPreferences and unit-tested without Android. Icons are deliberately not cached:
 * they are decoded from the system during [dev.win95.launcher.LauncherViewModel.refreshApps], and
 * until then a cached app draws the bundled stand-in icon instead of nothing at all.
 */
data class CachedApp(
    val id: String,
    val label: String,
    /** ComponentName.flattenToString(), e.g. com.example.app/com.example.app.MainActivity. */
    val componentFlat: String,
    /** Work-profile serial, or -1 for your own apps. */
    val userSerial: Long,
)

object AppCatalog {
    const val VERSION = 1
    private const val MAX_APPS = 400

    fun toJson(entries: List<CachedApp>): String {
        val arr = JSONArray()
        for (a in entries.take(MAX_APPS)) {
            arr.put(
                JSONObject()
                    .put("id", a.id)
                    .put("label", a.label)
                    .put("component", a.componentFlat)
                    .put("user", a.userSerial)
            )
        }
        return JSONObject().put("v", VERSION).put("apps", arr).toString()
    }

    /** Lenient parse: anything malformed, too new or too old comes back as an empty cache. */
    fun fromJson(text: String?): List<CachedApp> {
        if (text.isNullOrEmpty()) return emptyList()
        return try {
            val j = JSONObject(text)
            if (j.optInt("v") != VERSION) return emptyList()
            val arr = j.optJSONArray("apps") ?: return emptyList()
            val out = ArrayList<CachedApp>(arr.length())
            for (n in 0 until minOf(arr.length(), MAX_APPS)) {
                val o = arr.optJSONObject(n) ?: continue
                val id = o.optString("id")
                val flat = o.optString("component")
                if (!id.startsWith("app:") || flat.isEmpty()) continue
                out.add(CachedApp(id, o.optString("label").ifEmpty { id }, flat, o.optLong("user", -1L)))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/**
 * Decides which missing shortcuts may be dropped from the desktop. The catalogue can come back
 * short for harmless reasons — an app being updated, a paused work profile, a slow PackageManager —
 * and treating that as an uninstall is what used to make shortcuts vanish for good. A shortcut
 * therefore only leaves when its package is confirmed gone, or when it has been missing
 * [STREAK_LIMIT] refreshes in a row (which in practice only happens once a real removal has
 * already been reported).
 */
object AppPrune {
    /** Refreshes a shortcut must be missing before "maybe gone" turns into "gone". */
    const val STREAK_LIMIT = 3

    /**
     * [missing]: shortcut ids that are not in the freshly loaded catalogue.
     * [confirmedUninstalled]: true when nothing is left of the id's package at all.
     * [streakOf]: how many consecutive refreshes the id has already been missing.
     * [firstRefresh]: the first load after the ViewModel was created; the catalogue can be
     * unreliable then, so nothing is pruned (the misses still count towards [STREAK_LIMIT]).
     * Returns the ids that may be dropped; every other id stays on the desktop.
     */
    fun prunable(
        missing: Collection<String>,
        firstRefresh: Boolean,
        confirmedUninstalled: (String) -> Boolean,
        streakOf: (String) -> Int,
    ): Set<String> {
        if (missing.isEmpty()) return emptySet()
        return missing.filterTo(HashSet()) { id ->
            !firstRefresh && (confirmedUninstalled(id) || streakOf(id) + 1 >= STREAK_LIMIT)
        }
    }
}
