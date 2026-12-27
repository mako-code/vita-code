package dev.mako.vita.code.first.film

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.pref

object FilmPrefs {
    /** It has begun once. From then on it only runs for somebody who asks for it. */
    val seen = pref("filmSeen", false)
}

/** Where the film is. Time alone decides what is shown, so a phone that misses frames shows fewer pictures and not a longer film. */
@Stable
class FilmClock(plays: Boolean) {
    /** Position in the original ten-second animation timeline. */
    var at by mutableFloatStateOf(if (plays) 0f else Film.Ends)
        private set

    /** How far a touch has led it to its end. */
    var rush by mutableFloatStateOf(0f)
        private set

    /** Seconds the wave has gone on since that touch. */
    private var beyond = 0f
    var rushes by mutableStateOf(false)
        private set
    val over: Boolean get() = at >= Film.Ends || rush >= 1f

    fun skip() { rushes = true }

    /** Goes to [seconds] at once, for a picture of it. */
    fun put(seconds: Float) { at = seconds.coerceIn(0f, Film.Ends) }

    /** [felt] hears of each moment the hand is to feel. */
    fun go(seconds: Float, felt: (Float) -> Unit = {}) {
        if (over) return
        if (rushes) {
            rush = (rush + seconds / RushTakes).coerceAtMost(1f)
            beyond += seconds
            return
        }
        val before = at
        // Preserve the launcher mark's handoff to the caret, even across a dropped frame.
        val handoff = (0.5f - before).coerceIn(0f, seconds)
        at = (before + handoff + (seconds - handoff) * PlaybackRate).coerceAtMost(Film.Ends)
        for (one in Beats) if (one > before && one <= at) felt(one)
    }

    fun lay(into: FilmMoment) {
        Film.at(at, into, rush)
        into.waveTime += beyond * 1.33f
    }

    private companion object {
        const val PlaybackRate = 1.65f
        const val RushTakes = 0.42f
        val Beats = floatArrayOf(Film.Loosens, Film.Arrives)
    }
}
