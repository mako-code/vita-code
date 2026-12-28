package dev.mako.vita.code.ui.play.care

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.Goes
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.fit
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.WearId
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a frame makes anew: nothing, whatever the pet does and however much there is to draw. It counts what the app asks of the heap for its own work, not what Compose does to ask for the frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FrameCostTest {
    private val shades by lazy { RuntimeEnvironment.getApplication().let { Shades(vitaColors(it, Tint.Anthracite, true), waveLook(it, WaveChoice(WaveSet.Mako), dark = true).colors) } }
    private val canvas = Canvas(Bitmap.createBitmap(400, 200, Bitmap.Config.ARGB_8888))
    private val threads = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean

    /** No plain function, which would make an object of every number of a frame. */
    private fun interface Hand { fun on(life: PetLife, goes: Goes?, frame: Int) }

    /** Something a pet is at, made anew each time it begins, and what a hand does to it. */
    private class Doing(val name: String, val feeling: Feeling = Feeling.Idle, val hand: Hand = Hand { _, _, _ -> }, val begin: (PetLife) -> Goes? = { null })

    private val all = listOf(
        Doing("walk") { Homecoming(it, -240f, FindId("compass"), 40f, -40f) { } },
        Doing("treat") { Toss(it, Prop.Berry, -240f, 40f, 34f) { } },
        Doing("grows") { Grows(it, 0f, 3f) },
        Doing("stroke", hand = { life, _, i -> life.mood.stroke(sin(i * 0.05f)) }),
        Doing("work", Feeling.Work),
        Doing("asks", Feeling.Ask),
    )

    /**
     * Bytes for each frame of the second in which it needs the most, once all of it has been drawn before. The virtual machine
     * makes something of its own now and then, never twice in the same second, and a frame that makes something does so each time.
     */
    private fun cost(pet: Pet, doing: Doing): Long {
        val pen = EdgePen()
        val look = Look(3, pet.fit.things.map { WearId(it.name) }.toSet())
        val seconds = LongArray(Seconds) { Long.MAX_VALUE }
        for (time in 0 until 5) {
            val life = PetLife(false, pet).apply { mood.rise = 1f; mood.feel(doing.feeling, 1f) }
            val goes = doing.begin(life)
            repeat(Seconds) { second ->
                val before = threads.getThreadAllocatedBytes(Thread.currentThread().id)
                for (i in 0 until 60) {
                    doing.hand.on(life, goes, second * 60 + i)
                    life.mood.step(1f / 60f)
                    goes?.step(1f / 60f)
                    val form = if (goes is Grows) goes.form else 3f
                    pen.behind(canvas, shades, pet, life, look, form, 301f, 0f, 1f, 1f)
                    pen.before(canvas, shades, pet, life, look, form, 301f, 1f, 1f)
                    if (goes is Errand) pen.errand(canvas, shades, goes, 301f, 1f)
                }
                val used = (threads.getThreadAllocatedBytes(Thread.currentThread().id) - before) / 60
                if (time > 0) seconds[second] = minOf(seconds[second], used)
            }
            // More samples can only lower each minimum. Stop once every second has passed.
            if (seconds.all { it <= MaxBytes }) break
        }
        return seconds.max()
    }

    @Test
    fun `a frame makes nothing anew`() {
        val costs = Pet.entries.associateWith { pet -> all.associate { it.name to cost(pet, it) } }
        println("bytes a frame $costs")
        assertEquals("", costs.flatMap { (pet, all) -> all.filterValues { it > MaxBytes }.map { "$pet $it" } }.joinToString())
    }

    private companion object {
        const val Seconds = 5
        const val MaxBytes = 8
    }
}
