package dev.win95.launcher.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.text.TextRunShaper
import android.os.Build
import androidx.compose.ui.text.font.FontFamily
import dev.win95.launcher.Characters

/** A kind of letter Android itself has, for Character Map. */
class SystemFont(val label: String, val typeface: Typeface) {
    val family: FontFamily = FontFamily(typeface)
    private val paint = Paint().apply { typeface = this@SystemFont.typeface; textSize = 32f }

    /** Can the phone draw it at all, in this font or with the help of another? */
    fun draws(code: Int): Boolean = Character.isSpaceChar(code) || paint.hasGlyph(Characters.text(code))

    /** Where the drawing of [code] comes from; Android only tells since version 12. */
    fun source(code: Int): String {
        if (!draws(code)) return "This phone has no drawing for it."
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return "This Android can't tell from which font it is."
        val own = fileOf("A") ?: return ""
        val used = fileOf(Characters.text(code)) ?: return ""
        return if (used == own) "In this font." else "Not in this font: borrowed from ${used.substringBeforeLast('.')}."
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun fileOf(text: String): String? = runCatching {
        val run = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, false, paint)
        if (run.glyphCount() == 0) null else run.getFont(0).file?.name
    }.getOrNull()
}

/** The families every Android can be asked for; those this phone doesn't really have are left out. */
object SystemFonts {
    val all: List<SystemFont> by lazy {
        val plain = SystemFont("Sans Serif (Android's own)", Typeface.SANS_SERIF)
        val seen = hashSetOf<Typeface>(Typeface.DEFAULT, Typeface.SANS_SERIF)
        listOf(plain) + listOf(
            "Condensed" to "sans-serif-condensed", "Light" to "sans-serif-light", "Black" to "sans-serif-black",
            "Small Caps" to "sans-serif-smallcaps", "Serif" to "serif", "Monospace" to "monospace",
            "Serif Monospace" to "serif-monospace", "Casual" to "casual", "Cursive" to "cursive",
        ).mapNotNull { (label, family) ->
            // An unknown family comes back as the standard one.
            Typeface.create(family, Typeface.NORMAL).takeIf(seen::add)?.let { SystemFont(label, it) }
        }
    }
}
