package dev.win95.launcher

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs

/** The buttons of the Calculator. [spoken]: what a screen reader calls it. */
enum class CalcKey(val label: String, val spoken: String, val inverse: String? = null, val inverseSpoken: String? = null) {
    D0("0", "0"), D1("1", "1"), D2("2", "2"), D3("3", "3"), D4("4", "4"),
    D5("5", "5"), D6("6", "6"), D7("7", "7"), D8("8", "8"), D9("9", "9"),
    Point(".", "Decimal point"), Sign("+/-", "Plus or minus"), Exp("Exp", "Exponent"),
    Back("Back", "Backspace"), CE("CE", "Clear entry"), C("C", "Clear"),
    Add("+", "Plus"), Sub("-", "Minus"), Mul("*", "Times"), Div("/", "Divided by"), Mod("Mod", "Modulo"),
    Pow("x^y", "x to the power y", "y√x", "y-th root of x"), Equals("=", "Equals"),
    Percent("%", "Percent"), Sqrt("sqrt", "Square root"), Reciprocal("1/x", "Reciprocal"),
    MC("MC", "Memory clear"), MR("MR", "Memory recall"), MS("MS", "Memory store"), MPlus("M+", "Memory add"),
    Sin("sin", "Sine", "asin", "Inverse sine"), Cos("cos", "Cosine", "acos", "Inverse cosine"),
    Tan("tan", "Tangent", "atan", "Inverse tangent"),
    Ln("ln", "Natural logarithm", "e^x", "e to the power x"), Log("log", "Logarithm", "10^x", "10 to the power x"),
    Square("x^2", "Square", "√x", "Square root"), Cube("x^3", "Cube", "3√x", "Cube root"),
    Factorial("n!", "Factorial"), Pi("PI", "Pi", "2*PI", "Two pi"),
    Open("(", "Open parenthesis"), Close(")", "Close parenthesis"),
    Whole("Int", "Whole part", "Frac", "Fractional part"),
    Dms("dms", "To degrees, minutes, seconds", "deg", "From degrees, minutes, seconds"),
    FE("F-E", "Scientific notation"), Inv("Inv", "Inverse"), Hyp("Hyp", "Hyperbolic");

    val digit: Int get() = ordinal.takeIf { it <= D9.ordinal } ?: -1
}

enum class AngleUnit(val label: String, val spoken: String) { Deg("Deg", "Degrees"), Rad("Rad", "Radians"), Grad("Grad", "Gradients") }

/**
 * The Calculator, without its window. Like the original it carries out each step as it is typed:
 * strictly from left to right in Standard, with * and / before + and - in Scientific.
 *
 * Numbers are decimal, with 40 digits kept and 16 shown, so 0.1 + 0.2 is 0.3 and 1 / 3 * 3 is 1.
 * + - * / Mod, whole powers, factorials and square roots are that exact. Sines, logarithms and other
 * powers and roots are good for 15 digits. Everything is between 1e-308 and 1e+308.
 */
class Calculator {
    /** Something that can't be calculated; the message is shown until C or CE. */
    private class Wrong(message: String) : Exception(message)

    private class Pending(val left: BigDecimal, val op: CalcKey)

    /** A number while it is typed. */
    private data class Entry(val digits: String = "0", val minus: Boolean = false, val exp: String? = null, val expMinus: Boolean = false) {
        val value: BigDecimal
            get() {
                val n = BigDecimal(digits.trimEnd('.')).let { if (minus) it.negate() else it }
                return n.scaleByPowerOfTen((exp?.toIntOrNull() ?: 0).let { if (expMinus) -it else it })
            }
        val text: String
            get() = (if (minus) "-" else "") + (if ('.' in digits) digits else "$digits.") +
                if (exp == null) "" else (if (expMinus) "e-" else "e+") + exp
    }

    var scientific = false
        private set
    var angle = AngleUnit.Deg
    var inverse = false
        private set
    var hyperbolic = false
        private set
    /** Always shows numbers with an exponent. */
    var exponents = false
        private set
    var error: String? = null
        private set
    var memory: BigDecimal = BigDecimal.ZERO
        private set

    private var value: BigDecimal = BigDecimal.ZERO
    private var entry: Entry? = Entry()
    /** There is a number since the last operator. */
    private var given = true
    /** What waits for its right side, for each open parenthesis; the first is outside all of them. */
    private val open = arrayListOf(ArrayList<Pending>())
    /** What = does once more. */
    private var again: Pair<CalcKey, BigDecimal>? = null

