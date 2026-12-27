package dev.mako.vita.code.ui.effort

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.ui.strand.smooth
import kotlin.math.abs

/** One choice of how hard an agent thinks. An [endless] one keeps going by itself. */
@Immutable
data class EffortLevel(val id: String, val name: String, val endless: Boolean = false)

/** The least the scene shows, so that the lowest level is calm and not dead. */
internal const val LeastEnergy = 0.12f

/** How much is going on at [place], which counts in levels and may lie between two of them. */
internal fun List<EffortLevel>.energyAt(place: Float): Float {
    val top = indexOfLast { !it.endless }
    if (top < 0) return 1f
    // A single level says nothing about being high or low.
    if (top == 0) return if (size == 1) 0.55f else LeastEnergy + (1f - LeastEnergy) * place.coerceIn(0f, 1f)
    return LeastEnergy + (1f - LeastEnergy) * (place / top).coerceIn(0f, 1f)
}

/** How far up the level at [index] is, from 0 to 1. The endless one is no higher than the one below it. */
internal fun List<EffortLevel>.shareOf(index: Int): Float {
    val top = indexOfLast { !it.endless }
    return if (top <= 0) 1f else (index.toFloat() / top).coerceAtMost(1f)
}

/** How far [place] is on a level without an end: 1 there, 0 on every other. */
internal fun List<EffortLevel>.endlessAt(place: Float): Float {
    var most = 0f
    for (index in indices) if (this[index].endless) most = maxOf(most, 1f - abs(place - index))
    return smooth(most)
}

/** The level nearest to [share], from 0 at the start of the slider to 1 at its end. */
internal fun List<EffortLevel>.nearest(share: Float): Int = if (size < 2) 0 else Math.round(share.coerceIn(0f, 1f) * lastIndex)

/** Where a finger at [x] is on a track whose ends lie [margin] from both sides, from 0 to 1 in reading direction. Beyond the ends it goes on. */
internal fun shareAt(x: Float, width: Float, margin: Float, rtl: Boolean): Float {
    val share = (x - margin) / (width - 2 * margin).coerceAtLeast(1f)
    return if (rtl) 1f - share else share
}

/** The bar holds on to a level a little: [place] between two of them goes slower near one and catches up half way. */
internal fun giveWay(place: Float): Float {
    val level = Math.round(place)
    val off = place - level
    return level + off * (0.5f + 2f * off * off)
}
