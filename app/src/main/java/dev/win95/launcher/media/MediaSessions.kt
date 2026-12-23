package dev.win95.launcher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.app.NotificationManagerCompat

/**
 * The phone's current media session, read for the Active Desktop Media Player module. Other apps'
 * sessions are only readable through the supported route: the user grants "Device & app
 * notifications" access and this package reads them as a notification listener. Until then
 * [granted] is false and the module shows how to turn it on.
 *
 * All state lives here so the panel, which comes and goes, doesn't have to re-register anything:
 * the system tells this service when it should be listening, and the panel just reads the fields.
 */
object MediaSessions {
    var granted by mutableStateOf(false)
        private set
    /** Which app is playing, e.g. "Spotify". */
    var appName by mutableStateOf<String?>(null)
        private set
    var title by mutableStateOf<String?>(null)
        private set
    var artist by mutableStateOf<String?>(null)
        private set
    var playing by mutableStateOf(false)
        private set
    var canPrev by mutableStateOf(false)
        private set
    var canNext by mutableStateOf(false)
        private set
    var canStop by mutableStateOf(false)
        private set

    /** The current track's artwork, when the session supplies one. */
    var albumArt by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set

    /** PlaybackState state: position at [stateAtMs], and the speed to project it forward with. */
    var positionMs by mutableStateOf(0L)
        private set
    var stateAtMs by mutableStateOf(0L)
        private set
    var speed by mutableStateOf(0f)
        private set
    var durationMs by mutableStateOf(0L)
        private set

    /** Where the playhead is right now, projected from the last state the session reported. */
    fun positionNow(): Long {
        if (!playing) return positionMs
        val at = positionMs + ((android.os.SystemClock.elapsedRealtime() - stateAtMs) * speed).toLong()
        return if (durationMs > 0) at.coerceIn(0, durationMs) else at.coerceAtLeast(0)
    }

    private var controller: MediaController? = null
    private var mgr: MediaSessionManager? = null
    private val listenerComponent: ComponentName
        get() {
            val ctx = ContextHolder.app
                ?: throw IllegalStateException("MediaSessions.refresh() hasn't run yet")
            return ComponentName(ctx, MediaListener::class.java)
        }
    private var sessionsChanged: MediaSessionManager.OnActiveSessionsChangedListener? = null
    private var controllerCallback: MediaController.Callback? = null

    /** Brings the readout up to date; safe to call often (the panel does, once a second). */
    fun refresh(context: Context) {
        val ctx = ContextHolder.hold(context)
        val nowGranted = NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName)
        if (nowGranted != granted) {
            granted = nowGranted
            if (!nowGranted) clear()
        }
        if (!granted) return
        if (mgr == null) {
            mgr = ctx.getSystemService(MediaSessionManager::class.java)
            // Sessions appearing/disappearing (music starting, being closed) re-pick the best one.
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { _ -> pick() }
            sessionsChanged = listener
            try {
                mgr?.addOnActiveSessionsChangedListener(listener, listenerComponent, null)
            } catch (_: SecurityException) {
                granted = false
                return
            }
        }
        pick()
    }

    private fun pick() {
        val m = mgr ?: return
        val sessions = try {
            m.getActiveSessions(listenerComponent)
        } catch (_: SecurityException) {
            granted = false
            clear()
            return
        }
        // Prefer a session that is actively playing; else the first one there is.
        val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
        setController(best)
    }

    private fun setController(c: MediaController?) {
        if (controller === c) {
            readout()
            return
        }
        controllerCallback?.let { cb -> controller?.unregisterCallback(cb) }
        controller = c
        if (c == null) {
            clear()
            return
        }
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = readout()
            override fun onMetadataChanged(metadata: android.media.MediaMetadata?) = readout()
        }
        controllerCallback = cb
        try {
            c.registerCallback(cb)
        } catch (_: Exception) {
        }
        readout()
    }

    private fun readout() {
        val c = controller ?: return clear()
        appName = c.packageName
        val md = c.metadata
        title = md?.getString(android.media.MediaMetadata.METADATA_KEY_TITLE)
        artist = md?.getString(android.media.MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(android.media.MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        durationMs = md?.getLong(android.media.MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        albumArt = when {
            md == null -> null
            else -> md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md.getBitmap(android.media.MediaMetadata.METADATA_KEY_ART)
        }?.let { art ->
            // The panel draws it at ~34dp; a full-size bitmap would only waste memory.
            val scaled = if (art.width > 256 || art.height > 256) {
                val f = 256f / maxOf(art.width, art.height)
                Bitmap.createScaledBitmap(art, (art.width * f).toInt().coerceAtLeast(1), (art.height * f).toInt().coerceAtLeast(1), true)
            } else art
            scaled.asImageBitmap()
        }
        val s = c.playbackState
        playing = s?.state == PlaybackState.STATE_PLAYING
        positionMs = s?.position ?: 0L
        stateAtMs = s?.lastPositionUpdateTime ?: 0L
        speed = if (playing) (s?.playbackSpeed ?: 1f) else 0f
        val actions = s?.actions ?: 0L
        canPrev = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L
        canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L
        canStop = actions and PlaybackState.ACTION_STOP != 0L
    }

    private fun clear() {
        controller = null
        appName = null
        title = null
        artist = null
        playing = false
        positionMs = 0
        stateAtMs = 0
        speed = 0f
        durationMs = 0
        canPrev = false
        canNext = false
        canStop = false
        albumArt = null
    }

    // ---- transport controls -------------------------------------------------------------------

    fun playPause() = controller?.transportControls?.let { if (playing) it.pause() else it.play() }
    fun previous() = controller?.transportControls?.skipToPrevious()
    fun next() = controller?.transportControls?.skipToNext()
    fun stop() = controller?.transportControls?.stop()

    fun seekTo(target: Long) {
        controller?.transportControls?.seekTo(target)
        positionMs = target
        stateAtMs = android.os.SystemClock.elapsedRealtime()
    }

    /** Opens Android's notification-listener settings, where access is granted. */
    fun openSettings(context: Context) {
        try {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
        }
    }
}

/**
 * Declared but passive: its existence is what lets the user grant this package notification
 * access, and access being granted is what makes MediaSessionManager work. The system binds it on
 * its own schedule; the panel does not depend on the connection.
 */
class MediaListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        // The panel may be open already; make the readout live.
        ContextHolder.hold(this)
        MediaSessions.refresh(this)
    }
}

/** Keeps one application context for the object, which outlives activities. */
private object ContextHolder {
    var app: Context? = null

    fun hold(context: Context): Context {
        val current = app
        if (current != null) return current
        app = context.applicationContext
        return app!!
    }
}
