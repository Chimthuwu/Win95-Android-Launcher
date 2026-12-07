package dev.win95.launcher.ui

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.asGb
import java.io.File

/** The Windows 95 Explorer, browsing the phone's shared storage as drive C:. */
@Composable
fun ExplorerContent(vm: LauncherViewModel) {
    if (!vm.fileAccess) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
            PixelIcon(Art.folder, 40.dp)
            Spacer(Modifier.width(14.dp))
            W95Text(
                "Explorer needs permission to show the files on this phone.\n\n" +
                    "Press Allow, switch on \"Allow access to manage all files\", then come back.",
                maxLines = 10,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
            W95Button(onClick = { vm.requestFileAccess() }, isDefault = true) { W95Text("Allow") }
        }
        return
    }

    val dir = vm.explorerDir
    val atRoot = dir == null || dir.absolutePath == vm.storageRoot.absolutePath

    // Address bar with an Up button
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        W95Button(onClick = { vm.explorerUp() }, enabled = !atRoot, minWidth = 44.dp) {
            PixelIcon(Art.folder, 20.dp)
        }
        Spacer(Modifier.width(6.dp))
        Box(Modifier.weight(1f).bevel(raised = false, fill = W95.White).padding(horizontal = 6.dp, vertical = 7.dp)) {
            W95Text(vm.dosPath(dir), size = 13.sp, maxLines = 1)
        }
    }
    Spacer(Modifier.height(6.dp))

    LazyColumn(Modifier.fillMaxWidth().height(380.dp).bevel(raised = false, fill = W95.White)) {
        items(vm.explorerEntries, key = { it.absolutePath }) { f -> FileRow(vm, f) }
    }
    Spacer(Modifier.height(6.dp))
    Box(Modifier.fillMaxWidth().bevel(raised = false, thin = true).padding(horizontal = 4.dp, vertical = 2.dp)) {
        W95Text("${vm.explorerEntries.size} object(s)", size = 13.sp)
    }
}

@Composable
private fun FileRow(vm: LauncherViewModel, f: File) {
    val origin = remember { arrayOf(Offset.Zero) }
    Row(
        Modifier
            .fillMaxWidth()
            .height(40.dp)
            .onGloballyPositioned { origin[0] = it.positionInRoot() }
            .pointerInput(f.absolutePath) {
                detectTapGestures(
                    onTap = { if (f.isDirectory) vm.browse(f) else vm.openFile(f) },
                    onLongPress = { at -> vm.showContext(origin[0] + at, vm.fileMenu(f)) },
                )
            }
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start,
    ) {
        PixelIcon(fileArt(f), 26.dp)
        Spacer(Modifier.width(8.dp))
        W95Text(f.name, size = 14.sp, maxLines = 1, modifier = Modifier.weight(1f))
        if (!f.isDirectory) {
            Spacer(Modifier.width(6.dp))
            W95Text(sizeText(f.length()), size = 12.sp, color = W95.Shadow, maxLines = 1)
        }
    }
}

/** The Rename box: a text field holding the old name. */
@Composable
fun RenameContent(vm: LauncherViewModel, f: File, close: () -> Unit) {
    var name by remember { mutableStateOf(f.name) }
    var error by remember { mutableStateOf<String?>(null) }
    val go = {
        error = vm.renameFile(f, name)
        if (error == null) close()
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(fileArt(f), 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text("New name:", size = 14.sp)
    }
    Spacer(Modifier.height(6.dp))
    W95TextField(name, { name = it; error = null }, Modifier.fillMaxWidth(), onDone = { go() })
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
fun DeleteContent(vm: LauncherViewModel, f: File, close: () -> Unit) {
    var error by remember { mutableStateOf<String?>(null) }
    Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.Top) {
        PixelIcon(Art.warning, 40.dp)
        Spacer(Modifier.width(14.dp))
        W95Text(
            error ?: if (f.isDirectory) {
                "Are you sure you want to permanently delete the folder '${f.name}' and all of its contents?"
            } else {
                "Are you sure you want to permanently delete '${f.name}'?"
            },
            maxLines = 8,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        if (error == null) {
            W95Button(onClick = {
                error = vm.deleteFile(f)
                if (error == null) close()
            }) { W95Text("Yes") }
            W95Button(onClick = close, isDefault = true) { W95Text("No") }
        } else {
            W95Button(onClick = close, isDefault = true) { W95Text("OK") }
        }
    }
}

private fun sizeText(bytes: Long): String = when {
    bytes < 1024 -> "$bytes bytes"
    bytes < 1024 * 1024 -> "${bytes / 1024}KB"
    bytes < 1024L * 1024 * 1024 -> String.format("%.1fMB", bytes / 1_048_576.0)
    else -> bytes.asGb()
}

/** A Windows 95 icon for a file, by its extension. */
fun fileArt(f: File): PixelArt {
    if (f.isDirectory) return Art.folder
    return when (f.extension.lowercase()) {
        "jpg", "jpeg", "png", "gif", "bmp", "webp", "heic", "heif" -> Art.fileImage
        "mp4", "mkv", "mov", "avi", "webm", "3gp" -> Art.fileVideo
        "mp3", "wav", "ogg", "flac", "m4a", "aac", "opus", "mid", "midi" -> Art.fileAudio
        "txt", "md", "log", "csv", "json", "xml", "html", "htm", "pdf", "doc", "docx" -> Art.fileText
        "zip", "rar", "7z", "tar", "gz" -> Art.fileZip
        "apk", "apks", "xapk" -> Art.fileApk
        else -> Art.fileBlank
    }
}
