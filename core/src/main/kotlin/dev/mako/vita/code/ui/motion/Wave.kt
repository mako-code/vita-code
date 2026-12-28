package dev.mako.vita.code.ui.motion

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mako.vita.code.ui.opening.LocalOpening
import dev.mako.vita.code.ui.opening.Lands
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.ui.HeadLeaves
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.WavePull
import dev.mako.vita.code.ui.WaveTouch
import dev.mako.vita.code.ui.strand.Flow as StrandFlow
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.strand.toward
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import kotlin.math.exp
import kotlinx.coroutines.flow.Flow

/** How high the wave goes for so many agents at work, from 0 to 1: each one lifts it, the first ones most. */
fun waveEnergy(working: Int): Float = if (working <= 0) 0f else 1f - 0.45f * exp(-(working - 1) / 2.6f)

/** Goes after what the wave has to measure, with the weight of cloth. */
internal class Cloth(moment: Float, /** The questions that were asked before it was there. */ private var asked: Int = 0) {
    val pose = WavePose().apply { begin(moment.toDouble()) }
    val stage = StrandStage()
    var look: WaveLook? = null
        private set
    private val dyes = FloatArray(WavePose.Dyes)
    private var dark = true
    var energy = 0f
    var waits = false
    var waitsAt = 0f
    var lean = 0f

    /** Steps of the agents that have not been told yet, and the seconds since the last ones were. */
    private var untold = 0
    private var since = StepsApart

    fun step(many: Int) {
        untold += many
    }

    /** Steps that come close together go as one, and the more are on their way the less each of them does. */
    private fun tell(seconds: Float) {
        since += seconds
        if (untold == 0 || since < StepsApart) return
        if (pose.surge((0.45f + 0.15f * untold).coerceAtMost(1f) * (1f - 0.1f * pose.surging))) since = 0f
        untold = 0
    }

    fun wear(next: WaveLook, colors: VitaColors) {
        if (next == look && colors.dark == dark && look != null) return
        look = next
        dark = colors.dark
        stage.paint(colors)
        WavePose.dye(next.colors, dyes)
    }

    fun land(touch: WaveTouch?, pull: WavePull? = null) {
        pose.lift = lifted(pull)
        // A light that stands, for people who turned animations off.
        pose.run = if (pull?.busy == true) 0.7f else 0f
        pose.runAt = 0.6f
        pose.call = if (waits) 1f else 0f
        pose.callAt = waitsAt
        pose.lean = lean
        dyes.copyInto(pose.dyes)
        look?.let { pose.high = it.height; pose.dust = it.particles; pose.wide = it.ribbon }
        hold(touch)
        pose.touch = if (touch?.held == true) 1f else 0f
    }

    /** Everything of it that a reflection shows. */
    fun standing(): List<Any?> = with(pose) { listOf(look, stage.dark, stage.width, stage.height, lift, call, callAt, lean, run, touch, touchAt, touchCalls) }

    private fun hold(touch: WaveTouch?) {
        if (touch?.held != true) return
        pose.touchAt = touch.at
        pose.touchCalls = if (touch.calls) 1f else 0f
    }

    /** A pull at the list takes the wave along. */
    private fun lifted(pull: WavePull?): Float = energy + (1f - energy) * 0.7f * (pull?.share?.invoke() ?: 0f)

    /** Lets a light run along while news is on its way, and always once along the whole of it. */
    private fun run(seconds: Float, pull: WavePull?) {
        val asks = pull != null && (pull.busy || pull.asked != asked)
        if (pull != null) asked = pull.asked
        if (pose.run == 0f) {
            if (!asks) return
            pose.run = 1f
            pose.runAt = RunFrom
        }
        pose.runAt += seconds / RunWay
        if (pose.runAt < RunTo) return
        if (pull?.busy == true) pose.runAt = RunFrom else pose.run = 0f
    }

