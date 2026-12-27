package dev.mako.vita.code.ui.play

import android.os.SystemClock
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.orElse
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.play.care.nature
import dev.mako.vita.code.ui.play.care.sceneBefore
import dev.mako.vita.code.ui.play.care.sceneBehind
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.rememberWave
import kotlin.random.Random
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/** Something that goes on around a pet and shares its frames, such as a walk. False when it is over. */
interface Goes {
    fun step(seconds: Float): Boolean
}

/** The frames of one pet: none while it is at rest or out of sight, and one per display frame while moving. */
@Stable
class PetLife(val still: Boolean, val pet: Pet? = null) {
    private val reactions = pet?.let(::Reactions)

    fun tap(look: Look, at: Long = SystemClock.uptimeMillis(), along: Float = 0f, high: Float = 0.7f) {
        val reaction = reactions?.choose(at, mood.feeling, look) ?: return
        contact++
        change { answer(reaction, this@PetLife.still, along, high) }
    }

    val mood = Mood(pet?.nature, pet?.turns == true)

    /** What goes on around it now. */
    var going by mutableStateOf<Goes?>(null)
        private set
    private val wake = Channel<Unit>(Channel.CONFLATED)

    // Separate signals for effects that used to wake up on every frame just to see if a pose had changed.
    /** Starts the idle delay again, even for two taps in the same mood. */
    var contact by mutableIntStateOf(0)
        private set
    var feeling by mutableStateOf(Feeling.Idle)
        private set
    var occupied by mutableStateOf(false)
        private set

    private fun signal() {
        feeling = mood.feeling
        occupied = mood.stroked || mood.habit != null
    }

    /** Goes up with every frame. Read while drawing. */
    var frame by mutableIntStateOf(0)
        private set

    fun change(how: Mood.() -> Unit) {
        val held = mood.stroked
        mood.how()
        if (held != mood.stroked) contact++
        signal()
        if (still) {
            mood.settle()
            frame++
        } else wake.trySend(Unit)
    }

    /** Begins [what], and ends whatever went on before. Without animations nothing goes on by itself, and [what] only hears from hands. */
    fun begin(what: Goes?) {
        // Whatever it watched belonged to what ends here.
        mood.watches = 0f
        going = what
        if (still) frame++ else wake.trySend(Unit)
    }

    /** It rests, or nobody could see it stir. */
    private val quiet: Boolean get() = (mood.still || mood.gone) && going == null

    /** Moves it for as long as this runs. [moves] hears of every frame. */
    suspend fun run(moves: () -> Unit = {}) {
        if (still) return
        while (true) {
            if (quiet) {
                val rests = if (mood.gone) null else mood.rests(Random.nextFloat())
                if (rests == null) wake.receive()
                else if (withTimeoutOrNull((rests * 1000).toLong()) { wake.receive() } == null) mood.nudge()
            } else {
                var last = -1L
                // Reuse the callback for the entire movement. Never run through time spent in the background.
                val draw: (Long) -> Unit = { at ->
                    val seconds = if (last < 0L) 1f / 120f else ((at - last) / 1e9f).coerceIn(0f, 0.05f)
                    mood.step(seconds)
                    val now = going
                    if (now?.step(seconds) == false && going === now) going = null
                    if (occupied || mood.habit != null) signal()
                    last = at
                    frame++
                    moves()
                }
                do { withFrameNanos(draw) } while (!quiet)
            }
        }
    }
}

@Composable
fun rememberPetLife(key: Any?): PetLife {
    val still = rememberStill()
    val life = remember(key, still) { PetLife(still, key as? Pet) }
    val covered = LocalCovered.current
    // While nobody sees it, it does not stir at rest either.
    val below = LocalBelow.current
    if (LocalOnTop.current && LocalTabShown.current) WhileSeen(life, covered) { covered.orElse { life.run { below?.stay() } } }
    return life
}

@Composable
fun rememberShades(): Shades {
    val colors = Vita.colors
    // On light ground the wave is ink. A pet is a thing with a light and a dark side, so it is mixed from the colors that shine.
    val wave = rememberWave(LocalGraph.current.prefs, dark = true).colors
    return remember(colors, wave) { Shades(colors, wave) }
}

/** Draws [pet] with its seat at [x] and [y], and in between whatever hides what is below the edge. */
internal inline fun DrawScope.pet(pen: Pen, pet: Pet, life: PetLife, shades: Shades, x: Float, y: Float, face: Float, look: Look = Look.Young, form: Float = look.stage.toFloat(), edge: DrawScope.() -> Unit) {
    val canvas = drawContext.canvas.nativeCanvas
    life.frame
    pen.sceneBehind(canvas, shades, pet, life.mood, x, y, density, face, face * life.mood.side, look, form)
    edge()
    pen.sceneBefore(canvas, shades, pet, life.mood, x, y, density, face, face * life.mood.side, look, form)
}

/** A pet on its own, on a piece of an edge, for whoever chooses one. While [form] is given it says how far it has grown, from 0 to 3: between two forms, 1.5 for example, it is just growing. */
@Composable
fun PetPicture(pet: Pet, modifier: Modifier = Modifier, feeling: Feeling = Feeling.Idle, look: Look = Look.Young, form: FloatState? = null) {
    val life = rememberPetLife(pet)
    val shades = rememberShades()
    val pen = remember { Pen() }
    LaunchedEffect(life, feeling) { life.change { feel(feeling); rise = 1f } }
    Spacer(modifier.clipToBounds().drawBehind {
        val y = size.height - 9f * density
        // What reaches farther to one side stands a little to the other.
        val x = size.width / 2f + (pet.left - pet.right) / 2f * density * 0.6f
        pet(pen, pet, life, shades, x, y, 1f, look, form?.floatValue ?: look.stage.toFloat()) { drawRect(androidx.compose.ui.graphics.Color(shades.sheet or (0xFF shl 24)), androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Size(size.width, size.height - y)) }
    })
}
