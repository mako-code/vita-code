package dev.mako.vita.code.first

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.first.film.Film
import dev.mako.vita.code.first.film.FilmClock
import dev.mako.vita.code.first.film.FilmMoment
import dev.mako.vita.code.first.film.FilmPicture
import dev.mako.vita.code.first.film.FilmPlaces
import dev.mako.vita.code.first.film.MetComputer
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.light.FlyingWave
import dev.mako.vita.code.ui.light.GoingLight
import dev.mako.vita.code.ui.light.LightRing
import dev.mako.vita.code.ui.light.Lit
import dev.mako.vita.code.ui.light.RingMood
import dev.mako.vita.code.ui.light.WaveReach
import dev.mako.vita.code.ui.light.computerIn
import dev.mako.vita.code.ui.light.drawRing
import dev.mako.vita.code.ui.light.ease
import dev.mako.vita.code.ui.light.mix
import dev.mako.vita.code.ui.light.sceneRoom
import dev.mako.vita.code.ui.light.screenCorner
import dev.mako.vita.code.ui.light.soft
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.opening.LocalOpening
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.strand.toward
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import kotlinx.coroutines.delay

/**
 * The one light of the first start, under all of its pages. The film leaves it as the wave of the first page. That wave
 * draws back to the upper edge as the next page comes, pours out of the computer once it is connected, goes back up,
 * and is the wave of Home in the end. The ring grows out of the button into the frame for the code, and closes on the
 * computer. Pages say where things are, and everything is worked out from how far they have come. So a page that is
 * turned round half way turns the light round with it.
 */
@Stable
class FirstLight(val clock: FilmClock, private val still: Boolean) {
    internal val flying = FlyingWave(Film.WaveTime)

    /** The wave itself, for whoever goes on with it. */
    val body: WaveBody get() = flying.body
    internal val ring = LightRing()

    /** What the light runs round on the page in front. */
    val lit = Lit()

    /** Where the first page has its wave and its button. */
    var wave by mutableStateOf(Rect.Zero)
    var button by mutableStateOf(Rect.Zero)

    /** How far a page with its words at the top has come over the first one, from 0 to 1. Read while drawing. */
    var risen: () -> Float by mutableStateOf({ 0f })

    /** Somebody is to be told when an agent waits, which the wave shows. */
    var calls by mutableStateOf(false)

    /** Seconds since the first computer was there, and how much of that has gone again. */
    private var met by mutableFloatStateOf(Never)
    private var gone by mutableFloatStateOf(0f)
    private var hurries = false

    /** How much of the name of the computer can be read. It comes once the wave has gone by, and goes before that comes back. */
    val said: Float get() = if (met < 0f) 0f else soft((met - 0.5f) / 0.3f) * (1f - soft(gone * 4f))
    private var laptop = true
    private val going = GoingLight()
    private var before = 0f
    private var lights = 0f
    private var frame: RoundRect? = null
    private val computer = MetComputer()
    private val moment = FilmMoment()
    private val picture = FilmPicture(flying)

    internal fun go(seconds: Float) {
        val up = up()
        // Something is on its way to the computer, and a light runs along the wave.
        flying.aim(mix(Film.WaveLift, SceneLift, up), calls && up > 0.5f, lit.mood == RingMood.Works && lit.who != null)
        flying.go(seconds * if (met >= 0f && gone == 0f) 1.9f else 1f)
        ring.mood = lit.mood
        ring.go(seconds)
        lights = lights.toward(if (lit.who != null) 1f else 0f, 9f, seconds)
    }

    internal suspend fun lead(): Unit = going.follow({ lit.who })

    internal fun land() {
        flying.aim(mix(Film.WaveLift, SceneLift, up()), calls, lit.mood == RingMood.Works && lit.who != null)
        flying.land()
        ring.mood = lit.mood
        ring.land()
        lights = if (lit.who != null) 1f else 0f
    }

    private fun up() = if (met >= 0f) mix(before, 1f, ease(met / Flies)) else risen()

    /** Somebody has seen enough. */
    fun hurry() { hurries = true }

