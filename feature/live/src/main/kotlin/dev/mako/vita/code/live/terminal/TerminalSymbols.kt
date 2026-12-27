package dev.mako.vita.code.live.terminal

import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import kotlin.math.floor

/**
 * Lines, blocks and prompt arrows, drawn to the exact edges of a cell. Taken from a font they would
 * leave gaps between rows.
 */
internal class TerminalSymbols(private val width: Int, private val height: Int, stroke: Float) {
    private val thin = stroke
    private val thick = stroke * 2
    private val fill = Paint()
    private val curve = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = stroke }
    private val solid = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val dots = DashPathEffect(floatArrayOf(stroke, stroke * 1.6f), 0f)
    private val dashes = DashPathEffect(floatArrayOf(stroke * 4, stroke * 2.4f), 0f)

    /** Returns false for a character that is a letter like any other. */
    fun draw(canvas: Canvas, code: Int, left: Float, color: Int): Boolean = when (code) {
        in 0x2500..0x257f -> box(canvas, code - 0x2500, left, color)
        in 0x2580..0x259f -> block(canvas, code, left, color)
        in 0xe0b0..0xe0b3 -> arrow(canvas, code, left, color)
        else -> false
    }

    /** Each entry holds the weight of the arm to the left, up, right and down: 0 none, 1 thin, 2 thick, 3 double. */
    private fun box(canvas: Canvas, index: Int, left: Float, color: Int): Boolean {
        if (index in 0x6d..0x70) {
            corner(canvas, index, left, color)
            return true
        }
        val arms = Arms[index]
        if (arms.isEmpty()) return false
        fill.color = color
        if ('3' in arms) {
            for (arm in 0..3) if (arms[arm] != '0') double(canvas, arms, arm, left)
            return true
        }
        fun size(arm: Int) = if (arms[arm] == '0') 0f else if (arms[arm] == '2') thick else thin
        val across = maxOf(size(0), size(2))
        val along = maxOf(size(1), size(3))
        val x = left + start(width, along.coerceAtLeast(thin))
        val y = start(height, across.coerceAtLeast(thin))
        val top = { arm: Int -> start(height, size(arm)) }
        val side = { arm: Int -> left + start(width, size(arm)) }
        if (size(0) > 0) canvas.drawRect(left, top(0), x + along.coerceAtLeast(thin), top(0) + size(0), fill)
        if (size(2) > 0) canvas.drawRect(x, top(2), left + width, top(2) + size(2), fill)
        if (size(1) > 0) canvas.drawRect(side(1), 0f, side(1) + size(1), y + across.coerceAtLeast(thin), fill)
        if (size(3) > 0) canvas.drawRect(side(3), y, side(3) + size(3), height.toFloat(), fill)
        return true
    }

    /** Where a line of [size] begins so that it lies in the middle of [room], on whole pixels. */
    private fun start(room: Int, size: Float): Float = floor((room - size) / 2)

    /** One arm of a box with double lines. Each line runs on until it meets the line it belongs to. */
    private fun double(canvas: Canvas, arms: String, arm: Int, left: Float) {
        val before = arms[if (arm % 2 == 0) 1 else 0]
        val after = arms[if (arm % 2 == 0) 3 else 2]
        val passes = arms[(arm + 2) % 4] != '0'
        val twice = arms[arm] == '3'
        for (line in if (twice) listOf(-1, 1) else listOf(0)) {
            val beside = if (line < 0) before else after
            val other = if (line < 0) after else before
            // How far the line goes past the middle, in widths of a line.
            val reach = when {
                twice && beside == '3' -> -1
                passes -> 1
                twice && beside == '0' && other == '3' -> 2
                twice -> 1
                before == '3' && after == '3' -> -1
                before == '3' || after == '3' -> 2
                else -> 1
            }
            val horizontal = arm % 2 == 0
            val x = left + start(width, thin)
            val y = start(height, thin)
            val at = (if (horizontal) y else x) + line * thin
            val middle = if (horizontal) x else y
            val near = if (arm < 2) (if (horizontal) left else 0f) else middle + thin - reach * thin
            val far = if (arm < 2) middle + reach * thin else (if (horizontal) left + width else height.toFloat())
            if (horizontal) canvas.drawRect(near, at, far, at + thin, fill) else canvas.drawRect(at, near, at + thin, far, fill)
        }
    }

    private fun corner(canvas: Canvas, index: Int, left: Float, color: Int) {
        curve.color = color
        val x = left + start(width, thin) + thin / 2
        val y = start(height, thin) + thin / 2
        val down = if (index == 0x6d || index == 0x6e) 1 else -1
        val right = if (index == 0x6d || index == 0x70) 1 else -1
        val radius = minOf(width, height) / 2f
        val bend = radius * 0.45f
        path.rewind()
        path.moveTo(x, if (down > 0) height.toFloat() else 0f)
        path.lineTo(x, y + down * radius)
        path.cubicTo(x, y + down * bend, x + right * bend, y, x + right * radius, y)
        path.lineTo(if (right > 0) left + width else left, y)
        canvas.drawPath(path, curve)
    }

    private fun block(canvas: Canvas, code: Int, left: Float, color: Int): Boolean {
        fill.color = color
        val right = left + width
        val low = height.toFloat()
        fun part(x0: Float, y0: Float, x1: Float, y1: Float) = canvas.drawRect(
            left + Math.round(x0 * width), Math.round(y0 * height).toFloat(), left + Math.round(x1 * width), Math.round(y1 * height).toFloat(), fill,
        )
        when (code) {
            0x2580 -> part(0f, 0f, 1f, 0.5f)
            in 0x2581..0x2588 -> part(0f, 1f - (code - 0x2580) / 8f, 1f, 1f)
            in 0x2589..0x258f -> part(0f, 0f, (0x2590 - code) / 8f, 1f)
            0x2590 -> part(0.5f, 0f, 1f, 1f)
            in 0x2591..0x2593 -> {
                fill.alpha = (code - 0x2590) * 64 * (color ushr 24) / 255
                canvas.drawRect(left, 0f, right, low, fill)
            }
            0x2594 -> part(0f, 0f, 1f, 0.125f)
            0x2595 -> part(0.875f, 0f, 1f, 1f)
            else -> {
                val quarters = Quarters[code - 0x2596]
                if (quarters and 1 != 0) part(0f, 0f, 0.5f, 0.5f)
                if (quarters and 2 != 0) part(0.5f, 0f, 1f, 0.5f)
                if (quarters and 4 != 0) part(0f, 0.5f, 0.5f, 1f)
                if (quarters and 8 != 0) part(0.5f, 0.5f, 1f, 1f)
            }
        }
        return true
    }

    private fun arrow(canvas: Canvas, code: Int, left: Float, color: Int): Boolean {
        val right = left + width
        val points = code == 0xe0b0 || code == 0xe0b1
        path.rewind()
        path.moveTo(if (points) left else right, 0f)
        path.lineTo(if (points) right else left, height / 2f)
        path.lineTo(if (points) left else right, height.toFloat())
        if (code == 0xe0b0 || code == 0xe0b2) {
            path.close()
            solid.color = color
            canvas.drawPath(path, solid)
        } else {
            curve.color = color
            canvas.drawPath(path, curve)
        }
        return true
    }

    /** Draws an underline of one of the five kinds programs can ask for. */
    fun underline(canvas: Canvas, kind: Int, left: Float, right: Float, y: Float, paint: Paint) {
        when (kind) {
            2 -> {
                canvas.drawLine(left, y - thin, right, y - thin, paint)
                canvas.drawLine(left, y + thin, right, y + thin, paint)
            }
            3 -> {
                val step = width / 2f
                path.rewind()
                path.moveTo(left, y)
                var x = left
                var up = true
                while (x < right) {
                    path.quadTo(x + step / 2, if (up) y - thin * 2 else y + thin * 2, x + step, y)
                    x += step
                    up = !up
                }
                canvas.save()
                canvas.clipRect(left, 0f, right, height + thin * 2)
                canvas.drawPath(path, paint)
                canvas.restore()
            }
            4, 5 -> {
                paint.pathEffect = if (kind == 4) dots else dashes
                path.rewind()
                path.moveTo(left, y)
                path.lineTo(right, y)
                canvas.drawPath(path, paint)
                paint.pathEffect = null
            }
            else -> canvas.drawLine(left, y, right, y, paint)
        }
    }

    private companion object {
        val Quarters = intArrayOf(4, 8, 1, 13, 9, 7, 11, 2, 6, 14)

        /** U+2500 to U+257F in order. Empty ones come from the font: dashes and diagonals. */
        val Arms: Array<String> = (
            "1010 2020 0101 0202 - - - - - - - - 0011 0021 0012 0022 " +
                "1001 2001 1002 2002 0110 0120 0210 0220 1100 2100 1200 2200 0111 0121 0211 0112 " +
                "0212 0221 0122 0222 1101 2101 1201 1102 1202 2201 2102 2202 1011 2011 1021 2021 " +
                "1012 2012 1022 2022 1110 2110 1120 2120 1210 2210 1220 2220 1111 2111 1121 2121 " +
                "1211 1112 1212 2211 1221 2112 1122 2221 2122 2212 1222 2222 - - - - " +
                "3030 0303 0031 0013 0033 3001 1003 3003 0130 0310 0330 3100 1300 3300 0131 0313 " +
                "0333 3101 1303 3303 3031 1013 3033 3130 1310 3330 3131 1313 3333 0000 0000 0000 " +
                "0000 - - - 1000 0100 0010 0001 2000 0200 0020 0002 1020 0102 2010 0201"
            ).split(' ').map { if (it == "-") "" else it }.toTypedArray()
    }
}
