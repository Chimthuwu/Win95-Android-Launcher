package dev.win95.launcher.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.Color
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.FileType
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.R
import dev.win95.launcher.TransferKind
import dev.win95.launcher.Transfers
import dev.win95.launcher.WinKind
import dev.win95.launcher.asGb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

/** Instead of files, as long as Android doesn't let us see them. */
@Composable
fun AllowFiles(vm: LauncherViewModel, art: PixelArt, who: String) {
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(art, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            "$who needs permission to show the files on this phone.\n\n" +
                "Press Allow, switch on \"Allow access to manage all files\", then come back.",
            maxLines = 10,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        W95Button(onClick = { vm.files.requestFileAccess() }, isDefault = true) { W95Text("Allow") }
    }
}

/** The Windows 95 Explorer, browsing the phone's shared storage as drive C:. */
@Composable
fun ExplorerContent(vm: LauncherViewModel) {
    if (!vm.files.fileAccess) {
        AllowFiles(vm, Art.folder, "Explorer")
        return
    }

    val dir = vm.files.explorerDir
    val atRoot = dir == null || dir.absolutePath == vm.files.storageRoot.absolutePath

    // Address bar with an Up button
    Announce(vm.files.dosPath(dir))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Button(onClick = { vm.files.explorerUp() }, enabled = !atRoot, minWidth = 44.dp, name = "Up one folder") {
            PixelIcon(Art.folder, 20.dp)
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).bevel(raised = false, fill = W95.White).padding(horizontal = 6.dp, vertical = 7.dp)) {
            W95Text(vm.files.dosPath(dir), size = 13.sp, maxLines = 1)
        }
    }
    Spacer(Modifier.height(6.dp))
    CopyingStrip(vm) { it.id.startsWith(Transfers.FILES) }

    val list = rememberLazyListState()
    val selected = vm.files.explorerSelected
    val at = vm.files.explorerEntries.indexOfFirst { it == selected }
    LaunchedEffect(selected, at >= 0) {
        // Not when it was tapped: then it is on the screen already, and the list would jump.
        if (at >= 0 && list.layoutInfo.visibleItemsInfo.none { it.index == at }) list.scrollToItem((at - 2).coerceAtLeast(0))
    }
    FileTools(vm, dir ?: vm.files.storageRoot, selected?.takeIf { at >= 0 })
    LazyColumn(Modifier.fillMaxWidth().height(380.dp).bevel(raised = false, fill = W95.White), state = list) {
        items(vm.files.explorerEntries, key = { it.absolutePath }) { f -> FileRow(vm, f, f == selected) }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text("${vm.files.explorerEntries.size} object(s)", size = 13.sp)
    }
}

@Composable
private fun FileRow(vm: LauncherViewModel, f: File, selected: Boolean) {
    val isSelected by rememberUpdatedState(selected)
    val origin = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(if (selected) LocalW95Theme.current.highlight else Color.Transparent)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    state = if (f.isDirectory) "Folder" else null,
                    selected = if (selected) true else null,
                    clickLabel = "Open",
                    onClick = { if (f.isDirectory) vm.files.browse(f) else vm.files.openFile(f) },
                    onMenu = { vm.showContext(origin[0] + Offset(40f, 40f), vm.files.fileMenu(f)) },
                )
            )
            .pointerInput(f.absolutePath) {
                detectTapGestures(
                    onTap = { if (f.isDirectory) vm.files.browse(f) else if (isSelected) vm.files.openFile(f) else vm.files.select(f) },
                    onLongPress = { at -> vm.files.select(f); vm.showContext(origin[0] + at, vm.files.fileMenu(f)) },
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        PixelIcon(fileArt(f), 26.dp)
        Spacer(Modifier.width(8.dp))
        W95Text(f.name, size = 14.sp, color = if (selected) W95.White else W95.Black, maxLines = 1, modifier = Modifier.weight(1f))
        if (!f.isDirectory) {
            Spacer(Modifier.width(6.dp))
            W95Text(sizeText(f.length()), size = 12.sp, color = if (selected) W95.White else W95.Shadow, maxLines = 1)
        }
    }
}

/**
 * My Briefcase: its own little Explorer, rooted at Documents/My Briefcase so Up
 * stops there. Everything added, edited, renamed or deleted here (or by any file
 * manager, in the same folder) syncs to the PC while Network Neighborhood is on;
 * the short poll keeps this window honest about arrivals from the PC.
 */
