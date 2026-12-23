package dev.win95.launcher

import android.os.SystemClock
import android.util.Log

/**
 * Diagnostic logging for the desktop-refresh investigation (the "for a couple of seconds only the
 * system icons are there" report). Everything interesting about app loading, catalogue swaps,
 * pruning and grid reconciliation goes through here under one tag:
 *
 *     adb logcat -s Win95Diag
 */
object Diag {
    private const val TAG = "Win95Diag"

    /** Set when this object is first touched: the process's birth, to tell restarts apart. */
    val processStartedAt: Long = SystemClock.elapsedRealtime()

    /** How long the process has been up, for "is this a fresh process or a recreated activity?" */
    fun uptime(): String {
        val ms = SystemClock.elapsedRealtime() - processStartedAt
        return if (ms < 10_000) "${ms}ms" else "${ms / 1000}s"
    }

    fun d(message: String) {
        Log.d(TAG, message)
    }

    fun w(message: String, error: Throwable? = null) {
        Log.w(TAG, message, error)
    }

    /** Times a block; returns its value and logs the duration even when it throws. */
    inline fun <T> time(what: String, block: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        try {
            return block()
        } finally {
            d("$what took ${SystemClock.elapsedRealtime() - start}ms")
        }
    }
}
