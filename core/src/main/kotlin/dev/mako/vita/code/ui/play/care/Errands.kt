package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Goes
import dev.mako.vita.code.ui.play.Pen
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.clamp
import dev.mako.vita.code.ui.play.lies
import dev.mako.vita.code.ui.play.mix
import dev.mako.vita.code.ui.play.smooth
import dev.mako.vita.protocol.play.FindId
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** Something a pet does on the edge with a thing. Lengths are in dp from the pet's own seat. */
abstract class Errand internal constructor(protected val life: PetLife) : Goes {
    internal abstract fun Pen.draw()

    /** What of it the bar hides. */
    internal open fun Pen.behind() = Unit

    /** Walks to [x], at most [fast] dp a second, and says whether it is there. */
    protected fun goes(x: Float, fast: Float, seconds: Float): Boolean {
        return life.mood.heads(x, fast, seconds)
    }
}

/** Back to its seat, after an interruption. */
class Homeward(life: PetLife) : Errand(life) {
    override fun step(seconds: Float) = !goes(0f, 420f, seconds)
    override fun Pen.draw() = Unit
}

/** A treat flies from [from] in a bow that is never higher than [high], and the pet comes towards it and catches it. */
class Toss(life: PetLife, private val prop: Prop, private val from: Float, private val high: Float, /** How far it may fall short, so that the pet has to go and get it. */ short: Float, /** There is room for it to jump for joy. */ private val jumps: Boolean = true, private val onCaught: () -> Unit) : Errand(life) {
    private var time = 0f
    private var eaten = -1f
    val caught: Boolean get() = eaten >= 0f

    private val to = sign(from) * min(abs(from) * 0.2f, short)
    private val lasts = 0.55f + min(abs(to - from) / 700f, 0.4f)
    private val x get() = from + (to - from) * clamp(time / lasts)
    private val y get() = clamp(time / lasts).let { -4f * min(high - 14f, 34f).coerceAtLeast(5f) * it * (1f - it) }

    override fun step(seconds: Float): Boolean {
        time += seconds
        if (eaten >= 0f) {
            eaten += seconds
            return eaten < 0.9f || !goes(0f, 160f, seconds)
        }
        life.mood.watches = clamp((x - life.mood.x) / 40f, -1f, 1f)
        val there = time < 0.25f || goes(to, 520f, seconds)
        if (time < lasts || !there) return true
        eaten = 0f
        life.mood.watches = 0f
        life.mood.land()
        if (jumps) life.mood.begin(Habit(Occasion.Merged, Act.Cheer))
        onCaught()
        return true
    }

    override fun Pen.draw() {
        if (eaten < 0f) prop(prop, x, y, time * 7f * sign(to - from)) else prop(prop, to, -4f, 0f, 1f - eaten * 5f, 1f - eaten * 3f)
    }
}

/**
 * Home from a walk, from the far end of the edge at [from]. It is away first, comes up there with what it has found, pulls that along
 * [behind] itself, so that nothing ever crosses its face, and leaves it at [beside]. On its way it is only as far out as
 * [rise], because there may be words above all of the edge.
 */
class Homecoming(life: PetLife, private val from: Float, private val find: FindId, private val behind: Float, private val beside: Float, var rise: Float = life.mood.rise, private val onLaid: () -> Unit) : Errand(life) {
    private var time = 0f
    private var out = false
    private var laid = false
    private var after = 0f

    /** How far below the edge the find still is. It comes up as one with the pet, and stays up. */
    private var sunk = Sinks

    override fun step(seconds: Float): Boolean {
        time += seconds
        if (!out) {
            life.mood.rise = 0f
            if (time < Away) return true
            out = true
            life.mood.stand(from)
        }
        life.mood.rise = rise
        if (sunk > 0f) sunk = ((rise - life.mood.out) * Sinks).coerceIn(0f, sunk)
        if (time < Away + Up) return true
        if (!laid) {
            if (!goes(0f, 105f, seconds)) return true
            laid = true
            life.mood.watches = sign(beside)
        }
        after += seconds
        if (after < Lays) return true
        life.mood.watches = 0f
        life.mood.land()
        onLaid()
        return false
    }

    override fun Pen.behind() {
        if (!out || sunk <= 0f) return
        save(); shift(0f, sunk); lies(); restore()
    }

    override fun Pen.draw() { if (out && sunk <= 0f) lies() }

    private fun Pen.lies() = lies(find, life.mood.x + mix(sign(from) * behind, beside, smooth(after / Lays)))

    private companion object {
        const val Away = 0.45f
        const val Up = 0.4f
        const val Lays = 0.6f

        /** About as far as a pet goes down. */
        const val Sinks = 46f
    }
}

/** Something found that lies on the edge. */
class Laid(val find: FindId, val x: Float)

/** A pet that takes its next form, or more than one of them: from [from] to [to], as `form` counts them, in two seconds. */
class Grows(private val life: PetLife, private val from: Float, private val to: Float) : Goes {
    private var time = 0f
    private var haste = 1f

    /** How far it has grown. */
    var form = from
        private set

    /** Somebody writes, so it is done with soon. It never shrinks back. */
    fun hurry() { haste = 8f }

    override fun step(seconds: Float): Boolean {
        time += seconds * haste
        form = mix(from, to, smooth(time / Lasts))
        if (time < Lasts) return true
        life.mood.land()
        return false
    }

    companion object { const val Lasts = 2f }
}