    /** One frame on. It moves for as long as somebody sees it: a wave that stands looks broken, also when nobody works. */
    fun go(seconds: Float, leanNow: Float, touch: WaveTouch?, pull: WavePull?) {
        val look = look ?: return
        lean = leanNow
        val called = if (waits) 1f else 0f
        val aim = lifted(pull)
        pose.lift = pose.lift.toward(aim, if (aim > energy) 14f else 1.7f, seconds)
        run(seconds, pull)
        if (pose.call == 0f) pose.callAt = waitsAt
        pose.call = pose.call.toward(called, 2.2f, seconds)
        pose.callAt = pose.callAt.toward(waitsAt, 2.2f, seconds)
        pose.lean = pose.lean.toward(lean, 5f, seconds)
        pose.high = pose.high.toward(look.height, 6f, seconds)
        pose.dust = pose.dust.toward(look.particles, 6f, seconds)
        pose.wide = pose.wide.toward(look.ribbon, 6f, seconds)
        val held = touch?.held == true
        if (held && touch != null) {
            // It comes up where the finger is, and from then on it goes along with it.
            if (pose.touch == 0f) hold(touch)
            pose.touchAt = pose.touchAt.toward(touch.at, 20f, seconds)
            pose.touchCalls = pose.touchCalls.toward(if (touch.calls) 1f else 0f, 12f, seconds)
        }
        pose.touch = pose.touch.toward(if (held) 1f else 0f, if (held) 13f else 6f, seconds)
        for (i in dyes.indices) pose.dyes[i] = pose.dyes[i].toward(dyes[i], 4f, seconds)
        tell(seconds)
        pose.flow(seconds * look.speed * (1f + 0.4f * pose.lift))
    }
}

/** One wave that is seen on two pages beside each other, each showing its part. Only the page in front moves it and says what it measures. */
@Stable
class WaveBody(moment: Float = Moment, asked: Int = 0) {
    internal val cloth = Cloth(moment, asked)
    internal val ribbon = Ribbon()

    /** Goes up with every frame, for whatever shows it without moving it. */
    internal var frames by mutableIntStateOf(0)

    /** Goes up with every second one. In a blurred reflection nobody can tell, and it costs more than the wave. */
    internal var reflected by mutableIntStateOf(0)

    /** How it stands while animations are off, when no frame tells of a change. */
    internal var stands by mutableStateOf<List<Any?>?>(null)
        private set

    internal fun stood() { if (mover?.still == true) stands = cloth.standing() }

    internal fun goesOn() { if (++frames % 2 == 0) reflected++ }

    /** What moves it, and where a tall one is on the screen. */
    internal var mover: StrandFlow? = null
    internal var top = 0f
    internal var left = 0f
    internal var width = 0f

    /** The agents have done so [many] steps. Those that nobody sees are never told. */
    fun step(many: Int) {
        if (mover?.moves == true) cloth.step(many)
    }
}

/** Sends these [steps] through the wave while somebody sees it. */
@Composable
fun WaveBody.Follow(steps: Flow<Int>) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(this, steps, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { steps.collect { step(it) } } }
}

/** So many seconds lie at least between two steps. */
private const val StepsApart = 0.5f

/** Where the light that runs along begins and ends, beyond both ends of the wave, and how many seconds it takes for its width. */
private const val RunFrom = -0.16f
private const val RunTo = 1.55f
private const val RunWay = 1.2f

/** Seconds into its way, where a wave stands well. */
private const val Moment = 5f

/**
 * The app's wave, which is always a measure: [energy] is how much is going on, from 0, where it swings along calmly,
 * to 1, where it is high, quick and full of particles. While something [waits] for the user it swells in its waiting
 * color at [waitsAt], from 0 at the start to 1. Its colors and its shape are its own, whatever the app looks like, and
 * it glides from one [look] to the next. An idle header settles in Automatic mode. It wakes for input or work.
 * It begins at any [moment] of its way. A tall one lies behind a headline: it rests once
 * that has left the screen, and rises under a finger. A [body] is shared with another page, and moved where this one [leads].
 * With the one color it lies [on] and no round corner cut out of it, it can go on while the page stands still (see [Below]), as long as it is [whole]: nothing
 * that it is in is see-through. Where it [lands] the mark of the app becomes it as the app opens.
 */
