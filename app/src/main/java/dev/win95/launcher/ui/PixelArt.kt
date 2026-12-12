package dev.win95.launcher.ui

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import dev.win95.launcher.R
import kotlin.math.roundToInt

/**
 * Pixel-art icons. The base class draws 16x16 art written as text, one char per pixel, in the classic Windows 16-colour palette.
 *   . transparent   k black   w white   g light gray   d dark gray
 *   n navy   u blue   c cyan   t teal   y yellow   o olive
 *   r red    m maroon e green  f dark green  p purple
 */
open class PixelArt(private val rows: List<String>) {
    open val image: ImageBitmap by lazy {
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        for (y in 0 until 16) {
            for (x in 0 until 16) {
                val c = rows.getOrNull(y)?.getOrNull(x)?.let { PALETTE[it] } ?: 0
                bmp.setPixel(x, y, c)
            }
        }
        bmp.asImageBitmap()
    }
}

private val PALETTE: Map<Char, Int> = mapOf(
    'k' to 0xFF000000.toInt(),
    'w' to 0xFFFFFFFF.toInt(),
    'g' to 0xFFC0C0C0.toInt(),
    'd' to 0xFF808080.toInt(),
    'n' to 0xFF000080.toInt(),
    'u' to 0xFF0000FF.toInt(),
    'c' to 0xFF00FFFF.toInt(),
    't' to 0xFF008080.toInt(),
    'y' to 0xFFFFFF00.toInt(),
    'o' to 0xFF808000.toInt(),
    'r' to 0xFFFF0000.toInt(),
    'm' to 0xFF800000.toInt(),
    'e' to 0xFF00FF00.toInt(),
    'f' to 0xFF008000.toInt(),
    'p' to 0xFF800080.toInt(),
)

/** Draws a bitmap with nearest-neighbour scaling so the pixels stay crisp and chunky. */
@Composable
fun PixelImage(image: ImageBitmap, iconSize: Dp, modifier: Modifier = Modifier, tint: Color? = null, smooth: Boolean = false) {
    Canvas(modifier.size(iconSize)) {
        drawImage(
            image = image,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = if (smooth) FilterQuality.Medium else FilterQuality.None,
            colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.SrcAtop) },
        )
    }
}

@Composable
fun PixelIcon(art: PixelArt, iconSize: Dp, modifier: Modifier = Modifier, tint: Color? = null) {
    PixelImage(art.image, iconSize, modifier, tint)
}

/** A bundled 32x32 PNG (res/drawable-nodpi), decoded once at its native size. */
class ResArt(@DrawableRes private val res: Int) : PixelArt(emptyList()) {
    override val image: ImageBitmap by lazy {
        val opts = BitmapFactory.Options().apply { inScaled = false }
        BitmapFactory.decodeResource(IconRes.resources, res, opts).asImageBitmap()
    }
}

/** Gives the icon loader its Resources; MainActivity sets this before any UI draws. */
object IconRes {
    lateinit var resources: Resources
}

/**
 * The original Windows 95 icons, converted from Icons/ by tools/icons.py.
 * To swap one, change its source in tools/icons.py and run it again.
 */
