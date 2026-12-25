package dev.win95.launcher

/** Part of Unicode that Character Map shows at once. */
data class CharGroup(val name: String, val first: Int, val last: Int) {
    /** What there is to see in it, never more than [Characters.MOST]. */
    val codes: List<Int> by lazy { (first..last).asSequence().filter(Characters::shows).take(Characters.MOST).toList() }
}

/** Character Map's knowledge of Unicode; the names and what is assigned come from the system. */
object Characters {
    const val MOST = 1024
    /** So much fits in "Characters to copy", in code points. */
    const val MOST_COPIED = 1000

    val GROUPS = listOf(
        CharGroup("Basic Latin", 0x20, 0x7E),
        CharGroup("Latin-1 (accents and signs)", 0xA0, 0xFF),
        CharGroup("Latin Extended-A", 0x100, 0x17F),
        CharGroup("Latin Extended-B", 0x180, 0x24F),
        CharGroup("Latin Extended Additional", 0x1E00, 0x1EFF),
        CharGroup("Phonetic (IPA)", 0x250, 0x2FF),
        CharGroup("Combining Marks", 0x300, 0x36F),
        CharGroup("Greek", 0x370, 0x3FF),
        CharGroup("Greek Extended", 0x1F00, 0x1FFF),
        CharGroup("Cyrillic", 0x400, 0x52F),
        CharGroup("Armenian", 0x530, 0x58F),
        CharGroup("Hebrew", 0x590, 0x5FF),
        CharGroup("Arabic", 0x600, 0x6FF),
        CharGroup("Devanagari", 0x900, 0x97F),
        CharGroup("Thai", 0xE00, 0xE7F),
        CharGroup("Punctuation", 0x2010, 0x205E),
        CharGroup("Superscripts and Subscripts", 0x2070, 0x209F),
        CharGroup("Currency", 0x20A0, 0x20CF),
        CharGroup("Letterlike Symbols", 0x2100, 0x214F),
        CharGroup("Fractions and Numerals", 0x2150, 0x218F),
        CharGroup("Arrows", 0x2190, 0x21FF),
        CharGroup("Mathematical Operators", 0x2200, 0x22FF),
        CharGroup("Technical", 0x2300, 0x23FF),
        CharGroup("Circled and Boxed", 0x2460, 0x24FF),
        CharGroup("Box Drawing and Blocks", 0x2500, 0x259F),
        CharGroup("Geometric Shapes", 0x25A0, 0x25FF),
        CharGroup("Miscellaneous Symbols", 0x2600, 0x26FF),
        CharGroup("Dingbats", 0x2700, 0x27BF),
        CharGroup("Japanese Punctuation", 0x3000, 0x303F),
        CharGroup("Hiragana", 0x3040, 0x309F),
        CharGroup("Katakana", 0x30A0, 0x30FF),
        CharGroup("Full Width", 0xFF01, 0xFFEE),
        CharGroup("Musical Symbols", 0x1D100, 0x1D1FF),
        CharGroup("Mathematical Letters", 0x1D400, 0x1D7FF),
        CharGroup("Pictures", 0x1F300, 0x1F5FF),
        CharGroup("Faces", 0x1F600, 0x1F64F),
        CharGroup("Travel and Maps", 0x1F680, 0x1F6FF),
        CharGroup("More Pictures", 0x1F900, 0x1F9FF),
    )

    /** A real character that is something to look at: no controls, half pairs or private ones. */
    fun shows(code: Int): Boolean = Character.isValidCodePoint(code) && when (Character.getType(code).toByte()) {
        Character.CONTROL, Character.SURROGATE, Character.PRIVATE_USE, Character.UNASSIGNED, Character.FORMAT,
        Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false
        else -> true
    }

    fun text(code: Int): String = String(Character.toChars(code))
    fun label(code: Int): String = "U+%04X".format(code)
    /** Its official name, or null. */
    fun name(code: Int): String? = Character.getName(code)?.lowercase()

    fun combining(code: Int): Boolean = when (Character.getType(code).toByte()) {
        Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
        else -> false
    }

    /** To look at: marks go on a dotted circle, as they need something to sit on. */
    fun drawn(code: Int): String = if (combining(code)) "\u25CC" + text(code) else text(code)

    /** "U+20AC", "20AC", "0x20ac", "&#8364;", or the character itself; null if that is nothing to show. */
    fun find(typed: String): Int? {
        val s = typed.trim()
        if (s.isEmpty()) return null
        val hex = Regex("(?:[uU]\\+|0[xX]|\\\\u)?([0-9a-fA-F]{2,6})").matchEntire(s) ?: Regex("(?:[uU]\\+|0[xX])([0-9a-fA-F])").matchEntire(s)
        val code = when {
            s.codePointCount(0, s.length) == 1 -> s.codePointAt(0)
            hex != null -> hex.groupValues[1].toInt(16)
            else -> Regex("&#(\\d{1,7});?").matchEntire(s)?.groupValues?.get(1)?.toInt()
        }
        return code?.takeIf(::shows)
    }

    /** The group [code] is in, or 256 characters around it for the rest of Unicode. */
    fun groupOf(code: Int): CharGroup = GROUPS.firstOrNull { code in it.first..it.last } ?: (code and 0xFF.inv()).let {
        CharGroup("${label(it)} to ${label(it + 0xFF)}", it, it + 0xFF)
    }

    fun count(text: String): Int = text.codePointCount(0, text.length)

    /** No longer than allowed, and without half a pair at the end. */
    fun bounded(text: String): String =
        if (count(text) <= MOST_COPIED) text else text.substring(0, text.offsetByCodePoints(0, MOST_COPIED))
}
