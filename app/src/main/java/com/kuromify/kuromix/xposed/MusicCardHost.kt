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
import androidx.compose.foundation.clickable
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
    private const val HOLD_MS = 2500L
    private val BAR_HEIGHT = 50.dp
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
        Settings.showTranslation.setLocal(i.getBooleanExtra("translation", true))
        Settings.lyricOffsetMs.setLocal(i.getIntExtra("offset", 0))
        Settings.blackWhenDim.setLocal(i.getBooleanExtra("blackWhenDim", false))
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
        if (enabled.value && NowPlaying.track.value != null) maml.alpha = 0f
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
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = dimAlpha }
                    // swallow taps so they don't reach the hidden stock player underneath
                    .clickable(noRipple, null) {},
            ) {
                LiveLyricsStage(
                    style, Modifier.fillMaxSize(), scale = 0.78f,
                    embedded = true, contentInset = inset, blackout = blackout, bottomInset = BAR_HEIGHT,
                )
                PlayerBar(self.context, playback.playing, inset, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
            }
        }
    }

    /** Back / play-pause / skip in a bar along the bottom, sent as media keys to whatever is playing. */
    @androidx.compose.runtime.Composable
    private fun PlayerBar(
        ctx: Context,
        playing: Boolean,
        inset: androidx.compose.ui.unit.Dp,
        modifier: Modifier,
    ) {
        fun key(code: Int) {
            val am = ctx.getSystemService(android.media.AudioManager::class.java) ?: return
            val t = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_DOWN, code, 0))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(t, t, android.view.KeyEvent.ACTION_UP, code, 0))
        }
        Box(
            modifier
                .fillMaxWidth()
                .height(BAR_HEIGHT)
                .background(
                    androidx.compose.ui.graphics.Brush.verticalGradient(
                        listOf(androidx.compose.ui.graphics.Color.Transparent, androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.4f)),
                    ),
                )
                .padding(start = inset, bottom = 10.dp),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            androidx.compose.foundation.layout.Row(
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(26.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
            ) {
                ControlButton(Icons.Filled.SkipPrevious, "Previous", 30.dp) {
                    key(android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }
                ControlButton(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, "Play/pause", 36.dp) {
                    key(if (playing) android.view.KeyEvent.KEYCODE_MEDIA_PAUSE else android.view.KeyEvent.KEYCODE_MEDIA_PLAY)
                }
                ControlButton(Icons.Filled.SkipNext, "Next", 30.dp) {
                    key(android.view.KeyEvent.KEYCODE_MEDIA_NEXT)
                }
            }
        }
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
