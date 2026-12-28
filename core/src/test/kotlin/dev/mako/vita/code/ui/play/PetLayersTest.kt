package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Look through a transparent window in place of the chat. Reflections, confetti and care props are separate. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetLayersTest {
    private val context = RuntimeEnvironment.getApplication()
    private val palette = Shades(vitaColors(context, Tint.Anthracite, true), waveLook(context, WaveChoice(WaveSet.Mako), dark = true).colors)
    private val pen = Pen()
    private val width = 224
    private val height = 144
    private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(bitmap)
    private val mask = BooleanArray(width * height)
    private val queue = IntArray(mask.size)

    private fun draw(pet: Pet, mood: Mood, look: Look, frame: IntArray, silhouette: Boolean = false) {
        bitmap.eraseColor(0)
        pen.at(canvas, palette, 102f, 104f, 2f, look = look) {
            with(pet.drawing) {
                save()
                canvas.clipRect(-51f, -52f, 61f, 0f)
                behind(mood)
                restore()
                // Include every visible layer in the depth check. In the silhouette, include
                // the parts over the edge (eyes, paws, toes and tail), leaving out wakes and trails.
                if (!silhouette || pet == Pet.Nook || pet == Pet.Tod || pet == Pet.Hush ||
                    pet == Pet.Soot || pet == Pet.Kelp
                ) before(mood)
            }
        }
        bitmap.getPixels(frame, 0, width, 0, 0, width, height)
    }

    /** Flood fill each eight-connected patch once. Edges can be diagonal at this scale. */
    private fun patches(second: Boolean): Int {
        var largest = 0
        var next = 0
        for (start in mask.indices) {
            if (!mask[start]) continue
            mask[start] = false
            queue[0] = start
            var end = 1
            var read = 0
            while (read < end) {
                val at = queue[read++]
                val x = at % width
                val y = at / width
                for (j in maxOf(0, y - 1)..minOf(height - 1, y + 1)) {
                    for (i in maxOf(0, x - 1)..minOf(width - 1, x + 1)) {
                        val index = j * width + i
                        if (!mask[index]) continue
                        queue[end++] = index
                        mask[index] = false
                    }
                }
            }
            next = maxOf(next, minOf(end, largest))
            largest = maxOf(largest, end)
        }
        return if (second) next else largest
    }

    private fun apart(a: Int, b: Int): Boolean =
        abs((a and 255) - (b and 255)) > 52 ||
            abs((a shr 8 and 255) - (b shr 8 and 255)) > 52 ||
            abs((a shr 16 and 255) - (b shr 16 and 255)) > 52

    // A passing edge carries its colours with it. A sudden change of depth replaces a whole
    // patch of opaque pixels at once. Allow an edge to move 1.5 dp between successive frames.
    private fun changed(last: IntArray, now: IntArray, at: Int): Boolean {
        val old = last[at]
        val new = now[at]
        // Most points are the same in both frames.
        if (old == new || old ushr 24 < 240 || new ushr 24 < 240 || !apart(old, new)) return false
        return !near(last, at, new) || !near(now, at, old)
    }

    private fun near(frame: IntArray, at: Int, colour: Int): Boolean {
        for (dy in -3..3) for (dx in -3..3) {
            val near = frame[at + dy * width + dx]
            if (near ushr 24 > 200 && !apart(near, colour)) return true
        }
        return false
    }

    @Test
    fun `a head tail or paw cannot come loose`() {
        // Some acts deliberately separate a prop, a companion, or a submerged part.
        val loose = setOf(Reaction.Bat, Reaction.CatchYarn, Reaction.BlowLeaf, Reaction.Prickle,
            Reaction.Roll, Reaction.Balance, Reaction.Juggle, Reaction.Nibble, Reaction.Peck, Reaction.Brood, Reaction.Calf,
            Reaction.Gull, Reaction.Dew, Reaction.Pour, Reaction.Moth, Reaction.Twins, Reaction.FlyingFish,
            Reaction.FireWalk, Reaction.Flukes, Reaction.Hail, Reaction.Rainbow, Reaction.ClearSky,
            Reaction.Carrot, Reaction.Whistle, Reaction.PopLid)
        val frame = IntArray(mask.size)
        val broken = mutableListOf<String>()
        val looks = List(4) { Look(it) }
        for (pet in Pet.entries) {
            val acts = Reactions(pet).choices.filterNot { it in loose } + null
            val found = List(4) { arrayOfNulls<String>(acts.size) }
            acts.forEachIndexed { index, act ->
                // Drawing changes nothing about a mood, so all four forms are drawn from the same one.
                val mood = Mood().apply { repeat(240) { step(1f / 120f) } }
                if (act == null) mood.stroke(-0.2f, 0.8f) else mood.answer(act, false)
                for (time in 0..(if (act == null) 300 else 220)) {
                    if (act == null && time == 204) mood.leave()
                    if (time % 4 == 0) for (stage in 0..3) if (found[stage][index] == null) {
                        draw(pet, mood, looks[stage], frame, silhouette = true)
                        for (i in frame.indices) mask[i] = frame[i] ushr 24 >= 128
                        val detached = patches(second = true)
                        val limit = when (pet) {
                            Pet.Skerry -> 120 // Light falling on the water and smoke from the cottage.
                            Pet.Simmer -> 44 // Puffs of steam.
                            Pet.Wick -> if (stage == 3) 150 else 16 // The two resident moths.
                            else -> 16
                        }
                        if (detached > limit) found[stage][index] = "$pet $stage $act frame $time ($detached pixels)"
                    }
                    mood.step(1f / 120f)
                }
            }
            for (each in found) broken += each.filterNotNull()
        }
        assertTrue(broken.joinToString(), broken.isEmpty())
    }

    @Test
    fun `Husk turns inside the monitor without the eyes slipping underneath`() {
        val frame = IntArray(mask.size)
        for (stage in 0..3) {
            val mood = Mood().apply { repeat(240) { step(1f / 120f) } }
            val look = Look(stage)
            mood.answer(Reaction.Swap, false)
            var seen = 0
            repeat((Reaction.Swap.duration * 120).toInt()) { time ->
                mood.step(1f / 120f)
                if (abs(mood[Part.SideStep] - 0.5f) > 0.09f) return@repeat
                seen++
                draw(Pet.Husk, mood, look, frame)
                // In the green palette the low belly spans the legs and no white
                // eye is visible below the housing. Each dp here is two pixels.
                var belly = 0
                for (y in 96..103) for (x in 90..114) {
                    val pixel = frame[y * width + x]
                    // getPixels returns straight RGB. A one-step antialias fringe can
                    // read as 0x01ffffff, but contributes just one level of white.
                    val alpha = pixel ushr 24
                    val red = (pixel shr 16 and 255) * alpha / 255
                    val green = (pixel shr 8 and 255) * alpha / 255
                    if (y == 99 && green - red > 45) belly++
                    assertTrue("Husk $stage frame $time at $x, $y (visible red $red)", red < 205)
                }
                assertTrue("Husk $stage frame $time narrow belly $belly", belly >= 19)
            }
            assertTrue(seen >= 2)
        }
    }

    @Test
    fun `a curled Burr keeps its pale cheek and paws under the quills`() {
        val frame = IntArray(mask.size)
        for (stage in 0..3) for (act in listOf(Reaction.Tuck, Reaction.Roll)) {
            val mood = Mood().apply { repeat(240) { step(1f / 120f) } }
            val look = Look(stage)
            mood.answer(act, false)
            var curled = 0
            repeat((act.duration * 120).toInt()) { time ->
                mood.step(1f / 120f)
                if (mood[Part.Ball] < 0.94f) return@repeat
                curled++
                draw(Pet.Burr, mood, look, frame)
                val x = 102 + ((7f * mood[Part.Rock] - 16f * mood[Part.RollAlong]) * 2f).roundToInt()
                // In the green palette, the folded coat has no patch of grey fur.
                for (dy in -16..16) for (dx in -16..16) if (dx * dx + dy * dy <= 256) {
                    val pixel = frame[(82 + dy) * width + x + dx]
                    val red = pixel shr 16 and 255
                    val green = pixel shr 8 and 255
                    assertTrue("Burr $stage $act frame $time at $dx, $dy", red < 130 || green - red > 20)
                }
            }
            assertTrue(curled > 30)
        }
    }

    @Test
    fun `no layer jumps across another between adjacent frames`() {
        var now = IntArray(mask.size)
        var last = IntArray(mask.size)
        val jumps = mutableListOf<String>()
        for (pet in Pet.entries) for (stage in listOf(0, 3)) for (act in Reactions(pet).choices + null) {
            val mood = Mood().apply { repeat(240) { step(1f / 120f) } }
            val look = Look(stage)
            draw(pet, mood, look, last)
            if (act == null) mood.stroke(-0.2f, 0.8f) else mood.answer(act, false)
            val frames = if (act == null) 300 else (act.duration * 120).toInt() + 30
            for (time in 1..frames) {
                if (act == null && time == 205) mood.leave()
                mood.step(1f / 120f)
                draw(pet, mood, look, now)
                var any = false
                for (y in 3 until height - 3) for (x in 3 until width - 3) {
                    val i = y * width + x
                    if (changed(last, now, i)) { mask[i] = true; any = true }
                }
                // A 1-pixel seam can change colour along an entire moving paper fold.
                // Keep the 2 × 2 interior of each patch before measuring its area.
                if (any) for (i in 0 until mask.size - width - 1) if (mask[i]) {
                    mask[i] = mask[i + 1] && mask[i + width] && mask[i + width + 1]
                }
                val patch = if (any) patches(second = false) else 0
                if (patch > 28) {
                    jumps += "$pet $stage $act frame $time ($patch pixels)"
                    break
                }
                val old = last
                last = now
                now = old
            }
        }
        assertTrue(jumps.joinToString(), jumps.isEmpty())
    }
}
