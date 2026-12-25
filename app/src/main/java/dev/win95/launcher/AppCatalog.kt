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
    /** When it was installed, or 0. */
    val installed: Long = 0,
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
                    .put("installed", a.installed)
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
                out.add(CachedApp(id, o.optString("label").ifEmpty { id }, flat, o.optLong("user", -1L), o.optLong("installed", 0L)))
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }
}

/** Shortcut ids: "app:package/activity" for your own apps, plus "@serial" for a work profile's. */
object AppIds {
    /** The serial of the profile the id belongs to, or -1 for your own apps. */
    fun serialOf(id: String): Long = id.substringAfterLast('@', "").toLongOrNull() ?: -1L

    fun packageOf(id: String): String = id.removePrefix("app:").substringBefore('/')

    /** One app in one profile: the same package in another profile has another key. */
    fun packageKey(pkg: String, serial: Long): String = if (serial < 0) pkg else "$pkg@$serial"

    fun packageKey(id: String): String = packageKey(packageOf(id), serialOf(id))
}

/** What is known about the app behind a shortcut. Only [CONFIRMED_REMOVED] may cost a shortcut. */
enum class AppPresence { PRESENT, CONFIRMED_REMOVED, UNKNOWN }

/** How reading one profile's apps went. */
enum class ProfileRead {
    /** Listed while the profile was running and unlocked. */
    COMPLETE,
    /** Failed, paused, locked, or an empty answer: what is missing says nothing. */
    UNCERTAIN,
    /** Android no longer knows the profile at all. */
    NO_PROFILE,
}

/** What PackageManager answered about one package in one profile. */
enum class PackageProbe {
    /** Installed, possibly disabled or hidden. */
    INSTALLED,
    /** Not installed there (name not found, or known but not installed for that user). */
    NOT_INSTALLED,
    /** No usable answer: the query failed, or the app is archived. */
    FAILED,
}

/**
 * What the package callbacks have said, by [AppIds.packageKey]. Android also reports "removed" for
 * an app that a device policy hides, so a report is only half of the proof (see [AppPrune.presence]).
 */
class RemovalReports {
    private val removed = HashSet<String>()
    private val unavailable = HashSet<String>()

    fun onRemoved(key: String) {
        unavailable.remove(key)
        removed.add(key)
    }

    /** Added, changed, available again, or seen in the catalogue. */
    fun onPresent(key: String) {
        unavailable.remove(key)
        removed.remove(key)
    }

    /** Away for now (its storage was unplugged, or an update is replacing it). */
    fun onUnavailable(key: String) {
        removed.remove(key)
        unavailable.add(key)
    }

    fun removedNow(): Set<String> = removed.toSet()
    fun unavailableNow(): Set<String> = unavailable.toSet()
}

/**
 * Decides which missing shortcuts may be dropped from the desktop. The catalogue can come back
 * short for harmless reasons (an app being updated, disabled or hidden, a paused work profile, a
 * slow PackageManager), so being missing is never enough, however often it happens: a shortcut only
 * leaves when its app is confirmed removed from its own profile. Anything less keeps it, and the
 * user can still delete it by hand.
 */
object AppPrune {
    /**
     * [probe] is only asked when the answer can matter. "Not installed" is not proof by itself:
     * Android gives the same answer for an installed app this launcher can't see, such as one whose
     * update took its launcher icon away, and for a work profile it can't look into. It counts only
     * together with a removal report for the package in that very profile.
     */
    fun presence(
        id: String,
        profile: ProfileRead,
        removed: Set<String>,
        unavailable: Set<String>,
        probe: () -> PackageProbe,
    ): AppPresence {
        val key = AppIds.packageKey(id)
        if (profile != ProfileRead.COMPLETE || key in unavailable) return AppPresence.UNKNOWN
        return when (probe()) {
            PackageProbe.INSTALLED -> AppPresence.PRESENT
            PackageProbe.FAILED -> AppPresence.UNKNOWN
            PackageProbe.NOT_INSTALLED ->
                if (key in removed) AppPresence.CONFIRMED_REMOVED else AppPresence.UNKNOWN
        }
    }

    /**
     * Entries of the previous catalogue to carry over into a fresh one that lacks them: all of an
     * [ProfileRead.UNCERTAIN] profile's, and elsewhere those the user has [placed] somewhere (so
     * the icon stays visible, and deletable). Never those confirmed removed.
     */
    fun carriedOver(
        previous: Collection<String>,
        fresh: Set<String>,
        placed: Set<String>,
        profileOf: (Long) -> ProfileRead,
        presenceOf: (String) -> AppPresence,
    ): Set<String> = previous.filterTo(LinkedHashSet()) { id ->
        id !in fresh &&
            (id in placed || profileOf(AppIds.serialOf(id)) == ProfileRead.UNCERTAIN) &&
            presenceOf(id) != AppPresence.CONFIRMED_REMOVED
    }

    /**
     * The [missing] shortcut ids that may be dropped; every other id stays on the desktop.
     * [firstRefresh]: the first full load after the ViewModel was created; PackageManager can be
     * unreliable then, so nothing is pruned.
     */
    fun prunable(
        missing: Collection<String>,
        firstRefresh: Boolean,
        presenceOf: (String) -> AppPresence,
    ): Set<String> {
        if (firstRefresh) return emptySet()
        return missing.filterTo(HashSet()) { presenceOf(it) == AppPresence.CONFIRMED_REMOVED }
    }
}
