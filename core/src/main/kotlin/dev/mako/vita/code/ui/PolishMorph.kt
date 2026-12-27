package dev.mako.vita.code.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.dock.LocalRim
import dev.mako.vita.code.ui.dock.RimLight
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.polish
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** When what happens. Pure numbers, in milliseconds and shares. */
internal object PolishTiming {
    /** The old words go in this time. */
    const val Out = 150f
    const val UndoOut = 170f
    const val UndoIn = 130f

    /** One pass of light through the words. */
    const val Pass = 1_500f

    /** A pass takes this much longer than the time until the next one, so the words are never without light for long. */
    const val Overlap = 1.3f

    /** The light needs this long from the button through all of the words, in seconds. */
    const val Spread = 0.9f

    /** How wide the front of light is, as a share of the line. */
    const val Front = 0.42f

    /** How far a line rises into its place, in dp. */
    const val Lift = 4f

    /** The new words need this long. More lines overlap more and take hardly longer. */
    fun arrival(lines: Int): Float = 640f + 34f * (lines.coerceIn(1, 11) - 1)

    fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** How much of [line] has formed at [progress], from 0 to 1. Several lines form at once, each a little after the one above. */
    fun formed(progress: Float, line: Int, lines: Int): Float {
        if (progress >= 1f) return 1f
        val n = lines.coerceAtLeast(1)
        val each = if (n == 1) 1f else 0.56f
        val step = if (n == 1) 0f else (1f - each) / (n - 1)
        return smooth((progress - line.coerceIn(0, n - 1) * step) / each)
    }

    /** The light on the edge starts to run together at this share of the arrival. */
    const val Gather = 0.42f

    /** How wide, how steep and how bright the light of pass number [pass] is. No two in a row are the same. */
    fun light(pass: Int): Light {
        val a = ((pass * 0.618034f) % 1f + 1f) % 1f
        val b = ((pass * 0.754878f + 0.31f) % 1f + 1f) % 1f
        return Light(wide = 0.62f + 0.36f * a, slant = 0.16f + 0.24f * b, endFirst = pass % 2 != 0)
    }

    class Light(val wide: Float, val slant: Float, val endFirst: Boolean)
}

/**
 * Rewriting a message in its own box. The words stay the user's until the answer is there: light runs
 * through them and along the edge, then they dissolve and the new ones form in their place.
 *
 * [words] reads the text of the field. Everything here is called on the main thread.
 */
@Stable
class PolishState(private val words: () -> String) {
    internal enum class Phase { Rest, Leaving, Between, Forming }

    /** It works on the words, which are still the user's. */
    var busy by mutableStateOf(false)
        private set

    /** The words are changing, so a caret would stand between them. */
    val moving: Boolean get() = phase != Phase.Rest

    /** Goes up when the light has reached the button, which is when it becomes Undo. */
    var landed by mutableIntStateOf(0)
        private set

    /** The user wrote while it worked. Their words stay, and the request should be cancelled. */
    var onInterrupted: () -> Unit = {}

    /** The layout of the shown text and how far it is scrolled, as the field knows them. */
    var layout: () -> TextLayoutResult? = { null }
        private set
    var scrolled: () -> Int = { 0 }
        private set
    private var field: Any? = null

    /** [field] shows the words from now on. */
    fun shown(field: Any, layout: () -> TextLayoutResult?, scrolled: () -> Int) {
        this.field = field
        this.layout = layout
        this.scrolled = scrolled
    }

    /**
     * [field] is gone, unless another one has taken over already. This lives as long as a draft does, and whatever it
     * still knew of the field would keep the whole page.
     */
    fun gone(field: Any) {
        if (this.field === field) shown(Unit, { null }, { 0 })
    }

    internal var phase by mutableStateOf(Phase.Rest)
        private set

    /** How far the old words are gone or the new ones have formed. */
    internal var progress by mutableFloatStateOf(0f)
        private set

    /** Seconds the light has been on, and how strong it is. */
    internal var time by mutableFloatStateOf(0f)
        private set
    internal var glow by mutableFloatStateOf(0f)
        private set

    /** The words are new, so the light that is still on the edge no longer touches them. */
    internal var fresh = false
        private set