object Art {
    val flag = ResArt(R.drawable.w95_flag)
    val remotePc = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkk...",
            ".kggggggggggk...",
            ".kgnnnnnnnngk...",
            ".kgnwnnnnnngk...",
            ".kgnwwnnnkkkkkk.",
            ".kgnwwwnnkgggdk.",
            ".kgnwwnnnkguugk.",
            ".kgnnnwnnkguugk.",
            ".kggggggekguugk.",
            ".kkkkkkkkkguugk.",
            ".....kddkkgggdk.",
            "...kkkkkkkggkdk.",
            "...kggggdkgggdk.",
            "...kkkkkkkkkkkk.",
            "................",
        )
    )
    val mine = PixelArt(
        listOf(
            "................",
            ".......k........",
            ".......k........",
            "...k.kkkkk.k....",
            "....kkkkkkk.....",
            "...kkwwkkkkk....",
            "...kkwwkkkkk....",
            ".kkkkkkkkkkkkk..",
            "...kkkkkkkkk....",
            "...kkkkkkkkk....",
            "....kkkkkkk.....",
            "...k.kkkkk.k....",
            ".......k........",
            ".......k........",
            "................",
            "................",
        )
    )
    val cards = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkk......",
            ".kwwwwwwwk......",
            ".kwkwwwwwk......",
            ".kwwkkkkkkkkk...",
            ".kwwkwwwwwwwk...",
            ".kwwkwrwwwwwk...",
            ".kwwkwwrrwrrk...",
            ".kwwkwrrrrrrrk..",
            ".kwwkwrrrrrrwk..",
            ".kwwkwwrrrrwwk..",
            ".kkkkwwwrrwwwk..",
            "....kwwwwwwwwk..",
            "....kwwwwwwrwk..",
            "....kkkkkkkkkk..",
            "................",
        )
    )
    val computer = ResArt(R.drawable.w95_computer)
    val shutdown = ResArt(R.drawable.w95_shutdown)
    val bin = ResArt(R.drawable.w95_bin)
    val folder = ResArt(R.drawable.w95_folder)
    val doc = ResArt(R.drawable.w95_doc)
    val controlPanel = ResArt(R.drawable.w95_control_panel)
    val find = ResArt(R.drawable.w95_find)
    val run = ResArt(R.drawable.w95_run)
    val programs = ResArt(R.drawable.w95_programs)
    val dos = ResArt(R.drawable.w95_dos)
    val floppy = ResArt(R.drawable.w95_floppy)
    val drive = ResArt(R.drawable.w95_drive)
    val network = ResArt(R.drawable.w95_network)
    val help = ResArt(R.drawable.w95_help)
    val info = ResArt(R.drawable.w95_info)
    val error = ResArt(R.drawable.w95_error)
    val warning = ResArt(R.drawable.w95_warning)

    // Stand-ins for the icons of common Android apps (see appIconOverrides)
    val appPhone = ResArt(R.drawable.w95_app_phone)
    val appMessages = ResArt(R.drawable.w95_app_messages)
    val appGmail = ResArt(R.drawable.w95_app_gmail)
    val appCamera = ResArt(R.drawable.w95_app_camera)
    val appStore = ResArt(R.drawable.w95_app_store)
    val appSoundcloud = ResArt(R.drawable.w95_app_soundcloud)
    val appSpotify = ResArt(R.drawable.w95_app_spotify)
    val appGallery = ResArt(R.drawable.w95_app_gallery)
    val appBrave = ResArt(R.drawable.w95_app_brave)
    val logonKey = ResArt(R.drawable.w95_logon_key)
    val binFull = ResArt(R.drawable.w95_bin_full)
    val appBrowser = ResArt(R.drawable.w95_app_browser)
    val appCalculator = ResArt(R.drawable.w95_app_calculator)
    val appCalendar = ResArt(R.drawable.w95_app_calendar)
    val appClock = ResArt(R.drawable.w95_app_clock)
    val appContacts = ResArt(R.drawable.w95_app_contacts)
    val appFind = ResArt(R.drawable.w95_app_find)
    val appHealth = ResArt(R.drawable.w95_app_health)
    val appMembers = ResArt(R.drawable.w95_app_members)
    val appNotes = ResArt(R.drawable.w95_app_notes)
    val appSettings = ResArt(R.drawable.w95_app_settings)
    val appSmartswitch = ResArt(R.drawable.w95_app_smartswitch)
    val appSmartthings = ResArt(R.drawable.w95_app_smartthings)
    val appRecorder = ResArt(R.drawable.w95_app_recorder)
    val appWallet = ResArt(R.drawable.w95_app_wallet)

    // File types in Explorer
    val fileImage = ResArt(R.drawable.w95_file_image)
    val fileVideo = ResArt(R.drawable.w95_file_video)
    val fileAudio = ResArt(R.drawable.w95_file_audio)
    val fileText = ResArt(R.drawable.w95_file_text)
    val fileZip = ResArt(R.drawable.w95_file_zip)
    val fileApk = ResArt(R.drawable.w95_file_apk)
    val fileBlank = ResArt(R.drawable.w95_file_blank)
}
