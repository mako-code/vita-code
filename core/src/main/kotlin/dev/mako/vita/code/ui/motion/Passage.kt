package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.mako.vita.code.ui.opening.TabLife
import dev.mako.vita.code.ui.opening.opensLast
import dev.mako.vita.code.ui.LocalPlace
import dev.mako.vita.code.ui.LocalTabShown
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** How far the pages of two places stand apart, as a share of the width, which counts no more than [WidestWay]. */
private const val Apart = 1f / 3f
private val WidestWay = 520.dp

/** The way of a headline from one place to the next. */
private val RollWay = 88.dp

/** From here on a page is gone. Two neighbours are never seen at the same time. */
internal const val Gone = 0.5f

/** How much of something can be seen that is [away] so many places from the front. */
internal fun seen(away: Float): Float = (1f - abs(away) / Gone).coerceIn(0f, 1f)

/** How far aside something stands then, in a page [width] wide. */
internal fun Density.aside(away: Float, width: Float, ltr: Boolean): Float = away * Apart * minOf(width, WidestWay.toPx()) * if (ltr) 1f else -1f

/**
 * The way from one place of the app to another. The pages, their headlines, the wave and the name in the bar all
 * read it, so they go as one. Places are known by their number, which is also their order.
 *
 * It has room for the place in front and one on each side of it, and only one of the three can be seen. So any
 * place can be put beside the one in front, on the side where it lies: from the first to the last no other comes by,
 * and it can be turned around or sent on to a third one from wherever it is.
 */
@Stable
class Passage(private val scope: CoroutineScope, first: Int = 0, /** Whether places have pages, which have to be built before they come. */ private val pages: Boolean = true) {
    /** A place on the way. The same place can come by twice, so it is this that a page over it keeps to. */
    @Stable
    class Station internal constructor(internal val slot: Int, val key: Int) {
        /** A page lies over it and leaves in its stead. */
        internal var covered by mutableStateOf(false)
    }

    private val at = Animatable(0f, 0.0005f)
    private val stations = mutableStateListOf<Station?>(null, null, null)
    private val openings = HashMap<Int, Opening>()
    private var grip = 0f

    /** Where it leads. */
    var aim: Station by mutableStateOf(Station(0, first))
        private set

    init { stations[0] = aim }

    private fun station(slot: Int): Station? = stations[slot.mod(3)]?.takeIf { it.slot == slot }

    /** The one that can be seen, or that was seen last. */
    private val near: Station get() = station(at.value.roundToInt()) ?: aim

    /** The place that can be seen. It changes half way, where nothing can. */
    val front: Int by derivedStateOf { near.key }

    /** On its way, or held by a finger. */
    val moving: Boolean by derivedStateOf { at.value != aim.slot.toFloat() }

    /** A place a finger is on. Its page is built in the time it takes to let go. */
    private var expected by mutableStateOf<Int?>(null)

    internal fun expect(key: Int?) { if (pages) expected = key }

    /** Whether the place can come by, so that its page has to be there. */
    fun has(key: Int): Boolean = expected == key || find(key) != null

    private fun find(key: Int): Station? {
        for (index in 0..2) stations[index]?.let { if (it.key == key && !it.covered) return it }
        return null
    }

    /** How many places from the front the page of [key] stands. */
    fun away(key: Int): Float = find(key)?.let(::away) ?: 1f

    fun away(station: Station): Float = if (station(station.slot) === station) station.slot - at.value else 1f

    /** A measure that every place has, on the way from one to the other. */
    internal inline fun mix(measure: (Int) -> Float): Float {
        val low = floor(at.value).toInt()
        val from = station(low)
        val to = station(low + 1)
        val a = (from ?: to ?: aim).key
        val b = (to ?: from ?: aim).key
        val share = at.value - low
        return if (a == b || share == 0f) measure(a) else lerp(measure(a), measure(b), share)
    }

    /**
     * As [mix], for something that belongs to a page: what only one of the two has goes with it before the middle, or comes
     * after it, so it never lies on the words of the other. A page that lies over its place has none of it.
     */
    internal inline fun mixApart(measure: (Int) -> Float): Float {
        val low = floor(at.value).toInt()
        val from = station(low)
        val to = station(low + 1)
        val left = from ?: to ?: aim
        val right = to ?: from ?: aim
        val a = if (left.covered) 0f else measure(left.key)
        val b = if (right.covered) 0f else measure(right.key)
        val share = at.value - low
        return lerp(a, b, (if (a > b) share / Gone else (share - Gone) / (1f - Gone)).coerceIn(0f, 1f))
    }

    /** As [mix], for the room something takes: there is always enough for the one that can be seen. */
    internal inline fun mixRoom(measure: (Int) -> Float): Float {
        val low = floor(at.value).toInt()
        val from = station(low)
        val to = station(low + 1)
        val a = measure((from ?: to ?: aim).key)
        val b = measure((to ?: from ?: aim).key)
        val share = at.value - low
        return lerp(a, b, (if (a < b) share / Gone else (share - Gone) / (1f - Gone)).coerceIn(0f, 1f))
    }

    /** The number of the place in front, and what lies between two on the way. */
    val number: Float get() = mix { it.toFloat() }

    /** Each place that can be seen, with how far it is from the front. */
    internal inline fun each(draw: (Int, Float) -> Unit) {
        for (index in 0..2) {
            val one = stations[index] ?: continue
            if (abs(one.slot - at.value) < Gone) draw(one.key, one.slot - at.value)
        }
    }

    private fun put(slot: Int, key: Int): Station {
        val seen = near
        station(slot)?.let { if (it.key == key && !it.covered || it === seen) return it }
        for (index in 0..2) if (stations[index].let { it != null && it !== seen && it !== aim && it.key == key }) stations[index] = null
        return Station(slot, key).also { stations[slot.mod(3)] = it }
    }

