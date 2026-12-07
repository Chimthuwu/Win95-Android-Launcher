package dev.win95.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.text.NumberFormat

/** Rasterises an app icon at a small size; it is scaled back up without smoothing for the chunky look. */
fun Drawable.toPixelBitmap(px: Int): ImageBitmap {
    val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bmp)
    setBounds(0, 0, px, px)
    draw(canvas)
    return bmp.asImageBitmap()
}

/**
 * Packages of the apps the user already uses for calls, browsing, camera and texting.
 * Used once, on first run, to put a few sensible shortcuts on the desktop.
 */
fun defaultPackages(ctx: Context): List<String> {
    val pm = ctx.packageManager
    val probes = listOf(
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        Intent(MediaStore.ACTION_IMAGE_CAPTURE),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
    )
    return probes
        .mapNotNull { pm.resolveActivity(it, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName }
        .filter { it != "android" } // "android" = the chooser, i.e. no default set
        .distinct()
}

data class DiskInfo(val total: Long, val free: Long) {
    val used: Long get() = total - free
}

fun diskInfo(): DiskInfo {
    val stat = StatFs(Environment.getDataDirectory().path)
    return DiskInfo(total = stat.totalBytes, free = stat.availableBytes)
}

fun Long.asBytes(): String = NumberFormat.getIntegerInstance().format(this) + " bytes"

fun Long.asGb(): String = String.format("%.1fGB", this / 1_073_741_824.0)
