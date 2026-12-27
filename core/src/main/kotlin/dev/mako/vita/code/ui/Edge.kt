package dev.mako.vita.code.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/**
 * Lets a list dissolve at its ends instead of being cut by the bar above or below it. It paints the
 * ground color over the edge, which needs no extra layer. Only for lists on a plain ground.
 */
fun Modifier.edgeFade(ground: Color, top: Dp = 0.dp, bottom: Dp = 0.dp, topAmount: () -> Float = { 1f }): Modifier = drawWithCache {
    val clear = ground.copy(alpha = 0f)
    val first = top.toPx()
    val last = bottom.toPx()
    val start = if (first > 0f) Brush.verticalGradient(listOf(ground, clear), 0f, first) else null
    val end = if (last > 0f) Brush.verticalGradient(listOf(clear, ground), size.height - last, size.height) else null
    onDrawWithContent {
        drawContent()
        if (start != null) drawRect(start, size = Size(size.width, first), alpha = topAmount().coerceIn(0f, 1f))
        if (end != null) drawRect(end, Offset(0f, size.height - last), Size(size.width, last))
    }
}

/**
 * Lets what scrolls dissolve at an end behind which it goes on. [before] and [after] say how much is out of sight there,
 * in pixels, so an end comes and goes with the finger. For something on a plain [ground] of its own.
 */
fun Modifier.softEnds(ground: Color, across: Boolean = false, size: Dp = 24.dp, before: () -> Float, after: () -> Float): Modifier = drawWithCache {
    val deep = size.toPx()
    val clear = ground.copy(alpha = 0f)
    val from = (if (across) this.size.width else this.size.height) - deep
    val extent = if (across) Size(deep, this.size.height) else Size(this.size.width, deep)
    val end = if (across) Offset(from, 0f) else Offset(0f, from)
    fun edge(colors: List<Color>, at: Float) = if (across) Brush.horizontalGradient(colors, at, at + deep)
        else Brush.verticalGradient(colors, at, at + deep)
    val startBrush = edge(listOf(ground, clear), 0f)
    val endBrush = edge(listOf(clear, ground), from)
    // Only opacity changes during a scroll. Keep scroll reads out of the cache builder.
    onDrawWithContent {
        drawContent()
        if (deep <= 0f) return@onDrawWithContent
        val ltr = !across || layoutDirection == LayoutDirection.Ltr
        val first = before()
        val last = after()
        if (first > 0f) drawRect(if (ltr) startBrush else endBrush, if (ltr) Offset.Zero else end, extent, alpha = (first / deep).coerceAtMost(1f))
        if (last > 0f) drawRect(if (ltr) endBrush else startBrush, if (ltr) end else Offset.Zero, extent, alpha = (last / deep).coerceAtMost(1f))
    }
}

fun Modifier.softEnds(ground: Color, scroll: ScrollState, across: Boolean = false, size: Dp = 24.dp): Modifier =
    softEnds(ground, across, size, { scroll.value.toFloat() }) { if (scroll.maxValue == Int.MAX_VALUE) 0f else (scroll.maxValue - scroll.value).toFloat() }

fun Modifier.softEnds(ground: Color, list: LazyListState, size: Dp = 24.dp): Modifier = softEnds(
    ground, false, size,
    { if (list.firstVisibleItemIndex > 0) Float.MAX_VALUE else list.firstVisibleItemScrollOffset.toFloat() },
    {
        val now = list.layoutInfo
        val last = now.visibleItemsInfo.lastOrNull()
        if (last == null) 0f else if (last.index < now.totalItemsCount - 1) Float.MAX_VALUE else (last.offset + last.size + now.afterContentPadding - now.viewportEndOffset).toFloat()
    },
)

/**
 * What scrolls away in a small space runs out over [reach] at the edge it goes on beyond, whatever lies behind it.
 * [above] and [below] are how much there is on either side, in pixels. With nothing there it draws as if this was not here.
 */
fun Modifier.runsOut(reach: Dp, above: () -> Float, below: () -> Float): Modifier = drawWithCache {
    val far = reach.toPx()
    if (far <= 0f || size.height <= far * 2) return@drawWithCache onDrawWithContent { drawContent() }
    val bounds = Rect(Offset.Zero, size)
    val layer = Paint()
    val extent = size.copy(height = far)
    val end = Offset(0f, size.height - far)
    // DstOut erases a fraction of each pixel, so the gradients stay constant as the finger moves.
    val startBrush = Brush.verticalGradient(listOf(Color.Black, Color.Transparent), endY = far)
    val endBrush = Brush.verticalGradient(listOf(Color.Transparent, Color.Black), startY = end.y, endY = size.height)
    onDrawWithContent {
        val top = (above() / far).coerceIn(0f, 1f)
        val bottom = (below() / far).coerceIn(0f, 1f)
        if (top == 0f && bottom == 0f) return@onDrawWithContent drawContent()
        drawContext.canvas.saveLayer(bounds, layer)
        drawContent()
        if (top > 0f) drawRect(startBrush, size = extent, alpha = top, blendMode = BlendMode.DstOut)
        if (bottom > 0f) drawRect(endBrush, end, extent, alpha = bottom, blendMode = BlendMode.DstOut)
        drawContext.canvas.restore()
    }
}