    /** The first computer is there, a [laptop] or one on a foot. Its wave comes to this phone and goes back up, and as it gets there the next page may come. */
    suspend fun meet(laptop: Boolean, arrives: () -> Unit, leads: () -> Unit) {
        this.laptop = laptop
        before = risen()
        frame = if (lights > 0.5f && !lit.at.isEmpty) framed(lit.at) else null
        gone = 0f
        if (still) {
            met = Ends
            arrives()
            delay((Ends * 1000).toLong())
            rest()
            return leads()
        }
        met = 0f
        frames(Ends) { now ->
            if (met < Arrives && now >= Arrives) arrives()
            met = now
        }
        try {
            frames(Parts, hurried = true) { now ->
                if (gone < Clear && now / Parts >= Clear) leads()
                gone = now / Parts
            }
        } finally {
            rest()
        }
    }

    private fun rest() {
        met = Never
        before = 1f
        risen = { 1f }
    }

    private suspend fun frames(until: Float, hurried: Boolean = false, each: (Float) -> Unit) {
        var last = withFrameNanos { it }
        var now = 0f
        while (now < until && (hurried || !hurries)) withFrameNanos {
            now = (now + ((it - last) / 1e9f).coerceIn(0f, 0.25f)).coerceAtMost(until)
            last = it
            each(now)
        }
    }

    private var density = 1f
    private var across = 0f
    private var mirrored = false

    /** Where the film begins to write. */
    internal fun caret(): Rect? = picture.caret(FilmPlaces(wave, button), density, across, mirrored)
    private fun framed(at: Rect) = RoundRect(at, CornerRadius(lit.round.value * density))

    /** [head] is how tall a wave over words is, [foot] the room Android takes at the lower edge. */
    internal fun DrawScope.light(head: Float, awaited: Float, corner: Float, foot: Float, colors: VitaColors, look: WaveLook, opening: Opening? = null) {
        this@FirstLight.density = density
        across = size.width
        mirrored = layoutDirection == LayoutDirection.Rtl
        clock.lay(moment)
        if (!clock.over) {
            flying.pose.begin(moment.waveTime.toDouble())
            flying.pose.lift = moment.lift
        }
        val up = up()
        val top = Rect(0f, 0f, size.width, head)
        if (up < 1f && wave == Rect.Zero) return
        var at = if (up >= 1f) top else lerp(wave, top, up)
        val since = met
        if (since >= 0f) {
            val stays = 1f - ease(gone)
            val fly = ease(since / Flies) * stays
            val short = minOf(size.width / (411f * density), size.height / (891f * density)).coerceIn(0.55f, 1.6f)
            val wide = 180f * density * short
            val ends = Rect(Offset((size.width - wide) / 2, size.height * 0.48f - wide * 0.327f), Size(wide, wide * 0.654f))
            val from = frame
            computer.screen = if (from == null) ends else lerp(computerIn(from.boundingBox(), density), ends, ease((since - 0.05f) / 0.8f))
            computer.laptop = if (laptop) 1f else if (from == null) 0f else 1f - ease(since / 0.5f)
            val leaves = 1f - soft(gone * 1.7f)
            computer.seen = (if (from == null) soft(since / 0.45f) else 1f) * leaves
            at = lerp(at, Rect(0f, size.height * 0.1f, size.width, size.height * 0.7f), fly)
            moment.settled = 1f - fly
            moment.pulled = 1f
            moment.edge = ease((since - 0.35f) / (Arrives - 0.35f))
            moment.edgeLight = soft((since - 0.3f) / 0.3f) * leaves
        }
        // Without a film the mark of the app opens into this wave.
        if (opening != null && clock.over && since < 0f) moment.wave *= flying.lands(opening, at)
        with(picture) { film(moment, FilmPlaces(at, button, corner, foot), colors, look, computer.takeIf { since >= 0f }) }
        ringed(up, since, awaited, colors)
    }

    private fun RoundRect.boundingBox() = Rect(left, top, right, bottom)

