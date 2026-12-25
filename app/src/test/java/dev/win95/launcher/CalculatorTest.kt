package dev.win95.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CalculatorTest {
    private val standard get() = Calculator()
    private val scientific get() = Calculator().apply { choose(true) }

    /** Types words: numbers are typed digit by digit, the rest are names of keys. */
    private fun Calculator.run(words: String): String {
        for (w in words.split(' ')) {
            val key = CalcKey.entries.firstOrNull { it.name == w || it.label == w && it.digit < 0 }
            if (key != null) press(key) else for (c in w) press(Calculator.keyFor(c, scientific)!!)
        }
        return display
    }

    private fun std(words: String, shown: String) = assertEquals(words, shown, standard.run(words))
    private fun sci(words: String, shown: String) = assertEquals(words, shown, scientific.run(words))

    @Test fun arithmetic() {
        std("12 + 30 =", "42.")
        std("5 - 8 =", "-3.")
        std("1.5 * 4 =", "6.")
        std("7 / 2 =", "3.5")
        std("0", "0.")
        std("007", "7.")
        std("1..5", "1.5")
        std(".5", "0.5")
    }

    @Test fun decimalsAreExact() {
        std("0.1 + 0.2 =", "0.3")
        std("1 / 3 * 3 =", "1.")
        std("1 / 3 * 3 - 1 =", "0.")
        std("1.1 - 1 =", "0.1")
        std("4.35 * 100 =", "435.")
        std("1 / 3 =", "0.3333333333333333")
        std("2 sqrt * = - 2 =", "0.")
        std("49 1/x * 49 =", "1.")
    }

    @Test fun standardGoesFromLeftToRight() {
        std("2 + 3 * 4 =", "20.")
        std("2 + 3 *", "5.")
        std("10 - 2 / 4 =", "2.")
    }

    @Test fun scientificDoesTimesFirst() {
        sci("2 + 3 * 4 =", "14.")
        sci("2 + 3 * 4 -", "14.")
        sci("2 * 3 x^y 2 =", "18.")
        sci("17 Mod 5 + 1 =", "3.")
        sci("2 + 3 * + 1 =", "6.")
    }

    @Test fun lastOperatorCounts() {
        std("8 + - 3 =", "5.")
        std("8 + * 3 =", "24.")
        std("8 + =", "16.")
    }

    @Test fun equalsRepeats() {
        std("5 + 3 = = =", "14.")
        std("2 * = =", "8.")
        std("100 / 2 = =", "25.")
        std("5 + 3 = 10 =", "13.")
        std("5 =", "5.")
        std("5 + 3 = C 4 =", "4.")
    }

    @Test fun percent() {
        std("200 + 5 %", "10.")
        std("200 + 5 % =", "210.")
        std("80 * 25 % =", "1600.")
        std("50 %", "0.")
    }

    @Test fun memory() {
        val c = standard
        assertFalse(c.hasMemory)
        c.run("5 MS C 3 M+ C")
        assertTrue(c.hasMemory)
        assertEquals("8.", c.run("MR"))
        assertEquals("16.", c.run("+ MR ="))
        assertEquals("12.", c.run("MR 12")) // a new number after MR
        c.run("1 / 0 = C")
        assertEquals("8.", c.run("MR"))
        c.run("MC")
        assertFalse(c.hasMemory)
        assertEquals("0.", c.run("MR"))
    }

    @Test fun clearAndBackspace() {
        std("123 Back", "12.")
        std("1 Back Back", "0.")
        std("12.5 Back Back", "12.")
        std("5 +/- Back", "0.")
        std("5 + 3 CE 4 =", "9.")
        std("5 + 3 C 4 =", "4.")
        std("2 + 2 = Back", "4.") // a result can't be shortened
    }

    @Test fun negative() {
        std("5 +/-", "-5.")
        std("5 +/- +/-", "5.")
        std("5 +/- * 3 =", "-15.")
        std("0 +/-", "0.")
        std("2 - 5 = +/-", "3.")
        std("9 +/- 1", "-91.")
    }

    @Test fun rootsAndReciprocal() {
        std("9 sqrt", "3.")
        std("2 sqrt", "1.414213562373095")
        std("0.0001 sqrt", "0.01")
        std("9 + 16 sqrt =", "13.")
        std("8 1/x", "0.125")
        std("10 + sqrt", "3.162277660168379")
    }

    @Test fun scientificFunctions() {
        sci("100 log", "2.")
        sci("3 Inv log", "1000.")
        sci("1 Inv ln", "2.718281828459045")
        sci("1 Inv ln ln", "1.")
        sci("5 n!", "120.")
        sci("0 n!", "1.")
        sci("2 x^y 10 =", "1024.")
        sci("2 x^y 1 +/- =", "0.5")
        sci("32 Inv x^y 5 =", "2.")
        sci("27 +/- Inv x^3", "-3.")
        sci("5 x^2", "25.")
        sci("5 Inv x^2 x^2", "5.")
        sci("2.75 +/- Int", "-2.")
        sci("2.75 Inv Int", "0.75")
        sci("1.5 dms", "1.3")
        sci("1.3 Inv dms", "1.5")
        sci("PI", "3.141592653589793")
        sci("Inv PI", "6.283185307179586")
        sci("0 Hyp cos", "1.")
        sci("1 Hyp sin Inv Hyp sin", "1.")
    }

    @Test fun inverseIsForOneFunction() {
        val c = scientific
        c.run("0.5 Inv sin")
        assertFalse(c.inverse)
        c.run("Hyp sin")
        assertFalse(c.hyperbolic)
    }

    @Test fun angles() {
        sci("30 sin", "0.5")
        sci("180 sin", "0.")
        sci("60 cos", "0.5")
        sci("90 cos", "0.")
        sci("45 tan", "1.")
        sci("30 +/- sin", "-0.5")
        sci("0.5 Inv sin", "30.")
        sci("1 Inv tan", "45.")
        val rad = scientific.apply { angle = AngleUnit.Rad }
        assertEquals("0.", rad.run("PI sin"))
        assertEquals("-1.", rad.run("PI cos"))
        assertEquals("0.5", rad.run("PI / 6 = sin"))
        assertEquals("1.570796326794897", rad.run("1 Inv sin"))
        val grad = scientific.apply { angle = AngleUnit.Grad }
        assertEquals("1.", grad.run("100 sin"))
        assertEquals("50.", grad.run("1 Inv tan"))
    }

    @Test fun parentheses() {
        sci("( 2 + 3 ) * 4 =", "20.")
        sci("2 * ( 3 + ( 4 - 1 ) ) =", "12.")
        sci("2 * ( 3 + 4 =", "14.") // = closes them
        sci("5 ) + 1 =", "6.")
        val c = scientific
        repeat(60) { c.press(CalcKey.Open) }
        assertEquals(25, c.parentheses)
        assertEquals("7.", c.run("7 ="))
        assertEquals(0, c.parentheses)
    }

    @Test fun exponents() {
        sci("1.5 Exp 3 =", "1500.")
        sci("1.5 Exp 3 +/- =", "0.0015")
        sci("1.5 Exp 3", "1.5e+3")
        sci("1500 F-E", "1.5e+3")
        sci("1500 F-E F-E", "1500.")
        sci("5 + F-E * 2 =", "1.e+1")
        std("9999999999999999 * 10 =", "9.999999999999999e+16")
        std("1 / 3000 =", "3.333333333333333e-4")
    }

    @Test fun errors() {
        std("5 / 0 =", Calculator.BY_ZERO)
        std("0 / 0 =", Calculator.UNDEFINED)
        std("0 1/x", Calculator.BY_ZERO)
        std("4 +/- sqrt", Calculator.INVALID)
        sci("0 ln", Calculator.INVALID)
        sci("5 +/- log", Calculator.INVALID)
        sci("2 Inv sin", Calculator.INVALID)
        sci("90 tan", Calculator.INVALID)
        sci("1.5 n!", Calculator.INVALID)
        sci("5 +/- n!", Calculator.INVALID)
        sci("8 +/- x^y 0.5 =", Calculator.INVALID)
        sci("0 x^y 1 +/- =", Calculator.BY_ZERO)
        sci("5 Mod 0 =", Calculator.BY_ZERO)
        sci("5 Inv x^y 0 =", Calculator.UNDEFINED)
        sci("1 Exp 30 = sin", Calculator.INVALID)
    }

    @Test fun limits() {
        sci("170 n!", "7.257415615307999e+306")
        sci("171 n!", Calculator.OVERFLOW)
        sci("999999999 n!", Calculator.OVERFLOW)
        sci("10 x^y 999999 =", Calculator.OVERFLOW)
        sci("10 x^y 999999 +/- =", "0.")
        sci("1 Exp 300 * = =", Calculator.OVERFLOW)
        sci("1 Exp 999 =", Calculator.OVERFLOW)
        sci("1000 Inv ln", Calculator.OVERFLOW)
        sci("1000 Inv log", Calculator.OVERFLOW)
        std("12345678901234567890", "1234567890123456.")
        sci("1 Exp 99999", "1.e+999")
        val c = scientific
        c.run("1 Exp 999")
        c.choose(false) // typed but too large: dropped, not a crash
        assertEquals("0.", c.display)
    }

    @Test fun errorsHoldUntilCleared() {
        for (clear in listOf("C", "CE")) {
            val c = standard
            c.run("6 + 5 / 0 =")
            assertEquals(Calculator.BY_ZERO, c.run("7 + ="))
            assertNull(c.copied)
            assertFalse(c.paste("5"))
            assertEquals("0.", c.run(clear))
            assertEquals("9.", c.run("4 + 5 ="))
        }
    }

    @Test fun paste() {
        fun pasted(s: String?) = standard.let { if (it.paste(s)) it.display else null }
        assertEquals("12.5", pasted(" 12.5\n"))
        assertEquals("-3.", pasted("\u22123"))
        assertEquals("1234567.", pasted("1,234,567"))
        assertEquals("1500.", pasted("1.5e3"))
        assertEquals("0.5", pasted(".5"))
        for (bad in listOf(null, "", " ", "abc", "1+1", "1,5", "1.2.3", "e5", ".", "-", "1e", "1e9999", "1e99999999999", "NaN", "0x10", "1 2", "9".repeat(5000)))
            assertNull("$bad", pasted(bad))
        val c = standard
        c.run("5 +")
        assertTrue(c.paste("7"))
        assertEquals("12.", c.run("="))
        c.run("42")
        assertFalse(c.paste("nonsense"))
        assertEquals("42.", c.display)
    }

    @Test fun copyIsAPlainNumber() {
        assertEquals("42", standard.apply { run("42") }.copied)
        assertEquals("0.5", standard.apply { run("0.5") }.copied)
        assertEquals("1e+20", scientific.apply { run("1 Exp 20 =") }.copied)
        assertEquals("1e+20", scientific.apply { run("1 Exp 20") }.copied)
    }

    @Test fun modeKeepsTheNumberAndMemory() {
        val c = standard
        c.run("5 MS + 7")
        c.choose(true)
        assertEquals("7.", c.display)
        assertTrue(c.hasMemory)
        assertEquals("8.", c.run("+ 1 ="))
    }

    @Test fun spoken() {
        assertEquals("minus 3.5", Calculator.spoken("-3.5"))
        assertEquals("42", Calculator.spoken("42."))
        assertEquals("1.5 times 10 to the power minus 7", Calculator.spoken("1.5e-7"))
        assertEquals(Calculator.BY_ZERO, Calculator.spoken(Calculator.BY_ZERO))
    }

    @Test fun keyboard() {
        assertEquals(CalcKey.D7, Calculator.keyFor('7', false))
        assertEquals(CalcKey.Percent, Calculator.keyFor('%', false))
        assertEquals(CalcKey.Mod, Calculator.keyFor('%', true))
        assertNull(Calculator.keyFor('s', false))
        assertEquals(CalcKey.Sin, Calculator.keyFor('s', true))
        assertNull(Calculator.keyFor('~', true))
    }

    /** Whatever is pressed, it never crashes and there is always something to show. */
    @Test fun anyKeysInAnyOrder() {
        val random = java.util.Random(95)
        repeat(300) {
            val c = Calculator().apply { choose(it % 2 == 0); angle = AngleUnit.entries[it % 3] }
            repeat(120) {
                c.press(CalcKey.entries[random.nextInt(CalcKey.entries.size)])
                assertTrue(c.display.isNotEmpty() && c.display.length < 45)
                if (c.error != null && random.nextInt(3) == 0) c.press(CalcKey.C)
            }
        }
    }
}
