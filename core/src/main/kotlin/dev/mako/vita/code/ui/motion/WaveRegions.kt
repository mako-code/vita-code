package dev.mako.vita.code.ui.motion

import androidx.compose.ui.unit.IntRect
import kotlin.math.ceil

private val Drifter.bounds: IntRect
    get() {
        val at = checkNotNull(held)
        return IntRect(at.x - reach, at.y - reach, at.x + ceil(at.size.width).toInt() + reach, at.y + ceil(at.size.height).toInt() + reach)
    }

internal class WaveRegion(val bounds: IntRect, val elements: List<Drifter>, val buffer: IntRect)

internal fun separateWaves(all: List<Drifter>, width: Int, height: Int): List<WaveRegion> {
    val areas = all.map { it.bounds }
    var top = 0
    return waveRegions(areas, width, height).map { area ->
        // Keep the dither pattern in screen coordinates when the two strips share a buffer.
        val x = area.left and 7
        val y = top + ((area.top - top) and 7)
        val buffer = IntRect(x, y, x + area.width, y + area.height)
        top = buffer.bottom
        WaveRegion(area, all.filterIndexed { index, _ -> area.overlaps(areas[index]) }, buffer)
    }
}

/**
 * A small animated sign in the composer can be thousands of pixels below the
 * header. Split the drawing into two layers sharing one buffer only when the gap
 * spans at least half of the picture and costs at least a MiB per RGBA buffer.
 * Keep reflections and overlapping elements on the same layer.
 * Calculated once when the window hands off, never on an animation frame.
 */
internal fun waveRegions(areas: List<IntRect>, width: Int, height: Int): List<IntRect> {
    val window = IntRect(0, 0, width, height)
    val visible = areas.map { it.intersect(window) }.filterNot { it.isEmpty }.sortedBy { it.top }
    if (visible.isEmpty()) return emptyList()
    fun bounds(parts: List<IntRect>) = IntRect(
        parts.minOf { it.left }, parts.first().top, parts.maxOf { it.right }, parts.maxOf { it.bottom },
    )
    val full = bounds(visible)
    var end = full.top
    var gap = 0
    var split = 0
    for ((index, part) in visible.withIndex()) {
        if (part.top - end > gap) {
            gap = part.top - end
            split = index
        }
        end = maxOf(end, part.bottom)
    }
    return if (gap * 2 < full.height || gap.toLong() * full.width < 256 * 1024) listOf(full)
    else listOf(bounds(visible.subList(0, split)), bounds(visible.subList(split, visible.size)))
}
