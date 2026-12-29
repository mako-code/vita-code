package dev.mako.vita.code.ui.dock

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.motion.Gently
import dev.mako.vita.code.ui.motion.Layer
import dev.mako.vita.code.ui.motion.LocalTouched
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first

/** The page begins to fade this far above the bar, and is gone where the bar begins, so that nothing of it stands beside the round corners. */
private val FadeAbove = 28.dp

/** Beside a capsule it is gone only this far above the lower edge of the window. */
private val FadeRest = 17.dp

/** Room above the tallest content, so that a spring that goes past its end is not cut off. */
private val Spare = 32.dp

/**
 * The one bar of a stage, over all of its pages. Its shape is no state of its own: it is what the pages
 * have declared, mixed by how far each page is open. So it grows with a page, shrinks with it, stops
 * where a back gesture is held, and turns around with it.
 */
@Stable
internal class DockShape(private val stage: Stage<*>) {
    /** The visible height of the card, and how much of it stands above the edge. */
    var tall = 0f
        private set
    var up = 0f
        private set

    /** As [tall], without the places that have grown out of the capsule for a moment. */
    var low = 0f
        private set

    /** Its visible width in the middle of the card, and how much of a capsule it is, with the page beside it. */
    var wide = 0f
        private set
    var loose = 0f
        private set

    /** The whole width of the card. */
    var full = 0f

    /** Works it out anew. Read while drawing or placing. */
    fun update() {
        tall = 0f
        up = 0f
        low = 0f
        wide = full
        loose = 0f
        mix(stage.dock)
        for (index in stage.layers.indices) mix(stage.layers[index].dock)
    }

    private fun mix(slot: DockSlot) {
        val share = slot.share()
        if (share <= 0f) return
        val here = if (slot.height == 0) 0f else slot.there.value
        if (slot.height > 0 && here > 0f) {
            val by = if (up <= 0f) 1f else share
            tall = lerp(tall, slot.tall(), by)
            low = lerp(low, slot.low(), by)
            wide = lerp(wide, slot.wide(full), by)
            loose = lerp(loose, if (slot.capsule != null) 1f else 0f, by)
        }
        up = lerp(up, here, share.coerceAtMost(1f))
    }

    /** How far a finger has to pull until [layer] is closed. */
    fun travel(layer: Layer<*>): Float {
        val below = stage.layers.getOrNull(stage.layers.indexOf(layer) - 1)?.dock ?: stage.dock
        return (layer.dock.height - if (below.hidden) 0 else below.height).coerceAtLeast(1).toFloat()
    }

    /** How far [slot] has taken the place of what was in the bar before. That stays until there is something to take its place. */
    private fun taken(slot: DockSlot): Float = minOf(slot.cover(), slot.ready.value).coerceIn(0f, 1f)

    /** How far what was in the bar before [slot] is gone. */
    private fun cleared(slot: DockSlot): Float = maxOf(taken(slot) / Goes, minOf(slot.late.value, slot.cover()))

    /**
     * How much of what [slot] holds can be seen. The old words are gone before the new ones come, so two of
     * them never lie on each other. Two message boxes have most things in the same place, and so have two capsules. Neither fades there,
     * and an edge goes over them, see [shownTo].
     */
    fun seen(slot: DockSlot): Float {
        val below = below(slot)
        var alpha = if (below == null) smooth(if (slot === stage.dock) slot.ready.value else taken(slot) / 0.6f) else if (same(below, slot)) 1f else smooth((taken(slot) - Goes) / (1f - Goes))
        var above = slot === stage.dock
        for (index in stage.layers.indices) {
            val other = stage.layers[index].dock
            if (above && !other.hidden && !(below(other) === slot && same(slot, other))) alpha *= 1f - smooth(cleared(other))
            if (other === slot) above = true
        }
        return alpha
    }

    /** What the bar held before [slot], if that was anything. */
    private fun below(slot: DockSlot): DockSlot? {
        var last: DockSlot? = null
        if (slot === stage.dock) return null
        if (!stage.dock.hidden) last = stage.dock
        for (index in stage.layers.indices) {
            val other = stage.layers[index].dock
            if (other === slot) return last
            if (!other.hidden) last = other
        }
        return last
    }

    private fun same(one: DockSlot, other: DockSlot) = one.form is DockForm.Write && other.form is DockForm.Write || one.form is DockForm.Places && other.form is DockForm.Places

