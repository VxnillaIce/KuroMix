package com.kuromify.kuromix.ui.lyrics

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.palette.graphics.Palette
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.LyricLine
import com.kuromify.kuromix.lyrics.Lyrics
import com.kuromify.kuromix.lyrics.LyricsParser
import com.kuromify.kuromix.lyrics.sungChars
import com.kuromify.kuromix.media.NowPlaying
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.sin

/** Song position in ms, updated every frame while playing, with the user's offset applied. */
@Composable
fun rememberLivePosition(): State<Long> {
    val pb by NowPlaying.playback.collectAsState()
    val offset by Settings.lyricOffsetMs.flow.collectAsState()
    val state = remember { mutableLongStateOf(0L) }
    val wasPlaying = remember { booleanArrayOf(false) }
    LaunchedEffect(pb, offset) {
        // The player re-reports its position now and then, a little ahead of or behind our
        // estimate. Snapping to it makes the highlight stutter, so a small difference is eased out
        // over EASE_MS instead (a real seek, or a pause, still jumps straight there).
        val shown = state.longValue
        val target = pb.positionAt() + offset
        val err = if (pb.playing && wasPlaying[0] && kotlin.math.abs(shown - target) < MAX_EASE_MS) shown - target else 0L
        wasPlaying[0] = pb.playing
        val start = SystemClock.elapsedRealtime()
        state.longValue = target + err
        while (pb.playing) withFrameMillis {
            val left = 1f - ((SystemClock.elapsedRealtime() - start).toFloat() / EASE_MS).coerceIn(0f, 1f)
            state.longValue = pb.positionAt() + offset + (err * left).toLong()
        }
    }
    return state
}

private const val EASE_MS = 600f
private const val MAX_EASE_MS = 500L

/** A looping clock for previews. */
@Composable
fun rememberDemoPosition(lengthMs: Long): State<Long> {
    val state = remember { mutableLongStateOf(0L) }
    LaunchedEffect(lengthMs) {
        val t0 = SystemClock.elapsedRealtime()
        while (true) withFrameMillis { state.longValue = (SystemClock.elapsedRealtime() - t0) % lengthMs }
    }
    return state
}

/**
 * Text whose sung part is painted in [sungColor] as the song plays, word by word and character by
 * character inside the current word. Works across wrapped lines.
 */
@Composable
fun SungText(
    line: LyricLine,
    position: State<Long>,
    active: Boolean,
    style: TextStyle,
    baseColor: Color,
    sungColor: Color,
    modifier: Modifier = Modifier,
    glow: Boolean = false,
) {
    var layout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = line.text,
        style = style,
        color = baseColor,
        onTextLayout = { layout = it },
        modifier = modifier.drawWithContent {
            drawContent()
            if (!active) return@drawWithContent
            val l = layout ?: return@drawWithContent
            val p = line.sungChars(position.value)
            if (p <= 0f) return@drawWithContent
            val path = Path()
            for (k in 0 until l.lineCount) {
                val ls = l.getLineStart(k)
                val le = l.getLineEnd(k, visibleEnd = true)
                if (le <= ls) continue
                val top = l.getLineTop(k)
                val bottom = l.getLineBottom(k)
                val left = l.getLineLeft(k)
                val right = l.getLineRight(k)
                when {
                    p >= le -> path.addRect(Rect(left, top, right, bottom))
                    p > ls -> {
                        val ci = p.toInt().coerceIn(ls, le - 1)
                        val box = l.getBoundingBox(ci)
                        val x = box.left + box.width * (p - ci).coerceIn(0f, 1f)
                        path.addRect(Rect(left, top, x, bottom))
                    }
                }
            }
            clipPath(path) {
                // A blurred text shadow is re-rasterised every frame and was the costliest thing on
                // the rear screen; a few faint offset copies give a similar soft glow for far less.
                if (glow) for ((dx, dy) in GLOW_OFFSETS) {
                    translate(dx, dy) { drawText(l, color = sungColor.copy(alpha = 0.10f)) }
                }
                drawText(l, color = sungColor)
            }
        },
    )
}

