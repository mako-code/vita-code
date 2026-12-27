package dev.mako.vita.code.settings

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.WriterException
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Relay and pairing links can contain a password. Keep the image local to this link, never
 * expose the text to accessibility services, and leave the manual option if it won't fit. */
@Composable
internal fun QrCode(text: String, label: String, modifier: Modifier = Modifier) {
    val code by key(text) {
        produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.Default) { qrImage(text) }
        }
    }
    val image = code ?: return
    Spacer(
        modifier.widthIn(max = 224.dp).fillMaxWidth().aspectRatio(1f)
            .semantics { contentDescription = label }
            .drawBehind {
                // Keep the four-module quiet zone and use whole pixels without interpolation.
                val side = (size.minDimension.toInt() / image.width) * image.width
                if (side == 0) return@drawBehind
                val at = IntOffset((size.width.toInt() - side) / 2, (size.height.toInt() - side) / 2)
                drawImage(image, dstOffset = at, dstSize = IntSize(side, side), filterQuality = FilterQuality.None)
            },
    )
}

/** Generate one pixel per module off the UI thread, including the white border. */
private fun qrImage(text: String): ImageBitmap? {
    if (text.isEmpty()) return null
    val code = try {
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
    } catch (_: WriterException) {
        return null
    }
    val paper = Color.White.toArgb()
    val ink = Color.Black.toArgb()
    val pixels = IntArray(code.width * code.height) { if (code[it % code.width, it / code.width]) ink else paper }
    return Bitmap.createBitmap(pixels, code.width, code.height, Bitmap.Config.RGB_565).asImageBitmap()
}
