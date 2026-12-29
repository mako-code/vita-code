package dev.mako.vita.code.ui.motion

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockPlace
import dev.mako.vita.code.ui.dock.DockSlot
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

object Springs {
    fun <T> spatial() = spring<T>(dampingRatio = 0.86f, stiffness = 420f)
    fun <T> quick() = spring<T>(dampingRatio = 0.9f, stiffness = 900f)
    fun <T> bouncy() = spring<T>(dampingRatio = 0.62f, stiffness = 520f)
    fun <T> settle(visibilityThreshold: T? = null) =
        spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f, visibilityThreshold = visibilityThreshold)

    /** From one place of the app to another, about 350 ms. */
    fun <T> passage() = spring<T>(dampingRatio = 0.92f, stiffness = 260f)

    /** From one scene to the next over a light that goes on, about half a second. */
    fun <T> scene() = spring<T>(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 130f)
}

/** One screen above the root, grown out of the thing that was touched. */
@Stable
class Layer<S>(
    val id: Long, val screen: S, val origin: Rect?, val originRadius: Float, shown: Boolean = false, swapping: Boolean = false,
    /** It has no page of its own. All it shows is in the bar, over the page beneath. */
    val floats: Boolean = false,
    guess: Int = 0,
    /** It has no ground. What lies under the stage goes on beneath it, and its words come where those of the page under it have gone. */
    val scene: Boolean = false,
) {
    internal fun way(): FiniteAnimationSpec<Float> = if (scene) Springs.scene() else Springs.spatial()

    /** Whether it comes in with motion that building the screen must not hold up. */
    internal val grows = !shown && !swapping
    val progress = Animatable(if (shown) 1f else 0f)
    internal val opening = Opening()
    var leaving by mutableStateOf(false)

    /** Its content is gone already, and the layer follows. Both in one frame would take longer than a frame has. */
    internal var emptied by mutableStateOf(false)

    /** Below 1 only while this screen takes the place of another. */
    val appear = Animatable(if (swapping) 0f else 1f)

    /** How many places away from the front it is, while the app goes from one place to another with it. */
    internal var away: (() -> Float)? by mutableStateOf(null)

    /** Where it stands while other pages stand beside it, see [Beside]. */
    internal var seat: Seat? by mutableStateOf(null)
    internal var started: Started? = null

    /** Stands in for the page until it is built. */
    internal var ahead: (@Composable () -> Unit)? by mutableStateOf(null)

    /** For what is on the page, see [LocalAside]. */
    internal val aside: () -> Float = { seat?.away ?: 0f }

    /** How much of what lies beneath is hidden. */
    internal val cover: Float get() = progress.value * appear.value * (away?.let { seen(it()) } ?: 1f) * (seat?.cover ?: 1f)

    /** It is on no way. */
    internal val stands: Boolean get() = !leaving && progress.value == 1f && appear.value == 1f && away == null && seat == null

    /** Nothing beneath can be seen. */
    internal val covers: Boolean get() = !floats && cover >= 0.999f

    /** What this screen has in the bar. */
    internal val dock = DockSlot(floats, guess) { cover }
}

/**
 * A stack of screens that open by growing from their origin and close by shrinking back into it.
 *
 * Every layer is laid out once at full size. Opening only moves a clip and a few layer properties,
 * which the renderer applies without composing or measuring again, so a heavy screen opens smoothly.
 *
 * A screen that [floats] is only something in the bar, see `DockHost`. It opens and closes like any other.
 */
