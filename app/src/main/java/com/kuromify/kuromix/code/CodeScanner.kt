package com.kuromify.kuromix.code

import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.graphics.scale
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.Result
import com.google.zxing.ResultMetadataType
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlin.math.max
import kotlin.math.min

sealed interface ScanResult {
    data class Found(
        val text: String,
        val format: BarcodeFormat,
        val ecLevel: String?,
        val binary: Boolean,
        val crop: Bitmap?,
    ) : ScanResult

    data object NotFound : ScanResult

    /** The screenshot is (almost) all black: the app blocks screen capture (FLAG_SECURE). */
    data object Blocked : ScanResult
}

/** Finds a QR / Aztec / PDF417 / Data Matrix / 1D barcode in a screenshot with ZXing. */
object CodeScanner {
    private val formats = listOf(
        BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.PDF_417, BarcodeFormat.DATA_MATRIX,
        BarcodeFormat.CODE_128, BarcodeFormat.CODE_39, BarcodeFormat.CODE_93, BarcodeFormat.EAN_13,
        BarcodeFormat.EAN_8, BarcodeFormat.UPC_A, BarcodeFormat.UPC_E, BarcodeFormat.ITF, BarcodeFormat.CODABAR,
    )
    private val hints = mapOf(
        DecodeHintType.POSSIBLE_FORMATS to formats,
        DecodeHintType.TRY_HARDER to true,
    )
    private const val MAX_SIDE = 1600

    fun scan(src: Bitmap): ScanResult {
        if (looksBlank(src)) return ScanResult.Blocked
        val f = min(1f, MAX_SIDE.toFloat() / max(src.width, src.height))
        val bmp = if (f < 1f) src.scale((src.width * f).toInt(), (src.height * f).toInt()) else src
        val result = decode(bmp) ?: if (bmp !== src) decode(src)?.also { return found(it, src, 1f) } else null
        return if (result == null) ScanResult.NotFound else found(result, src, f)
    }

    private fun decode(bmp: Bitmap): Result? {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val source = RGBLuminanceSource(bmp.width, bmp.height, px)
        val reader = MultiFormatReader().apply { setHints(hints) }
        for (b in listOf(HybridBinarizer(source), GlobalHistogramBinarizer(source))) {
            try {
                return reader.decodeWithState(BinaryBitmap(b))
            } catch (_: NotFoundException) {
            } catch (_: Exception) {
            } finally {
                reader.reset()
            }
        }
        // light-on-dark codes (dark mode wallets)
        try {
            return reader.decodeWithState(BinaryBitmap(HybridBinarizer(source.invert())))
        } catch (_: Exception) {
        }
        return null
    }

    private fun found(r: Result, full: Bitmap, scale: Float): ScanResult.Found {
        val meta = r.resultMetadata ?: emptyMap()
        val ec = meta[ResultMetadataType.ERROR_CORRECTION_LEVEL]?.toString()
        val hasBytes = meta.containsKey(ResultMetadataType.BYTE_SEGMENTS)
        val binary = hasBytes && r.text.any { it.code > 0x7E || (it.code < 0x20 && it != '\n' && it != '\r' && it != '\t') }
        return ScanResult.Found(r.text, r.barcodeFormat, ec, binary, crop(r, full, scale))
    }

    /** Cuts the code out of the full screenshot using ZXing's result points, with a margin. */
    private fun crop(r: Result, full: Bitmap, scale: Float): Bitmap? {
        val pts = r.resultPoints?.filterNotNull().orEmpty()
        if (pts.size < 2) return null
        var l = pts.minOf { it.x } / scale
        var t = pts.minOf { it.y } / scale
        var rr = pts.maxOf { it.x } / scale
        var b = pts.maxOf { it.y } / scale
        val w = rr - l
        val h = b - t
        val is1D = r.barcodeFormat !in setOf(BarcodeFormat.QR_CODE, BarcodeFormat.AZTEC, BarcodeFormat.DATA_MATRIX, BarcodeFormat.PDF_417)
        if (is1D) {
            // points lie on one scan line: grow vertically
            val grow = max(w * 0.35f, 60f)
            t -= grow; b += grow; l -= w * 0.08f; rr += w * 0.08f
        } else {
            // QR points are finder-pattern centres; add room for the patterns and the quiet zone
            val m = max(w, h) * 0.22f
            l -= m; t -= m; rr += m; b += m
        }
        val x = l.toInt().coerceIn(0, full.width - 1)
        val y = t.toInt().coerceIn(0, full.height - 1)
        val cw = (rr.toInt() - x).coerceIn(1, full.width - x)
        val ch = (b.toInt() - y).coerceIn(1, full.height - y)
        return Bitmap.createBitmap(full, x, y, cw, ch)
    }

    private fun looksBlank(b: Bitmap): Boolean {
        var dark = 0
        var total = 0
        val stepX = max(1, b.width / 24)
        val stepY = max(1, b.height / 48)
        var y = stepY / 2
        while (y < b.height) {
            var x = stepX / 2
            while (x < b.width) {
                val c = b.getPixel(x, y)
                if (Color.red(c) < 8 && Color.green(c) < 8 && Color.blue(c) < 8) dark++
                total++
                x += stepX
            }
            y += stepY
        }
        return total > 0 && dark >= total * 0.98
    }
}
