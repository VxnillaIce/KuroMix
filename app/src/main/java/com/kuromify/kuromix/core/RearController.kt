package com.kuromify.kuromix.core

import android.content.Context
import com.kuromify.kuromix.code.CodeState
import com.kuromify.kuromix.media.NowPlaying
import com.kuromify.kuromix.rear.RearActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

enum class RearMode { NONE, LYRICS, CODE }

/**
 * Decides what the rear screen shows. A detected code always wins over lyrics. Lyrics show while
 * music plays, and stay for a few seconds after a pause.
 */
object RearController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _mode = MutableStateFlow(RearMode.NONE)
    val mode: StateFlow<RearMode> = _mode.asStateFlow()

    /** Set by "Show on rear now" / romi://lyrics/show; cleared by close. */
    val forceLyrics = MutableStateFlow(false)

    @Volatile
    var activityVisible = false

    @OptIn(ExperimentalCoroutinesApi::class)
    fun start(context: Context) {
        val app = context.applicationContext

        val playingWithGrace = NowPlaying.playback
            .map { it.playing }
            .distinctUntilChanged()
            .flatMapLatest { playing ->
                flow {
                    if (playing) emit(true) else {
                        delay(Settings.hideAfterPauseSec.value * 1000L)
                        emit(false)
                    }
                }
            }

        scope.launch {
            combine(
                CodeState.current,
                playingWithGrace,
                Settings.rearLyricsEnabled.flow,
                combine(forceLyrics, Settings.lyricsInCard.flow) { forced, inCard ->
                    // With "Use the rear music card" on, lyrics only ever go into the stock card
                    // (through the LSPosed hook); KuroMix's own rear screen is used only when it's off.
                    forced to !inCard
                },
                Settings.codeMirrorEnabled.flow,
            ) { code, playing, lyricsOn, (forced, separate), codeOn ->
                when {
                    code != null && (codeOn || code.manual) -> RearMode.CODE
                    separate && (forced || (lyricsOn && playing)) -> RearMode.LYRICS
                    else -> RearMode.NONE
                }
            }.distinctUntilChanged().collect { m ->
                _mode.value = m
                if (m != RearMode.NONE && !activityVisible) {
                    RearDisplay.launch(app, RearActivity::class.java)
                } else if (m == RearMode.CODE) {
                    RearDisplay.wake(app)
                }
            }
        }
    }

    /** Re-shows the rear activity if it was covered (e.g. by the rear-screen launcher). */
    fun relaunchIfNeeded(context: Context) {
        if (_mode.value != RearMode.NONE && !activityVisible) {
            scope.launch { RearDisplay.launch(context.applicationContext, RearActivity::class.java) }
        }
    }

    fun close() {
        forceLyrics.value = false
        CodeState.dismissCurrent()
    }
}
