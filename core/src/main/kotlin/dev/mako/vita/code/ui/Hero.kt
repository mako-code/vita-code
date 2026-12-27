package dev.mako.vita.code.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.motion.WaveBody

/** The room between the clock and the headline of a page, where the wave is. Its height follows from this. */
val HeadRoom = 88.dp

/** So far a page is scrolled when its headline has left, and the wave with it. */
val HeadLeaves = 120.dp

/** What the list of one place says about the wave above it. */
@Stable
class HeroPage {
    /** How far it is scrolled. Read while drawing, so scrolling composes nothing. */
    var scrolled: () -> Float by mutableStateOf({ 0f })
        internal set

    /** The same for the page itself, which can be at its top while the wave stays away. Its upper end is soft once it has moved. */
    var moved: () -> Float by mutableStateOf({ 0f })
        internal set

    /** What the wave measures there. Null is what the agents do. */
    var measure: Measure? by mutableStateOf(null)
        internal set
}

/**
 * The one wave of all places. It belongs to the headline at the top of a page and leaves with it, so it never lies behind
 * rows. On the way from one place to another it is between what the two want of it.
 */
@Stable
class Hero(val passage: Passage? = null) {
    private val pages = HashMap<Int, HeroPage>()
    private val alone = HeroPage()

    fun page(place: Int?): HeroPage = if (place == null || passage == null) alone else pages.getOrPut(place) { HeroPage() }

    private inline fun mix(measure: (HeroPage) -> Float): Float = if (passage == null) measure(alone) else passage.mix { measure(page(it)) }

    /** How much of the wave is there: 0 once the headline has gone [leaves] pixels. */
    fun there(leaves: Float): Float {
        fun of(page: HeroPage) = 1f - (page.scrolled() / leaves).coerceIn(0f, 1f)
        return if (passage == null) of(alone) else passage.mixApart { of(page(it)) }
    }

    /** How far the page has gone up under the clock, as a share of [full] pixels. */
    fun under(full: Float): Float = mix { (it.moved() / full).coerceIn(0f, 1f) }

    /** How much lower the headline begins where something else stands above it. */
    var lowered by mutableStateOf(0.dp)

    val touch = WaveTouch()
    val pull = WavePull()

    /** The wave behind this page's headline, for what reflects it. */
    internal var wave: WaveBody? by mutableStateOf(null)
}

/** The list below the wave asks for news: how far it is pulled, and whether the answer is on its way. */
@Stable
class WavePull {
    /** From 0 to 1, where it asks when it is let go. Read while drawing. */
    var share: () -> Float by mutableStateOf({ 0f })
    var busy by mutableStateOf(false)

    /** Goes up with every question, so that one answered at once is seen, too. */
    var asked by mutableIntStateOf(0)
}

/** A finger on the wave, read while drawing: whether it is there, how far along from the start, and whether somebody waits for the user. */
@Stable
class WaveTouch {
    var held by mutableStateOf(false)
    var at by mutableFloatStateOf(0.5f)
    var calls by mutableStateOf(false)

    /** Where the wave itself is on the screen. Beside a rail it is wider than the list that is touched. */
    internal var left = 0f
    internal var width = 0f
    internal var mirrored = false

    /** Where the list with the headline is. Agents have their places over it and never behind the rail. */
    var listLeft = 0f
    var listWidth = 0f

    /** How far along the wave a place is that lies at [place] over the list. */
    internal fun overList(place: Float): Float = if (listWidth <= 0f || width <= 0f) place else share(listLeft + (if (mirrored) 1f - place else place) * listWidth)

    /** How far along the wave a point [x] of the screen is, from its start. */
    fun share(x: Float): Float = if (width <= 0f) at else ((x - left) / width).coerceIn(0f, 1f).let { if (mirrored) 1f - it else it }
}

/** For the wave: how much [works], and whether something [waits] for the user, and where along it. With neither it lies flat. */
data class Measure(val works: Int = 0, val waits: Boolean = false, val at: Float = 0.68f)

/** So many have a place of their own along the wave. */
private const val WavePlaces = 12

/** Where along the wave the agent at [index] of [count] has its place, from 0 at the start to 1. There it swells while that one waits. */
fun wavePlace(index: Int, count: Int): Float = Side + (1f - 2f * Side) * (index + 0.5f) / count.coerceIn(1, WavePlaces)

private const val Side = 0.06f

val LocalHero = staticCompositionLocalOf { Hero() }

private fun LazyListState.moved() = if (firstVisibleItemIndex == 0) firstVisibleItemScrollOffset.toFloat() else Float.MAX_VALUE

/** The page of the place this is on. */
@Composable
private fun heroPage(): HeroPage = LocalHero.current.page(LocalPlace.current)

/**
 * Ties the wave to [list] on the place it is on, and lets it show that place's [measure]. [edge] is the room above
 * something that stays at the upper edge, in pixels. The page is not soft there once that has come up to it.
 */
@Composable
fun FollowsHero(list: LazyListState, measure: Measure? = null, edge: (() -> Float)? = null) {
    val page = heroPage()
    val shown = LocalTabShown.current
    LaunchedEffect(page, measure) { page.measure = measure }
    LaunchedEffect(page, list, shown) {
        page.scrolled = list::moved
        page.moved = if (edge == null) page.scrolled else ({ minOf(list.moved(), edge()) })
    }
}

/** For a place whose headline has strands of its own, on a [list] if it scrolls: the wave stays away from it. */
@Composable
fun WithoutHero(list: LazyListState? = null) {
    val page = heroPage()
    val shown = LocalTabShown.current
    LaunchedEffect(page, list, shown) {
        page.scrolled = { Float.MAX_VALUE }
        page.moved = { list?.moved() ?: 0f }
    }
}