private val GLOW_OFFSETS = listOf(-2.5f to 0f, 2.5f to 0f, 0f to -2.5f, 0f to 2.5f)

/** Dark and light colours taken from the cover art, animated when the song changes. */
@Composable
fun rememberArtColors(art: Bitmap?): Pair<Color, Color> {
    var colors by remember { mutableStateOf(Color(0xFF1B1D2A) to Color(0xFF3A3F5C)) }
    LaunchedEffect(art) {
        if (art == null) return@LaunchedEffect
        colors = withContext(Dispatchers.Default) {
            val p = Palette.from(art).maximumColorCount(16).generate()
            val dark = p.getDarkVibrantColor(p.getDarkMutedColor(0xFF1B1D2A.toInt()))
            val light = p.getMutedColor(p.getVibrantColor(0xFF3A3F5C.toInt()))
            Color(dark) to Color(light)
        }
    }
    val a by animateColorAsState(colors.first, tween(900), label = "dark")
    val b by animateColorAsState(colors.second, tween(900), label = "light")
    return a to b
}

/** Three breathing dots for an instrumental gap. [progress] 0..1 fills them in turn. */
@Composable
fun InterludeDots(progress: () -> Float, color: Color, dot: Dp = 10.dp, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(dot * 0.8f)) {
        repeat(3) { i ->
            Box(
                Modifier
                    .size(dot)
                    .graphicsLayer {
                        val p = progress()
                        val filled = ((p * 3) - i).coerceIn(0f, 1f)
                        alpha = 0.3f + 0.7f * filled
                        val breathe = 1f + 0.12f * sin(p * 40f).toFloat()
                        scaleX = breathe; scaleY = breathe
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
    }
}

/** Gap before line [index] long enough to show interlude dots, as (start, end), or null. */
fun Lyrics.interludeBefore(index: Int): Pair<Long, Long>? {
    val line = lines.getOrNull(index) ?: return null
    if (line.background) return null
    val prevEnd = if (index == 0) 0L else lines.subList(0, index).lastOrNull { !it.background }?.endMs ?: 0L
    return if (line.startMs - prevEnd >= 4500) prevEnd to line.startMs else null
}

object DemoLyrics {
    // Original placeholder lyrics for the preview.
    private const val LRC = """
[00:01.00]<00:01.00>Paper <00:01.60>lanterns <00:02.40>drifting <00:03.20>over <00:03.70>the <00:04.00>bay<00:05.00>
[00:01.00]Farolillos de papel sobre la bahía
[00:05.20]<00:05.20>Every <00:05.80>window <00:06.50>humming <00:07.30>with <00:07.60>the <00:07.90>day<00:09.00>
[00:05.20]Cada ventana tararea con el día
[00:09.40]<00:09.40>I <00:09.70>keep <00:10.10>the <00:10.40>quiet <00:11.10>like <00:11.50>a <00:11.70>secret <00:12.60>song<00:13.60>
[00:09.40]Guardo el silencio como una canción secreta
[00:13.80]<00:13.80>Turn <00:14.30>it <00:14.60>over, <00:15.40>play <00:15.90>it <00:16.20>all <00:16.70>night <00:17.20>long<00:18.60>
[00:13.80]Le doy la vuelta, la toco toda la noche
[00:24.00]<00:24.00>And <00:24.30>if <00:24.60>the <00:24.90>morning <00:25.80>finds <00:26.30>us <00:26.70>here<00:28.00>
[00:24.00]Y si la mañana nos encuentra aquí
[00:28.20]<00:28.20>We'll <00:28.70>just <00:29.10>pretend <00:29.90>the <00:30.20>stars <00:30.90>are <00:31.20>near<00:33.00>
[00:28.20]Fingiremos que las estrellas están cerca
"""
    val lyrics: Lyrics by lazy { LyricsParser.parse(LRC.trimIndent())!! }
    const val LENGTH_MS = 35_000L
    const val TITLE = "Lantern Bay"
    const val ARTIST = "KuroMix demo"
}
