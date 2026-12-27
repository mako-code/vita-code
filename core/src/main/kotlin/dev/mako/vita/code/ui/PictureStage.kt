package dev.mako.vita.code.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt

private val Outer = 20.dp
private val Inner = 6.dp
private val Gap = 6.dp

/** Longer than this and something was on screen, so what changes now has to move and not jump. */
private const val SeenMs = 150L

/**
 * Pictures that belong together, one or many, each in its own proportions. They have their places from
 * the first frame when [shapes] are known. One that turns out otherwise makes room gently.
 *
 * @param widest the natural width of a single picture.
 * @param limit past which the whole does not grow on a wide screen.
 * @param tile draws one picture into all of its place. It gets the shape to clip to, and how many more
 *   pictures there are than are shown, which is 0 for all but the last.
 */
@Composable
fun PictureStage(
    shapes: List<Float?>,
    modifier: Modifier = Modifier,
    widest: Dp = Dp.Infinity,
    limit: Dp = 480.dp,
    tallest: Dp = 440.dp,
    alignment: Alignment.Horizontal = Alignment.Start,
    tile: @Composable (index: Int, more: Int, shape: Shape) -> Unit,
) {
    // Which corners are round and what is counted does not depend on the width, so any will do here.
    val outline = remember(shapes) { pictureTiles(shapes, 360f, Gap.value, tallest.value) }
    val born = remember { System.nanoTime() }
    var before by remember { mutableStateOf<List<Float?>?>(null) }
    var current by remember { mutableStateOf(shapes) }
    val moved = remember { Animatable(1f) }
    if (current != shapes) {
        before = if (current.size == shapes.size && System.nanoTime() - born > SeenMs * 1_000_000) current else null
        current = shapes
    }
    LaunchedEffect(shapes) {
        if (before == null) return@LaunchedEffect
        moved.snapTo(0f)
        moved.animateTo(1f, Springs.settle())
        before = null
    }
    Layout(
        {
            outline.tiles.forEachIndexed { index, place ->
                val shape = remember(place.topStart, place.topEnd, place.bottomStart, place.bottomEnd) {
                    fun of(corner: Boolean) = if (corner) Outer else Inner
                    RoundedCornerShape(of(place.topStart), of(place.topEnd), of(place.bottomEnd), of(place.bottomStart))
                }
                Box { tile(index, if (index == outline.tiles.lastIndex) outline.more else 0, shape) }
            }
        },
        modifier.fillMaxWidth(),
    ) { measurables, constraints ->
        val room = minOf(if (constraints.hasBoundedWidth) constraints.maxWidth.toFloat() else Float.MAX_VALUE, limit.toPx())
        fun tiles(of: List<Float?>) = pictureTiles(of, room, Gap.toPx(), tallest.toPx(), if (widest == Dp.Infinity) Float.MAX_VALUE else widest.toPx())
        val goal = tiles(shapes)
        val part = moved.value
        val old = before?.takeIf { part < 1f || !moved.isRunning }?.let(::tiles)?.takeIf { it.tiles.size == goal.tiles.size }
        // Until the movement has begun, everything still stands where it stood.
        val done = if (old != null && part == 1f) 0f else part
        val shown = if (old == null) goal else PictureTiles(
            old.width + (goal.width - old.width) * done, old.height + (goal.height - old.height) * done, goal.tiles.mapIndexed { index, place -> old.tiles[index].toward(place, done) },
        )
        val placed = measurables.mapIndexed { index, inner ->
            val place = shown.tiles.getOrNull(index)
            inner.measure(if (place == null) Constraints.fixed(0, 0) else Constraints.fixed(place.width.roundToInt().coerceAtLeast(0), place.height.roundToInt().coerceAtLeast(0)))
        }
        val width = constraints.constrainWidth(if (constraints.hasBoundedWidth) constraints.maxWidth else shown.width.roundToInt())
        layout(width, constraints.constrainHeight(shown.height.roundToInt())) {
            val start = alignment.align(shown.width.roundToInt(), width, layoutDirection)
            placed.forEachIndexed { index, inner -> shown.tiles.getOrNull(index)?.let { inner.place(start + it.left.roundToInt(), it.top.roundToInt()) } }
        }
    }
}

/** The shape of a picture for [PictureStage]. */
fun shapeOf(size: IntSize?): Float? = size?.takeIf { it.width > 0 && it.height > 0 }?.let { it.width.toFloat() / it.height }

/**
 * What stands in the place of a picture until it is there: the picture out of focus when it was seen
 * before, else nothing at first and then a quiet surface.
 */
@Composable
fun PictureGround(look: PictureLook?, shape: Shape, modifier: Modifier = Modifier) {
    if (look != null) {
        val blur = remember(look) { look.blur.asImageBitmap() }
        Box(modifier.fillMaxSize().clip(shape).drawBehind { drawImage(blur, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium) })
    } else {
        val raised = Vita.colors.raised
        val there = remember { Animatable(0f) }
        LaunchedEffect(Unit) { there.animateTo(1f, tween(260, delayMillis = SeenMs.toInt())) }
        Box(modifier.fillMaxSize().clip(shape).drawBehind { drawRect(raised, alpha = there.value) })
    }
}