    /** Out of the button into the frame, and at last round the computer, whose light it becomes. */
    private fun DrawScope.ringed(up: Float, since: Float, awaited: Float, colors: VitaColors) {
        if (since >= 0f) {
            val from = frame ?: return
            val s = computer.screen.width / 300f
            val on = RoundRect(computer.screen, CornerRadius(13f * s))
            return drawRing(ring, lerp(from, on, ease(since / 0.6f)), 1f - soft((since - 0.55f) / 0.5f), colors)
        }
        if (lights <= 0f && up >= 1f || up <= 0f) return
        // The page may still be in the making when it sets out. Then it goes to where the frame will be, more or less.
        if (lit.at.isEmpty) going.begins = framed(Rect(24.dp.toPx(), awaited, size.width - 24.dp.toPx(), awaited + size.height * 0.32f))
        // From one thing of a page to another it goes over.
        val on = going.now(lit.who, if (lit.at.isEmpty) going.begins else framed(lit.at)) ?: return
        val grows = up < 1f && button != Rect.Zero
        val whole = if (grows) lerp(RoundRect(button, CornerRadius(18.dp.toPx())), on, ease(up)) else on
        // The button itself becomes the place of what is lit.
        if (grows && up > 0f) drawRoundRect(lerp(colors.accent, colors.raised, soft(up / 0.55f)), Offset(whole.left, whole.top), Size(whole.width, whole.height), whole.topLeftCornerRadius)
        // What has been scrolled out of sight takes its light with it.
        val hidden = lit.view?.let { maxOf(it.top - lit.at.top, lit.at.bottom - it.bottom) / 40.dp.toPx() } ?: 0f
        drawRing(ring, whole, (if (grows) 1f else lights) * soft((up - 0.06f) / 0.4f) * (1f - soft(hidden)), colors)
    }

    companion object {
        /** How much goes on in the wave over the words of a page. */
        const val SceneLift = 0.5f

        /** Seconds: until the wave comes out of the computer, until its light has run round the phone, until the page goes on, and until all of it has gone again. */
        private const val Flies = 0.95f
        const val Arrives = 1.25f
        const val Ends = 2.1f
        private const val Parts = 0.75f

        /** So far on its way back nothing of the wave lies where words come. */
        private const val Clear = 0.72f
        private const val Never = -1f
    }
}

@Composable
fun rememberFirstLight(film: Boolean): FirstLight {
    val still = rememberStill()
    val clock = rememberFilmClock(film)
    return remember { FirstLight(clock, still) }
}

/** Draws the [light], and moves it for as long as it is [seen]. */
@Composable
internal fun LightGround(light: FirstLight, seen: () -> Boolean, corner: Float? = null) {
    val view = LocalView.current
    val colors = Vita.colors
    val look = Vita.wave
    val clock = light.clock
    remember(light, look, colors) {
        light.flying.wear(look, colors)
        light.ring.wear(look)
    }
    val opening = LocalOpening.current
    if (!clock.over) LaunchedEffect(clock) {
        // The mark of the app becomes the line that the film writes with.
        if (opening?.into({ light.caret() }, colors.accent, { clock.rushes }) == true) {
            clock.put(Film.CaretThere)
            withFrameNanos { }
            opening.end()
        }
        // The first frame is where it begins, however long the app took to get there.
        var last = withFrameNanos { it }
        while (!clock.over) withFrameNanos { now ->
            // A quarter of a second is as much as can have been missed. More means that the app was away.
            clock.go(((now - last) / 1e9f).coerceIn(0f, 0.25f)) { if (it == Film.Arrives) Haptics.arrive(view) else Haptics.mark(view, whole = true) }
            last = now
        }
    }
    LaunchedEffect(light) { light.lead() }
    val below = LocalBelow.current
    // It goes all over the screen and behind words, so the window draws it.
    val flow = rememberFlow({ clock.over && seen() }) { below?.stay(); light.go(it); true }
    SideEffect { light.flying.led(flow) }
    if (opening != null) DisposableEffect(opening, light) { onDispose { light.flying.leaves(opening) } }
    val density = LocalDensity.current
    val clockRoom = WindowInsets.statusBars.getTop(density)
    val foot = WindowInsets.navigationBars.getBottom(density).toFloat()
    val head = with(density) { (clockRoom + sceneRoom.toPx()) * WaveReach }
    val awaited = with(density) { clockRoom + sceneRoom.toPx() + Vita.type.headline.lineHeight.toPx() + 24.dp.toPx() }
    val config = LocalContext.current.resources.configuration
    val round = corner ?: remember(view, config.orientation, view.isAttachedToWindow) { view.screenCorner() }
    Spacer(
        Modifier.fillMaxSize().clearAndSetSemantics { }.flows(flow).drawBehind {
            flow.follow()
            light.flying.follow()
            if (flow.still) light.land()
            with(light) { light(head, awaited, round, foot, colors, look, opening) }
        },
    )
}
