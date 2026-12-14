package com.kuromify.kuromix.code

import android.graphics.Bitmap
import android.os.SystemClock
import com.google.zxing.BarcodeFormat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class DetectedCode(
    val text: String,
    val format: BarcodeFormat,
    /** QR error-correction level ("L/M/Q/H") if known, so the re-rendered code matches. */
    val ecLevel: String?,
    /** The code's pixels cut from the screenshot, for "mirror" mode and as a fallback. */
    val crop: Bitmap?,
    /** True when re-encoding from text may not give back the same bytes (binary payloads). */
    val binary: Boolean,
    val sourcePackage: String,
    val sourceLabel: String,
    /** Shared in or sent by a romi:// link, rather than found on screen. */
    val manual: Boolean = false,
    val at: Long = SystemClock.elapsedRealtime(),
)

object CodeState {
    private val _current = MutableStateFlow<DetectedCode?>(null)
    val current: StateFlow<DetectedCode?> = _current.asStateFlow()

    /** Human-readable status of the detector, for the settings screen. */
    val status = MutableStateFlow("Idle")
    val serviceConnected = MutableStateFlow(false)

    /** Text of a code the user tapped away; it is not shown again until it leaves the screen. */
    @Volatile
    private var dismissedText: String? = null

    fun onDetected(code: DetectedCode) {
        if (code.text == dismissedText) return
        val cur = _current.value
        if (cur?.manual == true && !code.manual) return
        _current.value = code
    }

    /** Called by the detector when the code is gone from the main screen. */
    fun onGone() {
        dismissedText = null
        if (_current.value?.manual == false) _current.value = null
    }

    fun dismissCurrent() {
        _current.value?.let { if (!it.manual) dismissedText = it.text }
        _current.value = null
    }
}