@Stable
class Stage<S>(
    val scope: CoroutineScope,
    private val floats: (S) -> Boolean = { false },
    /** About how tall a screen's form in the bar will be, in pixels, before one has been seen. */
    private val guess: (S) -> Int = { 0 },
    private val scene: (S) -> Boolean = { false },
) {
    val layers = mutableStateListOf<Layer<S>>()

    /** What the page under all layers has in the bar. */
    internal val dock = DockSlot()
    internal var dockPlace: DockPlace? = null
    internal val heads = Heads()
    internal val touched = Touched()

    /** The pages beside the one in front. */
    val beside = Beside(this)

    /** The last measured body for each kind of screen. Each page adds its own return row. */
    private val heights = HashMap<Class<*>, Int>()

    private fun rememberHeight(layer: Layer<S>) {
        val body = layer.dock.measuredBody
        if (body > 0) layer.screen?.let { heights[it.javaClass] = body }
    }

    /** How much of the lower edge the bar takes at this moment, with a card that stands on it, in pixels. Read it while placing. */
    val dockTaken: Int get() = dockPlace?.reach((layers.lastOrNull { !it.leaving }?.dock ?: dock).stand) ?: 0

    private fun layer(screen: S, origin: Rect?, radius: Float, shown: Boolean = false, swapping: Boolean = false): Layer<S> {
        layers.forEach(::rememberHeight)
        return Layer(nextId++, screen, origin, radius, shown, swapping, floats(screen), screen?.let { heights[it.javaClass] } ?: guess(screen), scene(screen))
    }

    /** Puts [screen] beside the page in front, which stays that. */
    internal fun sit(screen: S, seat: Seat, started: Started?, ahead: @Composable () -> Unit) {
        val own = started?.takeIf { it.screen == screen }
        layers += layer(screen, own?.origin, own?.radius ?: 0f, shown = true).also {
            it.leaving = true
            it.seat = seat
            it.started = started
            it.ahead = ahead
        }
    }

    /** Remembers how tall [layer] was before it goes. */
    internal fun drop(layer: Layer<S>) {
        rememberHeight(layer)
        layers.remove(layer)
    }
    private var nextId = 0L
    val top: S? get() = layers.lastOrNull { !it.leaving }?.screen

    /** The places, or a card, stand open over the bar. */
    val raised: Boolean get() = (layers.lastOrNull { !it.leaving }?.dock ?: dock).let { it.capsule?.opened == true || it.stand.front?.card?.shown == true }

    /** Folds the places away that have grown out of the bar. False when there are none. */
    fun foldPlaces(): Boolean = (layers.lastOrNull { !it.leaving }?.dock ?: dock).capsule?.takeIf { it.opened }?.close() != null

    /** Closes the card that stands open over the message box, if there is one. */
    fun foldCard() { (layers.lastOrNull { !it.leaving }?.dock ?: dock).stand.front?.card?.close() }

    fun push(screen: S, origin: Rect? = null, originRadius: Float = 0f) {
        beside.finish()
        if (top == screen) return
        val touched = touched.take()
        val layer = if (origin == null && touched != null) layer(screen, touched.first, touched.second) else layer(screen, origin, originRadius)
        layers += layer
        scope.launch { grow(layer) }
    }

    /** Sets out once there is something to uncover. What is only in the bar sets out at once, for the bar itself is what moves. */
    private suspend fun grow(layer: Layer<S>) {
        if (!layer.floats) Beat.of.calmly { layer.opening.wait { dockPlace == null || layer.dock.hidden || layer.dock.measured } }
        if (!layer.leaving) layer.progress.animateTo(1f, layer.way())
    }

    /**
     * The screen in front becomes [screen] where it stands. The new one keeps the old one's origin, so
     * going back still shrinks into the thing that was touched first.
     */
    fun replace(screen: S) {
        beside.finish()
        val old = layers.lastOrNull { !it.leaving } ?: return push(screen)
        if (old.floats && !floats(screen)) return rise(old, screen)
        val layer = layer(screen, old.origin, old.originRadius, shown = true, swapping = true)
        layers += layer
        old.leaving = true
        scope.launch {
            layer.appear.animateTo(1f, Springs.settle())
            drop(old)
        }
    }

    /** The page that comes of what was written in the bar grows out of the bar. */
    private fun rise(old: Layer<S>, screen: S) {
        val card = dockPlace?.card()?.takeIf { it.height > 0f }
        val layer = layer(screen, card, card?.let { minOf(it.height / 2, dockPlace?.corner ?: 0f) } ?: 0f)
        layers += layer
        old.leaving = true
        scope.launch {
            try {
                grow(layer)
            } finally {
                // Turned back half way, the bar has to fold all the way with it.
                if (layer.leaving) scope.launch { old.progress.animateTo(0f, Springs.spatial()); drop(old) } else drop(old)
            }
        }
    }

    /** A finger pulls [layer] towards what it came from. */
    internal fun pull(layer: Layer<*>, share: Float) {
        if (!layer.leaving) scope.launch { layer.progress.snapTo((layer.progress.value - share).coerceIn(0f, 1f)) }
    }

    internal fun letGo(layer: Layer<*>, share: Float, velocity: Float) {
        if (layer.leaving) return
        if (velocity > 1_200f || layer.progress.value < 0.68f && velocity > -400f) PageTrail.because("pulled away") { close(layer, -share) } else scope.launch { layer.progress.animateTo(1f, Springs.spatial(), -share) }
    }

    /** Shows [screen] in place of everything here, at once. For a pane beside the list that chose it. */
    fun show(screen: S) {
        if (top == screen && layers.count { !it.leaving } == 1) return
        layers.clear()
        layers += layer(screen, null, 0f, shown = true)
    }

    /** Puts [screens] here at once, the last one in front. */
    fun set(screens: List<S>) {
        layers.clear()
        layers += screens.map { layer(it, null, 0f, shown = true) }
    }

    /** Puts [screen] on top of what is here, at once. For one that was somewhere else until now. */
    fun put(screen: S) {
        layers += layer(screen, null, 0f, shown = true)
    }

    fun clear() = layers.clear()

    /** Leaves the page in front and what is in the bar over it. The others lie beneath and go unseen. */
    private fun seenOnes(): List<Layer<S>> {
        val open = layers.filter { !it.leaving }
        val from = open.indexOfLast { !it.floats }.coerceAtLeast(0)
        open.take(from).forEach(::drop)
        return open.drop(from)
    }

    /** Everything goes, the page in front the way Back would take it. */
    fun dismiss() {
        beside.finish()
        seenOnes().forEach { close(it) }
    }

    /**
     * The app goes to another place. What is open here leaves with the old one, which is [leaves] far from the front, and
     * [screens] come with the new one, [comes] far from it. [rest] returns when that is done.
     */
    fun pass(screens: List<S>, leaves: () -> Float, comes: () -> Float, rest: suspend () -> Unit) {
        beside.finish()
        val old = seenOnes().filter { layer -> !layer.floats.also { if (it) close(layer) } }
        old.forEach { it.leaving = true; it.away = leaves }
        val new = screens.map { screen -> layer(screen, null, 0f, shown = true).also { it.away = comes } }
        layers += new
        if (old.isNotEmpty() || new.isNotEmpty()) scope.launch {
            rest()
            old.forEach(::drop)
            // A second switch may already be carrying this page away.
            new.forEach { if (it.away === comes) it.away = null }
        }
    }

    /** Takes the screen in front away at once, to be shown somewhere else. */
    fun take() {
        layers.lastOrNull { !it.leaving }?.let(::drop)
    }

    fun pop() {
        beside.finish()
        close(layers.lastOrNull { !it.leaving } ?: return)
    }

    private fun close(layer: Layer<*>, velocity: Float = 0f) {
        layer.leaving = true
        scope.launch {
            layer.progress.animateTo(0f, layer.way(), velocity)
            layer.emptied = true
            repeat(2) { withFrameNanos { } }
            layers.find { it === layer }?.let(::drop)
        }
    }

    internal fun cancelBack(progress: Animatable<Float, AnimationVector1D>) {
        scope.launch { progress.animateTo(1f, Springs.spatial()) }
    }
}

