package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.AppEntry
import dev.win95.launcher.FOLDER_ICONS
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.MenuItem
import dev.win95.launcher.MenuSeparator
import dev.win95.launcher.folderArt

/** A desktop folder, open: its programs as icons. Tap opens one; long-press for more. */
@Composable
fun FolderContent(vm: LauncherViewModel, id: String) {
    val folder = vm.folderOf(id) ?: return
    val items = vm.folderApps(id)
    if (items.isEmpty()) {
        Box(
            Modifier.fillMaxWidth().height(200.dp).bevel(raised = false, fill = W95.White).padding(12.dp),
            contentAlignment = Alignment.Center,
        ) {
            W95Text(
                "This folder is empty.\n\nDrag a program's icon onto the folder on the desktop, or press Add Programs.",
                size = 13.sp,
                maxLines = 6,
                align = TextAlign.Center,
            )
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Adaptive(84.dp),
            modifier = Modifier.fillMaxWidth().height(320.dp).bevel(raised = false, fill = W95.White).padding(4.dp),
        ) {
            items(items, key = { it.id }) { app -> FolderItem(vm, id, app) }
        }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
            W95Text("${items.size} object(s)", size = 13.sp)
        }
        Spacer(Modifier.width(6.dp))
        W95Button(onClick = { vm.openWindow(dev.win95.launcher.WinKind.FolderAdd(folder.id)) }) {
            W95Text("Add Programs...")
        }
    }
}

@Composable
private fun FolderItem(vm: LauncherViewModel, folderId: String, app: AppEntry) {
    fun menu() = listOf(
        MenuItem("Open", bold = true) { vm.launch(app) },
        vm.quickPinEntry(app.id),
        MenuSeparator,
        MenuItem("Move to Desktop") {
            vm.closeMenus()
            vm.removeFromFolder(folderId, app.id, toDesktop = true)
        },
        MenuItem("Remove from Folder") {
            vm.closeMenus()
            vm.removeFromFolder(folderId, app.id, toDesktop = false)
        },
        MenuSeparator,
        MenuItem("Properties") { vm.appInfo(app) },
    )

    val origin = remember { arrayOf(Offset.Zero) }
    Column(
        Modifier
            .width(84.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    clickLabel = "Open",
                    onClick = { vm.launch(app) },
                    onMenu = { vm.showContext(origin[0] + Offset(40f, 40f), menu()) },
                )
            )
            .pointerInput(app.id) {
                detectTapGestures(
                    onTap = { vm.launch(app) },
                    onLongPress = { at ->
                        vm.showContext(origin[0] + at, menu())
                    },
                )
            }
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Badged(vm.badgeCount(app.id)) { VisualIcon(vm.appVisual(app), 40.dp) }
        Spacer(Modifier.height(4.dp))
        W95Text(app.label, size = 12.sp, maxLines = 2, align = TextAlign.Center)
    }
}

@Composable
fun FolderRenameContent(vm: LauncherViewModel, id: String, close: () -> Unit) {
    val folder = vm.folderOf(id) ?: return
    var name by remember { mutableStateOf(folder.name) }
    var error by remember { mutableStateOf<String?>(null) }
    val go = {
        error = vm.renameFolder(id, name)
        if (error == null) close()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(folderArt(folder.icon), 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text("Folder name:", size = 14.sp, modifier = Modifier.unread())
    }
    Spacer(Modifier.height(6.dp))
    W95TextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), onDone = { go() }, label = "Folder name")
    Announce(error)
    error?.let {
        Spacer(Modifier.height(6.dp))
        W95Text(it, size = 13.sp, color = Color(0xFF800000), maxLines = 3)
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        W95Button(onClick = { go() }, isDefault = true) { W95Text("OK") }
        W95Button(onClick = close) { W95Text("Cancel") }
    }
}

