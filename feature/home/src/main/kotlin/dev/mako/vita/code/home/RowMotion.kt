package dev.mako.vita.code.home

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.motion.Springs

/** How long [Springs.spatial] takes to clear a new row's place, but for the padding between two rows. */
private const val PlaceOpens = 160

/** [then], after a wait. A spring has no delay of its own. */
internal class After<T>(private val millis: Int, private val then: FiniteAnimationSpec<T>) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> {
        val inner = then.vectorize(converter)
        val wait = millis * 1_000_000L
        return object : VectorizedFiniteAnimationSpec<V> {
            override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V) = wait + inner.getDurationNanos(initialValue, targetValue, initialVelocity)

            override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V) =
                if (playTimeNanos < wait) initialValue else inner.getValueFromNanos(playTimeNanos - wait, initialValue, targetValue, initialVelocity)

            override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V) =
                if (playTimeNanos < wait) initialVelocity else inner.getVelocityFromNanos(playTimeNanos - wait, initialValue, targetValue, initialVelocity)
        }
    }
}

private val Enter: FiniteAnimationSpec<Float> = After(PlaceOpens, Springs.settle())

/** Gone before the next row has moved up into its words. */
internal val Leave: FiniteAnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 3_000f)

/**
 * Rows make room for each other, and nothing flies in. A new row lies under the next one, which is
 * solid and uncovers it by moving away, or beyond the edge of its card, which comes to it. What is in no card that was
 * there [fades] in once its place is open, so that words never lie on words.
 */
internal fun Modifier.settling(scope: LazyItemScope, fades: Boolean = true): Modifier = with(scope) {
    this@settling.animateItem(fadeInSpec = if (fades) Enter else null, placementSpec = Springs.spatial(), fadeOutSpec = Leave)
}

/**
 * What fades in when these [keys] take the place of those [before]: all that is new and is not a row of a card that was
 * there. Such a row is uncovered by the next one or by the edge of the card, but not where the rows are [clear] and lie
 * on one surface. On the first load nothing fades.
 */
internal fun fading(before: Set<String>?, keys: List<String>, places: List<CardPlace?>, clear: Set<String> = emptySet()): Set<String> = buildSet {
    if (before == null) return@buildSet
    val card = ArrayList<String>()
    fun close() {
        if (card.none { it in before }) addAll(card)
        card.clear()
    }
    keys.forEachIndexed { index, key ->
        val place = places[index]
        if (place == null || place.first && place.last || key in clear) { if (key !in before) add(key) } else {
            if (place.first) close()
            card += key
            if (place.last) close()
        }
    }
    close()
}
