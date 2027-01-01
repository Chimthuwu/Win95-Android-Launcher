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
