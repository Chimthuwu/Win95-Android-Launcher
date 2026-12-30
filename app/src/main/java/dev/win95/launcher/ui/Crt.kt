package dev.win95.launcher.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import dev.win95.launcher.ScreenMode

/** Splits red and blue apart a little, more towards the sides, as a tube did. Android 13 and up. */
private const val FRINGE = """
uniform shader screen;
uniform float2 size;
half4 main(float2 at) {
    float shift = 0.6 + 1.6 * abs(at.x / size.x - 0.5);
    half4 c = screen.eval(at);
    c.r = screen.eval(at + float2(shift, 0.0)).r;
    c.b = screen.eval(at - float2(shift, 0.0)).b;
    return c;
}
"""

@Composable
fun Modifier.crtFringe(): Modifier {
    if (!CrtMode.crt || Build.VERSION.SDK_INT < 33) return this
    val shader = remember { RuntimeShader(FRINGE) }
    return graphicsLayer {
        shader.setFloatUniform("size", size.width, size.height)
        renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "screen").asComposeRenderEffect()
    }
}

/** Scanlines and dark corners over everything. It takes no touches. */
@Composable
fun CrtLayer(screen: ScreenMode) {
    if (!CrtMode.crt) return
    Canvas(Modifier.fillMaxSize()) {
        val line = maxOf(1f, density.toInt().toFloat())
        var y = 0f
        while (y < size.height) {
            drawRect(Color.Black.copy(alpha = 0.16f), Offset(0f, y), Size(size.width, line))
            y += line * 3
        }
        drawRect(
            Brush.radialGradient(
                0.6f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.55f),
                center = center, radius = size.maxDimension * 0.68f,
            )
        )
    }
    if (CrtMode.flicker) Flicker()
    if (screen == ScreenMode.SafeToTurnOff) PowerOff()
}

/** A faint bright band rolling down the screen. No flashing. */
@Composable
private fun Flicker() {
    val at by rememberInfiniteTransition(label = "crt").animateFloat(
        0f, 1f, infiniteRepeatable(tween(5000, easing = LinearEasing), RepeatMode.Restart), label = "band",
    )
    Canvas(Modifier.fillMaxSize()) {
        val h = size.height * 0.18f
        val top = at * (size.height + h) - h
        drawRect(
            Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.06f), Color.Transparent), top, top + h),
            Offset(0f, top), Size(size.width, h),
        )
    }
}

/** The picture folding into a line and then a dot, before "safe to turn off" shows. */
@Composable
private fun PowerOff() {
    val at = remember { Animatable(0f) }
    LaunchedEffect(Unit) { at.animateTo(1f, tween(900, easing = LinearEasing)) }
    if (at.value >= 1f) return
    Canvas(Modifier.fillMaxSize()) {
        val t = at.value
        val tall = if (t < 0.5f) size.height * (1f - t * 2f) else 0f
        val wide = if (t < 0.5f) size.width else size.width * (1f - (t - 0.5f) * 2f)
        val h = maxOf(tall, 3.dp.toPx())
        drawRect(Color.Black)
        drawRect(
            Color.White.copy(alpha = (0.25f + t).coerceAtMost(1f)),
            Offset((size.width - wide) / 2f, (size.height - h) / 2f), Size(wide, h),
        )
    }
}
