package dev.mako.vita.code.ui.opening

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import dev.mako.vita.code.ui.HeadRoom
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.smooth
import dev.mako.vita.code.ui.strand.toward
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.round
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The wave of a page, where the mark can land. A [whole] one lies there as bright as it is, with a headline below it. It
 * may be that it does not go all [across] the window, because another page lies beside it.
 */
class Lands(val whole: Boolean = true, val across: () -> Boolean = { true })

/**
 * How the app opens: the mark that Android's splash screen shows unfolds where it stands, until it is a calm wave from
 * edge to edge, and that goes up into the wave of the page. It is one movement, and time alone decides what is seen.
 *
 * It lies over a page that is there and in use, and hears no touch. What the page has to say comes out from below the
 * wave as that leaves, and never lies under it. A page without a wave lets it run out at the upper edge.
 */
@Stable
class Opening {
    /** It is on its way. */
    var runs by mutableStateOf(false)
        private set

    /** Seconds since it has begun. For the first [Stands] of them the mark only stands there. */
    var at by mutableFloatStateOf(0f)
        private set

    /** From 1 to 0 once somebody has gone on to something else. */
    private var seen by mutableFloatStateOf(1f)

    /** The page that is in use beneath it has been left for another. */
    var hurries = false

    internal val life = CalmLife()

    /** The page has all it is about, so that nothing of it has to come while the mark is on its way. */
    var stands = false

    /** Somebody does something, so the rest of the way takes no longer than a page does. It is the same way. */
    private var hasty = false
    private var pace = 1f
    fun touched() { if (runs) hasty = true }

    /** What it had to do is done, or something else has taken its place. */
    var past by mutableStateOf(false)
        private set
    fun pass() { past = true }

    /** Has the mark straighten to a line instead of opening into a wave, see [into]. */
    private var eye: (() -> Rect?)? = null
    private var ink = Color.Unspecified
    private var line: Rect? = null
    private val gathers get() = line != null

    /** All of it is in that line now, which stands there until whoever asked for it goes on. */
    var gathered by mutableStateOf(false)
        private set

    /**
     * For a page that begins with an upright line: the mark becomes it, [where] that is and in its color [ink]. Comes back
     * once it is there, or with false when there is no mark on its way, or somebody [hurries] before it has set out.
     */
    suspend fun into(where: () -> Rect?, ink: Color, hurries: () -> Boolean): Boolean {
        if (past) return false
        this.ink = ink
        eye = where
        try {
            withTimeoutOrNull(Sets) { snapshotFlow { runs || past || hurries() }.first { it } }
            if (!runs) return false
            // A link can hurry it as well as a hand.
            snapshotFlow { if (hurries()) touched(); gathered || !runs }.first { it }
            return gathered
        } finally {
            eye = null
        }
    }

    /** A test sets the time itself. */
    var clocked = true
    @Volatile private var unfold: Unfold? = null
    private val way get() = (at - Stands).coerceAtLeast(0f)
    private var from = Offset.Zero
    private var ground = Color.Unspecified
    private var lifts: (Float) -> Unit = {}
    private var window = IntSize.Zero

    /** The wave it is becoming: its own, until a page has one in front. */
    internal val own = WaveBody()
    internal var body = own
        private set

    /** Where that wave lies in the end, which goes over from the one to the other when it changes on the way. */
    private var place = Rect.Zero
    private var before = Rect.Zero
    private var changed = 0f
    private var landing: Landing? = null
    private val landings = ArrayList<Landing>()
    private val stage = StrandStage()

    /** How far down the headline goes that lies right below the wave, in pixels. */
    internal var words = 0f

    private inner class Landing(val body: WaveBody, val lands: Lands) {
        var place = Rect.Zero
        var there: () -> Float = { 1f }
        private var was = false

        /** A wave that has only been scrolled away rests, and is still the one of the page in front. */
        val front get() = (body.mover?.moves == true || was && there() <= 0f).also { was = it }
        val across get() = lands.across() && place.width >= window.width - 1f
    }

    /** Works out what takes a while, on any other thread. Until then the mark stands, and nobody waits for it. */
    fun prepare() {
        unfold = Unfold(Turning())
        Ribbon.warm()
    }

