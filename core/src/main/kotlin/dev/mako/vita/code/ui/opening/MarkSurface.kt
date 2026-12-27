package dev.mako.vita.code.ui.opening

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import dev.mako.vita.code.ui.strand.smooth
import kotlin.math.hypot

/**
 * The mark as full surfaces, one for each of its threads. Put together of the parts that become the wave it would depend on
 * how a renderer smooths their edges whether the ground shows between them. Where two threads are one, the surfaces lie over
 * one another, so that no way of drawing an edge leaves a line there.
 */
internal class MarkSurface(private val columns: Int) {
    val places = FloatArray(MarkShape.Threads * columns * Rows * 2)
    val shades = IntArray(MarkShape.Threads * columns * Rows)
    private val order = ShortArray(MarkShape.Threads * (columns - 1) * (Rows - 1) * 6)
    private val paint = Paint().apply { isAntiAlias = false; blendMode = BlendMode.SRC_OVER }
    private var at = 0

    init {
        var i = 0
        for (thread in 0 until MarkShape.Threads) for (column in 0 until columns - 1) for (row in 0 until Rows - 1) {
            val a = (thread * columns + column) * Rows + row
            for (corner in intArrayOf(a, a + 1, a + Rows, a + 1, a + Rows + 1, a + Rows)) order[i++] = corner.toShort()
        }
    }

    fun begin() { at = 0 }

    /** The two edges in the next column. One that is [shared] with the next thread lies over that, and one with air beside it is a soft pixel. */
    fun put(lowX: Float, lowY: Float, highX: Float, highY: Float, sharedLow: Boolean, sharedHigh: Boolean, low: Int, high: Int, light: Float) {
        val long = hypot(highX - lowX, highY - lowY).coerceAtLeast(0.01f)
        val nx = (highX - lowX) / long
        val ny = (highY - lowY) / long
        val soft = minOf(0.5f, long / 2)
        // Where the ends are see-through, what lies there twice would show.
        val over = Over * smooth((light - 0.8f) / 0.2f)
        corner(lowX, lowY, nx, ny, if (sharedLow) -over else -soft, low, if (sharedLow) light else 0f)
        corner(lowX, lowY, nx, ny, if (sharedLow) 0f else soft, low, light)
        corner(highX, highY, nx, ny, if (sharedHigh) 0f else -soft, high, light)
        corner(highX, highY, nx, ny, if (sharedHigh) over else soft, high, if (sharedHigh) light else 0f)
    }

    private fun corner(x: Float, y: Float, nx: Float, ny: Float, off: Float, shade: Int, light: Float) {
        places[at * 2] = x + nx * off
        places[at * 2 + 1] = y + ny * off
        shades[at++] = ((light * 255f + 0.5f).toInt() shl 24) or (shade and 0xFFFFFF)
    }

    /** [seen] from 0 to 1, as one picture, so that what lies over one another does not show. */
    fun draw(canvas: Canvas, seen: Float) {
        val layer = seen < 0.999f
        if (layer) {
            var left = Float.MAX_VALUE; var top = Float.MAX_VALUE; var right = -Float.MAX_VALUE; var bottom = -Float.MAX_VALUE
            for (i in shades.indices) {
                left = minOf(left, places[i * 2]); right = maxOf(right, places[i * 2])
                top = minOf(top, places[i * 2 + 1]); bottom = maxOf(bottom, places[i * 2 + 1])
            }
            canvas.saveLayerAlpha(left - 2, top - 2, right + 2, bottom + 2, (seen * 255f + 0.5f).toInt())
        }
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, places.size, places, 0, null, 0, shades, 0, order, 0, order.size, paint)
        if (layer) canvas.restore()
    }

    companion object {
        const val Rows = 4

        /** So many pixels one lies over the other on each side. Any renderer smooths an edge over less than that. */
        const val Over = 1.5f
    }
}