    val parentheses: Int get() = open.size - 1
    val hasMemory: Boolean get() = memory.signum() != 0

    /** As on the display: whole numbers end in a point, as they did. */
    val display: String get() = error ?: entry?.text ?: format(value, exponents)
    /** The number to copy; null while an error is shown. */
    val copied: String? get() = if (error != null) null else display.replace(Regex("\\.(?=e|$)"), "")

    fun press(key: CalcKey) {
        if (error != null && key != CalcKey.C && key != CalcKey.CE) return
        try {
            when (key) {
                CalcKey.C -> clear()
                CalcKey.CE -> if (error != null) clear() else type(Entry())
                CalcKey.Back -> entry?.let { type(shorter(it)) }
                CalcKey.Point -> type((entry ?: Entry()).let { if (it.exp != null || '.' in it.digits) it else it.copy(digits = it.digits + ".") })
                CalcKey.Sign -> sign()
                CalcKey.Exp -> entry?.let { if (it.exp == null && it.value.signum() != 0) type(it.copy(exp = "0")) }
                CalcKey.Add, CalcKey.Sub, CalcKey.Mul, CalcKey.Div, CalcKey.Mod, CalcKey.Pow -> operator(key)
                CalcKey.Equals -> equals()
                CalcKey.Open -> open()
                CalcKey.Close -> if (parentheses > 0) show(close())
                CalcKey.MC -> memory = BigDecimal.ZERO
                CalcKey.MR -> show(memory)
                CalcKey.MS -> { memory = now(); show(memory) }
                CalcKey.MPlus -> { val n = now(); memory = add(memory, n); show(n) }
                CalcKey.Inv -> inverse = !inverse
                CalcKey.Hyp -> hyperbolic = !hyperbolic
                CalcKey.FE -> { val had = given; show(now()); given = had; exponents = !exponents }
                CalcKey.Percent -> show(times(open.last().lastOrNull()?.left ?: BigDecimal.ZERO, now()).movePointLeft(2))
                CalcKey.Pi -> { show(if (inverse) PI.multiply(TWO) else PI); inverse = false }
                else -> if (key.digit >= 0) digit(key.digit) else {
                    val done = function(key, now())
                    inverse = false
                    hyperbolic = false
                    show(done)
                }
            }
        } catch (e: Wrong) {
            fail(e.message!!)
        } catch (_: ArithmeticException) {
            fail(UNDEFINED)
        }
    }

    /** Keeps the number that is shown, and the memory. */
    fun choose(scientific: Boolean) {
        if (scientific == this.scientific) return
        val keep = try {
            if (error == null) now() else BigDecimal.ZERO
        } catch (_: Wrong) { // typed, but too large
            BigDecimal.ZERO
        }
        clear()
        this.scientific = scientific
        exponents = false
        show(keep)
    }

    /** Takes over a number from the clipboard. False if it isn't one: nothing changes then. */
    fun paste(text: String?): Boolean {
        if (error != null) return false
        val n = parse(text) ?: return false
        show(n)
        return true
    }

    // ------------------------------------------------------------------ Typing

    private fun type(e: Entry) {
        entry = e
        value = e.value
        given = true
    }

    private fun show(n: BigDecimal) {
        value = fit(n)
        entry = null
        given = true
    }

    private fun now(): BigDecimal = fit(entry?.value ?: value)

    private fun digit(d: Int) {
        val e = entry ?: Entry()
        type(
            when {
                e.exp != null -> (e.exp.trimStart('0') + d).let { if (it.length > 3) e else e.copy(exp = it) }
                e.digits == "0" -> e.copy(digits = "$d")
                e.digits.count { it != '.' } - (if (e.digits.startsWith("0.")) 1 else 0) >= SHOWN -> e
                else -> e.copy(digits = e.digits + d)
            }
        )
    }

    private fun shorter(e: Entry): Entry = when {
        e.exp == "0" || e.exp?.isEmpty() == true -> e.copy(exp = null, expMinus = false)
        e.exp != null -> e.copy(exp = e.exp.dropLast(1).ifEmpty { "0" })
        e.digits.length > 1 -> e.copy(digits = e.digits.dropLast(1))
        else -> Entry()
    }

    private fun sign() {
        val e = entry
        when {
            e == null -> show(value.negate())
            e.exp != null -> type(e.copy(expMinus = !e.expMinus))
            e.value.signum() != 0 || '.' in e.digits -> type(e.copy(minus = !e.minus))
        }
    }

