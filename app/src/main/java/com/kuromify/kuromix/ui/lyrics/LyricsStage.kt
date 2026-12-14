package com.kuromify.kuromix.ui.lyrics

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kuromify.kuromix.core.LyricStyle
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.Lyrics
import com.kuromify.kuromix.lyrics.LyricsController
import com.kuromify.kuromix.media.NowPlaying

data class StageData(
    val title: String,
    val artist: String,
    val art: Bitmap?,
    val durationMs: Long,
    val lyrics: Lyrics?,
    val ticker: String?,
    val loading: Boolean,
    val showTranslation: Boolean,
    val showRomanization: Boolean = false,
)

/** Lyrics for whatever is playing now. */
@Composable
fun LiveLyricsStage(
    style: LyricStyle,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    /** Inside the rear music card: no song header (the card is the player). */
    embedded: Boolean = false,
    /** Space kept clear on the left for the rear camera. */
    contentInset: androidx.compose.ui.unit.Dp = 0.dp,
    /** 0..1: black drawn over the background (dim / AOD), animated by the caller. */
    blackout: Float = 0f,
    /** Space kept clear at the bottom (the rear card's player bar). */
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val current by NowPlaying.track.collectAsState()
    // In the rear card, keep the last song while a skip briefly clears the session.
    val last = remember { arrayOfNulls<com.kuromify.kuromix.media.Track>(1) }
    if (current != null) last[0] = current
    val track = current ?: if (embedded) last[0] else null
    val ls by LyricsController.state.collectAsState()
    val ticker by NowPlaying.ticker.collectAsState()
    val tickerOn by Settings.tickerLyrics.flow.collectAsState()
    val showTr by Settings.showTranslation.flow.collectAsState()
    val showRo by Settings.showRomanization.flow.collectAsState()
    val position = rememberLivePosition()
    val t = track
    val data = StageData(
        title = t?.title ?: "Nothing playing",
        artist = t?.artist ?: "",
        art = t?.art,
        durationMs = t?.durationMs ?: 0,
        lyrics = ls.lyrics.takeIf { ls.trackId == t?.id },
        ticker = if (tickerOn) ticker?.text else null,
        loading = ls.loading,
        showTranslation = showTr,
        showRomanization = showRo,
    )
    LyricsStage(style, data, position, modifier, scale, embedded, contentInset, blackout, bottomInset)
}

/** The preview in the settings screen: real lyrics if something is playing, else a demo. */
@Composable
fun PreviewLyricsStage(style: LyricStyle, modifier: Modifier = Modifier, scale: Float = 0.8f) {
    val track by NowPlaying.track.collectAsState()
    if (track != null) {
        LiveLyricsStage(style, modifier, scale)
    } else {
        val pos = rememberDemoPosition(DemoLyrics.LENGTH_MS)
        val showTr by Settings.showTranslation.flow.collectAsState()
        LyricsStage(
            style,
            StageData(DemoLyrics.TITLE, DemoLyrics.ARTIST, null, DemoLyrics.LENGTH_MS, DemoLyrics.lyrics, null, false, showTr),
            pos, modifier, scale,
        )
    }
}

@Composable
fun LyricsStage(
    style: LyricStyle,
    data: StageData,
    position: State<Long>,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    embedded: Boolean = false,
    contentInset: androidx.compose.ui.unit.Dp = 0.dp,
    blackout: Float = 0f,
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val colors = rememberArtColors(data.art)
    Box(modifier.fillMaxSize()) {
        when (style) {
            LyricStyle.KARAOKE -> Box(
                Modifier
                    .fillMaxSize()
                    .background(Brush.verticalGradient(listOf(colors.second, colors.first, Color.Black))),
            )
            LyricStyle.APPLE -> FlowingArtBackground(data.art, colors, Modifier.fillMaxSize())
        }
        if (blackout > 0f) Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = blackout.coerceIn(0f, 1f))))
        Column(Modifier.fillMaxSize().padding(start = contentInset, bottom = bottomInset)) {
            if (style == LyricStyle.KARAOKE && !embedded) Header(data, scale)
            val content = Modifier.weight(1f).fillMaxWidth()
            val lyrics = data.lyrics
            when {
                lyrics != null && lyrics.synced -> when (style) {
                    LyricStyle.KARAOKE -> KaraokeLyrics(lyrics, position, data.showTranslation, content, scale, data.showRomanization)
                    LyricStyle.APPLE -> AppleLyrics(lyrics, position, data.showTranslation, content, scale, data.showRomanization)
                }
                lyrics != null -> PlainLyrics(lyrics, position, data.durationMs, content, scale, style)
                data.ticker != null -> TickerLyrics(data.ticker, content, scale, style)
                else -> NoLyrics(data, content, scale, style)
            }
        }
    }
}