    /** Simply is there. */
    fun stand(key: Int) {
        if (aim.key == key && !moving) return
        val next = Station(aim.slot, key)
        for (index in 0..2) stations[index] = if (index == next.slot.mod(3)) next else null
        aim = next
        scope.launch { at.snapTo(next.slot.toFloat()) }
    }

    /** Sets out for a place, from wherever it is now. With [covered] a page lies over the one that is left, and goes in its stead. */
    fun go(key: Int, covered: Boolean = false): Station {
        if (covered) aim.covered = true
        val here = near
        if (aim.key != key || aim.covered) {
            val side = if (key != here.key) key.compareTo(here.key) else if (aim.slot < here.slot) -1 else 1
            aim = if (here.key == key && !here.covered) here else put(here.slot + side.coerceIn(-1, 1), key)
        }
        settle()
        return aim
    }

    /** Goes on to where it leads, once the page there is built. */
    fun settle() {
        val to = aim
        scope.launch {
            if (pages) opening(to.key).wait { true }
            if (aim !== to) return@launch
            at.animateTo(to.slot.toFloat(), Springs.passage(), at.velocity)
            if (aim !== to) return@launch
            for (index in 0..2) if (stations[index] !== to) stations[index] = null
        }
    }

    /** A finger takes it, wherever it is. */
    fun hold() {
        grip = at.value - aim.slot
    }

    /** The finger has pulled it by [share] of the way to [key]. */
    fun pull(share: Float, key: Int) {
        val to = (grip + share).coerceIn(-1f, 1f)
        if (share != 0f) put(aim.slot + if (share > 0f) 1 else -1, key)
        scope.launch { at.snapTo(aim.slot + to) }
    }

    /** Release the outgoing pages once they are gone. Reversing towards the same station restores
     * its pages in a new layer, so the outgoing copy can go even if it never made it off screen. */
    suspend fun rest(station: Station) {
        snapshotFlow { aim === station || !at.isRunning && abs(away(station)) >= Gone }.first { it }
    }

    internal fun opening(key: Int): Opening = openings.getOrPut(key) { Opening() }

    internal fun forget(key: Int) { openings.remove(key) }
}

/** What a page of a place tells whoever draws it. */
@Stable
internal class PassingPage {
    var page: LayoutCoordinates? = null
    var head: LayoutCoordinates? = null

    /** The upper edge of the headline in the page, or NaN if there is none on the screen. */
    fun headFrom(): Float {
        val page = page?.takeIf { it.isAttached } ?: return Float.NaN
        val head = head?.takeIf { it.isAttached } ?: return Float.NaN
        return page.localPositionOf(head, Offset.Zero).y
    }
}

private val LocalPassing = staticCompositionLocalOf<PassingPage?> { null }

/** For words that belong to the place [key] and lie outside of its page. */
fun Modifier.goesWith(passage: Passage, key: Int): Modifier = graphicsLayer {
    alpha = seen(passage.away(key))
    translationX = aside(passage.away(key), Float.MAX_VALUE, true)
}

/** The headline of a place. On the way to another it rolls where it stands, while everything else on the page goes aside. */
@Composable
fun Modifier.placeHeadline(): Modifier {
    val page = LocalPassing.current ?: return this
    return onPlaced { page.head = it }.opensLast()
}

/**
 * The page of one place. It is composed once and moves as one picture. The page that is not in front keeps its
 * scroll position, and nothing in it can be touched or heard. One that comes for the first time is built in slices,
 * and the way to it begins when it stands.
 */
@Composable
fun PlacePage(passage: Passage, key: Int, name: String, front: Boolean, content: @Composable () -> Unit) {
    val opening = remember(passage, key) { passage.opening(key) }
    DisposableEffect(passage, key) { onDispose { passage.forget(key) } }
    // The app opens on this one, and there is nothing to wait for behind it.
    val first = remember { front && !passage.moving && passage.front == key }
    if (first) SideEffect { opening.built = true }
    val page = remember { PassingPage() }
    Box(
        Modifier.fillMaxSize().zIndex(if (front) 1f else 0f)
            .then(if (front) Modifier.semantics { paneTitle = name } else Modifier.clearAndSetSemantics { })
            .onPlaced { page.page = it }
            .graphicsLayer { alpha = seen(passage.away(key)) }
            .drawWithContent {
                val away = passage.away(key)
                if (abs(away) >= Gone) return@drawWithContent
                if (away == 0f) return@drawWithContent drawContent()
                val aside = aside(away, size.width, layoutDirection == LayoutDirection.Ltr)
                val top = page.headFrom()
                val low = top + (page.head?.size?.height ?: 0)
                if (top.isNaN() || low <= 0f) return@drawWithContent translate(aside) { this@drawWithContent.drawContent() }
                // Only the headline rolls. What stands right above or below it would come along into its strip.
                val rolls = away * RollWay.toPx()
                if (abs(rolls) < low - top) clipRect(top = ceil(maxOf(top, top + rolls)), bottom = floor(minOf(low, low + rolls))) { translate(top = rolls) { this@drawWithContent.drawContent() } }
                clipRect(top = top, bottom = low, clipOp = ClipOp.Difference) { translate(aside) { this@drawWithContent.drawContent() } }
            }
            // One picture, which is drawn twice on the way.
            .graphicsLayer().takesTouches(),
    ) {
        CompositionLocalProvider(LocalTabShown provides front, LocalPlace provides key, LocalPassing provides page) {
            TabLife(front) {
                if (first) content() else CompositionLocalProvider(LocalOpening provides opening) { Gently(Modifier.fillMaxSize()) { content() } }
            }
        }
    }
}
