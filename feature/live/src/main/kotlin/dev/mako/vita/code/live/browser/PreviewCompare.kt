package dev.mako.vita.code.live.browser

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.ui.theme.Vita
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.R
import kotlin.math.roundToInt

/** A paused comparison never passes gestures through to links or buttons on the page. */
@Composable
internal fun PreviewCompare(before: Bitmap, after: Bitmap) {
    val old = remember(before) { before.asImageBitmap() }
    val current = remember(after) { after.asImageBitmap() }
    var split by remember(before, after) { mutableFloatStateOf(.5f) }
    val name = stringResource(R.string.live_before_after)
    val colors = Vita.colors
    Canvas(Modifier.fillMaxSize().semantics {
        contentDescription = name
        progressBarRangeInfo = ProgressBarRangeInfo(split, 0f..1f)
        setProgress { split = it.coerceIn(0f, 1f); true }
    }.pointerInput(before, after) {
        detectDragGestures { change, _ ->
            change.consume()
            split = (change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f)
        }
    }) {
        val x = size.width * split
        fun androidx.compose.ui.graphics.drawscope.DrawScope.frame(image: androidx.compose.ui.graphics.ImageBitmap) {
            val scale = minOf(size.width / image.width, size.height / image.height)
            val bounds = IntSize((image.width * scale).roundToInt(), (image.height * scale).roundToInt())
            val offset = IntOffset(((size.width - bounds.width) / 2).roundToInt(), ((size.height - bounds.height) / 2).roundToInt())
            drawRect(colors.ground)
            drawImage(image, dstOffset = offset, dstSize = bounds)
        }
        frame(current)
        clipRect(right = x) { frame(old) }
        drawLine(colors.ink, Offset(x, 0f), Offset(x, size.height), 4.dp.toPx())
        drawLine(colors.ground, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
        drawCircle(colors.ground, 15.dp.toPx(), Offset(x, center.y))
        for (dx in listOf(-3.dp.toPx(), 3.dp.toPx())) {
            drawLine(colors.ink, Offset(x + dx, center.y - 6.dp.toPx()), Offset(x + dx, center.y + 6.dp.toPx()), 2.dp.toPx())
        }
    }
}

/** Ignore initial history, duplicate shell updates, failed runs and cancelled runs. */
internal class PreviewRefresh {
    private var running: String? = null
    fun update(active: String?, latest: String?, completed: Boolean): Boolean {
        val finished = active == null && running != null && latest == running && completed
        if (active != null || completed || latest != running) running = active
        return finished
    }
}
