package dev.mako.vita.code.ui.motion

import android.provider.Settings
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

/** Whether the phone's animations are off. */
@Composable
fun rememberStill(): Boolean {
    val context = LocalContext.current
    return remember { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

/**
 * From 0 to 1 in [ms], over and over, and [back] again if it breathes. It is the only motion that is no spring, for
 * something that goes on without an end. It rests at [rest] while it is not [active] and for people who turned
 * animations off, and stays where it is under another page. All that go [together] in the same time are in step. Read it
 * while drawing.
 */
@Composable
fun rememberLoop(ms: Int, active: Boolean = true, back: Boolean = false, rest: Float = 1f, together: Boolean = false): State<Float> {
    if (!active || rememberStill()) return remember(rest) { mutableFloatStateOf(rest) }
    val loop = remember(ms, back, together) { Turning(if (together) Rounds.getOrPut(ms) { Round(ms) } else Round(ms), back) }
    val covered = LocalCovered.current
    if (LocalOnTop.current) LaunchedEffect(loop, covered) { covered.orElse { loop.run() } }
    return loop.at
}

/** Only touched on the main thread. */
private val Rounds = HashMap<Int, Round>()

/** Where something is on its way that begins anew every [ms]. It stands still while nobody looks. */
private class Round(ms: Int) {
    val turn = ms * 1_000_000L

    /** Nanoseconds since it began, or since it last breathed in. */
    var gone = 0L
        private set
    private var last = 0L

    fun step(now: Long) {
        val since = now - last
        last = now
        if (since in 1..Pause) gone = (gone + since).mod(turn * 2)
    }

    private companion object {
        /** After this nobody has looked. */
        const val Pause = 500_000_000L
    }
}

private class Turning(private val round: Round, private val back: Boolean) {
    val at = mutableFloatStateOf(place())

    private fun place(): Float {
        val share = (round.gone % round.turn) / round.turn.toFloat()
        return if (!back) share else FastOutSlowInEasing.transform(if (round.gone >= round.turn) 1f - share else share)
    }

    suspend fun run() = Beat.of.go { now ->
        round.step(now)
        at.floatValue = place()
        true
    }
}
