package dev.win95.launcher.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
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
    val playing: Boolean get() = timeline.playback.playing
    /** Something is loaded in the player, even if paused or without a title. */
    val active: Boolean get() = timeline.playback.active
    var canPrev by mutableStateOf(false)
        private set
    var canNext by mutableStateOf(false)
        private set
    var canStop by mutableStateOf(false)
        private set

    /** The current track's artwork, when the session supplies one. */
    var albumArt by mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null)
        private set

    /** The playhead: where it is, and moving it. */
    val timeline = Timeline(SystemClock::elapsedRealtime) { to -> tell { it.seekTo(to) } }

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
            if (!nowGranted) disconnect()
        }
        if (!granted) return
        if (mgr == null) {
            val m = ctx.getSystemService(MediaSessionManager::class.java) ?: return
            // Sessions appearing/disappearing (music starting, being closed) re-pick the best one.
            val listener = MediaSessionManager.OnActiveSessionsChangedListener { _ -> pick() }
            try {
                m.addOnActiveSessionsChangedListener(listener, listenerComponent, null)
            } catch (_: SecurityException) {
                granted = false
                return
            }
            sessionsChanged = listener
            mgr = m
        }
        pick()
    }

    private fun pick() {
        val m = mgr ?: return
        val sessions = try {
            m.getActiveSessions(listenerComponent)
        } catch (_: SecurityException) {
            granted = false
            disconnect()
            return
        }
        setController(chooseSession(sessions, { it.sessionToken == controller?.sessionToken }, { it.playbackState.isPlaying }))
    }

    private val PlaybackState?.isPlaying get() = this != null &&
        (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING)

    private fun setController(c: MediaController?) {
        // Android hands out a new controller object every time, also for the same session.
        if (c != null && controller?.sessionToken == c.sessionToken) {
            readState()
            return
        }
        clear()
        if (c == null) return
        controller = c
        val cb = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) = readState()
            override fun onMetadataChanged(metadata: MediaMetadata?) = readTrack()
            override fun onSessionDestroyed() {
                if (controller !== c) return
                clear()
                pick()
            }
        }
        controllerCallback = cb
        try {
            c.registerCallback(cb)
        } catch (_: Exception) {
        }
        readTrack()
    }

    /** Tells one track from the next, and one player from another. */
    private data class Track(val session: Any, val id: String?, val title: String?, val artist: String?, val durationMs: Long, val queueId: Long)

    private var mediaId: String? = null
    private var durationMs = 0L

    private fun readTrack() {
        val c = controller ?: return clear()
        val md = c.metadata
        mediaId = md?.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)
        title = (md?.getString(MediaMetadata.METADATA_KEY_TITLE) ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE))
            ?.takeIf { it.isNotBlank() }
        artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
        durationMs = md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        albumArt = when {
            md == null -> null
            else -> md.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: md.getBitmap(MediaMetadata.METADATA_KEY_ART)
        }?.let { art ->
            // The panel draws it at ~34dp; a full-size bitmap would only waste memory.
            val scaled = if (art.width > 256 || art.height > 256) {
                val f = 256f / maxOf(art.width, art.height)
                Bitmap.createScaledBitmap(art, (art.width * f).toInt().coerceAtLeast(1), (art.height * f).toInt().coerceAtLeast(1), true)
            } else art
            scaled.asImageBitmap()
        }
        readState()
    }

    private fun readState() {
        val c = controller ?: return clear()
        appName = c.packageName
        val s = c.playbackState
        val actions = s?.actions ?: 0L
        canPrev = actions and PlaybackState.ACTION_SKIP_TO_PREVIOUS != 0L
        canNext = actions and PlaybackState.ACTION_SKIP_TO_NEXT != 0L
        canStop = actions and PlaybackState.ACTION_STOP != 0L
        timeline.update(
            Playback.of(
                Track(c.sessionToken, mediaId, title, artist, durationMs, s?.activeQueueItemId ?: -1L),
                s?.state, s?.position ?: 0L, s?.lastPositionUpdateTime ?: 0L, s?.playbackSpeed ?: 0f, actions, durationMs,
            )
        )
    }

    /** Notification access is gone: start over when it comes back. */
    private fun disconnect() {
        sessionsChanged?.let { runCatching { mgr?.removeOnActiveSessionsChangedListener(it) } }
        sessionsChanged = null
        mgr = null
        clear()
    }

    private fun clear() {
        controllerCallback?.let { cb -> runCatching { controller?.unregisterCallback(cb) } }
        controllerCallback = null
        controller = null
        appName = null
        title = null
        artist = null
        mediaId = null
        durationMs = 0
        canPrev = false
        canNext = false
        canStop = false
        albumArt = null
        timeline.update(Playback())
    }

    // ---- transport controls -------------------------------------------------------------------

    /** The other app may be gone by now; that must not take the launcher with it. */
    private fun tell(what: (MediaController.TransportControls) -> Unit) {
        controller?.let { c -> runCatching { what(c.transportControls) } }
    }

    fun playPause() = tell { if (playing) it.pause() else it.play() }
    fun previous() = tell { it.skipToPrevious() }
    fun next() = tell { it.skipToNext() }
    fun stop() = tell { it.stop() }

    /** Seeks to where the playhead is held, if that is still the track that is playing this very moment. */
    fun release() {
        if (!timeline.dragging) return
        readTrack()
        timeline.release()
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
        Badges.read(this)
        Notices.connect(this)
    }

    // The same access also counts waiting notifications for the badges on icons.
    override fun onNotificationPosted(sbn: android.service.notification.StatusBarNotification?) = changed()
    override fun onNotificationRemoved(sbn: android.service.notification.StatusBarNotification?) = changed()
    override fun onNotificationRankingUpdate(rankingMap: RankingMap?) = Badges.read(this)
    override fun onListenerDisconnected() {
        Badges.clear()
        Notices.disconnect()
    }

    private fun changed() {
        Badges.read(this)
        Notices.refresh()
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