    /**
     * Sets out from the mark in the middle of an icon at [from] of the window, on the [ground] it stands on there. [lifts]
     * hears how much of the splash screen is still to be seen. False where the page does not suit it.
     */
    fun begin(from: Offset, ground: Color, lifts: (Float) -> Unit): Boolean {
        if (runs || window == IntSize.Zero) return false
        // Told of another look only since this start, Android has shown the mark for the other light.
        if (ground.luminance() < 0.5f != stage.dark) return false
        // A wave that fills only a part of the window is no place for one that goes from edge to edge.
        if (landings.any { it.front && !it.across }) return false
        this.from = from
        this.ground = ground
        this.lifts = lifts
        val eye = eye
        if (eye != null) line = eye() ?: return false
        look()
        before = place
        runs = true
        life.calm = stands && !gathers
        return true
    }

    fun put(seconds: Float) { if (runs) step(seconds - at) }

    internal fun step(seconds: Float) {
        if (!runs || unfold == null) return
        if (hasty) pace = pace.toward(Hasty, 9f, seconds)
        if (gathers) {
            at += seconds * pace
            lifts((1f - at / Stands).coerceIn(0f, 1f))
            if (way >= Gathers) gathered = true
            // Nobody has gone on with it.
            if (way >= Gathers + Lost) end()
            return
        }
        look()
        // Behind the page in front nobody else moves it.
        if (body.mover?.moves != true) { body.cloth.go(seconds, 0f, null, null); body.goesOn() }
        if (hurries) seen = (seen - seconds / Hurried).coerceAtLeast(0f)
        at += seconds * pace
        lifts((1f - at / Stands).coerceIn(0f, 1f))
        if (at >= Takes || seen == 0f) end()
    }

    /** All of it is over, wherever it was. What the page has missed comes a little later by itself, or [now]. */
    fun end(now: Boolean = false) {
        if (runs) { lifts(0f); lifts = {} }
        runs = false
        past = true
        landings.clear()
        if (now) catchUp()
    }

    /** The page hears again of whatever happens. */
    internal fun catchUp() { life.calm = false }
    internal val behind get() = past && life.calm

    /** Whether the page has a wave in front now, and where. */
    private fun look() {
        val next = landings.lastOrNull { it.front && !it.place.isEmpty && it.across }
        if (next != null && way < Joins) {
            if (next.body !== body) {
                // It goes on as the very same wave, at the same moment of its way.
                if (at > 0f) next.body.cloth.pose.take(body.cloth.pose)
                before = place
                changed = way
                body = next.body
            }
            landing = next
        } else if (next == null && landing != null) {
            landing = null
            // Too late to run out by itself.
            if (way > Leaves) hurries = true
        }
        val rest = landing?.place ?: if (body === own) resting else place
        val share = if (way <= 0f) 1f else smooth((way - changed) / (Rested - changed).coerceAtLeast(0.01f))
        place = if (changed == 0f) rest else Rect(mix(before.left, rest.left, share), mix(before.top, rest.top, share), mix(before.right, rest.right, share), mix(before.bottom, rest.bottom, share))
    }

    /** So high is a wave of its own, which would lie where that of Home does. */
    internal var tall = 0f
    private val resting get() = Rect(0f, 0f, window.width.toFloat(), tall)

    internal fun fits(size: IntSize) {
        // The phone is turned or folded, and all of it lies somewhere else.
        if (runs && window != IntSize.Zero && size != window) end(now = true)
        window = size
    }

    internal fun dress(paint: (StrandStage) -> Unit) = paint(stage)

    internal fun lies(body: WaveBody, lands: Lands, place: Rect, there: () -> Float) {
        val own = landings.firstOrNull { it.body === body } ?: Landing(body, lands).also { landings += it }
        own.place = place
        own.there = there
    }

    internal fun leaves(body: WaveBody) { landings.removeAll { it.body === body } }