    /** How far the light has run together, and the bloom on the button when it arrives. */
    internal var gather by mutableFloatStateOf(0f)
        private set
    internal var bloom by mutableFloatStateOf(0f)
        private set

    /** The height the text had, and how far it has come to its new one. */
    internal var heightFrom by mutableIntStateOf(0)
    internal val height = Animatable(1f)
    internal var button: LayoutCoordinates? = null

    /** How far a press on the button has filled up, from 0 to 1. The light gathers there and goes out from it. */
    val charge = Animatable(0f)

    /** The same for as long as the button holds its light, and how full it was when it gave it away. */
    internal val held: Float get() = if (busy) 0f else charge.value.coerceIn(0f, 1f)
    internal var push = 0f
        private set

    /** How full it was when the finger left it too early, or 0. */
    private var left = 0f

    /** What is on its way to the button goes on and fades when the finger leaves. It does not turn round. */
    internal val drawn: Float get() = if (left > 0f) left + (left - held).coerceAtLeast(0f) * 0.6f else held
    internal val wanes: Float get() = if (left > 0f) (held / left).coerceAtMost(1f) else 1f

    /** How bright the light is that has left the button. Without motion it is simply there while it works. */
    internal val works: Float get() = if (still) (if (busy) 1f else 0f) else glow

    /** How bright the light on the words is. */
    internal val lit: Float get() = maxOf(works, charge.value * 0.9f)

    /** How much the button glows. At the end that is the last of it. */
    internal val glows: Float get() {
        val works = works
        val given = if (works <= 0f) 0f else if (still) 0.45f else 0.55f * (0.75f + 0.25f * sin(time * 4.9f)) + 0.5f * exp(-time * 5f) + 0.3f * gather
        return maxOf(0.8f * held * held, given * works, 0.8f * PolishTiming.smooth(bloom)).coerceAtMost(1f)
    }

    /** Something of the light can be seen. */
    internal val shines: Boolean get() = charge.value > 0f || works > 0f || bloom > 0f

    /** How much the box gives way under the thumb. */
    internal val gives: Float get() = if (still) 0f else if (busy || glow > 0f && charge.value <= 0f) push * exp(-time * 9f) else held

    /** Seconds since it left the button, for whoever draws how it leaves. */
    val since: Float get() = if (busy) time else Float.MAX_VALUE

    /** Fills up in [millis], of which the first [quiet] show nothing. It goes by the clock of the screen, so what is seen is what counts. */
    suspend fun fill(quiet: Int, millis: Int) {
        if (!busy && phase == Phase.Rest) fresh = false
        left = 0f
        val before = charge.value
        val start = withFrameNanos { it }
        while (true) {
            val passed = (withFrameNanos { it } - start) / 1e6f
            // What is left of a press right before this one goes on its way out, until the new one has overtaken it.
            charge.snapTo(maxOf((passed - quiet) / (millis - quiet), before * (1f - passed / 200f)).coerceIn(0f, 1f))
            if (passed >= millis) return
        }
    }

    suspend fun empty() {
        left = held
        charge.animateTo(0f, Springs.settle())
        left = 0f
    }

    /** The clock of the screen it is shown on. Without one there is nothing to see, and texts are only swapped. */
    internal var clock: MonotonicFrameClock? = null
    var still = false
        internal set

    private var began: String? = null
    private var turn = 0

    fun start() {
        turn++
        began = words()
        phase = Phase.Rest
        gather = 0f
        time = 0f
        push = charge.value.coerceIn(0f, 1f)
        glow = maxOf(glow, charge.value * 0.9f)
        fresh = false
        busy = true
    }

    /** Puts the light out. The words stay as they are. */
    fun stop() {
        turn++
        busy = false
        began = null
        phase = Phase.Rest
        progress = 0f
    }

