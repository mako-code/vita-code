package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.animate
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the first of several pages beside each other had grown out of. Only that page closes back into it. */
internal class Started(val screen: Any?, val origin: Rect?, val radius: Float)

/** The place of a page in a row of pages. */
@Stable
internal class Seat(private val row: Beside<*>, val slot: Int) {
    /** How many widths it is from the front, more than 0 when it comes next. */
    val away: Float get() = slot - row.at

    /** How much of the page it lies beside is gone. The first of them is the ground of the others. */
    val cover: Float get() = if (row.first(this)) 1f else (1f - abs(away)).coerceIn(0f, 1f)
}

/**
 * How many widths the page around this is from the front, more than 0 when it comes next and 0 while no other stands beside
 * it. What is to stay where it is on the screen goes back by as much. Read while drawing.
 */
val LocalAside = staticCompositionLocalOf<() -> Float> { { 0f } }

/**
 * Pages that stand beside the one in front of a [stage] and come along when that is pushed aside. The page in front stays
 * the one it is until it is let go. One that was changed for its neighbour is gone afterwards, so Back leads to where the
 * first of them came from. Read while drawing, it can be held, turned round or thrown on at any moment.
 */
@Stable
class Beside<S> internal constructor(private val stage: Stage<S>) {
    /** Which seat is in front, with fractions between two. */
    internal var at by mutableFloatStateOf(0f)
        private set
    private var aim = 0
    private var grip = 0f
    private var job: Job? = null

    /** Whether more than one page is there. */
    val moving: Boolean get() = stage.layers.any { it.seat != null }

    internal fun first(seat: Seat): Boolean = stage.layers.firstOrNull { it.seat != null }?.seat === seat

    private fun on(slot: Int): Layer<S>? = stage.layers.firstOrNull { it.seat?.slot == slot }

    /** A finger takes the page, wherever it is. */
    fun hold() {
        job?.cancel()
        job = null
        if (!moving) {
            aim = 0
            at = 0f
        }
        grip = at
    }

    /**
     * It has pulled by [share] of the width since, more than 0 towards the next page. [screen] is what stands before (-1)
     * or after (1) the page in front, and [ahead] stands in for it while it is built. Without one the page gives a little.
     * Answers whether letting go here would lead to the neighbour.
     */
    fun pull(share: Float, screen: (Int) -> S?, ahead: @Composable (S) -> Unit): Boolean {
        val wanted = (grip + share).coerceIn(aim - 1f, aim + 1f)
        val side = sign(wanted - aim).toInt()
        val there = side != 0 && (on(aim + side) != null || sit(side, screen, ahead))
        at = if (there) wanted else aim + (wanted - aim) * Gives
        prune()
        return there && abs(at - aim) > Half
    }

    private fun sit(side: Int, screen: (Int) -> S?, ahead: @Composable (S) -> Unit): Boolean {
        val front = stage.layers.lastOrNull { !it.leaving } ?: return false
        val next = screen(side) ?: return false
        if (front.seat == null) {
            front.seat = Seat(this, aim)
            if (front.started == null) front.started = Started(front.screen, front.origin, front.originRadius)
        }
        stage.sit(next, Seat(this, aim + side), front.started) { ahead(next) }
        return true
    }

    /** Lets go of it with [speed] in widths a second. Answers whether that leads to the neighbour. */
    fun letGo(speed: Float): Boolean {
        val way = at - aim
        val on = if (abs(speed) > Throw) speed * way > 0f else abs(way) > Half
        val to = if (on) aim + sign(way).toInt() else aim
        val next = on(to)
        val changes = to != aim && next != null
        if (changes) {
            on(aim)?.leaving = true
            next!!.leaving = false
            aim = to
        }
        val target = aim.toFloat()
        job = stage.scope.launch {
            animate(at, target, speed, Springs.passage()) { value, _ ->
                at = value
                prune()
            }
            rest()
        }
        return changes
    }

    /** Goes to the neighbour on that side without a finger. */
    fun go(side: Int, screen: (Int) -> S?, ahead: @Composable (S) -> Unit) {
        hold()
        pull(side * 0.001f, screen, ahead)
        letGo(side * Throw * 1.01f)
    }

    /** Whatever else is to happen on the stage begins with one page in front. */
    internal fun finish() {
        if (!moving) return
        job?.cancel()
        at = aim.toFloat()
        rest()
    }

    /** One that is well out of sight goes, and the page that comes after it is the ground from then on. A finger that trembles between two sides does not reach that far. */
    private fun prune() {
        for (index in stage.layers.lastIndex downTo 0) stage.layers[index].let { one -> one.seat?.let { if (it.slot != aim && abs(it.slot - at) > OutOfSight) stage.drop(one) } }
    }

    private fun rest() {
        for (index in stage.layers.lastIndex downTo 0) stage.layers[index].let { one -> if (one.seat != null && one.seat?.slot != aim) stage.drop(one) }
        stage.layers.forEach {
            it.seat = null
            it.ahead = null
        }
    }

    private companion object {
        const val Half = 0.5f
        const val OutOfSight = 1.2f

        /** At the end of the row a page goes along this much. */
        const val Gives = 0.16f

        /** Widths a second that count as a throw. */
        const val Throw = 1.1f
    }
}
