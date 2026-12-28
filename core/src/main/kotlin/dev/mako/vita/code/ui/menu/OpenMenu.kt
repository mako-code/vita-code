package dev.mako.vita.code.ui.menu

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.icon.IconPlay
import dev.mako.vita.code.ui.kit.Follow
import dev.mako.vita.code.ui.kit.Glide
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

/** One page of an open menu. [entry] is the choice it came from, and [from] where its name stood. */
@Stable
internal class Level(val entry: Entry?, groups: List<List<Entry>>, val glide: Glide) {
    val scroll = ScrollState(0)
    var groups by mutableStateOf(groups)
        private set

    fun replace(next: List<List<Entry>>, strip: List<List<Entry>>) {
        val before = led ?: glide.under as? Entry
        groups = next
        names.clear()
        places.clear()
        plays.clear()
        led = before?.let { old -> (strip + next).asSequence().flatten().firstOrNull { it.icon == old.icon && it.name == old.name } }
    }

    /** Where the name of every choice stands, for the page it may open. */
    val names = HashMap<Entry, LayoutCoordinates>()
    var from: Rect? = null

    /** Where a real key goes on when this page comes: to what led away from it before, or to its first choice, or to anything there is on it. */
    val whole = FocusRequester()
    val first = FocusRequester()
    var led: Entry? = null
    private val places = HashMap<Entry, FocusRequester>()
    fun place(entry: Entry): FocusRequester = places.getOrPut(entry) { FocusRequester() }

    /** What sets off the one movement of each icon. */
    private val plays = HashMap<Entry, IconPlay>()
    fun play(entry: Entry): IconPlay = plays.getOrPut(entry) { IconPlay() }

    /** Its height, which follows on a spring when something in it grows. */
    val tall = Follow()
    var high by mutableIntStateOf(0)
}

private class Root(val source: Menu, val confirmationKey: Any? = null) {
    /** The lines of tiles. One alone would be as wide as the menu, so it joins the others, or is a row like them. */
    val strip: List<List<Entry>> = listOf(source.strip, source.second).filter { it.isNotEmpty() }.let { lines ->
        val all = lines.flatten()
        if (all.size == 1) emptyList() else if (lines.none { it.size == 1 }) lines else all.chunked(if (all.size <= 4) all.size else (all.size + 1) / 2)
    }
    val menu = if (source.strip.size + source.second.size != 1) source else Menu(source.head, groups = listOf(source.strip + source.second + source.groups.firstOrNull().orEmpty()) + source.groups.drop(1), hint = source.hint, content = source.content)
}

/** A menu on the screen: how far it has come out of its origin and into its pages, and where its edges are. */
@Stable
internal class OpenMenu(menu: Menu, val origin: Origin?, /** What the finger covers that opened it, where there is no origin. */ private val finger: Rect? = null, /** What the keys were on that opened it, and are on again when it closes. */ val keys: FocusRequester? = null) {
    private var root by mutableStateOf(Root(menu))
    val strip get() = root.strip
    val menu get() = root.menu
    val confirmationKey get() = root.confirmationKey

    /** Leave the surface, its origin and the reader's scroll position in place. */
    fun refresh(next: Menu, confirmationKey: Any?) {
        if (next === root.source || closing || confirmed != null) return
        ask(null)
        root = Root(next, confirmationKey)
        levels.firstOrNull()?.replace(menu.groups, strip)
    }

    /** 0 is the thing that was touched, 1 the whole menu. */
    val rise = Animatable(0f)

    /** The page in front, with fractions on the way from one to the next. */
    val depth = Animatable(0f)
    val levels = mutableStateListOf<Level>()
    var aim by mutableIntStateOf(0)
    var closing by mutableStateOf(false)
    var asking by mutableStateOf<Ask?>(null)
        private set
    var confirmed by mutableStateOf<Act?>(null)

    var host: LayoutCoordinates? = null
    var surface: LayoutCoordinates? = null
    var pick: (Entry) -> Unit = {}
    var back: () -> Unit = {}
    var close: () -> Unit = {}

    /** The answers to a question, for a real key. */
    val answers = FocusRequester()
    private val pressed = HashSet<Key>()

    /** Whether [event] leads back, which it then has done. */
    fun leaves(event: KeyEvent): Boolean {
        if (event.key == Key.Escape && event.type == KeyEventType.KeyDown || event.key == Key.Back && event.type == KeyEventType.KeyUp) back()
        return event.key == Key.Escape || event.key == Key.Back
    }

    /** Whether [event] is of a key that went down before the menu was there. One that is held to open it chooses nothing when it is let go. */
    fun ofBefore(event: KeyEvent): Boolean = when (event.type) {
        KeyEventType.KeyDown -> {
            if (event.nativeKeyEvent.repeatCount == 0) pressed += event.key
            event.key !in pressed
        }
        KeyEventType.KeyUp -> !pressed.remove(event.key)
        else -> false
    }

    /** The finger that slides since the long press, in the host. */
    var hand by mutableStateOf<Offset?>(null)
        private set

    // Where the whole menu goes, set while it is laid out.
    var wide by mutableFloatStateOf(0f)
    var start by mutableFloatStateOf(0f)
    var roomTop by mutableFloatStateOf(0f)
    var roomBottom by mutableFloatStateOf(0f)
    var side = 0f

