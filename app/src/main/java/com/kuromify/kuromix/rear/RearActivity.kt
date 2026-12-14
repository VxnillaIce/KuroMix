package com.kuromify.kuromix.rear

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import android.view.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kuromify.kuromix.code.CodeState
import com.kuromify.kuromix.core.LyricStyle
import com.kuromify.kuromix.core.RearController
import com.kuromify.kuromix.core.RearMode
import com.kuromify.kuromix.core.Settings
import com.kuromify.kuromix.ui.lyrics.LiveLyricsStage

/** Lives on the rear display and shows whatever [RearController] says: lyrics or a code. */
class RearActivity : ComponentActivity() {
    companion object {
        /** Width of the camera area on the Xiaomi 17 Pro rear screen (subscreencenter's camera_place_holder). */
        const val CAMERA_FRACTION = 296f / 904f
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        setContent { RearScreen() }
        // Close as soon as there is nothing to show, even while hidden behind the rear launcher
        // (Compose effects don't run then, so this can't live in RearScreen).
        lifecycleScope.launch {
            RearController.mode.collect { if (it == RearMode.NONE) finish() }
        }
    }

    override fun onStart() {
        super.onStart()
        RearController.activityVisible = true
    }

    override fun onStop() {
        RearController.activityVisible = false
        super.onStop()
    }

    private fun applyWindow(mode: RearMode, keepAwake: Boolean, maxBright: Boolean) {
        if (keepAwake || mode == RearMode.CODE) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply {
            screenBrightness = if (mode == RearMode.CODE && maxBright) 1f
            else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun RearScreen() {
        val mode by RearController.mode.collectAsState()
        val code by CodeState.current.collectAsState()
        val keepAwake by Settings.keepRearAwake.flow.collectAsState()
        val maxBright by Settings.codeMaxBrightness.flow.collectAsState()
        val styleName by Settings.lyricStyle.flow.collectAsState()
        val style = runCatching { LyricStyle.valueOf(styleName) }.getOrDefault(LyricStyle.KARAOKE)

        LaunchedEffect(mode, keepAwake, maxBright) {
            if (mode != RearMode.NONE) applyWindow(mode, keepAwake, maxBright)
        }

        val noRipple = remember { MutableInteractionSource() }
        // The rear camera sits on the left of the rear screen; subscreencenter keeps 296 of 904 px
        // clear there. Do the same (mirrored if the screen is turned 180°).
        val rotation = display?.rotation ?: Surface.ROTATION_0
        BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
            val inset = maxWidth * CAMERA_FRACTION
            val flipped = rotation == Surface.ROTATION_180
            val pad = if (flipped) Modifier.padding(end = inset) else Modifier.padding(start = inset)
            when (mode) {
                // a code uses the whole screen: white behind the camera too, the code beside it
                RearMode.CODE -> code?.let { c ->
                    RearCodeView(
                        c, inset, flipped,
                        // A tap does nothing (the scanner or a finger may touch it while scanning);
                        // a long press closes it. It also closes by itself once it leaves the main screen.
                        Modifier.fillMaxSize().combinedClickable(
                            interactionSource = noRipple, indication = null,
                            onLongClick = { CodeState.dismissCurrent() },
                            onClick = {},
                        ),
                    )
                }
                RearMode.LYRICS -> LiveLyricsStage(style, Modifier.fillMaxSize().then(pad))
                RearMode.NONE -> Unit
            }
        }
    }
}
