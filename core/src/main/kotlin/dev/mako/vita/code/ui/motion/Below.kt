package dev.mako.vita.code.ui.motion

import android.app.Activity
import android.graphics.HardwareBufferRenderer
import android.graphics.PixelFormat
import android.graphics.RenderNode
import android.hardware.DataSpace
import android.hardware.HardwareBuffer
import android.hardware.SyncFence
import android.os.Build
import android.view.Choreographer
import android.view.Display
import android.view.SurfaceControl
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.core.graphics.withSave
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutCoordinates
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.node.requireView
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.theme.Vita
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine

/** Something that moves without an end and can be drawn by the window or under it, to the same pixels. */
interface Drifter : DelegatableNode {
    /** What lies on what: the wave first, then what reflects it, then what stands on that, then a light on words. */
    val rank: Int

    /** The color of the page. */
    val page: Color

    /** The color right behind it, or none where it brings its own. */
    val ground: Color

    /** So many pixels beyond its own size it draws. */
    val reach: Int

    /** It fills this circle and nothing outside of it, so that what lies around it stays. */
    val round: Circle? get() = null

    /** Where [Below] last found it, or null while the window draws it. */
    var held: Held?

    /** It moves, or does again and again. */
    fun runs(): Boolean

    /** Another number whenever it looks different from before. */
    fun mark(): Int

    /** Nothing it is in is see-through at this moment. A hole would show what lies behind that, and not the wave. */
    fun whole(): Boolean

    /** All that the window has in its place, from the ground up. */
    fun DrawScope.drift()

    /** Has the window draw it again. */
    fun redraw()
}

/** In pixels, from the corner of what it is in. */
data class Circle(val center: Offset, val radius: Float)

/** A place in the window, in whole pixels, with the size of what is drawn there. */
class Held(val x: Int, val y: Int, val size: Size) {
    /** Its last drawing, and the mark it had then. */
    internal var drawing: RenderNode? = null
    internal var mark = 0

    fun holds(other: Held) = other.x >= x && other.y >= y && other.x + other.size.width <= x + size.width && other.y + other.size.height <= y + size.height
}

/** Ranks of what is drawn under the window. */
const val Waves = 0
const val Mirrors = 1
const val Streams = 2
const val Lights = 3

/**
 * Draws like `drawBehind` something that moves on the clock of [Beat], in the window or under it. It lies on nothing but the
 * color [ground], and on the wave or its reflection if it stands there. [reach] pixels beyond its size are its own as well.
 * One that is [round] fills no more than that circle. [mark] is another number whenever it looks different.
 */
@Composable
fun Modifier.drifts(rank: Int, ground: Color, reach: Int = 0, round: Circle? = null, mark: () -> Int, runs: () -> Boolean, whole: () -> Boolean = { true }, draw: DrawScope.() -> Unit): Modifier {
    val solid = LocalSolid.current
    val seen = seenHere()
    return this then DriftElement(LocalBelow.current, rank, Vita.colors.ground, ground, reach, round, mark, { seen() && runs() }, { whole() && solid() }, draw)
}

private data class DriftElement(
    val below: Below?, val rank: Int, val page: Color, val ground: Color, val reach: Int, val round: Circle?, val mark: () -> Int, val runs: () -> Boolean, val whole: () -> Boolean, val draw: DrawScope.() -> Unit,
) : ModifierNodeElement<DriftNode>() {
    override fun create() = DriftNode(this)
    override fun update(node: DriftNode) = node.wear(this)
}

private class DriftNode(private var look: DriftElement) : Modifier.Node(), DrawModifierNode, Drifter {
    override val rank get() = look.rank
    override val page get() = look.page
    override val ground get() = look.ground
    override val reach get() = look.reach
    override val round get() = look.round
    override var held: Held? = null

    fun wear(next: DriftElement) {
        look = next
        held?.drawing?.discardDisplayList()
        invalidateDraw()
    }

    override fun onAttach() { look.below?.add(this) }
    override fun onDetach() { look.below?.remove(this) }
    override fun mark() = look.mark()
    override fun runs() = look.runs()
    override fun whole() = look.whole()
    override fun redraw() = invalidateDraw()
    override fun DrawScope.drift() = look.draw(this)
    override fun ContentDrawScope.draw() = drawDrifter(this@DriftNode) { look.draw(this) }
}

