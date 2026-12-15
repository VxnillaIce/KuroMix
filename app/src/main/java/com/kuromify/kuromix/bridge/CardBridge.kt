package com.kuromify.kuromix.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import androidx.core.graphics.scale
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.Lyrics
import com.kuromify.kuromix.lyrics.LyricsController
import com.kuromify.kuromix.lyrics.LyricsJson
import com.kuromify.kuromix.media.NowPlaying
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Sends what the rear music card needs (song, lyrics, timing, style) to the LSPosed hook running
 * inside com.xiaomi.subscreencenter. Broadcasts are limited to holders of [PERMISSION], a
 * signature permission only KuroMix has.
 */
object CardBridge {
    const val HOST = "com.xiaomi.subscreencenter"
    const val SELF = "com.kuromify.kuromix"
    const val PERMISSION = "com.kuromify.kuromix.permission.REAR_CARD"
    const val ACTION_STATE = "com.kuromify.kuromix.action.CARD_STATE"
    const val ACTION_PLAYBACK = "com.kuromify.kuromix.action.CARD_PLAYBACK"
    const val ACTION_PING = "com.kuromify.kuromix.action.CARD_PING"
    /** Sent by the hook (host → KuroMix) when it starts, or in answer to a ping. */
    const val ACTION_HELLO = "com.kuromify.kuromix.action.CARD_HELLO"
    /** Rear card -> KuroMix: "previous", "set_romanization" / "set_translation" (extra "value"). */
    const val ACTION_COMMAND = "com.kuromify.kuromix.action.CARD_COMMAND"

    /** True once the hook inside the rear-screen app has said hello. */
    val hostConnected = MutableStateFlow(false)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var app: Context
    private var lastLyrics: Lyrics? = null
    private var lastLyricsJson: String? = null
    private var lastArt: android.graphics.Bitmap? = null
    private var lastArtSmall: android.graphics.Bitmap? = null

    fun start(context: Context) {
        app = context.applicationContext
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                hostConnected.value = true
                sendState()
                sendPlayback()
            }
        }, IntentFilter(ACTION_HELLO), Context.RECEIVER_EXPORTED)
        app.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                // only the rear-screen app may send commands (it shares its identity)
                val from = if (android.os.Build.VERSION.SDK_INT >= 34) sentFromPackage else HOST
                if (from != HOST) return
                val cmd = i.getStringExtra("cmd") ?: return
                when (cmd) {
                    "previous" -> NowPlaying.commandHandler?.invoke(cmd)
                    // settings live in KuroMix; the new state comes back to the card
                    // the card sends the value it now shows, so two quick taps can't cross over
                    "set_romanization" -> Settings.showRomanization.value = i.getBooleanExtra("value", false)
                    "set_translation" -> Settings.showTranslation.value = i.getBooleanExtra("value", true)
                    // older card hooks (until the rear app restarts) still send toggles
                    "toggle_romanization" -> Settings.showRomanization.value = !Settings.showRomanization.value
                    "toggle_translation" -> Settings.showTranslation.value = !Settings.showTranslation.value
                }
            }
        }, IntentFilter(ACTION_COMMAND), Context.RECEIVER_EXPORTED)

        scope.launch {
            combine(
                LyricsController.state,
                NowPlaying.track,
                combine(
                    Settings.rearLyricsEnabled.flow, Settings.lyricsInCard.flow, Settings.blackWhenDim.flow,
                    Settings.showRomanization.flow, Settings.holdForControls.flow,
                ) { a -> a.toList() },
                combine(Settings.lyricStyle.flow, Settings.showTranslation.flow, Settings.lyricOffsetMs.flow) { a, b, c -> Triple(a, b, c) },
                NowPlaying.ticker,
            ) { _, _, _, _, _ -> }.collect { sendState() }
        }
        scope.launch { NowPlaying.playback.collect { sendPlayback() } }
        ping()
    }

    fun ping() = send(Intent(ACTION_PING))

    private fun send(i: Intent) {
        i.setPackage(HOST)
        runCatching { app.sendBroadcast(i) }
    }

    private fun sendState() {
        val ls = LyricsController.state.value
        val t = NowPlaying.track.value
        val lyrics = ls.lyrics
        if (lyrics !== lastLyrics) {
            lastLyrics = lyrics
            lastLyricsJson = lyrics?.let(LyricsJson::encode)
        }
        send(Intent(ACTION_STATE).apply {
            putExtra("enabled", Settings.rearLyricsEnabled.value && Settings.lyricsInCard.value)
            putExtra("style", Settings.lyricStyle.value)
            putExtra("translation", Settings.showTranslation.value)
            putExtra("offset", Settings.lyricOffsetMs.value)
            putExtra("blackWhenDim", Settings.blackWhenDim.value)
            putExtra("romanization", Settings.showRomanization.value)
            putExtra("holdForControls", Settings.holdForControls.value)
            putExtra("pkg", t?.packageName); putExtra("title", t?.title); putExtra("artist", t?.artist)
            putExtra("album", t?.album); putExtra("duration", t?.durationMs ?: 0L)
            putExtra("lyricsTrack", ls.trackId); putExtra("source", ls.source); putExtra("loading", ls.loading)
            putExtra("lyrics", lastLyricsJson)
            putExtra("ticker", if (Settings.tickerLyrics.value) NowPlaying.ticker.value?.text else null)
            // 64 px is plenty for a heavily blurred background and keeps the broadcast small
            val art = t?.art
            if (art !== lastArt) {
                lastArt = art
                lastArtSmall = art?.scale(64, 64)
            }
            putExtra("art", lastArtSmall)
        })
    }

    private fun sendPlayback() {
        val p = NowPlaying.playback.value
        send(Intent(ACTION_PLAYBACK).apply {
            putExtra("playing", p.playing); putExtra("pos", p.positionMs)
            putExtra("at", if (p.updatedAt > 0) p.updatedAt else SystemClock.elapsedRealtime())
            putExtra("speed", p.speed)
        })
    }
}
