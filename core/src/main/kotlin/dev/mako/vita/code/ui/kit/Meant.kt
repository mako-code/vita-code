package dev.mako.vita.code.ui.kit

import android.os.SystemClock
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import kotlin.math.abs
import kotlin.math.sign

/** What a finger wants of something that lies in a page: to touch it, to slide it to the side, or nothing, because it only passes on its way through the page. */
enum class Meant { Touch, Slide, Nothing }

/** So many times further to the side than up or down goes a finger that slides something. */
private const val Aside = 1.6f

/** After so long a finger is told what it rests on. One that scrolls is on its way by then. */
private const val RestMs = 90L

/**
 * Waits until it is clear what the finger that came [down] wants. Everything in a page that can be slid asks this
 * first, so that nothing changes under a hand that reads on. The change that made it clear is the current event, and
 * is used up when it slides. [onRest] is called when the finger rests, before anything is clear.
 */
suspend fun AwaitPointerEventScope.awaitMeant(down: PointerInputChange, onRest: () -> Unit = {}): Meant {
    var rested = false
    while (true) {
        val event = if (rested) awaitPointerEvent() else withTimeoutOrNull((RestMs - (SystemClock.uptimeMillis() - down.uptimeMillis)).coerceAtLeast(1)) { awaitPointerEvent() }
        if (event == null) {
            rested = true
            onRest()
            continue
        }
        val change = event.changes.firstOrNull { it.id == down.id } ?: return Meant.Nothing
        if (change.isConsumed) return Meant.Nothing
        if (!change.pressed) return Meant.Touch
        val way = change.position - down.position
        if (way.getDistance() > viewConfiguration.touchSlop) return if (abs(way.x) > abs(way.y) * Aside) Meant.Slide.also { change.consume() } else Meant.Nothing
        if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) return Meant.Nothing
    }
}

/** Follows the finger that came [down] after it began to slide. [onMove] gets every place it comes to. Answers how fast it was let go to the side, in pixels a second, or null when somebody else took it. */
suspend fun AwaitPointerEventScope.slideOn(down: PointerInputChange, onMove: (PointerInputChange) -> Unit): Float? {
    val speed = VelocityTracker().apply { addPointerInputChange(down) }
    var change = currentEvent.changes.firstOrNull { it.id == down.id } ?: return null
    while (true) {
        speed.addPointerInputChange(change)
        onMove(change)
        change.consume()
        if (!change.pressed) return speed.calculateVelocity().x
        change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }?.takeIf { !it.isConsumed } ?: return null
    }
}

/**
 * Something in a page that slides to the side with the finger, and only for one that clearly means it. [onSlide] gets
 * pixels, and [onTouch], for something without a touch of its own, the place in it. [onStop] gets pixels a second when
 * the finger let go, and null when the touch was taken away, which confirms nothing.
 */
fun Modifier.sideways(key: Any?, enabled: Boolean = true, onTouch: ((Offset) -> Unit)? = null, onStart: () -> Unit = {}, onStop: (Float?) -> Unit, onSlide: (Float) -> Unit): Modifier = if (!enabled) this else composed {
    val touch by rememberUpdatedState(onTouch)
    val start by rememberUpdatedState(onStart)
    val stop by rememberUpdatedState(onStop)
    val slide by rememberUpdatedState(onSlide)
    pointerInput(key) {
        awaitEachGesture {
            // A row takes the down for its own touch, and may still be slid.
            val down = awaitFirstDown(requireUnconsumed = touch != null)
            when (awaitMeant(down)) {
                Meant.Touch -> touch?.let { it(down.position); currentEvent.changes.forEach { change -> change.consume() } }
                Meant.Nothing -> Unit
                Meant.Slide -> {
                    start()
                    var first = true
                    var speed: Float? = null
                    try {
                        speed = slideOn(down) { change ->
                            // It starts from where it was clear, without a jump.
                            if (first) slide((change.position.x - down.position.x).let { it - viewConfiguration.touchSlop.coerceAtMost(abs(it)) * sign(it) }) else slide(change.positionChange().x)
                            first = false
                        }
                    } finally {
                        stop(speed)
                    }
                }
            }
        }
    }
}