    /**
     * Between two of a kind the new one is uncovered from below, as its page is. This is how far from the
     * lower edge of the card [slot] shows, and [shownFrom] where that begins.
     */
    fun shownTo(slot: DockSlot): Float = below(slot)?.takeIf { same(it, slot) }?.let { edge(slot) } ?: Float.MAX_VALUE

    fun shownFrom(slot: DockSlot): Float {
        var from = 0f
        for (index in stage.layers.indices) {
            val other = stage.layers[index].dock
            if (other !== slot && !other.hidden && below(other) === slot && same(slot, other)) from = maxOf(from, edge(other))
        }
        return from
    }

    private fun edge(slot: DockSlot): Float = taken(slot).let { if (it >= 1f) Float.MAX_VALUE else tall * smooth(it) }

    class Pair(var from: DockSlot, var to: DockSlot, var share: Float)

    private val pair = Pair(stage.dock, stage.dock, 0f)

    /** The two forms the bar is between, if both have a main button. */
    fun pair(): Pair? {
        var from: DockSlot? = stage.dock.takeIf { !it.hidden && it.knob != null }
        var moving = false
        for (index in stage.layers.indices) {
            val slot = stage.layers[index].dock
            val share = taken(slot)
            if (share <= 0f) continue
            if (slot.hidden || slot.knob == null) { from = null; moving = false; continue }
            // The button before it is gone already.
            if (share >= 0.999f || from == null || slot.late.value > 0f) { from = slot; moving = false; continue }
            pair.from = from
            pair.to = slot
            pair.share = smooth(share)
            moving = true
        }
        return if (moving) pair else null.also { rest() }
    }

    /** Between two forms it knows both of them, and afterwards none, or a page that was left would stay with the bar. */
    private fun rest() {
        pair.from = stage.dock
        pair.to = stage.dock
    }

    /** Only [slots] are left. */
    fun keep(slots: List<DockSlot>) {
        if (pair.from !in slots || pair.to !in slots) rest()
    }

    /** Whether the bar draws the main button of [slot], which then stands back. */
    fun lends(slot: DockSlot): Boolean = pair().let { it != null && (it.from === slot || it.to === slot) }
}

/** The share of the way on which what the bar held goes. What it is to hold comes on the rest. */
private const val Goes = 0.4f

/** So far a page has come when what it puts into the bar should be there. */
private const val Expected = 0.7f

private fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

/** The part of the card that shows: its lower [tall] pixels, [wide] in the middle. */
private class CardShape(private val tall: Float, private val wide: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val corner = with(density) { DockCorner.toPx() }.coerceAtMost(tall / 2)
        val side = (size.width - wide) / 2
        return Outline.Rounded(RoundRect(side, (size.height - tall).coerceAtLeast(0f), size.width - side, size.height, CornerRadius(corner)))
    }
}

