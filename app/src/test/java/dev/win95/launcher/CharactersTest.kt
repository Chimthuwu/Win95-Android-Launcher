package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CharactersTest {
    private class Board(val works: Boolean = true) : Clipboard {
        var text: String? = null
        override fun copy(label: String, text: String) = works.also { if (it) this.text = text }
        override fun paste() = text
    }

    private val note = 0x1D11E // musical symbol G clef, two chars long

    @Test fun groupsAreBoundedAndOnlyHoldCharacters() {
        for (g in Characters.GROUPS) {
            assertTrue(g.name, g.codes.isNotEmpty() && g.codes.size <= Characters.MOST)
            assertTrue(g.name, g.codes.all { it in g.first..g.last && Characters.shows(it) })
            assertEquals(g.name, g.codes.size, g.codes.toSet().size)
        }
        assertEquals(Characters.GROUPS.size, Characters.GROUPS.map { it.name }.toSet().size)
        assertEquals(Characters.MOST, CharGroup("all", 0, 0x10FFFF).codes.size)
        assertEquals(95, Characters.GROUPS[0].codes.size)
    }

    @Test fun finding() {
        for (s in listOf("U+20AC", "u+20ac", "20AC", "0x20ac", "\\u20AC", "&#8364;", " € ")) assertEquals(s, 0x20AC, Characters.find(s))
        assertEquals(note, Characters.find("1D11E"))
        assertEquals(note, Characters.find(Characters.text(note)))
        assertEquals('7'.code, Characters.find("7"))
    }

    @Test fun invalidCodes() {
        for (s in listOf("", "  ", "U+", "U+D800", "DFFF", "110000", "FFFFFF", "&#99999999;", "&#9999999;", "7F", "0000", "U+FFFF", "E000", "hello", "\uD834"))
            assertNull(s, Characters.find(s))
        assertFalse(Characters.shows(-1))
        assertFalse(Characters.shows(Int.MAX_VALUE))
    }

    @Test fun groupOfACode() {
        assertEquals("Currency", Characters.groupOf(0x20AC).name)
        val other = Characters.groupOf(0x4E2D)
        assertEquals("U+4E00 to U+4EFF", other.name)
        assertTrue(0x4E2D in other.codes)
    }

    @Test fun names() {
        assertEquals("euro sign", Characters.name(0x20AC))
        assertEquals("U+0041", Characters.label('A'.code))
        assertEquals("U+1D11E", Characters.label(note))
    }

    @Test fun marksSitOnACircleButAreCopiedAlone() {
        assertEquals("\u25CC\u0301", Characters.drawn(0x301))
        val board = Board()
        CharMapController(board).run { select('e'.code); add(); select(0x301); add(); copy() }
        assertEquals("e\u0301", board.text)
    }

    @Test fun copiesTheExactSequence() {
        val board = Board()
        val c = CharMapController(board)
        c.copy()
        assertNull(board.text)
        for (code in listOf('A'.code, note, 0x20AC, note)) { c.select(code); c.add() }
        assertNull("nothing is copied before Copy", board.text)
        c.copy()
        assertEquals("A" + Characters.text(note) + "€" + Characters.text(note), board.text)
        assertEquals("4 character(s) copied.", c.status)
    }

    @Test fun aRefusedCopySaysSo() {
        val c = CharMapController(Board(works = false))
        c.add()
        c.copy()
        assertTrue(c.status.contains("didn't"))
        assertEquals("A", c.toCopy)
    }

    @Test fun noMoreThanFitsAndNoHalfPairs() {
        val c = CharMapController(Board())
        c.edit(Characters.text(note).repeat(Characters.MOST_COPIED + 5))
        assertEquals(Characters.MOST_COPIED, Characters.count(c.toCopy))
        assertEquals(Characters.MOST_COPIED * 2, c.toCopy.length)
        assertTrue(c.status.isNotEmpty())
        c.select('x'.code)
        c.add()
        assertEquals(Characters.MOST_COPIED, Characters.count(c.toCopy))
    }

    @Test fun walkingThroughTheGroups() {
        val c = CharMapController(Board())
        assertEquals("Basic Latin", c.group.name)
        c.step(1)
        assertEquals(Characters.GROUPS[1], c.group)
        assertTrue(c.selected in c.group.codes)
        c.step(-1); c.step(-1)
        assertEquals(Characters.GROUPS.last(), c.group)
        c.step(1)
        assertEquals(Characters.GROUPS[0], c.group)
        c.goTo = "4E2D"
        c.findTyped()
        c.step(1) // from outside the list to somewhere in it
        assertTrue(c.group in Characters.GROUPS)
    }

    @Test fun goingToACode() {
        val c = CharMapController(Board())
        c.goTo = "20AC"
        c.findTyped()
        assertEquals("Currency", c.group.name)
        assertEquals(0x20AC, c.selected)
        c.goTo = "D800"
        c.findTyped()
        assertEquals("stays where it was", 0x20AC, c.selected)
        assertTrue(c.status.isNotEmpty())
    }

    @Test fun keepsItsStateUntilClosed() {
        val c = CharMapController(Board())
        c.show(Characters.GROUPS[7]); c.add(); c.font = 2
        val selected = c.selected
        assertEquals(Characters.GROUPS[7], c.group)
        assertEquals(1, Characters.count(c.toCopy))
        assertEquals(selected, c.selected)
        c.close()
        assertEquals("" to 'A'.code, c.toCopy to c.selected)
        assertEquals(0, c.font)
        assertNotNull(c.group)
    }
}
