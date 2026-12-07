package dev.win95.launcher.ui

import android.graphics.Bitmap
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
import kotlin.math.roundToInt

/**
 * 16x16 pixel art written as text, one char per pixel, in the classic Windows 16-colour palette.
 *   . transparent   k black   w white   g light gray   d dark gray
 *   n navy   u blue   c cyan   t teal   y yellow   o olive
 *   r red    m maroon e green  f dark green  p purple
 */
class PixelArt(private val rows: List<String>) {
    val image: ImageBitmap by lazy {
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
fun PixelImage(image: ImageBitmap, iconSize: Dp, modifier: Modifier = Modifier, tint: Color? = null) {
    Canvas(modifier.size(iconSize)) {
        drawImage(
            image = image,
            dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
            filterQuality = FilterQuality.None,
            colorFilter = tint?.let { ColorFilter.tint(it, BlendMode.SrcAtop) },
        )
    }
}

@Composable
fun PixelIcon(art: PixelArt, iconSize: Dp, modifier: Modifier = Modifier, tint: Color? = null) {
    PixelImage(art.image, iconSize, modifier, tint)
}

private fun circleIcon(fill: Char, mark: List<String>): PixelArt {
    val f = fill.toString()
    val rows = buildList {
        add("................")
        add("....kkkkkkkk....")
        add("...kk" + f.repeat(6) + "kk...")
        add("..k" + f.repeat(10) + "k..")
        mark.forEach { add(".k" + it + "k.") }
        add("..k" + f.repeat(10) + "k..")
        add("...kk" + f.repeat(6) + "kk...")
        add("....kkkkkkkk....")
    }
    return PixelArt(rows)
}

object Art {
    val flag = PixelArt(
        listOf(
            "................",
            ".k..............",
            ".k.rrrrr.eeeee..",
            ".k.rrrrr.eeeee..",
            ".k.rrrrr.eeeee..",
            ".k.rrrrr.eeeee..",
            ".k.rrrrr.eeeee..",
            ".k..............",
            ".k.uuuuu.yyyyy..",
            ".k.uuuuu.yyyyy..",
            ".k.uuuuu.yyyyy..",
            ".k.uuuuu.yyyyy..",
            ".k.uuuuu.yyyyy..",
            ".k..............",
            ".k..............",
            "................",
        )
    )

    val computer = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkkk.",
            ".kwwwwwwwwwwwwk.",
            ".kwggggggggggdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwgkttttttkgdk.",
            ".kwgkttttttkgdk.",
            ".kwgkttttttkgdk.",
            ".kwgkttttttkgdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwggggggggggdk.",
            ".kddddddddddddk.",
            ".kkkkkkkkkkkkkk.",
            ".....kggggk.....",
            "..kggggggggggk..",
            "..kkkkkkkkkkkk..",
        )
    )