/** Draws a [light] that moves over its content and is seen on nothing else. It goes under the window only with the one color that all of it lies [on]. */
@Composable
fun Modifier.lights(on: Color?, mark: () -> Int, light: DrawScope.() -> Unit): Modifier = this then LightElement(LocalBelow.current, Vita.colors.ground, on, mark, seenHere(), LocalSolid.current, light)

/** Under another page nothing goes on, although the same thread may go on up there. */
@Composable
private fun seenHere(): () -> Boolean {
    val covered = LocalCovered.current
    val front = LocalOnTop.current && LocalTabShown.current
    return { front && !covered() }
}

private data class LightElement(val below: Below?, val page: Color, val on: Color?, val mark: () -> Int, val seen: () -> Boolean, val solid: () -> Boolean, val light: DrawScope.() -> Unit) : ModifierNodeElement<LightNode>() {
    override fun create() = LightNode(this)
    override fun update(node: LightNode) = node.wear(this)
}

private class LightNode(private var look: LightElement) : Modifier.Node(), DrawModifierNode, Drifter {
    override val rank get() = Lights
    override val page get() = look.page
    override val ground get() = look.on ?: Color.Unspecified
    override val reach get() = 0
    override var held: Held? = null

    /** What it lies on, as the window has drawn it last, and how often it has. */
    private var words: GraphicsLayer? = null
    private var drawn = 0

    fun wear(next: LightElement) {
        look = next
        invalidateDraw()
    }

    override fun onAttach() { look.below?.add(this) }
    override fun onDetach() {
        look.below?.remove(this)
        words?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        words = null
    }
    override fun mark() = look.mark() + drawn * 31
    override fun runs() = look.seen()
    override fun whole() = look.on != null && words != null && look.solid()
    override fun redraw() = invalidateDraw()

    override fun DrawScope.drift() = lit { drawLayer(words!!) }

    override fun ContentDrawScope.draw() {
        if (look.below == null) return lit { this@draw.drawContent() }
        drawn++
        val layer = words ?: requireGraphicsContext().createGraphicsLayer().also { words = it }
        layer.record { this@draw.drawContent() }
        if (held == null) lit { drawLayer(layer) } else drawRect(Color.Transparent, blendMode = BlendMode.Clear)
    }

    private inline fun DrawScope.lit(content: DrawScope.() -> Unit) {
        val canvas = drawContext.canvas
        canvas.saveLayer(Rect(Offset.Zero, size), paint)
        content()
        look.light(this)
        canvas.restore()
    }

    private companion object { val paint = Paint() }
}

/** Leaves the place of [drifter] open where it is drawn under the window, and otherwise draws it. */
internal fun ContentDrawScope.drawDrifter(drifter: Drifter, window: DrawScope.() -> Unit) {
    if (drifter.held != null) {
        val far = drifter.reach.toFloat()
        val round = drifter.round
        if (round != null) drawCircle(Color.Black, round.radius, round.center, blendMode = BlendMode.DstOut)
        else drawRect(Color.Transparent, Offset(-far, -far), Size(size.width + 2 * far, size.height + 2 * far), blendMode = BlendMode.Clear)
    } else window()
    drawContent()
}

/** Whether nothing around this is see-through or drawn as one picture at this moment, where a hole would not reach through the window. */
val LocalSolid = staticCompositionLocalOf<() -> Boolean> { { true } }

/** Around whatever can become see-through as a whole. It is not while it is [solid]. */
@Composable
fun Solid(solid: () -> Boolean, content: @Composable () -> Unit) {
    val now by rememberUpdatedState(solid)
    val outer = LocalSolid.current
    CompositionLocalProvider(LocalSolid provides remember(outer) { { now() && outer() } }, content = content)
}

/** Null where the window draws everything: in tests, before Android 15, and in a window of its own. */
val LocalBelow = staticCompositionLocalOf<Below?> { null }

/**
 * A frame of the whole window costs many times what the wave in it does. So while nothing but waves, reflections and
 * streams moves, the window stands still with holes in it, and they go on on a small surface under it. The display puts
 * the two together.
 *
 * As soon as the window draws for any other reason, a scroll, a page that opens, a menu, it draws all of them itself again
 * in that same frame. So whatever moves with the page is never on another surface than the page. Both ways are the same
 * drawing code and the same renderer.
 */
class Below(private val root: View, private val now: () -> Long = System::nanoTime, private val make: (() -> Unit) -> Beneath) {
    private val drifters = ArrayList<Drifter>()
    private var held = emptyList<Drifter>()
    private val under by lazy(LazyThreadSafetyMode.NONE) { made = true; make(::leave) }
    private var made = false

