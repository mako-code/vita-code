package dev.mako.vita.code.ui.opening

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.strand.smooth
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Where the mark stands on the screen: a point of its drawing times [unit], and then moved. */
internal class Stands(val unit: Float, val left: Float, val top: Float)

/**
 * Draws the mark on its way to a wave with the corners of that wave, each of which goes along with its line. All of the
 * way there is nothing left to do, so what is drawn then is the wave itself.
 */
internal class Unfold(val turning: Turning) {
    private val ribbon = Ribbon()
    private val waveX = FloatArray(Columns)
    private val waveY = FloatArray(Columns)
    private val axis = FloatArray(Columns)
    private val glowX = FloatArray(Columns)
    private val glowY = FloatArray(Columns)

    /** Of every corner of a thread how far it is from its line in the wave, and its color there. */
    private val rows = FloatArray(Threads.Many * Columns * Rows)
    private val tints = IntArray(Threads.Many * Columns * Rows)

    /** Where the line of each thread runs now, which way is across it, and how far it reaches to both sides as a part of the mark. */
    private val x = FloatArray(Threads.Many * Columns)
    private val y = FloatArray(Threads.Many * Columns)
    private val along = FloatArray(Threads.Many * Columns)
    private val nx = FloatArray(Threads.Many * Columns)
    private val ny = FloatArray(Threads.Many * Columns)
    private val low = FloatArray(Threads.Many * Columns)
    private val high = FloatArray(Threads.Many * Columns)

    /** Its two edges as points beside its line. Neighbors share theirs to the point. */
    private val lowX = FloatArray(Threads.Many * Columns)
    private val lowY = FloatArray(Threads.Many * Columns)
    private val highX = FloatArray(Threads.Many * Columns)
    private val highY = FloatArray(Threads.Many * Columns)

    /** How soft its two edges are. Where two parts meet that is the same for both. */
    private val softLow = FloatArray(Threads.Many * Columns)
    private val softHigh = FloatArray(Threads.Many * Columns)
    private val sharesLow = BooleanArray(Threads.Many * Columns)
    private val sharesHigh = BooleanArray(Threads.Many * Columns)
    private val body = FloatArray(Columns * Ribbon.BodyRows)

    /** So much of the air between two threads of the mark is seen, for each part that begins one. */
    private val airs = FloatArray(Threads.Many * Columns)

    /** What the surface leaves open of it, beyond what the parts do. */
    private val slits = FloatArray(Threads.Many * Columns)
    private val surface = MarkSurface(Columns)
    private val glows = IntArray(Columns * Ribbon.BodyRows)

    private fun corner(thread: Int, i: Int, row: Int) = Columns * Ribbon.BodyRows + (thread * Columns + i) * Rows + row

    /**
     * On a [canvas] that begins where the wave will lie, whose picture is on [stage] as [pose] has it. The mark is [open]
     * from 0 to 1, and the wave still [lies] so many pixels away from its place. [dust] and [light] say how much of its
     * particles and of all of it is seen.
     */
    fun draw(canvas: Canvas, pose: WavePose, stage: StrandStage, mark: Stands, open: Float, lies: Float, dust: Float, light: Float) = ribbon.bend(canvas, pose, stage) {
        val at = ribbon.places
        val shades = ribbon.colors
        for (v in 0 until ribbon.size) at[v * 2 + 1] += lies
        if (open < 1f) {
            for (c in 0 until Columns) {
                val i = if (stage.mirrored) Columns - 1 - c else c
                waveX[c] = at[corner(0, i, Heart) * 2]
                axis[c] = ribbon.crestNow[i] + lies
            }
            turning.wave(waveX, axis)
            glowX.fill(0f)
            glowY.fill(0f)
            for (thread in 0 until Threads.Many) line(thread, stage, mark, open)
            for (slot in 0 until Threads.Many) reach(slot)
            for (slot in 1 until Threads.Many) meet(slot, open, stage.dp * mix(0.1f, Hair, smooth(open * 60f)))
            settle()
            val solid = solid(open)
            // Light adds up, so there the threads only give what the surface has given up. Ink lies on ink, and has to be there sooner.
            val weight = if (stage.dark) 1f - solid else 1f - solid * solid * solid * solid
            for (thread in 0 until Threads.Many) strip(thread, stage, open, weight)
            if (solid > 0f) {
                fill(stage.dark, open)
                surface.draw(canvas, solid * light)
            }
            glow(stage, open)
        }
        val first = Columns * (Ribbon.BodyRows + Threads.Many * Rows)
        // The grain takes a little of every color, and here there is none.
        for (v in 0 until ribbon.size) shades[v] = dim(shades[v], light * if (v >= first) dust else 1f)
    }

