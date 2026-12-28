package dev.mako.vita.code.ui.play.care

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.FindHigh
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Mood
import dev.mako.vita.code.ui.play.Peeks
import dev.mako.vita.code.ui.play.Pen
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.PetTarget
import dev.mako.vita.code.ui.play.Reactions
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.Thing
import dev.mako.vita.code.ui.play.fit
import dev.mako.vita.code.ui.play.lies
import dev.mako.vita.code.ui.play.peeking
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.code.ui.play.seatOf
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.WearId
import java.nio.IntBuffer
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What of a pet can be seen on the edge, measured point by point, in everything it does there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SceneTest {
    private val shades by lazy { RuntimeEnvironment.getApplication().let { Shades(vitaColors(it, Tint.Anthracite, true), waveLook(it, WaveChoice(WaveSet.Mako), dark = true).colors) } }
    private val room = Bitmap.createBitmap(Wide, Tall, Bitmap.Config.ARGB_8888)
    private val paper = Canvas(room)
    private val pixels = IntArray(Wide * Tall)
    private val raw = IntBuffer.wrap(pixels)
    private val pen = Pen()

    @Test
    fun `a fingertip finds real ink in every form and never claims the field or a blank corner`() {
        val target = PetTarget()
        for (pet in Pet.entries) for (form in 0..3) {
            val life = life(pet)
            val look = Look(form)
            Reach().sees(pet, look, life.mood)
            val solid = pixels.indices.first { it / Wide < Y - 3 && pixels[it] ushr 24 > 200 }
            val x = solid % Wide - X
            val y = solid / Wide - Y
            assertTrue("$pet $form at $x $y", target.hits(life, look, shades, x, y))
            for (below in 0..6) assertTrue(!target.hits(life, look, shades, x, below.toFloat()))
            assertTrue(!target.hits(life, look, shades, -pet.left - 10f, -pet.high))
        }
        // The vacant space over the fox's tail is inside its old rectangular touch target.
        assertTrue(!target.hits(life(Pet.Tod), Look.Young, shades, 51f, -31f))
    }

    /** How far something solid reaches from a seat: to the left, to the right and up, in dp. */
    private class Reach(var left: Int = 0, var right: Int = 0, var up: Int = 0) {
        override fun toString() = "$left $right $up"
    }

    /** Seen from where it has walked to. */
    private fun Reach.sees(pet: Pet, look: Look, mood: Mood) = apply {
        room.eraseColor(0)
        val x = X - mood.x
        val form = look.stage.toFloat()
        pen.sceneBehind(paper, shades, pet, mood, x, Y, 1f, 1f, mood.side, look, form)
        pen.sceneBefore(paper, shades, pet, mood, x, Y, 1f, 1f, mood.side, look, form)
        // Bounds only need alpha. Copy the native ARGB_8888 buffer without converting every color.
        raw.rewind()
        room.copyPixelsToBuffer(raw)
        for (y in 0 until Y.toInt() - 1) for (x in 0 until Wide) if (pixels[y * Wide + x] ushr 24 > 150) {
            left = maxOf(left, X.toInt() - x)
            right = maxOf(right, x + 1 - X.toInt())
            up = maxOf(up, Y.toInt() - y)
        }
    }

    private fun life(pet: Pet, rise: Float = 1f, stands: Int = 72) = PetLife(false, pet).apply { mood.rise = rise; repeat(stands) { mood.step(Each) } }

    private fun wears(vararg things: Thing) = things.map { WearId(it.name) }.toSet()

    /** Nothing, each thing alone, and one at every place at once. */
    private fun looks(pet: Pet, stage: Int): List<Look> {
        val sets = listOf(emptySet<WearId>()) + pet.fit.things.map { wears(it) }
        val all = listOf(Thing.Hats, Thing.Collars, Thing.Seats, Thing.Around).mapNotNull { set -> pet.fit.things.firstOrNull { it in set } } + pet.fit.things.filter { it == Thing.cape || it == Thing.glasses }
        return (sets + listOf(wears(*all.toTypedArray()))).map { Look(stage, it) }
    }

    // How a pet moves has nothing to do with its form or what it wears, and drawing changes nothing about it. So each
    // movement is gone through once, and every look is drawn at each moment of it.
    private fun List<Reach>.see(pet: Pet, looks: List<Look>, mood: Mood) = forEachIndexed { i, reach -> reach.sees(pet, looks[i], mood) }

    /** Bare and with one thing at every place, in all four forms. */
    private fun bareAndFull(pet: Pet) = (0..3).flatMap { listOf(Look(it), looks(pet, it).last()) }

    @Test
    fun `whatever it has grown to and wears, it covers no word and nothing of it is cut off`() {
        val wrong = ArrayList<String>()
        for (pet in Pet.entries) {
            val looks = (0..3).flatMap { looks(pet, it) }
            fun reaches(vararg feelings: Feeling) = looks.map { Reach() }.also { reaches ->
                for (feeling in feelings) {
                    val mood = life(pet).mood.apply { feel(feeling, 1f) }
                    repeat(8) { repeat(if (it < 5) 6 else 16) { mood.step(Each) }; reaches.see(pet, looks, mood) }
                }
            }
            val calm = reaches(Feeling.Idle, Feeling.Work, Feeling.Sleep, Feeling.Worry, Feeling.Touched)
            val up = reaches(Feeling.Ask, Feeling.Glad)
            for ((i, look) in looks.withIndex()) for (tall in listOf(false, true)) {
                val needs = pet.room(look)
                val reach = if (tall) up[i] else calm[i]
                val high = if (tall) needs.high else needs.calm
                // From 320 dp on, the box is 296 wide. With the keyboard open there is only less above it.
                for (wide in listOf(296f, 387f)) for (rtl in listOf(false, true)) for ((gap, line) in listOf(24f to 0f, 24f to 24f, 24f to 48f, 48f to 0f, 20f to 40f)) for (words in listOf(0f, 120f, 180f)) {
                    val turned = rtl && pet.turns
                    val (left, right) = if (turned) needs.right to needs.left else needs.left to needs.right
                    val (from, to) = if (line == 0f) 0f to 0f else if (rtl) 0f to wide - words else words to wide
                    val seat = seatOf(wide, gap, from, to, line, left, right, high, rtl)
                    if (seat.away) { wrong += "$pet $look has no place"; continue }
                    val (l, r) = if (turned) reach.right to reach.left else reach.left to reach.right
                    val above = if (gap >= high || seat.rise < 1f) gap else gap + line
                    if (seat.x - l < -1f || seat.x + r > wide + 1f) wrong += "$pet $look leaves the bar at $wide: $reach at ${seat.x}"
                    // Beside words it must keep to their side, too.
                    if (above > gap && (seat.x - l < from + 4f || seat.x + r > to - 4f)) wrong += "$pet $look lies on the last words: $reach at ${seat.x} between $from and $to"
                    if (seat.rise == 1f && reach.up > above + if (tall) 2f else 3f) wrong += "$pet $look tall $tall is ${reach.up} high under words at $above"
                }
            }
        }
        assertEquals("", wrong.distinct().joinToString("\n"))
    }

    @Test
    fun `behind the edge none of it is seen, and looking over it only as much as is free`() {
        val wrong = ArrayList<String>()
        val feelings = listOf(Feeling.Idle, Feeling.Work, Feeling.Ask)
        for (pet in Pet.entries) {
            val looks = (0..3).flatMap { looks(pet, it) }
            val hidden = life(pet, 0f, 200).mood
            val away = looks.map { Reach().sees(pet, it, hidden) }
            val peeks = feelings.map { feeling ->
                val reaches = looks.map { Reach() }
                // Only how far it comes out depends on the look.
                val rises = looks.indices.groupBy { i -> peeking(pet.room(looks[i]).let { if (feeling == Feeling.Ask) it.high else it.calm }) }
                for ((rise, same) in rises) {
                    val mood = life(pet, rise).mood.apply { feel(feeling, 1f) }
                    repeat(6) { repeat(14) { mood.step(Each) }; for (i in same) reaches[i].sees(pet, looks[i], mood) }
                }
                reaches
            }
            for ((i, look) in looks.withIndex()) {
                if (away[i].up > 1) wrong += "$pet $look away is still ${away[i]}"
                feelings.forEachIndexed { at, feeling -> if (peeks[at][i].up > Peeks + 4) wrong += "$pet $look $feeling looks ${peeks[at][i].up} high over the edge" }
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `a tap and the end of a long hold fit above the edge in all four forms`() {
        val wrong = ArrayList<String>()
        for (pet in Pet.entries) {
            val looks = bareAndFull(pet)
            val acts = Reactions(pet).choices + null
            val reached = acts.map { act ->
                val mood = life(pet).mood
                if (act == null) {
                    mood.stroke(0.75f, 0.9f)
                    repeat(250) { mood.step(Each) }
                } else mood.answer(act, false)
                val reaches = looks.map { Reach() }
                repeat(26) {
                    if (act == null && it == 1) mood.leave()
                    repeat(4) { mood.step(Each) }
                    reaches.see(pet, looks, mood)
                }
                reaches
            }
            for ((i, look) in looks.withIndex()) {
                val needs = pet.room(look)
                acts.forEachIndexed { at, act ->
                    val reach = reached[at][i]
                    if (reach.up > needs.calm + 4 || reach.left > needs.left + 8 || reach.right > needs.right + 8) {
                        wrong += "$pet $look $act $reach of $needs"
                    }
                }
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `under a hand, at a habit and on the run it is no higher than it says`() {
        val wrong = ArrayList<String>()
        for (pet in Pet.entries) {
            val looks = bareAndFull(pet)
            val strokes = looks.map { Reach() }
            life(pet).apply { repeat(20) { step -> repeat(6) { mood.stroke(sin((step * 6 + it) * 0.055f)); mood.step(Each) }; strokes.see(pet, looks, mood) } }
            val habits = pet.nature.habits.map { habit ->
                habit to looks.map { Reach() }.also { at ->
                    life(pet).apply { mood.begin(habit); repeat(24) { repeat((habit.act.lasts * 60 / 24).toInt()) { mood.step(Each) }; at.see(pet, looks, mood) } }
                }
            }
            val running = looks.map { Reach() }
            // Off and away, round in the middle of it, and to a stand.
            life(pet).apply { repeat(140) { if (it < 90) mood.heads(if (it < 45) -9999f else 9999f, 380f, Each); mood.step(Each); if (it % 2 == 0) running.see(pet, looks, mood) } }
            for ((i, look) in looks.withIndex()) {
                val needs = pet.room(look)
                val stroked = strokes[i]
                if (stroked.up > needs.calm + 4 || stroked.left > needs.left + 8 || stroked.right > needs.right + 8) wrong += "$pet $look under a hand $stroked of $needs"
                for ((habit, reaches) in habits) {
                    val at = reaches[i]
                    if (at.up > habit.act.high(needs) + 3) wrong += "$pet $look at ${habit.act} $at of ${habit.act.high(needs)}"
                }
                val runs = running[i]
                if (runs.up > needs.high + 2 || runs.up > pet.running(needs) + 3) wrong += "$pet $look on the run $runs of ${pet.running(needs)}"
            }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `where only the strip is free it runs along behind the edge, in sight and no higher than that`() {
        val wrong = ArrayList<String>()
        for (pet in Pet.entries) for (stage in listOf(0, 3)) for (look in listOf(Look(stage), looks(pet, stage).last().let { it.copy(wear = it.wear - wears(*Thing.Around.toTypedArray()) - wears(*Thing.Seats.toTypedArray())) })) {
            val life = life(pet, peeking(pet.running(pet.room(look))))
            var least = Tall
            var most = 0
            repeat(50) {
                life.mood.heads(-9999f, 380f, Each); life.mood.step(Each)
                // The whale is below now and then.
                if (it % 2 == 0) Reach().sees(pet, look, life.mood).up.let { up -> most = maxOf(most, up); least = minOf(least, up) }
            }
            if (most > Peeks + 4 || most < 9 || pet != Pet.Bluff && least < 4) wrong += "$pet $look is seen from $least to $most"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `a wide one turns round without a jump`() {
        val said = StringBuilder()
        for (pet in Pet.entries.filter { it.turns }) for (look in listOf(Look(3), Look(3, wears(*pet.fit.things.filter { it !in Thing.Around + Thing.Seats }.toTypedArray())))) {
            val life = life(pet)
            repeat(40) { life.mood.heads(-9999f, 360f, Each); life.mood.step(Each) }
            var before: Reach? = null
            var side = life.mood.side
            var most = 0
            repeat(40) {
                life.mood.heads(9999f, 360f, Each)
                life.mood.step(Each)
                val now = Reach().sees(pet, look, life.mood)
                // In the frame in which its picture is mirrored, the middle of it stays about where it was.
                if (side * life.mood.side < 0f) before?.let { most = maxOf(most, abs(it.right - it.left - now.right + now.left) / 2) }
                side = life.mood.side
                before = now
            }
            said.append("$pet $most ")
            assertTrue("$pet leaps by $most dp in one frame", most <= 4)
        }
        println("turns: $said")
    }

    @Test
    fun `eyes that are shut stay shut behind glasses`() {
        for (pet in Pet.entries.filter { Thing.glasses in it.fit.things }) for (stage in 0..3) {
            fun eyes(look: Look, shut: Boolean): IntArray {
                val mood = life(pet).mood
                if (shut) mood.begin(Habit(Occasion.Alone, Act.Bask))
                repeat(96) { mood.step(Each) }
                Reach().sees(pet, look, mood)
                // Compare the original unpremultiplied colors for the eye detail.
                room.getPixels(pixels, 0, Wide, 0, 0, Wide, Tall)
                return pixels.copyOf()
            }
            fun apart(one: IntArray, other: IntArray) = one.indices.count { at -> listOf(0, 8, 16).any { abs((one[at] shr it and 255) - (other[at] shr it and 255)) > 24 } }
            val glasses = Look(stage, wears(Thing.glasses))
            val open = eyes(glasses, false)
            val shut = eyes(glasses, true)
            assertTrue("$pet $stage: nothing is seen of it, ${apart(open, shut)}", apart(open, shut) > 4)
        }
    }

    @Test
    fun `everything found stands on the edge`() {
        val wrong = ArrayList<String>()
        for (find in Finds.all) {
            room.eraseColor(0)
            pen.at(paper, shades, X, 100f, 4f) { lies(find.id, 0f) }
            room.getPixels(pixels, 0, Wide, 0, 0, Wide, Tall)
            val rows = (0 until Tall).filter { y -> (0 until Wide).any { pixels[y * Wide + it] ushr 24 > 150 } }
            val foot = (rows.last() + 1 - 100) / 4f
            val top = (100 - rows.first()) / 4f
            if (foot !in -0.7f..1.4f || top > FindHigh + 1f) wrong += "${find.id.key} $foot $top"
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `growing up it never needs less room`() {
        for (pet in Pet.entries) for (stage in 1..3) for (look in looks(pet, stage)) {
            val before = pet.room(look.copy(stage = stage - 1))
            val now = pet.room(look)
            assertTrue("$pet $look", now.left >= before.left && now.right >= before.right && now.high >= before.high && now.calm >= before.calm)
        }
    }

    private companion object {
        const val Each = 1f / 60f
        const val Wide = 240
        const val Tall = 120
        const val X = 120f
        const val Y = 100f
    }
}
