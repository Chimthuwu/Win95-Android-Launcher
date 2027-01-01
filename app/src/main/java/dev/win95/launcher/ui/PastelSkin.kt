package dev.win95.launcher.ui

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dev.win95.launcher.PastelArt
import dev.win95.launcher.PastelPaint
import java.util.WeakHashMap

/** The "Pastel" icon style: one switch that every icon on screen follows. */
object PastelSkin {
    /** Set by the view model from the general icon style. Compose redraws icons when it changes. */
    var on by mutableStateOf(false)

    /** Whether apps with no pastel drawing show their logo in a little window. */
    var windows by mutableStateOf(true)

    private val cache = WeakHashMap<ImageBitmap, ImageBitmap>()
    private val framed = WeakHashMap<ImageBitmap, ImageBitmap>()

    /** Built-in icons the pastel set has its own drawing of. */
    private val twins: Map<PixelArt, PixelArt> by lazy {
        with(PastelArt) {
            mapOf(
                Art.computer to pThisComputer, Art.remotePc to pThisComputer, Art.bin to pRecycleBinEmpty,
                Art.binFull to pRecycleBinFull, Art.folder to pFolderClosed, Art.doc to pTextFile,
                Art.controlPanel to pTools, Art.find to pSearch, Art.programs to pProgram,
                Art.network to pParsec, Art.drive to pDrive, Art.floppy to pFlopDrive, Art.cards to pGames,
                Art.calculator to pCalculator, Art.fileImage to pImageFile, Art.fileVideo to pVideoFile,
                Art.fileAudio to pAudioFile, Art.fileText to pTextFile,
                Art.appPhone to pPhone, Art.appCamera to pCamera, Art.appGmail to pMail,
                Art.appMessages to pMail, Art.appSoundcloud to pMusic, Art.appSpotify to pMusic,
                Art.appBrowser to pWorld, Art.appBrave to pWorld, Art.appCalculator to pCalculator,
                Art.appCalendar to pCalendar, Art.appClock to pClock, Art.appContacts to pContactBook,
                Art.appFind to pSearch, Art.appNotes to pStickyNote, Art.appSettings to pTools,
                Art.appRecorder to pMicrophone, Art.appGallery to pImageFile,
            )
        }
    }

    private val own: Set<PixelArt> by lazy { PastelArt.all.mapTo(HashSet()) { it.second } }

    /** A built-in icon in pastel: its own drawing, or the Windows 95 one repainted. */
    fun art(art: PixelArt): ImageBitmap = when {
        art in own -> art.base
        else -> twins[art]?.base ?: image(art.base)
    }

    /** Any other picture (an app's own icon, one sent from the PC) repainted as a chunky pastel icon. */
    fun image(source: ImageBitmap): ImageBitmap = synchronized(cache) {
        cache.getOrPut(source) {
            var bmp = source.asAndroidBitmap()
            if (bmp.config == Bitmap.Config.HARDWARE) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            if (bmp.width > SIDE || bmp.height > SIDE) bmp = Bitmap.createScaledBitmap(bmp, SIDE, SIDE, true)
            val w = bmp.width
            val h = bmp.height
            val pixels = IntArray(w * h)
            bmp.getPixels(pixels, 0, w, 0, 0, w, h)
            val out = PastelPaint.paint(pixels, w, h, outline = w >= SIDE)
            Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    /** An app's own icon as a logo in a pastel window. */
    fun window(source: ImageBitmap): ImageBitmap = synchronized(framed) {
        framed.getOrPut(source) {
            var bmp = source.asAndroidBitmap()
            if (bmp.config == Bitmap.Config.HARDWARE) bmp = bmp.copy(Bitmap.Config.ARGB_8888, false)
            bmp = Bitmap.createScaledBitmap(bmp, LOGO_SIDE, LOGO_SIDE, true)
            val pixels = IntArray(LOGO_SIDE * LOGO_SIDE)
            bmp.getPixels(pixels, 0, LOGO_SIDE, 0, 0, LOGO_SIDE, LOGO_SIDE)
            Bitmap.createBitmap(PastelPaint.window(pixels, LOGO_SIDE), PastelPaint.WINDOW_SIDE, PastelPaint.WINDOW_SIDE, Bitmap.Config.ARGB_8888).asImageBitmap()
        }
    }

    private const val SIDE = 32
    private const val LOGO_SIDE = 96
}