    /**
     * The same mark on its way to an upright [line] in the color [ink] instead: its threads straighten in the same way and
     * lie beside each other in the end, where they are that line. [dp] is the density.
     */
    fun gather(canvas: Canvas, mark: Stands, line: Rect, ink: Color, open: Float, dp: Float, dark: Boolean) {
        for (c in 0 until Columns) { waveX[c] = line.center.x; axis[c] = line.top + line.height * c / (Columns - 1f) }
        turning.wave(waveX, axis)
        // They keep the order in which they come down on the left.
        val side = if (turning.edgeX(0, 0) < turning.edgeX(0, Turning.Edges - 1)) 1f else -1f
        axis.copyInto(waveY)
        for ((slot, thread) in turning.order.withIndex()) {
            waveX.fill(line.center.x + side * line.width * ((slot + 0.5f) / Threads.Many - 0.5f))
            run(thread, mark, open)
        }
        for (slot in 0 until Threads.Many) reach(slot)
        for (slot in 1 until Threads.Many) meet(slot, 0f, dp * mix(0.1f, Hair, smooth(open * 60f)), 0f)
        // The two are the same by then but for the corners, and one of them is always there as a whole.
        val whole = min(2f * smooth((open - 0.97f) / 0.03f), 1f)
        if (open < 1f) {
            fill(dark, open, ink, smooth((open - 0.3f) / 0.6f))
            surface.draw(canvas, min(2f - 2f * smooth((open - 0.97f) / 0.03f), 1f))
        }
        if (whole > 0f) {
            plain.color = blend(0, ink, 1f)
            plain.alpha = (255 * whole + 0.5f).toInt()
            canvas.drawRoundRect(line.left, line.top, line.right, line.bottom, line.width / 2.6f, line.width / 2.6f, plain)
        }
    }

    private val plain = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Learns what the wave has made of [thread], and finds where its line runs now and what is across it. */
    private fun line(thread: Int, stage: StrandStage, mark: Stands, open: Float) {
        val at = ribbon.places
        val first = thread * Columns
        for (c in 0 until Columns) {
            val i = if (stage.mirrored) Columns - 1 - c else c
            val heart = at[corner(thread, i, Heart) * 2 + 1]
            waveY[c] = heart
            for (row in 0 until Rows) corner(thread, i, row).let { rows[(first + c) * Rows + row] = at[it * 2 + 1] - heart; tints[(first + c) * Rows + row] = ribbon.colors[it] }
        }
        run(thread, mark, open)
    }

    private fun run(thread: Int, mark: Stands, open: Float) {
        val first = thread * Columns
        turning.lay(thread, open, mark.unit, mark.left, mark.top, waveX, waveY)
        turning.x.copyInto(x, first)
        turning.y.copyInto(y, first)
        turning.along.copyInto(along, first)
        val inner = turning.strand[thread] * 2
        val turns = smooth(open * 8f)
        for (c in 0 until Columns) {
            glowX[c] += turning.x[c] / Threads.Many
            glowY[c] += turning.y[c] / Threads.Many
            val wx = turning.edgeX(c, inner + 1) - turning.edgeX(c, inner)
            val wy = turning.edgeY(c, inner + 1) - turning.edgeY(c, inner)
            val across = hypot(wx, wy).coerceAtLeast(0.001f)
            // Columns lie close where a gap ends, and over so short a way a direction says nothing.
            var a = first + c
            while (a > first && along[first + c] - along[a] < 0.025f) a--
            var b = first + c
            while (b < first + Columns - 1 && along[b] - along[first + c] < 0.025f) b++
            val far = hypot(x[b] - x[a], y[b] - y[a]).coerceAtLeast(0.01f)
            // At first across is as the mark is cut, and then as the line runs.
            nx[first + c] = mix(wx / across, -(y[b] - y[a]) / far, turns)
            ny[first + c] = mix(wy / across, (x[b] - x[a]) / far, turns)
        }
    }

