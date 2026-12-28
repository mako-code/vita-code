package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import java.lang.management.ManagementFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** CPU time of one update and both drawing passes on a software canvas. This does not measure display latency. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetFrameTest {
    @Test
    fun `a working pet in every form at 120 Hz`() = measure(acting = false)

    @Test
    fun `an act uses no more memory per frame than working`() = measure(acting = true)

    private class Scene(val pet: Pet, val form: Int, acting: Boolean) {
        val life = PetLife(false, pet).apply { mood.rise = 1f; mood.feel(Feeling.Work, 1f) }
        val look = Look(if (acting) 3 else form)
        val act = Reactions(pet).choices[form]
        var leastBytes = Long.MAX_VALUE
    }

    private fun measure(acting: Boolean) {
        val shades = RuntimeEnvironment.getApplication().let { Shades(vitaColors(it, Tint.Anthracite, true), waveLook(it, WaveChoice(WaveSet.Mako), dark = true).colors) }
        val canvas = Canvas(Bitmap.createBitmap(420, 220, Bitmap.Config.ARGB_8888))
        val pen = PetPen()
        val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        assertTrue(threads.isThreadAllocatedMemoryEnabled && threads.isThreadCpuTimeEnabled)
        val scenes = Pet.entries.flatMap { pet -> List(4) { form -> Scene(pet, form, acting) } }
        val frames = LongArray(scenes.size * 120)
        var at = 0

        // Warm every drawing path before measuring any of them. Otherwise the first pet
        // also pays for lazy initialization of the shared canvas and Robolectric shadows.
        repeat(3) { pass ->
            for (scene in scenes) with(scene) {
                if (acting) life.mood.answer(act, false)
                val before = threads.currentThreadAllocatedBytes
                repeat(120) {
                    val start = threads.currentThreadCpuTime
                    life.mood.step(1f / 120f)
                    pen.behind(canvas, shades, pet, life, 210f, 160f, 2.625f, 1f, look)
                    pen.before(canvas, shades, pet, life, 210f, 160f, 2.625f, 1f, look)
                    if (pass == 2) frames[at++] = threads.currentThreadCpuTime - start
                }
                val bytes = threads.currentThreadAllocatedBytes - before
                if (pass > 0) leastBytes = minOf(leastBytes, bytes)
            }
        }
        frames.sort()
        val worst = scenes.maxBy { it.leastBytes }
        val perFrame = worst.leastBytes / 120.0
        println("${if (acting) "Acts" else "Work"} CPU ns median ${frames[at / 2]} p95 ${frames[at * 95 / 100]} bytes/frame $perFrame")
        assertTrue("${worst.pet} form ${worst.form}, bytes/frame $perFrame", perFrame <= 8)
    }
}
