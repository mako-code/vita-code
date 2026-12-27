package dev.mako.vita.code.ui.kit

import android.os.SystemClock
import android.view.View
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.theme.LocalColors
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The white bar that shows what is chosen or lies under the finger. There is one for each group of choices.
 *
 * [glideOver] on the group draws it, [glideStop] on every choice tells where it may stand, and [glideTouch]
 * on the group lets a finger slide it. Its places are in the coordinates of the group.
 */
@Stable
class Glide internal constructor(private val scope: CoroutineScope, private val view: View) {
    private val stops = LinkedHashMap<Any, StopNode>()
    internal var ground: LayoutCoordinates? = null

    /** What the bar stands on while nobody touches it. */
    private var chosen: Any? = null

    /** The choice under the finger. */
    var under: Any? by mutableStateOf(null)
        private set

    /** The choice touched last, when it was let go, and whether the hand has felt it. */
    private var touched: Any? = null
    private var leftAt = 0L
    private var felt = false
    private var marked: Any? = null

    internal val left = Follow()
    internal val right = Follow()
    internal val top = Follow()
    internal val bottom = Follow()

    /** How much of its height the bar has. It opens and closes from its middle line, so words still turn exactly at its edge. */
    internal val open = Follow()

    /** True while the content is drawn for the second time, in the colors for the bar. */
    internal var inking = false

    private var aim = Rect.Zero
    private var job: Job? = null

    private val dp = view.resources.displayMetrics.density

    /** The choice at [place], in the coordinates of the group, for a finger that comes down there. The room between two choices belongs to the nearer one. */
    fun at(place: Offset): Any? = nearest(place, Meets * dp)

    /** The choice nearest to [place], if it is no farther than [reach]. One that can't be chosen has its room, too, and nothing is chosen there. */
    private fun nearest(place: Offset, reach: Float): Any? {
        var near: StopNode? = null
        var least = reach
        for (stop in stops.values) {
            val away = stop.away(place)
            if (away <= least && (near == null || away < least)) { least = away; near = stop }
        }
        return near?.takeIf { it.enabled }?.key
    }

    /**
     * The choice for a finger that slides. It has to be a little way beyond the one it is on before the next one gets the bar,
     * so a hand that trembles on a border stays with one. There is none only once it has left all of them.
     */
    private fun next(place: Offset): Any? {
        val now = stops[under ?: return at(place)] ?: return at(place)
        return if (now.enabled && now.away(place) <= Keeps * dp) now.key else nearest(place, Leaves * dp)
    }

    /** Moves the bar under a finger that slides to [place], or without a [tick] one that comes down there, and lets it go where no choice is. Returns the choice there. */
    fun over(place: Offset, tick: Boolean = true): Any? = (if (tick) next(place) else at(place)).also { touch(it, tick) }

    /** As [over], for a [place] in the coordinates of [other]. */
    internal fun over(other: LayoutCoordinates, place: Offset): Any? {
        val here = ground?.takeIf { it.isAttached && other.isAttached } ?: return null
        return over(here.localPositionOf(other, place))
    }

    /** As [over], for a [place] in the window, of a finger that came down somewhere else. */
    fun overFrom(place: Offset): Any? = ground?.takeIf { it.isAttached }?.let { over(place - it.positionInRoot()) }

    /** That finger lets go. Returns what it chose, if it is to [choose] and lies on something. */
    fun letGo(choose: Boolean): Any? {
        val key = under.takeIf { choose }
        if (key != null) settle() else touch(null)
        return key
    }

    /** Puts the bar on [key] for as long as something touches it. Null gives it back to what is chosen. */
    fun touch(key: Any?, tick: Boolean = false) {
        if (key == under) return
        if (key == null) leftAt = SystemClock.uptimeMillis()
        under = key
        if (key != null) {
            touched = key
            felt = tick
            if (tick) Haptics.tick(view)
        }
        move()
    }

    /** A tap on something that acts at once. */
    internal fun press() = Haptics.press(view)

    /** Ends a touch that chose something, once the choice has had the time to show. */
    internal fun settle() {
        val from = under
        scope.launch {
            if (chosen == null) delay(90) else repeat(2) { withFrameNanos { } }
            if (under == from) touch(null)
        }
    }

