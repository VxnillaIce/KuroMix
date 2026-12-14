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
        _state.value = LyricsState(trackId = track.id, loading = true)
        val r = LyricsRepository.find(app, track, skipCache)
        _state.value = LyricsState(track.id, r?.lyrics, r?.source, false)
    }
}
