package dev.win95.launcher.saver

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/** The screen savers of Display Properties and of Android's own "Screen saver" setting. */
enum class SaverKind(val label: String) { None("(None)"), Windows("Flying Windows"), Pipes("3D Pipes"), Stars("Starfield") }

/** Draws one screen saver for as long as it is on screen. */
class SaverView(context: Context, private val kind: SaverKind) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var last = 0L
    private val flyers = Flyers(if (kind == SaverKind.Stars) 220 else 36)
    private var pipes: Pipes? = null

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val now = SystemClock.uptimeMillis()
        val seconds = if (last == 0L) 0f else min(100L, now - last) / 1000f
        last = now
        canvas.drawColor(Color.BLACK)
        when (kind) {
            SaverKind.Windows -> flyers.step(seconds, width, height) { x, y, size, f -> window(canvas, x, y, size, f) }
            SaverKind.Stars -> flyers.step(seconds, width, height) { x, y, size, _ ->
                paint.color = Color.WHITE
                canvas.drawCircle(x, y, max(1f, size * 0.06f), paint)
            }
            SaverKind.Pipes -> {
                val p = pipes?.takeIf { it.picture.width == width && it.picture.height == height }
                    ?: Pipes(width, height).also { pipes = it }
                p.step(seconds)
                canvas.drawBitmap(p.picture, 0f, 0f, null)
            }
            SaverKind.None -> return
        }
        // Pipes grow a piece at a time; the others move every frame.
        if (kind == SaverKind.Pipes) postInvalidateDelayed(40) else postInvalidateOnAnimation()
    }

    override fun onDetachedFromWindow() {
        pipes = null
        super.onDetachedFromWindow()
    }

    /** A little window of our own: grey frame, coloured title bar with its buttons, white inside. */
    private fun window(canvas: Canvas, x: Float, y: Float, size: Float, f: Flyers.Flyer) {
        val w = size * 1.3f
        val h = size
        val edge = max(1f, size * 0.05f)
        fun box(l: Float, t: Float, r: Float, b: Float, color: Int) {
            paint.color = color
            canvas.drawRect(x + l, y + t, x + r, y + b, paint)
        }
        box(-w / 2, -h / 2, w / 2, h / 2, Color.rgb(192, 192, 192))
        box(-w / 2 + edge, -h / 2 + edge, w / 2 - edge, -h / 2 + h * 0.24f, BARS[f.color % BARS.size])
        var right = w / 2 - edge * 2
        repeat(3) {
            box(right - h * 0.12f, -h / 2 + edge * 2, right, -h / 2 + h * 0.24f - edge, Color.rgb(192, 192, 192))
            right -= h * 0.15f
        }
        box(-w / 2 + edge * 2, -h / 2 + h * 0.3f, w / 2 - edge * 2, h / 2 - edge * 2, Color.WHITE)
    }

    private companion object {
        val BARS = intArrayOf(Color.rgb(0, 0, 160), Color.rgb(200, 30, 30), Color.rgb(0, 140, 60), Color.rgb(210, 150, 0))
    }
}

/** Things coming towards you out of the middle of the screen, the far ones first. */
private class Flyers(count: Int) {
    class Flyer(var x: Float, var y: Float, var z: Float, var color: Int)

    private val all = List(count) { fresh(Flyer(0f, 0f, 0f, 0), Random.nextFloat()) }

    private fun fresh(f: Flyer, depth: Float) = f.apply {
        x = Random.nextFloat() * 2 - 1
        y = Random.nextFloat() * 2 - 1
        z = 0.08f + depth * 0.92f
        color = Random.nextInt(4)
    }

    fun step(seconds: Float, width: Int, height: Int, draw: (Float, Float, Float, Flyer) -> Unit) {
        val reach = max(width, height) / 2f
        for (f in all) f.z -= seconds * 0.16f
        for (f in all.sortedByDescending { it.z }) {
            val x = width / 2f + f.x / f.z * reach * 0.35f
            val y = height / 2f + f.y / f.z * reach * 0.35f
            val size = reach * 0.022f / f.z
            if (f.z <= 0.08f || x < -size || x > width + size || y < -size || y > height + size) fresh(f, 1f)
            else draw(x, y, size, f)
        }
    }
}

/**
 * Pipes growing through a box of places, seen a little from above and to the side. Each new piece
 * is painted onto what is there, so the picture builds up and then starts over.
 */
