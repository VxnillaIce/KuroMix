package com.kuromify.kuromix.ui.lyrics

import android.graphics.Bitmap
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.palette.graphics.Palette
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * Apple Music-style background: soft blobs in the cover's colours drifting slowly over each
 * other, like a moving mesh gradient. No image, no hard edges, nothing spinning.
 */
@Composable
fun FlowingArtBackground(art: Bitmap?, colors: Pair<Color, Color>, modifier: Modifier = Modifier) {
    val sw = rememberArtSwatches(art, colors)
    // One full, seamless loop every 40 s; every blob uses whole-number multiples of it.
    // The motion is so slow that 20 updates a second look the same as 60, and in between the
    // cached layer is reused instead of redrawing full-screen gradients every frame.
    var phase by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        while (true) {
            phase = ((android.os.SystemClock.elapsedRealtime() - t0) % LOOP_MS) / LOOP_MS.toFloat() * (2 * PI).toFloat()
            delay(50)
        }
    }
    Canvas(modifier.graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        val w = size.width
        val h = size.height
        val r = max(w, h)
        drawRect(sw[0])
        for (b in BLOBS) {
            val c = sw[b.color]
            val center = Offset(
                w * (b.x + b.ax * sin(phase * b.fx + b.off)),
                h * (b.y + b.ay * cos(phase * b.fy + b.off)),
            )
            val radius = r * b.size
            drawCircle(
                Brush.radialGradient(listOf(c.copy(alpha = b.alpha), c.copy(alpha = 0f)), center, radius),
                radius, center,
            )
        }
        // keep white lyrics readable on light covers
        drawRect(Color.Black.copy(alpha = 0.25f))
    }
}

private const val LOOP_MS = 40_000L

private class Blob(
    val color: Int, val x: Float, val y: Float, val ax: Float, val ay: Float,
    val fx: Int, val fy: Int, val off: Float, val size: Float, val alpha: Float,
)

private val BLOBS = listOf(
    Blob(1, 0.20f, 0.30f, 0.25f, 0.30f, 1, 1, 0.0f, 0.75f, 0.90f),
    Blob(2, 0.80f, 0.70f, 0.25f, 0.30f, 1, 2, 1.7f, 0.70f, 0.85f),
    Blob(3, 0.55f, 0.10f, 0.35f, 0.25f, 2, 1, 3.1f, 0.60f, 0.75f),
    Blob(4, 0.35f, 0.90f, 0.30f, 0.20f, 1, 1, 4.4f, 0.65f, 0.75f),
    Blob(1, 0.95f, 0.20f, 0.20f, 0.30f, 2, 1, 5.3f, 0.50f, 0.60f),
)

/** Five colours from the cover: [0] a dark base, then four accents, all eased between songs. */
@Composable
private fun rememberArtSwatches(art: Bitmap?, fallback: Pair<Color, Color>): List<Color> {
    var target by remember { mutableStateOf<List<Color>?>(null) }
    LaunchedEffect(art) {
        target = if (art == null) null else withContext(Dispatchers.Default) {
            val p = Palette.from(art).maximumColorCount(24).generate()
            val dom = p.getDominantColor(0xFF2A2D40.toInt())
            fun pick(vararg c: Int) = Color(c.firstOrNull { it != 0 } ?: dom)
            val base = lerp(pick(p.getDarkMutedColor(0), p.getDarkVibrantColor(0)), Color.Black, 0.35f)
            listOf(
                base,
                pick(p.getVibrantColor(0), p.getLightVibrantColor(0)),
                pick(p.getMutedColor(0), p.getDarkVibrantColor(0)),
                pick(p.getDominantColor(0)),
                pick(p.getDarkVibrantColor(0), p.getLightMutedColor(0)),
            ).mapIndexed { i, c -> if (i == 0) c else lerp(c, Color.Black, 0.15f) }
        }
    }
    val colors = target ?: listOf(lerp(fallback.first, Color.Black, 0.3f), fallback.second, fallback.first, fallback.second, fallback.first)
    return colors.mapIndexed { i, c -> animateColorAsState(c, tween(1200), label = "sw$i").value }
}
