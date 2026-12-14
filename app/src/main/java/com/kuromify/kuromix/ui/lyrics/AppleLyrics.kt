package com.kuromify.kuromix.ui.lyrics

import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.scale
import com.kuromify.kuromix.lyrics.Lyrics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private class SpringGeometry {
    var tops = IntArray(0)
    var viewport = 0
}

/**
 * Apple Music style: big left-aligned lines over a slowly moving, blurred cover. Lines move on
 * springs with a small stagger; lines far from the current one are blurred and faded.
 */
@Composable
fun AppleLyrics(
    lyrics: Lyrics,
    position: State<Long>,
    showTranslation: Boolean,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    showRomanization: Boolean = false,
) {
    val active by remember(lyrics) { derivedStateOf { lyrics.indexAt(position.value) } }
    val n = lyrics.lines.size
    val offsets = remember(lyrics) { List(n) { Animatable(0f) } }
    val geo = remember(lyrics) { SpringGeometry() }
    val layoutVersion = remember(lyrics) { mutableIntStateOf(0) }
    val placed = remember(lyrics) { booleanArrayOf(false) }
    val anchor = active.coerceAtLeast(0)

    LaunchedEffect(lyrics, anchor, layoutVersion.intValue) {
        val tops = geo.tops
        if (tops.size != n || n == 0) return@LaunchedEffect
        val target = tops[anchor] - geo.viewport * 0.3f
        if (!placed[0]) {
            placed[0] = true
            offsets.forEach { it.snapTo(target) }
            return@LaunchedEffect
        }
        offsets.forEachIndexed { i, a ->
            launch {
                val d = i - anchor
                if (d > 0) delay(min(d, 8) * 45L)
                a.animateTo(target, spring(dampingRatio = 0.86f, stiffness = 95f))
            }
        }
    }

    Layout(
        modifier = modifier.clipToBounds(),
        content = {
            lyrics.lines.forEachIndexed { i, line ->
                val dist = if (active < 0) i + 1 else abs(i - active)
                val isActive = i == active
                val alpha by animateFloatAsState(
                    when {
                        isActive -> 1f
                        line.background -> 0.3f
                        else -> 0.38f
                    }, tween(400), label = "a",
                )
                val s by animateFloatAsState(if (isActive) 1f else 0.95f, spring(0.8f, 200f), label = "s")
                val alignEnd = line.alternateSinger
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = (22 * scale).dp)
                        .graphicsLayer {
                            this.alpha = alpha
                            scaleX = s; scaleY = s
                            transformOrigin = TransformOrigin(if (alignEnd) 1f else 0f, 0.5f)
                        }
                        .blur((min(dist, 4) * 1.3f).dp, BlurredEdgeTreatment.Unbounded),
                    horizontalAlignment = if (alignEnd) Alignment.End else Alignment.Start,
                ) {
                    val gap = remember(lyrics, i) { lyrics.interludeBefore(i) }
                    val inGap by remember(gap) { derivedStateOf { gap != null && position.value in gap.first until gap.second } }
                    val bgActive by remember(line) {
                        derivedStateOf { line.background && position.value in line.startMs until line.endMs }
                    }
                    if (gap != null) {
                        val (gs, ge) = gap
                        if (inGap) InterludeDots(
                            progress = { ((position.value - gs).toFloat() / (ge - gs)).coerceIn(0f, 1f) },
                            color = Color.White,
                            dot = (9 * scale).dp,
                            modifier = Modifier.padding(bottom = 10.dp),
                        )
                    }
                    SungText(
                        line = line,
                        position = position,
                        active = isActive || bgActive,
                        style = TextStyle(
                            fontSize = ((if (line.background) 17 else 27) * scale).sp,
                            lineHeight = ((if (line.background) 22 else 33) * scale).sp,
                            fontWeight = if (line.background) FontWeight.SemiBold else FontWeight.ExtraBold,
                            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
                        ),
                        baseColor = Color.White.copy(alpha = 0.42f),
                        sungColor = Color.White,
                        glow = true,
                    )
                    val ro = line.romanization
                    if (showRomanization && !ro.isNullOrBlank()) {
                        Text(
                            ro,
                            color = Color.White.copy(alpha = 0.55f),
                            fontSize = (14 * scale).sp,
                            fontWeight = FontWeight.Medium,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                    val tr = line.translation
                    if (showTranslation && !tr.isNullOrBlank()) {
                        Text(
                            tr,
                            color = Color.White.copy(alpha = 0.62f),
                            fontSize = (15 * scale).sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = if (alignEnd) TextAlign.End else TextAlign.Start,
                            modifier = Modifier.padding(top = 3.dp),
                        )
                    }
                }
            }
        },
    ) { measurables, c ->
        val childC = Constraints(minWidth = c.maxWidth, maxWidth = c.maxWidth)
        val ps = measurables.map { it.measure(childC) }
        val gap = (16 * scale).dp.roundToPx()
        val tops = IntArray(ps.size)
        var y = 0
        ps.forEachIndexed { i, p -> tops[i] = y; y += p.height + gap }
        geo.viewport = c.maxHeight
        if (!tops.contentEquals(geo.tops)) {
            geo.tops = tops
            layoutVersion.intValue++
        }
        layout(c.maxWidth, c.maxHeight) {
            ps.forEachIndexed { i, p ->
                val yy = tops[i] - (offsets.getOrNull(i)?.value ?: 0f)
                if (yy + p.height > -300 && yy < c.maxHeight + 300) p.place(0, yy.roundToInt())
            }
        }
    }
}

/** Slowly turning, heavily blurred copies of the cover, like Apple Music's lyric screen. */
@Composable
fun FlowingArtBackground(art: Bitmap?, colors: Pair<Color, Color>, modifier: Modifier = Modifier) {
    Box(modifier.background(Brush.linearGradient(listOf(colors.second, colors.first)))) {
        if (art != null) {
            // Shrinking the cover to a few pixels is already a cheap blur.
            val tiny = remember(art) { art.scale(24, 24).asImageBitmap() }
            val t = rememberInfiniteTransition(label = "flow")
            val rot by t.animateFloat(0f, 360f, infiniteRepeatable(tween(48_000, easing = LinearEasing)), label = "rot")
            val blur = if (Build.VERSION.SDK_INT >= 31) Modifier.blur(24.dp) else Modifier
            Image(
                tiny, null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { scaleX = 2.2f; scaleY = 2.2f; rotationZ = rot }
                    .then(blur),
            )
            Image(
                tiny, null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.High,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.6f; scaleY = 1.6f; rotationZ = -rot * 1.3f
                        translationX = size.width * 0.25f; alpha = 0.65f
                    }
                    .then(blur),
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.3f)))
    }
}
