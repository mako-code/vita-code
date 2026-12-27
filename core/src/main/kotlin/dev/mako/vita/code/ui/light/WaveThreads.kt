package dev.mako.vita.code.ui.light

import dev.mako.vita.code.ui.strand.Course
import dev.mako.vita.code.ui.strand.Slice
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.Threads
import dev.mako.vita.code.ui.strand.WavePose
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin

/**
 * Where the threads of a wave run at one moment, so that something else can end exactly on one of them. The course of
 * the wave and what makes each thread the one it is are the wave's own. How the two make a line is written in `Ribbon`
 * as well, and `FilmTest` holds this to what `Ribbon` draws.
 */
class WaveThreads {
    private val course = Course(Columns)
    private val cords = Array(Threads.Cords) { FloatArray(Columns) }
    private val slice = Slice()
    private val leaving = Slice()
    private var own = 0
    private var cord = cords[0]
    private var angle = 0f

    /** Height of the place last asked for, and from 0 to 1 how much the thread is turned to the light there. */
    var y = 0f
        private set
    var front = 0f
        private set

    /** The wave as it is now. */
    fun lay(pose: WavePose, stage: StrandStage) {
        course.lay(pose, stage)
        for (n in cords.indices) {
            slice.lay(n * 7.1f - course.stream * Course.Far, course.turn * Course.Long * 0.15f + n * 2.3f, 1.25f)
            for (i in 0 until Columns) cords[n][i] = 2.3f * slice.at(i / (Columns - 1f) * course.long * 1.25f)
        }
    }

    /** The one that [find] is asked about from now on. */
    fun take(n: Int) {
        own = n * Threads.Numbers
        cord = cords[n % Threads.Cords]
        val rounds = course.stream * Threads.of[own + Threads.Rounds]
        angle = Threads.of[own + Threads.Angle] - (rounds - floor(rounds)) * 2f * PI.toFloat()
        val flow = course.stream * Course.Far
        val seconds = course.turn * Course.Long
        slice.lay(n * 3.1f - flow, seconds * 0.19f + n * 1.3f, 1.9f)
        leaving.lay(n * 5.3f - flow * 1.125f, seconds * 0.13f + n * 1.7f, 1.15f)
    }

    /** Looks [u] of the way along it. */
    fun find(u: Float) {
        val place = u.coerceIn(0f, 1f) * (Columns - 1)
        val i = place.toInt().coerceAtMost(Columns - 2)
        val over = place - i
        val w = place / (Columns - 1) * course.long
        val turn = angle + w * Threads.of[own + Threads.Winds] + mix(cord[i], cord[i + 1], over) + 0.8f * slice.at(w * 1.9f)
        val side = Threads.of[own + Threads.Leaves]
        val away = if (side == 0f) 0f else max(0f, leaving.at(w * 1.15f) * 2.3f - 0.42f)
        y = mix(course.axis[i], course.axis[i + 1], over) + cos(turn) * mix(course.round[i], course.round[i + 1], over) * Threads.of[own + Threads.Lane] +
            away * side * 44f * (0.6f + 0.5f * course.energy) * course.unit * (1f - 0.5f * course.low)
        front = 0.5f + 0.5f * sin(turn)
    }

    companion object {
        const val Many = Threads.Many
        private const val Columns = 72

        /** Where among the colors of the wave a thread begins. */
        fun hue(n: Int) = Threads.of[n * Threads.Numbers + Threads.Hue]
    }
}
