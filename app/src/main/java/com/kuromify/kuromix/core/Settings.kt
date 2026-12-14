package com.kuromify.kuromix.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class LyricStyle(val label: String) { KARAOKE("Karaoke"), APPLE("Apple Music") }

enum class CodeDisplayMode(val label: String) {
    RERENDER("Re-render (sharpest)"),
    MIRROR("Mirror pixels"),
}

/** A persisted preference that can also be observed. */
class Pref<T> internal constructor(
    private val key: String,
    private val default: T,
    private val read: SharedPreferences.(String, T) -> T,
    private val write: SharedPreferences.Editor.(String, T) -> Unit,
) {
    private val state = MutableStateFlow(default)
    val flow: StateFlow<T> get() = state
    var value: T
        get() = state.value
        set(v) {
            state.value = v
            Settings.sp.edit { write(key, v) }
        }

    /** Changes the value in memory only (used inside the rear-screen app, which has no KuroMix prefs). */
    fun setLocal(v: T) {
        state.value = v
    }

    internal fun load(sp: SharedPreferences) {
        state.value = sp.read(key, default)
    }
}

object Settings {
    const val GOOGLE_WALLET = "com.google.android.apps.walletnfcrel"

    internal lateinit var sp: SharedPreferences
    private val all = mutableListOf<Pref<*>>()

    private fun bool(k: String, d: Boolean) =
        Pref(k, d, { key, def -> getBoolean(key, def) }, { key, v -> putBoolean(key, v) }).also { all += it }

    private fun int(k: String, d: Int) =
        Pref(k, d, { key, def -> getInt(key, def) }, { key, v -> putInt(key, v) }).also { all += it }

    private fun str(k: String, d: String) =
        Pref(k, d, { key, def -> getString(key, def) ?: def }, { key, v -> putString(key, v) }).also { all += it }

    private fun strSet(k: String, d: Set<String>) =
        Pref(k, d, { key, def -> getStringSet(key, def)?.toSet() ?: def }, { key, v -> putStringSet(key, v) })
            .also { all += it }

    // Lyrics
    val rearLyricsEnabled = bool("rear_lyrics", true)
    val lyricStyle = str("lyric_style", LyricStyle.KARAOKE.name)
    val onlineLyrics = bool("online_lyrics", true)
    val tickerLyrics = bool("ticker_lyrics", true)
    val lyricsFolder = str("lyrics_folder", "")
    val lyricOffsetMs = int("lyric_offset_ms", 0)
    val showTranslation = bool("show_translation", true)
    /** Translate lyrics that have no translation of their own (Google Translate). */
    val autoTranslate = bool("auto_translate", false)
    val translateTo = str("translate_to", java.util.Locale.getDefault().language.ifEmpty { "en" })
    /** Romanization under lines in other scripts (Google Translate). */
    val showRomanization = bool("show_romanization", false)
    /** Rear card: hold (instead of tap) to show the player controls. */
    val holdForControls = bool("hold_for_controls", false)
    val hideAfterPauseSec = int("hide_after_pause", 8)
    val keepRearAwake = bool("keep_rear_awake", true)
    /** Show lyrics inside the rear screen's own music card (needs the LSPosed hook). */
    val lyricsInCard = bool("lyrics_in_card", true)
    /** Players whose songs get lyrics. Empty = every app with a media session. */
    val lyricsApps = strSet("lyrics_apps", emptySet())
    /** Online lyric providers that are ticked ([com.kuromify.kuromix.lyrics.LyricProvider] names). */
    val lyricProviders = strSet("lyric_providers", com.kuromify.kuromix.lyrics.LyricProvider.defaults)
    /** Provider priority, comma-separated names, first = most preferred. */
    val lyricProviderOrder = str("lyric_provider_order", com.kuromify.kuromix.lyrics.LyricProvider.defaultOrder)
    /**
     * On: word (syllable) sync from any provider beats line sync, which beats plain text; the order
     * breaks ties. Off: the first provider in the order with synced lyrics wins.
     */
    val bestSyncFirst = bool("best_sync_first", true)
    /** Rear music card: fade the background to black while the rear screen is dim / in AOD. */
    val blackWhenDim = bool("black_when_dim", false)

    // Codes
    val codeMirrorEnabled = bool("code_mirror", true)
    val codeDisplayMode = str("code_display_mode", CodeDisplayMode.RERENDER.name)
    val watchedApps = strSet("watched_apps", setOf(GOOGLE_WALLET))
    val scanIntervalMs = int("scan_interval_ms", 700)
    val codeMaxBrightness = bool("code_max_brightness", true)

    // Rear display (-1 = auto-detect)
    val rearDisplayId = int("rear_display_id", -1)

    fun init(context: Context) {
        sp = context.getSharedPreferences("rear_lyrics", Context.MODE_PRIVATE)
        all.forEach { it.load(sp) }
        // LRC.RED (added in an update) starts ticked and first, for people who already set their own
        if (!sp.getBoolean("added_lrc_red_first", false)) {
            if (sp.contains("lyric_providers")) lyricProviders.value = lyricProviders.value + "LRC_RED"
            if (sp.contains("lyric_provider_order")) {
                lyricProviderOrder.value = (listOf("LRC_RED") + lyricProviderOrder.value.split(',')
                    .map { it.trim() }.filter { it.isNotEmpty() && it != "LRC_RED" }).joinToString(",")
            }
            sp.edit { putBoolean("added_lrc_red_first", true) }
        }
    }

    val style: LyricStyle
        get() = runCatching { LyricStyle.valueOf(lyricStyle.value) }.getOrDefault(LyricStyle.KARAOKE)

    val codeMode: CodeDisplayMode
        get() = runCatching { CodeDisplayMode.valueOf(codeDisplayMode.value) }.getOrDefault(CodeDisplayMode.RERENDER)
}
