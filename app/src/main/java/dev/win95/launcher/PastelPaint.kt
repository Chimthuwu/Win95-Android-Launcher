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

    private const val CREAM = 0xFFF6DDE1.toInt()
    private const val BAR = 0xFF8248AD.toInt()
    private const val BUTTON = 0xFFFFB7E8.toInt()
    private const val PALE_LOGO = 0xFF1C65BE.toInt()
    private const val SHADOW = 0x961E005F.toInt()

    /** Width and height of [window]'s picture: twice the other icons, so logos keep their shape. */
    const val WINDOW_SIDE = 64

    /**
     * A pastel program window holding the logo of a [side] x [side] app icon. The round or square
     * plate behind the logo is dropped; an icon with no plate, or nothing but plate, goes in whole.
     */
    fun window(source: IntArray, side: Int): IntArray {
        val out = IntArray(WINDOW_SIDE * WINDOW_SIDE)
        // The frame is drawn on the same 32-pixel grid as the other icons.
        fun box(x0: Int, y0: Int, x1: Int, y1: Int, colour: Int) {
            for (y in y0 * 2 until (y1 + 1) * 2) for (x in x0 * 2 until (x1 + 1) * 2) out[y * WINDOW_SIDE + x] = colour
        }
        box(3, 3, 31, 31, SHADOW)
        box(0, 1, 29, 29, INK)
        box(1, 2, 28, 28, CREAM)
        box(1, 2, 28, 6, BAR)
        for (x in intArrayOf(17, 21, 25)) box(x, 3, x + 2, 5, BUTTON)

        val (mask, plate) = logo(source, side)
        var left = side
        var top = side
        var right = -1
        var bottom = -1
        for (i in mask.indices) if (mask[i]) {
            left = minOf(left, i % side); right = maxOf(right, i % side)
            top = minOf(top, i / side); bottom = maxOf(bottom, i / side)
        }
        if (right < 0) return out
        val wide = right - left + 1
        val tall = bottom - top + 1
        val scale = minOf(46f / wide, 38f / tall)
        val w = (wide * scale).toInt().coerceIn(1, 46)
        val h = (tall * scale).toInt().coerceIn(1, 38)
        val ox = 30 - w / 2
        val oy = 35 - h / 2
        // Each small pixel is the average of the logo pixels it covers, if they cover enough of it.
        val small = IntArray(w * h) { i ->
            val x0 = left + i % w * wide / w
            val x1 = maxOf(x0 + 1, left + (i % w + 1) * wide / w)
            val y0 = top + i / w * tall / h
            val y1 = maxOf(y0 + 1, top + (i / w + 1) * tall / h)
            var n = 0
            var r = 0
            var g = 0
            var b = 0
            for (y in y0 until y1) for (x in x0 until x1) if (mask[y * side + x]) {
                val p = source[y * side + x]
                n++; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255
            }
            if (n * 5 < (x1 - x0) * (y1 - y0) * 2) 0 else (255 shl 24) or ((r / n) shl 16) or ((g / n) shl 8) or (b / n)
        }
        fun filled(x: Int, y: Int) = x in 0 until w && y in 0 until h && small[y * w + x] != 0
        // A dark rim round the outside and a drop shadow, like the drawn icons. Gaps inside the logo
        // stay cream, or thin line logos turn into blobs.
        val across = w + 5
        val outside = BooleanArray(across * (h + 5))
        val queue = ArrayDeque<Int>().apply { add(0) }
        outside[0] = true
        while (queue.isNotEmpty()) {
            val at = queue.removeFirst()
            val x = at % across - 2
            val y = at / across - 2
            for ((nx, ny) in listOf(x - 1 to y, x + 1 to y, x to y - 1, x to y + 1)) {
                if (nx < -2 || nx > w + 2 || ny < -2 || ny > h + 2 || filled(nx, ny)) continue
                val i = (ny + 2) * across + nx + 2
                if (!outside[i]) { outside[i] = true; queue.add(i) }
            }
        }
        for (y in -1..h + 1) for (x in -1..w + 1) {
            if (!outside[(y + 2) * across + x + 2]) continue
            val rim = filled(x - 1, y) || filled(x + 1, y) || filled(x, y - 1) || filled(x, y + 1) || filled(x - 2, y - 2)
            if (rim) out[(oy + y) * WINDOW_SIDE + ox + x] = INK
        }
        // White and pale logos take their plate's colour, so Claude stays orange and so on.
        val stand = if (plate != 0 && luma(plate) in 60..169) plate else PALE_LOGO
        for (y in 0 until h) for (x in 0 until w) if (filled(x, y)) {
            val p = small[y * w + x]
            // Near-black logos would be all outline.
            val colour = when {
                luma(p) > 170 -> stand
                luma(p) < 60 -> PALE_LOGO
                else -> p
            }
            // The top of the shape catches the light.
            val lit = y * 5 < h * 2
            out[(oy + y) * WINDOW_SIDE + ox + x] = shade(if (lit) lighten(colour) else colour, (x + y) % 2 == 0)
        }
        return out
    }

    private fun luma(p: Int) = (299 * ((p shr 16) and 255) + 587 * ((p shr 8) and 255) + 114 * (p and 255)) / 1000

    private fun lighten(p: Int): Int {
        fun up(c: Int) = c + (255 - c) / 4
        return (255 shl 24) or (up((p shr 16) and 255) shl 16) or (up((p shr 8) and 255) shl 8) or up(p and 255)
    }

    /** Which pixels of an app icon are the logo rather than the plate behind it. */
    private fun logo(source: IntArray, side: Int): Pair<BooleanArray, Int> {
        val solid = BooleanArray(side * side) { (source[it] ushr 24) >= 128 }
        var left = side
        var top = side
        var right = -1
        var bottom = -1
        for (i in solid.indices) if (solid[i]) {
            left = minOf(left, i % side); right = maxOf(right, i % side)
            top = minOf(top, i / side); bottom = maxOf(bottom, i / side)
        }
        if (right < 0) return solid to 0
        // The plate is the colour that rings the icon a little way in from its edge.
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f
        val ring = HashMap<Int, Int>()
        var samples = 0
        for (step in 0 until 72) {
            val a = step * Math.PI / 36
            val x = (cx + kotlin.math.cos(a) * (right - left) * 0.43).toInt()
            val y = (cy + kotlin.math.sin(a) * (bottom - top) * 0.43).toInt()
            val i = y * side + x
            samples++
            if (solid[i]) ring.merge(source[i] and 0xF0F0F0, 1, Int::plus)
        }
        val plate = ring.maxByOrNull { it.value } ?: return solid to 0
        if (plate.value * 3 < samples) return solid to 0
        val inset = maxOf(2, (right - left) / 20)
        fun far(p: Int) = kotlin.math.abs(((p shr 16) and 255) - (((plate.key shr 16) and 255) + 8)) +
            kotlin.math.abs(((p shr 8) and 255) - (((plate.key shr 8) and 255) + 8)) +
            kotlin.math.abs((p and 255) - ((plate.key and 255) + 8)) > 90
        val rx = (right - left) / 2f - inset
        val ry = (bottom - top) / 2f - inset
        val mask = BooleanArray(side * side) {
            val dx = (it % side - cx) / rx
            val dy = (it / side - cy) / ry
            // Stay inside the plate's rim, round or square.
            solid[it] && dx * dx + dy * dy <= 1.25f && kotlin.math.abs(dx) <= 1f && kotlin.math.abs(dy) <= 1f && far(source[it])
        }
        val found = mask.count { it }
        val area = solid.count { it }
        val colour = (255 shl 24) or (plate.key + 0x080808)
        return if (found * 50 < area || found * 4 > area * 3) solid to 0 else mask to colour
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