/** Whether this screen is the one in front. Screens beneath stay composed, and may want to rest. */
val LocalOnTop = compositionLocalOf { true }

/**
 * Whether whole pages lie on the one this is on. The first one is always its own front, and goes on for as long as any of
 * it can be seen. Read it in an effect, or all of the page is composed anew in the first frame of the way back.
 */
/** Only one page paints the status-bar wave during a transition. Read in the draw layer. */
val LocalWaveVisibility = staticCompositionLocalOf<() -> Float> { { 1f } }

internal fun waveVisibility(own: Float, above: Float): Float =
    ((own - 0.6f) / 0.3f).coerceIn(0f, 1f) * ((0.6f - above) / 0.3f).coerceIn(0f, 1f)

val LocalCovered = staticCompositionLocalOf<() -> Boolean> { { false } }

/** The same for the few that show something else once they are seen again. Only they are composed. */
@Composable
fun uncovered(): Boolean {
    val covered = LocalCovered.current
    val seen by remember(covered) { derivedStateOf { !covered() } }
    return LocalOnTop.current && seen
}

/** Does [block] whenever this page is not covered. */
internal suspend fun (() -> Boolean).orElse(block: suspend () -> Unit) = snapshotFlow { this() }.collectLatest { if (!it) block() }

/** How far the rows of a list lie in from the edge of the page. */
private val RowSide = 12.dp

