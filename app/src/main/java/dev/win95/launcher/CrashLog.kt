package dev.win95.launcher

import android.content.Context
import java.io.File

/**
 * Records a crash so the next start can say what happened (Windows-style), and avoids crash loops:
 * after a crash soon after starting, the next start doesn't switch the optional extras (PC
 * connection, lock screen) back on by itself, so the launcher always opens and can update itself.
 */
object CrashLog {
    private const val FILE = "last_crash.txt"
    /** A crash within this long of starting counts as a startup crash. */
    private const val STARTUP_MS = 15_000L

    @Volatile private var startedAt = 0L
    @Volatile private var installed = false

    /** True when the previous run crashed while starting: skip the extras this time. */
    var safeMode = false
        private set

    fun install(ctx: Context) {
        if (installed) return
        installed = true
        startedAt = System.currentTimeMillis()
        val app = ctx.applicationContext
        val f = File(app.filesDir, FILE)
        safeMode = f.exists() && f.readText().startsWith("startup")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                val kind = if (System.currentTimeMillis() - startedAt < STARTUP_MS) "startup" else "running"
                f.writeText("$kind\nVersion ${BuildConfig.VERSION_NAME}\n${e.stackTraceToString().take(6000)}")
            } catch (_: Throwable) {
            }
            previous?.uncaughtException(thread, e)
        }
    }

    /** The last crash report (and forget it), or null. */
    fun take(ctx: Context): String? {
        val f = File(ctx.applicationContext.filesDir, FILE)
        if (!f.exists()) return null
        val text = f.readText().substringAfter('\n')
        f.delete()
        return text
    }
}
