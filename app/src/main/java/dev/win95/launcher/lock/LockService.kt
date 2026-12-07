package dev.win95.launcher.lock

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import dev.win95.launcher.MainActivity
import dev.win95.launcher.R

/**
 * Keeps the Windows 95 lock screen ready: when the screen goes off, it opens [LockActivity], which
 * Android then shows over its own lock screen when the phone wakes. Android only lets an app open a
 * screen from the background with "Display over other apps", and only keeps a screen-off listener
 * alive in a foreground service, hence the permanent (quiet) notification.
 */
class LockService : Service() {

    companion object {
        private const val CHANNEL = "lock"
        private const val PREFS = "lock_screen"
        private const val KEY_ON = "on"

        fun isOn(ctx: Context): Boolean = ctx.getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean(KEY_ON, false)

        /** Remembers the choice and starts or stops the service. */
        fun setOn(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
            if (on) startIfOn(ctx) else ctx.stopService(Intent(ctx, LockService::class.java))
        }

        /** Starts the service if the user switched the lock screen on (app start, after a reboot). */
        fun startIfOn(ctx: Context) {
            if (!isOn(ctx) || !Settings.canDrawOverlays(ctx)) return
            try {
                ctx.startForegroundService(Intent(ctx, LockService::class.java))
            } catch (e: Exception) {
                // Android refused a background start; the launcher tries again when it next opens.
            }
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF && !inCall(context)) LockActivity.show(context)
        }
    }

    /**
     * During a call the screen goes off at your ear (proximity sensor) without the phone locking;
     * the Welcome screen must not pop up over the call when you take it away. Covers phone calls,
     * ringing, and app calls (WhatsApp, Meet...), with no phone permission needed.
     */
    private fun inCall(ctx: Context): Boolean {
        val mode = ctx.getSystemService(AudioManager::class.java)?.mode ?: return false
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mode == AudioManager.MODE_CALL_SCREENING)
    }

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Windows 95 lock screen", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while the Windows 95 lock screen is switched on"
                setShowBadge(false)
            }
        )
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_lock_notification)
            .setContentTitle("Windows 95 lock screen is on")
            .setContentText("Switch it off in Start > Settings > Lock Screen...")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(1, n)
        }
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        // Load the picture now, so the Welcome screen never waits for it.
        Thread { LockWallpaper.cached(this) }.start()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_STICKY

    override fun onDestroy() {
        try {
            unregisterReceiver(screenOff)
        } catch (e: IllegalArgumentException) {
            // not registered
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** Brings the lock screen service back after the phone restarts. */
class LockBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) LockService.startIfOn(context)
    }
}
