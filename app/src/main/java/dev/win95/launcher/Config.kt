package dev.win95.launcher

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Colours the PC editor can change. Stored as ARGB ints, sent over the wire as "#RRGGBB". */
data class Theme(
    val wallpaper: Int = 0xFF008080.toInt(),
    val titleStart: Int = 0xFF000080.toInt(),
    val titleEnd: Int = 0xFF1084D0.toInt(),
    /** Text colour of desktop icon labels. */
    val label: Int = 0xFFFFFFFF.toInt(),
    /** Selection / menu highlight. */
    val highlight: Int = 0xFF000080.toInt(),
)

/**
 * Everything about how the launcher looks and is arranged. This one document is what gets saved on
 * the phone and what the desktop app edits, so adding a setting here is all it takes to make it
 * persistent and remotely editable.
 */
data class LauncherConfig(
    val theme: Theme = Theme(),
    val desktop: List<DesktopSlot> = emptyList(),
    /** Display-name overrides for desktop shortcuts (item id -> label). */
    val labels: Map<String, String> = emptyMap(),
    /** Custom icons (item id -> base64 PNG). */
    val icons: Map<String, String> = emptyMap(),
) {
    fun toJson(): JSONObject {
        val t = JSONObject()
            .put("wallpaper", theme.wallpaper.toHex())
            .put("titleStart", theme.titleStart.toHex())
            .put("titleEnd", theme.titleEnd.toHex())
            .put("label", theme.label.toHex())
            .put("highlight", theme.highlight.toHex())
        val d = JSONArray()
        desktop.forEach { d.put(JSONObject().put("id", it.id).put("col", it.col).put("row", it.row)) }
        val l = JSONObject()
        labels.forEach { (k, v) -> l.put(k, v) }
        val i = JSONObject()
        icons.forEach { (k, v) -> i.put(k, v) }
        return JSONObject()
            .put("v", VERSION)
            .put("theme", t)
            .put("desktop", d)
            .put("labels", l)
            .put("icons", i)
    }

    companion object {
        const val VERSION = 1

        // Limits: this parses data from the network, so be strict about size.
        private const val MAX_SLOTS = 300
        private const val MAX_ID = 300
        private const val MAX_LABEL = 60
        private const val MAX_ENTRIES = 300
        private const val MAX_ICON_B64 = 120_000

        /** Lenient parse: anything missing or malformed falls back to [base]'s value. */
        fun fromJson(o: JSONObject, base: LauncherConfig = LauncherConfig()): LauncherConfig {
            val t = o.optJSONObject("theme")
            val bt = base.theme
            val theme = if (t == null) bt else Theme(
                wallpaper = parseHex(t.optString("wallpaper")) ?: bt.wallpaper,
                titleStart = parseHex(t.optString("titleStart")) ?: bt.titleStart,
                titleEnd = parseHex(t.optString("titleEnd")) ?: bt.titleEnd,
                label = parseHex(t.optString("label")) ?: bt.label,
                highlight = parseHex(t.optString("highlight")) ?: bt.highlight,
            )

            val desktop = o.optJSONArray("desktop")?.let { arr ->
                val seen = HashSet<String>()
                val out = ArrayList<DesktopSlot>()
                for (n in 0 until minOf(arr.length(), MAX_SLOTS)) {
                    val s = arr.optJSONObject(n) ?: continue
                    val id = s.optString("id")
                    if (id.isEmpty() || id.length > MAX_ID || !seen.add(id)) continue
                    out.add(DesktopSlot(id, s.optInt("col", -1).coerceIn(-1, 99), s.optInt("row", -1).coerceIn(-1, 99)))
                }
                out
            } ?: base.desktop

            val labels = o.optJSONObject("labels")?.let { obj ->
                val out = LinkedHashMap<String, String>()
                for (k in obj.keys()) {
                    if (out.size >= MAX_ENTRIES) break
                    val v = obj.optString(k).trim()
                    if (k.length <= MAX_ID && v.isNotEmpty()) out[k] = v.take(MAX_LABEL)
                }
                out
            } ?: base.labels

            val icons = o.optJSONObject("icons")?.let { obj ->
                val out = LinkedHashMap<String, String>()
                for (k in obj.keys()) {
                    if (out.size >= MAX_ENTRIES) break
                    val v = obj.optString(k)
                    if (k.length <= MAX_ID && v.isNotEmpty() && v.length <= MAX_ICON_B64) out[k] = v
                }
                out
            } ?: base.icons

            return LauncherConfig(theme, desktop, labels, icons)
        }

        fun parse(text: String, base: LauncherConfig = LauncherConfig()): LauncherConfig? = try {
            fromJson(JSONObject(text), base)
        } catch (e: JSONException) {
            null
        }
    }
}

fun Int.toHex(): String = String.format("#%06X", this and 0xFFFFFF)

/** "#RRGGBB" -> opaque ARGB int, or null if it isn't one. */
fun parseHex(s: String?): Int? {
    if (s == null || s.length != 7 || s[0] != '#') return null
    val rgb = s.substring(1).toIntOrNull(16) ?: return null
    if (rgb !in 0..0xFFFFFF) return null
    return 0xFF000000.toInt() or rgb
}
