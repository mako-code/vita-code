package dev.mako.vita.code.ui.light

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.strand.WavePose

/** Strips of [columns] by [rows] corners that carry their own color and go to the renderer in one call. Made once, filled anew for every frame. */
class Strips(private val strips: Int, private val columns: Int, private val rows: Int) {
    private val vertices = FloatArray(strips * columns * rows * 2)
    private val shades = IntArray(strips * columns * rows)
    private val order = ShortArray(strips * (columns - 1) * (rows - 1) * 6)
    private val paint = Paint()
    private var at = 0

    init {
        check(shades.size <= 65_536)
        var i = 0
        for (strip in 0 until strips) for (column in 0 until columns - 1) for (row in 0 until rows - 1) {
            val a = (strip * columns + column) * rows + row
            val b = a + rows
            order[i++] = a.toShort(); order[i++] = (a + 1).toShort(); order[i++] = b.toShort()
            order[i++] = (a + 1).toShort(); order[i++] = (b + 1).toShort(); order[i++] = b.toShort()
        }
    }

    fun begin() { at = 0 }

    fun put(x: Float, y: Float, red: Float, green: Float, blue: Float, alpha: Float) {
        vertices[at * 2] = x
        vertices[at * 2 + 1] = y
        shades[at++] = (part(alpha) shl 24) or (part(red) shl 16) or (part(green) shl 8) or part(blue)
    }

    private fun part(value: Float) = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    /** Light adds up on a dark ground and lies there like ink on a light one. */
    fun draw(canvas: Canvas, dark: Boolean) {
        paint.blendMode = if (dark) BlendMode.PLUS else BlendMode.SRC_OVER
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, at * 2, vertices, 0, null, 0, shades, 0, order, 0, at / (columns * rows) * (columns - 1) * (rows - 1) * 6, paint)
    }
}

/** One color that is mixed again and again without making a new one. */
class Dye {
    var red = 0f
    var green = 0f
    var blue = 0f

    fun set(color: Color) { red = color.red; green = color.green; blue = color.blue }

    fun toward(color: Color, share: Float) {
        red = mix(red, color.red, share)
        green = mix(green, color.green, share)
        blue = mix(blue, color.blue, share)
    }

    /** The color at [along] of [Steps] colors in [table], three numbers each. */
    fun toward(table: FloatArray, along: Float, share: Float) {
        val place = along.coerceIn(0f, 1f) * (Steps - 1)
        val step = place.toInt().coerceAtMost(Steps - 2)
        val over = place - step
        red = mix(red, mix(table[step * 3], table[step * 3 + 3], over), share)
        green = mix(green, mix(table[step * 3 + 1], table[step * 3 + 4], over), share)
        blue = mix(blue, mix(table[step * 3 + 2], table[step * 3 + 5], over), share)
    }

    companion object { const val Steps = WavePose.Steps }
}