@Composable
fun BriefcaseContent(vm: LauncherViewModel) {
    if (!vm.files.fileAccess) {
        AllowFiles(vm, ResArt(R.drawable.w95_folder_briefcase), "My Briefcase")
        return
    }

    val base = vm.files.briefcaseDir
    var rel by remember { mutableStateOf("") }
    var entries by remember { mutableStateOf<List<File>>(emptyList()) }
    LaunchedEffect(rel, vm.files.changes) {
        while (true) {
            entries = withContext(Dispatchers.IO) {
                val d = if (rel.isEmpty()) base else File(base, rel)
                (d.listFiles()?.toList() ?: emptyList())
                    .filter { !it.name.startsWith(".") && !it.name.endsWith(".briefcase-part") }
                    .sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            }
            delay(3000)
        }
    }
    val here = if (rel.isEmpty()) base else File(base, rel)
    var selected by remember { mutableStateOf<File?>(null) }
    Announce(vm.files.dosPath(here))

    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(ResArt(R.drawable.w95_folder_briefcase), 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            if (vm.bridgeEnabled) "These files sync with your PC automatically."
            else "These files sync with your PC automatically while Network Neighborhood is on (Start > Settings > Network...).",
            size = 13.sp,
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.width(IntrinsicSize.Max)) {
            W95Button(onClick = { vm.files.addFiles(here) }, Modifier.fillMaxWidth(), minWidth = 0.dp) { W95Text("Add Files...", size = 13.sp, maxLines = 1) }
            Spacer(Modifier.height(4.dp))
            W95Button(onClick = { vm.copying.updateAll() }, Modifier.fillMaxWidth(), minWidth = 0.dp) { W95Text("Update All", size = 13.sp, maxLines = 1) }
        }
    }
    CopyingStrip(vm, if (vm.copying.paused) "Paused. Press Update All to go on." else null) { it.kind == TransferKind.Sync }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Button(
            onClick = { rel = rel.substringBeforeLast('/', "") },
            enabled = rel.isNotEmpty(),
            minWidth = 44.dp,
            name = "Up one folder",
        ) { PixelIcon(Art.folder, 20.dp) }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).bevel(raised = false, fill = W95.White).padding(horizontal = 6.dp, vertical = 7.dp)) {
            W95Text(vm.files.dosPath(here), size = 13.sp, maxLines = 1)
        }
    }
    Spacer(Modifier.height(6.dp))
    FileTools(vm, here, selected?.takeIf { it in entries })
    LazyColumn(Modifier.fillMaxWidth().height(270.dp).bevel(raised = false, fill = W95.White)) {
        items(entries, key = { it.absolutePath }) { f ->
            BriefcaseRow(vm, f, f == selected, { selected = f }) { rel = if (rel.isEmpty()) f.name else "$rel/${f.name}" }
        }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text("${entries.size} object(s)", size = 13.sp)
    }
}

@Composable
private fun BriefcaseRow(vm: LauncherViewModel, f: File, selected: Boolean, select: () -> Unit, openDir: () -> Unit) {
    val origin = remember { arrayOf(Offset.Zero) }
    val isSelected by rememberUpdatedState(selected)
    // The menu acts on folders without opening them.
    val menu = { at: Offset -> select(); vm.showContext(origin[0] + at, vm.files.fileMenu(f, open = { if (it.isDirectory) openDir() else vm.files.openFile(it) })) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .background(if (selected) LocalW95Theme.current.highlight else Color.Transparent)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .readerItem(
                ReaderItem(
                    state = if (f.isDirectory) "Folder" else null,
                    selected = if (selected) true else null,
                    clickLabel = "Open",
                    onClick = { if (f.isDirectory) openDir() else vm.files.openFile(f) },
                    onMenu = { menu(Offset(40f, 40f)) },
                )
            )
            .pointerInput(f.absolutePath) {
                detectTapGestures(
                    onTap = { if (f.isDirectory) openDir() else if (isSelected) vm.files.openFile(f) else select() },
                    onLongPress = { at -> menu(at) },
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        PixelIcon(fileArt(f), 26.dp)
        Spacer(Modifier.width(8.dp))
        W95Text(f.name, size = 14.sp, color = if (selected) W95.White else W95.Black, maxLines = 1, modifier = Modifier.weight(1f))
        if (!f.isDirectory) {
            Spacer(Modifier.width(6.dp))
            W95Text(sizeText(f.length()), size = 12.sp, color = if (selected) W95.White else W95.Shadow, maxLines = 1)
        }
    }
}

/** The toolbar: what can be done with the [selected] file, and Paste into [dir]. */
@Composable
private fun FileTools(vm: LauncherViewModel, dir: File, selected: File?) {
    Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        @Composable fun tool(text: String, on: Boolean, act: () -> Unit) =
            W95Button(onClick = act, Modifier.weight(3f + text.length), enabled = on, minWidth = 0.dp) {
                W95Text(text, size = 12.sp, maxLines = 1, color = if (on) W95.Black else W95.Shadow)
            }
        tool("Cut", selected != null) { selected?.let { vm.files.cut(it) } }
        tool("Copy", selected != null) { selected?.let { vm.files.copy(it) } }
        tool("Paste", vm.files.clip != null && vm.files.pasting == null) { vm.files.paste(dir) }
        tool("Delete", selected != null) { selected?.let { vm.openWindow(WinKind.Delete(it.absolutePath)) } }
        tool("Rename", selected != null) { selected?.let { vm.openWindow(WinKind.Rename(it.absolutePath)) } }
    }
    val clip = vm.files.clip
    val note = vm.files.pasting ?: clip?.let { "${if (it.cut) "Cut" else "Copied"}: ${it.file.name}. Open a folder and press Paste." }
    Announce(note)
    if (note != null) W95Text(note, size = 12.sp, maxLines = 2, modifier = Modifier.padding(bottom = 4.dp))
}

/** The Rename box: a text field holding the old name. */
@Composable
fun RenameContent(vm: LauncherViewModel, f: File, close: () -> Unit) {
    var name by remember { mutableStateOf(f.name) }
    var error by remember { mutableStateOf<String?>(null) }
    val go = {
        error = vm.files.renameFile(f, name)
        if (error == null) close()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(fileArt(f), 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text("New name:", size = 14.sp, modifier = Modifier.unread())
    }
    Spacer(Modifier.height(6.dp))
    W95TextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), onDone = { go() }, label = "New name")
    Announce(error)
    error?.let {
        Spacer(Modifier.height(6.dp))
        W95Text(it, size = 13.sp, color = androidx.compose.ui.graphics.Color(0xFF800000), maxLines = 4)
    }
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
        W95Button(onClick = { go() }, isDefault = true) { W95Text("OK") }
        W95Button(onClick = close) { W95Text("Cancel") }
    }
}

