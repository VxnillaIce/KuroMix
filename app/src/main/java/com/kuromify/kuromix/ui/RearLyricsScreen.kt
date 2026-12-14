package com.kuromify.kuromix.ui

import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kuromify.kuromix.bridge.CardBridge
import com.kuromify.kuromix.core.LyricStyle
import com.kuromify.kuromix.core.RearController
import com.kuromify.kuromix.core.RearDisplay
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.LyricsController
import com.kuromify.kuromix.lyrics.LyricsRepository
import com.kuromify.kuromix.media.NowPlaying
import com.kuromify.kuromix.ui.lyrics.PreviewLyricsStage
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.basic.VerticalScrollBar
import top.yukonga.miuix.kmp.basic.rememberScrollBarAdapter
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.Back
import top.yukonga.miuix.kmp.icon.extended.Close
import top.yukonga.miuix.kmp.interfaces.ExperimentalScrollBarApi
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.OverlayDropdownPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.preference.CheckboxPreference
import com.kuromify.kuromix.lyrics.LyricProvider
import top.yukonga.miuix.kmp.utils.overScrollVertical
import kotlin.math.roundToInt

/** Rear Lyrics module: live lyrics in the rear screen's music card (or a rear screen of its own). */
@OptIn(ExperimentalScrollBarApi::class)
@Composable
fun RearLyricsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val enabled by Settings.rearLyricsEnabled.flow.collectAsState()
    val styleName by Settings.lyricStyle.flow.collectAsState()
    val style = runCatching { LyricStyle.valueOf(styleName) }.getOrDefault(LyricStyle.KARAOKE)
    val inCard by Settings.lyricsInCard.flow.collectAsState()
    val host by CardBridge.hostConnected.collectAsState()
    val online by Settings.onlineLyrics.flow.collectAsState()
    val providers by Settings.lyricProviders.flow.collectAsState()
    val providerOrder by Settings.lyricProviderOrder.flow.collectAsState()
    val bestSyncFirst by Settings.bestSyncFirst.flow.collectAsState()
    val ticker by Settings.tickerLyrics.flow.collectAsState()
    val translation by Settings.showTranslation.flow.collectAsState()
    val autoTranslate by Settings.autoTranslate.flow.collectAsState()
    val translateTo by Settings.translateTo.flow.collectAsState()
    val romanization by Settings.showRomanization.flow.collectAsState()
    val holdControls by Settings.holdForControls.flow.collectAsState()
    val restartBtn by Settings.restartButton.flow.collectAsState()
    val favoriteBtn by Settings.favoriteButton.flow.collectAsState()
    val folder by Settings.lyricsFolder.flow.collectAsState()
    val offset by Settings.lyricOffsetMs.flow.collectAsState()
    val hideAfter by Settings.hideAfterPauseSec.flow.collectAsState()
    val keepAwake by Settings.keepRearAwake.flow.collectAsState()
    val track by NowPlaying.track.collectAsState()
    val ls by LyricsController.state.collectAsState()
    val aspect = remember { RearDisplay.aspect(context).coerceIn(0.5f, 2.2f) }
    val lyricsApps by Settings.lyricsApps.flow.collectAsState()
    val blackWhenDim by Settings.blackWhenDim.flow.collectAsState()
    var pickingApp by remember { mutableStateOf(false) }

    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Settings.lyricsFolder.value = uri.toString()
            LyricsController.reload()
        }
    }

    val scrollBehavior = MiuixScrollBehavior()
    val lazyListState = rememberLazyListState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = "Rear Lyrics",
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(imageVector = MiuixIcons.Back, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                state = lazyListState,
                modifier = Modifier
                    .fillMaxSize()
                    .overScrollVertical()
                    .nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(
                    top = padding.calculateTopPadding() + 8.dp,
                    bottom = padding.calculateBottomPadding() + 16.dp
                )
            ) {
                item {
                    SetupCard(needsNotifications = true, needsAccessibility = false)
                }

                item {
                    SmallTitle(text = "LYRICS")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        SwitchPreference(
                            title = "Show lyrics on the rear screen",
                            summary = "While music plays",
                            checked = enabled,
                            onCheckedChange = { Settings.rearLyricsEnabled.value = it }
                        )
                        SwitchPreference(
                            title = "Use the rear music card",
                            summary = when {
                                !inCard -> "Off: KuroMix opens its own rear screen while music plays"
                                host -> "Connected: lyrics replace the stock music player. Tap them to see its controls."
                                else -> "Waiting for the rear screen hook (Back display in KuroMix's LSPosed scope)"
                            },
                            checked = inCard,
                            onCheckedChange = {
                                Settings.lyricsInCard.value = it
                                if (it) CardBridge.ping()
                            }
                        )
                        OverlayDropdownPreference(
                            title = "Style",
                            items = LyricStyle.entries.map { it.label },
                            selectedIndex = LyricStyle.entries.indexOf(style),
                            onSelectedIndexChange = { Settings.lyricStyle.value = LyricStyle.entries[it].name }
                        )
                    }
                }

                item {
                    SmallTitle(text = "PREVIEW")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .padding(12.dp)
                                .aspectRatio(aspect)
                                .heightIn(max = 320.dp)
                                .clip(RoundedCornerShape(16.dp))
                        ) {
                            PreviewLyricsStage(style, Modifier.fillMaxSize(), scale = 0.8f)
                        }
                        val t = track
                        BasicComponent(
                            title = if (t == null) "Nothing playing" else "${t.title} — ${t.artist}",
                            summary = when {
                                t == null -> "The preview shows demo lyrics"
                                ls.loading -> "Looking for lyrics…"
                                ls.lyrics != null -> "${ls.lyrics!!.format.label} from ${ls.source}" +
                                    (if (ls.lyrics!!.wordSynced) " · word timing" else "") +
                                    (if (ls.lyrics!!.hasTranslation) " · translation" else "")
                                else -> "No lyrics found"
                            }
                        )
                        ArrowPreference(
                            title = "Search again",
                            summary = "Look the current song up again",
                            onClick = { LyricsController.reload() }
                        )
                        if (inCard) {
                            ArrowPreference(
                                title = "Refresh rear music card",
                                summary = "Resend the lyrics to the rear screen",
                                onClick = { CardBridge.ping() }
                            )
                        } else {
                            ArrowPreference(
                                title = "Show on rear now",
                                summary = "Open KuroMix's own rear lyrics screen",
                                onClick = { RearController.forceLyrics.value = true }
                            )
                        }
                    }
                }

                item {
                    SmallTitle(text = "MUSIC APPS")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        if (lyricsApps.isEmpty()) {
                            BasicComponent(
                                title = "All apps",
                                summary = "Lyrics for whatever is playing. Add apps to limit lyrics to those players."
                            )
                        }
                        lyricsApps.sortedBy { appLabel(context, it).lowercase() }.forEach { pkg ->
                            AppRow(
                                pkg = pkg,
                                label = appLabel(context, pkg),
                                endAction = {
                                    IconButton(onClick = { Settings.lyricsApps.value = lyricsApps - pkg }) {
                                        Icon(imageVector = MiuixIcons.Close, contentDescription = "Remove")
                                    }
                                }
                            )
                        }
                        ArrowPreference(
                            title = "Add music app",
                            onClick = { pickingApp = true }
                        )
                    }
                }

                item {
                    SmallTitle(text = "SOURCES")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        SwitchPreference(
                            title = "Search online",
                            summary = "Sends song title, artist and length to the providers ticked below",
                            checked = online,
                            onCheckedChange = { Settings.onlineLyrics.value = it }
                        )
                        if (online) {
                            SwitchPreference(
                                title = "Best sync first",
                                summary = if (bestSyncFirst) "Word (syllable) sync, then line sync, then plain lyrics; the order below breaks ties"
                                else "The first provider below with synced lyrics wins; plain lyrics last",
                                checked = bestSyncFirst,
                                onCheckedChange = { Settings.bestSyncFirst.value = it }
                            )
                            val ordered = LyricProvider.ordered(providerOrder)
                            fun move(i: Int, by: Int) {
                                val l = ordered.toMutableList()
                                val j = i + by
                                if (j !in l.indices) return
                                l[i] = l[j].also { l[j] = l[i] }
                                Settings.lyricProviderOrder.value = l.joinToString(",") { it.name }
                            }
                            ordered.forEachIndexed { i, p ->
                                CheckboxPreference(
                                    title = "${i + 1}. ${p.label}",
                                    summary = "${p.summary} · ${p.host}",
                                    checked = p.name in providers,
                                    onCheckedChange = { on ->
                                        Settings.lyricProviders.value = if (on) providers + p.name else providers - p.name
                                    },
                                    endActions = {
                                        IconButton(onClick = { move(i, -1) }, enabled = i > 0) {
                                            Icon(
                                                imageVector = androidx.compose.material.icons.Icons.Filled.KeyboardArrowUp,
                                                contentDescription = "Move up",
                                                tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    .copy(alpha = if (i > 0) 1f else 0.3f),
                                            )
                                        }
                                        IconButton(onClick = { move(i, 1) }, enabled = i < ordered.lastIndex) {
                                            Icon(
                                                imageVector = androidx.compose.material.icons.Icons.Filled.KeyboardArrowDown,
                                                contentDescription = "Move down",
                                                tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary
                                                    .copy(alpha = if (i < ordered.lastIndex) 1f else 0.3f),
                                            )
                                        }
                                    }
                                )
                            }
                        }
                        SwitchPreference(
                            title = "Status-bar lyrics",
                            summary = "Use the live line some players send as a ticker",
                            checked = ticker,
                            onCheckedChange = { Settings.tickerLyrics.value = it }
                        )
                        ArrowPreference(
                            title = "Lyrics folder",
                            summary = if (folder.isEmpty()) {
                                "None. Name files \"Artist - Title.lrc\" (or .ttml .yrc .qrc .yml .txt)"
                            } else {
                                Uri.parse(folder).lastPathSegment ?: folder
                            },
                            onClick = { pickFolder.launch(null) }
                        )
                        ArrowPreference(
                            title = "Clear lyrics cache",
                            onClick = {
                                LyricsRepository.clearCache(context)
                                LyricsController.reload()
                            }
                        )
                    }
                }

                item {
                    SmallTitle(text = "DISPLAY")
                    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
                        SwitchPreference(
                            title = "Show translations",
                            summary = "From the lyric source (Apple Music, NetEase, LRC pairs)",
                            checked = translation,
                            onCheckedChange = { Settings.showTranslation.value = it }
                        )
                        if (translation) {
                            SwitchPreference(
                                title = "Translate when there is none",
                                summary = "Google Translate. Sends the lyrics to translate.googleapis.com",
                                checked = autoTranslate,
                                onCheckedChange = { Settings.autoTranslate.value = it }
                            )
                            if (autoTranslate) {
                                OverlayDropdownPreference(
                                    title = "Translate to",
                                    summary = TRANSLATE_LANGUAGES.firstOrNull { it.first == translateTo }?.second ?: translateTo,
                                    items = TRANSLATE_LANGUAGES.map { it.second },
                                    selectedIndex = TRANSLATE_LANGUAGES.indexOfFirst { it.first == translateTo }.coerceAtLeast(0),
                                    onSelectedIndexChange = { Settings.translateTo.value = TRANSLATE_LANGUAGES[it].first }
                                )
                            }
                        }
                        SwitchPreference(
                            title = "Romanization",
                            summary = "Latin letters under Korean, Japanese, Chinese, Cyrillic… lines (Google Translate)",
                            checked = romanization,
                            onCheckedChange = { Settings.showRomanization.value = it }
                        )
                        SwitchPreference(
                            title = "Play-from-start button",
                            summary = "In the rear card's controls: restart the current song (back still goes to the previous one)",
                            checked = restartBtn,
                            onCheckedChange = { Settings.restartButton.value = it }
                        )
                        SwitchPreference(
                            title = "Favourite button",
                            summary = "In the rear card's controls, using the player's own favourite action. " +
                                "Some players (BitChord) only accept it from the lock screen, so there it does nothing",
                            checked = favoriteBtn,
                            onCheckedChange = { Settings.favoriteButton.value = it }
                        )
                        SwitchPreference(
                            title = "Hold to show controls",
                            summary = "On the rear music card, hold for a second instead of tapping, so a stray touch does nothing",
                            checked = holdControls,
                            onCheckedChange = { Settings.holdForControls.value = it }
                        )
                        SliderPreference(
                            title = "Timing offset",
                            summary = "${if (offset > 0) "+" else ""}$offset ms",
                            value = offset.toFloat(),
                            onValueChange = { Settings.lyricOffsetMs.value = ((it / 50).roundToInt() * 50) },
                            valueRange = -2000f..2000f,
                            steps = 79
                        )
                        SliderPreference(
                            title = "Hide after pause",
                            summary = if (hideAfter == 0) "Right away" else "$hideAfter s",
                            value = hideAfter.toFloat(),
                            onValueChange = { Settings.hideAfterPauseSec.value = it.roundToInt() },
                            valueRange = 0f..60f,
                            steps = 59
                        )
                        SwitchPreference(
                            title = "Black background when dim",
                            summary = "Rear music card fades to black while the rear screen is dim or in AOD, and fades back when it wakes",
                            checked = blackWhenDim,
                            onCheckedChange = { Settings.blackWhenDim.value = it }
                        )
                        SwitchPreference(
                            title = "Keep the rear screen on",
                            summary = "While KuroMix's own rear lyrics screen is showing",
                            checked = keepAwake,
                            onCheckedChange = { Settings.keepRearAwake.value = it }
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }

            // Overlays must be inside the Scaffold, which hosts MiuiX popups
            if (pickingApp) {
                AppPickerSheet(
                    exclude = lyricsApps,
                    onDismiss = { pickingApp = false },
                    onPick = { Settings.lyricsApps.value = lyricsApps + it }
                )
            }

            VerticalScrollBar(
                adapter = rememberScrollBarAdapter(lazyListState),
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
            )
        }
    }

}

private val TRANSLATE_LANGUAGES = listOf(
    "en" to "English", "id" to "Indonesian", "ms" to "Malay", "zh-CN" to "Chinese (Simplified)",
    "zh-TW" to "Chinese (Traditional)", "ja" to "Japanese", "ko" to "Korean", "th" to "Thai",
    "vi" to "Vietnamese", "tl" to "Filipino", "es" to "Spanish", "pt" to "Portuguese", "fr" to "French",
    "de" to "German", "it" to "Italian", "ru" to "Russian", "ar" to "Arabic", "hi" to "Hindi", "tr" to "Turkish",
)