    /** The frame in which the window makes its holes is its own doing. */
    private var opening = false

    /** From when on it may try again, and how long it waits after the next time that the window goes on drawing. */
    private var from = 0L
    private var patience = Shortest
    private var since = 0L
    private var touched = 0L

    /** How many frames the window has drawn lately all the same. */
    private var busy = 0f
    private var drewAt = 0L

    /** Where all of them were a moment ago. */
    private var stood = emptyList<Pair<Drifter, Held>>()

    /** Told when nothing but this has been moving for a while, and when that is over. Then the screen itself can be slower. */
    var onRest: (Boolean) -> Unit = {}
    private var surface: Beat.SurfaceFrames? = null
    private var rests = false
        set(value) {
            if (field == value) return
            field = value
            if (Beat.of.moved === mover) Beat.of.surface = if (value) surface else null
            onRest(value)
        }

    internal val shown get() = held.isNotEmpty()

    internal fun add(drifter: Drifter) { drifters += drifter; unsettled() }

    internal fun remove(drifter: Drifter) {
        drifters -= drifter
        if (drifter.held != null) leave()
        unsettled()
    }

    /** What has just come may still be fading in. */
    private fun unsettled() { from = maxOf(from, now() + Comes) }

    fun touch() {
        rests = false
        touched = now()
        patience = Shortest
        from = now() + AfterTouch
    }

    /** Something moves in the window itself, so it draws all of them until that is over. Called with every frame of it, which spares trying in vain. */
    fun stay() {
        leave()
        from = maxOf(from, now() + Shortest)
    }

    /** For so many [nanos] it does not even try. */
    fun later(nanos: Long) { from = maxOf(from, now() + nanos) }

    /** All that moves has moved, in the frame of the time [at]. */
    internal fun moved(at: Long) {
        if (shown) {
            if (held.any { !it.runs() }) return leave()
            under.show(held, at)
            if (now() - maxOf(since, touched) > Rests) rests = true
        } else if (now() >= from) enter()
    }

    private fun enter() {
        // A focus that is seen lights what it is on.
        if (!root.isInTouchMode || root.display?.displayId != Display.DEFAULT_DISPLAY) return
        val running = drifters.filter { it.node.isAttached && it.runs() }
        if (running.isEmpty()) return
        if (!under.ready) return
        val found = running.mapNotNull { drifter -> find(drifter)?.let { drifter to it } }
        // One that cannot come along would keep the window drawing.
        if (found.isEmpty() || running.any { !it.whole() } || found.size < running.count { it.seen() } || crowded(found)) { from = now() + patience; return }
        // What is on its way, like a list that is thrown, is somewhere else a moment later.
        if (found.size != stood.size || found.indices.any { found[it].first !== stood[it].first || !found[it].second.same(stood[it].second) }) {
            stood = found
            from = now() + Stands
            return
        }
        stood = emptyList()
        for ((drifter, place) in found) drifter.held = place
        val next = found.map { it.first }.sortedBy { it.rank }
        if (!under.open(next)) {
            next.forEach { it.held = null }
            from = now() + patience
            patience = (patience * 2).coerceAtMost(Longest)
            return
        }
        held = next
        opening = true
        busy = 0f
        since = now()
        next.forEach { it.redraw() }
    }

    /** Two of a kind on one another, whose grounds would hide the one below. */
    private fun crowded(all: List<Pair<Drifter, Held>>): Boolean {
        for (i in all.indices) for (k in 0 until i) {
            val (a, at) = all[i]
            val (b, to) = all[k]
            val far = a.reach + b.reach
            if (a.rank == b.rank && at.x < to.x + to.size.width + far && to.x < at.x + at.size.width + far && at.y < to.y + to.size.height + far && to.y < at.y + at.size.height + far) return true
        }
        return false
    }

    /** The window takes all of it back, in the frame that it draws next. */
    private fun leave() {
        rests = false
        if (!shown) return
        // Whatever goes on drawing would have it come and go. One that has been there for a while was right to come.
        patience = if (now() - since > Longest) Shortest else (patience * 2).coerceAtMost(Longest)
        from = maxOf(from, now() + patience)
        val old = held
        held = emptyList()
        for (one in old) {
            one.held = null
            // One that has just gone from the page is not drawn again.
            if (one in drifters) one.redraw()
        }
        under.close()
    }

