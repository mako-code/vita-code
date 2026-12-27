package dev.mako.vita.code.live.terminal

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RenderNode
import android.graphics.fonts.Font
import java.util.IdentityHashMap

/**
 * Draws the rows of a frame. Each row is recorded once and then only moved, so scrolling and fast
 * output redraw the few rows that are new.
 */
internal class TerminalPainter(val glyphs: GlyphCache) {
    private val nodes = IdentityHashMap<TerminalRow, RenderNode>()
    private val spare = ArrayDeque<RenderNode>()
    private val fill = Paint()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply { textSize = glyphs.textSize }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = glyphs.stroke }
    private val symbols = TerminalSymbols(glyphs.cellWidth, glyphs.cellHeight, glyphs.stroke)
    private var last: TerminalFrame? = null

    private var ids = IntArray(256)
    private var positions = FloatArray(512)
    private var count = 0
    private var font: Font? = null

    fun draw(canvas: Canvas, frame: TerminalFrame) {
        if (frame !== last) {
            last = frame
            forgetAllBut(frame)
        }
        frame.lines.forEachIndexed { index, row ->
            val top = ((frame.firstRow + index) * glyphs.cellHeight).toFloat()
            if (canvas.quickReject(-1f, top - glyphs.cellHeight, 1f + row.cols * glyphs.cellWidth, top + 2 * glyphs.cellHeight)) return@forEachIndexed
            if (row.blank && !decorated(row)) return@forEachIndexed
            canvas.save()
            canvas.translate(0f, top)
            if (canvas.isHardwareAccelerated) canvas.drawRenderNode(node(row)) else record(canvas, row)
            canvas.restore()
        }
    }

    private fun decorated(row: TerminalRow) = (0 until row.cols).any { row.flags(it) and Decorated != 0 }

    private fun forgetAllBut(frame: TerminalFrame) {
        if (nodes.size <= frame.lines.size) return
        val shown = IdentityHashMap<TerminalRow, Unit>(frame.lines.size)
        frame.lines.forEach { shown[it] = Unit }
        val all = nodes.entries.iterator()
        while (all.hasNext()) {
            val entry = all.next()
            if (shown.containsKey(entry.key)) continue
            if (spare.size < 128) spare.addLast(entry.value)
            all.remove()
        }
    }

    private fun node(row: TerminalRow): RenderNode {
        nodes[row]?.let { if (it.hasDisplayList()) return it }
        val node = spare.removeLastOrNull() ?: RenderNode("row").apply { setClipToBounds(false) }
        val width = row.cols * glyphs.cellWidth
        node.setPosition(0, 0, width, glyphs.cellHeight)
        val canvas = node.beginRecording(width, glyphs.cellHeight)
        try {
            record(canvas, row)
        } finally {
            node.endRecording()
        }
        nodes[row] = node
        return node
    }

    private fun record(canvas: Canvas, row: TerminalRow) {
        val width = glyphs.cellWidth
        val height = glyphs.cellHeight.toFloat()
        var x = 0
        while (x < row.cols) {
            val color = row.background(x)
            var end = x + 1
            while (end < row.cols && row.background(end) == color) end++
            if (color != 0) {
                fill.color = color
                canvas.drawRect((x * width).toFloat(), 0f, (end * width).toFloat(), height, fill)
            }
            x = end
        }
        var style = -1
        var color = 0
        for (column in 0 until row.cols) {
            val flags = row.flags(column)
            if (flags and (TerminalRow.Skip or TerminalRow.Hidden) != 0) continue
            val code = row.char(column)
            if (code != 0 && code != ' '.code) {
                val nextStyle = flags and (TerminalRow.Bold or TerminalRow.Italic)
                val nextColor = row.foreground(column)
                if (nextStyle != style || nextColor != color) {
                    flush(canvas, style)
                    style = nextStyle
                    color = nextColor
                    ink.color = color
                    ink.textSkewX = if (style and TerminalRow.Italic != 0) -0.2f else 0f
                }
                val left = (column * width).toFloat()
                if (code < 0 || !symbols.draw(canvas, code, left, color)) {
                    val shaped = if (code < 0) glyphs.of(row.cluster(column).orEmpty(), style and TerminalRow.Bold != 0) else glyphs.of(code, style and TerminalRow.Bold != 0)
                    val span = if (flags and TerminalRow.Wide != 0) 2 * width else width
                    add(canvas, shaped, left + (span - shaped.advance) / 2, style)
                }
            }
        }
        flush(canvas, style)
        decorate(canvas, row)
    }

    private fun add(canvas: Canvas, shaped: GlyphCache.Glyphs, left: Float, style: Int) {
        for (i in shaped.ids.indices) {
            if (shaped.fonts[i] !== font && shaped.fonts[i] != font) {
                flush(canvas, style)
                font = shaped.fonts[i]
            }
            if (count == ids.size) {
                ids = ids.copyOf(count * 2)
                positions = positions.copyOf(count * 4)
            }
            ids[count] = shaped.ids[i]
            positions[count * 2] = left + shaped.x[i]
            positions[count * 2 + 1] = glyphs.baseline + shaped.y[i]
            count++
        }
    }

    private fun flush(canvas: Canvas, style: Int) {
        val from = font
        if (count > 0 && from != null) {
            canvas.drawGlyphs(ids, 0, positions, 0, count, from, ink)
            if (style and TerminalRow.Bold != 0 && glyphs.font.bold == null) {
                // A second pass a little to the side stands in for a bold cut the font does not have.
                val shift = glyphs.textSize / 28f
                for (i in 0 until count) positions[i * 2] += shift
                canvas.drawGlyphs(ids, 0, positions, 0, count, from, ink)
            }
        }
        count = 0
    }

    private fun decorate(canvas: Canvas, row: TerminalRow) {
        val width = glyphs.cellWidth
        var x = 0
        while (x < row.cols) {
            val flags = row.flags(x) and Decorated
            if (flags == 0) {
                x++
                continue
            }
            val underline = row.underline(x)
            val lineColor = if (underline != 0) row.underlineColor(x) else 0
            val color = row.foreground(x)
            var end = x + 1
            while (end < row.cols && row.flags(end) and Decorated == flags && row.foreground(end) == color && (underline == 0 || row.underlineColor(end) == lineColor)) end++
            val left = (x * width).toFloat()
            val right = (end * width).toFloat()
            if (flags and TerminalRow.Strike != 0) stroke(canvas, left, right, glyphs.baseline - glyphs.textSize * 0.28f, color)
            if (flags and TerminalRow.Overline != 0) stroke(canvas, left, right, glyphs.stroke, color)
            if (underline != 0) {
                line.color = lineColor
                symbols.underline(canvas, underline, left, right, minOf(glyphs.baseline + glyphs.textSize * 0.16f, glyphs.cellHeight - glyphs.stroke), line)
            } else if (flags and TerminalRow.Link != 0) {
                line.color = color
                symbols.underline(canvas, Dotted, left, right, minOf(glyphs.baseline + glyphs.textSize * 0.16f, glyphs.cellHeight - glyphs.stroke), line)
            }
            x = end
        }
    }

    private fun stroke(canvas: Canvas, left: Float, right: Float, y: Float, color: Int) {
        line.color = color
        canvas.drawLine(left, y, right, y, line)
    }

    /** Draws one letter again in [color], for a cursor that covers it. */
    fun drawLetter(canvas: Canvas, row: TerminalRow, x: Int, top: Float, color: Int) {
        val code = row.char(x)
        if (code == 0 || code == ' '.code || row.flags(x) and TerminalRow.Hidden != 0) return
        canvas.save()
        canvas.translate(0f, top)
        ink.color = color
        val style = row.flags(x) and (TerminalRow.Bold or TerminalRow.Italic)
        ink.textSkewX = if (style and TerminalRow.Italic != 0) -0.2f else 0f
        val left = (x * glyphs.cellWidth).toFloat()
        if (code < 0 || !symbols.draw(canvas, code, left, color)) {
            val shaped = if (code < 0) glyphs.of(row.cluster(x).orEmpty(), style and 1 != 0) else glyphs.of(code, style and 1 != 0)
            val span = if (row.flags(x) and TerminalRow.Wide != 0) 2 * glyphs.cellWidth else glyphs.cellWidth
            add(canvas, shaped, left + (span - shaped.advance) / 2, style)
            flush(canvas, style)
        }
        canvas.restore()
    }

    fun drawText(canvas: Canvas, text: String, x: Float, top: Float, color: Int): Float {
        ink.color = color
        ink.textSkewX = 0f
        ink.typeface = glyphs.font.regular
        canvas.drawText(text, x, top + glyphs.baseline, ink)
        return ink.measureText(text)
    }

    private companion object {
        const val Dotted = 4
        const val Decorated = (7 shl TerminalRow.UnderlineShift) or TerminalRow.Strike or TerminalRow.Overline or TerminalRow.Link
    }
}
