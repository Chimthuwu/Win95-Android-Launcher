package dev.win95.launcher.lock

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import androidx.compose.ui.graphics.asAndroidBitmap
import android.util.DisplayMetrics
import android.view.WindowManager
import dev.win95.launcher.ui.Art
import kotlin.random.Random

/**
 * Draws a Windows 95 startup-style picture (blue sky, soft clouds, the flag and "Windows 95") at the
 * screen's size and sets it as Android's lock screen wallpaper. The home screen wallpaper is untouched.
 */
object LockWallpaper {

    /** Blocking (call off the main thread). Throws if Android refuses. */
    fun apply(ctx: Context) {
        val bmp = draw(ctx)
        WallpaperManager.getInstance(ctx).setBitmap(bmp, null, true, WallpaperManager.FLAG_LOCK)
        bmp.recycle()
    }

    private fun draw(ctx: Context): Bitmap {
        val wm = ctx.getSystemService(WindowManager::class.java)
        val (sw, sh) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = wm.maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }
        val w = minOf(sw, sh).coerceAtLeast(720)
        val h = maxOf(sw, sh).coerceAtLeast(1280)
        val density = ctx.resources.displayMetrics.densityDpi / DisplayMetrics.DENSITY_DEFAULT.toFloat()

        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)

        // Sky
        val sky = Paint().apply {
            shader = LinearGradient(0f, 0f, 0f, h.toFloat(), Color.rgb(46, 110, 196), Color.rgb(150, 196, 240), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), sky)

        // Clouds: soft clusters of white puffs (same every time, so the picture doesn't change on reapply)
        val rnd = Random(95)
        val puff = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            maskFilter = BlurMaskFilter(18f * density, BlurMaskFilter.Blur.NORMAL)
        }
        repeat(9) {
            val cx = rnd.nextFloat() * w
            val cy = rnd.nextFloat() * h
            val size = (60 + rnd.nextFloat() * 90) * density
            puff.alpha = 150 + rnd.nextInt(90)
            repeat(7) {
                c.drawCircle(
                    cx + (rnd.nextFloat() - 0.5f) * size * 2.4f,
                    cy + (rnd.nextFloat() - 0.5f) * size * 0.7f,
                    size * (0.45f + rnd.nextFloat() * 0.5f),
                    puff,
                )
            }
        }

        // The flag, pixel-sharp, a little below the middle (Android draws its clock near the top)
        val flagBmp = Art.flag.image.asAndroidBitmap()
        val side = (w * 0.34f).toInt()
        val top = (h * 0.52f).toInt()
        val dst = Rect((w - side) / 2, top, (w + side) / 2, top + side)
        c.drawBitmap(flagBmp, null, dst, Paint().apply { isFilterBitmap = false })

        // "Windows 95"
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = w * 0.11f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            textAlign = Paint.Align.CENTER
            setShadowLayer(4f * density, 3f * density, 3f * density, Color.argb(160, 0, 0, 0))
        }
        c.drawText("Windows 95", w / 2f, dst.bottom + text.textSize * 1.3f, text)
        return bmp
    }
}
