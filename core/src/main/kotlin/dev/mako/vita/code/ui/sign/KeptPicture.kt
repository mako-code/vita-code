package dev.mako.vita.code.ui.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil3.SingletonImageLoader
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.allowHardware
import coil3.toBitmap
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.imageKey
import dev.mako.vita.code.ui.theme.Day
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.code.ui.theme.WaveSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The picture of a project, as this phone has it, and what it knows about it. */
class KeptPicture internal constructor(internal val bitmap: Bitmap, internal val note: PictureNote) {
    internal val image: ImageBitmap = bitmap.asImageBitmap()

    /** In the middle of a window [px] wide, as [dev.mako.vita.code.ui.ThreadTile] shows it: on a ground of its own where it could not be seen in the window. */
    internal fun draw(canvas: Canvas, px: Int, dark: Boolean) {
        val side = px * Core
        val apart = note.vanishes(dark)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        fun shape(wide: Float, corner: Float) = when (val outline = Squircle((wide * corner).dp).createOutline(Size(wide, wide), LayoutDirection.Ltr, Density(1f))) {
            is Outline.Generic -> outline.path.asAndroidPath()
            else -> android.graphics.Path().apply { addRoundRect(0f, 0f, wide, wide, wide * corner, wide * corner, android.graphics.Path.Direction.CW) }
        }
        canvas.save()
        canvas.translate((px - side) / 2, (px - side) / 2)
        if (apart) canvas.drawPath(shape(side, Corner), Paint(paint).apply { color = (if (dark) PictureNote.LightGround else PictureNote.DarkGround).toInt() })
        val wide = if (apart) side * 0.76f else side
        canvas.translate((side - wide) / 2, (side - wide) / 2)
        canvas.clipPath(shape(wide, if (apart) 0.1f else Corner))
        val scale = wide / maxOf(bitmap.width, bitmap.height)
        val across = bitmap.width * scale
        val high = bitmap.height * scale
        canvas.drawBitmap(bitmap, null, RectF((wide - across) / 2, (wide - high) / 2, (wide + across) / 2, (wide + high) / 2), paint)
        canvas.restore()
    }

    private companion object { const val Corner = 0.26f }
}

/**
 * The picture that stands for [project] in the lists, if its file is on this phone. Nobody is asked for it: which file it
 * was is known from when it was last seen. Null when another thing stands for the project, too.
 */
suspend fun Graph.keptPicture(project: TileProject): KeptPicture? = (tiles.face(project) as? Face.Picture)?.let { keptPicture(it) }

internal suspend fun Graph.keptPicture(face: Face.Picture): KeptPicture? {
    val note = tiles.note(face.key)?.takeUnless { it.blank } ?: return null
    val host = environments.find(face.ref.environmentId)
    if (!face.ref.readable(host?.scopes?.value) || !note.belongsTo(host) || assets.absent(face.ref)) return null
    val key = imageKey(face.ref, note.revision)
    return withContext(Dispatchers.IO) {
        runCatching {
            val loader = SingletonImageLoader.get(context)
            val image = loader.memoryCache?.get(MemoryCache.Key(key))?.image ?: loader.diskCache?.openSnapshot(key)?.use { file ->
                loader.execute(ImageRequest.Builder(context).data(file.data).size(Most).allowHardware(false).memoryCachePolicy(CachePolicy.DISABLED).build()).image
            }
            image?.toBitmap()?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }?.let { KeptPicture(it, note) }
        }.getOrNull()
    }
}

/** More than the largest tile outside of the app has pixels. */
private const val Most = 192

/** A window that belongs to no project of the user's, for an example. Nothing is remembered of it. */
fun exampleWindow(context: Context, set: WaveSet, seed: Int, px: Int, dark: Boolean): Bitmap =
    (if (dark) Night else Day).let { WindowArt.bitmap(context, WindowLook(set, seed, false, px, Strands, dark, it.ink, it.rose), Going.Shown) }