    /** Each part of a thread of the mark reaches half way to the next, so that together they have neither a gap nor anything twice. */
    private fun reach(slot: Int) {
        val thread = turning.order[slot]
        val before = turning.order.getOrNull(slot - 1)?.takeIf { turning.strand[it] == turning.strand[thread] }
        val after = turning.order.getOrNull(slot + 1)?.takeIf { turning.strand[it] == turning.strand[thread] }
        for (c in 0 until Columns) {
            val i = thread * Columns + c
            val from = before?.let { it * Columns + c }
            val to = after?.let { it * Columns + c }
            // The outermost ones are as wide to the outside as to the inside.
            lowX[i] = if (from != null) (x[from] - x[i]) / 2 else (x[i] - x[to!!]) / 2
            lowY[i] = if (from != null) (y[from] - y[i]) / 2 else (y[i] - y[to!!]) / 2
            highX[i] = if (to != null) (x[to] - x[i]) / 2 else -lowX[i]
            highY[i] = if (to != null) (y[to] - y[i]) / 2 else -lowY[i]
        }
    }

    /**
     * Where two threads of the mark have become one they share their edge as well. They come apart as a zip opens, from the
     * tip of the cut to the end, and what would be no more than a [hair] of air closes.
     */
    private fun meet(slot: Int, open: Float, hair: Float, slit: Float = Slit) {
        val inner = turning.order[slot - 1]
        val outer = turning.order[slot]
        val same = turning.strand[inner] == turning.strand[outer]
        val tapers = Tapers * mix(0.3f, 1f, smooth(open / 0.15f))
        val zip = if (same) 0f else turning.tips[turning.strand[inner]].let { it + (1f + Tapers - it) * smooth(open / Zips) }
        // The first part of the thread that ends here, and the last one of the thread that begins.
        val first = turning.order.first { turning.strand[it] == turning.strand[inner] } * Columns
        val last = turning.order.last { turning.strand[it] == turning.strand[outer] } * Columns
        for (c in 0 until Columns) {
            val i = inner * Columns + c
            val k = outer * Columns + c
            var near = same
            if (!same) {
                val dx = x[k] + lowX[k] - x[i] - highX[i]
                val dy = y[k] + lowY[k] - y[i] - highY[i]
                val air = dx * nx[i] + dy * ny[i]
                val closes = if (air <= 0f) 1f else max(1f - smooth(air / hair), smooth((along[i] - zip) / tapers))
                near = closes > 0.999f
                // The threads run close together towards the end, and there the cut takes its share of them.
                val wide = min(hypot(x[i] - x[first + c], y[i] - y[first + c]), hypot(x[last + c] - x[k], y[last + c] - y[k]))
                airs[k] = max(if (near) 0f else air * (1f - closes), slit * wide * smooth((zip - along[i]) / tapers))
                slits[k] = airs[k] - if (near) 0f else air * (1f - closes)
                highX[i] += dx * closes / 2; highY[i] += dy * closes / 2
                lowX[k] -= dx * closes / 2; lowY[k] -= dy * closes / 2
            }
            sharesHigh[i] = near
            sharesLow[k] = near
        }
    }

    /** What the edges are across each line, and how soft they may be. */
    private fun settle() {
        for (i in low.indices) {
            low[i] = min(lowX[i] * nx[i] + lowY[i] * ny[i], 0f)
            high[i] = max(highX[i] * nx[i] + highY[i] * ny[i], 0f)
        }
        for ((slot, thread) in turning.order.withIndex()) for (c in 0 until Columns) {
            val i = thread * Columns + c
            val part = high[i] - low[i]
            fun with(other: Int?) = other?.let { (part + high[it * Columns + c] - low[it * Columns + c]) / 4 } ?: (part / 2)
            softLow[i] = if (sharesLow[i]) with(turning.order.getOrNull(slot - 1)) else part / 2
            softHigh[i] = if (sharesHigh[i]) with(turning.order.getOrNull(slot + 1)) else part / 2
        }
    }