/** The part of the way on which a page is still, or again, the card it came from. */
private const val AsCard = 0.1f

/** The share of the way on which a page without an origin covers what lies beneath. Its own words come after that, so they never lie on others. */
private const val Grounds = 0.4f

/** The share of the way from which on the words of a scene come. By then the light beneath is nearly there and passes through none of them. */
private const val SceneComes = 0.6f

private class GrowShape(private val origin: Rect?, private val radius: Float, private val progress: () -> Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val t = progress().coerceIn(0f, 1f)
        if (t >= 1f) return Outline.Rectangle(Rect(0f, 0f, size.width, size.height))
        // A row reaches over the whole width, and its card does not.
        val side = with(density) { RowSide.toPx() }
        val from = origin?.let { Rect(maxOf(it.left, side), it.top, minOf(it.right, size.width - side), it.bottom) } ?: Rect(0f, size.height * 0.08f, size.width, size.height)
        val screenRadius = with(density) { 36f * this.density }
        val corner = if (t < 0.8f) lerp(radius, screenRadius, t / 0.8f) else lerp(screenRadius, 0f, (t - 0.8f) / 0.2f)
        return Outline.Rounded(
            RoundRect(
                left = lerp(from.left, 0f, t), top = lerp(from.top, 0f, t),
                right = lerp(from.right, size.width, t), bottom = lerp(from.bottom, size.height, t),
                cornerRadius = CornerRadius(corner),
            ),
        )
    }
}

