package com.kuromify.kuromix.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kuromify.kuromix.code.CodeState
import com.kuromify.kuromix.core.Permissions
import com.kuromify.kuromix.core.Root
import com.kuromify.kuromix.media.NowPlaying
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.preference.ArrowPreference

/** Bumps every time the screen resumes, so permission states are re-read after visiting Settings. */
@Composable
fun rememberResumeTick(): Int {
    val owner = LocalLifecycleOwner.current
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) tick++ }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    return tick
}

/** Notification access (song info) and the accessibility service (code finding). */
@Composable
fun SetupCard(needsNotifications: Boolean, needsAccessibility: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val tick = rememberResumeTick()
    val root by Root.granted.collectAsState()
    val listener by NowPlaying.listenerConnected.collectAsState()
    val a11yConnected by CodeState.serviceConnected.collectAsState()
    val notif = remember(tick, listener) { Permissions.hasNotificationAccess(context) }
    val a11y = remember(tick, a11yConnected) { Permissions.hasAccessibility(context) }
    var msg by remember { mutableStateOf<String?>(null) }

    val missing = (needsNotifications && !notif) || (needsAccessibility && !a11y)
    if (!missing && msg == null) return

    SmallTitle(text = "SETUP")
    Card(modifier = Modifier.padding(horizontal = 12.dp)) {
        if (needsNotifications) {
            ArrowPreference(
                title = "Notification access",
                summary = if (notif) "Granted: reading what's playing" else "Needed for song info and lyric timing",
                onClick = { Permissions.openNotificationAccess(context) }
            )
        }
        if (needsAccessibility) {
            ArrowPreference(
                title = "Accessibility service",
                summary = if (a11y) "Granted: watching for codes in your apps" else "Needed to find QR codes on screen",
                onClick = { Permissions.openAccessibility(context) }
            )
        }
        if (missing && root == true) {
            ArrowPreference(
                title = "Grant with root",
                summary = "Skips Android's restricted-setting prompt",
                onClick = {
                    scope.launch {
                        msg = if (Permissions.grantWithRoot(context)) {
                            "Granted. Give it a second to connect."
                        } else {
                            "Some grants failed. Use the entries above."
                        }
                    }
                }
            )
        }
        msg?.let { BasicComponent(summary = it) }
    }
}
