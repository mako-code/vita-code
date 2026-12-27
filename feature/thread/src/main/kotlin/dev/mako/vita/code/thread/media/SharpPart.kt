package dev.mako.vita.code.thread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.media.ExifInterface
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import coil3.SingletonImageLoader
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import kotlin.math.ceil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Where a picture of [picture] pixels lies in [room] when all of it is shown, to the same pixel as the image itself. */
internal fun placeIn(room: IntSize, picture: IntSize): Rect {
    val scale = minOf(room.width / picture.width.toFloat(), room.height / picture.height.toFloat())
    val size = Size(picture.width * scale, picture.height * scale)
    val at = Alignment.Center.align(IntSize(Math.round(size.width), Math.round(size.height)), room, LayoutDirection.Ltr)
    return Rect(Offset(at.x.toFloat(), at.y.toFloat()), size)
}

/** What is seen of [place] while [room] is enlarged by [scale] around its middle and moved by [offset]. */
internal fun seenOf(place: Rect, room: IntSize, scale: Float, offset: Offset): Rect {
    val middle = Offset(room.width / 2f, room.height / 2f)
    fun back(point: Offset) = (point - middle - offset) / scale + middle
    return Rect(back(Offset.Zero), back(Offset(room.width.toFloat(), room.height.toFloat()))).intersect(place)
}

/** A part of a picture in its own pixels, and where it lies over the whole. */
@Immutable
internal class SharpPart(private val picture: ImageBitmap, private val at: Rect) {
    fun DrawScope.draw() = withTransform({
        translate(at.left, at.top)
        scale(at.width / picture.width, at.height / picture.height, Offset.Zero)
    }) { drawImage(picture) }
}

/** A gallery page keeps a preview while zoomed. Decode only the region in view at full resolution. */
internal class WholePicture private constructor(private val reader: BitmapRegionDecoder) {
    /** [seen] of the picture that lies at [place], for a screen that shows it [scale] times as large. Null where the file is damaged. */
    suspend fun read(place: Rect, seen: Rect, scale: Float): SharpPart? = withContext(Dispatchers.Default) {
        if (place.isEmpty || seen.isEmpty || scale < 1f || !scale.isFinite()) return@withContext null
        val across = reader.width / place.width
        val down = reader.height / place.height
        var step = 1
        // That up to a quarter of the screen's pixels are missing is not seen.
        while (step < reader.width / 2 && step * 2f <= across / scale * 1.33f) step *= 2
        fun from(at: Float) = (at / step).toInt() * step
        fun to(at: Float, most: Int) = (ceil(at / step).toInt() * step).coerceAtMost(most)
        val part = IntRect(
            from((seen.left - place.left) * across), from((seen.top - place.top) * down),
            to((seen.right - place.left) * across, reader.width), to((seen.bottom - place.top) * down, reader.height),
        )
        if (part.isEmpty) return@withContext null
        val bitmap: Bitmap? = reader.decodeRegion(android.graphics.Rect(part.left, part.top, part.right, part.bottom), BitmapFactory.Options().apply { inSampleSize = step })
        bitmap?.asImageBitmap()?.let { SharpPart(it, Rect(place.left + part.left / across, place.top + part.top / down, place.left + part.right / across, place.top + part.bottom / down)) }
    }

    companion object {
        /** Open the file by path. Reading the entire encoded picture into a second heap buffer can
         * exhaust memory before the first region is drawn. Only an inline image already lives in RAM. */
        private fun from(file: File): BitmapRegionDecoder? {
            val orientation = ExifInterface(file).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            return if (orientation > ExifInterface.ORIENTATION_NORMAL) null else BitmapRegionDecoder.newInstance(file.absolutePath)
        }

        private fun open(context: Context, target: MediaTarget, cacheKey: String?): BitmapRegionDecoder? {
            target.file?.let { return from(it) }
            target.url?.takeIf { it.startsWith("data:", ignoreCase = true) }?.let { url ->
                val bytes = dataBytes(url) ?: return null
                val orientation = ExifInterface(ByteArrayInputStream(bytes)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                if (orientation > ExifInterface.ORIENTATION_NORMAL) return null
                return BitmapRegionDecoder.newInstance(bytes, 0, bytes.size)
            }
            if (cacheKey == null) return null
            return SingletonImageLoader.get(context).diskCache?.openSnapshot(cacheKey)?.use { from(it.data.toFile()) }
        }

        /** Keep creation and cleanup together even if swiping away cancels the caller during open. */
        suspend fun use(context: Context, target: MediaTarget, cacheKey: String?, show: suspend (WholePicture) -> Unit) {
            withContext(Dispatchers.IO) {
                val reader = try { open(context, target, cacheKey) } catch (_: IOException) { null } ?: return@withContext
                try {
                    show(WholePicture(reader))
                } finally {
                    reader.recycle()
                }
            }
        }
    }
}