    /**
     * Takes the answer. [change] sets the new text once the old words are gone. False, without calling it, when
     * the words are no longer the ones it started with, or when something stopped it on the way.
     */
    suspend fun arrive(change: () -> Unit): Boolean {
        val start = began ?: return false
        if (!busy || words() != start) return false
        val mine = turn
        val on = clock
        if (on == null || still) {
            began = null
            busy = false
            change()
            landed++
            return true
        }
        var done = false
        fun put() {
            done = true
            change()
        }
        return withContext(on) {
            coroutineScope {
                try {
                    if (start.isNotBlank()) run(mine, Phase.Leaving, PolishTiming.Out)
                    if (turn != mine || words() != start) return@coroutineScope false
                    val after = swap(::put)
                    began = words()
                    if (turn != mine) return@coroutineScope true
                    busy = false
                    val stretch = launch { height.animateTo(1f, Springs.spatial()) }
                    val lines = after?.lineCount ?: 1
                    run(mine, Phase.Forming, PolishTiming.arrival(lines)) { share ->
                        gather = PolishTiming.smooth((share - PolishTiming.Gather) / (1f - PolishTiming.Gather))
                    }
                    stretch.join()
                    if (turn == mine) {
                        landed++
                        bloom = 1f
                    }
                    true
                } finally {
                    // Whoever leaves while the old words go finds the new ones when they come back.
                    if (!done && turn == mine && words() == start) put()
                    if (turn == mine) rest()
                }
            }
        }
    }

    /** Gives the user's own words back, the same way backwards and faster. */
    suspend fun undo(change: () -> Unit) {
        val mine = ++turn
        busy = false
        val on = clock
        if (on == null || still) return change()
        var done = false
        withContext(on) {
            coroutineScope {
                try {
                    run(mine, Phase.Forming, PolishTiming.UndoOut, backwards = true)
                    // Whatever comes between, an Undo that was asked for is done.
                    done = true
                    swap(change)
                    if (turn != mine) return@coroutineScope
                    launch { height.animateTo(1f, Springs.spatial()) }
                    run(mine, Phase.Leaving, PolishTiming.UndoIn, backwards = true)
                } finally {
                    if (!done) change()
                    if (turn == mine) rest()
                }
            }
        }
    }

    private fun rest() {
        phase = Phase.Rest
        progress = 0f
        busy = false
        began = null
    }

    /** Sets the new text behind an empty box and waits until the field has laid it out. */
    private suspend fun swap(change: () -> Unit): TextLayoutResult? {
        phase = Phase.Between
        fresh = true
        val before = layout()
        height.snapTo(0f)
        change()
        var after = layout()
        var waited = 0
        while (after === before && waited++ < 4) {
            withFrameNanos { }
            after = layout()
        }
        return after
    }

    private suspend fun run(mine: Int, next: Phase, millis: Float, backwards: Boolean = false, onEach: (Float) -> Unit = {}) {
        if (turn != mine) return
        progress = if (backwards) 1f else 0f
        phase = next
        val start = withFrameNanos { it }
        while (turn == mine) {
            val share = (withFrameNanos { it } - start) / 1e6f / millis
            if (turn != mine) return
            progress = if (backwards) 1f - share.coerceAtMost(1f) else share.coerceAtMost(1f)
            onEach(share.coerceAtMost(1f))
            if (share >= 1f) return
        }
    }

    /** Notices that the user writes. */
    internal suspend fun watch() = snapshotFlow { words() }.collect { now ->
        val start = began ?: return@collect
        // Between, the text changes because the answer sets it.
        if (phase == Phase.Between || now == start) return@collect
        val worked = busy
        stop()
        if (worked) onInterrupted()
    }

    /** Runs the light for as long as there is any. */
    internal suspend fun shine() {
        var last = withFrameNanos { it }
        if (glow <= 0f) time = 0f
        while (busy || glow > 0f || bloom > 0f) {
            val now = withFrameNanos { it }
            val passed = ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
            time += passed
            val wanted = if (busy || (phase != Phase.Rest && gather < 1f && turn > 0 && began != null)) 1f else 0f
            glow += (wanted - glow) * (1f - exp(-passed * if (wanted > glow) 7f else 11f))
            if (wanted == 0f && glow < 0.004f) glow = 0f
            bloom = (bloom - passed / 0.55f).coerceAtLeast(0f)
        }
        if (!busy && phase == Phase.Rest) gather = 0f
    }
}

/**
 * On the words themselves: on the box around the text inside the field. The height follows a new text on
 * the usual spring, unless [height] is false and somebody else sees to it.
 */