    /** The mark as one surface for each of its threads, whose edges are those of the parts that lie there. */
    private fun fill(dark: Boolean, open: Float, ink: Color = Color.Unspecified, inked: Float = 0f) {
        fun shade(c: Int, edge: Int) = markTone(turning.edgeX(c, edge), 1f, dark, 0f).let { if (inked > 0f) blend(it, ink, inked) else it }
        surface.begin()
        val runs = Ends(open)
        for (strand in 0 until MarkShape.Threads) {
            val inner = turning.order.first { turning.strand[it] == strand } * Columns
            val outer = turning.order.last { turning.strand[it] == strand } * Columns
            val next = turning.order.firstOrNull { turning.strand[it] == strand + 1 }?.let { it * Columns }
            for (c in 0 until Columns) {
                val i = inner + c
                val k = outer + c
                val before = slits[i] / 2
                val after = if (next == null) 0f else slits[next + c] / 2
                surface.put(
                    x[i] + lowX[i] + nx[i] * before, y[i] + lowY[i] + ny[i] * before, x[k] + highX[k] - nx[k] * after, y[k] + highY[k] - ny[k] * after,
                    sharesLow[i] && before < 0.05f, sharesHigh[k] && after < 0.05f,
                    shade(c, strand * 2), shade(c, strand * 2 + 1), runs.at(along[i]),
                )
            }
        }
    }

    private fun strip(thread: Int, stage: StrandStage, open: Float, weight: Float) {
        val at = ribbon.places
        val shades = ribbon.colors
        val first = thread * Columns
        val inner = turning.strand[thread] * 2
        val begins = turning.begins[thread]
        val to = turning.ends[thread]
        val lines = smooth((open - 0.1f) / 0.66f)
        val melts = smooth(open / 0.2f)
        val lands = smooth((open - 0.8f) / 0.2f)
        val exact = 1f - smooth(open / 0.3f)
        // Light adds up to a whole over a shared edge. Ink does not, so there each part covers it.
        val covers = if (stage.dark) 0f else 1f - smooth(open / 0.35f)
        val ends = Ends(open)
        for (c in 0 until Columns) {
            val i = if (stage.mirrored) Columns - 1 - c else c
            val here = first + c
            val ax = turning.edgeX(c, inner)
            val wx = turning.edgeX(c, inner + 1) - ax
            val end = along[here]
            val runs = ends.at(end) * weight
            val share = end * (Columns - 1)
            val k = share.toInt().coerceIn(0, Columns - 2)
            val from = (first + k) * Rows
            fun wide(row: Int) = mix(rows[from + row], rows[from + Rows + row], share - k)
            // Over its edge a part gets fainter as the next one gets stronger, and both are always one whole. The softer
            // that is, the more of a thread each becomes.
            val part = high[here] - low[here]
            val before = max(min(0.5f, softLow[here]), melts * softLow[here])
            val after = max(min(0.5f, softHigh[here]), melts * softHigh[here])
            val keeps = (2 * part / mix(part + before + after, wide(Rows - 1) - wide(0), lines).coerceAtLeast(0.01f)).coerceAtMost(1f)
            val nx = mix(nx[here], 0f, lands)
            val ny = mix(ny[here], 1f, lands)
            for (row in 0 until Rows) {
                val v = corner(thread, i, row)
                val lie = when (row) { 0 -> low[here] - before; Rows - 1 -> high[here] + after; else -> mix(low[here] + before, high[here] - after, (row - 1f) / (Rows - 3f)) }
                val off = mix(lie, wide(row), lines)
                // As long as the parts are one thread they lie to the point where the next one begins.
                val across = if (part > 0f) (lie - low[here]) / part else 0.5f
                val sideX = mix(lowX[here], highX[here], across) - nx * lie
                val sideY = mix(lowY[here], highY[here], across) - ny * lie
                at[v * 2] = x[here] + nx * off + sideX * exact
                at[v * 2 + 1] = y[here] + ny * off + sideY * exact
                val own = markTone(ax + wx * mix(begins, to, row / (Rows - 1f)), if (row == 0) (if (sharesLow[here]) covers else 0f) else if (row == Rows - 1) (if (sharesHigh[here]) covers else 0f) else keeps, stage.dark)
                shades[v] = dim(between(own, between(tints[from + row], tints[from + Rows + row], share - k), lines), runs)
            }
        }
    }

