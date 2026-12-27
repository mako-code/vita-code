package dev.mako.vita.code.ui.dock

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The words in a field as they are drawn there now. The field keeps it up to date. */
@Stable
class FieldWords {
    var layout: () -> TextLayoutResult? = { null }
    var scrolled: () -> Int = { 0 }
    var at: LayoutCoordinates? = null

    /** How far from the left edge of [at] the text begins. A short one stands at the right where people read from there. */
    var aside: () -> Float = { 0f }

    /** What lies under the words now, for whoever draws them once more somewhere else, as clearly as it is told. */
    var under: () -> DrawScope.(Float) -> Unit = { { } }

    /** How much of its height the box has room for at this moment, while it grows after the words. */
    var edge: (Int) -> Int = { it }
}

/**
 * What was written leaves the message box and becomes the message in the conversation. The words fade where they
 * were written, and the message itself, whole and as it will stay, comes up from behind the box to its place, wherever
 * that is by then. There is never more than one of it in sight, and nothing waits for it.
 */
@Stable
class Lift internal constructor() {
    internal class Flight(val key: String, val words: TextLayoutResult?, val under: DrawScope.(Float) -> Unit, val scrolled: Int, from: Offset, /** How far from the left edge of the field the words begin. */ private val aside: Float, val size: IntSize, private val box: FieldWords) {
        private var last = from

        /** Where the field is by now, or was last when it is gone, as with the page for a new thread. The keyboard can take the box along, and the words fade in it. */
        val place: Offset get() = (box.at?.takeIf { it.isAttached }?.positionInRoot()?.also { last = it } ?: last) + Offset(aside, 0f)

        val fade = Animatable(0f)
        val land = Animatable(0f)
        private var start = Float.NaN
        private var top = Float.MAX_VALUE

        /**
         * How far below its place at [here] the message is. It sets out from where the box is as the message gets its line, and only ever
         * goes up, also when the keyboard takes the box down meanwhile. A page that is still coming up can have that place below the
         * start. The message comes up with it then, or it would be seen behind the header.
         */
        fun way(here: Float): Float {
            if (start.isNaN()) start = place.y
            top = minOf(top, here + (start - here).coerceAtLeast(0f) * (1f - land.value))
            return top - here
        }
    }

    internal var flight by mutableStateOf<Flight?>(null)

    /** The message, once it is laid out. */
    internal var goal by mutableStateOf<LayoutCoordinates?>(null)
    internal var shown = false

    /** The message on its way. */
    val flying: String? get() = flight?.key

    /** How far the field is free again: what it says while it is empty waits for the words to be gone. */
    val clear: Float get() = flight?.takeIf { it.words != null }?.let { ease(it.fade.value * 2f - 1f) } ?: 1f

    /** Lets the words of [field] set out for the message [key]. Call it before the field is emptied, or say that they [stay] in it. */
    fun send(key: String, field: FieldWords, stay: Boolean = false) {
        val words = field.layout() ?: return
        val at = field.at?.takeIf { it.isAttached } ?: return
        if (!shown || words.layoutInput.text.isBlank()) return
        goal = null
        flight = Flight(key, words.takeIf { !stay }, field.under(), field.scrolled(), at.positionInRoot(), field.aside(), at.size, field)
    }

    /** How far the message still is from its place, in pixels. */
    internal fun left(): Float {
        val flight = flight ?: return 0f
        val goal = goal?.takeIf { it.isAttached } ?: return Float.MAX_VALUE
        return flight.way(goal.positionInRoot().y)
    }

    /** The message left the conversation, possibly before the spring came to rest. */
    fun finish(key: String) {
        if (flight?.key != key) return
        flight = null
        goal = null
    }

    internal suspend fun fly(flight: Flight) = coroutineScope {
        launch { flight.fade.animateTo(1f, tween(190, easing = LinearEasing)) }
        withTimeoutOrNull(900) { snapshotFlow { goal }.first { it != null } }
        // The way is long, so it may only end once less than half a pixel of it is left.
        flight.land.animateTo(1f, spring(dampingRatio = 1f, stiffness = 340f, visibilityThreshold = 0.0002f))
        if (this@Lift.flight !== flight) return@coroutineScope
        this@Lift.flight = null
        goal = null
    }
}

val LocalLift = staticCompositionLocalOf { Lift() }

private fun ease(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/** The words that were written, on their way out of the field. It is always there, so they show in the same picture in which the field lets go of them. */
@Composable
internal fun LiftedWords(lift: Lift) {
    val ink = Vita.colors.ink
    val here = remember { arrayOfNulls<LayoutCoordinates>(1) }
    lift.flight?.let { flight -> LaunchedEffect(flight) { lift.fly(flight) } }
    Spacer(
        Modifier.fillMaxSize().onPlaced { here[0] = it }.drawBehind {
            val flight = lift.flight ?: return@drawBehind
            val words = flight.words ?: return@drawBehind
            val place = here[0]?.takeIf { it.isAttached } ?: return@drawBehind
            val alpha = 1f - ease(flight.fade.value * 2f)
            if (alpha <= 0f) return@drawBehind
            val at = flight.place - place.positionInRoot() - Offset(0f, 10.dp.toPx() * flight.fade.value)
            translate(at.x, at.y) {
                clipRect(-flight.size.width.toFloat(), 0f, flight.size.width.toFloat(), flight.size.height.toFloat()) {
                    translate(top = -flight.scrolled.toFloat()) { flight.under(this, alpha) }
                    drawText(words, ink, Offset(0f, -flight.scrolled.toFloat()), alpha)
                }
            }
        },
    )
}

/** On all of the message [key]: it comes up from behind the box its words were written in. */
fun Modifier.catchesWords(key: String): Modifier = composed {
    val lift = LocalLift.current
    val mine by remember(lift, key) { derivedStateOf { lift.flight?.key == key } }
    if (!mine) return@composed Modifier
    Modifier.onPlaced { lift.goal = it }.layout { measurable, constraints ->
        val placed = measurable.measure(constraints)
        layout(placed.width, placed.height) {
            val flight = lift.flight
            // The conversation scrolls under it meanwhile. Asked for here, its place is that of this picture and not of the one before.
            val here = coordinates?.takeIf { it.isAttached }?.positionInRoot()
            val land = flight?.land?.value ?: 1f
            val way = if (flight == null || here == null) 0f else flight.way(here.y)
            placed.placeWithLayer(0, 0) {
                translationY = way
                alpha = if (here == null) 0f else ease(land * 6f)
            }
        }
    }
}

/** On what follows a message that is on its way: it comes once the message has left its place. */
fun Modifier.followsWords(lift: Lift): Modifier = graphicsLayer { alpha = if (lift.flight == null) 1f else 1f - ease((lift.left() - 2.dp.toPx()) / 12.dp.toPx()) }