/** Shows [page] with the bar of [stage] over it. The page is never measured again because the bar moves. */
@Composable
fun DockHost(stage: Stage<*>, modifier: Modifier = Modifier, returns: List<DockReturn> = emptyList(), returnsAtRoot: Boolean = true, page: @Composable () -> Unit) {
    val lift = remember { Lift() }
    DisposableEffect(lift) {
        lift.shown = true
        onDispose { lift.shown = false }
    }
    CompositionLocalProvider(LocalLift provides lift) { Bar(stage, lift, modifier, returns, returnsAtRoot, page) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Bar(stage: Stage<*>, lift: Lift, modifier: Modifier, returns: List<DockReturn>, returnsAtRoot: Boolean, page: @Composable () -> Unit) {
    val edge = WindowInsets.navigationBars.union(WindowInsets.ime)
    val rest = WindowInsets.navigationBars.union(WindowInsets.imeAnimationTarget)
    val top = WindowInsets.statusBars
    val shape = remember(stage) { DockShape(stage) }
    val placed = remember { DockPlace() }
    val colors = Vita.colors
    val shade = Color.Black.copy(alpha = if (colors.dark) 0.4f else 0.16f)
    val slots = listOf(stage.dock) + stage.layers.map { it.dock }
    val front = stage.layers.lastOrNull { !it.leaving }?.dock ?: stage.dock
    val capsule = front.capsule
    val away = stringResource(R.string.core_close)
    SideEffect {
        slots.forEach { it.edge = edge; it.shape = shape }
        shape.keep(slots)
        stage.dockPlace = placed
    }
    Layout(
        modifier = modifier.fillMaxSize().onPreviewKeyEvent { event ->
            val leaves = capsule?.opened == true && (event.key == Key.Escape && event.type == KeyEventType.KeyDown || event.key == Key.Back && event.type == KeyEventType.KeyUp)
            if (leaves) capsule.close()
            leaves
        },
        content = {
            // A card that has grown out of the bar closes with a touch beside it, so nothing else on the page can be meant.
            Box(if (front.stand.cards.isNotEmpty()) Modifier.clearAndSetSemantics { } else Modifier) { page() }
            // Not cut off by the card, and only there while something is open on the page in front.
            Box { slots.forEach { slot -> key(slot) { if (slot === front && slot.stand.cards.isNotEmpty()) Raised(slot.stand, overBar = true) } } }
            // The page runs out before the bar, and nothing of it comes out again below. Beside a capsule it does so more slowly.
            Spacer(
                Modifier.graphicsLayer().drawWithCache {
                    val above = FadeAbove.toPx()
                    val fade = Brush.verticalGradient(0f to colors.ground.copy(alpha = 0f), 0.6f to colors.ground.copy(alpha = 0.66f), 1f to colors.ground, startY = 0f, endY = above)
                    onDrawBehind {
                        val whole = placed.low() + above
                        val from = size.height - whole * shape.up.coerceIn(0f, 1f)
                        val long = lerp(above, maxOf(above, whole - FadeRest.toPx()), shape.loose)
                        translate(0f, from) { scale(1f, long / above, Offset.Zero) { drawRect(fade, size = Size(size.width, above)) } }
                        if (from + long < size.height) drawRect(colors.ground, Offset(0f, from + long), Size(size.width, size.height - from - long))
                    }
                },
            )
            // Beside the open places everything leads back.
            Box {
                if (capsule?.opened == true) Box(
                    Modifier.fillMaxSize().pointerInput(capsule) { detectTapGestures { capsule.close() } }
                        .semantics { contentDescription = away; onClick { capsule.close(); true } },
                )
            }
            Layout(
                modifier = Modifier.graphicsLayer {
                    shape.update()
                    val below = edge.getBottom(this)
                    val gap = DockGap.toPx()
                    translationY = -below - gap + (1f - shape.up.coerceIn(0f, 1f)) * (shape.tall + below + gap * 3)
                    clip = true
                    this.shape = CardShape(shape.tall, shape.wide)
                    shadowElevation = 14.dp.toPx() * shape.up.coerceIn(0f, 1f)
                    ambientShadowColor = shade
                    spotShadowColor = shade
                }.background(colors.sheet),
                content = {
                    slots.forEach { slot ->
                        val layer = stage.layers.find { it.dock === slot }
                        // A selection bar can occupy the list's lower edge. Other pages keep their shortcuts.
                        val ways = if (layer == null && !returnsAtRoot) emptyList() else returns.filterNot { it.here(layer?.screen) }
                        key(slot) { Slot(stage, slot, layer, shape, slot === front, ways) }
                    }
                    TravellingKnob(shape)
                },
            ) { parts, constraints ->
                val spare = Spare.roundToPx()
                val each = parts.dropLast(1).map { it.measure(constraints.copy(minHeight = 0, maxHeight = (constraints.maxHeight - spare).coerceAtLeast(0))) }
                val height = (each.maxOfOrNull { it.height } ?: 0) + spare
                val knob = parts.last().measure(Constraints.fixed(constraints.maxWidth, height))
                layout(constraints.maxWidth, height) {
                    each.forEach { it.place(0, height - it.height) }
                    knob.place(0, 0, 2f)
                }
            }
            Box { LiftedWords(lift) }
            // What stands on the edge of the card: under it, over it, and what of that can be touched.
            Box { EdgeLayer(front, placed, shape, over = false) }
            Box { EdgeLayer(front, placed, shape, over = true) }
            Box(Modifier.sharesTouch()) { EdgeHands(front, placed) }
            Box { slots.forEach { slot -> key(slot) { RimLayer(slot.rim, Modifier.fillMaxSize(), slot, shape, placed) } } }
        },
    ) { parts, constraints ->
        val side = DockSide.roundToPx()
        val width = minOf(constraints.maxWidth - side * 2, Widest.roundToPx()).coerceAtLeast(0)
        val room = (constraints.maxHeight - rest.getBottom(this) - top.getTop(this) - DockGap.roundToPx() * 2).coerceAtLeast(0)
        // Before the page, which leaves as much room as the bar takes.
        shape.full = width.toFloat()
        // A layout that is higher than it may be is put in the middle of what it was given, and would stand too low.
        val card = parts[4].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = room + Spare.roundToPx()))
        val pages = parts[0].measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
        val over = parts[1].measure(Constraints(maxWidth = constraints.maxWidth))
        val edgeFade = parts[2].measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
        val beside = parts[3].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val words = parts[5].measure(constraints.copy(minWidth = 0, minHeight = 0))
        val rims = parts[9].measure(Constraints.fixed(constraints.maxWidth, constraints.maxHeight))
        val onEdge = List(3) { parts[6 + it].measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            val x = (constraints.maxWidth - width) / 2
            placed.at(Rect(x.toFloat(), 0f, (x + width).toFloat(), constraints.maxHeight.toFloat()), shape, edge, this@Layout)
            pages.place(0, 0)
            edgeFade.place(0, 0)
            if (slots.any { it.stand.cards.isNotEmpty() }) {
                shape.update()
                over.place(constraints.maxWidth / 2, constraints.maxHeight - edge.getBottom(this@Layout) - DockGap.roundToPx() - shape.tall.roundToInt())
            }
            beside.place(0, 0)
            onEdge[0].place(0, 0)
            card.place(x, constraints.maxHeight - card.height)
            rims.place(0, 0)
            onEdge[1].place(0, 0)
            onEdge[2].place(0, 0)
            words.place(0, 0)
        }
    }
}