    /** How much of its wave a page draws itself. The two are the same threads in the same place when it takes over. */
    fun share(body: WaveBody): Float = when {
        !runs -> 1f
        landing?.body !== body -> 0f
        // Nobody can see it behind the mark that stands. The renderer needs a while for whatever it draws for the first
        // time, and would take it where the page goes on with the wave.
        way <= 0f -> 0.5f
        else -> joins()
    }

    private fun joins() = smooth((way - Joins) / (Takes - Stands - Joins))

    internal fun DrawScope.draw(colors: Color, fade: Brush) {
        if (gathers) return gather()
        body.frames
        val unfold = unfold ?: return
        val at = way
        val open = glides(at / Opens, 5.5f)
        val up = glides((at - Rises) / (Rested - Rises), 6.5f)
        val mark = mark(density)
        val top = mark.top
        // It opens around the middle of the mark, and from there it only goes up.
        val home = place.top + place.height * Middle
        val lies = (top + 13f * mark.unit - home) * (1f - up)
        val ends = landing
        hide(at, colors, fade, lies + home + place.height * 0.34f, up, ends)
        // Where the page has been scrolled its wave is faint. This one only gets like that as it comes there.
        val there = ends?.there?.invoke() ?: 1f
        val scrolled = (1f - there) * smooth((at - Rises) / (Rested - Rises))
        val light = seen * if (ends != null) 1f - scrolled else 1f - smooth((at - Leaves) / (Gone - Leaves))
        val join = joins()
        // On paper two halves of an ink do not add up to the whole of it.
        val own = if (ends == null) 1f else if (stage.dark) 1f - join else (1f - join) / (1f - join * 0.5f)
        stage.width = place.width
        stage.height = place.height
        stage.dp = density
        stage.mirrored = layoutDirection == LayoutDirection.Rtl
        if (light * own > 0f) translate(place.left, place.top) {
            drawIntoCanvas { unfold.draw(it.nativeCanvas, body.cloth.pose, stage, Stands(mark.unit, mark.left - place.left, top - place.top), open, lies, smooth((at - 0.3f) / 0.34f), light * own) }
        }
    }

    /** Where Android has put the mark. */
    private fun mark(density: Float): Stands {
        val icon = Icon * density
        val unit = icon / MarkShape.Icon
        return Stands(unit * MarkShape.Scale, from.x - icon / 2 + unit * MarkShape.Left, from.y - icon / 2 + unit * MarkShape.Top)
    }

    private fun DrawScope.gather() {
        val on = eye?.invoke() ?: line ?: return
        line = on
        drawIntoCanvas { unfold?.gather(it.nativeCanvas, mark(density), on, ink, glides(way / Gathers, 4.5f), density, stage.dark) }
    }

    /**
     * The page comes out from under the wave as that goes up: what lies far below it at once, the rest as the wave passes,
     * and what lies where the wave has been once it is out of the way. A headline right below the wave comes as a whole.
     */
    private fun DrawScope.hide(at: Float, page: Color, fade: Brush, edge: Float, up: Float, ends: Landing?) {
        val ground = lerp(ground, page, smooth(at / Rises))
        val headline = ends != null && ends.lands.whole && words > 0f
        val hidden = (1f - smooth((at - Rises - 0.02f) / 0.2f)) * seen
        if (hidden > 0f) drawRect(ground, alpha = hidden)
        val soft = round(120.dp.toPx())
        val low = round(edge)
        // A small wave lies close to the words, and stays bright until it is there.
        val clears = if (ends == null) Gone else 0.46f
        if (!headline) return veil(ground, fade, if (ends == null) low else low + round(56.dp.toPx()), soft, (1f - smooth((at - clears) / (Settled - clears))) * seen)
        val head = round(words)
        veil(ground, fade, head, 0f, (1f - smooth((at - Heads) / (Settled - Heads))) * seen)
        val above = (1f - smooth((head - low) / soft)) * (1f - smooth((up - 0.62f) / 0.22f)) * seen
        if (above > 0f) translate(0f, head) { veil(ground, fade, (low - head).coerceAtLeast(0f), soft, above) }
    }

