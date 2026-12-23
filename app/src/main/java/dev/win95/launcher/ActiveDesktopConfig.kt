package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * The Active Desktop panel's modules: what exists, what's on by default, and how the user has
 * arranged them. Kept as plain strings and JSON so the rules can be unit-tested without Android.
 */
enum class ActiveModule(val label: String, val defaultOn: Boolean = false) {
    // The five built-ins the panel starts with.
    QuickLaunch("Quick Launch", defaultOn = true),
    Recent("Recent Programs", defaultOn = true),
    MediaPlayer("Media Player", defaultOn = true),
    Notepad("Notepad", defaultOn = true),
    SysMon("System Monitor", defaultOn = true),
    // Optional extras, off until ticked in Active Desktop Properties.
    PcLink("Network Neighborhood"),
    Calendar("Calendar"),
    ControlPanel("Control Panel"),
    Games("Games"),
}

data class ActiveModuleState(val module: ActiveModule, val enabled: Boolean, val collapsed: Boolean)

object ActiveDesktopConfig {
    /** Notepad contents cap (a prefs string, not a file, so keep it small). */
    const val MAX_NOTES = 20_000
    const val MAX_QUICK = 12
    const val MAX_RECENT = 10

    fun modulesToJson(states: List<ActiveModuleState>): String {
        val arr = JSONArray()
        for (s in states) {
            arr.put(
                JSONObject()
                    .put("id", s.module.name)
                    .put("on", s.enabled)
                    .put("collapsed", s.collapsed)
            )
        }
        return arr.toString()
    }

    /**
     * Lenient parse: unknown ids are dropped, entries the user hasn't seen yet (new modules after
     * an update) are appended in their default spot with [ActiveModule.defaultOn].
     */
    fun modulesFromJson(text: String?): List<ActiveModuleState> {
        val out = ArrayList<ActiveModuleState>()
        val seen = HashSet<ActiveModule>()
        try {
            val arr = JSONArray(text ?: return defaults())
            for (n in 0 until arr.length()) {
                val o = arr.optJSONObject(n) ?: continue
                val m = ActiveModule.entries.firstOrNull { it.name == o.optString("id") } ?: continue
                out.add(ActiveModuleState(m, o.optBoolean("on", m.defaultOn), o.optBoolean("collapsed", false)))
                seen.add(m)
            }
        } catch (_: Exception) {
            return defaults()
        }
        for (m in ActiveModule.entries) {
            if (m !in seen) out.add(ActiveModuleState(m, m.defaultOn, false))
        }
        return out
    }

    fun defaults(): List<ActiveModuleState> =
        ActiveModule.entries.map { ActiveModuleState(it, it.defaultOn, false) }

    fun idsToJson(ids: List<String>): String {
        val arr = JSONArray()
        ids.forEach { arr.put(it) }
        return arr.toString()
    }

    fun idsFromJson(text: String?): List<String> =
        try {
            val arr = JSONArray(text ?: return emptyList())
            (0 until arr.length()).mapNotNull { n ->
                arr.optString(n).takeIf { it.isNotEmpty() && (it.startsWith("app:") || it.startsWith("sys:")) }
            }
        } catch (_: Exception) {
            emptyList()
        }
}
