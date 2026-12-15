package com.kuromify.kuromix.xposed

import android.annotation.SuppressLint
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.res.AssetManager
import android.content.res.Resources
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Display
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Translate
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kuromify.kuromix.bridge.CardBridge
import com.kuromify.kuromix.core.LyricStyle
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.lyrics.LyricsController
import com.kuromify.kuromix.lyrics.LyricsJson
import com.kuromify.kuromix.lyrics.LyricsState
import com.kuromify.kuromix.media.NowPlaying
import com.kuromify.kuromix.media.Playback
import com.kuromify.kuromix.media.TickerLine
import com.kuromify.kuromix.media.Track
import com.kuromify.kuromix.ui.lyrics.LiveLyricsStage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Collections
import java.util.WeakHashMap

/**
 * Runs inside com.xiaomi.subscreencenter. Puts KuroMix's lyrics in place of the rear screen's own
 * music card, so paging, AOD, the clock and the home gesture all stay native.
 *
 * The music card is a MAML widget (assets/smart_assistant/music). Its view is a
 * com.miui.maml.component.MamlView whose root contains a MusicControlScreenElement. When KuroMix has
 * lyrics for the current song, a Compose view is laid over the card (right of the camera area) and
 * the MAML view is hidden. Tap the lyrics to show the stock player (with its buttons) for a few seconds.
 */
@SuppressLint("StaticFieldLeak")
object MusicCardHost {
    private const val MAML_VIEW = "com.miui.maml.component.MamlView"
    private const val MUSIC_ELEMENT = "com.miui.maml.elements.MusicControlScreenElement"
    /** How long the card stays KuroMix's while a skip leaves no song. */
    private const val PENDING_MS = 3_000L
    private const val HOLD_MS = 2500L
    private const val HOLD_TO_SHOW_MS = 1000L

    /** True while KuroMix owns the card: the stock player is kept at alpha 0 on every frame. */
    @Volatile
    private var hideStock = false
    private const val OVERLAY_TAG = "romi_lyrics_overlay"

