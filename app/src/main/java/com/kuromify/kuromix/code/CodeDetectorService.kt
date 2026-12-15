package com.kuromify.kuromix.code

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import com.kuromify.kuromix.core.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Watches which app is in front on the main screen. While it is one of your watched apps (Google
 * Wallet, banks...), takes a screenshot every [Settings.scanIntervalMs], looks for a code, and hands
 * it to [CodeState], which mirrors it to the rear screen. Dynamic codes that refresh are followed.
 */
class CodeDetectorService : AccessibilityService() {
    private companion object {
        /** Scans in a row without the code before the rear screen closes it (a refreshing code can blank out once). */
        const val GONE_AFTER = 2
        const val CAPTURE_TIMEOUT_MS = 1500L
        const val MAIN_ACTIVITY = "com.kuromify.kuromix.ui.MainActivity"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var loop: Job? = null
    private var foreground: String? = null

    /** Windows from these never count as "left the app" (shade, keyboard, KuroMix's own pop-ups). */
    private val transparentPackages by lazy {
        setOf(packageName, "com.android.systemui", "android", "com.miui.securitycenter")
    }

    /** The main screen going off hides the code at once (it can't be on screen any more). */
    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: android.content.Intent) = CodeState.onGone()
    }

    override fun onServiceConnected() {
        registerReceiver(screenOff, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF))
        CodeState.serviceConnected.value = true
        CodeState.status.value = "Waiting for a watched app"
        scope.launch {
            // react to the list or the switch changing while an app is open
            Settings.watchedApps.flow.collect { evaluate() }
        }
        scope.launch { Settings.codeMirrorEnabled.flow.collect { evaluate() } }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (event.displayId != Display.DEFAULT_DISPLAY) return
        val pkg = event.packageName?.toString() ?: return
        // KuroMix's own settings screen is a real app switch; its share / link pop-ups are not
        val ownScreen = pkg == packageName && event.className?.toString() == MAIN_ACTIVITY
        if (!ownScreen && (pkg in transparentPackages || isInputMethod(pkg))) return
        if (pkg == foreground) return
        foreground = pkg
        evaluate()
    }

    private fun isInputMethod(pkg: String): Boolean {
        val ime = android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
        return ime?.startsWith("$pkg/") == true
    }

    private fun evaluate() {
        val pkg = foreground
        val watch = Settings.codeMirrorEnabled.value && pkg != null && pkg in Settings.watchedApps.value
        if (watch && loop?.isActive != true) {
            loop = scope.launch { scanLoop(pkg) }
        } else if (!watch && loop != null) {
            loop?.cancel()
            loop = null
            CodeState.onGone()
            CodeState.status.value = "Waiting for a watched app"
        }
    }

    private suspend fun scanLoop(pkg: String) {
        val label = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        CodeState.status.value = "Scanning $label…"
        var misses = 0
        var blockedReported = false
        try {
            while (scope.isActive) {
                val started = SystemClock.elapsedRealtime()
                // On some screens (HyperOS's home screen) the screenshot never answers, and the
                // launcher doesn't report itself either: a timeout counts as "code not visible".
                val shot = withTimeoutOrNull(CAPTURE_TIMEOUT_MS) { capture() }
                if (shot == null) {
                    // no screenshot (screen off, app closing...): the code isn't visible either
                    if (++misses >= GONE_AFTER) CodeState.onGone()
                } else {
                    // no recycle(): the crop may share the screenshot's pixels
                    val r = withContext(Dispatchers.Default) { CodeScanner.scan(shot) }
                    when (r) {
                        is ScanResult.Found -> {
                            misses = 0
                            CodeState.status.value = "Showing ${r.format.name.replace('_', ' ')} from $label"
                            CodeState.onDetected(
                                DetectedCode(r.text, r.format, r.ecLevel, r.crop, r.binary, pkg, label),
                            )
                        }
                        ScanResult.NotFound -> {
                            // a refreshing code can blank out for a moment; wait a few scans
                            if (++misses >= GONE_AFTER && CodeState.current.value != null) CodeState.onGone()
                            CodeState.status.value = "Scanning $label…"
                        }
                        ScanResult.Blocked -> {
                            if (++misses >= GONE_AFTER) CodeState.onGone()
                            if (!blockedReported) {
                                blockedReported = true
                                CodeState.status.value =
                                    "$label blocks screenshots. Enable KuroMix in LSPosed for $label, then force-stop it."
                            }
                        }
                    }
                }
                val elapsed = SystemClock.elapsedRealtime() - started
                // takeScreenshot allows about 3 per second
                delay((Settings.scanIntervalMs.value - elapsed).coerceAtLeast(350))
            }
        } finally {
            CodeState.onGone()
        }
    }

    private suspend fun capture(): Bitmap? = suspendCancellableCoroutine { cont ->
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(s: ScreenshotResult) {
                    val hb = s.hardwareBuffer
                    val bmp = try {
                        Bitmap.wrapHardwareBuffer(hb, s.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    } finally {
                        hb.close()
                    }
                    if (cont.isActive) cont.resume(bmp)
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume(null)
                }
            })
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOff) }
        CodeState.serviceConnected.value = false
        CodeState.onGone()
        scope.cancel()
        super.onDestroy()
    }
}