/** Where the card stands now, for what grows out of it or has to stay above it. */
@Stable
internal class DockPlace {
    private var area = Rect.Zero
    private var shape: DockShape? = null
    private var edge: WindowInsets? = null
    private var density: Density? = null

    fun at(area: Rect, shape: DockShape, edge: WindowInsets, density: Density) {
        this.area = area
        this.shape = shape
        this.edge = edge
        this.density = density
    }

    val corner: Float get() = density?.run { DockCorner.toPx() } ?: 0f

    fun card(): Rect {
        val shape = shape ?: return Rect.Zero
        val density = density ?: return Rect.Zero
        shape.update()
        val below = area.bottom - (edge?.getBottom(density) ?: 0) - with(density) { DockGap.toPx() }
        val side = (area.width - shape.wide) / 2
        return Rect(area.left + side, below - shape.tall, area.right - side, below)
    }

    /** What the bar takes of the lower edge, without the places that have grown out of it and without its coming and going. */
    fun low(): Float {
        val shape = shape ?: return 0f
        val density = density ?: return 0f
        shape.update()
        return with(density) { (edge?.getBottom(this) ?: 0) + shape.low + DockGap.toPx() }
    }

    /** As [taken], with the card that [stand] has put on the bar. */
    fun reach(stand: Stand): Int {
        val density = density ?: return 0
        val high = if (stand.front == null) 0f else (stand.high() + with(density) { DockGap.toPx() }) * stand.grown.value.coerceIn(0f, 1f)
        return taken() + high.roundToInt()
    }

    /** What the card takes of the lower edge at this moment, in pixels. */
    fun taken(): Int {
        val shape = shape ?: return 0
        val density = density ?: return 0
        shape.update()
        return with(density) { (edge?.getBottom(this) ?: 0) + ((shape.tall + DockGap.toPx()) * shape.up.coerceIn(0f, 1f)).roundToInt() }
    }
}