@Composable
fun Wave(
    look: WaveLook, energy: Float, modifier: Modifier = Modifier, running: Boolean = true,
    waits: Boolean = false, waitsAt: Float = 0.68f, moment: Float = Moment, lean: () -> Float = { 0f }, body: WaveBody? = null, leads: Boolean = true,
    on: Color? = null, whole: () -> Boolean = { true }, lands: Lands? = null,
) {
    val colors = Vita.colors
    val hero = LocalHero.current
    val own = body ?: remember { WaveBody(moment, hero.pull.asked) }
    val cloth = own.cloth
    val ribbon = own.ribbon
    val runs by rememberUpdatedState(running && leads)
    val density = LocalDensity.current
    val gone = with(density) { HeadLeaves.toPx() }
    val least = with(density) { 110.dp.toPx() }
    // A small one has no words below it, and its light goes on beyond its ends.
    val spills = with(density) { 30.dp.roundToPx() }
    var tall by remember { mutableStateOf(false) }
    val leans by rememberUpdatedState(lean)
    val waitsNow by rememberUpdatedState(waitsAt)
    fun touch() = hero.touch.takeIf { tall }
    fun pull() = hero.pull.takeIf { tall }
    fun place() { cloth.waitsAt = touch()?.overList(waitsNow) ?: waitsNow }
    val quiet = on != null && energy == 0f && !waits
    val flow = rememberFlow({
        runs && !(tall && hero.there(gone) <= 0f) && !(quiet && Beat.of.wavePaused)
    }) { seconds ->
        val finger = touch()
        val pulling = pull()
        val speed = if (on == null) 1f else Beat.of.waveSpeed(quiet && finger?.held != true && pulling?.busy != true)
        place()
        cloth.go(seconds * speed, leans(), finger, pulling)
        own.goesOn()
        true
    }
    if (leads) SideEffect { own.mover = flow }
    val opening = LocalOpening.current.takeIf { lands != null }
    if (opening != null) DisposableEffect(opening, own) { onDispose { opening.leaves(own) } }
    DisposableEffect(hero, own) { onDispose { if (hero.wave === own) hero.wave = null } }
    remember(look, energy, waits, waitsAt, colors, own, leads) {
        val fresh = cloth.look == null
        if (!leads && !fresh) return@remember
        cloth.wear(look, colors)
        cloth.energy = energy
        cloth.waits = waits
        cloth.waitsAt = waitsAt
        if (fresh || flow.still) cloth.land(null)
        own.stood()
    }
    val mirrored = LocalLayoutDirection.current == LayoutDirection.Rtl
    SideEffect { flow.wake() }
    Spacer(
        modifier.onSizeChanged { tall = it.height > least }.flows(flow).onGloballyPositioned {
            opening?.lies(own, lands!!, Rect(it.positionInRoot(), it.size.toSize())) { if (tall) hero.there(gone) else 1f }
            if (it.size.height <= least) return@onGloballyPositioned
            hero.touch.left = it.positionInRoot().x
            hero.touch.width = it.size.width.toFloat()
            hero.touch.mirrored = mirrored
            own.top = it.positionInRoot().y
            own.left = hero.touch.left
            own.width = hero.touch.width
            cloth.stage.fit(it.size.toSize(), density.density, mirrored)
            own.stood()
            hero.wave = own
        }.drifts(Waves, on ?: Color.Unspecified, if (tall) 0 else spills, mark = { own.frames }, runs = { flow.moves && leads }, whole = { on != null && whole() && opening?.runs != true }) {
            flow.follow()
            own.frames
            // The wave leans with the tab and rises under a finger, also when it lies still.
            val leaning = leans()
            val finger = touch()
            if (flow.still) {
                cloth.lean = leaning
                place()
                cloth.land(finger, pull())
            }
            val share = opening?.share(own) ?: 1f
            if (share >= 1f) paint(ribbon, cloth) else if (share > 0f) faded(share, cloth.stage.dark) { paint(ribbon, cloth) }
            own.stood()
        },
    )
}

/** A wave that never moves, for a small picture among many. */
@Composable
fun StillWave(look: WaveLook, energy: Float, modifier: Modifier = Modifier, moment: Float = Moment) {
    val colors = Vita.colors
    val cloth = remember(look, energy, colors) {
        Cloth(moment).also {
            it.wear(look, colors)
            it.energy = energy
            it.land(null)
        }
    }
    val ribbon = remember { Ribbon() }
    Spacer(modifier.drawBehind { paint(ribbon, cloth) })
}

/** So much of [light], which adds up to the whole with what somebody else draws of it. */
private inline fun DrawScope.faded(share: Float, dark: Boolean, light: DrawScope.() -> Unit) {
    drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = share; blendMode = if (dark) BlendMode.Plus else BlendMode.SrcOver })
    light()
    drawContext.canvas.restore()
}

private fun DrawScope.paint(ribbon: Ribbon, cloth: Cloth) {
    cloth.stage.fit(size, density, layoutDirection == LayoutDirection.Rtl)
    drawIntoCanvas { ribbon.draw(it.nativeCanvas, cloth.pose, cloth.stage) }
}

private fun StrandStage.fit(size: Size, density: Float, mirrored: Boolean) {
    width = size.width
    height = size.height
    dp = density
    this.mirrored = mirrored
}
