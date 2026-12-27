package dev.mako.vita.code.thread

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Rect
import coil3.SingletonImageLoader
import coil3.request.Options
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.await
import dev.mako.vita.protocol.isTiny
import java.io.File
import java.io.IOException
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Request

/** A picture as a notification shows it: [large] when it is unfolded, [small] at the end of a folded one. [about] says what it is. */
class AlertPicture(val large: Bitmap, val small: Bitmap, val about: String?)

/**
 * Width by height of what is shown. Android gives a picture the width of the notification and at most 284 dp of height,
 * and cuts the middle out of anything taller. This much fits on a phone without being cut.
 */
private const val Shape = 1.4f

/** The part of a picture that is shown. Of a tall page that is its top in the full width, where a page says what it is. */
internal fun alertCut(width: Int, height: Int): Rect =
    if (width >= height * Shape) Rect(0, 0, width, height) else Rect(0, 0, width, (width / Shape).roundToInt().coerceIn(1, height))

private const val LargeWidth = 1_080
private const val MostToLoad = 6L * 1024 * 1024

/**
 * The first of [pictures] that can be had, or null. One the phone has a copy of costs nothing. Any other is loaded only
 * when [mayLoad], up to a few megabytes, and leaves its copy for the gallery. Nothing of it is kept here.
 */
suspend fun alertPicture(graph: Graph, key: ThreadKey, pictures: List<SeenPicture>, mayLoad: Boolean): AlertPicture? = withContext(Dispatchers.IO) {
    for (picture in pictures) {
        val copy = PictureCopy(graph, key, picture)
        val read = copy.read ?: return@withContext null
        if (!copy.current()) return@withContext null
        if (graph.environments.pictures.hasCopy(read, copy.file)) {
            cut(copy.file)?.let { return@withContext if (copy.current()) of(it, graph.context, picture) else null }
        }
        // The first picture of a film costs the start of the film.
        if (!mayLoad || picture.film) return@withContext null
        try {
            return@withContext load(graph, copy)?.takeIf { copy.current() }?.let { of(it, graph.context, picture) }
        } catch (_: PictureGone) {
            // The one before it may still be there.
        } catch (_: IOException) {
            return@withContext null
        }
    }
    null
}

private suspend fun load(graph: Graph, copy: PictureCopy): Bitmap? {
    val url = try {
        graph.assets.url(copy.target.asset ?: return null)
    } catch (error: RpcException) {
        throw if (error.saysGone) PictureGone() else IOException(error)
    }
    if (url.size?.isTiny() == true) throw PictureGone()
    val whole = File.createTempFile("alert", null, graph.context.cacheDir)
    try {
        graph.environments.http.newCall(Request.Builder().url(url.url).build()).await().use { response ->
            if (response.code == 404 || response.code == 410) throw PictureGone()
            if (!response.isSuccessful) throw IOException("${response.code}")
            if (response.body.contentLength() > MostToLoad) throw IOException("Too large")
            withContext(Dispatchers.IO) {
                whole.outputStream().use { out ->
                    val input = response.body.byteStream()
                    val buffer = ByteArray(32 * 1024)
                    var all = 0L
                    while (true) {
                        ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        all += count
                        if (all > MostToLoad) throw IOException("Too large")
                        out.write(buffer, 0, count)
                    }
                }
            }
        }
        CopyFetcher(copy, Options(graph.context), SingletonImageLoader.get(graph.context), graph).keep(whole)
        // What can't be read in parts, such as a drawing, is as good as its copy.
        return cut(whole) ?: cut(copy.file)
    } finally {
        whole.delete()
    }
}

/** Reads only the part that is shown, and no larger than a phone is wide. */
private fun cut(file: File): Bitmap? = runCatching {
    val reader = BitmapRegionDecoder.newInstance(file.path)
    try {
        val part = alertCut(reader.width, reader.height)
        var sample = 1
        while (part.width() / (sample * 2) >= LargeWidth) sample *= 2
        reader.decodeRegion(part, BitmapFactory.Options().apply { inSampleSize = sample })?.let { read ->
            if (read.width <= LargeWidth) read else Bitmap.createScaledBitmap(read, LargeWidth, (read.height * LargeWidth.toFloat() / read.width).roundToInt().coerceAtLeast(1), true)
        }
    } finally {
        reader.recycle()
    }
}.getOrNull()

private fun of(large: Bitmap, context: Context, picture: SeenPicture): AlertPicture {
    val side = minOf(large.width, large.height)
    val shown = (48 * context.resources.displayMetrics.density).roundToInt()
    // From the upper left, where a page has its heading.
    val square = Bitmap.createBitmap(large, 0, 0, side, side)
    return AlertPicture(large, Bitmap.createScaledBitmap(square, shown, shown, true), listOfNotNull(picture.label, picture.said).joinToString(" · ").ifEmpty { null })
}