@Composable
private fun Header(data: StageData, scale: Float) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = (10 * scale).dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        data.art?.let {
            val img = remember(it) { it.asImageBitmap() }
            Image(
                img, null, contentScale = ContentScale.Crop,
                modifier = Modifier.size((38 * scale).dp).clip(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(data.title, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = (14 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (data.artist.isNotEmpty()) Text(data.artist, color = Color.White.copy(alpha = 0.7f), fontSize = (12 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Unsynced lyrics: scrolls along with the song's progress. */
@Composable
private fun PlainLyrics(lyrics: Lyrics, position: State<Long>, durationMs: Long, modifier: Modifier, scale: Float, style: LyricStyle) {
    val scroll = rememberScrollState()
    val fraction by remember(durationMs) {
        derivedStateOf { if (durationMs > 0) (position.value.toFloat() / durationMs).coerceIn(0f, 1f) else 0f }
    }
    LaunchedEffect(fraction, scroll.maxValue) {
        scroll.animateScrollTo((scroll.maxValue * fraction).toInt())
    }
    val align = if (style == LyricStyle.APPLE) TextAlign.Start else TextAlign.Center
    Column(modifier.verticalScroll(scroll).padding(horizontal = 22.dp, vertical = 40.dp)) {
        lyrics.lines.forEach {
            Text(
                it.text, color = Color.White.copy(alpha = 0.85f), fontSize = (19 * scale).sp,
                fontWeight = FontWeight.SemiBold, textAlign = align,
                modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
            )
        }
    }
}

/** Live line from the player's status-bar ticker (no timing). */
@Composable
private fun TickerLyrics(text: String, modifier: Modifier, scale: Float, style: LyricStyle) {
    Box(modifier.padding(horizontal = 24.dp), contentAlignment = if (style == LyricStyle.APPLE) Alignment.CenterStart else Alignment.Center) {
        AnimatedContent(
            text,
            transitionSpec = { (slideInVertically { it / 2 } + fadeIn()) togetherWith (slideOutVertically { -it / 2 } + fadeOut()) },
            label = "ticker",
        ) { t ->
            Text(
                t, color = Color.White, fontSize = (28 * scale).sp, lineHeight = (34 * scale).sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = if (style == LyricStyle.APPLE) TextAlign.Start else TextAlign.Center,
            )
        }
    }
}

/** No lyrics (yet): album art, title and artist, laid out for the style. */
@Composable
private fun NoLyrics(data: StageData, modifier: Modifier, scale: Float, style: LyricStyle) {
    val art = data.art?.let { remember(it) { it.asImageBitmap() } }
    val status = if (data.loading) "Looking for lyrics…" else "No lyrics found"
    if (style == LyricStyle.APPLE) {
        Box(modifier.padding(horizontal = 22.dp), contentAlignment = Alignment.CenterStart) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                art?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size((110 * scale).dp).clip(RoundedCornerShape(12.dp)),
                    )
                    Spacer(Modifier.width(18.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(data.title, color = Color.White, fontSize = (24 * scale).sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (data.artist.isNotEmpty()) Text(data.artist, color = Color.White.copy(alpha = 0.7f), fontSize = (16 * scale).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.size(6.dp))
                    Text(status, color = Color.White.copy(alpha = 0.45f), fontSize = (12 * scale).sp)
                }
            }
        }
    } else {
        Box(modifier.padding(horizontal = 20.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                art?.let {
                    Image(
                        it, null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size((84 * scale).dp).clip(RoundedCornerShape(10.dp)),
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text(data.title, color = Color.White, fontSize = (22 * scale).sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (data.artist.isNotEmpty()) Text(data.artist, color = Color.White.copy(alpha = 0.7f), fontSize = (15 * scale).sp, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = Color.White.copy(alpha = 0.45f), fontSize = (12 * scale).sp)
            }
        }
    }
}
