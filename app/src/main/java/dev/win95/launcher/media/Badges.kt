package dev.win95.launcher.media

import android.os.Process
import android.os.UserManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.win95.launcher.AppIds

/**
 * How many notifications each program has waiting, for the badges on its icon. Only the numbers are
 * kept: what a notification says is never read. Needs the same "Device & app notifications" access
 * as the Media Player (MediaListener).
 */
object Badges {
    /** As much of a notification as counting needs. [owner] is AppIds.packageKey of who sent it. */
    data class Note(
        val owner: String,
        val group: String,
        val summary: Boolean,
        /** Music playing, a download running, a call: not something waiting to be read. */
        val ongoing: Boolean,
        /** False where the user switched this app's badges off in Android. */
        val badge: Boolean,
    )

    var counts by mutableStateOf<Map<String, Int>>(emptyMap())
        private set

    /** A group's summary only counts when none of its group is there to be counted. */
    fun count(notes: List<Note>): Map<String, Int> {
        val wanted = notes.filter { it.badge && !it.ongoing }
        val children = wanted.filterNot { it.summary }.mapTo(HashSet()) { it.owner to it.group }
        return wanted.filterNot { it.summary && (it.owner to it.group) in children }.groupingBy { it.owner }.eachCount()
    }

    fun clear() {
        counts = emptyMap()
    }

    internal fun read(service: NotificationListenerService) {
        val active: Array<StatusBarNotification> = try {
            service.activeNotifications ?: return
        } catch (_: Exception) {
            return // not connected (yet, or any more)
        }
        val users = service.getSystemService(UserManager::class.java)
        val ranking = NotificationListenerService.Ranking()
        val map = service.currentRanking
        counts = count(active.map { n ->
            val serial = if (n.user == Process.myUserHandle()) -1L else users?.getSerialNumberForUser(n.user) ?: -1L
            val flags = n.notification.flags
            Note(
                owner = AppIds.packageKey(n.packageName, serial),
                group = n.groupKey,
                summary = flags and android.app.Notification.FLAG_GROUP_SUMMARY != 0,
                ongoing = flags and (android.app.Notification.FLAG_ONGOING_EVENT or android.app.Notification.FLAG_FOREGROUND_SERVICE) != 0,
                badge = map == null || !map.getRanking(n.key, ranking) || ranking.canShowBadge(),
            )
        })
    }
}
