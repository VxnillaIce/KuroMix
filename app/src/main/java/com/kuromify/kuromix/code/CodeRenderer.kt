package com.kuromify.kuromix.code

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** Draws a code again from its text, pixel-perfect, so scanners read it easily. */
object CodeRenderer {
    val is2D = setOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX)

    fun render(code: DetectedCode, maxW: Int, maxH: Int): Bitmap? {
        if (code.binary) return null // re-encoding might change the bytes: mirror instead
        val hints = mutableMapOf<EncodeHintType, Any>()
        if (code.text.any { it.code > 0x7E }) hints[EncodeHintType.CHARACTER_SET] = "UTF-8"
        when (code.format) {
            BarcodeFormat.QR_CODE -> {
                hints[EncodeHintType.MARGIN] = 2
                code.ecLevel?.let { lvl -> runCatching { ErrorCorrectionLevel.valueOf(lvl) }.getOrNull() }
                    ?.let { hints[EncodeHintType.ERROR_CORRECTION] = it }
            }
            BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX -> hints[EncodeHintType.MARGIN] = 2
            BarcodeFormat.PDF_417 -> hints[EncodeHintType.MARGIN] = 10
            else -> hints[EncodeHintType.MARGIN] = 16
        }
        val (w, h) = when {
            code.format in is2D -> minOf(maxW, maxH).let { it to it }
            code.format == BarcodeFormat.PDF_417 -> maxW to (maxW / 3).coerceAtMost(maxH)
            else -> maxW to (maxW / 3).coerceAtMost(maxH)
        }
        return try {
            val m = MultiFormatWriter().encode(code.text, code.format, w, h, hints)
            val px = IntArray(m.width * m.height)
            for (y in 0 until m.height) {
                val row = y * m.width
                for (x in 0 until m.width) px[row + x] = if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
            }
            Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            null
        }
    }
}
