package dev.win95.launcher.media

import android.app.ActivityOptions
import android.app.Notification
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.win95.launcher.AppIds

/**
 * The waiting notifications, for the launcher's own notification window. What they say is only read
 * while that window is open, is held in memory, and is never saved or sent anywhere.
 */
object Notices {
    data class Notice(
        val key: String,
        /** AppIds.packageKey of who sent it. */
        val owner: String,
        val title: String,
        val text: String,
        val time: Long,
        val clearable: Boolean,
    )

    var items by mutableStateOf<List<Notice>>(emptyList())
        private set

    private var service: NotificationListenerService? = null
    private var open = false

    val connected: Boolean get() = service != null

    internal fun connect(listener: NotificationListenerService) {
        service = listener
        refresh()
    }

    internal fun disconnect() {
        service = null
        items = emptyList()
    }

    fun show() {
        open = true
        refresh()
    }

    fun hide() {
        open = false
        items = emptyList()
    }

    private fun active(): List<StatusBarNotification> = try {
        service?.activeNotifications?.toList().orEmpty()
    } catch (_: Exception) {
        emptyList() // not connected any more
    }

    internal fun refresh() {
        if (!open) return
        val users = service?.getSystemService(UserManager::class.java)
        val all = active()
        // A group's summary only says something when none of its group is listed.
        val children = all.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.mapTo(HashSet()) { it.groupKey }
        items = all.mapNotNull { n ->
            val flags = n.notification.flags
            if (flags and Notification.FLAG_GROUP_SUMMARY != 0 && n.groupKey in children) return@mapNotNull null
            val extras = n.notification.extras
            val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
            val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
            if (title.isBlank() && text.isBlank()) return@mapNotNull null
            val serial = if (n.user == Process.myUserHandle()) -1L else users?.getSerialNumberForUser(n.user) ?: -1L
            Notice(n.key, AppIds.packageKey(n.packageName, serial), title, text, n.postTime, n.isClearable)
        }.sortedByDescending { it.time }
    }

    /** What tapping it in Android's shade would do. False if there is nothing to open. */
    fun openNotice(key: String): Boolean {
        val n = active().firstOrNull { it.key == key } ?: return false
        val intent = n.notification.contentIntent ?: return false
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                val options = ActivityOptions.makeBasic()
                    .setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
                intent.send(null, 0, null, null, null, null, options.toBundle())
            } else {
                intent.send()
            }
            if (n.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) dismiss(key)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun dismiss(key: String) {
        runCatching { service?.cancelNotification(key) }
    }

    fun dismissAll() {
        items.filter { it.clearable }.forEach { dismiss(it.key) }
    }
}