/** "Are you sure?" before deleting. There is no Recycle Bin for files: it's gone for good. */
@Composable
fun DeleteContent(vm: LauncherViewModel, f: File, layer: String, close: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    // Things already in the bin (or that can't be moved there) are deleted for good, after asking.
    var permanent by remember { mutableStateOf(vm.files.recycleBin.contains(f)) }
    Announce(error)
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(if (permanent) Art.warning else Art.bin, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            error ?: when {
                permanent && f.isDirectory ->
                    "Are you sure you want to permanently delete the folder '${f.name}' and all of its contents?"
                permanent -> "Are you sure you want to permanently delete '${f.name}'?"
                f.isDirectory -> "Are you sure you want to send the folder '${f.name}' and all of its contents to the Recycle Bin?"
                else -> "Are you sure you want to send '${f.name}' to the Recycle Bin?"
            },
            maxLines = 8,
            modifier = Modifier.weight(1f).readerStart(layer),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (error == null) {
            W95Button(onClick = {
                if (permanent) {
                    error = vm.files.deleteFile(f)
                    if (error == null) close()
                } else {
                    val why = vm.files.recycleFile(f)
                    if (why == null) {
                        close()
                    } else {
                        // e.g. it's on an SD card: the bin can only take files from the phone's storage.
                        permanent = true
                        error = "$why\n\nDelete it permanently instead?"
                    }
                }
            }) { W95Text("Yes") }
            W95Button(onClick = close, isDefault = true) { W95Text("No") }
        } else if (permanent && error?.endsWith("instead?") == true) {
            W95Button(onClick = {
                error = vm.files.deleteFile(f)
                if (error == null) close()
            }) { W95Text("Yes") }
            W95Button(onClick = close, isDefault = true) { W95Text("No") }
        } else {
            W95Button(onClick = close, isDefault = true) { W95Text("OK") }
        }
    }
}

internal fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes bytes"
    bytes < 1024 * 1024 -> "${bytes / 1024}KB"
    bytes < 1024L * 1024 * 1024 -> String.format("%.1fMB", bytes / 1_048_576.0)
    else -> bytes.asGb()
}

/** A Windows 95 icon for a file, by its extension. */
fun fileArt(f: File): PixelArt = fileArt(f.name, f.isDirectory)

fun fileArt(name: String, isFolder: Boolean): PixelArt {
    if (isFolder) return Art.folder
    val ext = name.substringAfterLast('.', "").lowercase()
    return when (FileType.entries.firstOrNull { ext in it.extensions }) {
        FileType.Pictures -> Art.fileImage
        FileType.Video -> Art.fileVideo
        FileType.Music -> Art.fileAudio
        FileType.Documents -> Art.fileText
        FileType.Compressed -> Art.fileZip
        FileType.Programs -> Art.fileApk
        else -> Art.fileBlank
    }
}
