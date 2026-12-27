package dev.mako.vita.code.ui.play

import android.os.SystemClock
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntSize
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.play.grow.GrowthStore
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.How
import kotlin.math.abs
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** So long a pet that was touched is taken up with that. */
const val TouchedMs = 1_300L

/**
 * Only a down inside [hits] starts an interaction. The page sees the same stream until the hand has
 * settled or moved sideways. A finger that starts in the field always belongs to the field.
 */
@Composable
fun Modifier.petted(
    life: PetLife,
    calm: () -> Boolean,
    onTouch: (Float, Float) -> Unit,
    hits: (Float, Float) -> Boolean = { _, _ -> true },
    onStroked: (seconds: Float) -> Unit,
): Modifier {
    val view = LocalView.current
    val stroked by rememberUpdatedState(onStroked)
    val strokes = remember(life, view) { Stroking(life, view) { stroked(it) } }
    return this then HandElement(calm, onTouch, hits, strokes)
}

/** Whether what a pet sits on has not moved for a moment. Before that a finger means the page, and not the pet. */
@Stable
class Calm {
    private var moved = 0L

    /** It has just moved. */
    fun stir() { moved = SystemClock.uptimeMillis() }

    val now: Boolean get() = SystemClock.uptimeMillis() - moved > CalmMs

    private companion object { const val CalmMs = 300L }
}

/** Tells the growth of a stroke, if it was one: a finger that only slips over a pet has not stroked it. True if it was. */
fun GrowthStore.stroked(seconds: Float): Boolean {
    if (seconds < Strokes) return false
    did(Deed.Care, "${System.currentTimeMillis()}", How.Stroke)
    return true
}

private const val Strokes = 0.7f

private data class HandElement(val calm: () -> Boolean, val onTouch: (Float, Float) -> Unit, val hits: (Float, Float) -> Boolean, val strokes: Stroking) : ModifierNodeElement<HandNode>() {
    override fun create() = HandNode(calm, onTouch, hits, strokes)
    override fun update(node: HandNode) {
        node.calm = calm
        node.onTouch = onTouch
        node.hits = hits
        if (node.strokes !== strokes) { node.onCancelPointerInput(); node.strokes = strokes }
    }
}

/** A finger on the pet, as [Hand] understands it. The list below feels everything that is not meant for the pet. */
private class HandNode(var calm: () -> Boolean, var onTouch: (Float, Float) -> Unit, var hits: (Float, Float) -> Boolean, var strokes: Stroking) : Modifier.Node(), PointerInputModifierNode {
    private val hand = Hand()
    private var rest: Job? = null

    override fun sharePointerInputWithSiblings() = true

    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) {
        if (pass != PointerEventPass.Main) return
        val finger = pointerEvent.changes.singleOrNull() ?: return onCancelPointerInput()
        val density = requireDensity().density
        val x = finger.position.x / density
        val y = finger.position.y / density
        val half = bounds.width / density / 2f
        val high = 1f - finger.position.y / bounds.height
        if (finger.changedToDown()) {
            // Compose can expand a short target into the field below it. Only a down on the pet belongs here.
            if (x < 0f || x >= 2f * half || high <= 0f || high > 1f || !hits(x, y)) return onCancelPointerInput()
            hand.down(x, y, calm())
            rest?.cancel()
            rest = coroutineScope.launch {
                delay(ViewConfiguration.getLongPressTimeout().toLong())
                if (hand.rests()) {
                    strokes.hold((x - half) / half, high, x)
                    delay(820)
                    strokes.purr(0.44f)
                    delay(1_400)
                    strokes.purr(0.26f)
                }
            }
            return
        }
        if (hand.does == Hand.Does.Nothing) return
        if (finger.isConsumed && hand.does == Hand.Does.Waits) return onCancelPointerInput()
        if (finger.changedToUp()) {
            // The list below would take it for a touch beside the message and close the keyboard.
            finger.consume()
            val short = hand.up()
            left()
            if (short) onTouch((x - half) / half, high)
            return
        }
        if (hand.move(x, y)) finger.consume()
        if (hand.does == Hand.Does.Strokes || hand.does == Hand.Does.Held) {
            if (hand.does == Hand.Does.Strokes) rest?.cancel()
            strokes.on((x - half) / half, high, x)
        } else if (hand.does == Hand.Does.Nothing) left()
    }

    private fun left() {
        rest?.cancel()
        rest = null
        strokes.off()
    }

    override fun onCancelPointerInput() {
        hand.cancel()
        left()
    }

    override fun onDetach() = onCancelPointerInput()
}

/** Hands the way of a finger to the pet, and says to the finger what it feels. */
private class Stroking(private val life: PetLife, private val view: View, private val onLeft: (Float) -> Unit) {
    private var on = false
    private var way = 0f
    private var last = 0f
    private var lastAt = 0L

    /** When this hand came, and what the strokes right before it make together. By the clock, since without animations the pet has no time of its own. */
    private var came = 0L
    private var gone = 0L
    private var before = 0L

    fun hold(along: Float, high: Float, x: Float) {
        Haptics.tick(view)
        on(along, high, x)
    }

    fun purr(strength: Float) {
        if (on && SystemClock.uptimeMillis() - lastAt > 320L) Haptics.stroke(view, strength)
    }

    /** [along] is from -1 to 1 beside the middle of the pet, [x] in dp. */
    fun on(along: Float, high: Float, x: Float) {
        val at = SystemClock.uptimeMillis()
        if (!on) {
            on = true
            way = 0f; last = x; lastAt = at; came = at
            if (at - gone > BreakMs) before = 0
        }
        way += abs(x - last)
        val fast = way / (at - lastAt).coerceAtLeast(1L)
        if (way >= Each) {
            // Fur says more to a quick hand.
            Haptics.stroke(view, (0.4f + fast * 0.9f).coerceAtMost(1f))
            way = 0f
            lastAt = at
        }
        last = x
        life.change { stroke(along, high, fast * 2.4f) }
    }

    fun off() {
        if (!on) return
        on = false
        gone = SystemClock.uptimeMillis()
        before += gone - came
        life.change { leave() }
        val long = before / 1000f
        // What has counted once begins anew, or a finger that slips over it right after would count as a whole stroke.
        if (long >= Strokes) before = 0
        onLeft(long)
    }

    private companion object {
        const val Each = 6f

        /** Somebody who strokes over and over lifts the finger in between. */
        const val BreakMs = 800L
    }
}
