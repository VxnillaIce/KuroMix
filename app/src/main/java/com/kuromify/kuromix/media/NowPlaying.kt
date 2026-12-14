package com.kuromify.kuromix.media

import android.graphics.Bitmap
import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow

data class Track(
    val packageName: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val art: Bitmap?,
) {
    /** Identity of the song, ignoring art (which often arrives later). */
    val id: String get() = "$packageName|$title|$artist|$album"
}

data class Playback(
    val playing: Boolean = false,
    val positionMs: Long = 0,
    /** SystemClock.elapsedRealtime() when [positionMs] was reported. */
    val updatedAt: Long = 0,
    val speed: Float = 1f,
) {
    fun positionAt(now: Long = SystemClock.elapsedRealtime()): Long =
        if (playing) positionMs + ((now - updatedAt) * speed).toLong() else positionMs
}

/** A lyric line pushed through the music app's notification ticker (Flyme status-bar lyrics). */
data class TickerLine(val text: String, val packageName: String, val at: Long)

object NowPlaying {
    val track = MutableStateFlow<Track?>(null)
    val playback = MutableStateFlow(Playback())
    val ticker = MutableStateFlow<TickerLine?>(null)
    val listenerConnected = MutableStateFlow(false)
    /** The player's own favourite / like action, if it has one. */
    val favorite = MutableStateFlow<FavoriteAction?>(null)
    /** Set by the media listener: runs "previous" or "favorite" on the current player. */
    @Volatile
    var commandHandler: ((String) -> Unit)? = null
}

data class FavoriteAction(val name: String, val liked: Boolean)
