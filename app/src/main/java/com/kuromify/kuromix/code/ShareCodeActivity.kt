package com.kuromify.kuromix.code

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.core.content.IntentCompat
import kotlin.concurrent.thread

/** "Share" an image (screenshot of a ticket, a pass, a QR) to KuroMix to show its code on the rear screen. */
class ShareCodeActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (uri == null) {
            finish(); return
        }
        val app = applicationContext
        thread {
            val msg = try {
                val bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, _, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                }.copy(Bitmap.Config.ARGB_8888, false)
                when (val r = CodeScanner.scan(bmp)) {
                    is ScanResult.Found -> {
                        CodeState.onDetected(
                            DetectedCode(r.text, r.format, r.ecLevel, r.crop, r.binary, "", "Shared image", manual = true),
                        )
                        "Showing ${r.format.name.replace('_', ' ')} on the rear screen. Tap it to close."
                    }
                    else -> "No QR code or barcode found in that image"
                }
            } catch (e: Exception) {
                "Couldn't open the image: ${e.message}"
            }
            runOnUiThread { Toast.makeText(app, msg, Toast.LENGTH_LONG).show() }
        }
        finish()
    }
}