@Composable
fun Modifier.polishText(state: PolishState, height: Boolean = true, ground: Color = Vita.colors.sheet): Modifier {
    val colors = Vita.colors
    val light = Vita.polish
    val paints = remember(colors, light, ground) { PolishColors(colors, light, ground) }
    val ink = rememberGraphicsLayer()
    val lines = remember { FormingLines() }
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val view = LocalView.current
    LaunchedEffect(state) {
        state.clock = coroutineContext[MonotonicFrameClock]
        state.still = (coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        try {
            state.watch()
        } finally {
            // It may go on working for somebody who looks elsewhere. The answer is then simply there.
            state.clock = null
        }
    }
    val lit = state.busy || state.moving
    LaunchedEffect(state, lit) { if (!state.still) state.shine() }
    LaunchedEffect(state) {
        var before = state.landed
        snapshotFlow { state.landed }.collect { if (it > before) Haptics.arrive(view); before = it }
    }
    return onGloballyPositioned { place[0] = it }.layout { measurable, constraints ->
        val inside = measurable.measure(constraints)
        val share = state.height.value
        if (state.phase == PolishState.Phase.Rest || state.phase == PolishState.Phase.Leaving && share >= 1f) state.heightFrom = inside.height
        val tall = if (height && share != 1f) (state.heightFrom + (inside.height - state.heightFrom) * share).roundToInt().coerceAtLeast(0) else inside.height
        layout(inside.width, tall) { inside.place(0, 0) }
    }.graphicsLayer {
        // Light is laid on the letters alone, which needs them on a layer of their own.
        compositingStrategy = if (state.lit > 0f || state.phase != PolishState.Phase.Rest) CompositingStrategy.Offscreen else CompositingStrategy.Auto
    }.drawWithCache {
        val passes = Passes(paints, size)
        onDrawWithContent {
            when (state.phase) {
                PolishState.Phase.Rest -> {
                    drawContent()
                    if (state.lit > 0f && !state.fresh) with(passes) { draw(state, place[0], state.lit) }
                }
                PolishState.Phase.Leaving -> {
                    drawContent()
                    val gone = PolishTiming.smooth(state.progress)
                    with(passes) { draw(state, place[0], state.lit.coerceAtLeast(gone)) }
                    drawRect(Color.White, alpha = 1f - gone, blendMode = BlendMode.DstIn)
                }
                PolishState.Phase.Between -> Unit
                PolishState.Phase.Forming -> {
                    lines.follow(state, paints, 1.dp.toPx())
                    form(lines, ink, state.progress, PolishTiming.Lift.dp.toPx())
                }
            }
        }
    }
}

/** The light that passes through the words, again and again and never quite the same. */
private class Passes(private val paints: PolishColors, private val size: Size) {
    /** Two are on their way at a time: one leaves while the next comes in. */
    private val beams = arrayOfNulls<Beam>(2)

    private inner class Beam(val number: Int) {
        private val light = PolishTiming.light(number)
        private val wide = size.width * light.wide
        private val rise = size.height * light.slant + wide * light.slant * light.slant
        private val end = Offset(wide, -wide * light.slant)
        private val one = if (light.endFirst) paints.words.end else paints.words.start
        private val two = if (light.endFirst) paints.words.start else paints.words.end
        val color = Brush.linearGradient(
            0f to one.copy(alpha = 0f), 0.2f to one.copy(alpha = 0.6f), 0.4f to one, 0.54f to paints.words.crest, 0.68f to two, 0.84f to two.copy(alpha = 0.55f), 1f to two.copy(alpha = 0f),
            start = Offset.Zero, end = end,
        )

        fun left(share: Float): Float {
            // Slower in the middle, where one looks.
            val eased = share + 0.05f * sin(share * 2f * Math.PI.toFloat())
            return -wide - rise + (size.width + wide + 2f * rise) * eased
        }
    }

    private fun beam(number: Int): Beam = beams[number and 1]?.takeIf { it.number == number } ?: Beam(number).also { beams[number and 1] = it }

    /** From the button on: behind the front the words are given away, on it they shine. One drawing, made larger. */
    private val front = Brush.radialGradient(
        0f to paints.rest, 0.52f to paints.rest, 0.68f to paints.words.end, 0.8f to paints.words.crest, 0.9f to paints.words.start, 1f to paints.words.start.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
    )

    /** While the button is held they shine in its light, more the nearer they are to it. */
    private val near = Brush.radialGradient(0f to paints.words.body, 1f to paints.words.body.copy(alpha = 0f), center = Offset.Zero, radius = 1f)

    fun DrawScope.draw(state: PolishState, place: LayoutCoordinates?, strength: Float) {
        val button = state.button?.takeIf { it.isAttached && place?.isAttached == true }
        val works = state.works
        // Without motion the words only step back.
        if (state.still && works > 0f) return drawRect(paints.rest, alpha = works, blendMode = BlendMode.SrcAtop)
        val spreads = if (state.busy || state.moving || works > 0f) state.time / PolishTiming.Spread else 0f
        if (button == null || spreads >= 1f) return passes(if (button == null) state.time else state.time - PolishTiming.Spread, strength)
        val from = place!!.localPositionOf(button, Offset(button.size.width / 2f, button.size.height / 2f))
        val far = Offset(maxOf(abs(from.x), abs(size.width - from.x)), maxOf(abs(from.y), abs(size.height - from.y))).getDistance()
        val charge = state.charge.value.coerceIn(0f, 1f)
        // Once it is given away it fades where it is.
        if (charge > 0f) round(near, from, (30f + 190f * if (state.busy) 1f else charge).dp.toPx(), charge)
        // The front has left the last word when the middle of it is as far as the furthest corner.
        if (works > 0f) round(front, from, far / 0.52f * PolishTiming.smooth(spreads), strength)
    }

    private fun DrawScope.round(brush: Brush, from: Offset, reach: Float, alpha: Float) {
        if (reach >= 1f) translate(from.x, from.y) {
            scale(reach, reach, Offset.Zero) { drawRect(brush, Offset(-from.x / reach, -from.y / reach), Size(size.width / reach, size.height / reach), alpha = alpha.coerceIn(0f, 1f), blendMode = BlendMode.SrcAtop) }
        }
    }

    private fun DrawScope.passes(time: Float, strength: Float) {
        val passed = time.coerceAtLeast(0f) * 1_000f / PolishTiming.Pass
        val now = passed.toInt()
        // What the light does not touch steps back a little and stays easy to read.
        drawRect(paints.rest, alpha = strength, blendMode = BlendMode.SrcAtop)
        for (number in maxOf(0, now - 1)..now) {
            val share = (passed - number) / PolishTiming.Overlap
            if (share >= 1f) continue
            val beam = beam(number)
            val x = beam.left(share)
            translate(x, 0f) { drawRect(beam.color, Offset(-x, 0f), size, alpha = strength, blendMode = BlendMode.SrcAtop) }
        }
    }
}

/** The lines of the new text that can be seen, each with a front of light in its own direction. */
private class FormingLines {
    class Line(val top: Float, val bottom: Float, val start: Float, val end: Float, paints: PolishColors, number: Int) {
        private val tail = (start - end) * PolishTiming.Front
        private val one = if (number % 2 == 0) paints.words.start else paints.words.end
        private val two = if (number % 2 == 0) paints.words.end else paints.words.start
        val light = Brush.horizontalGradient(0f to one.copy(alpha = 0f), 0.34f to one.copy(alpha = 0.8f), 0.6f to two, 0.8f to paints.words.crest, 1f to paints.words.crest, startX = tail, endX = 0f)
        val cover = Brush.horizontalGradient(0f to Color.White, 0.5f to Color.White, 0.8f to Color.White.copy(alpha = 0.55f), 1f to Color.Transparent, startX = tail, endX = 0f)
    }

    private var text: TextLayoutResult? = null
    private var top = -1
    var lines: List<Line> = emptyList()
        private set

    fun follow(state: PolishState, paints: PolishColors, halo: Float) {
        val now = state.layout()
        val scrolled = state.scrolled()
        if (now === text && scrolled == top) return
        text = now
        top = scrolled
        lines = if (now == null || now.lineCount == 0) emptyList() else {
            val first = now.getLineForVerticalPosition(scrolled.toFloat())
            (first until now.lineCount).map { line ->
                val left = now.getLineLeft(line) - halo
                val right = now.getLineRight(line) + halo
                val rtl = now.getParagraphDirection(now.getLineStart(line)) == ResolvedTextDirection.Rtl
                Line(now.getLineTop(line) - scrolled, now.getLineBottom(line) - scrolled, if (rtl) right else left, if (rtl) left else right, paints, line)
            }
        }
    }
}

private fun ContentDrawScope.form(forming: FormingLines, ink: GraphicsLayer, progress: Float, lift: Float) {
    val lines = forming.lines
    if (lines.isEmpty()) return drawContent()
    ink.record { this@form.drawContent() }
    val shown = lines.count { it.top < size.height }.coerceAtLeast(1)
    for (index in 0 until shown) {
        val line = lines[index]
        val formed = PolishTiming.formed(progress, index, shown)
        if (formed <= 0f) continue
        translate(top = (1f - formed) * lift) {
            clipRect(0f, line.top, size.width, line.bottom) {
                drawLayer(ink)
                if (formed < 1f) {
                    val x = line.start + (line.end - line.start) * (1f + PolishTiming.Front) * formed
                    translate(x, 0f) {
                        drawRect(line.light, Offset(-x, 0f), size, blendMode = BlendMode.SrcAtop)
                        drawRect(line.cover, Offset(-x, 0f), size, blendMode = BlendMode.DstIn)
                    }
                }
            }
        }
    }
}

/**
 * On the card of the message box, over its ground, which has the color [ground]. The light comes out of the button that
 * has [polishButton], lies on the edge and floods the box, and goes back there at the end.
 */
@Composable
fun Modifier.polishEdge(state: PolishState, shape: Shape, ground: Color = Vita.colors.sheet): Modifier {
    val colors = Vita.colors
    val light = Vita.polish
    val paints = remember(colors, light, ground) { PolishColors(colors, light, ground) }
    val rim = LocalRim.current
    val edge = remember(state) { PolishRim(state) }
    if (rim != null) DisposableEffect(rim, edge) {
        rim.light = edge
        onDispose { if (rim.light === edge) rim.light = null }
    }
    return onGloballyPositioned { edge.place = it }.drawWithCache {
        val size = size
        val density = Density(density, fontScale)
        val direction = layoutDirection
        // It takes most of a frame, and a box that opens or grows has none of this light.
        val made = lazy(LazyThreadSafetyMode.NONE) {
            EdgeLight(Path().apply { addOutline(shape.createOutline(size, direction, density)) }, size, density.density, direction == LayoutDirection.Rtl, paints)
        }
        edge.mesh = made
        onDrawWithContent {
            if (!state.shines) return@onDrawWithContent drawContent()
            val mesh = made.value
            mesh.move(state, edge.place)
            with(mesh) { inside(state, cut = rim == null) }
            drawContent()
            if (rim == null) with(mesh) { edge(state, 1f) }
        }
    }
}

/** The light on the edge, for whoever draws it over the bar. */
private class PolishRim(private val state: PolishState) : RimLight {
    var mesh: Lazy<EdgeLight>? = null
    var place: LayoutCoordinates? = null
    override val lit: Boolean get() = state.shines

    override fun DrawScope.draw(on: LayoutCoordinates, seen: Float) {
        val place = place?.takeIf { it.isAttached && on.isAttached } ?: return
        val mesh = mesh?.value ?: return
        val at = on.localPositionOf(place, Offset.Zero)
        mesh.move(state, place)
        translate(at.x, at.y) { with(mesh) { edge(state, seen) } }
    }
}

/** On the button the light comes from: it glows more the fuller it is, breathes while the light is away, and takes it in again at the end. */
@Composable
fun Modifier.polishButton(state: PolishState): Modifier {
    val light = Vita.polish
    val dark = Vita.colors.dark
    val mine = remember(state) { arrayOfNulls<LayoutCoordinates>(1) }
    // The state outlives the page, and through this it would keep all of it.
    DisposableEffect(state) { onDispose { if (state.button === mine[0]) state.button = null } }
    return onGloballyPositioned { mine[0] = it; state.button = it }.drawWithCache {
        val r = GlowReach.dp.toPx()
        val glow = Brush.radialGradient(
            *Array(17) { val at = it / 16f; at to light.body.copy(alpha = glowAt(at * GlowReach)) }, center = Offset(size.width / 2, size.height / 2), radius = r,
        )
        onDrawBehind {
            val now = state.glows * if (dark) 1f else PaperGlow
            if (now > 0f) drawCircle(glow, r, alpha = now)
        }
    }
}
