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
import dev.win95.launcher.ui.Art
import dev.win95.launcher.ui.PixelArt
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
 * Packages of the apps the user already uses for calls, texting, browsing and camera, in that order.
 * Used once, on first run, to fill the bottom row of the desktop.
 */
fun defaultPackages(ctx: Context): List<String> {
    val pm = ctx.packageManager
    val probes = listOf(
        Intent(Intent.ACTION_DIAL, Uri.parse("tel:")),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
        Intent(MediaStore.ACTION_IMAGE_CAPTURE),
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

/**
 * Apps whose icon is swapped for a Windows 95 one (package -> art): the phone's default dialer,
 * texting and camera apps plus the usual Google/Samsung/AOSP versions of them, Gmail and the Play Store.
 * Only *default* handlers are matched, so e.g. WhatsApp (which can also send texts) keeps its own icon.
 */
fun appIconOverrides(ctx: Context): Map<String, PixelArt> {
    val pm = ctx.packageManager
    fun default(intent: Intent): List<String> =
        listOfNotNull(pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName)
            .filter { it != "android" } // "android" = the chooser, i.e. no default set
    val map = HashMap<String, PixelArt>()
    fun put(art: PixelArt, pkgs: List<String>) = pkgs.forEach { map[it] = art }

    put(Art.appPhone, default(Intent(Intent.ACTION_DIAL, Uri.parse("tel:"))) +
        listOf("com.google.android.dialer", "com.samsung.android.dialer", "com.android.dialer"))
    put(Art.appMessages, default(Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:"))) +
        listOf("com.google.android.apps.messaging", "com.samsung.android.messaging", "com.android.mms", "com.android.messaging"))
    put(Art.appCamera, default(Intent(MediaStore.ACTION_IMAGE_CAPTURE)) +
        listOf("com.sec.android.app.camera", "com.google.android.GoogleCamera", "com.android.camera2", "com.android.camera"))
    put(Art.appGmail, listOf("com.google.android.gm"))
    put(Art.appStore, listOf("com.android.vending"))
    put(Art.appSoundcloud, listOf("com.soundcloud.android"))
    put(Art.appSpotify, listOf("com.spotify.music"))
    // Browsers get the Windows 95 globe (Brave keeps Internet Explorer, below)
    put(Art.appBrowser, listOf("com.sec.android.app.sbrowser", "com.sec.android.app.sbrowser.beta", "com.android.chrome",
        "org.mozilla.firefox", "com.microsoft.emmx", "com.opera.browser", "com.opera.gx", "com.duckduckgo.mobile.android"))
    put(Art.appCalculator, listOf("com.sec.android.app.popupcalculator", "com.google.android.calculator"))
    put(Art.appCalendar, listOf("com.samsung.android.calendar", "com.google.android.calendar"))
    put(Art.appClock, listOf("com.sec.android.app.clockpackage", "com.google.android.deskclock"))
    put(Art.appContacts, listOf("com.samsung.android.app.contacts", "com.google.android.contacts", "com.android.contacts"))
    put(Art.appFind, listOf("com.samsung.android.fmm", "com.google.android.apps.adm"))
    put(Art.appHealth, listOf("com.sec.android.app.shealth", "com.google.android.apps.fitness"))
    put(Art.appMembers, listOf("com.samsung.android.voc"))
    put(Art.appNotes, listOf("com.samsung.android.app.notes", "com.google.android.keep"))
    put(Art.appSettings, listOf("com.android.settings"))
    put(Art.appSmartswitch, listOf("com.sec.android.easyMover"))
    put(Art.appSmartthings, listOf("com.samsung.android.oneconnect", "com.google.android.apps.chromecast.app"))
    put(Art.appRecorder, listOf("com.sec.android.app.voicenote", "com.google.android.apps.recorder"))
    put(Art.appWallet, listOf("com.samsung.android.spay", "com.google.android.apps.walletnfcrel"))
    put(Art.folder, listOf("com.sec.android.app.myfiles", "com.google.android.apps.nbu.files", "com.google.android.documentsui"))
    put(Art.appBrave, listOf("com.brave.browser", "com.brave.browser_beta", "com.brave.browser_nightly"))
    put(Art.appGallery, listOf("com.sec.android.gallery3d", "com.google.android.apps.photos", "com.google.android.apps.photosgo", "com.android.gallery3d"))
    return map
}