    val shutdown = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkkk.",
            ".kwwwwwwwwwwwwk.",
            ".kwggggggggggdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwgkkyyyykkgdk.",
            ".kwgkkyyyykkgdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwgkkkkkkkkgdk.",
            ".kwggggggggggdk.",
            ".kddddddddddddk.",
            ".kkkkkkkkkkkkkk.",
            ".....kggggk.....",
            "..kggggggggggk..",
            "..kkkkkkkkkkkk..",
        )
    )

    val bin = PixelArt(
        listOf(
            "................",
            ".....kkkkkk.....",
            "....kggggggk....",
            "..kkkkkkkkkkkk..",
            "..kwggggggggdk..",
            "...kwgkgkgkdk...",
            "...kwgkgkgkdk...",
            "...kwggeeggdk...",
            "...kwggeeggdk...",
            "...kwggeeggdk...",
            "...kwgkgkgkdk...",
            "...kwgkgkgkdk...",
            "...kwgkgkgkdk...",
            "...kkkkkkkkkk...",
            "................",
            "................",
        )
    )

    val folder = PixelArt(
        listOf(
            "................",
            "................",
            ".kkkkkk.........",
            ".kwyyyyk........",
            ".kkkkkkkkkkkkkk.",
            ".kwyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kyyyyyyyyyyyok.",
            ".kooooooooooook.",
            ".kkkkkkkkkkkkkk.",
            "................",
            "................",
        )
    )

    val doc = PixelArt(
        listOf(
            "................",
            "...kkkkkkkkkk...",
            "...kwwwwwwwwk...",
            "...kwkkkkkkwk...",
            "...kwwwwwwwwk...",
            "...kwkkkkkkwk...",
            "...kwwwwwwwwk...",
            "...kwkkkkkkwk...",
            "...kwwwwwwwwk...",
            "...kwkkkkkkwk...",
            "...kwwwwwwwwk...",
            "...kwkkkkkkwk...",
            "...kwwwwwwwwk...",
            "...kkkkkkkkkk...",
            "................",
            "................",
        )
    )

    val controlPanel = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkkk.",
            ".knnnnnnnnnnnnk.",
            ".kwwwwwwwwwwwwk.",
            ".kwggggggggggdk.",
            ".kwggggwwdgggdk.",
            ".kwgkkkwwdkkgdk.",
            ".kwggggwwdgggdk.",
            ".kwggggggggggdk.",
            ".kwgggwwdggggdk.",
            ".kwgkkwwdkkkgdk.",
            ".kwgggwwdggggdk.",
            ".kddddddddddddk.",
            ".kkkkkkkkkkkkkk.",
            "................",
            "................",
        )
    )

    val find = PixelArt(
        listOf(
            "................",
            "...kkkkk........",
            "..kccccck.......",
            ".kwwccccck......",
            ".kwcccccck......",
            ".kccccccck......",
            ".kccccccck......",
            ".kccccccck......",
            "..kccccck.......",
            "...kkkkk.kk.....",
            ".........kkk....",
            "..........kkk...",
            "...........kkk..",
            "............kkk.",
            ".............kk.",
            "................",
        )
    )

    val run = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkkk.",
            ".knnnnnnnnnnnnk.",
            ".kwwwwwwwwwwwwk.",
            ".kwggggggggggdk.",
            ".kwgggggkggggdk.",
            ".kwggggggkgggdk.",
            ".kwkkkkkkkkggdk.",
            ".kwggggggkgggdk.",
            ".kwgggggkggggdk.",
            ".kwggggggggggdk.",
            ".kddddddddddddk.",
            ".kkkkkkkkkkkkkk.",
            "................",
            "................",
            "................",
        )
    )

    val programs = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkk.....",
            ".knnnnnnnnk.....",
            ".kggggggggk.....",
            ".kggggggggk.....",
            ".kgggkkkkkkkkkk.",
            ".kgggknnnnnnnnk.",
            ".kgggkwwwwwwwwk.",
            ".kkkkkwwwwwwwwk.",
            ".....kwwwwwwwwk.",
            ".....kwwwwwwwwk.",
            ".....kwwwwwwwwk.",
            ".....kwwwwwwwwk.",
            ".....kwwwwwwwwk.",
            ".....kkkkkkkkkk.",
            "................",
        )
    )

    val dos = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkkk.",
            ".kggggggggggggk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkgkkkkkkkkkk.",
            ".kkkkgkkkkkkkkk.",
            ".kkkgkkkkkkkkkk.",
            ".kkkkkkgggkkkkk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkkkkkkkkkkkk.",
            ".kkkkkkkkkkkkkk.",
            "................",
            "................",
        )
    )

    val floppy = PixelArt(
        listOf(
            "................",
            ".kkkkkkkkkkkkk..",
            ".kddgggggdddddk.",
            ".kddgkkgkdddddk.",
            ".kddgggggdddddk.",
            ".kddgggggdddddk.",
            ".kddddddddddddk.",
            ".kdwwwwwwwwwwdk.",
            ".kdwwwwwwwwwwdk.",
            ".kdwkkkkkkkkwdk.",
            ".kdwwwwwwwwwwdk.",
            ".kdwkkkkkkkkwdk.",
            ".kdwwwwwwwwwwdk.",
            ".kddddddddddddk.",
            ".kkkkkkkkkkkkkk.",
            "................",
        )
    )

    val drive = PixelArt(
        listOf(
            "................",
            "................",
            "................",
            "................",
            "................",
            "..kkkkkkkkkkkk..",
            "..kwwwwwwwwwwk..",
            "..kwggggggggdk..",
            "..kwggggggggdk..",
            "..kwgkkkkkkgdk..",
            "..kwggggggeedk..",
            "..kddddddddddk..",
            "..kkkkkkkkkkkk..",
            "................",
            "................",
            "................",
        )
    )

    val network = PixelArt(
        listOf(
            "................",
            ".kkkkkkkk.......",
            ".kttttttk.......",
            ".kttttttk.......",
            ".kttttttk.......",
            ".kkkkkkkk.......",
            "...kggggk.......",
            "..kkkkkkkk......",
            ".......kkkkkkkk.",
            ".......kttttttk.",
            ".......kttttttk.",
            ".......kttttttk.",
            ".......kkkkkkkk.",
            ".........kggggk.",
            "........kkkkkkkk",
            "................",
        )
    )

    val help = circleIcon(
        'u',
        listOf(
            "uuuuwwwwuuuu",
            "uuuwwuuwwuuu",
            "uuuuuuuwwuuu",
            "uuuuuuwwuuuu",
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuuuuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
        )
    )

    val info = circleIcon(
        'u',
        listOf(
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuuuuuuuu",
            "uuuuwwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuuwwuuuuu",
            "uuuuwwwwuuuu",
        )
    )

    val error = circleIcon(
        'r',
        listOf(
            "rwwrrrrrrwwr",
            "rrwwrrrrwwrr",
            "rrrwwrrwwrrr",
            "rrrrwwwwrrrr",
            "rrrrrwwrrrrr",
            "rrrrwwwwrrrr",
            "rrrwwrrwwrrr",
            "rrwwrrrrwwrr",
            "rwwrrrrrrwwr",
        )
    )

    val warning = PixelArt(
        listOf(
            "................",
            "................",
            "................",
            ".......kk.......",
            "......kyyk......",
            ".....kykkyk.....",
            "....kyykkyyk....",
            "...kyyykkyyyk...",
            "..kyyyykkyyyyk..",
            ".kyyyyyyyyyyyyk.",
            "kyyyyyykkyyyyyyk",
            "kkkkkkkkkkkkkkkk",
            "................",
            "................",
            "................",
            "................",
        )
    )
}
