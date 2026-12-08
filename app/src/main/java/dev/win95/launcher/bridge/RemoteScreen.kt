package dev.win95.launcher.bridge

import android.app.Activity
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.PixelCopy
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Lets the PC see and operate the launcher's own screen: it copies what the launcher's window shows
 * and feeds taps, drags, scrolling and typing into it as if they came from the touchscreen.
 *
 * Only the launcher's own window is reachable (no extra permissions): when another app is in front,
 * [capture] gives null and input is ignored. Every method must be called on the main thread.
 */
class RemoteScreen(private val activity: Activity) {

    private val main = Handler(Looper.getMainLooper())
    private var downTime = 0L
    private var pointerDown = false
    private var lastX = 0f
    private var lastY = 0f

    /** Set by the activity from onStart / onStop. */
    var visible = false

    private val view get() = activity.window.decorView

    /** Copies the window, scaled to at most [maxWidth] pixels wide. [done] runs on the main thread. */
    fun capture(maxWidth: Int, done: (Bitmap?) -> Unit) {
        val w = view.width
        val h = view.height
        if (!visible || w <= 0 || h <= 0) {
            done(null)
            return
        }
        val scale = min(1f, maxWidth.toFloat() / w)
        val bmp = Bitmap.createBitmap(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()), Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(activity.window, bmp, { result ->
                if (result == PixelCopy.SUCCESS) done(bmp) else {
                    bmp.recycle()
                    done(null)
                }
            }, main)
        } catch (e: IllegalArgumentException) {
            // The window has no surface right now (being torn down, or not drawn yet).
            bmp.recycle()
            done(null)
        }
    }

    /** A finger going [action] ("down", "move", "up", "cancel") at a point given as fractions of the screen. */
    fun touch(action: String, fx: Float, fy: Float) {
        if (!visible) {
            pointerDown = false
            return
        }
        val x = fx.coerceIn(0f, 1f) * view.width
        val y = fy.coerceIn(0f, 1f) * view.height
        val now = SystemClock.uptimeMillis()
        val a = when (action) {
            "down" -> {
                if (pointerDown) dispatch(MotionEvent.ACTION_CANCEL, lastX, lastY, now)
                downTime = now
                pointerDown = true
                MotionEvent.ACTION_DOWN
            }
            "move" -> if (pointerDown) MotionEvent.ACTION_MOVE else return
            "up" -> if (pointerDown) MotionEvent.ACTION_UP else return
            "cancel" -> if (pointerDown) MotionEvent.ACTION_CANCEL else return
            else -> return
        }
        if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) pointerDown = false
        lastX = x
        lastY = y
        dispatch(a, x, y, now)
    }

    /**
     * A mouse wheel turn, played as a short finger drag so every list scrolls the way it does under a
     * finger. [dy] is a fraction of the screen height; positive scrolls the content up (wheel down).
     * The drag holds still before lifting, so it doesn't fling.
     */
    fun scroll(fx: Float, fy: Float, dy: Float) {
        if (!visible || pointerDown) return
        val x = fx.coerceIn(0f, 1f) * view.width
        val y0 = fy.coerceIn(0f, 1f) * view.height
        val dist = dy.coerceIn(-1f, 1f) * view.height
        val t0 = SystemClock.uptimeMillis()
        downTime = t0
        dispatch(MotionEvent.ACTION_DOWN, x, y0, t0)
        for (i in 1..6) dispatch(MotionEvent.ACTION_MOVE, x, y0 - dist * i / 6f, t0 + i * 16L)
        dispatch(MotionEvent.ACTION_MOVE, x, y0 - dist, t0 + 300L)
        dispatch(MotionEvent.ACTION_UP, x, y0 - dist, t0 + 320L)
    }

    private fun dispatch(action: Int, x: Float, y: Float, time: Long) {
        val ev = MotionEvent.obtain(downTime, time, action, x, y, 0)
        ev.source = InputDevice.SOURCE_TOUCHSCREEN
        try {
            view.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    /** Types [text] into whatever box has focus, like a hardware keyboard. */
    fun type(text: String) {
        if (!visible) return
        val map = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD)
        for (ch in text) {
            val events = map.getEvents(charArrayOf(ch)) ?: continue // no key for it on this keymap
            events.forEach { activity.dispatchKeyEvent(it) }
        }
    }

    /** A named key from the PC keyboard; "Escape" works like the phone's Back button. */
    fun key(name: String) {
        val code = KEYS[name] ?: return
        if (!visible && code != KeyEvent.KEYCODE_BACK) return
        val now = SystemClock.uptimeMillis()
        activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        activity.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    companion object {
        /** Widest frame sent to the PC, in pixels. */
        const val FRAME_WIDTH = 540

        private val KEYS = mapOf(
            "Enter" to KeyEvent.KEYCODE_ENTER,
            "Backspace" to KeyEvent.KEYCODE_DEL,
            "Delete" to KeyEvent.KEYCODE_FORWARD_DEL,
            "Tab" to KeyEvent.KEYCODE_TAB,
            "Escape" to KeyEvent.KEYCODE_BACK,
            "ArrowLeft" to KeyEvent.KEYCODE_DPAD_LEFT,
            "ArrowRight" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "ArrowUp" to KeyEvent.KEYCODE_DPAD_UP,
            "ArrowDown" to KeyEvent.KEYCODE_DPAD_DOWN,
            "Home" to KeyEvent.KEYCODE_MOVE_HOME,
            "End" to KeyEvent.KEYCODE_MOVE_END,
        )
    }
}