    /** Called when the window is about to draw. Whatever is changed here is part of that frame. */
    private fun draws() {
        if (!shown) return
        if (opening) { opening = false; return }
        // Something else that changes in its place, like a word, leaves the holes where they are, unless it goes on and on:
        // then the window is drawn anyway, and all of it costs least in there. A hand is about to move the page.
        val at = now()
        busy = busy * exp((drewAt - at) / BusyNanos) + 1f
        drewAt = at
        if (busy < TooBusy && at >= from && held.all { it.node.isAttached && it.whole() && it.held!!.same(find(it)) }) return
        leave()
    }

    private fun Held.same(other: Held?) = other != null && x == other.x && y == other.y && size == other.size

    private fun Drifter.seen() = requireLayoutCoordinates().let { it.isAttached && !it.boundsInWindow().isEmpty }

    private fun find(drifter: Drifter): Held? {
        if (drifter.requireView().rootView !== root.rootView || !drifter.seen()) return null
        val here = drifter.requireLayoutCoordinates()
        val size = here.size
        val at = here.localToWindow(Offset.Zero)
        val end = here.localToWindow(Offset(size.width.toFloat(), size.height.toFloat()))
        val x = at.x.roundToInt()
        val y = at.y.roundToInt()
        // Between two pixels, or in something that grows, it would not be the same.
        fun off(a: Float, b: Float) = abs(a - b) > 0.01f
        if (off(at.x, x.toFloat()) || off(at.y, y.toFloat()) || off(end.x - at.x, size.width.toFloat()) || off(end.y - at.y, size.height.toFloat())) return null
        return Held(x, y, Size(size.width.toFloat(), size.height.toFloat()))
    }

    private val mover = ::moved
    private val drawing = ViewTreeObserver.OnPreDrawListener { draws(); true }

    fun follow() {
        root.viewTreeObserver.addOnPreDrawListener(drawing)
        Beat.of.surface = null
        Beat.of.moved = mover
    }

    /** For good, when its window goes. */
    fun end() {
        // Another window may have come by now.
        if (Beat.of.moved === mover) {
            Beat.of.moved = null
            Beat.of.surface = null
        }
        root.viewTreeObserver.removeOnPreDrawListener(drawing)
        // A node can detach after the activity released its SurfaceControl. It must
        // no longer try to hide the layer on that last detach.
        held.forEach { it.held = null }
        held = emptyList()
        stood = emptyList()
        if (made) under.end()
    }

    companion object {
        /** Before the window of the [activity] has any content. Null on a phone that cannot do it. */
        fun of(activity: Activity): Below? {
            if (Build.VERSION.SDK_INT < 35) return null
            // Changed later the window would be made anew.
            activity.window.setFormat(PixelFormat.TRANSLUCENT)
            val frames = Choreographer.getInstance()
            return Below(activity.window.decorView) { lost -> Under.of(activity, lost) }.also { below ->
                below.surface = Beat.SurfaceFrames(Dispatchers.Main.immediate) { wait ->
                    suspendCancellableCoroutine { continuation ->
                        val next = Choreographer.FrameCallback { continuation.resume(it) }
                        frames.postFrameCallbackDelayed(next, wait)
                        continuation.invokeOnCancellation { frames.removeFrameCallback(next) }
                    }
                }
                below.follow()
            }
        }

        private const val AfterTouch = 700_000_000L
        private const val Shortest = 300_000_000L
        private const val BusyNanos = 300_000_000f
        private const val TooBusy = 3.5f
        private const val Rests = 2_000_000_000L
        private const val Stands = 100_000_000L
        private const val Comes = 800_000_000L
        private const val Longest = 2_000_000_000L
    }
}

/** What shows them under the window. */
interface Beneath {
    val ready: Boolean

    /** Has [all] appear in the same moment as the next frame of the window. False if it cannot. */
    fun open(all: List<Drifter>): Boolean

    /** One frame further, for the display's frame that a window drawn at [at] would be in. */
    fun show(all: List<Drifter>, at: Long)

    /** Goes in the same moment as the next frame of the window. */
    fun close()
    fun end()
}

/** Draws what the window has left open, on a canvas that begins at [left] and [top] of the window. */
internal fun CanvasDrawScope.drawBeneath(canvas: android.graphics.Canvas, all: List<Drifter>, left: Int, top: Int) {
    canvas.drawColor(all.first().page.toArgb())
    for (one in all) {
        val at = one.held!!
        val far = one.reach
        val node = at.drawing ?: RenderNode("drifter").also { at.drawing = it }
        node.setPosition(at.x - far - left, at.y - far - top, at.x + ceil(at.size.width).toInt() + far - left, at.y + ceil(at.size.height).toInt() + far - top)
        if (!canvas.isHardwareAccelerated) {
            canvas.withSave { translate((at.x - far - left).toFloat(), (at.y - far - top).toFloat()); clipRect(0, 0, node.width, node.height); drawOne(this, one, all) }
            continue
        }
        // What has not changed is only shown again.
        val mark = one.mark()
        if (mark != at.mark || !node.hasDisplayList()) {
            at.mark = mark
            drawOne(node.beginRecording(), one, all)
            node.endRecording()
        }
        canvas.drawRenderNode(node)
    }
}