/** An [overlay] has no ground of its own. */
@Composable
fun <S> StageHost(stage: Stage<S>, root: @Composable (covered: () -> Boolean) -> Unit, overlay: Boolean = false, content: @Composable (S) -> Unit) {
    val ground = Vita.colors.ground
    val raised = Vita.colors.raised
    val ltr = LocalLayoutDirection.current == LayoutDirection.Ltr
    PredictiveBackHandler(enabled = stage.layers.any { !it.leaving }) { events ->
        stage.beside.finish()
        val layer = stage.layers.lastOrNull { !it.leaving }
        try {
            events.collect { layer?.progress?.snapTo(1f - it.progress * 0.22f) }
            PageTrail.because("Back") { stage.pop() }
        } catch (_: CancellationException) {
            layer?.let { stage.cancelBack(it.progress) }
        }
    }
    // The keyboard belongs to the page beneath. One that wants it asks again once it is there.
    val focus = LocalFocusManager.current
    val newest = stage.layers.lastOrNull { !it.leaving }?.id
    val before = remember { longArrayOf(newest ?: -1L) }
    LaunchedEffect(newest) {
        // From one page to the one beside it whoever was writing goes on writing.
        if ((newest ?: -1L) > before[0] && !stage.beside.moving) focus.clearFocus()
        before[0] = maxOf(before[0], newest ?: -1L)
    }
    // What was written in the bar folds away together with its keyboard.
    val folds = stage.layers.lastOrNull()?.let { it.floats && it.leaving } == true
    LaunchedEffect(folds) { if (folds) focus.clearFocus() }
    CompositionLocalProvider(LocalTouched provides stage.touched) { Box((if (overlay) Modifier.fillMaxSize() else Modifier.fillMaxSize().background(ground)).onPlaced { stage.touched.stage = it }) {
        Box(Modifier.fillMaxSize().beneath(stage, 0).behindPlaces(stage.dock)) {
            val outer = LocalCovered.current
            // The page below only needs the visibility change. The wave still follows every frame.
            val hidden by remember(stage) { derivedStateOf { stage.layers.any { it.covers } } }
            val covered = remember(stage, outer) { { outer() || hidden } }
            val rootWave = remember(stage) {
                { waveVisibility(1f, stage.layers.firstOrNull { !it.floats }?.cover ?: 0f) }
            }
            CompositionLocalProvider(LocalDockHeight provides stage.dock, LocalCovered provides covered, LocalWaveVisibility provides rootWave) {
                Solid({ !stage.dock.dims && !stage.yields(0) }) { root { hidden } }
                Silent(stage.dock)
            }
        }
        stage.layers.forEachIndexed { index, layer ->
            key(layer.id) {
                val page = remember { arrayOfNulls<LayoutCoordinates>(1) }
                // One that comes along beside another is on its way from the start, so nothing waits for it.
                val gently = remember { (layer.ahead != null).also { if (it) layer.opening.go() } }
                if (layer.floats) Floating(stage, layer, index, ground) { content(layer.screen) }
                else Box(
                    if (layer.scene) Modifier.fillMaxSize().then(if (layer.leaving) Modifier.clearAndSetSemantics { } else Modifier).beneath(stage, index + 1).takesTouches() else Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            val t = layer.progress.value
                            clip = true
                            shape = GrowShape(layer.origin, layer.originRadius) { t }
                            if (layer.origin == null) {
                                translationY = size.height * 0.06f * (1f - t)
                                alpha = (t / Grounds).coerceIn(0f, 1f)
                            } else {
                                // The card itself is beneath, and the page comes out of it and goes back into it.
                                alpha = (t / AsCard).coerceIn(0f, 1f)
                            }
                            if (layer.appear.value < 1f) alpha = (layer.appear.value / Grounds).coerceIn(0f, 1f)
                            // Its ground gives way to a scene as well as its words.
                            stage.layers.getOrNull(index + 1)?.let { if (it.scene) alpha *= (1f - it.cover / Grounds).coerceIn(0f, 1f) }
                            layer.away?.let { alpha *= seen(it()) }
                            layer.seat?.let { translationX = it.away * size.width * if (ltr) 1f else -1f }
                        }
                        .drawBehind { drawRect(if (layer.origin == null) ground else lerp(raised, ground, ((layer.progress.value - AsCard) / 0.4f).coerceIn(0f, 1f))) }
                        .then(if (layer.seat != null && layer.leaving) Modifier.clearAndSetSemantics { } else Modifier)
                        .beneath(stage, index + 1).takesTouches(),
                ) {
                    layer.ahead?.let { ahead -> CompositionLocalProvider(LocalAside provides layer.aside, LocalOnTop provides false, content = ahead) }
                    if (!layer.emptied) Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val t = layer.progress.value
                            val from = layer.origin
                            if (layer.scene) alpha = ((t - SceneComes) / (1f - SceneComes)).coerceIn(0f, 1f)
                            else if (from != null) {
                                translationY = from.top * (1f - t) * PageWay
                                alpha = ((t - AsCard) / 0.15f).coerceIn(0f, 1f)
                            } else alpha = ((t - Grounds) / Grounds).coerceIn(0f, 1f)
                            if (layer.appear.value < 1f) alpha *= ((layer.appear.value - Grounds) / (1f - Grounds)).coerceIn(0f, 1f)
                            layer.away?.let { translationX = aside(it(), size.width, ltr) }
                        }.onPlaced { page[0] = it }.behindPlaces(layer.dock),
                    ) {
                        val onTop by remember(layer) { derivedStateOf { stage.layers.lastOrNull { !it.leaving } === layer } }
                        val outer = LocalCovered.current
                        val covered = remember(stage, layer, outer) { { outer() || stage.layers.takeLastWhile { it !== layer }.any { it.covers } } }
                        val pageWave = remember(stage, layer, index) {
                            {
                                val next = (index + 1 until stage.layers.size).firstOrNull { !stage.layers[it].floats }
                                waveVisibility(layer.progress.value, next?.let { stage.layers[it].cover } ?: 0f)
                            }
                        }
                        CompositionLocalProvider(LocalOnTop provides onTop, LocalCovered provides covered, LocalWaveVisibility provides pageWave, LocalDockHeight provides layer.dock, LocalOpening provides layer.opening, LocalAside provides layer.aside) {
                            Solid({ !layer.dock.dims && layer.stands && !stage.yields(index + 1) }) {
                                if (layer.grows || gently) Gently(Modifier.fillMaxSize()) { content(layer.screen); Silent(layer.dock) }
                                else { content(layer.screen); Silent(layer.dock) }
                            }
                        }
                    }
                }
                if (!layer.floats) Travelling(layer, stage.heads) { page[0] }
            }
        }
    } }
}

/** A page that has said nothing about the bar by the time it is built wants none. */
@Composable
private fun Silent(dock: DockSlot) = LaunchedEffect(dock) {
    repeat(3) { withFrameNanos { } }
    if (dock.form == null) dock.silent = true
}