    internal fun put(stop: StopNode) {
        stops[stop.key] = stop
        if (stop.chosen) chosen = stop.key else if (chosen == stop.key) chosen = null
        if (stop.chosen && marked != stop.key) {
            // A choice that was made by a touch is felt once, as the bar sets off. One that was slid to has been felt already.
            val own = touched == stop.key && (under == stop.key || SystemClock.uptimeMillis() - leftAt < OwnMs)
            if (own && !felt) Haptics.tick(view)
            if (own) felt = true
            marked = stop.key
        } else if (!stop.chosen && marked == stop.key) marked = null
        move()
    }

    internal fun remove(stop: StopNode) {
        if (stops[stop.key] !== stop) return
        stops.remove(stop.key)
        if (chosen == stop.key) chosen = null
        if (under == stop.key) under = null
        move()
    }

    /** A choice that is laid out anew takes the bar along at once. */
    internal fun moved(stop: StopNode) {
        if (stop.key != (under ?: chosen)) return
        val rect = stop.rect() ?: return
        if (job?.isActive != true && open.at > 0f && !aim.isEmpty) {
            left.at += rect.left - aim.left
            right.at += rect.right - aim.right
            top.at += rect.top - aim.top
            bottom.at += rect.bottom - aim.bottom
            aim = rect
        } else {
            move()
        }
    }

    internal fun move() {
        if (job?.isActive == true) return
        // The first choice of all is simply there.
        val still = open.at == 0f && under == null
        job = scope.launch { frames { step(if (still && open.at == 0f) 60f else it) } }
    }

    private fun step(seconds: Float): Boolean {
        val rect = (under ?: chosen)?.let { stops[it] }?.rect()
        if (rect == null) return open.step(0f, 46f, seconds, 0.01f)
        if (open.at == 0f) {
            left.jump(rect.left); right.jump(rect.right); top.jump(rect.top); bottom.jump(rect.bottom)
            // A touch is answered on the very next frame.
            open.at = 0.6f
        }
        val across = rect.center.x - (left.at + right.at) / 2
        val down = rect.center.y - (top.at + bottom.at) / 2
        aim = rect
        // The edge in front is faster than the one behind, which is all the stretching there is.
        val a = left.step(rect.left, if (across < 0f) Front else Back, seconds, 0.25f)
        val b = right.step(rect.right, if (across > 0f) Front else Back, seconds, 0.25f)
        val c = top.step(rect.top, if (down < 0f) Front else Back, seconds, 0.25f)
        val d = bottom.step(rect.bottom, if (down > 0f) Front else Back, seconds, 0.25f)
        val e = open.step(1f, 60f, seconds, 0.005f)
        return a && b && c && d && e
    }

    /** How near the bar is to the line at [line] in [place], from 1 where it touches it to 0. Hairlines give way to it. */
    internal fun nearness(place: LayoutCoordinates?, line: Float, reach: Float): Float {
        if (open.at <= 0f) return 0f
        val here = ground?.takeIf { it.isAttached } ?: return 0f
        val y = here.localPositionOf(place?.takeIf { it.isAttached } ?: return 0f, Offset(0f, line)).y
        val away = if (y < top.at) top.at - y else if (y > bottom.at) y - bottom.at else 0f
        return (1f - away / reach).coerceIn(0f, 1f) * open.at.coerceAtMost(1f)
    }

    private companion object {
        const val OwnMs = 600L

        // In dp: how near a choice a finger has to come down, how far beyond its edge the bar stays with it, and how far from all of them it goes back.
        const val Meets = 6f
        const val Keeps = 6f
        const val Leaves = 16f
        const val Front = 44f
        const val Back = 31f
    }
}

@Composable
fun rememberGlide(): Glide {
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    return remember(view) { Glide(scope, view) }
}

/** The bar of the group of rows around this. */
internal val LocalGlide = staticCompositionLocalOf<Glide?> { null }