/** Windows 95's Change Icon dialog: pick one of the folder icons. */
@Composable
fun FolderIconContent(vm: LauncherViewModel, id: String, close: () -> Unit) {
    val folder = vm.folderOf(id) ?: return
    var picked by remember { mutableStateOf(folder.icon) }
    val highlight = LocalW95Theme.current.highlight
    W95Text("Select an icon from the list below:", size = 13.sp)
    Spacer(Modifier.height(6.dp))
    LazyVerticalGrid(
        columns = GridCells.Adaptive(56.dp),
        modifier = Modifier.fillMaxWidth().height(260.dp).bevel(raised = false, fill = W95.White).padding(4.dp),
    ) {
        items(FOLDER_ICONS, key = { it.first }) { (key, art) ->
            Box(
                Modifier
                    .padding(3.dp)
                    .size(50.dp)
                    .background(if (key == picked) highlight else Color.Transparent)
                    .then(if (key == picked) Modifier.border(1.dp, W95.Black) else Modifier)
                    .press(role = Role.RadioButton) { picked = key }
                    .semantics {
                        contentDescription = "$key icon"
                        selected = key == picked
                    },
                contentAlignment = Alignment.Center,
            ) { PixelIcon(art, 40.dp) }
        }
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        W95Button(onClick = { vm.setFolderIcon(id, picked); close() }, isDefault = true) { W95Text("OK") }
        W95Button(onClick = close) { W95Text("Cancel") }
    }
}

/** Tick the programs that belong in the folder. Ticked ones leave the desktop and other folders. */
@Composable
fun FolderAddContent(vm: LauncherViewModel, id: String, close: () -> Unit) {
    val folder = vm.folderOf(id) ?: return
    var ticked by remember { mutableStateOf(folder.items.toSet()) }
    W95Text("Tick the programs to keep in \"${folder.name}\".", size = 13.sp, maxLines = 2)
    Spacer(Modifier.height(6.dp))
    LazyColumn(Modifier.fillMaxWidth().height(340.dp).bevel(raised = false, fill = W95.White).padding(2.dp)) {
        items(vm.apps, key = { it.id }) { app ->
            val on = app.id in ticked
            val elsewhere = vm.folders.firstOrNull { it.id != id && app.id in it.items }
            Row(
                Modifier
                    .fillMaxWidth()
                    .toggleable(on, remember { MutableInteractionSource() }, indication = null, role = Role.Checkbox) {
                        ticked = if (on) ticked - app.id else ticked + app.id
                    }
                    .padding(horizontal = 4.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(18.dp).bevel(raised = false, thin = true, fill = W95.White),
                    contentAlignment = Alignment.Center,
                ) { if (on) W95Text("✓", size = 13.sp, bold = true, modifier = Modifier.unread()) }
                Spacer(Modifier.width(6.dp))
                VisualIcon(vm.appVisual(app), 24.dp)
                Spacer(Modifier.width(6.dp))
                Column(Modifier.weight(1f)) {
                    W95Text(app.label, size = 13.sp, maxLines = 1)
                    if (elsewhere != null && !on) W95Text("In ${elsewhere.name}", size = 11.sp, color = W95.Shadow, maxLines = 1)
                }
            }
        }
    }
    Spacer(Modifier.height(6.dp))
    W95Text("Programs you tick are moved off the desktop into this folder.", size = 12.sp, color = W95.Shadow, maxLines = 2)
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        W95Button(onClick = {
            val keep = vm.apps.map { it.id }.filter { it in ticked }
            folder.items.filter { it !in ticked }.forEach { vm.removeFromFolder(id, it, toDesktop = false) }
            vm.addToFolder(id, keep)
            close()
        }, isDefault = true) { W95Text("OK") }
        W95Button(onClick = close) { W95Text("Cancel") }
    }
}

@Composable
fun FolderDeleteContent(vm: LauncherViewModel, id: String, layer: String, close: () -> Unit) {
    val folder = vm.folderOf(id) ?: return
    val n = folder.items.size
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.bin, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            "Are you sure you want to delete the folder '${folder.name}'" +
                (if (n > 0) " and the $n shortcut(s) in it?\n\nThe programs stay installed; they're still in Programs." else "?"),
            maxLines = 8,
            modifier = Modifier.weight(1f).readerStart(layer),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        W95Button(onClick = { close(); vm.deleteFolder(id) }, isDefault = true) { W95Text("Yes") }
        W95Button(onClick = close) { W95Text("No") }
    }
}
