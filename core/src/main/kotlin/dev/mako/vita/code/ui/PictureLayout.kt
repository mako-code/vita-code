package dev.mako.vita.code.ui

import androidx.compose.runtime.Immutable
import kotlin.math.ln

/** Where one picture goes, in the units of the whole, and which of its corners are corners of the whole. */
@Immutable
data class PictureTile(
    val left: Float, val top: Float, val width: Float, val height: Float,
    val topStart: Boolean = true, val topEnd: Boolean = true, val bottomStart: Boolean = true, val bottomEnd: Boolean = true,
) {
    fun toward(other: PictureTile, part: Float) = other.copy(
        left = left + (other.left - left) * part, top = top + (other.top - top) * part, width = width + (other.width - width) * part, height = height + (other.height - height) * part,
    )
}

/** The places of the pictures that are shown, and how many more are only counted on the last one. */
@Immutable
data class PictureTiles(val width: Float, val height: Float, val tiles: List<PictureTile>, val more: Int = 0)

private const val MostTiles = 6
private const val MostInRow = 4

/** Before a picture is known it is taken to be this wide for its height. */
private const val Usual = 4f / 3f

/**
 * Lays out pictures [room] wide with [gap] between them. Each keeps its own proportions, which [shapes]
 * gives as width by height, or null while they are unknown. One picture is as wide as there is room,
 * two stand beside each other, and more stand in rows whose pictures are equally tall. Which rows is
 * decided by how close they come to a height that is good to look at. No row is taller than [tallest]:
 * phone screenshots stay whole and the row gets narrower instead.
 *
 * @param widest the natural width of a single picture, past which it would only get blurred.
 */
fun pictureTiles(shapes: List<Float?>, room: Float, gap: Float, tallest: Float, widest: Float = Float.MAX_VALUE): PictureTiles {
    if (shapes.isEmpty() || room <= 0f) return PictureTiles(0f, 0f, emptyList())
    // A panorama or a very long page is cut at its ends, so that its neighbours keep some room.
    val sides = shapes.take(MostTiles).map { shape -> (shape?.takeIf { it > 0f && it.isFinite() } ?: Usual).coerceIn(0.4f, 2.6f) }
    if (shapes.size == 1) {
        val own = shapes[0]?.takeIf { it > 0f && it.isFinite() }?.coerceIn(0.2f, 6f) ?: Usual
        val width = minOf(room, widest, tallest * own).coerceAtLeast(minOf(48f, room))
        val height = (width / own).coerceIn(48f, maxOf(48f, tallest))
        return PictureTiles(width, height, listOf(PictureTile(0f, 0f, width, height)))
    }
    fun height(from: Int, count: Int): Float = (room - gap * (count - 1)) / sides.subList(from, from + count).fold(0f) { sum, side -> sum + side }
    val rows = if (sides.size == 2) listOf(2) else ways(sides.size).minBy { way ->
        var from = 0
        var cost = way.size * 0.35
        var total = gap * (way.size - 1)
        for (count in way) {
            val full = height(from, count)
            val shown = minOf(full, tallest)
            val off = ln(shown / (room * 0.62f)).toDouble()
            cost += off * off + if (full > shown) ln(full / shown).toDouble() else 0.0
            total += shown
            from += count
        }
        cost + ((total / room - 1.25) * 2).coerceAtLeast(0.0)
    }
    val tiles = ArrayList<PictureTile>(sides.size)
    var top = 0f
    var widestRow = 0f
    var from = 0
    rows.forEachIndexed { row, count ->
        val full = height(from, count)
        val tall = minOf(full, tallest)
        var left = 0f
        repeat(count) { at ->
            // The last one ends exactly where the row does, whatever the rounding before it.
            val width = if (at == count - 1 && full <= tallest) room - left else sides[from + at] * tall
            tiles += PictureTile(left, top, width, tall, row == 0 && at == 0, row == 0 && at == count - 1, row == rows.lastIndex && at == 0, row == rows.lastIndex && at == count - 1)
            left += width + gap
        }
        widestRow = maxOf(widestRow, left - gap)
        top += tall + gap
        from += count
    }
    return PictureTiles(widestRow, top - gap, tiles, shapes.size - tiles.size)
}

/** Every way to put [count] pictures into rows, in their order. */
private fun ways(count: Int): List<List<Int>> = if (count == 0) listOf(emptyList()) else (1..minOf(count, MostInRow)).flatMap { first -> ways(count - first).map { listOf(first) + it } }