    /** The origin when the menu opened, or where the keyboard has let it down to since, and where it was seen last. */
    private var first by mutableStateOf<Rect?>(null)
    private var seen: Rect? = null

    /** Whether it stands over the finger, since there was not enough room below. It stays on that side when it grows. */
    private var over: Boolean? = null

    /** The upper edge of a menu that is [high] and has no origin. */
    private fun beside(high: Float): Float {
        val finger = finger ?: return roomTop
        val over = over ?: (finger.bottom + high > roomBottom && finger.top - high >= roomTop).also { if (high > 0f) over = it }
        return if (over) finger.top - high else finger.bottom
    }

    var left = 0f
        private set
    var top = 0f
        private set
    var right = 0f
        private set
    var bottom = 0f
        private set

    /** Whether the surface shows. Until it has taken the place of its origin that draws itself, so there is never none of the two. */
    val shows: Boolean get() = origin?.place == null || origin.taken

    /** The size of what is written: that of a row under the finger that holds it, and on the way its own. */
    val settled: Float get() = 1f - (origin?.card?.settled ?: 0f) * (1f - rise.value).coerceIn(0f, 1f)

    /** How much of what the row lay on is still there. */
    val much: Float get() = 1f - rise.value.coerceIn(0f, 1f).pow(1.3f)

    /** Draws [words] that the menu has taken over from the row, with as much of its light as is still there. They may reach a little beyond their edges. */
    fun DrawScope.lit(seen: Float = 1f, words: DrawScope.() -> Unit) {
        val shine = origin?.card?.shine?.takeIf { it.alpha * much > 0f }
        if (shine == null && seen == 1f) return words()
        drawContext.canvas.saveLayer(Rect(Offset.Zero, size).inflate(8.dp.toPx()), Paint().apply { alpha = seen })
        words()
        if (shine != null) drawRect(shine, alpha = much, blendMode = BlendMode.SrcAtop)
        drawContext.canvas.restore()
    }

    /** The middle of the row, seen from the upper left corner of the surface. */
    val middle: Offset get() = seen?.let { Offset(it.width / 2, it.height / 2) } ?: Offset.Zero

    /** Whether nothing moves, so all of it can be seen. */
    val still: Boolean get() = rise.value == 1f && depth.value == aim.toFloat()

    fun origin(): Rect? {
        val host = host?.takeIf { it.isAttached } ?: return seen
        val now = origin?.place?.takeIf { it.isAttached }?.let { host.localBoundingBoxOf(it, clipBounds = false) } ?: return seen
        val rect = Rect(now.left + side, now.top, now.right - side, now.bottom)
        if (first == null) first = rect
        seen = rect
        return rect
    }

    /** What the menu stands on. */
    fun anchor(): Rect? = first ?: origin()

    /** Goes up and down with the thing it grew out of. Answers whether that has moved. */
    fun follow(): Boolean {
        val before = first ?: return false
        val now = origin() ?: return false
        if (abs(now.top - before.top) < 0.5f) return false
        first = Rect(before.left, now.top, before.right, now.top + before.height)
        return true
    }

    fun measure() {
        val open = rise.value
        val at = depth.value.coerceIn(0f, (levels.size - 1).toFloat())
        val page = floor(at).toInt()
        val from = levels[page].tall.at
        val high = if (at > page) lerp(from, levels[page + 1].tall.at, at - page) else from
        val stands = anchor()
        val full = minOf(stands?.top ?: beside(high), roomBottom - high).coerceAtLeast(roomTop)
        // Without an origin it unfolds from its own line that is next to the finger.
        val now = origin() ?: if (over == true) Rect(start, full + high * 0.7f, start + wide, full + high) else Rect(start, full, start + wide, full + high * 0.3f)
        left = lerp(now.left, start, open)
        right = lerp(now.right, start + wide, open)
        top = lerp(now.top, full, open)
        bottom = top + lerp(now.height, high, open)
    }

    /** Puts the question of [entry], or takes the one that stands there away again. */
    fun ask(entry: Ask?) {
        if (asking === entry) return
        asking?.onAsk?.invoke(false)
        asking = entry
        entry?.onAsk?.invoke(true)
    }

    /** Yes to the question that stands there. */
    fun agree() {
        val entry = asking ?: return
        asking = null
        pick(Act(entry.yes, run = entry.run))
    }

    fun slide(place: Offset) {
        if (closing) return
        hand = place
        levels.getOrNull(aim)?.let { level -> host?.let { level.glide.over(it, place) } }
    }

    fun letGo(choose: Boolean) {
        hand = null
        val glide = levels.getOrNull(aim)?.glide ?: return
        val key = glide.under as? Entry
        if (choose && key != null) {
            pick(key)
            glide.settle()
        } else {
            glide.touch(null)
        }
    }

    /** How much of page [index] can be seen, apart from the part its surface has not uncovered yet. */
    fun presence(index: Int): Float {
        val at = depth.value - index
        val comes = if (index == 0) (rise.value - 0.08f) * 3.2f else (at + 0.72f) * 2.4f
        val goes = 1f - at * 4.5f
        return minOf(comes, goes).coerceIn(0f, 1f)
    }
}
