package dev.mako.vita.code.ui.play.care

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.FindId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a pet brings home comes up from behind the edge with it, looked at in every frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindRisesTest {
    private val shades = Shades(vitaColors(RuntimeEnvironment.getApplication(), Tint.Anthracite, true), waveLook(RuntimeEnvironment.getApplication(), WaveChoice(WaveSet.Mako), dark = true).colors)
    private val pen = EdgePen()
    private val s = 3f
    private val wide = (90 * s).toInt()
    private val high = (40 * s).toInt()

    /** What can be seen of the find above the bar, whose edge is the end of the picture. */
    private fun seen(walk: Homecoming): Bitmap = Bitmap.createBitmap(wide, high, Bitmap.Config.ARGB_8888).also {
        val canvas = Canvas(it).apply { translate(0f, high.toFloat()) }
        // The pet starts at -250 and pulls it along 30 behind itself.
        pen.errandBehind(canvas, shades, walk, 325f * s, 0f, s)
        pen.errand(canvas, shades, walk, 325f * s, s)
    }

    private fun Bitmap.rows(): List<IntArray> = List(height) { y -> IntArray(width).also { getPixels(it, 0, width, 0, y, width, 1) } }
    private fun IntArray.empty() = all { Color.alpha(it) == 0 }

    @Test
    fun `it comes up as one thing with the pet, and never grows in the air`() {
        for (rise in listOf(1f, 0.4f)) {
            val life = PetLife(false, Pet.Soot).apply { mood.rise = 1f; repeat(80) { mood.step(1f / 60f) } }
            val walk = Homecoming(life, -250f, FindId("acorn"), 30f, -40f, rise) { }
            val frames = ArrayList<Pair<Float, Bitmap>>()
            repeat(48) { life.mood.step(1f / 60f); walk.step(1f / 60f); frames += life.mood.out to seen(walk) }
            assertEquals("it has not set out yet", -250f, life.mood.x, 0f)
            val whole = frames.last().second.rows()
            val top = whole.indexOfFirst { !it.empty() }
            assertTrue("all of it is there in the end, from $top of $high", top in 1 until high - (12 * s).toInt())
            val tops = frames.mapIndexed { at, (out, picture) ->
                val rows = picture.rows()
                val now = rows.indexOfFirst { !it.empty() }.let { if (it < 0) high else it }
                val visible = high - now
                // As wide and as dense as in the end, only lower: compared by how much is there, for it is never on whole pixels.
                for (row in 1 until visible - 1) assertEquals("frame $at at $rise, row $row of $visible", full(whole, top + row), full(rows, now + row), 26f)
                if (out < rise - 0.6f) assertEquals("it waits below with the pet, frame $at", 0, visible)
                now
            }
            assertTrue("it only goes up: $tops", tops.zipWithNext().all { (a, b) -> b <= a })
            assertTrue("in several frames: $tops", tops.distinct().size in 4..14)
        }
    }

    private fun full(rows: List<IntArray>, at: Int): Float = rows[at].sumOf { Color.alpha(it) } / 255f * 1f
}
