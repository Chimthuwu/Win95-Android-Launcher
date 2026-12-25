package dev.win95.launcher

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class TransferPhase {
    Preparing, Waiting, Transferring, Verifying, Finalizing, Done, Cancelled, Failed;

    val over get() = this == Done || this == Cancelled || this == Failed
}

enum class TransferKind { Sync, Files, App }

/** One copying operation: what the Copying... window shows of it. */
data class Transfer(
    val id: String,
    val kind: TransferKind,
    val phase: TransferPhase = TransferPhase.Preparing,
    /** The file (or program) being copied now. */
    val name: String = "",
    val toPhone: Boolean = true,
    /** Folder on the phone, if that says something. */
    val place: String = "",
    val bytes: Long = 0,
    /** null: not known. */
    val totalBytes: Long? = null,
    /** Files that are completely done. */
    val files: Int = 0,
    val totalFiles: Int? = null,
    /** Both sides had changed this file: the other version is being kept beside it. */
    val conflict: Boolean = false,
    /** How it ended, in words. */
    val result: String = "",
    val canCancel: Boolean = false,
    val cancelling: Boolean = false,
    /** Tells one run of a repeating operation (a sync) from the next. */
    val run: String = "",
    // For the time that is left.
    val touchedAt: Long = 0,
    val movedAt: Long = 0,
    val movingSince: Long = 0,
    val rate: Double = 0.0,
    val rateAt: Long = 0,
    val rateBytes: Long = 0,
) {
    val active get() = !phase.over

    /** 0..1, or null when nobody knows. Everything only when it really is finished. */
    val fraction: Float?
        get() = when {
            phase == TransferPhase.Done -> 1f
            phase == TransferPhase.Preparing || phase == TransferPhase.Waiting -> null
            (totalBytes ?: 0) > 0 -> (bytes.toDouble() / totalBytes!!).toFloat().coerceIn(0f, 0.99f)
            totalBytes != null && (totalFiles ?: 0) > 0 -> (files.toFloat() / totalFiles!!).coerceIn(0f, 0.99f)
            else -> null
        }

    /** Is anything arriving? */
    fun moving(now: Long) = phase == TransferPhase.Transferring && !cancelling && now - movedAt <= STALLED_MS

    /** Only once there is enough to go by, and not while it is stuck. */
    fun secondsLeft(now: Long): Long? {
        val total = totalBytes ?: return null
        if (!moving(now) || rate <= 0.0 || movedAt - movingSince < 3000) return null
        return Math.ceil((total - bytes).coerceAtLeast(0) / rate / 1000).toLong()
    }

    val title: String
        get() = when (kind) {
            TransferKind.Sync -> if (active) "Synchronizing My Briefcase..." else "My Briefcase"
            TransferKind.Files -> if (active) "Copying..." else "Copy"
            TransferKind.App -> if (active) "Receiving Application..." else "Receive Application"
        }

    /** What is going on, in a few words. */
    val doing: String
        get() = when (phase) {
            TransferPhase.Preparing -> if (kind == TransferKind.Sync) "Looking for changes..." else "Preparing..."
            TransferPhase.Waiting -> "Waiting for the PC to connect..."
            TransferPhase.Transferring -> when {
                conflict -> "Changed on both sides: keeping both versions"
                kind == TransferKind.App && place.isEmpty() -> "Downloading"
                toPhone -> "Copying to this phone"
                else -> "Copying to the PC"
            }
            TransferPhase.Verifying -> "Checking the copy..."
            TransferPhase.Finalizing -> if (kind == TransferKind.App) "Handing it to Android..." else "Applying changes..."
            TransferPhase.Done, TransferPhase.Cancelled, TransferPhase.Failed -> result
        }

    /** What a screen reader is told by itself: turns in the work, not every file or byte. */
    val spoken: String
        get() = when {
            !active -> result
            cancelling -> "Cancelling"
            kind == TransferKind.Sync && (phase == TransferPhase.Verifying || phase == TransferPhase.Finalizing) -> SYNCING
            kind == TransferKind.Sync && phase == TransferPhase.Transferring -> SYNCING
            else -> doing
        }

    companion object {
        const val STALLED_MS = 5000L
        private const val SYNCING = "Copying changes"
    }
}

/** "About 2 minutes left". */
fun timeLeftWords(seconds: Long): String = when {
    seconds < 5 -> "A few seconds left"
    seconds < 60 -> "About ${(seconds + 4) / 5 * 5} seconds left"
    seconds < 90 -> "About a minute left"
    seconds < 3600 -> "About ${(seconds + 30) / 60} minutes left"
    else -> "More than an hour left"
}

