package dev.mako.vita.code.ui

import android.app.Application
import dev.mako.vita.code.ui.opening.MarkShape
import dev.mako.vita.code.ui.opening.Turning
import dev.mako.vita.code.ui.opening.glides
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.WavePose
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every line of the mark is one smooth curve in every picture of its way to the wave. Lengths are in dp, on a phone 411 wide. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TurningTest {
    /** What a drawn line does at each of its corners, so that nothing depends on where it is looked at. */
    private class Line(val x: FloatArray, val y: FloatArray) {
        private val at = FloatArray(x.size).also { for (i in 1 until x.size) it[i] = it[i - 1] + hypot(x[i] - x[i - 1], y[i] - y[i - 1]) }
        private val long = at.last()

        /** Degrees that it turns at each corner, to the one side or the other. */
        private val turns = FloatArray(x.size).also { all ->
            var before = Float.NaN
            var from = 0
            for (i in 1 until x.size) {
                if (at[i] - at[i - 1] < 1e-3f) continue
                val now = atan2(y[i] - y[i - 1], x[i] - x[i - 1])
                if (!before.isNaN()) all[from] = Math.toDegrees(((now - before + 3 * PI) % (2 * PI) - PI)).toFloat()
                before = now
                from = i
            }
        }

        /** The most that it turns on [way] dp, and the largest part of all its turning that lies on so much of it. */
        private fun most(way: Float, of: (Float) -> Float): Float {
            var sum = 0f
            var from = 1
            var most = 0f
            for (i in 1 until x.size - 1) {
                sum += of(turns[i])
                while (at[i] - at[from] > way) sum -= of(turns[from++])
                most = maxOf(most, abs(sum))
            }
            return most
        }

        val sharpest = most(Step) { it }

        /** Degrees between its two arms, which are the first and the last third of it: how closed the V is. */
        val angle: Float = run {
            fun arm(from: Float, to: Float): Double { val i = at.indexOfFirst { it >= from * long }; val k = at.indexOfLast { it <= to * long }; return atan2((y[k] - y[i]).toDouble(), (x[k] - x[i]).toDouble()) }
            Math.toDegrees(arm(0f, 0.33f) - arm(0.67f, 1f)).toFloat()
        }

        val whole = turns.sumOf { abs(it).toDouble() }.toFloat()

        /** What it turns one way only to turn it back. */
        val back = whole - abs(turns.sum())

        /** The most degrees that come about in a tenth of it. In a folded ruler that is all of the angle. */
        val folds = most(long / 10) { it }
    }

    private val turning = Turning()
    private val stage = StrandStage().apply { width = 411f; height = 175f; dp = 1f }
    private val ribbon = Ribbon()
    private val unit = 288f / MarkShape.Icon * MarkShape.Scale
    private val left = 411f / 2 - 144 + 288f / MarkShape.Icon * MarkShape.Left
    private val top = 457f - 144 + 288f / MarkShape.Icon * MarkShape.Top

    /** The line of each thread, [open] from 0 to 1, on its way to the wave of [pose]. */
    private fun lines(pose: WavePose, open: Float): List<Line> {
        ribbon.build(pose, stage)
        val lies = top + 13 * unit - stage.height * 0.485f
        val columns = Turning.Columns
        val rows = Ribbon.Across.size
        fun at(thread: Int, i: Int) = (columns * Ribbon.BodyRows + (thread * columns + i) * rows + rows / 2) * 2
        val xs = FloatArray(columns) { ribbon.places[at(0, it)] }
        turning.wave(xs, FloatArray(columns) { ribbon.crestNow[it] + lies })
        return List(Threads.Many) { thread ->
            turning.lay(thread, open, unit, left, top, xs, FloatArray(columns) { ribbon.places[at(thread, it) + 1] + lies })
            Line(turning.x.copyOf(), turning.y.copyOf())
        }
    }

    private fun poses() = listOf(5.0 to 0f, 5.0 to 0.55f, 31.0 to 0.8f, 77.0 to 1f, 140.0 to 0.3f).map { (moment, lift) -> WavePose().apply { begin(moment); this.lift = lift } }

    @Test fun `it begins as the mark and ends as the wave`() {
        val pose = poses()[1]
        for ((thread, line) in lines(pose, 0f).withIndex()) {
            val inner = turning.strand[thread] * 2
            val middle = (turning.begins[thread] + turning.ends[thread]) / 2
            for (c in 0 until Turning.Columns) {
                assertEquals("thread $thread, column $c", left + unit * (turning.edgeX(c, inner) + (turning.edgeX(c, inner + 1) - turning.edgeX(c, inner)) * middle), line.x[c], 0.02f)
                assertEquals("thread $thread, column $c", top + unit * (turning.edgeY(c, inner) + (turning.edgeY(c, inner + 1) - turning.edgeY(c, inner)) * middle), line.y[c], 0.02f)
            }
        }
        val lies = top + 13 * unit - stage.height * 0.485f
        for ((thread, line) in lines(pose, 1f).withIndex()) for (c in 0 until Turning.Columns) {
            val v = (Turning.Columns * Ribbon.BodyRows + (thread * Turning.Columns + c) * Ribbon.Across.size + Ribbon.Across.size / 2) * 2
            assertEquals("thread $thread, column $c", ribbon.places[v], line.x[c], 0.02f)
            assertEquals("thread $thread, column $c", ribbon.places[v + 1] + lies, line.y[c], 0.02f)
        }
    }

    /** All that is wrong with the lines of one picture, whose way is from [mark] to [wave]. */
    private fun wrong(name: String, lines: List<Line>, mark: List<Line>, wave: List<Line>): List<String> = lines.flatMapIndexed { thread, line ->
        val from = mark[thread]
        val to = wave[thread]
        val most = maxOf(from.sharpest, to.sharpest)
        val turns = maxOf(from.back, to.back)
        // As far as the V has opened its bend has run out along the line, and does not stay in one place between straight
        // arms: what is left of the angle comes evenly, and to that comes what the wave has there already.
        val opened = ((from.angle - line.angle) / (from.angle - to.angle)).coerceIn(0f, 1f)
        val share = from.folds / from.angle
        val may = (share + (Even - share) * opened) * abs(line.angle) + to.folds * opened + Grain
        listOfNotNull(
            "$name, line $thread turns by ${line.sharpest} within $Step dp, where the bowl of the mark and the wave have $most".takeIf { line.sharpest > most + 0.5f },
            "$name, line $thread turns ${line.back} back again, the mark ${from.back} and the wave ${to.back}".takeIf { line.back > turns + 1f },
            "$name, line $thread has opened by %.2f, and %.0f of its %.0f degrees lie in a tenth of it, not %.0f".format(opened, line.folds, line.angle, may).takeIf { line.folds > may },
        )
    }

    private fun open(picture: Int) = glides(picture / 60f / 0.62f, 5.5f)

    @Test fun `every line is one smooth curve in every picture`() {
        val wrong = poses().flatMapIndexed { n, pose ->
            val mark = lines(pose, 0f)
            val wave = lines(pose, 1f)
            (1 until 38).flatMap { wrong("wave $n, picture $it", lines(pose, open(it)), mark, wave) }
        }
        assertTrue("${wrong.size} times, as\n${wrong.take(12).joinToString("\n")}", wrong.isEmpty())
    }

    /** The first film had every point go straight to its place, and its V opened like a folded ruler. */
    @Test fun `points that go straight to their places would be told`() {
        val pose = poses()[1]
        val mark = lines(pose, 0f)
        val wave = lines(pose, 1f)
        val told = (1 until 24).filter { picture ->
            val open = open(picture)
            val straight = mark.zip(wave) { from, to ->
                fun mixed(a: FloatArray, b: FloatArray, share: Float) = FloatArray(a.size) { a[it] + (b[it] - a[it]) * share }
                Line(mixed(from.x, to.x, open * (1.9f - 0.9f * open)), mixed(from.y, to.y, open))
            }
            wrong("picture $picture", straight, mark, wave).also { if (it.isNotEmpty()) println("~~ straight, picture $picture: ${it.size} times, as ${it.first()}") }.isNotEmpty()
        }
        assertTrue("told in the pictures $told", told.containsAll((3..10).toList()))
    }

    private companion object {
        const val Step = 3f

        /** Degrees more or less, as the corners of a line happen to lie. */
        const val Grain = 5f

        /** So much of the angle comes about in the tightest tenth of an even bend. */
        const val Even = 0.2f
    }
}
