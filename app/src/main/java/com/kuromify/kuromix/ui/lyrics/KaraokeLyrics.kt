package com.kuromify.kuromix.ui.lyrics

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kuromify.kuromix.lyrics.Lyrics

/**
 * Karaoke style: a centered list on a cover-coloured gradient. The current line grows, and its
 * words fill in as they are sung.
 */
@Composable
fun KaraokeLyrics(
    lyrics: Lyrics,
    position: State<Long>,
    showTranslation: Boolean,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    showRomanization: Boolean = false,
) {
    // State is kept while only the extra lines change (romanization / translation turned on or off):
    // same timings, same layout, so those lines can fade in place.
    val timing = remember(lyrics) { lyrics.lines.map { it.startMs } }
    val current by androidx.compose.runtime.rememberUpdatedState(lyrics)
    val active by remember(timing) { derivedStateOf { current.indexAt(position.value) } }
    val listState = rememberLazyListState()
    LaunchedEffect(timing, active) {
        if (active >= 0) listState.animateScrollToItem(active)
    }
    BoxWithConstraints(modifier) {
        val h = with(LocalDensity.current) { constraints.maxHeight.toDp() }
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = h * 0.36f, bottom = h * 0.6f),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            itemsIndexed(lyrics.lines) { i, line ->
                val isActive = i == active
                val s by animateFloatAsState(if (isActive) 1.12f else 1f, tween(350), label = "scale")
                val a by animateFloatAsState(
                    when {
                        isActive -> 1f
                        line.background -> 0.35f
                        else -> 0.5f
                    }, tween(350), label = "alpha",
                )
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = (7 * scale).dp)
                        .graphicsLayer { scaleX = s; scaleY = s; alpha = a },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SungText(
                        line = line,
                        position = position,
                        active = isActive,
                        style = TextStyle(
                            fontSize = ((if (line.background) 15 else 21) * scale).sp,
                            fontWeight = if (line.background) FontWeight.Medium else FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            lineHeight = ((if (line.background) 19 else 27) * scale).sp,
                        ),
                        baseColor = Color.White.copy(alpha = 0.55f),
                        sungColor = Color(0xFFFFE08A),
                    )
                    val ro = line.romanization
                    FadingLine(showRomanization, ro) {
                        Text(
                            it,
                            color = Color.White.copy(alpha = 0.6f),
                            fontSize = (13 * scale).sp,
                            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 1.dp),
                        )
                    }
                    val tr = line.translation
                    FadingLine(showTranslation, tr) {
                        Text(
                            it,
                            color = Color.White.copy(alpha = 0.7f),
                            fontSize = (14 * scale).sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
            }
        }
    }
}