/** On a canvas as large as [one] with all that it reaches. */
private fun CanvasDrawScope.drawOne(canvas: android.graphics.Canvas, one: Drifter, all: List<Drifter>) {
    val at = one.held!!
    // What reflects the wave is ground enough for what stands on it.
    if (one.ground.isSpecified && (one.rank != Streams || all.none { it.rank == Mirrors && it.held!!.holds(at) })) {
        val round = one.round
        if (round != null) canvas.drawCircle(round.center.x + one.reach, round.center.y + one.reach, round.radius + 1, android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = one.ground.toArgb() })
        else canvas.drawColor(one.ground.toArgb())
    }
    canvas.translate(one.reach.toFloat(), one.reach.toFloat())
    draw(one.requireDensity(), one.requireLayoutDirection(), Canvas(canvas), at.size) { with(one) { drift() } }
}

/** The surface itself, and the few buffers it goes through. */
@RequiresApi(35)
private class Under private constructor(private val activity: Activity, private val lost: () -> Unit) : SurfaceHolder.Callback, Beneath {
    private val view = SurfaceView(activity)
    private val layer = SurfaceControl.Builder().setName("Wave").setFormat(PixelFormat.RGBA_8888).setOpaque(true).setHidden(true).build()
    private var slots = emptyList<Slot>()
    private var left = 0
    private var top = 0
    private var lag = 0L
    private val scope = CanvasDrawScope()

    /** It has drawn once. */
    @Volatile private var tried = false

    /** Only touched by the renderer's thread. */
    private val frames = SurfaceControl.Transaction()

    override var ready = false
        private set

    override fun surfaceCreated(holder: SurfaceHolder) {
        SurfaceControl.Transaction().use { it.reparent(layer, view.surfaceControl).setLayer(layer, 1).apply() }
        ready = true
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        ready = false
        lost()
        drop()
    }

    private class Slot(val buffer: HardwareBuffer) {
        val renderer = HardwareBufferRenderer(buffer)
        val node = RenderNode("wave").apply { setPosition(0, 0, buffer.width, buffer.height) }.also(renderer::setContentRoot)
        @Volatile var busy = false
        private var gone: SyncFence? = null

        /** The display is done with it. */
        fun take(): Boolean {
            if (busy) return false
            gone?.let {
                if (it.isValid && it.signalTime == SyncFence.SIGNAL_TIME_PENDING) return false
                it.close()
                gone = null
            }
            busy = true
            return true
        }

        /** The compositor may return the fence after this surface was destroyed. */
        @Synchronized fun released(fence: SyncFence) {
            if (buffer.isClosed) fence.close() else gone = fence
            busy = false
        }

        /** The renderer may still be at it when the window goes. It is not waited for inside, since it may be waiting there itself. */
        fun drop() {
            synchronized(this) {
                buffer.close()
                gone?.close()
                gone = null
            }
            renderer.close()
            node.discardDisplayList()
        }

        /** Does [show] once this is drawn, unless it is gone by then. True if it was. */
        fun draw(show: (SyncFence) -> Unit, after: (Boolean) -> Unit = {}) = renderer.obtainRenderRequest().draw(Runnable::run) { result ->
            // setBuffer takes a native reference. The render result still owns the Java fence.
            val there = result.fence.use { fence ->
                synchronized(this) {
                    val ready = result.status == HardwareBufferRenderer.RenderResult.SUCCESS && !buffer.isClosed
                    if (ready) show(fence) else busy = false
                    ready
                }
            }
            after(there)
        }
    }

    private fun slot(wide: Int, high: Int) = Slot(HardwareBuffer.create(wide, high, HardwareBuffer.RGBA_8888, 1,
        HardwareBuffer.USAGE_GPU_COLOR_OUTPUT or HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE or HardwareBuffer.USAGE_COMPOSER_OVERLAY))

    private fun fit(wide: Int, high: Int) {
        val now = slots.firstOrNull()?.buffer
        if (now != null && now.width in wide..wide * 2 && now.height in high..high * 2) return
        drop()
        slots = List(3) { slot(wide, high) }
    }

