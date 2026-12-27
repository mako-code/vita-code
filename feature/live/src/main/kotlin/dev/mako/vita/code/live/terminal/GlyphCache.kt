package dev.mako.vita.code.live.terminal

import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.fonts.Font
import android.graphics.text.TextRunShaper
import kotlin.math.ceil
import kotlin.math.roundToInt

/** The typefaces a terminal is drawn with. [bold] is null when bold has to be faked. */
internal data class TerminalFont(val regular: Typeface, val bold: Typeface?)

/**
 * Where each character comes from in the font files. Finding that out is the slow part of drawing
 * text, so it happens once per character and never again while the size stays the same.
 */
internal class GlyphCache(val font: TerminalFont, textSize: Float) {
    class Glyphs(val fonts: Array<Font>, val ids: IntArray, val x: FloatArray, val y: FloatArray, val advance: Float)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { this.textSize = textSize }
    private val plain = arrayOfNulls<Glyphs>(256)
    private val others = HashMap<Int, Glyphs>()
    private val clusters = HashMap<String, Glyphs>()

    val textSize: Float = textSize
    val cellWidth: Int
    val cellHeight: Int
    val baseline: Float
    val stroke: Float = (textSize / 14f).coerceAtLeast(1f).roundToInt().toFloat()

    init {
        paint.typeface = font.regular
        val advance = paint.measureText("M")
        val metrics = paint.fontMetrics
        cellWidth = advance.roundToInt().coerceAtLeast(1)
        cellHeight = ceil((metrics.descent - metrics.ascent) * 1.06f).toInt().coerceAtLeast(1)
        baseline = ((cellHeight - (metrics.descent - metrics.ascent)) / 2 - metrics.ascent).roundToInt().toFloat()
    }

    fun of(code: Int, bold: Boolean): Glyphs {
        val key = code * 2 + if (bold) 1 else 0
        if (key < plain.size) return plain[key] ?: shape(String(Character.toChars(code)), bold).also { plain[key] = it }
        if (others.size > Limit) others.clear()
        return others.getOrPut(key) { shape(String(Character.toChars(code)), bold) }
    }

    fun of(cluster: String, bold: Boolean): Glyphs {
        if (clusters.size > Limit) clusters.clear()
        return clusters.getOrPut(if (bold) "$cluster\u0000" else cluster) { shape(cluster, bold) }
    }

    private fun shape(text: String, bold: Boolean): Glyphs {
        paint.typeface = if (bold) font.bold ?: font.regular else font.regular
        val shaped = TextRunShaper.shapeTextRun(text, 0, text.length, 0, text.length, 0f, 0f, false, paint)
        val count = shaped.glyphCount()
        return Glyphs(
            Array(count) { shaped.getFont(it) }, IntArray(count) { shaped.getGlyphId(it) },
            FloatArray(count) { shaped.getGlyphX(it) }, FloatArray(count) { shaped.getGlyphY(it) }, shaped.advance,
        )
    }

    private companion object {
        const val Limit = 4096
    }
}
