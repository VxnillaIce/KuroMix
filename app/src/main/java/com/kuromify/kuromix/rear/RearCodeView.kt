package com.kuromify.kuromix.rear

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.kuromify.kuromix.code.CodeRenderer
import com.kuromify.kuromix.code.DetectedCode
import com.kuromify.kuromix.core.CodeDisplayMode
import com.kuromify.kuromix.core.Settings

/**
 * A code on white across the whole rear screen (behind the camera too). The app it came from sits
 * small at the top left, next to the camera, like the music card's song info; the code fills the
 * rest of the space beside the camera, as large and sharp as it can be.
 */
@Composable
fun RearCodeView(code: DetectedCode, cameraInset: Dp, flipped: Boolean, modifier: Modifier = Modifier) {
    val modeName by Settings.codeDisplayMode.flow.collectAsState()
    val mode = runCatching { CodeDisplayMode.valueOf(modeName) }.getOrDefault(CodeDisplayMode.RERENDER)
    val ctx = LocalContext.current
    val iconBmp = remember(code.sourcePackage) {
        runCatching { ctx.packageManager.getApplicationIcon(code.sourcePackage).toBitmap(96, 96) }.getOrNull()
    }
    val icon = remember(iconBmp) { iconBmp?.asImageBitmap() }
    // background: a soft gradient in the app's own colours (taken from its icon)
    val colors = remember(iconBmp) { appGradient(iconBmp) }
    Box(modifier.background(Brush.linearGradient(colors))) {
        val side = if (flipped) Modifier.padding(end = cameraInset) else Modifier.padding(start = cameraInset)
        Column(Modifier.fillMaxSize().then(side).padding(start = 4.dp, end = 10.dp, top = 10.dp, bottom = 8.dp)) {
            // app icon and name, small
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) {
                    Image(icon, null, Modifier.size(18.dp).clip(RoundedCornerShape(5.dp)))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    code.sourceLabel, color = Color.White, fontSize = 12.sp,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            // the code on a white rounded square (its own quiet zone), as big as fits
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.Center) {
                val wide = code.format !in SQUARE_FORMATS
                val cardW = if (wide) maxWidth else minOf(maxWidth, maxHeight)
                val cardH = if (wide) minOf(maxHeight, maxWidth / 2) else cardW
                Box(
                    Modifier.size(cardW, cardH).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val w = constraints.maxWidth
                val h = constraints.maxHeight
                val bmp: Bitmap? = remember(code.text, code.format, code.crop, mode, w, h) {
                    val rendered = { CodeRenderer.render(code, w, h) }
                    when (mode) {
                        CodeDisplayMode.RERENDER -> rendered() ?: code.crop
                        CodeDisplayMode.MIRROR -> code.crop ?: rendered()
                    }
                }
                if (bmp != null) {
                    val img = remember(bmp) { bmp.asImageBitmap() }
                    Image(
                        img, contentDescription = "Code",
                        contentScale = ContentScale.Fit,
                        // keep module edges crisp when scaling up
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text("Couldn't draw this code", color = Color.Black)
                }
                }
                }
            }
        }
    }
}

private val SQUARE_FORMATS = setOf(
    com.google.zxing.BarcodeFormat.QR_CODE, com.google.zxing.BarcodeFormat.AZTEC, com.google.zxing.BarcodeFormat.DATA_MATRIX,
)

/** Two dark-ish colours from the app icon for the background, so white text and the white card stand out. */
private fun appGradient(icon: Bitmap?): List<Color> {
    val fallback = listOf(Color(0xFF2B3045), Color(0xFF151824))
    if (icon == null) return fallback
    val p = runCatching { androidx.palette.graphics.Palette.from(icon).maximumColorCount(12).generate() }.getOrNull()
        ?: return fallback
    val main = p.getVibrantColor(p.getDominantColor(0xFF2B3045.toInt()))
    val second = p.getDarkVibrantColor(p.getDarkMutedColor(main))
    fun dim(c: Int, f: Float) = androidx.compose.ui.graphics.lerp(Color(c), Color.Black, f)
    return listOf(dim(main, 0.25f), dim(second, 0.55f))
}