    private fun drop() { slots.forEach(Slot::drop); slots = emptyList() }

    override fun open(all: List<Drifter>): Boolean {
        val window = activity.window.decorView
        val root = window.rootSurfaceControl ?: return false
        left = all.minOf { it.held!!.x - it.reach }.coerceIn(0, window.width)
        top = all.minOf { it.held!!.y - it.reach }.coerceIn(0, window.height)
        val right = all.maxOf { it.held!!.run { x + ceil(size.width).toInt() } + it.reach }.coerceIn(0, window.width)
        val end = all.maxOf { it.held!!.run { y + ceil(size.height).toInt() } + it.reach }.coerceIn(0, window.height)
        if (right <= left || end <= top) return false
        // A little more than it needs, so that a card that grows by a row finds room.
        fun room(size: Int, limit: Int) = ((size + Spare - 1) / Spare * Spare).coerceAtMost(limit)
        fit(room(right - left, window.width), room(end - top, window.height))
        Choreographer.getInstance().postVsyncCallback { lag = it.preferredFrameTimeline.expectedPresentationTimeNanos - it.frameTimeNanos }
        val slot = record(all) ?: return false
        if (!tried) {
            // The renderer makes everything for it the first time, and nobody is to wait for that. The next try finds it made.
            slot.draw({ slot.busy = false }) { tried = it }
            return false
        }
        // If this frame is late, keep drawing in the window. A late callback must not strand a busy buffer.
        val done = CountDownLatch(1)
        var waiting = true
        var prepared: SurfaceControl.Transaction? = null
        slot.draw({ fence ->
            if (waiting) prepared = SurfaceControl.Transaction().apply { give(slot, fence) }
            else slot.busy = false
        }) { done.countDown() }
        if (!done.await(4, TimeUnit.MILLISECONDS)) synchronized(slot) { waiting = false }
        val turn = prepared ?: return false
        val on = IntArray(2).also(view::getLocationInWindow)
        turn.setPosition(layer, (left - on[0]).toFloat(), (top - on[1]).toFloat()).setVisibility(layer, true)
        if (root.applyTransactionOnDraw(turn)) return true
        turn.close()
        slot.busy = false
        return false
    }

    override fun show(all: List<Drifter>, at: Long) {
        val slot = record(all) ?: return
        val due = if (lag > 0) at + lag - EarlyNanos else 0L
        slot.draw({
            frames.give(slot, it)
            if (due > 0) frames.setDesiredPresentTimeNanos(due)
            frames.apply()
        })
    }

    override fun close() {
        val turn = SurfaceControl.Transaction().setVisibility(layer, false)
        if (activity.window.decorView.rootSurfaceControl?.applyTransactionOnDraw(turn) != true) turn.use { it.apply() }
    }

    private fun SurfaceControl.Transaction.give(slot: Slot, drawn: SyncFence) {
        setBuffer(layer, slot.buffer, drawn, slot::released)
        setDataSpace(layer, DataSpace.DATASPACE_SRGB)
    }

    private fun record(all: List<Drifter>): Slot? {
        // The compositor may still hold three frames at 120 Hz. Pay for a fourth
        // only if all three are in flight, never wait on a fence in the UI thread.
        val slot = slots.firstOrNull { it.take() } ?: run {
            if (slots.size >= MaxBuffers) return null
            val size = slots.firstOrNull()?.buffer ?: return null
            slot(size.width, size.height).also { slots = slots + it; it.take() }
        }
        val canvas = slot.node.beginRecording()
        try {
            scope.drawBeneath(canvas, all, left, top)
        } finally {
            slot.node.endRecording()
        }
        return slot
    }

    override fun end() {
        ready = false
        view.holder.removeCallback(this)
        drop()
        frames.close()
        SurfaceControl.Transaction().use { it.reparent(layer, null).apply() }
        layer.release()
    }

    companion object {
        private const val MaxBuffers = 4
        private const val Spare = 64
        private const val EarlyNanos = 4_000_000L

        fun of(activity: Activity, lost: () -> Unit) = Under(activity, lost).also { under ->
            under.view.holder.setFormat(PixelFormat.TRANSLUCENT)
            under.view.holder.addCallback(under)
            under.view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            // The first of all, so that the page lies on it. Where the page has no hole nothing of it is seen.
            activity.findViewById<ViewGroup>(android.R.id.content).addView(under.view, 0, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }
}
