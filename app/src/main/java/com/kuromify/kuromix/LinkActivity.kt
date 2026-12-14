package com.kuromify.kuromix

import android.app.Activity
import android.os.Bundle
import com.google.zxing.BarcodeFormat
import com.kuromify.kuromix.code.CodeState
import com.kuromify.kuromix.code.DetectedCode
import com.kuromify.kuromix.core.RearController
import com.kuromify.kuromix.lyrics.LyricsController

/**
 * Automation links (Tasker, MacroDroid, adb):
 *  kuromix://lyrics/show   kuromix://lyrics/hide   kuromix://lyrics/reload   kuromix://close
 *  kuromix://code?text=...&format=QR_CODE   (format: any ZXing name, default QR_CODE)
 */
class LinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent?.data
        if (uri != null) {
            val path = (uri.host.orEmpty() + uri.path.orEmpty()).trimEnd('/')
            when (path) {
                "lyrics/show" -> RearController.forceLyrics.value = true
                "lyrics/hide", "close" -> RearController.close()
                "lyrics/reload" -> LyricsController.reload()
                "code" -> uri.getQueryParameter("text")?.let { text ->
                    val format = runCatching { BarcodeFormat.valueOf(uri.getQueryParameter("format") ?: "QR_CODE") }
                        .getOrDefault(BarcodeFormat.QR_CODE)
                    CodeState.onDetected(DetectedCode(text, format, null, null, false, "", "Link", manual = true))
                }
            }
        }
        finish()
    }
}
