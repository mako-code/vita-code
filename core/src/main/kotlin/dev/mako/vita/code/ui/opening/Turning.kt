package dev.mako.vita.code.ui.opening

import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.smooth
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

internal fun mix(from: Float, to: Float, share: Float) = from + (to - from) * share

/** From 0 to 1 as something heavy goes: a soft beginning, and a long soft end. The larger the [weight], the longer that is. */
internal fun glides(share: Float, weight: Float): Float {
    if (share <= 0f) return 0f
    if (share >= 1f) return 1f
    fun way(x: Float) = 1f - (1f + weight * x) * exp(-weight * x)
    return way(share) / way(1f)
}

/**
 * How the lines of the mark become the threads of the wave, each a smooth curve all the way.
 *
 * Points that go straight from one place to another would open the V as one opens a folded ruler: the bend stays in its
 * place, and the arms stay straight. So no point goes anywhere here. What goes over is the direction of a line, part by
 * part, and where the line runs follows from that. Before it does, the bend runs out along the whole line, as warmth
 * does in a rod. That makes it softer everywhere and never puts in a new one.
 */
internal class Turning {
    private val edges = MarkShape.Edges.split(' ').let { all -> FloatArray(all.size) { all[it].toInt() / 1000f } }

    /** The threads of the wave from the inside of the mark to its outside. Those of one cord stay together. */
    val order = (0 until Threads.Many).sortedWith(compareBy({ it % Threads.Cords }, { it })).toIntArray()

    /** For each thread of the wave its thread of the mark, and from where to where across that it lies. */
    val strand = IntArray(Threads.Many)
    val begins = FloatArray(Threads.Many)
    val ends = FloatArray(Threads.Many)

    /** For each line the direction and the length of its [Parts], once for each of [Spreads]. */
    private val turns = Array(Threads.Many) { FloatArray(Spreads.size * Parts) }
    private val longs = Array(Threads.Many) { FloatArray(Spreads.size * Parts) }
    private val midX = FloatArray(Threads.Many)
    private val midY = FloatArray(Threads.Many)

    /** How far along the mark each of its columns is. It is the same for all lines, so that they stay side by side. */
    private val place = FloatArray(Columns)

    /** How far along the mark the cut between a thread of it and the next one goes. */
    val tips = FloatArray(MarkShape.Threads - 1)

    /** What the parts miss of the corners in the columns. */
    private val missX = Array(Threads.Many) { FloatArray(Columns) }
    private val missY = Array(Threads.Many) { FloatArray(Columns) }

    /** Where the line runs that was asked for last. */
    val x = FloatArray(Columns)
    val y = FloatArray(Columns)

    /** Where each column is along the wave now, from 0 to 1. */
    val along = FloatArray(Columns)
    private val runX = FloatArray(Parts + 1)
    private val runY = FloatArray(Parts + 1)
    private val axisTurn = FloatArray(Columns - 1)
    private val axisLong = FloatArray(Columns - 1)
    private var axisX = 0f
    private var axisY = 0f

    init {
        check(edges.size == Columns * Edges * 2) { "tools/logo/write.py has to be run again" }
        order.forEachIndexed { slot, thread ->
            val of = slot * MarkShape.Threads / Threads.Many
            val all = (0 until Threads.Many).filter { it * MarkShape.Threads / Threads.Many == of }
            strand[thread] = of
            begins[thread] = (slot - all.first()).toFloat() / all.size
            ends[thread] = (slot - all.first() + 1f) / all.size
        }
        fun middle(c: Int, of: (Int, Int) -> Float) = (of(c, 0) + of(c, Edges - 1)) / 2
        for (c in 1 until Columns) place[c] = place[c - 1] + hypot(middle(c, ::edgeX) - middle(c - 1, ::edgeX), middle(c, ::edgeY) - middle(c - 1, ::edgeY))
        val whole = place.last()
        for (c in 0 until Columns) place[c] /= whole
        for (n in tips.indices) tips[n] = place[(0 until Columns).last { hypot(edgeX(it, 2 * n + 2) - edgeX(it, 2 * n + 1), edgeY(it, 2 * n + 2) - edgeY(it, 2 * n + 1)) > 0.02f }]
        for (thread in 0 until Threads.Many) learn(thread)
    }

