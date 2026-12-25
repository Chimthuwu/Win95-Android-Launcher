package dev.win95.launcher.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.RecycleBin
import java.io.File

/** The Recycle Bin: files deleted on the phone or from the PC, ready to restore or delete for good. */
@Composable
fun RecycleBinContent(vm: LauncherViewModel) {
    if (!vm.files.fileAccess) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
            PixelIcon(Art.bin, 40.dp)
            Spacer(Modifier.width(14.dp))
            W95Text(
                "The Recycle Bin holds files you delete. It needs permission to see the phone's files.",
                maxLines = 6,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = { vm.files.requestFileAccess() }, isDefault = true) { W95Text("Allow") }
        }
        return
    }
    val items = vm.files.binItems
    LazyColumn(Modifier.fillMaxWidth().height(340.dp).bevel(raised = false, fill = W95.White)) {
        if (items.isEmpty()) {
            item {
                W95Text(
                    "The Recycle Bin is empty.\n\nFiles you delete in My Documents (or from the PC) go here. " +
                        "To take a shortcut off the desktop, drag it onto the Recycle Bin.",
                    size = 13.sp, maxLines = 8, modifier = Modifier.padding(10.dp),
                )
            }
        }
        items(items, key = { it.id }) { BinRow(vm, it) }
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f).bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
            W95Text("${items.size} object(s)  ${sizeText(items.sumOf { it.size })}", size = 13.sp, maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        W95Button(onClick = { vm.files.emptyRecycleBin() }, enabled = items.isNotEmpty()) { W95Text("Empty Recycle Bin", size = 13.sp) }
    }
}

@Composable
private fun BinRow(vm: LauncherViewModel, item: RecycleBin.Item) {
    val origin = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(44.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(clickLabel = "Show menu", onClick = { vm.showContext(origin[0] + Offset(40f, 40f), vm.files.binItemMenu(item)) })
            )
            .pointerInput(item.id) {
                detectTapGestures(
                    onTap = { at -> vm.showContext(origin[0] + at, vm.files.binItemMenu(item)) },
                    onLongPress = { at -> vm.showContext(origin[0] + at, vm.files.binItemMenu(item)) },
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        PixelIcon(if (item.isDir) Art.folder else fileArt(File(item.name)), 26.dp)
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            W95Text(item.name, size = 14.sp, maxLines = 1)
            W95Text(vm.files.dosPath(File(vm.files.storageRoot, item.from).parentFile), size = 11.sp, color = W95.Shadow, maxLines = 1)
        }
        Spacer(Modifier.width(6.dp))
        W95Text(sizeText(item.size), size = 12.sp, color = W95.Shadow, maxLines = 1)
    }
}
