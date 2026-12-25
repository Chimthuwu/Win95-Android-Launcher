package dev.win95.launcher.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuEntry

// Controls that open the shared menu (vm.showContext) under themselves.

/** A window's menu bar. */
@Composable
fun MenuStrip(vm: LauncherViewModel, vararg menus: Pair<String, List<MenuEntry>>) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        for ((name, entries) in menus) {
            val below = remember { arrayOf(Offset.Zero) }
            Box(
                Modifier
                    .onGloballyPositioned { below[0] = it.positionInRoot() + Offset(0f, it.size.height.toFloat()) }
                    .press(clickLabel = "Open menu") { vm.showContext(below[0], entries) }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            ) { W95Text(name, size = 13.sp) }
        }
    }
}

/** One of a few, in a drop-down list. */
@Composable
fun Choice(vm: LauncherViewModel, name: String, value: String, entries: List<MenuEntry>) {
    val below = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(34.dp)
            .onGloballyPositioned { below[0] = it.positionInRoot() + Offset(0f, it.size.height.toFloat()) }
            .press(role = Role.DropdownList, clickLabel = "Choose") { vm.showContext(below[0], entries) }
            .semantics { contentDescription = name; stateDescription = value }
            .bevel(raised = false, fill = W95.White),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        W95Text(value, modifier = Modifier.weight(1f).padding(horizontal = 4.dp).unread())
        Box(Modifier.width(26.dp).fillMaxHeight().bevel(raised = true).unread(), contentAlignment = Alignment.Center) { W95Text("▼", size = 10.sp) }
    }
}