    /** How far along the mark a column is. */
    fun place(column: Int) = place[column]

    /** Edge [edge] of the mark in a column, in its own units. */
    fun edgeX(column: Int, edge: Int) = edges[(column * Edges + edge) * 2]
    fun edgeY(column: Int, edge: Int) = edges[(column * Edges + edge) * 2 + 1]

    private fun learn(thread: Int) {
        val inner = strand[thread] * 2
        val middle = (begins[thread] + ends[thread]) / 2
        val px = FloatArray(Columns) { mix(edgeX(it, inner), edgeX(it, inner + 1), middle) }
        val py = FloatArray(Columns) { mix(edgeY(it, inner), edgeY(it, inner + 1), middle) }
        fun at(share: Float, of: FloatArray): Float {
            var k = 0
            while (k < Columns - 2 && place[k + 1] < share) k++
            return mix(of[k], of[k + 1], ((share - place[k]) / (place[k + 1] - place[k]).coerceAtLeast(1e-6f)).coerceIn(0f, 1f))
        }
        val gx = FloatArray(Parts + 1) { at(it / Parts.toFloat(), px) }
        val gy = FloatArray(Parts + 1) { at(it / Parts.toFloat(), py) }
        val turn = FloatArray(Parts) { atan2(gy[it + 1] - gy[it], gx[it + 1] - gx[it]) }
        for (i in 1 until Parts) {
            while (turn[i] - turn[i - 1] > PI) turn[i] -= 2 * PI.toFloat()
            while (turn[i] - turn[i - 1] < -PI) turn[i] += 2 * PI.toFloat()
        }
        val long = FloatArray(Parts) { hypot(gx[it + 1] - gx[it], gy[it + 1] - gy[it]) }
        midX[thread] = gx.average().toFloat()
        midY[thread] = gy.average().toFloat()
        for ((n, wide) in Spreads.withIndex()) {
            spread(turn, wide).copyInto(turns[thread], n * Parts)
            even(long, wide).copyInto(longs[thread], n * Parts)
        }
        // The parts cut the smallest corners a little.
        run(turn, long)
        val dx = midX[thread] - runX.average().toFloat()
        val dy = midY[thread] - runY.average().toFloat()
        for (i in 0 until Columns) {
            missX[thread][i] = px[i] - find(runX, place[i]) - dx
            missY[thread][i] = py[i] - find(runY, place[i]) - dy
        }
    }

    /** Has each of [values] take from those around it, over [wide] of the length. At the ends nothing of them is lost. */
    private fun even(values: FloatArray, wide: Float): FloatArray {
        if (wide == 0f) return values
        // Three means in a row come close to a bell, and cost the same however wide it is.
        val reach = wide * Parts
        var now = values
        repeat(3) { now = mean(now, sqrt(4 * reach * reach + 1)) }
        return now
    }

    /** The mean of the [wide] ones around each, the outermost of which count in part. */
    private fun mean(values: FloatArray, wide: Float): FloatArray {
        val many = values.size
        val whole = ((wide - 1) / 2).toInt()
        val part = (wide - 1) / 2 - whole
        fun value(i: Int) = values[Math.floorMod(i, 2 * many).let { if (it < many) it else 2 * many - 1 - it }]
        var sum = 0f
        for (j in -whole..whole) sum += value(j)
        return FloatArray(many) { i ->
            if (i > 0) sum += value(i + whole) - value(i - whole - 1)
            (sum + part * (value(i - whole - 1) + value(i + whole + 1))) / wide
        }
    }

    /** Lets the bend of a line run out over [wide] of its length. Its middle direction stays. */
    private fun spread(turn: FloatArray, wide: Float): FloatArray {
        if (wide == 0f) return turn
        val bends = even(FloatArray(Parts - 1) { turn[it + 1] - turn[it] }, wide)
        val out = FloatArray(Parts)
        for (i in bends.indices) out[i + 1] = out[i] + bends[i]
        val off = (turn.average() - out.average()).toFloat()
        for (i in out.indices) out[i] += off
        return out
    }

    /** Goes along a line, part by part. */
    private fun run(turn: FloatArray, long: FloatArray) {
        for (i in 0 until Parts) {
            runX[i + 1] = runX[i] + long[i] * cos(turn[i])
            runY[i + 1] = runY[i] + long[i] * sin(turn[i])
        }
    }

