package dev.mako.vita.code.ui

import android.app.Application
import android.graphics.Picture
import dev.mako.vita.code.ui.opening.MarkShape
import dev.mako.vita.code.ui.opening.MarkSurface
import dev.mako.vita.code.ui.opening.Stands
import dev.mako.vita.code.ui.opening.Turning
import dev.mako.vita.code.ui.opening.Unfold
import dev.mako.vita.code.ui.opening.glides
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.WavePose
import kotlin.math.hypot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the mark is filled with, corner by corner, so that it does not matter who draws it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkSurfaceTest {
    private val unfold = Unfold(Turning())
    private val pose = WavePose().apply { begin(5.0); lift = 0.55f }

    private fun draw(open: Float, dp: Float = 2.625f, off: Float = 0f, dark: Boolean = true) {
        val stage = StrandStage().apply { width = 411 * dp; height = 175 * dp; this.dp = dp; this.dark = dark }
        val unit = 288 * dp / MarkShape.Icon
        val left = stage.width / 2 - 144 * dp + unit * MarkShape.Left + off
        unfold.draw(Picture().beginRecording(stage.width.toInt(), (900 * dp).toInt()), pose, stage, Stands(unit * MarkShape.Scale, left, 300 * dp + off), open, 200 * dp, 0f, 1f)
    }

    /** Where a corner of the surface is, and how much light it has. */
    private fun x(thread: Int, c: Int, row: Int) = unfold.filled.places[((thread * Turning.Columns + c) * MarkSurface.Rows + row) * 2]
    private fun y(thread: Int, c: Int, row: Int) = unfold.filled.places[((thread * Turning.Columns + c) * MarkSurface.Rows + row) * 2 + 1]
    private fun full(thread: Int, c: Int, row: Int) = unfold.filled.shades[(thread * Turning.Columns + c) * MarkSurface.Rows + row] ushr 24 == 255

    /** The pictures of the turning, 60 a second. */
    private fun open(picture: Int) = glides(picture / 60f / 0.62f, 5.5f)

    @Test fun `the mark is full from edge to edge until its threads part`() {
        val turning = unfold.turning
        for (dp in listOf(2.6f, 2.625f, 2.8f, 3f, 3.25f, 3.5f)) for (off in listOf(-0.5f, 0f, 0.5f)) for (picture in 0..4) {
            val open = open(picture)
            if (Unfold.solid(open) < 1f) continue
            draw(open, dp, off)
            for (thread in 0 until MarkShape.Threads) for (c in 6 until Turning.Columns - 6) {
                val name = "at $dp, $off beside, picture $picture, thread $thread, column $c"
                // One surface from its inner to its outer edge, as wide as the thread is there. Nothing in it can let the ground through.
                assertTrue(name, full(thread, c, 1) && full(thread, c, 2))
                val wide = hypot(x(thread, c, 2) - x(thread, c, 1), y(thread, c, 2) - y(thread, c, 1))
                assertTrue("$name is $wide wide", wide > 6 * dp)
            }
            for (thread in 1 until MarkShape.Threads) {
                val slot = turning.order.indexOfFirst { turning.strand[it] == thread }
                for (c in 0 until Turning.Columns) {
                    if (unfold.air(slot, c) > 0f || turning.place(c) < turning.tips[thread - 1] + 0.02f || !full(thread, c, 1)) continue
                    // Where two are one, each is full to beyond the edge of the other. A pixel less of both, however an edge is smoothed, still leaves none open.
                    val name = "at $dp, $off beside, picture $picture, thread $thread, column $c"
                    assertTrue(name, full(thread, c, 0) && full(thread - 1, c, 3))
                    val nx = x(thread, c, 1) - x(thread, c, 0)
                    val ny = y(thread, c, 1) - y(thread, c, 0)
                    val over = ((x(thread - 1, c, 3) - x(thread, c, 0)) * nx + (y(thread - 1, c, 3) - y(thread, c, 0)) * ny) / hypot(nx, ny)
                    assertTrue("$name: $over pixels over one another", over > 2f)
                }
            }
        }
    }

    @Test fun `it stays one surface for the first pictures and gives way slowly`() {
        assertEquals(1f, Unfold.solid(open(0)))
        assertEquals("until its strands part", 1f, Unfold.solid(open(4)), 0.02f)
        var before = 1f
        for (picture in 1..30) { val now = Unfold.solid(open(picture)); assertTrue(now <= before && before - now < 0.3f); before = now }
        assertEquals(0f, before)
    }

    @Test fun `the cuts on the right open like a zip`() {
        val turning = unfold.turning
        for (dp in listOf(2.625f, 3.5f)) for (cut in 0 until MarkShape.Threads - 1) {
            val slot = turning.order.indexOfFirst { turning.strand[it] == cut + 1 }
            val tip = turning.tips[cut]
            /** How far to the end it is open to be seen, from 0 at its tip. */
            fun opened(picture: Int): Float {
                draw(open(picture), dp)
                val last = (0 until Turning.Columns).lastOrNull { unfold.air(slot, it) > 0.4f } ?: return 0f
                // No hole on the way there.
                val from = (0 until Turning.Columns).first { turning.place(it) > 0.45f }
                for (c in from..last) assertTrue("cut $cut in picture $picture is closed at $c and open at $last", unfold.air(slot, c) > 0f)
                return ((turning.place(last) - tip) / (1f - tip)).coerceAtLeast(0f)
            }
            val way = (0..16).filter { Unfold.solid(open(it)) > 0.2f }.map(::opened)
            println("~~ at $dp cut $cut is open to ${way.map { "%.2f".format(it) }}")
            assertTrue("it begins at its tip: $way", way[0] < 0.1f && way[1] < 0.25f)
            assertTrue("it grows a part at a time: $way", way.zipWithNext { a, b -> b - a }.max() < 0.35f)
            assertTrue("to the end, as long as there is a surface: $way", way.last() > 0.95f)
            assertTrue("over several pictures: $way", way.count { it > 0.08f && it < 0.92f } >= 3)
        }
    }

    @Test fun `the parts give no light before the surface gives way`() {
        draw(open(2))
        val shades = unfold.threadShades()
        assertTrue("${shades.size}", shades.size > Threads.Many && shades.all { it ushr 24 == 0 })
    }
}