/** On the group: draws the bar over the content, and the content once more in the bar's own ink, cut off at its edge. The choices may [pass][passes] the edge of the card they are on. */
fun Modifier.glideOver(glide: Glide, corner: Dp = 16.dp, passes: Boolean = true): Modifier = this then OverElement(glide, corner, passes)

/** On each choice. [chosen] keeps the bar here while nobody touches the group. */
fun Modifier.glideStop(glide: Glide, key: Any, chosen: Boolean = false, enabled: Boolean = true): Modifier = this then StopElement(glide, key, chosen, enabled)

/** On each choice of a group that is touched as a whole: a real key gets to it, takes the bar along and makes the choice. Once a finger is there again the bar goes back. */
@Composable
fun Modifier.glideKeys(glide: Glide, key: Any, enabled: Boolean = true, onChoose: () -> Unit): Modifier {
    val mode = LocalInputModeManager.current
    return onKeyEvent { event -> (enabled && event.isPress()).also { if (it) onChoose() } }
        .onFocusChanged { if (it.isFocused) glide.touch(key) else if (glide.under == key) glide.touch(null) }
        .focusProperties { canFocus = mode.inputMode == InputMode.Keyboard }.focusable(enabled)
}

/**
 * For a ground or a line inside the group, which the bar covers and must not draw again in its own ink.
 * Works only without a graphics layer between it and the group.
 */
fun Modifier.beneathGlide(glide: Glide?, draw: DrawScope.() -> Unit): Modifier = drawBehind { if (glide?.inking != true) draw() }

/**
 * On the same element as [glideOver]: a finger puts the bar on a choice, slides it on and chooses where it
 * lets go. Letting go beside every choice chooses nothing, and so does a finger that turns out to scroll. Menus
 * are there to be slid through in any direction. A group [inPage] has to be meant, see [awaitMeant].
 */
fun Modifier.glideTouch(glide: Glide, enabled: Boolean = true, inPage: Boolean = false, onChoose: (Any) -> Unit): Modifier = if (!enabled) this else pointerInput(glide, inPage, onChoose) {
    if (inPage) awaitEachGesture {
        val down = awaitFirstDown()
        if (glide.at(down.position) == null) return@awaitEachGesture
        down.consume()
        var chosen: Any? = null
        try {
            when (awaitMeant(down) { glide.over(down.position, tick = false) }) {
                Meant.Touch -> {
                    currentEvent.changes.forEach { it.consume() }
                    chosen = glide.over(down.position, tick = false)
                }
                Meant.Slide -> {
                    // Where it came down it has not moved anything yet.
                    glide.over(down.position, tick = false)
                    if (slideOn(down) { glide.over(it.position) } != null) chosen = glide.under
                }
                Meant.Nothing -> Unit
            }
            chosen?.let(onChoose)
        } finally {
            if (chosen != null) glide.settle() else glide.touch(null)
        }
    } else awaitEachGesture {
        val down = awaitFirstDown()
        val first = glide.over(down.position, tick = false) ?: return@awaitEachGesture
        down.consume()
        var slid = false
        var done = false
        try {
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (change.isConsumed) break
                if (!change.pressed) {
                    change.consume()
                    val key = glide.under ?: break
                    done = true
                    if (!slid) glide.press()
                    onChoose(key)
                    break
                }
                if (glide.over(change.position) != first) slid = true
                // Once it slides it belongs to the bar, and nothing around it may scroll.
                if (slid) change.consume() else if (awaitPointerEvent(PointerEventPass.Final).changes.any { it.isConsumed }) break
            }
        } finally {
            if (done) glide.settle() else glide.touch(null)
        }
    }
}

private data class StopElement(val glide: Glide, val key: Any, val chosen: Boolean, val enabled: Boolean) : ModifierNodeElement<StopNode>() {
    override fun create() = StopNode(glide, key, chosen, enabled)
    override fun update(node: StopNode) = node.change(glide, key, chosen, enabled)
}

internal class StopNode(private var glide: Glide, var key: Any, var chosen: Boolean, var enabled: Boolean) : Modifier.Node(), GlobalPositionAwareModifierNode {
    private var place: LayoutCoordinates? = null

