package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PastelPaintTest {
    @Test fun clearStaysClearAndEdgesGoSolid() {
        val out = PastelPaint.paint(intArrayOf(0x00FFFFFF, 0x40FFFFFF, 0xC0FFFFFF.toInt()), 3, 1, outline = false)
        assertEquals(0, out[0])
        assertEquals(0, out[1])
        assertEquals(0xFFF6DDE1.toInt(), out[2])
    }

    @Test fun blackIsInkAndColoursKeepTheirFamily() {
        val black = 0xFF000000.toInt()
        val blue = 0xFF0000FF.toInt()
        val out = PastelPaint.paint(intArrayOf(black, blue), 2, 1, outline = false)
        assertEquals(PastelPaint.INK, out[0])
        assertTrue(out[1] != PastelPaint.INK && (out[1] and 255) > ((out[1] shr 16) and 255))
    }

    @Test fun outlineFollowsTheSilhouette() {
        val white = IntArray(9) { -1 }
        val out = PastelPaint.paint(white, 3, 3, outline = true)
        assertEquals(PastelPaint.INK, out[0])
        assertEquals(0xFFF6DDE1.toInt(), out[4])
    }
}

class PastelWindowTest {
    private fun icon(side: Int, plate: Int, logo: (Int, Int) -> Boolean) = IntArray(side * side) {
        val x = it % side
        val y = it / side
        val dx = x - side / 2
        val dy = y - side / 2
        when {
            dx * dx + dy * dy > side * side / 4 -> 0
            logo(x, y) -> -1
            else -> plate
        }
    }

    @Test fun thePlateIsDroppedAndAPaleLogoStaysVisible() {
        val out = PastelPaint.window(icon(96, 0xFFD97757.toInt()) { x, y -> x in 40..55 && y in 24..71 }, 96)
        // The white logo takes the plate's orange family; beside it the cream shows, not the plate.
        val logo = out[40 * 64 + 30]
        assertTrue(((logo shr 16) and 255) > (logo and 255))
        assertEquals(0xFFF6DDE1.toInt(), out[34 * 64 + 10])
    }

    @Test fun anEmptyIconGivesAnEmptyWindow() {
        val out = PastelPaint.window(IntArray(96 * 96), 96)
        assertEquals(PastelPaint.INK, out[2 * 64])
        assertEquals(0xFFF6DDE1.toInt(), out[34 * 64 + 30])
    }
}