    private val musicRoots: MutableSet<Any> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))
    private val main = Handler(Looper.getMainLooper())
    private var app: Application? = null

    /** Whether KuroMix wants lyrics in the card at all. */
    private val enabled = MutableStateFlow(false)
    /** SystemClock time until which the stock player is shown instead of lyrics. */

    fun install(cl: ClassLoader) {
        // 1. Remember which MAML roots are music widgets.
        XposedHelpers.findClassIfExists(MUSIC_ELEMENT, cl)?.let { c ->
            XposedBridge.hookAllConstructors(c, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    param.args.firstOrNull { it != null && it.javaClass.name.endsWith("ScreenElementRoot") }
                        ?.let { musicRoots += it }
                        ?: runCatching { XposedHelpers.callMethod(param.thisObject, "getRoot") }.getOrNull()?.let { musicRoots += it }
                }
            })
        } ?: XposedBridge.log("KuroMix: $MUSIC_ELEMENT not found, music card lyrics off")

        // 2. Watch every MAML view; when a music one is attached, lay the lyrics over it.
        XposedHelpers.findClassIfExists(MAML_VIEW, cl)?.let { c ->
            XposedBridge.hookAllConstructors(c, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    (param.thisObject as View).addOnAttachStateChangeListener(attachListener)
                }
            })
        }

        // 3. Application context for the broadcast receiver.
        XposedHelpers.findAndHookMethod(
            "android.app.Instrumentation", cl, "callApplicationOnCreate", Application::class.java,
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (app == null) onApp(param.args[0] as Application)
                }
            },
        )
    }

    private fun onApp(a: Application) {
        app = a
        val filter = IntentFilter().apply {
            addAction(CardBridge.ACTION_STATE)
            addAction(CardBridge.ACTION_PLAYBACK)
            addAction(CardBridge.ACTION_PING)
        }
        a.registerReceiver(receiver, filter, CardBridge.PERMISSION, main, Context.RECEIVER_EXPORTED)
        hello()
    }

    /** Asks KuroMix (which holds the media session) for "previous" or a settings toggle. */
    private fun command(ctx: Context, cmd: String, value: Boolean? = null) {
        val i = Intent(CardBridge.ACTION_COMMAND).setPackage(CardBridge.SELF).putExtra("cmd", cmd)
        if (value != null) i.putExtra("value", value)
        val target = app ?: ctx
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 34) {
                val opts = android.app.BroadcastOptions.makeBasic().apply { setShareIdentityEnabled(true) }
                target.sendBroadcast(i, null, opts.toBundle())
            } else {
                target.sendBroadcast(i)
            }
        }.onFailure { android.util.Log.w("KuroMixCard", "command $cmd failed", it) }
    }

    private fun hello() {
        app?.sendBroadcast(Intent(CardBridge.ACTION_HELLO).setPackage(CardBridge.SELF))
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                CardBridge.ACTION_PING -> hello()
                CardBridge.ACTION_PLAYBACK -> NowPlaying.playback.value = Playback(
                    playing = i.getBooleanExtra("playing", false),
                    positionMs = i.getLongExtra("pos", 0),
                    updatedAt = i.getLongExtra("at", SystemClock.elapsedRealtime()),
                    speed = i.getFloatExtra("speed", 1f),
                )
                CardBridge.ACTION_STATE -> applyState(i)
            }
        }
    }

    private fun applyState(i: Intent) {
        enabled.value = i.getBooleanExtra("enabled", false)
        Settings.lyricStyle.setLocal(i.getStringExtra("style") ?: LyricStyle.KARAOKE.name)
        Settings.showTranslation.setLocal(incoming(pendingTrans, i.getBooleanExtra("translation", true)))
        Settings.lyricOffsetMs.setLocal(i.getIntExtra("offset", 0))
        Settings.blackWhenDim.setLocal(i.getBooleanExtra("blackWhenDim", false))
        Settings.showRomanization.setLocal(incoming(pendingRoman, i.getBooleanExtra("romanization", false)))
        Settings.holdForControls.setLocal(i.getBooleanExtra("holdForControls", false))
        val pkg = i.getStringExtra("pkg")
        val track = if (pkg == null) null else Track(
            pkg, i.getStringExtra("title").orEmpty(), i.getStringExtra("artist").orEmpty(),
            i.getStringExtra("album").orEmpty(), i.getLongExtra("duration", 0),
            androidx.core.content.IntentCompat.getParcelableExtra(i, "art", android.graphics.Bitmap::class.java),
        )
        NowPlaying.track.value = track
        val ticker = i.getStringExtra("ticker")
        NowPlaying.ticker.value = ticker?.let { TickerLine(it, pkg.orEmpty(), SystemClock.elapsedRealtime()) }
        Settings.tickerLyrics.setLocal(ticker != null)
        val cur = LyricsController.state.value
        val json = i.getStringExtra("lyrics")
        val lyricsTrack = i.getStringExtra("lyricsTrack")
        // decode only when the song or text changed
        val lyrics = if (lyricsTrack == cur.trackId && json != null && cur.lyrics != null && json.length == lastJsonLength) cur.lyrics
        else LyricsJson.decode(json)
        lastJsonLength = json?.length ?: -1
        LyricsController.publishRemote(LyricsState(lyricsTrack, lyrics, i.getStringExtra("source"), i.getBooleanExtra("loading", false)))
    }

    private var lastJsonLength = -1

    // A toggle tapped on the card shows at once. State broadcasts that KuroMix sent before it
    // saw the tap still carry the old value, so ignore those for a moment.
    private class Pending(val value: Boolean, val until: Long)
    private var pendingRoman: Pending? = null
    private var pendingTrans: Pending? = null

    private fun setToggle(ctx: Context, roman: Boolean, value: Boolean) {
        val p = Pending(value, SystemClock.elapsedRealtime() + PENDING_MS)
        if (roman) { pendingRoman = p; Settings.showRomanization.setLocal(value); command(ctx, "set_romanization", value) }
        else { pendingTrans = p; Settings.showTranslation.setLocal(value); command(ctx, "set_translation", value) }
    }

    /** The value from KuroMix, unless a tap on the card is newer than it. */
    private fun incoming(pending: Pending?, value: Boolean): Boolean =
        if (pending != null && SystemClock.elapsedRealtime() < pending.until && value != pending.value) pending.value else value
    private var cameraInsetPx = 0

    // ------------------------------------------------------------------ overlay

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {
            tryAttach(v, 0)
        }

        override fun onViewDetachedFromWindow(v: View) {
            val parent = v.parent as? ViewGroup ?: return
            parent.findViewWithTag<View>(OVERLAY_TAG)?.let { parent.removeView(it) }
            v.alpha = 1f
        }
    }

    /** MAML can load its root after attach, so retry a few times. */
    private fun tryAttach(v: View, attempt: Int) {
        main.postDelayed({
            if (!v.isAttachedToWindow) return@postDelayed
            if (isMusicView(v)) attachOverlay(v)
            else if (attempt < 6) tryAttach(v, attempt + 1)
        }, if (attempt == 0) 50L else 400L)
    }

    private fun isMusicView(v: View): Boolean {
        val root = runCatching { XposedHelpers.getObjectField(v, "mRoot") }.getOrNull() ?: return false
        if (root in musicRoots) return true
        val el = runCatching { XposedHelpers.callMethod(root, "findElement", "music_control") }.getOrNull()
        return el != null && el.javaClass.name == MUSIC_ELEMENT
    }

    private fun attachOverlay(maml: View) {
        // Never take the rear screen down with us.
        try {
            attachOverlayUnsafe(maml)
        } catch (t: Throwable) {
            XposedBridge.log("KuroMix: could not attach lyrics overlay: $t")
            (maml.parent as? ViewGroup)?.let { p -> p.findViewWithTag<View>(OVERLAY_TAG)?.let { p.removeView(it) } }
            maml.alpha = 1f
        }
    }

    private fun attachOverlayUnsafe(maml: View) {
        val parent = maml.parent as? ViewGroup ?: return
        if (parent.findViewWithTag<View>(OVERLAY_TAG) != null) return
        val ctx = romiContext(maml.context) ?: return

        // Keep clear of the camera on the left, like subscreencenter's own pages do.
        val placeholderId = maml.resources.getIdentifier("camera_place_holder", "id", maml.context.packageName)
        val cameraW = maml.rootView.findViewById<View>(placeholderId)?.width?.takeIf { it > 0 }
            ?: (maml.resources.displayMetrics.widthPixels * 296f / 904f).toInt()

        val owner = OverlayOwner()
        // Our own recomposer: Compose would otherwise look for a lifecycle owner on the host's
        // root view, which only has the host's (different) androidx tags.
        lateinit var compose: ComposeView
        val failure = CoroutineExceptionHandler { _, t ->
            XposedBridge.log("KuroMix: lyrics overlay failed: $t")
            main.post {
                (compose.parent as? ViewGroup)?.removeView(compose)
                maml.alpha = 1f
            }
        }
        val uiContext = AndroidUiDispatcher.CurrentThread + failure
        val recomposer = Recomposer(uiContext)
        val scope = CoroutineScope(uiContext + SupervisorJob())
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        compose = ComposeView(ctx).apply {
            tag = OVERLAY_TAG
            setViewTreeLifecycleOwner(owner)
            setViewTreeSavedStateRegistryOwner(owner)
            setViewTreeViewModelStoreOwner(owner)
            setParentCompositionContext(recomposer)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
            addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) {
                    recomposer.cancel()
                    scope.cancel()
                }
            })
            setContent { CardOverlay(this, maml) }
        }
        cameraInsetPx = cameraW
        // The overlay covers the whole card (its background replaces the card's); only the
        // lyrics themselves keep clear of the camera.
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        // the card view can be rebuilt on a song change: hide the stock player at once, not after a frame
        hideStock = enabled.value && NowPlaying.track.value != null
        if (hideStock) maml.alpha = 0f
        // The card resets its own alpha (e.g. when the rear screen dims it switches to its AOD
        // layout), so re-hide it before every frame instead of only once.
        val enforce = android.view.ViewTreeObserver.OnPreDrawListener {
            if (hideStock && maml.alpha != 0f && compose.isAttachedToWindow) {
                maml.animate().cancel()
                maml.alpha = 0f
            }
            true
        }
        maml.viewTreeObserver.addOnPreDrawListener(enforce)
        compose.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                runCatching { maml.viewTreeObserver.removeOnPreDrawListener(enforce) }
            }
        })
        parent.addView(compose, parent.indexOfChild(maml) + 1, lp)
        XposedBridge.log("KuroMix: lyrics overlay attached to rear music card (camera inset ${cameraW}px)")
    }

    @androidx.compose.runtime.Composable
    private fun CardOverlay(self: ComposeView, maml: View) {
        val on by enabled.collectAsState()
        val track by NowPlaying.track.collectAsState()
        val playback by NowPlaying.playback.collectAsState()
        val styleName by Settings.lyricStyle.flow.collectAsState()
        val style = runCatching { LyricStyle.valueOf(styleName) }.getOrDefault(LyricStyle.KARAOKE)
        // Hold on through a skip: the session can drop the track for a moment between songs.
        var held by remember { androidx.compose.runtime.mutableStateOf(false) }
        LaunchedEffect(track == null) {
            if (track != null) held = true else { delay(HOLD_MS); held = false }
        }
        val showing = on && (track != null || held)

        // KuroMix replaces the stock card for every song: lyrics when there are some, otherwise
        // album art, title and artist. Player buttons stay in the bottom bar.
        LaunchedEffect(showing) {
            hideStock = showing
            maml.animate().cancel()
            if (showing) maml.alpha = 0f
            else maml.animate().alpha(1f).setDuration(250).start()
        }
        // Dim / AOD: dimmer, and optionally a black background; both fade in and back out.
        val dozing = remember { androidx.compose.runtime.mutableStateOf(false) }
        LaunchedEffect(Unit) {
            while (true) {
                val st = self.display?.state
                dozing.value = st == Display.STATE_DOZE || st == Display.STATE_DOZE_SUSPEND
                delay(500)
            }
        }
        val blackWhenDim by Settings.blackWhenDim.flow.collectAsState()
        val fade = androidx.compose.animation.core.tween<Float>(700)
        val dimAlpha by androidx.compose.animation.core.animateFloatAsState(if (dozing.value) 0.7f else 1f, fade, label = "dim")
        val blackout by androidx.compose.animation.core.animateFloatAsState(
            if (dozing.value && blackWhenDim) 1f else 0f, fade, label = "blackout",
        )
        val density = androidx.compose.ui.platform.LocalDensity.current
        val inset = with(density) { cameraInsetPx.toDp() }
        if (showing) {
            val noRipple = remember { MutableInteractionSource() }
            // Tap once: song info + buttons + volume fade in. Tap again: they fade out.
            var panel by remember { androidx.compose.runtime.mutableStateOf(false) }
            val holdMode by Settings.holdForControls.flow.collectAsState()
            // hold mode: a bar fades in and fills while the finger is down
            val holdScope = androidx.compose.runtime.rememberCoroutineScope()
            val holdProgress = remember { androidx.compose.animation.core.Animatable(0f) }
            var holding by remember { androidx.compose.runtime.mutableStateOf(false) }
            Box(
                Modifier
                    .fillMaxSize()
                    // also keeps touches from reaching the hidden stock player underneath
                    .pointerInput(holdMode) {
                        awaitEachGesture {
                            awaitFirstDown()
                            if (!holdMode || panel) {
                                // tap shows (tap mode) or hides (either mode)
                                if (waitForUpOrCancellation() != null) panel = !panel
                            } else {
                                // hold mode: only a press held for HOLD_TO_SHOW_MS opens the panel
                                holding = true
                                val fill = holdScope.launch {
                                    holdProgress.snapTo(0f)
                                    holdProgress.animateTo(
                                        1f,
                                        androidx.compose.animation.core.tween(
                                            HOLD_TO_SHOW_MS.toInt(), easing = androidx.compose.animation.core.LinearEasing,
                                        ),
                                    )
                                }
                                val released = withTimeoutOrNull(HOLD_TO_SHOW_MS) { waitForUpOrCancellation() ?: Unit }
                                fill.cancel()
                                holding = false
                                if (released == null) {
                                    self.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                                    panel = true
                                    waitForUpOrCancellation()
                                }
                            }
                        }
                    },
            ) {
                val lyricsAlpha by androidx.compose.animation.core.animateFloatAsState(
                    if (panel && !dozing.value) 0.15f else 1f, androidx.compose.animation.core.tween(250), label = "lyricsFade",
                )
                LiveLyricsStage(
                    style, Modifier.fillMaxSize().graphicsLayer { alpha = lyricsAlpha }, scale = 0.78f,
                    embedded = true, contentInset = inset, blackout = blackout,
                )
                // dim with a dark layer, never by making the overlay see-through
                if (dimAlpha < 1f) Box(
                    Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 1f - dimAlpha)),
                )
                androidx.compose.animation.AnimatedVisibility(
                    visible = panel && !dozing.value,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(250)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(250)),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    PlayerPanel(self.context, track, playback.playing, inset)
                }
                androidx.compose.animation.AnimatedVisibility(
                    visible = holding,
                    enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(150)),
                    exit = androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(300)),
                    modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(start = inset, bottom = 26.dp),
                ) {
                    HoldBar(holdProgress.value)
                }
            }
        }
    }

    /** Song info, back / play-pause / skip (media keys to whatever is playing) and a volume slider. */
    @androidx.compose.runtime.Composable
    private fun PlayerPanel(
        ctx: Context,
        track: com.kuromify.kuromix.media.Track?,
        playing: Boolean,
        inset: androidx.compose.ui.unit.Dp,
    ) {
        val white = androidx.compose.ui.graphics.Color.White
        val am = remember { ctx.getSystemService(android.media.AudioManager::class.java) }
        fun key(code: Int) {
            val t = SystemClock.uptimeMillis()
            am?.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0))
            am?.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0))
        }
        val maxVol = remember { am?.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1 }
        var volume by remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
        // follow the volume keys too
        LaunchedEffect(Unit) {
            while (true) {
                volume = (am?.getStreamVolume(android.media.AudioManager.STREAM_MUSIC) ?: 0).toFloat() / maxVol
                delay(500)
            }
        }
        androidx.compose.foundation.layout.Column(
            Modifier
                .fillMaxSize()
                .background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f))
                .padding(start = inset + 18.dp, end = 18.dp, top = 16.dp, bottom = 20.dp),
            verticalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
        ) {
            // icon, title, artist
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                track?.art?.let { bmp ->
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    androidx.compose.foundation.Image(
                        img, null, contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                        modifier = Modifier.size(46.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.size(12.dp))
                }
                // the clock sits in the top-right corner
                androidx.compose.foundation.layout.Column(Modifier.weight(1f).padding(end = 64.dp)) {
                    androidx.compose.material3.Text(
                        track?.title.orEmpty(), color = white, fontSize = 17.sp,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, maxLines = 1,
                        modifier = Modifier.basicMarquee(),
                    )
                    if (!track?.artist.isNullOrBlank()) androidx.compose.material3.Text(
                        track?.artist.orEmpty(), color = white.copy(alpha = 0.7f), fontSize = 13.sp, maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    )
                }
            }
            // romanization, back / play-pause / skip, translation
            val romanOn by Settings.showRomanization.flow.collectAsState()
            val transOn by Settings.showTranslation.flow.collectAsState()
            androidx.compose.foundation.layout.Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceEvenly,
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                ToggleButton(romanOn, "Romanization", 26.dp, onClick = { setToggle(ctx, roman = true, value = !romanOn) }) { tint ->
                    androidx.compose.material3.Text("Aa", color = tint, fontSize = 11.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                }
                ControlButton(Icons.Filled.SkipPrevious, "Previous song", 30.dp) { command(ctx, "previous") }
                ControlButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", 38.dp) {
                    key(if (playing) android.view.KeyEvent.KEYCODE_MEDIA_PAUSE else android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
                }
                ControlButton(Icons.Filled.SkipNext, "Next", 30.dp) { key(android.view.KeyEvent.KEYCODE_MEDIA_NEXT) }
                ToggleButton(transOn, "Translation", 26.dp, onClick = { setToggle(ctx, roman = false, value = !transOn) }) { tint ->
                    androidx.compose.foundation.Image(
                        Icons.Filled.Translate, null,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(tint),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
            // volume
            androidx.compose.foundation.layout.Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    if (volume <= 0f) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                    "Volume", colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(white.copy(alpha = 0.8f)),
                    modifier = Modifier.size(18.dp),
                )
                androidx.compose.foundation.layout.Spacer(Modifier.size(10.dp))
                VolumeBar(volume, Modifier.weight(1f)) {
                    volume = it
                    am?.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, kotlin.math.round(it * maxVol).toInt(), 0)
                }
            }
        }
    }

    /** Fills up while the card is held (hold-to-show mode). */
    @androidx.compose.runtime.Composable
    private fun HoldBar(progress: Float) {
        val white = androidx.compose.ui.graphics.Color.White
        Box(
            Modifier
                .size(width = 140.dp, height = 6.dp)
                .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                .background(white.copy(alpha = 0.25f)),
        ) {
            Box(
                Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(6.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .background(white),
            )
        }
    }

    /** Thin volume bar: tap or drag anywhere on it. */
    @androidx.compose.runtime.Composable
    private fun VolumeBar(value: Float, modifier: Modifier, onChange: (Float) -> Unit) {
        val white = androidx.compose.ui.graphics.Color.White
        Box(
            modifier
                .height(28.dp)
                .pointerInput(Unit) {
                    detectTapGestures { onChange((it.x / size.width).coerceIn(0f, 1f)) }
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        onChange((change.position.x / size.width).coerceIn(0f, 1f))
                    }
                },
            contentAlignment = androidx.compose.ui.Alignment.CenterStart,
        ) {
            Box(
                Modifier.fillMaxWidth().height(6.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .background(white.copy(alpha = 0.25f)),
            )
            Box(
                Modifier.fillMaxWidth(value.coerceIn(0f, 1f)).height(6.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(3.dp))
                    .background(white),
            )
        }
    }

    /** Small on/off button: filled white when on. */
    @androidx.compose.runtime.Composable
    private fun ToggleButton(
        on: Boolean,
        label: String,
        size: androidx.compose.ui.unit.Dp,
        onClick: () -> Unit,
        content: @androidx.compose.runtime.Composable (androidx.compose.ui.graphics.Color) -> Unit,
    ) {
        val white = androidx.compose.ui.graphics.Color.White
        val bg by androidx.compose.animation.animateColorAsState(if (on) white else white.copy(alpha = 0.18f), label = "toggleBg")
        val fg by androidx.compose.animation.animateColorAsState(
            if (on) androidx.compose.ui.graphics.Color.Black else white, label = "toggleFg",
        )
        Box(
            Modifier
                .size(size)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(bg)
                .clickable(onClickLabel = label, onClick = onClick),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) { content(fg) }
    }

    @androidx.compose.runtime.Composable
    private fun ControlButton(
        icon: androidx.compose.ui.graphics.vector.ImageVector,
        label: String,
        size: androidx.compose.ui.unit.Dp,
        onClick: () -> Unit,
    ) {
        Box(
            Modifier
                .size(size)
                .clip(androidx.compose.foundation.shape.CircleShape)
                .background(androidx.compose.ui.graphics.Color.White.copy(alpha = 0.18f))
                .clickable(onClick = onClick),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            androidx.compose.foundation.Image(
                imageVector = icon,
                contentDescription = label,
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(androidx.compose.ui.graphics.Color.White),
                modifier = Modifier.size(size * 0.55f),
            )
        }
    }

    /**
     * A context that uses the host activity for windows but KuroMix's own APK for resources, so
     * Compose finds the resources it was built with.
     */
    private fun romiContext(host: Context): Context? = try {
        val pkg = host.createPackageContext(CardBridge.SELF, Context.CONTEXT_IGNORE_SECURITY)
        val res = pkg.createConfigurationContext(host.resources.configuration).resources
        object : ContextWrapper(host) {
            override fun getResources(): Resources = res
            override fun getAssets(): AssetManager = res.assets
        }
    } catch (e: Exception) {
        XposedBridge.log("KuroMix: cannot load KuroMix resources: $e")
        null
    }

    private class OverlayOwner : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
        private val registry = LifecycleRegistry(this)
        private val saved = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = saved.savedStateRegistry
        override val viewModelStore = ViewModelStore()

        init {
            saved.performAttach()
            saved.performRestore(null)
            registry.currentState = Lifecycle.State.RESUMED
        }
    }
}