/**
 * Every copying operation, whether its window is open or not. Used from several threads; each
 * operation has its own numbers. Whoever does the copying tells it here, so nothing is estimated.
 */
class Transfers(private val now: () -> Long = System::currentTimeMillis) {
    private val flow = MutableStateFlow<List<Transfer>>(emptyList())
    val all: StateFlow<List<Transfer>> get() = flow

    operator fun get(id: String): Transfer? = flow.value.firstOrNull { it.id == id }

    /** Starts [t] unless it is running already; a finished one with its id makes way. */
    @Synchronized
    fun begin(t: Transfer): Boolean {
        val old = get(t.id)
        if (old != null && old.active) return false
        val finished = flow.value.filter { !it.active && it.id != t.id }.takeLast(KEEP)
        flow.value = finished + flow.value.filter { it.active } + t.copy(touchedAt = now())
        return true
    }

    /** Changes a running operation. What arrives after its end, or would make it go back, is ignored. */
    @Synchronized
    fun update(id: String, change: (Transfer) -> Transfer) = replace(id) { old ->
        val t = now()
        val new = change(old)
        val total = new.totalBytes?.coerceAtLeast(0)
        val bytes = new.bytes.coerceAtLeast(old.bytes).let { if (total != null) it.coerceAtMost(total) else it }
        val files = new.files.coerceAtLeast(old.files).let { if (new.totalFiles != null) it.coerceAtMost(new.totalFiles) else it }
        val out = new.copy(bytes = bytes, totalBytes = total, files = files, touchedAt = t)
        when {
            out.phase != TransferPhase.Transferring -> out
            old.movedAt == 0L || t - old.movedAt > Transfer.STALLED_MS ->
                out.copy(movedAt = t, movingSince = t, rate = 0.0, rateAt = t, rateBytes = bytes)
            t - old.rateAt >= 1000 -> {
                val speed = (bytes - old.rateBytes).toDouble() / (t - old.rateAt)
                out.copy(
                    movedAt = if (bytes > old.bytes || files > old.files) t else old.movedAt,
                    rate = if (old.rate == 0.0) speed else old.rate * 0.7 + speed * 0.3, rateAt = t, rateBytes = bytes,
                )
            }
            bytes > old.bytes || files > old.files -> out.copy(movedAt = t)
            else -> out
        }
    }

    @Synchronized
    fun finish(id: String, phase: TransferPhase, result: String) =
        replace(id) { it.copy(phase = phase, result = result, canCancel = false, cancelling = false, touchedAt = now()) }

    /** Marks it as being cancelled; false if it can't be (any more). Whoever copies then stops and says so. */
    @Synchronized
    fun cancel(id: String): Boolean {
        val t = get(id) ?: return false
        if (!t.active || !t.canCancel || t.cancelling) return false
        replace(id) { it.copy(cancelling = true) }
        return true
    }

    /** The step after which there is no way back. False: it was cancelled just before. */
    @Synchronized
    fun pointOfNoReturn(id: String): Boolean {
        val t = get(id) ?: return true
        if (t.cancelling) return false
        replace(id) { it.copy(phase = TransferPhase.Finalizing, canCancel = false) }
        return true
    }

    /** Gives a running operation another id, keeping what is known of it. */
    @Synchronized
    fun rename(from: String, to: String): Boolean {
        val t = get(from)?.takeIf { it.active } ?: return false
        if (get(to)?.active == true) {
            remove(from)
            return true
        }
        flow.value = flow.value.filter { it.id != to }.map { if (it.id == from) t.copy(id = to) else it }
        return true
    }

    @Synchronized
    fun remove(id: String) {
        flow.value = flow.value.filter { it.id != id }
    }

    /** Copies the PC began and left without a word. */
    @Synchronized
    fun expire(quietMs: Long = 90_000) {
        val limit = now() - quietMs
        flow.value.filter { it.active && it.kind != TransferKind.Sync && it.id.startsWith(FILES) && it.touchedAt < limit }
            .forEach { finish(it.id, TransferPhase.Failed, "The PC stopped copying. What was not finished is not on the phone.") }
    }

    private fun replace(id: String, change: (Transfer) -> Transfer) {
        flow.value = flow.value.map { if (it.id == id && it.active) change(it) else it }
    }

    companion object {
        const val FILES = "files:"
        const val SYNC = "sync:"
        /** A sync the user asked for while no PC was connected. */
        const val SYNC_WAITING = "sync:waiting"
        const val UPDATE = "update"
        private const val KEEP = 4
    }
}
