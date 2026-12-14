package com.kuromify.kuromix.lyrics

import android.content.Context
import com.kuromify.kuromix.media.NowPlaying
import com.kuromify.kuromix.media.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import com.kuromify.kuromix.core.Settings

data class LyricsState(
    val trackId: String? = null,
    val lyrics: Lyrics? = null,
    val source: String? = null,
    val loading: Boolean = false,
)

/** Loads lyrics whenever the song changes. */
object LyricsController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(LyricsState())
    val state: StateFlow<LyricsState> = _state.asStateFlow()
    private lateinit var app: Context

    fun start(context: Context) {
        app = context.applicationContext
        scope.launch {
            NowPlaying.track.distinctUntilChangedBy { it?.id }.collectLatest { load(it, false) }
        }
        // translation / romanization switched: redo the current song's extras
        scope.launch {
            combine(
                Settings.showTranslation.flow, Settings.autoTranslate.flow,
                Settings.translateTo.flow, Settings.showRomanization.flow,
            ) { a, b, c, d -> listOf(a, b, c, d) }.drop(1).collectLatest {
                val s = _state.value
                val base = baseLyrics ?: return@collectLatest
                if (s.trackId == null || s.loading) return@collectLatest
                // swap the lyrics once, when the new version is ready, so the view doesn't jump
                enrich(s.trackId, base, s.source)
            }
        }
    }

    /** Lyrics as found, before translation / romanization were added. */
    private var baseLyrics: Lyrics? = null

    private suspend fun enrich(trackId: String, base: Lyrics, source: String?) {
        val translateTo = Settings.translateTo.value.takeIf { Settings.showTranslation.value && Settings.autoTranslate.value }
        val romanize = Settings.showRomanization.value
        if (translateTo == null && !romanize) {
            val s = _state.value
            if (s.trackId == trackId && s.lyrics !== base) _state.value = s.copy(lyrics = base)
            return
        }
        val enriched = withContext(Dispatchers.IO) { LyricsTranslator.enrich(app, trackId, base, translateTo, romanize) }
        if (_state.value.trackId == trackId && enriched !== base) _state.value = LyricsState(trackId, enriched, source, false)
    }

    /** Used inside the rear-screen app: state comes from KuroMix over a broadcast. */
    fun publishRemote(s: LyricsState) {
        _state.value = s
    }

    fun reload() {
        scope.launch { load(NowPlaying.track.value, true) }
    }

    private suspend fun load(track: Track?, skipCache: Boolean) {
        if (track == null) {
            _state.value = LyricsState()
            return
        }
        baseLyrics = null
        _state.value = LyricsState(trackId = track.id, loading = true)
        val r = LyricsRepository.find(app, track, skipCache)
        baseLyrics = r?.lyrics
        _state.value = LyricsState(track.id, r?.lyrics, r?.source, false)
        r?.lyrics?.let { enrich(track.id, it, r.source) }
    }
}