    private fun clear() {
        error = null
        entry = Entry()
        value = BigDecimal.ZERO
        given = true
        open.clear()
        open += ArrayList<Pending>()
        again = null
        inverse = false
        hyperbolic = false
    }

    private fun fail(message: String) {
        clear()
        error = message
    }

    // ------------------------------------------------------------------ Steps

    private fun rank(op: CalcKey) = when {
        !scientific -> 0
        op == CalcKey.Pow || op == ROOT -> 2
        op == CalcKey.Add || op == CalcKey.Sub -> 0
        else -> 1
    }

    private fun operator(key: CalcKey) {
        val op = if (key == CalcKey.Pow && inverse) ROOT else key
        inverse = false
        val steps = open.last()
        var left = now()
        // Another operator right after one takes its place.
        if (!given && steps.isNotEmpty()) left = steps.removeAt(steps.lastIndex).left
        while (steps.isNotEmpty() && rank(steps.last().op) >= rank(op)) left = steps.removeAt(steps.lastIndex).let { calc(it.left, it.op, left) }
        steps += Pending(left, op)
        show(left)
        given = false
        again = null
    }

    private fun open() {
        if (open.size > DEEPEST) return
        open += ArrayList<Pending>()
        type(Entry())
    }

    /** Works out the innermost open part. */
    private fun close(): BigDecimal {
        val steps = if (open.size > 1) open.removeAt(open.lastIndex) else open[0]
        var n = now()
        while (steps.isNotEmpty()) n = steps.removeAt(steps.lastIndex).let { calc(it.left, it.op, n) }
        return n
    }

    private fun equals() {
        while (parentheses > 0) show(close())
        val last = open[0].lastOrNull()
        val n = now()
        if (last != null) {
            again = last.op to n
            show(close())
        } else {
            show(again?.let { (op, right) -> calc(n, op, right) } ?: n)
        }
    }

    private fun calc(a: BigDecimal, op: CalcKey, b: BigDecimal): BigDecimal = when (op) {
        CalcKey.Add -> add(a, b)
        CalcKey.Sub -> add(a, b.negate())
        CalcKey.Mul -> times(a, b)
        CalcKey.Div -> divide(a, b)
        CalcKey.Mod -> if (b.signum() == 0) throw Wrong(BY_ZERO) else fit(a.remainder(b))
        ROOT -> root(a, b)
        else -> power(a, b)
    }

    // ------------------------------------------------------------------ Arithmetic

    /** What is left of two nearly equal numbers beyond the digits that are kept is noise. */
    private fun add(a: BigDecimal, b: BigDecimal): BigDecimal {
        val sum = a.add(b, KEPT)
        if (sum.signum() != 0 && a.signum() != 0 && size(sum) < maxOf(size(a), size(b)) - 34) return BigDecimal.ZERO
        return fit(sum)
    }

    private fun times(a: BigDecimal, b: BigDecimal) = fit(a.multiply(b, KEPT))

    private fun divide(a: BigDecimal, b: BigDecimal): BigDecimal {
        if (b.signum() == 0) throw Wrong(if (a.signum() == 0) UNDEFINED else BY_ZERO)
        return fit(a.divide(b, KEPT))
    }

    private fun power(x: BigDecimal, y: BigDecimal): BigDecimal {
        if (y.signum() == 0) return BigDecimal.ONE
        if (x.signum() == 0) return if (y.signum() < 0) throw Wrong(BY_ZERO) else BigDecimal.ZERO
        val whole = whole(y)
        if (x.signum() < 0 && !whole) throw Wrong(INVALID)
        val digits = Math.log10(abs(mantissa(x))) + size(x)
        val big = digits * y.toDouble()
        if (big > LARGEST + 1.5) throw Wrong(OVERFLOW)
        if (big < -LARGEST - 1.5) return BigDecimal.ZERO
        if (whole && y.abs() <= BigDecimal(9999)) {
            val n = y.abs().intValueExact()
            // 1/x first where x^n itself would be too large to hold.
            return fit(if (y.signum() > 0) x.pow(n, KEPT) else BigDecimal.ONE.divide(x, WIDE).pow(n, KEPT))
        }
        val r = Math.pow(abs(x.toDouble()), y.toDouble())
        val odd = whole && y.remainder(TWO).signum() != 0
        return double(if (x.signum() < 0 && odd) -r else r)
    }

