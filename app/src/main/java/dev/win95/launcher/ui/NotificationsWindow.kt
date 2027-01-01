package dev.win95.launcher.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.AppIds
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.media.Notices

/** What swiping down shows: the waiting notifications, in a window like any other. */
@Composable
fun NotificationsContent(vm: LauncherViewModel, close: () -> Unit) {
    DisposableEffect(Unit) {
        Notices.show()
        onDispose { Notices.hide() }
    }
    val pastel = PastelSkin.on
    val paper = if (pastel) Color(0xFFF6DDE1) else W95.White
    val ink = if (pastel) Color(0xFF1E005F) else W95.Black
    val rule = if (pastel) Color(0xFFCF6CC0) else W95.Light

    LazyColumn(Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 380.dp).bevel(raised = false, fill = paper).padding(2.dp)) {
        if (Notices.items.isEmpty()) {
            item { W95Text("No new notifications.", color = ink, size = 13.sp, modifier = Modifier.padding(10.dp)) }
        }
        items(Notices.items, key = { it.key }) { notice ->
            val app = vm.apps.firstOrNull { AppIds.packageKey(it.id) == notice.owner }
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .press { if (Notices.openNotice(notice.key)) close() }
                        .padding(horizontal = 6.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (app != null) VisualIcon(vm.appVisual(app), 32.dp) else PixelIcon(Art.info, 32.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        W95Text(notice.title.ifBlank { app?.label ?: "Notification" }, color = ink, size = 13.sp, bold = true, maxLines = 1)
                        if (notice.text.isNotBlank()) W95Text(notice.text, color = ink, size = 12.sp, maxLines = 3)
                        W95Text(
                            listOfNotNull(app?.label, DateUtils.getRelativeTimeSpanString(notice.time).toString()).joinToString(" - "),
                            color = ink.copy(alpha = 0.6f), size = 11.sp, maxLines = 1,
                        )
                    }
                    if (notice.clearable) {
                        Spacer(Modifier.width(6.dp))
                        W95Button(onClick = { Notices.dismiss(notice.key) }, minWidth = 30.dp, name = "Dismiss ${notice.title}") {
                            W95Text("X", size = 12.sp, bold = true)
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(rule))
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        W95Button(onClick = { Notices.dismissAll() }, minWidth = 0.dp, modifier = Modifier.weight(1f)) { W95Text("Clear All", size = 12.sp, maxLines = 1) }
        // Wi-Fi, torch and the rest live in Android's own shade.
        W95Button(onClick = { close(); vm.expandNotifications() }, minWidth = 0.dp, modifier = Modifier.weight(1.4f)) { W95Text("Quick Settings...", size = 12.sp, maxLines = 1) }
        W95Button(onClick = close, isDefault = true, minWidth = 0.dp, modifier = Modifier.weight(0.7f)) { W95Text("OK", size = 12.sp) }
    }
}
