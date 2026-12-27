package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil3.BitmapImage
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter.State
import coil3.request.ImageRequest

/** A banner can lose most of its text to a square crop. Keep ordinary photos edge to edge
 * where the crop takes less than a fifth of the width. Long screenshots still show the top. */
internal object TileScale : ContentScale {
    override fun computeScaleFactor(srcSize: Size, dstSize: Size) = with(srcSize) {
        val banner = width > height && width * dstSize.height * 0.8f > dstSize.width * height
        (if (banner) ContentScale.Fit else ContentScale.Crop).computeScaleFactor(srcSize, dstSize)
    }
}

@Composable
internal fun PictureImage(
    request: ImageRequest,
    description: String?,
    modifier: Modifier,
    alignment: Alignment = Alignment.Center,
    contentScale: ContentScale = ContentScale.Fit,
    onSuccess: ((State.Success) -> Unit)? = null,
    onError: ((State.Error) -> Unit)? = null,
) {
    AsyncImage(
        request, description, modifier, alignment = alignment, contentScale = contentScale,
        transform = ::withTransparency, onState = { state ->
            when (state) {
                is State.Success -> onSuccess?.invoke(state)
                is State.Error -> onError?.invoke(state)
                else -> Unit
            }
        },
    )
}

internal fun withTransparency(state: State): State {
    if (state !is State.Success || (state.result.image as? BitmapImage)?.bitmap?.hasAlpha() != true) return state
    return state.copy(painter = WithGrid(state.painter))
}

/** The painter already has the image's exact bounds and zoom. This changes neither the
 * bitmap nor the cached copy and costs one draw even when the picture fills a tablet. */
private class WithGrid(private val picture: Painter) : Painter() {
    override val intrinsicSize get() = picture.intrinsicSize

    override fun DrawScope.onDraw() {
        val cell = 8.dp.toPx()
        scale(cell, pivot = Offset.Zero) {
            drawContext.canvas.nativeCanvas.drawRect(0f, 0f, size.width / cell, size.height / cell, grid)
        }
        with(picture) { draw(size) }
    }

    private companion object {
        val grid = Paint().apply {
            val a = 0xff727272.toInt()
            val b = 0xff858585.toInt()
            val pattern = Bitmap.createBitmap(intArrayOf(a, b, b, a), 2, 2, Bitmap.Config.ARGB_8888)
            shader = BitmapShader(pattern, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            isFilterBitmap = false
        }
    }
}