    /** The [y]-th root of [x]; of negative numbers too, where there is one. */
    private fun root(x: BigDecimal, y: BigDecimal): BigDecimal {
        if (y.signum() == 0) throw Wrong(UNDEFINED)
        if (x.signum() == 0) return if (y.signum() < 0) throw Wrong(BY_ZERO) else BigDecimal.ZERO
        if (y.compareTo(TWO) == 0) return sqrt(x)
        if (x.signum() < 0 && !(whole(y) && y.remainder(TWO).signum() != 0)) throw Wrong(INVALID)
        val r = Math.pow(abs(x.toDouble()), 1 / y.toDouble())
        return double(if (x.signum() < 0) -r else r)
    }

    private fun sqrt(x: BigDecimal): BigDecimal {
        if (x.signum() < 0) throw Wrong(INVALID)
        if (x.signum() == 0) return x
        // Newton, from the 16 digits a double gives: twice as many each time.
        val shift = size(x).let { it - Math.floorMod(it, 2) }
        val n = x.scaleByPowerOfTen(-shift)
        var r = BigDecimal(Math.sqrt(n.toDouble()))
        repeat(3) { r = r.add(n.divide(r, WIDE), WIDE).divide(TWO, WIDE) }
        return fit(r.scaleByPowerOfTen(shift / 2))
    }

    private fun factorial(x: BigDecimal): BigDecimal {
        if (x.signum() < 0 || !whole(x)) throw Wrong(INVALID)
        if (x > BigDecimal(MOST_FACTORIAL)) throw Wrong(OVERFLOW)
        return (2..x.intValueExact()).fold(BigDecimal.ONE) { f, n -> f.multiply(BigDecimal(n), KEPT) }
    }

    // ------------------------------------------------------------------ Functions

    private fun function(key: CalcKey, x: BigDecimal): BigDecimal = when (key) {
        CalcKey.Sqrt -> sqrt(x)
        CalcKey.Reciprocal -> divide(BigDecimal.ONE, x).also { if (x.signum() == 0) throw Wrong(BY_ZERO) }
        CalcKey.Square -> if (inverse) sqrt(x) else times(x, x)
        CalcKey.Cube -> if (inverse) double(Math.cbrt(x.toDouble())) else times(times(x, x), x)
        CalcKey.Factorial -> factorial(x)
        CalcKey.Whole -> x.setScale(0, RoundingMode.DOWN).let { if (inverse) x.subtract(it) else it }
        CalcKey.Ln -> if (inverse) exp(x) else double(Math.log(positive(x).toDouble()))
        CalcKey.Log -> when {
            !inverse -> double(Math.log10(positive(x).toDouble()))
            whole(x) && x.abs() < BigDecimal(1000) -> fit(BigDecimal.ONE.scaleByPowerOfTen(x.intValueExact()))
            else -> double(Math.pow(10.0, x.toDouble()))
        }
        CalcKey.Dms -> dms(x)
        CalcKey.Sin, CalcKey.Cos, CalcKey.Tan -> when {
            hyperbolic -> if (inverse) arcHyperbolic(key, x.toDouble()) else hyperbolic(key, x.toDouble())
            inverse -> arc(key, x)
            else -> circle(key, x)
        }
        else -> x
    }

    private fun positive(x: BigDecimal) = if (x.signum() <= 0) throw Wrong(INVALID) else x
    private fun exp(x: BigDecimal) = double(Math.exp(x.toDouble()))

    private val quarter get() = when (angle) { AngleUnit.Deg -> NINETY; AngleUnit.Grad -> HUNDRED; AngleUnit.Rad -> PI.divide(TWO, WIDE) }

    /** Counts quarter turns in decimals, so that sin 180 is 0 and tan 90 has no answer. */
    private fun circle(key: CalcKey, x: BigDecimal): BigDecimal {
        if (size(x) >= SHOWN) throw Wrong(INVALID) // no digits left to tell where on the circle it is
        val turns = x.divide(quarter, WIDE)
        val n = turns.setScale(0, RoundingMode.HALF_EVEN)
        val rest = turns.subtract(n).let { if (it.signum() != 0 && size(it) < -30 && size(it) < size(turns) - 25) BigDecimal.ZERO else it }
        val r = rest.toDouble() * Math.PI / 2
        val q = n.toBigInteger().mod(4.toBigInteger()).toInt()
        fun sin(at: Int): Double = when (at % 4) { 0 -> Math.sin(r); 1 -> Math.cos(r); 2 -> -Math.sin(r); else -> -Math.cos(r) }
        return when (key) {
            CalcKey.Sin -> double(sin(q))
            CalcKey.Cos -> double(sin(q + 1))
            else -> if (sin(q + 1) == 0.0) throw Wrong(INVALID) else double(sin(q) / sin(q + 1))
        }
    }