    private fun find(line: FloatArray, share: Float): Float {
        val at = share * Parts
        val i = at.toInt().coerceIn(0, Parts - 1)
        return mix(line[i], line[i + 1], at - i)
    }

    /** The middle of a line of the wave with as many points between its columns as the parts have. */
    private fun middle(of: FloatArray): Float {
        var sum = 0f
        for (i in 0 until Columns) sum += of[i] * if (i == 0 || i == Columns - 1) 1.5f else 2f
        return sum / (2 * Columns - 1)
    }

    /** The middle of the whole wave, which all lines have in common until they wind around it. */
    fun wave(xs: FloatArray, axis: FloatArray) {
        for (i in 0 until Columns - 1) {
            val dx = xs[i + 1] - xs[i]
            val dy = axis[i + 1] - axis[i]
            axisTurn[i] = atan2(dy, dx)
            axisLong[i] = sqrt(dx * dx + dy * dy) / 2
        }
        axisX = middle(xs)
        axisY = middle(axis)
    }

    /**
     * Where the line of [thread] runs when the mark is [open], from 0 to 1. One unit of the mark is [unit] and it begins at
     * [left] and [top]. In the end it is the line of the wave with the points [xs] and [ys], from left to right.
     */
    fun lay(thread: Int, open: Float, unit: Float, left: Float, top: Float, xs: FloatArray, ys: FloatArray) {
        val late = open * open * open
        val wide = 1f - (1f - open) * sqrt(1f - open)
        // The round ends of the gaps, the smallest there is, go at once.
        val at = min(Wide * smooth(sqrt(open) * Ahead) + 0.02f * smooth(open * 150f), Wide)
        var level = 0
        while (level < Spreads.size - 2 && Spreads[level + 1] < at) level++
        val over = ((at - Spreads[level]) / (Spreads[level + 1] - Spreads[level])).coerceIn(0f, 1f)
        val turn = turns[thread]
        val long = longs[thread]
        val own = if (open > 0f) late / open else 0f
        runX[0] = 0f
        runY[0] = 0f
        var sumX = 0f
        var sumY = 0f
        for (i in 0 until Parts) {
            val k = i / 2
            val dx = xs[k + 1] - xs[k]
            val dy = ys[k + 1] - ys[k]
            val mark = mix(turn[level * Parts + i], turn[(level + 1) * Parts + i], over)
            val way = mark * (1f - open) + axisTurn[k] * (open - late) + atan2(dy, dx) * late
            val length = mix(long[level * Parts + i], long[(level + 1) * Parts + i], over) * unit
            val part = mix(length, mix(axisLong[k], sqrt(dx * dx + dy * dy) / 2, own), wide)
            runX[i + 1] = runX[i] + part * cos(way)
            runY[i + 1] = runY[i] + part * sin(way)
            sumX += runX[i + 1]
            sumY += runY[i + 1]
        }
        val dx = (left + midX[thread] * unit) * (1f - open) + axisX * (open - late) + middle(xs) * late - sumX / (Parts + 1)
        val dy = (top + midY[thread] * unit) * (1f - open) + axisY * (open - late) + middle(ys) * late - sumY / (Parts + 1)
        val lands = smooth((open - 0.8f) / 0.2f)
        val still = (1f - smooth(at / Spreads[1])) * unit
        for (i in 0 until Columns) {
            val share = mix(place[i], i / (Columns - 1f), lands)
            along[i] = share
            x[i] = find(runX, share) + dx + missX[thread][i] * still
            y[i] = find(runY, share) + dy + missY[thread][i] * still
        }
    }

    companion object {
        const val Columns = Ribbon.Columns
        const val Edges = MarkShape.Threads * 2

        /** Two for each part of the wave between two columns, so that it ends in the very points of the wave. */
        const val Parts = 2 * (Columns - 1)

        /** Over so much of its length the bend has run out in the end, and so much sooner than the line opens. */
        private const val Wide = 0.3f
        private const val Ahead = 1.35f
        private val Spreads = floatArrayOf(0f, 0.012f, 0.025f, 0.045f, 0.07f, 0.1f, 0.14f, 0.19f, 0.25f, 0.32f)
    }
}
