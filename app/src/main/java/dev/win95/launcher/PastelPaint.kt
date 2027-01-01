package dev.win95.launcher

/**
 * Redraws any icon in the colours of the pastel set, for icons that have no pastel drawing of their own.
 * Plain ARGB ints, so it can be unit-tested without Android.
 */
object PastelPaint {
    /** The set's outline colour. */
    const val INK = 0xFF1E005F.toInt()

    // Each ramp runs dark to light, using colours taken from the pastel icons.
    private val NEUTRAL = ramp(0x1E005F, 0x3D1D80, 0x8248AD, 0xCF6CC0, 0xFFB7E8, 0xF6DDE1)
    private val PINK = ramp(0x1E005F, 0xA42C84, 0xD44F8F, 0xCF6CC0, 0xFFB7E8, 0xF6DDE1)
    private val YELLOW = ramp(0x1E005F, 0x8248AD, 0xD44F8F, 0xFFE48F, 0xFFE48F, 0xF6DDE1)
    private val GREEN = ramp(0x1E005F, 0x19794B, 0x4AA974, 0x8AD875, 0x8AD875, 0xF6DDE1)
    private val BLUE = ramp(0x1E005F, 0x142F8A, 0x1C65BE, 0x55D3F1, 0x9FEEFF, 0xF6DDE1)
    private val PURPLE = ramp(0x1E005F, 0x8248AD, 0x9720F1, 0xCF6CC0, 0xFFB7E8, 0xF6DDE1)
    private fun ramp(vararg rgb: Int) = IntArray(rgb.size) { rgb[it] or 0xFF000000.toInt() }

    /**
     * [pixels] is a [width] x [height] icon. Half-transparent edges become solid or clear, colours move
     * onto the pastel ramps (checkerboard dithered between two steps), and with [outline] the silhouette
     * gets the set's dark edge.
     */
    fun paint(pixels: IntArray, width: Int, height: Int, outline: Boolean): IntArray {
        fun solid(x: Int, y: Int) = x in 0 until width && y in 0 until height && (pixels[y * width + x] ushr 24) >= 128
        return IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            when {
                !solid(x, y) -> 0
                outline && !(solid(x - 1, y) && solid(x + 1, y) && solid(x, y - 1) && solid(x, y + 1)) -> INK
                else -> shade(pixels[i], (x + y) % 2 == 0)
            }
        }
    }

    private fun shade(argb: Int, even: Boolean): Int {
        val r = (argb shr 16) and 255
        val g = (argb shr 8) and 255
        val b = argb and 255
        val max = maxOf(r, g, b)
        val spread = max - minOf(r, g, b)
        val grey = max < 40 || spread * 100 < max * 18
        val luma = (299 * r + 587 * g + 114 * b) / 255000f
        // Strong colours like pure blue have a low luma but shouldn't turn into outline.
        val light = if (grey) luma else (luma + max / 255f) / 2f
        val hue = if (grey) 0f else when (max) {
            r -> 60f * (g - b) / spread
            g -> 60f * (b - r) / spread + 120f
            else -> 60f * (r - g) / spread + 240f
        }.let { if (it < 0) it + 360f else it }
        val ramp = when {
            grey -> NEUTRAL
            hue < 20f || hue >= 320f -> PINK
            hue < 70f -> YELLOW
            hue < 165f -> GREEN
            hue < 255f -> BLUE
            else -> PURPLE
        }
        val at = light.coerceIn(0f, 1f) * (ramp.size - 1)
        val low = at.toInt().coerceAtMost(ramp.size - 2)
        val part = at - low
        val up = part > 0.7f || (part >= 0.3f && even)
        return ramp[if (up) low + 1 else low]
    }
}