    /** All above [edge] is hidden, and what is less than [soft] below it in part. */
    private fun DrawScope.veil(ground: Color, fade: Brush, edge: Float, soft: Float, much: Float) {
        if (much <= 0f) return
        if (edge > 0f) drawRect(ground, size = Size(size.width, edge), alpha = much)
        if (soft > 0f) withTransform({ translate(0f, edge); scale(1f, soft, Offset.Zero) }) { drawRect(fade, alpha = much, size = Size(size.width, 1f)) }
    }

    companion object {
        /** The splash screen itself is the first picture. It dissolves into the same mark while that still stands. */
        const val Stands = 0.034f
        const val Takes = 0.78f + Stands

        /** Seconds from then on: until it is a wave, when that goes up and when it is there, and when all of the page is to be seen. */
        private const val Opens = 0.46f
        private const val Rises = 0.17f
        private const val Rested = 0.6f
        private const val Settled = 0.62f

        /** From here on the headline comes. The wave is above its place by then. */
        private const val Heads = 0.46f

        /** Only then does the page take the wave over, or it would come from under what still hides the headline. */
        private const val Joins = 0.66f

        /** Where no page takes it over it runs out from then to then. */
        private const val Leaves = 0.36f
        private const val Gone = 0.56f
        private const val Hurried = 0.12f

        /** So many times as quick it is once somebody has touched the page. */
        private const val Hasty = 3f

        /** So long it takes to become a line, and so long that would stand there alone. */
        internal const val Gathers = 0.72f
        private const val Lost = 1.5f

        /** Milliseconds until the mark has set out, if it ever does. */
        private const val Sets = 1_500L

        /** So many dp wide Android draws the icon of a splash screen. */
        private const val Icon = 288f

        /** Where the stream lies in the room it has, more or less. */
        private const val Middle = 0.485f

        /** A phone that is busy starting shows it a little longer and leaves nothing out. */
        internal const val Longest = 1f / 30f
    }
}

/** So many pictures lie between the last one of the mark and the first news on the page. */
private const val Breath = 8
private const val Undisturbed = 900_000_000L

/** Null where nothing opens, which is everywhere but in the window of the app. */
val LocalOpening = staticCompositionLocalOf<Opening?> { null }

/** Lies over the page and shows the [opening]. No touch ends here, and no screen reader finds it. */
@Composable
fun OpeningGround(opening: Opening) {
    val colors = Vita.colors
    val look = Vita.wave
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    remember(look, colors) {
        opening.dress { it.paint(colors) }
        val fresh = opening.own.cloth.look == null
        opening.own.cloth.wear(look, colors)
        if (fresh) opening.own.cloth.land(null)
    }
    val fade = remember(colors.ground) { Brush.verticalGradient(listOf(colors.ground, colors.ground.copy(alpha = 0f)), 0f, 1f) }
    // Who comes back finds the page.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { opening.end(now = true) }
    val below = LocalBelow.current
    // One thing after the other, for each of them can take longer than a picture has: the wave has landed, then the page
    // catches up with what it has missed, and only then the wave goes under the window.
    if (opening.past) LaunchedEffect(opening) {
        below?.later(Undisturbed)
        if (!opening.behind) return@LaunchedEffect
        repeat(Breath) { withFrameNanos { } }
        opening.catchUp()
    }
    if (opening.runs) LaunchedEffect(opening) {
        // The first picture is drawn beneath the splash screen before that begins to go.
        repeat(2) { withFrameNanos { } }
        var last = withFrameNanos { it }
        while (opening.runs) withFrameNanos { now ->
            if (opening.clocked) opening.step(((now - last) / 1e9f).coerceIn(0f, Opening.Longest))
            last = now
        }
    }
    val tall = with(LocalDensity.current) { ((clock + HeadRoom) * 1.56f).toPx() }
    SideEffect { opening.tall = tall }
    Spacer(
        Modifier.fillMaxSize().clearAndSetSemantics { }.onSizeChanged { opening.fits(it) }.drawBehind {
            if (opening.runs) with(opening) { draw(colors.ground, fade) }
        },
    )
}

/** The words right below the wave, which come last. */
@Composable
fun Modifier.opensLast(): Modifier {
    val opening = LocalOpening.current ?: return this
    return onGloballyPositioned { opening.words = it.positionInRoot().y + it.size.height }
}