@Composable
private fun Slot(stage: Stage<*>, slot: DockSlot, layer: Layer<*>?, shape: DockShape, front: Boolean, returns: List<DockReturn>) {
    SideEffect { slot.returns = returns.isNotEmpty() }
    val form = slot.form
    val away = form == null || form == DockForm.Hidden
    LaunchedEffect(slot) {
        snapshotFlow { slot.hidden || slot.form != null && slot.height > 0 && slot.measured }.first { it }
        if (slot === stage.dock) slot.ready.snapTo(1f) else slot.ready.animateTo(1f, Springs.spatial())
    }
    LaunchedEffect(slot) {
        snapshotFlow { slot.measured }.first { it }
        if (slot.correctsHeight) slot.right.animateTo(1f, Springs.spatial())
    }
    // Only a bar that sets out by a guess has its size before it has anything to hold.
    if (slot.guessed) LaunchedEffect(slot) {
        snapshotFlow { slot.cover() > Expected }.first { it }
        if (!slot.measured) slot.late.animateTo(1f, Springs.quick())
    }
    LaunchedEffect(slot, form == DockForm.Hidden) {
        val to = if (form == DockForm.Hidden) 0f else 1f
        // A page that never had one takes the bar away as it opens itself.
        if (slot.ready.value == 0f) slot.there.snapTo(to) else slot.there.animateTo(to, Springs.spatial())
    }
    // What it held stays while the card sinks.
    val last = remember(slot) { arrayOfNulls<DockForm>(1) }
    if (!away) last[0] = form
    val gone by remember(slot) { derivedStateOf { slot.hidden && slot.there.value <= 0.001f } }
    val shown = last[0].takeIf { !gone }
    val drag = rememberDraggableState { by -> layer?.let { stage.pull(it, by / shape.travel(it)) } }
    Box(
        Modifier.zIndex(if (front) 1f else 0f)
            .then(if (front && !away) Modifier else Modifier.clearAndSetSemantics { })
            .graphicsLayer {
                alpha = shape.seen(slot)
                // During Back the card narrows towards the Home capsule before the
                // composer fades away. Fit its outer controls without reflowing text.
                if (shown is DockForm.Write && alpha > 0f && alpha < 1f && size.width > 0f && size.height > 0f) {
                    shape.update()
                    if (shape.loose > 0f) {
                        val fit = minOf(1f, shape.wide / size.width, shape.tall / size.height).coerceAtLeast(0f)
                        scaleX = fit
                        scaleY = fit
                        translationY = (size.height - shape.tall) / 2f
                    }
                }
            }
            .drawWithContent {
                val from = shape.shownFrom(slot)
                val to = shape.shownTo(slot)
                if (to == Float.MAX_VALUE && from == 0f) drawContent()
                else if (from < size.height && to > from) clipRect(top = (size.height - to).coerceAtLeast(0f), bottom = size.height - from) { this@drawWithContent.drawContent() }
            }
            // The page beneath the card must not feel a finger on it, and neither must what another page has left in the bar.
            .pointerInput(front) {
                val pass = if (front) PointerEventPass.Main else PointerEventPass.Initial
                awaitPointerEventScope { while (true) awaitPointerEvent(pass).let { event -> if (!front) event.changes.forEach { it.consume() } } }
            }
            .then(
                if (!slot.floats) Modifier
                else Modifier.draggable(drag, Orientation.Vertical, onDragStopped = { velocity -> layer?.let { stage.letGo(it, velocity / shape.travel(it), velocity) } }),
            ),
    ) {
        WithReturns(slot, returns) {
            val locals = slot.locals
            if (shown != null && locals != null) CompositionLocalProvider(locals) { CompositionLocalProvider(LocalTouched provides null, LocalRim provides slot.rim) {
                if (shown is DockForm.Places) DockPlaces(slot, shown, front) else Sized(slot) {
                    when (shown) {
                        is DockForm.Actions -> DockActions(shown)
                        // It is long to compose, and the page it belongs to is on its way.
                        is DockForm.Write -> if (slot === stage.dock) shown.content() else Gently(whole = false, fades = false) { shown.content() }
                        is DockForm.Places, DockForm.Hidden -> Unit
                    }
                }
            } } else if (shown != null && slot.returns) Sized(slot) {}
        }
    }
}

@Composable
private fun Sized(slot: DockSlot, content: @Composable () -> Unit) = Layout(content) { parts, constraints ->
    val each = parts.map { it.measure(constraints) }
    val height = each.maxOfOrNull { it.height } ?: 0
    slot.measured(height)
    layout(constraints.maxWidth, height) { each.forEach { it.place(0, 0) } }
}

/** The card on its own, for a page that is shown without a [DockHost]. The places need one, and are not there without it. */
@Composable
internal fun DockAlone(form: DockForm) {
    if (form == DockForm.Hidden || form is DockForm.Places) return
    val colors = Vita.colors
    val shade = Color.Black.copy(alpha = if (colors.dark) 0.4f else 0.16f)
    val rim = remember { Rim() }
    Box(Modifier.navigationBarsPadding().imePadding(), contentAlignment = Alignment.BottomCenter) {
        Box(
            Modifier.padding(start = DockSide, end = DockSide, bottom = DockGap).widthIn(max = Widest)
                .graphicsLayer { shadowElevation = 14.dp.toPx(); shape = DockOutline; clip = true; ambientShadowColor = shade; spotShadowColor = shade }.background(colors.sheet),
        ) {
            when (form) {
                is DockForm.Actions -> DockActions(form)
                is DockForm.Write -> CompositionLocalProvider(LocalRim provides rim) { form.content() }
                is DockForm.Places, DockForm.Hidden -> Unit
            }
        }
        RimLayer(rim, Modifier.matchParentSize())
    }
}
