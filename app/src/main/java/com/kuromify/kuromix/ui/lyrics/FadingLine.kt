package com.kuromify.kuromix.ui.lyrics

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * A secondary lyric line (romanization or translation) that fades and slides open when it is
 * turned on, and fades and closes when turned off, instead of popping in or out.
 * The last text is kept so it can still be drawn while fading out.
 */
@Composable
internal fun FadingLine(show: Boolean, text: String?, content: @Composable (String) -> Unit) {
    var last by remember { mutableStateOf(text) }
    if (!text.isNullOrBlank()) last = text
    AnimatedVisibility(
        visible = show && !text.isNullOrBlank(),
        enter = fadeIn(tween(450)) + expandVertically(tween(400)),
        exit = fadeOut(tween(350)) + shrinkVertically(tween(400)),
    ) {
        last?.let { content(it) }
    }
}