    fun change(glide: Glide, key: Any, chosen: Boolean, enabled: Boolean) {
        if (glide !== this.glide || key != this.key) this.glide.remove(this)
        this.glide = glide
        this.key = key
        this.chosen = chosen
        this.enabled = enabled
        glide.put(this)
    }

    override fun onAttach() = glide.put(this)

    override fun onDetach() {
        glide.remove(this)
        place = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        place = coordinates
        glide.moved(this)
    }

    /** How far [place] is from it, 0 inside. */
    fun away(place: Offset): Float {
        val rect = rect() ?: return Float.MAX_VALUE
        return hypot(maxOf(rect.left - place.x, place.x - rect.right, 0f), maxOf(rect.top - place.y, place.y - rect.bottom, 0f))
    }

    fun rect(): Rect? {
        val ground = glide.ground?.takeIf { it.isAttached } ?: return null
        return place?.takeIf { it.isAttached }?.let { ground.localBoundingBoxOf(it, clipBounds = false) }
    }
}

private data class OverElement(val glide: Glide, val corner: Dp, val passes: Boolean) : ModifierNodeElement<OverNode>() {
    override fun create() = OverNode(glide, corner, passes)
    override fun update(node: OverNode) {
        node.glide = glide
        node.corner = corner
        node.passes = passes
        node.invalidateDraw()
    }
}

private class OverNode(var glide: Glide, var corner: Dp, var passes: Boolean) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private val path = Path()
    private val paint = Paint()
    private var painted: VitaColors? = null

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val first = glide.ground == null
        glide.ground = coordinates
        if (first) glide.move()
    }

    override fun ContentDrawScope.draw() {
        val open = (glide.bottom.at - glide.top.at) / 2 * glide.open.at
        if (open < 0.5f) return drawContent()
        val line = (glide.top.at + glide.bottom.at) / 2
        val whole = Rect(glide.left.at, line - open, glide.right.at, line + open)
        val bar = heldBy(whole, glide.ground, passes, this)
        // Words of its row do not look out beside a bar that ends before them.
        if (bar == whole) drawContent() else clipRect(whole.left, whole.top, whole.right, whole.bottom, ClipOp.Difference) { this@draw.drawContent() }
        val left = bar.left
        val right = bar.right
        val half = bar.height / 2
        if (half < 0.5f || right - left < 1f) return
        val middle = bar.center.y
        val colors = currentValueOf(LocalColors)
        if (painted !== colors) {
            painted = colors
            paint.colorFilter = ColorFilter.colorMatrix(barInk(colors))
        }
        val round = CornerRadius(corner.toPx().coerceAtMost(half))
        drawRoundRect(colors.accent, Offset(left, middle - half), Size(right - left, half * 2), round)
        path.rewind()
        path.addRoundRect(RoundRect(left, middle - half, right, middle + half, round))
        clipPath(path) {
            val canvas = drawContext.canvas
            canvas.saveLayer(Rect(left, middle - half, right, middle + half), paint)
            glide.inking = true
            this@draw.drawContent()
            glide.inking = false
            canvas.restore()
        }
    }
}

/**
 * Turns the colors for the page into those for the bar. Ink becomes the ink of the bar and muted words stay
 * a step quieter. Only how light a color is changes, so green still says added and red still says removed.
 */
internal fun barInk(colors: VitaColors): ColorMatrix {
    fun light(color: Color) = Red * color.red + Green * color.green + Blue * color.blue
    val ink = light(colors.onAccent)
    val muted = ink + (light(colors.accent) - ink) * 0.33f
    val slope = (ink - muted) / (light(colors.ink) - light(colors.muted))
    val lift = (ink - slope * light(colors.ink)) * 255f
    val r = (slope - 1f) * Red
    val g = (slope - 1f) * Green
    val b = (slope - 1f) * Blue
    return ColorMatrix(floatArrayOf(1f + r, g, b, 0f, lift, r, 1f + g, b, 0f, lift, r, g, 1f + b, 0f, lift, 0f, 0f, 0f, 1f, 0f))
}

private const val Red = 0.2126f
private const val Green = 0.7152f
private const val Blue = 0.0722f
