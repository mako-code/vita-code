package dev.mako.vita.code.ui.kit

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import dev.mako.vita.code.ui.motion.Beat
import kotlin.math.abs
import kotlin.math.exp
import kotlinx.coroutines.currentCoroutineContext

/**
 * A number that goes after its aim on a spring without overshoot. The aim may change on every frame, as
 * under a finger, and the way there goes on with the speed it has. Nothing is allocated while it moves.
 */
internal class Follow(start: Float = 0f) {
    var at by mutableFloatStateOf(start)
    var speed = 0f

    fun jump(to: Float) {
        at = to
        speed = 0f
    }

    /** One step of [seconds]. True once it has arrived, within [near]. */
    fun step(aim: Float, stiffness: Float, seconds: Float, near: Float): Boolean {
        val away = at - aim
        val push = speed + stiffness * away
        val fade = exp(-stiffness * seconds)
        val left = (away + push * seconds) * fade
        speed = (push - stiffness * (away + push * seconds)) * fade
        if (abs(left) < near && abs(speed) < near * 20f) {
            jump(aim)
            return true
        }
        at = aim + left
        return false
    }
}

/**
 * Calls [step] on every frame with the seconds since the last one, until it returns true. Without animations one long
 * step ends it. What comes back every second is [endless], and moves in the frames of the [Beat].
 */
internal suspend fun frames(endless: Boolean = false, step: (seconds: Float) -> Boolean) {
    val scale = currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f
    if (scale == 0f) {
        repeat(4) { if (step(60f)) return }
        return
    }
    var last = -1L
    // Inside the frame, so that what it moves is drawn in this one. Afterwards would be the next, between those of the [Beat].
    val move = { now: Long ->
        val seconds = if (last < 0) 1 / 120f else ((now - last) / 1e9f).coerceIn(0f, 0.034f)
        last = now
        step(seconds / scale)
    }
    if (endless) Beat.of.go { !move(it) } else while (true) if (withFrameNanos(move)) return
}