    /** The soft light behind the threads goes where they go. */
    private fun glow(stage: StrandStage, open: Float) {
        val at = ribbon.places
        val shades = ribbon.colors
        val many = Ribbon.BodyRows
        val comes = smooth((open - 0.2f) / 0.7f)
        val whole = smooth((open - 0.75f) / 0.25f)
        for (c in 0 until Columns) {
            val i = if (stage.mirrored) Columns - 1 - c else c
            for (row in 0 until many) { body[c * many + row] = at[(i * many + row) * 2 + 1] - axis[c]; glows[c * many + row] = shades[i * many + row] }
        }
        for (c in 0 until Columns) {
            val i = if (stage.mirrored) Columns - 1 - c else c
            val end = along[c]
            val share = end * (Columns - 1)
            val k = share.toInt().coerceIn(0, Columns - 2)
            val over = share - k
            val runs = comes * mix(smooth(end / 0.25f) * smooth((1f - end) / 0.25f), 1f, whole)
            val x = mix(glowX[c], mix(waveX[k], waveX[k + 1], over), whole)
            val y = mix(glowY[c], mix(axis[k], axis[k + 1], over), whole)
            for (row in 0 until many) {
                val v = i * many + row
                at[v * 2] = x
                at[v * 2 + 1] = y + mix(body[k * many + row], body[(k + 1) * many + row], over)
                shades[v] = dim(between(glows[k * many + row], glows[(k + 1) * many + row], over), runs)
            }
        }
    }

    private fun dim(shade: Int, share: Float) = if (share >= 1f) shade else (((shade ushr 24) * share.coerceAtLeast(0f) + 0.5f).toInt() shl 24) or (shade and 0xFFFFFF)

    /** Mixed as light, so that a color that is hardly there hardly counts. */
    private fun between(from: Int, to: Int, share: Float): Int {
        val a = (from ushr 24) * (1f - share)
        val b = (to ushr 24) * share
        val alpha = a + b
        if (alpha < 0.5f) return 0
        fun part(shift: Int) = (((from ushr shift and 255) * a + (to ushr shift and 255) * b) / alpha + 0.5f).toInt() shl shift
        return ((alpha + 0.5f).toInt() shl 24) or part(16) or part(8) or part(0)
    }

    /** Its cut ends are soft as soon as it opens, and at the edges of the screen there are none. */
    private class Ends(open: Float) {
        private val whole = smooth((open - 0.92f) / 0.08f)
        private val cut = 1f - smooth(open * 60f)
        private val soft = 0.12f * smooth(open * 7f) + 0.001f
        fun at(end: Float) = mix(max(smooth(end / soft) * smooth((1f - end) / soft), cut), 1f, whole)
    }

    /** For tests: how much air is seen before the part at [slot], in pixels, and what the mark is filled with. */
    internal fun air(slot: Int, column: Int) = airs[turning.order[slot] * Columns + column]
    internal val filled get() = surface
    internal fun threadShades() = List(Threads.Many * Columns * Rows) { ribbon.colors[Columns * Ribbon.BodyRows + it] }

    internal companion object {
        /** How much of the mark is still one surface. It gives way to the threads as they come apart. */
        fun solid(open: Float) = 1f - smooth((open - 0.1f) / 0.32f)

        /** The cuts are open to the end when the mark is this far, and so much of its length before that they get narrow. */
        private const val Zips = 0.36f
        private const val Tapers = 0.14f
        private const val Slit = 0.3f
        private const val Columns = Ribbon.Columns
        private val Rows = Ribbon.Across.size
        private val Heart = Rows / 2

        /** So many dp of air between two threads of the mark look like a crack and not like a gap. */
        private const val Hair = 1.6f

    }
}

private fun blend(from: Int, to: Color, share: Float): Int {
    fun part(shift: Int, own: Float) = (mix((from ushr shift and 255).toFloat(), own * 255f, share) + 0.5f).toInt() shl shift
    return (255 shl 24) or part(16, to.red) or part(8, to.green) or part(0, to.blue)
}

/** The ground of the splash screen by night, of each color. */
private val Night = Color(0xFF181818).red

/** The color of the mark at [x] of its drawing. Light adds up, so the ground of the splash screen is left out of it. */
internal fun markTone(x: Float, alpha: Float, dark: Boolean, under: Float = if (dark) Night else 0f): Int {
    val stops = if (dark) MarkShape.Shines else MarkShape.Inks
    val along = (x - MarkShape.Begins) / (MarkShape.Ends - MarkShape.Begins)
    val first = along < MarkShape.Second
    val a = if (first) stops[0] else stops[1]
    val b = if (first) stops[1] else stops[2]
    val share = (if (first) along / MarkShape.Second else (along - MarkShape.Second) / (1f - MarkShape.Second)).coerceIn(0f, 1f)
    fun part(from: Float, to: Float) = ((mix(from, to, share) - under).coerceIn(0f, 1f) * 255f + 0.5f).toInt()
    return ((alpha * 255f + 0.5f).toInt() shl 24) or (part(a.red, b.red) shl 16) or (part(a.green, b.green) shl 8) or part(a.blue, b.blue)
}