private class Pipes(width: Int, height: Int) {
    val picture: Bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(picture)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND }
    private val cell = min(width, height) / 9f
    private val cols = (width / cell).toInt()
    private val rows = (height / cell).toInt()
    private val deep = 6

    private data class At(val x: Int, val y: Int, val z: Int)

    private val used = HashSet<At>()
    private var head: At? = null
    private var way = At(1, 0, 0)
    private var color = 0
    private var pieces = 0
    /** How long the pipe being laid is: a new one, in another colour, starts before long. */
    private var run = 0
    private var waited = 0f

    fun step(seconds: Float) {
        waited += seconds
        if (waited < 0.045f) return
        waited = 0f
        grow()
    }

    private fun screen(a: At): Pair<Float, Float> {
        // Further back is smaller and closer to the middle.
        val s = 1f - a.z * 0.07f
        val x = (a.x + 0.5f) * cell - picture.width / 2f
        val y = (a.y + 0.5f) * cell - picture.height / 2f
        return picture.width / 2f + x * s + a.z * cell * 0.12f to picture.height / 2f + y * s - a.z * cell * 0.1f
    }

    private fun free(a: At) = a.x in 0 until cols && a.y in 0 until rows && a.z in 0 until deep && a !in used

    private fun grow() {
        if (pieces > 320) {
            picture.eraseColor(Color.TRANSPARENT)
            used.clear()
            head = null
            pieces = 0
        }
        val from = head ?: run {
            val start = (0..30).map { At(Random.nextInt(cols), Random.nextInt(rows), Random.nextInt(deep)) }.firstOrNull(::free)
                ?: run { pieces = 1000; return }
            color = (color + 1 + Random.nextInt(COLORS.size - 1)) % COLORS.size
            run = 0
            used.add(start)
            head = start
            ball(start)
            return
        }
        val turns = WAYS.filter { free(At(from.x + it.x, from.y + it.y, from.z + it.z)) }
        if (turns.isEmpty() || ++run > 45) {
            ball(from)
            head = null
            return
        }
        val next = if (way in turns && Random.nextFloat() < 0.7f) way else turns.random()
        if (next != way) ball(from)
        way = next
        val to = At(from.x + next.x, from.y + next.y, from.z + next.z)
        val a = screen(from)
        val b = screen(to)
        // Dark and wide, then narrower and lighter, off to the lit side: it looks round.
        val wide = cell * 0.34f * (1f - (from.z + to.z) * 0.035f)
        for ((i, shade) in SHADES.withIndex()) {
            paint.color = shade(COLORS[color], shade, from.z)
            paint.strokeWidth = wide * (1f - i * 0.28f)
            val off = -wide * 0.08f * i
            canvas.drawLine(a.first + off, a.second + off, b.first + off, b.second + off, paint)
        }
        used.add(to)
        head = to
        pieces++
    }

    private fun ball(a: At) {
        val (x, y) = screen(a)
        val r = cell * 0.23f * (1f - a.z * 0.07f)
        for ((i, shade) in SHADES.withIndex()) {
            paint.color = shade(COLORS[color], shade, a.z)
            val off = -r * 0.16f * i
            canvas.drawCircle(x + off, y + off, r * (1f - i * 0.28f), paint)
        }
    }

    private fun shade(color: Int, amount: Float, depth: Int): Int {
        val far = 1f - depth * 0.08f
        fun part(c: Int) = ((if (amount <= 1f) c * amount else c + (255 - c) * (amount - 1f)) * far).toInt().coerceIn(0, 255)
        return Color.rgb(part(Color.red(color)), part(Color.green(color)), part(Color.blue(color)))
    }

    private companion object {
        val SHADES = floatArrayOf(0.45f, 0.85f, 1.45f)
        val WAYS = listOf(At(1, 0, 0), At(-1, 0, 0), At(0, 1, 0), At(0, -1, 0), At(0, 0, 1), At(0, 0, -1))
        val COLORS = intArrayOf(
            Color.rgb(200, 40, 40), Color.rgb(40, 170, 70), Color.rgb(50, 90, 210), Color.rgb(200, 170, 40),
            Color.rgb(160, 60, 180), Color.rgb(40, 170, 180), Color.rgb(180, 180, 190),
        )
    }
}