    private fun arc(key: CalcKey, x: BigDecimal): BigDecimal {
        if (key != CalcKey.Tan && x.abs() > BigDecimal.ONE) throw Wrong(INVALID)
        val d = x.toDouble()
        val r = when (key) { CalcKey.Sin -> Math.asin(d); CalcKey.Cos -> Math.acos(d); else -> Math.atan(d) }
        return double(when (angle) { AngleUnit.Rad -> r; AngleUnit.Deg -> r * 180 / Math.PI; AngleUnit.Grad -> r * 200 / Math.PI })
    }

    private fun hyperbolic(key: CalcKey, x: Double) =
        double(when (key) { CalcKey.Sin -> Math.sinh(x); CalcKey.Cos -> Math.cosh(x); else -> Math.tanh(x) })

    private fun arcHyperbolic(key: CalcKey, x: Double): BigDecimal {
        val a = abs(x)
        val r = when (key) {
            CalcKey.Sin -> if (a > 1e150) Math.log(a) + Math.log(2.0) else Math.log1p(a + a * a / (1 + Math.sqrt(1 + a * a)))
            CalcKey.Cos -> when {
                x < 1 -> throw Wrong(INVALID)
                x > 1e150 -> Math.log(x) + Math.log(2.0)
                else -> Math.log(x + Math.sqrt(x * x - 1))
            }
            else -> if (a >= 1) throw Wrong(INVALID) else 0.5 * Math.log1p(2 * a / (1 - a))
        }
        return double(if (x < 0) -r else r)
    }

    /** 1.5 degrees is 1.30: one degree, 30 minutes. */
    private fun dms(x: BigDecimal): BigDecimal {
        val sixty = BigDecimal(60)
        val a = x.abs()
        val whole = a.setScale(0, RoundingMode.DOWN)
        val r = if (inverse) {
            val m = a.subtract(whole).movePointRight(2)
            val minutes = m.setScale(0, RoundingMode.DOWN)
            val seconds = m.subtract(minutes).movePointRight(2)
            whole.add(minutes.divide(sixty, KEPT)).add(seconds.divide(BigDecimal(3600), KEPT))
        } else {
            val m = a.subtract(whole).multiply(sixty)
            val minutes = m.setScale(0, RoundingMode.DOWN)
            val seconds = m.subtract(minutes).multiply(sixty)
            whole.add(minutes.movePointLeft(2)).add(seconds.movePointLeft(4))
        }
        return if (x.signum() < 0) r.negate() else r
    }

