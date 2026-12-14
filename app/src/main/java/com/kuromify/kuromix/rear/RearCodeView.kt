package com.kuromify.kuromix.rear

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kuromify.kuromix.code.CodeRenderer
import com.kuromify.kuromix.code.DetectedCode
import com.kuromify.kuromix.core.CodeDisplayMode
import com.kuromify.kuromix.core.Settings

/** A code on a white background, as large and sharp as the rear screen allows. */
@Composable
fun RearCodeView(code: DetectedCode, modifier: Modifier = Modifier) {
    val modeName by Settings.codeDisplayMode.flow.collectAsState()
    val mode = runCatching { CodeDisplayMode.valueOf(modeName) }.getOrDefault(CodeDisplayMode.RERENDER)
    BoxWithConstraints(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        val w = constraints.maxWidth
        val h = (constraints.maxHeight * 0.86f).toInt()
        val bmp: Bitmap? = remember(code.text, code.format, code.crop, mode, w, h) {
            val rendered = { CodeRenderer.render(code, w, h) }
            when (mode) {
                CodeDisplayMode.RERENDER -> rendered() ?: code.crop
                CodeDisplayMode.MIRROR -> code.crop ?: rendered()
            }
        }
        Column(Modifier.fillMaxSize().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (bmp != null) {
                val img = remember(bmp) { bmp.asImageBitmap() }
                Image(
                    img, contentDescription = "Code",
                    contentScale = ContentScale.Fit,
                    // keep module edges crisp when scaling up
                    filterQuality = FilterQuality.None,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            } else {
                Text("Couldn't draw this code", color = Color.Black, modifier = Modifier.weight(1f))
            }
            Text(
                "${code.sourceLabel} · ${code.format.name.replace('_', ' ')}",
                color = Color(0xFF666666), fontSize = 11.sp, textAlign = TextAlign.Center,
            )
        }
    }
}
