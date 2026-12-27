package dev.mako.vita.code.ui.play.grow

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.ui.kit.Follow
import dev.mako.vita.code.ui.kit.frames
import dev.mako.vita.code.ui.play.smooth
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/**
 * The way of the light under a pet, from 0 to 1 of a level, for [Shore] to draw. A new level is one movement: the light
 * runs the last piece to the end, a shine goes along the whole line and leaves it quiet, and behind it the light sets out
 * anew. What comes meanwhile only changes where it goes, so nothing ever jumps.
 */
@Stable
class Climb(part: Float) {
    private val here = Follow(part)
    private val next = Follow()
    private var aim = part

    /** How far the shine has come, or below 0 without one. */
    internal var shine by mutableFloatStateOf(None)
        private set

    /** How much of the point is there, which neither an empty line has nor a full one, and how much of the line is awake. */
    internal var point by mutableFloatStateOf(points(part))
        private set
    internal var awake by mutableFloatStateOf(if (part > 0f) 1f else 0f)
        private set

    /** Goes up when the light has reached the end of a level. */
    var tops by mutableIntStateOf(0)
        private set

    /** A level is reached and the light is not at its end yet. */
    var rises = false
        private set

    val at: Float get() = here.at

    /** Where the next light is, behind the shine. */
    internal val anew: Float get() = min(next.at, shine)
    internal val anewPoint: Float get() = points(aim) * smooth(shine, Sets, Sets + 0.4f)

    /** At [part] at once. */
    fun show(part: Float) {
        aim = part
        rises = false
        shine = None
        here.jump(part)
        point = points(part)
        awake = if (part > 0f) 1f else 0f
    }

    /** Sets out for [part], of the next level if it [climbs]. However many levels that are, it is one movement. */
    fun goes(part: Float, climbs: Boolean) {
        aim = part
        if (climbs) rises = true
    }

    /** Moves until the light is where it belongs, and does [onTop] when it has reached the end of a level. */
    suspend fun run(onTop: () -> Unit) = frames { seconds ->
        val before = tops
        step(seconds).also { if (tops != before) onTop() }
    }

    /** True once it is there. */
    internal fun step(seconds: Float): Boolean {
        awake = near(awake, if (aim > 0f || rises || shine >= 0f) 1f else 0f, seconds)
        if (shine >= 0f) {
            shine = min(1f, shine + seconds / Shines)
            if (shine > Sets) next.step(aim, Haste, seconds, Near)
            if (shine < 1f) return false
            point = anewPoint
            here.at = next.at
            here.speed = next.speed
            shine = None
            return false
        }
        if (rises) {
            point = near(point, 1f, seconds)
            // It aims beyond the end, or it would only creep up to it.
            here.step(Beyond, Haste, seconds, Near)
            if (here.at < 1f) return false
            here.jump(1f)
            next.jump(if (aim < 1f) 0f else 1f)
            rises = false
            shine = 0f
            tops++
            return false
        }
        point = near(point, points(aim), seconds)
        return here.step(aim, Haste, seconds, Near) && point == points(aim) && awake == (if (aim > 0f) 1f else 0f)
    }

    private fun points(part: Float) = if (part > 0f && part < 1f) 1f else 0f
    private fun near(from: Float, to: Float, seconds: Float) = if (abs(to - from) <= seconds * Comes) to else from + sign(to - from) * seconds * Comes

    private companion object {
        const val None = -1f
        const val Haste = 8f
        const val Near = 0.0001f
        const val Beyond = 1.08f

        /** The shine takes so many seconds, and at this share of its way the light sets out behind it. */
        const val Shines = 0.65f
        const val Sets = 0.4f

        /** So much of the point comes or goes in a second. */
        const val Comes = 5f
    }
}
