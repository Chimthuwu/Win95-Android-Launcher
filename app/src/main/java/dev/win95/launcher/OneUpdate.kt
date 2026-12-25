package dev.win95.launcher

import java.util.concurrent.atomic.AtomicBoolean

/**
 * The order of an update and the lock around it: one at a time, and nothing is installed that wasn't
 * checked. What the steps do is up to the caller (Updater), so this can be tested without a phone.
 */
internal class OneUpdate {
    private val busy = AtomicBoolean(false)

    /** Blocking. False, with nothing done, while another run is going on. */
    fun <T> run(
        cancelled: () -> Boolean,
        download: () -> T,
        check: (T) -> Unit,
        install: (T) -> Unit,
        cleanUp: () -> Unit,
    ): Boolean {
        if (!busy.compareAndSet(false, true)) return false
        try {
            try {
                val file = download()
                check(file)
                if (cancelled()) throw UpdateDownload.Refused("The download was stopped.")
                install(file)
                return true
            } finally {
                cleanUp()
            }
        } finally {
            busy.set(false)
        }
    }
}