    companion object {
        const val BY_ZERO = "Cannot divide by zero."
        const val INVALID = "Invalid input for function."
        const val UNDEFINED = "Result of function is undefined."
        const val OVERFLOW = "The result is too large."

        private const val SHOWN = 16
        private const val LARGEST = 308
        private const val MOST_FACTORIAL = 170
        private const val DEEPEST = 25
        private val KEPT = MathContext(40, RoundingMode.HALF_EVEN)
        private val WIDE = MathContext(60, RoundingMode.HALF_EVEN)
        /** x^y with Inv; not a button of its own. */
        private val ROOT = CalcKey.Inv
        private val TWO = BigDecimal(2)
        private val NINETY = BigDecimal(90)
        private val HUNDRED = BigDecimal(100)
        private val PI = BigDecimal("3.14159265358979323846264338327950288419716939937510582097494")

        private val NUMBER = Regex("""([+-]?)(\d*)(?:\.(\d*))?(?:[eE]([+-]?\d{1,4}))?""")
        private val GROUPED = Regex("""[+-]?\d{1,3}(,\d{3})+(\.\d*)?""")

        /** The power of ten of the first digit. */
        private fun size(x: BigDecimal) = x.precision() - x.scale() - 1
        private fun mantissa(x: BigDecimal) = x.scaleByPowerOfTen(-size(x)).toDouble()
        private fun whole(x: BigDecimal) = x.signum() == 0 || x.stripTrailingZeros().scale() <= 0

        private fun fit(x: BigDecimal): BigDecimal {
            val n = x.round(KEPT)
            if (n.signum() == 0 || size(n) < -LARGEST) return BigDecimal.ZERO
            if (size(n) > LARGEST) throw Wrong(OVERFLOW)
            return n
        }

        /** All a double has, unless its last digits only blur a round number: 0.49999999999999994 is 0.5. */
        private fun double(d: Double): BigDecimal {
            if (d.isNaN()) throw Wrong(INVALID)
            if (d.isInfinite()) throw Wrong(OVERFLOW)
            val sure = BigDecimal(d).round(MathContext(15, RoundingMode.HALF_EVEN))
            val round = sure.signum() == 0 || sure.stripTrailingZeros().precision() <= 12
            return fit(if (round) sure else BigDecimal(d).round(MathContext(17, RoundingMode.HALF_EVEN)))
        }

        /** One plain number, as people and programs write them; null for anything else. */
        fun parse(text: String?): BigDecimal? {
            val s = text?.takeIf { it.length <= 200 }?.trim()?.replace('\u2212', '-') ?: return null
            val plain = if (GROUPED.matches(s)) s.replace(",", "") else s
            val m = NUMBER.matchEntire(plain) ?: return null
            if (m.groupValues[2].isEmpty() && m.groupValues[3].isEmpty()) return null
            val n = BigDecimal("${m.groupValues[1]}${m.groupValues[2].ifEmpty { "0" }}.${m.groupValues[3].ifEmpty { "0" }}")
            return try {
                fit(n.scaleByPowerOfTen(m.groupValues[4].ifEmpty { "0" }.toInt()))
            } catch (_: Wrong) {
                null
            }
        }

        fun format(x: BigDecimal, exponents: Boolean = false): String {
            if (x.signum() == 0) return if (exponents) "0.e+0" else "0."
            val n = x.round(MathContext(SHOWN, RoundingMode.HALF_UP)).stripTrailingZeros()
            val e = size(n)
            if (!exponents && e < SHOWN && n.scale() <= SHOWN + 1) return n.toPlainString().let { if ('.' in it) it else "$it." }
            val digits = n.unscaledValue().abs().toString()
            return (if (n.signum() < 0) "-" else "") + digits[0] + "." + digits.drop(1) + (if (e < 0) "e-" else "e+") + abs(e)
        }

        /** The display in words that a screen reader says well. */
        fun spoken(display: String): String {
            if (display.isEmpty() || display.last() == '.' && display.any { it.isLetter() && it != 'e' }) return display
            val (n, e) = display.split('e').let { it[0].removeSuffix(".") to it.getOrNull(1) }
            fun sign(s: String) = s.replace("-", "minus ").removePrefix("+")
            return sign(n) + if (e == null) "" else " times 10 to the power ${sign(e)}"
        }

        /** The button for a key of a keyboard; the letters are those of the original. */
        fun keyFor(c: Char, scientific: Boolean): CalcKey? = when (c) {
            in '0'..'9' -> CalcKey.entries[c - '0']
            '.', ',' -> CalcKey.Point
            '+' -> CalcKey.Add
            '-' -> CalcKey.Sub
            '*' -> CalcKey.Mul
            '/' -> CalcKey.Div
            '=', '\n', '\r' -> CalcKey.Equals
            '\b' -> CalcKey.Back
            '\u001b' -> CalcKey.C
            'r', 'R' -> CalcKey.Reciprocal
            '%' -> if (scientific) CalcKey.Mod else CalcKey.Percent
            '@' -> if (scientific) CalcKey.Square else CalcKey.Sqrt
            else -> if (!scientific) null else when (c.lowercaseChar()) {
                '(' -> CalcKey.Open
                ')' -> CalcKey.Close
                '!' -> CalcKey.Factorial
                '#' -> CalcKey.Cube
                ';' -> CalcKey.Whole
                'y', '^' -> CalcKey.Pow
                's' -> CalcKey.Sin
                'o' -> CalcKey.Cos
                't' -> CalcKey.Tan
                'n' -> CalcKey.Ln
                'l' -> CalcKey.Log
                'p' -> CalcKey.Pi
                'x', 'e' -> CalcKey.Exp
                'i' -> CalcKey.Inv
                'h' -> CalcKey.Hyp
                'v' -> CalcKey.FE
                'm' -> CalcKey.Dms
                else -> null
            }
        }
    }
}