/** A screen that is only in the bar: the page beneath steps back, and touching that page closes it. Beside the bar and below it a thumb has missed something in it. */
@Composable
private fun <S> Floating(stage: Stage<S>, layer: Layer<S>, index: Int, ground: Color, content: @Composable () -> Unit) {
    val onTop by remember(layer) { derivedStateOf { stage.layers.lastOrNull { !it.leaving } === layer } }
    val away = stringResource(R.string.core_close)
    Box(
        Modifier.fillMaxSize().beneath(stage, index + 1).drawBehind { drawRect(ground, alpha = 0.8f * layer.cover.coerceIn(0f, 1f)) }
            .then(if (onTop) Modifier.pointerInput(layer) { detectTapGestures { at -> if (at.y < (stage.dockPlace?.card()?.top ?: Float.MAX_VALUE)) PageTrail.because("a touch above the box") { stage.pop() } } } else Modifier)
            // What has grown out of the bar says by itself how it is closed.
            .then(if (onTop && layer.dock.stand.cards.isEmpty()) Modifier.semantics { contentDescription = away; onClick { stage.pop(); true } } else Modifier),
    ) {
        CompositionLocalProvider(LocalOnTop provides onTop, LocalDockHeight provides layer.dock) { content() }
    }
}

/** What lies under the layer [index] is see-through, because that one is a scene and has begun to come. */
private fun Stage<*>.yields(index: Int): Boolean = layers.getOrNull(index)?.let { it.scene && it.cover > 0f } == true

/** The page is one dim picture. */
private val DockSlot.dims: Boolean get() = (capsule?.open?.value ?: 0f) > 0f

/** The page grows dim while the places have grown out of the bar, as one still picture, and tells the bar how it is read. It stays where it is, so that what reaches the edge of the screen still does. */
@Composable
private fun Modifier.behindPlaces(dock: DockSlot): Modifier = nestedScroll(dock.reader)
    .then(if (dock.capsule?.opened == true) Modifier.clearAndSetSemantics { } else Modifier)
    .graphicsLayer {
        val t = dock.capsule?.open?.value?.coerceIn(0f, 1f) ?: 0f
        if (t <= 0f) return@graphicsLayer
        compositingStrategy = CompositingStrategy.Offscreen
        alpha = 1f - 0.75f * t
    }

/** Where nothing in it can be touched, a finger does not reach through to what lies beneath. */
fun Modifier.takesTouches(): Modifier = pointerInput(Unit) { }

/** What lies under the layers from [from] on: it gives way upwards a little, dims, and is not drawn at all once covered. It keeps its width, so that what reaches both sides of the screen still does. */
@Composable
private fun <S> Modifier.beneath(stage: Stage<S>, from: Int): Modifier {
    val above = stage.layers.getOrNull(from) ?: return this
    val covered by androidx.compose.runtime.remember(stage, from) { androidx.compose.runtime.derivedStateOf { (from until stage.layers.size).any { stage.layers[it].covers } } }
    // One that stands beside this page lies on nothing of it.
    if (from > 0 && above.seat != null) return if (covered) clearAndSetSemantics { }.drawWithContent { } else this
    if (above.floats) return this.then(if (covered || !above.leaving) Modifier.clearAndSetSemantics { } else Modifier).drawWithContent { if (!covered) drawContent() }
    // What lies under both is seen all the time, so this only gives its place to the other.
    if (above.scene) return this.then(if (covered) Modifier.clearAndSetSemantics { } else Modifier).drawWithContent { if (!covered) drawContent() }
        .graphicsLayer { alpha = (1f - above.cover / Grounds).coerceIn(0f, 1f) }
    val shade = Vita.colors.shade
    return this
        .then(if (covered) Modifier.clearAndSetSemantics { } else Modifier)
        .drawWithContent {
            val t = above.cover
            if (t < 0.999f) {
                drawContent()
                // A page that goes aside with its place never rose from this one, and leaves no shade on it.
                if (above.away == null) drawRect(shade, alpha = (0.42f * t).coerceIn(0f, 1f))
            }
        }
        .graphicsLayer { translationY = if (above.away == null) -18.dp.toPx() * above.cover.coerceIn(0f, 1f) else 0f }
}

@Composable
fun <S> rememberStage(floats: (S) -> Boolean = { false }, guess: (S) -> Int = { 0 }, scene: (S) -> Boolean = { false }): Stage<S> {
    val scope = rememberCoroutineScope()
    return androidx.compose.runtime.remember { Stage(scope, floats, guess, scene) }
}
