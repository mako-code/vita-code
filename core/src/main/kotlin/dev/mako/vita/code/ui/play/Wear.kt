package dev.mako.vita.code.ui.play

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.ui.play.Thing.*
import dev.mako.vita.protocol.play.WearId
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// What a pet can wear. Things for the head, the neck and the back are drawn by the pet itself, at the place it has for
// them and in the middle of its own movement, so they go along with it. What lies or stands on the edge does not move.

/** What can be drawn, by the key it has in `Wears`. */
internal enum class Thing {
    beanie, strawhat, headphones, glasses, paperhat,
    scarf, bell, bowtie,
    satchel, cape, lantern,
    cushion, rug, driftwood,
    blossom, parasol, leaves, lights;

    companion object {
        val Around = setOf(blossom, parasol, leaves, lights)
        val Hats = setOf(beanie, strawhat, paperhat)
        val Collars = setOf(scarf, bell, bowtie)
        val Seats = setOf(cushion, rug, driftwood)
    }
}

/**
 * What suits a pet. [wide] is half of what it sits on, [shade] where a parasol stands beside it. One in the colors of the
 * wave wears [pale] things, so that they can be told from it.
 */
internal class Fit(val wide: Float, val shade: Float, val pale: Boolean, val things: Set<Thing>) {
    var hat = 0f; private set
    private var more = FloatArray(9)

    /** So much more room it needs than a young one, in dp: upwards with a [hat], and to the left, to the right and upwards in each later form. */
    fun needs(hat: Float, vararg more: Float) = apply { this.hat = hat; this.more = more }
    fun left(stage: Int) = if (stage > 0) more[stage * 3 - 3] else 0f
    fun right(stage: Int) = if (stage > 0) more[stage * 3 - 2] else 0f
    fun up(stage: Int) = if (stage > 0) more[stage * 3 - 1] else 0f
}

private fun fit(wide: Float, shade: Float?, pale: Boolean, vararg sets: Set<Thing>) = Fit(wide, shade ?: 0f, pale, sets.reduce { a, b -> a + b } + Thing.Around - if (shade == null) setOf(parasol) else emptySet())

internal val Pet.fit: Fit get() = Fits[ordinal]

private val Fits: List<Fit> = Pet.entries.map {
    when (it) {
        Pet.Nook -> fit(30f, null, false, Thing.Hats, setOf(headphones, glasses)).needs(7f, 0f, 0f, 5f, 0f, 0f, 5f, 0f, 0f, 9f)
        Pet.Kelp -> fit(20f, null, false, Thing.Hats, setOf(headphones, glasses)).needs(6f, 0f, 0f, 0f, 0f, 0f, 4f, 0f, 0f, 4f)
        Pet.Lume -> fit(15f, 9f, true, setOf(beanie, strawhat, paperhat, glasses, scarf)).needs(0f, 0f, 3f, 7f, 0f, 3f, 7f, 0f, 3f, 7f)
        Pet.Tod -> fit(18f, null, true, Thing.Hats, setOf(glasses, headphones, rug, driftwood)).needs(0f, 4f, 0f, 5f, 4f, 0f, 5f, 4f, 0f, 5f)
        Pet.Hush -> fit(15f, null, false, Thing.Hats, Thing.Collars, Thing.Seats, setOf(headphones, glasses, satchel, cape, lantern)).needs(5f, 0f, 0f, 3f, 0f, 0f, 3f, 0f, 0f, 3f)
        Pet.Soot -> fit(15f, null, false, Thing.Hats, Thing.Collars, Thing.Seats, setOf(headphones, glasses, satchel, cape, lantern)).needs(0f, 0f, 0f, 2f, 0f, 0f, 2f, 0f, 3f, 2f)
        Pet.Husk -> fit(20f, 14f, true, Thing.Hats, Thing.Seats, setOf(headphones, glasses)).needs(5f, 0f, 0f, 7f, 0f, 0f, 8f, 0f, 0f, 16f)
        Pet.Glim -> fit(20f, 16f, false, Thing.Hats, setOf(glasses, scarf, bell, bowtie, driftwood, rug)).needs(5f, 0f, 0f, 4f, 0f, 0f, 4f, 0f, 0f, 11f)
        Pet.Burr -> fit(20f, 13f, true, Thing.Hats, setOf(glasses, driftwood, rug)).needs(0f, 0f, 0f, 5f, 1f, 0f, 6f, 4f, 3f, 9f)
        Pet.Dunlin -> fit(22f, null, false, Thing.Hats, Thing.Collars, setOf(headphones, satchel, lantern, driftwood, rug)).needs(3f, 0f, 0f, 0f, 2f, 3f, 2f, 5f, 7f, 4f)
        Pet.Bluff -> fit(22f, null, false, Thing.Hats).needs(0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 8f)
        Pet.Plume -> fit(14f, null, true, setOf(headphones, glasses, bowtie, bell)).needs(2f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 4f)
        Pet.Cirrus -> fit(18f, null, false, setOf(strawhat, headphones, glasses, bowtie, scarf, cushion)).needs(4f, 0f, 1f, 2f, 0f, 1f, 2f, 0f, 1f, 5f)
        Pet.Skiff -> fit(20f, null, false, setOf(glasses, lantern)).needs(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)
        Pet.Skerry -> fit(18f, null, false, Thing.Collars, setOf(glasses, cape)).needs(0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f)
        Pet.Wick -> fit(15f, null, true, setOf(glasses, bowtie, scarf), Thing.Seats).needs(0f, 0f, 0f, 0f, 2f, 2f, 0f, 2f, 4f, 6f)
        Pet.Simmer -> fit(15f, null, true, setOf(glasses, headphones, scarf, bowtie), Thing.Seats).needs(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 9f)
        Pet.Cog -> fit(20f, 15f, true, Thing.Hats, setOf(scarf, bowtie, glasses, driftwood, rug)).needs(0f, 2f, 0f, 0f, 2f, 0f, 0f, 2f, 5f, 1f)
        Pet.Fold -> fit(16f, null, true, Thing.Hats, Thing.Collars, Thing.Seats, setOf(headphones, satchel, lantern)).needs(0f, 0f, 1f, 0f, 0f, 1f, 0f, 0f, 1f, 0f)
        Pet.Crease -> fit(16f, 15f, true, Thing.Hats, Thing.Collars, Thing.Seats).needs(3f, 0f, 0f, 3f, 0f, 0f, 3f, 0f, 4f, 6f)
        Pet.Sprig -> fit(13f, null, true, Thing.Hats, Thing.Collars, Thing.Seats).needs(1f, 0f, 0f, 0f, 0f, 6f, 0f, 0f, 6f, 0f)
    }
}

/** Whether it has a place for [wear]. What does not suit it is not offered. */
fun Pet.suits(wear: WearId): Boolean = fit.things.any { it.name == wear.key }

/** The room a pet needs around its seat in dp, and its [calm] height while it neither stands up nor jumps. */
@Immutable
data class Room(val left: Float, val right: Float, val high: Float, val calm: Float)

/** Nothing is higher, or there would be no place for it beside the last line of a page. */
internal const val Highest = 48f

/** What [Pet.left], [Pet.right], [Pet.high] and [Pet.calm] become with this [look]. */
fun Pet.room(look: Look): Room {
    val fit = fit
    val on = fit.things.filter { WearId(it.name) in look.wear }
    val side = on.maxOfOrNull { when (it) { blossom -> fit.wide + 15f; leaves -> fit.wide + 12f; lights, driftwood -> fit.wide + 8f; cushion -> fit.wide + 5f; else -> 0f } } ?: 0f
    val up = max(fit.up(look.stage), if (on.any { it in Thing.Hats || it == headphones }) fit.hat else 0f)
    val sides = if (headphones in on || strawhat in on) 2f else 0f
    val shade = parasol in on
    return Room(
        max(left + fit.left(look.stage) + sides, side), max(max(right + fit.right(look.stage) + sides, side), if (shade) fit.shade + 20f else 0f),
        min(Highest, max(high + up, if (shade) 42f else 0f)), min(Highest, max(calm + up, if (shade) 42f else 0f)),
    )
}

/** What of its [Look] a pet has on, looked up once and not in every frame. */
internal class Worn {
    private var look = Look.Young
    private var known: Look? = null
    private var fit: Fit? = null
    private var on: Set<Thing> = emptySet()
    var head: Thing? = null; private set
    var eyes = false; private set
    var neck: Thing? = null; private set
    var back: Thing? = null; private set
    var seat: Thing? = null; private set
    var around: Thing? = null; private set
    var pale = false; private set

    /** Nothing is on its head, so what grows there can be seen. */
    val bare: Boolean get() = head == null || head == headphones

    fun takes(look: Look) { this.look = look }

    fun suits(fit: Fit) {
        if (look === known && fit === this.fit) return
        known = look
        this.fit = fit
        pale = fit.pale
        on = if (look.wear.isEmpty()) emptySet() else fit.things.filter { WearId(it.name) in look.wear }.toSet()
        head = on.find { it in Thing.Hats || it == headphones }
        eyes = glasses in on
        neck = on.find { it in Thing.Collars }
        back = on.find { it == satchel || it == cape || it == lantern }
        seat = on.find { it in Thing.Seats }
        around = on.find { it in Thing.Around }
    }
}

/** All of [pet] that the bar hides where it lies below the edge. */
internal fun Pen.behind(pet: Pet, m: Mood) {
    standing(pet, m)
    with(pet.drawing) { behind(m) }
}

internal fun Pen.before(pet: Pet, m: Mood) {
    lying(pet, m)
    with(pet.drawing) { before(m) }
    scattered(pet, m)
}

// What stands and lies on the edge stays there when the pet runs off, so it can be drawn apart from it.

internal fun Pen.standing(pet: Pet, m: Mood) {
    val fit = pet.fit
    worn.suits(fit)
    when (worn.around) {
        parasol -> parasol(m, fit.shade)
        blossom -> meadow(m, fit.wide)
        else -> Unit
    }
}

internal fun Pen.lying(pet: Pet, m: Mood) {
    val fit = pet.fit
    worn.suits(fit)
    when (worn.seat) {
        cushion -> cushion(m, fit.wide)
        rug -> rug(m, fit.wide)
        driftwood -> driftwood(m, fit.wide)
        else -> Unit
    }
}

internal fun Pen.scattered(pet: Pet, m: Mood) {
    val fit = pet.fit
    worn.suits(fit)
    when (worn.around) {
        lights -> lights(m, fit.wide)
        leaves -> fallen(m, fit.wide)
        else -> Unit
    }
}

private val Pen.cloth get() = if (worn.pale) snow else w1
private val Pen.fold get() = if (worn.pale) fur else w0
private val Pen.stripe get() = if (worn.pale) w0 else snow

/** What is on a head whose top is at [x] and [top] and that is [wide] there. Its ears are as high as [ears]. */
internal fun Pen.head(m: Mood, x: Float, top: Float, ears: Float, wide: Float, tilt: Float = 0f) {
    val thing = worn.head ?: return
    val s = wide / 20f
    save(); shift(x, top); turn(tilt); grow(s, s)
    when (thing) {
        beanie -> {
            begin(); move(-9.4f, 3f); curve(-10f, -7.4f, 10f, -7.4f, 9.4f, 3f); close(); down(cloth, fold, -5f, 4f)
            for (i in 0 until 3) { val k = i - 1f; begin(); move(k * 5.6f, 1.6f); quad(k * 5.2f, -2.8f, k * 1.8f, -4.4f); stroke(fold, 0.9f, 0.7f) }
            begin(); box(-10.4f, 0.8f, 20.8f, 4.2f, 2f); fill(stripe)
            for (i in 0 until 7) line(-7.8f + 2.6f * i, 1.8f, -7.8f + 2.6f * i, 4f, tint(stripe, coal, 0.22f), 0.7f)
            dot(0.4f * sin(m.t * 2f), -6f, 2.8f, stripe); dot(-0.7f, -6.7f, 1f, tint(stripe, cloth, 0.3f))
        }
        strawhat -> {
            begin(); oval(0f, 1.8f, 14f, 3f); down(tint(furHi, crest, 0.35f), tint(fur, w0, 0.18f), -1f, 5f); begin(); move(-7.4f, 1.8f); curve(-7.4f, -6.8f, 7.4f, -6.8f, 7.4f, 1.8f); quad(0f, 3.8f, -7.4f, 1.8f); close(); down(tint(snow, crest, 0.35f), tint(furHi, w0, 0.12f), -5f, 2f)
            begin(); move(-7.5f, -0.6f); quad(0f, 1.6f, 7.5f, -0.6f); to(7.4f, 1.8f); quad(0f, 3.8f, -7.4f, 1.8f); close(); fill(if (worn.pale) deep else w0)
            for (i in 0 until 2) { begin(); move(-5.8f + i, -2.2f - 1.5f * i); quad(0f, -0.8f - 1.5f * i, 5.8f - i, -2.2f - 1.5f * i); stroke(furLo, 0.5f, 0.6f) }
        }
        paperhat -> {
            begin(); move(-8.6f, 1f); to(0f, -8.4f); to(0f, 1f); close(); fill(snow); begin(); move(8.6f, 1f); to(0f, -8.4f); to(0f, 1f); close(); fill(furHi)
            begin(); move(-11f, 3.8f); to(-8.6f, -0.6f); to(8.6f, -0.6f); to(11f, 3.8f); close(); fill(tint(snow, fur, 0.55f)); line(-8.6f, -0.6f, 8.6f, -0.6f, furLo, 0.5f, 0.8f)
            for (i in 0 until 3) line(-5.4f + 0.4f * i, 0.8f + 0.9f * i, 5.6f - 2f * (i % 2), 0.8f + 0.9f * i, furLo, 0.45f, 0.8f)
        }
        else -> {
            val low = (ears - top) / s
            begin(); move(-10.6f, low); curve(-11.4f, -5.4f, 11.4f, -5.4f, 10.6f, low); stroke(coal, 2.7f); begin(); move(-10.6f, low); curve(-11.4f, -5.4f, 11.4f, -5.4f, 10.6f, low); stroke(rim, 1.5f)
            for (i in 0 until 2) { val k = i * 2f - 1f; pill(k * 10.9f, low + 0.6f, 5.4f, 8.8f, coal); pill(k * 11.8f, low + 0.6f, 3.6f, 7.4f, if (worn.pale) snow else w1); dot(k * 12f, low + 0.6f, 0.9f, crest) }
        }
    }
    restore()
}

/** Round glasses before eyes that are [gap] from the middle, or one glass for a pet seen from the side. */
internal fun Pen.lens(m: Mood, x: Float, y: Float, gap: Float, size: Float) {
    if (!worn.eyes) return
    for (r in 0 until 2) {
        val color = if (r == 0) coal else snow
        val wide = size * pick(r == 0, 0.62f, 0.32f)
        begin()
        if (gap > 0f) { oval(x - gap, y, size, size); oval(x + gap, y, size, size) } else oval(x, y, size, size)
        if (r == 0) fill(crest, 0.16f)
        stroke(color, wide)
        if (gap > size) line(x - gap + size, y - size * 0.2f, x + gap - size, y - size * 0.2f, color, wide)
        if (gap <= 0f) line(x + size, y - size * 0.1f, x + size * 2.1f, y - size * 0.4f, color, wide)
    }
}

/** What is round a neck that is [wide] and has its front at [x] and [y]. */
internal fun Pen.neck(m: Mood, x: Float, y: Float, wide: Float, tilt: Float = 0f) {
    if (worn.neck == null && worn.back == cape) {
        save(); shift(x, y); turn(tilt); begin(); move(-wide * 0.5f, -2.4f); quad(0f, 2.6f, wide * 0.5f, -2.4f); curve(wide * 0.62f, 0f, wide * 0.56f, 2.4f, wide * 0.44f, 3f); quad(0f, 7f, -wide * 0.44f, 3f); curve(-wide * 0.56f, 2.4f, -wide * 0.62f, 0f, -wide * 0.5f, -2.4f); close(); down(cloth, fold, -2f, 7f)
        dot(0f, 2.6f, 1.7f, stripe); restore()
    }
    val thing = worn.neck ?: return
    val s = wide / 20f
    val sway = 0.08f * sin(m.t * 1.6f) + 0.5f * m.start + 0.12f * m.glad * sin(m.t * 9f)
    save(); shift(x, y); turn(tilt)
    when (thing) {
        scarf -> {
            grow(s, max(s, 0.5f))
            // Its loose end hangs from the side that is lower, and flies behind a pet that runs.
            save(); shift(pick(tilt < -0.4f, -5.4f, 5.4f), 1.6f); turn(-0.16f - tilt + sway + 0.9f * m.wind); begin(); box(-3f, 0f, 6f, 11f, 1.2f); down(cloth, fold, 0f, 11f); line(-2.6f, 6f, 2.6f, 6f, stripe, 1.5f); line(-2.6f, 8.4f, 2.6f, 8.4f, stripe, 1.5f)
            for (i in 0 until 3) line(-1.9f + 1.9f * i, 11f, -1.9f + 1.9f * i, 12.8f, fold, 1f)
            restore()
            begin(); move(-10.6f, -3f); quad(0f, 2f, 10.6f, -3f); curve(12.4f, -1f, 12f, 2.4f, 10f, 3f); quad(0f, 7.6f, -10f, 3f); curve(-12f, 2.4f, -12.4f, -1f, -10.6f, -3f); close(); down(cloth, fold, -3f, 7f)
            for (i in 0 until 3) { val k = i - 1.4f; line(k * 6.4f - 0.8f, -0.8f + 1.3f - 0.9f * abs(k), k * 6.4f + 0.6f, 4.4f - 0.9f * abs(k), stripe, 1.5f) }
        }
        bell -> {
            val e = max(s, 0.52f)
            begin(); move(-10f * s, -1.8f); quad(0f, 3f, 10f * s, -1.8f); stroke(if (worn.pale) deep else w0, 2.4f * e + 0.5f)
            shift(0f, 0.6f); turn(sway * 1.6f); grow(e, e); dot(0f, 4.6f, 4f, coal); begin(); oval(0f, 4.4f, 3.7f, 3.7f); ball(snow, fur, -1.2f, 3f, 5.6f); line(-2.3f, 5.6f, 2.3f, 5.6f, pupil, 0.9f); dot(0f, 5.8f, 1f, pupil)
        }
        else -> {
            val e = max(s, 0.52f)
            grow(e, e); turn(sway * 0.4f)
            for (i in 0 until 2) { val k = i * 2f - 1f; begin(); move(0f, 1.6f); quad(k * 4f, -2.8f, k * 7.6f, -2.6f); quad(k * 8.8f, 1.8f, k * 7.6f, 6.2f); quad(k * 4f, 6f, 0f, 1.8f); close(); down(cloth, fold, -3f, 6f); line(k * 2.4f, 1.6f, k * 5.2f, 0.7f, fold, 0.7f) }
            pill(0f, 1.8f, 3.6f, 4.6f, if (worn.pale) w0 else snow)
        }
    }
    restore()
}

/** A bag at [x] and [y] on a strap that goes to [to] and [up], or a lantern on a stick that is fixed there. */
internal fun Pen.back(m: Mood, x: Float, y: Float, to: Float, up: Float, size: Float = 1f) {
    if (worn.back == satchel) {
        line(x - 2f * size, y - 3f * size, to, up, coal, 2f * size); line(x - 2f * size, y - 3f * size, to, up, if (worn.pale) furHi else w0, 1.2f * size)
        save(); shift(x, y); turn(0.05f * sin(m.t * 1.6f) + 0.2f * m.start); grow(size, size)
        begin(); box(-5.8f, -4.8f, 11.6f, 10.4f, 2.8f); fill(coal); begin(); box(-5.2f, -4.2f, 10.4f, 9.2f, 2.4f); down(cloth, fold, -4f, 5f); begin(); move(-5.2f, -2.4f); quad(-5f, -4.2f, -3f, -4.2f); to(3f, -4.2f); quad(5f, -4.2f, 5.2f, -2.4f); quad(4f, 2.2f, 0f, 2.2f); quad(-4f, 2.2f, -5.2f, -2.4f); close(); fill(tint(fold, deep, 0.25f)); dot(0f, 1.6f, 1.2f, stripe)
        restore()
    } else if (worn.back == lantern) {
        val c = tint(w1, call, m.ask)
        val hang = 0.9f * sin(m.t * 1.5f) + 3f * m.start + 1.2f * m.glad * sin(m.t * 8f)
        line(to, up, x + 6f * size, y - 11f * size, furLo, 1.5f * size)
        save(); shift(x + 6f * size, y - 11f * size); grow(size, size); line(0f, 0f, hang * 0.6f, 2.6f, furLo, 0.8f); glow(hang, 6.6f, 11f, c, 0.6f * (0.45f + 0.55f * dark)); begin(); box(hang - 3f, 2.6f, 6f, 8f, 1.8f); fill(tint(sheet, c, 0.4f)); dot(hang, 7f, 1.9f, tint(c, crest, 0.6f)); begin(); box(hang - 3.7f, 1.8f, 7.4f, 1.8f, 0.8f); box(hang - 3.7f, 9.8f, 7.4f, 1.8f, 0.8f); fill(rim); restore()
    }
}

/** A cape that hangs from [x] and [y], drawn before the body it lies on. */
internal fun Pen.cape(m: Mood, x: Float, y: Float, wide: Float, long: Float) {
    if (worn.back != cape) return
    val a = 0.9f * sin(m.t * 1.4f) + 3f * m.hop + 2f * m.start
    begin(); move(x - wide * 0.5f, y); curve(x - wide * 0.72f, y + long * 0.3f, x - wide * 0.82f - a, y + long * 0.7f, x - wide * 0.86f - a, y + long)
    for (i in 0 until 4) { val x0 = x - wide * 0.86f - a + (wide * 1.72f + 2f * a) * (i + 1) / 4f; val half = (wide * 1.72f + 2f * a) / 8f; quad(x0 - half, y + long - 2.6f, x0, y + long) }
    curve(x + wide * 0.82f + a, y + long * 0.7f, x + wide * 0.72f, y + long * 0.3f, x + wide * 0.5f, y); quad(x, y - 2.4f, x - wide * 0.5f, y); close(); down(cloth, fold, y, y + long)
}

/** Comes and goes with the pet. */
private fun here(m: Mood) = clamp((m.out - 0.6f) * 3f)

internal fun Pen.cushion(m: Mood, wide: Float) {
    val a = here(m)
    val w = wide + 1.5f
    val soft = 0.3f * sin(m.t * 1.6f) + 1.4f * m.hop
    begin(); move(-w, -2.8f); curve(-w * 0.5f, -3.6f - soft, w * 0.5f, -3.6f - soft, w, -2.8f); curve(w + 2.6f, 0f, w + 2.6f, 3f, w, 5.6f); curve(w * 0.5f, 6.8f, -w * 0.5f, 6.8f, -w, 5.6f); curve(-w - 2.6f, 3f, -w - 2.6f, 0f, -w, -2.8f); close(); down(cloth, fold, -3f, 7f, a)
    begin(); move(-w - 1.2f, 1.6f); curve(-w * 0.5f, 3f, w * 0.5f, 3f, w + 1.2f, 1.6f); stroke(stripe, 1.1f, 0.85f * a)
    for (i in 0 until 4) { val k = pick(i < 2, -1f, 1f); dot(k * (w + 0.8f), pick(i % 2 == 0, -2.8f, 5.6f), 1.4f, stripe, a) }
}

internal fun Pen.rug(m: Mood, wide: Float) {
    val a = here(m)
    val w = wide + 1f
    val sway = 0.5f * sin(m.t * 1.2f) + 0.8f * m.hop
    for (i in 0..8) { val x = -w + 0.8f + (2f * w - 1.6f) * i / 8f; line(x, 8f, x + sway * 0.6f, 11f, fold, 0.9f, a) }
    begin(); move(-w, -1.4f); to(w, -1.4f); quad(w + 0.4f, 4f, w + sway * 0.4f, 9f); quad(0f, 9.8f, -w + sway * 0.4f, 9f); quad(-w - 0.4f, 4f, -w, -1.4f); close(); down(cloth, fold, -1f, 9f, a)
    line(-w + 1f, 1.4f, w - 1f, 1.4f, stripe, 1.1f, a); line(-w + 1f, 7.4f, w - 1f, 7.4f, stripe, 1.1f, a)
    begin()
    val n = (w / 2.6f).toInt()
    for (i in 0..n * 2) { val x = -w + 1.8f + (2f * w - 3.6f) * i / (n * 2f); val y = pick(i % 2 == 0, 5.8f, 3.2f); if (i == 0) move(x, y) else to(x, y) }
    stroke(stripe, 1.1f, a)
}

internal fun Pen.driftwood(m: Mood, wide: Float) {
    val a = here(m)
    val w = wide + 4f
    begin(); move(-w, -1.6f); curve(-w * 0.4f, -3.4f, w * 0.3f, -1f, w - 1f, -2.4f); curve(w + 2.6f, -1f, w + 2.2f, 3.4f, w - 0.6f, 4.6f); curve(w * 0.3f, 3.8f, -w * 0.4f, 6.4f, -w, 4.4f); close(); down(fur, rim, -3f, 6f, a)
    begin(); oval(-w, 1.4f, 1.9f, 3.1f); fill(furHi, a); begin(); oval(-w, 1.4f, 0.9f, 1.6f); stroke(furLo, 0.7f, a)
    for (i in 0 until 3) { begin(); move(-w * 0.72f + i * w * 0.46f, 0.2f + 1.3f * (i % 2)); quad(-w * 0.4f + i * w * 0.46f, 1.4f + 1.3f * (i % 2), -w * 0.18f + i * w * 0.46f, 0.6f + 1.4f * (i % 2)); stroke(furDeep, 0.8f, 0.8f * a) }
    line(w - 3f, -1.8f, w + 0.4f, -6.4f, furLo, 1.7f, a); leaf(w + 0.4f, -6f, 5.4f * a, 2f, 0.5f + 0.08f * sin(m.t * 1.5f), w1, w0)
}

/** Small lamps on a line along the edge. */
internal fun Pen.lights(m: Mood, wide: Float) {
    val a = here(m)
    val w = wide + 6f
    val dim = 1f - 0.45f * clamp(m.sleep)
    begin(); move(-w, -0.4f)
    for (i in 0 until 4) { val x = -w + w * 0.5f * i; quad(x + w * 0.25f, 6.6f, x + w * 0.5f, -0.2f) }
    stroke(rim, 1f, a)
    for (i in 0 until 8) {
        val q = (i % 2) * 0.4f + 0.3f
        val x = -w + w * 0.5f * (i / 2 + q)
        val y = 13.4f * q * (1f - q) + 0.8f
        val c = pick(i % 3 == 0, w1, pick(i % 3 == 1, crest, w2))
        glow(x, y + 1.4f, 7f, c, 0.55f * a * dim * (0.4f + 0.6f * dark) * (0.8f + 0.2f * sin(m.t * 2f + i * 1.9f)))
        pill(x, y - 0.4f, 1.6f, 1.6f, rim, a); begin(); oval(x, y + 1.8f, 1.5f, 2f); fill(tint(c, crest, 0.25f * dim), a)
    }
}

/** Leaves that have come down, and one that still falls. */
private fun Pen.fallen(m: Mood, wide: Float) {
    val a = here(m)
    for (i in 0 until 6) {
        val k = pick(i < 3, -1f, 1f)
        val n = i % 3
        val x = k * (wide - 3f + 4.6f * n)
        val stir = 0.12f * sin(m.t * 1.3f + i * 2f) + 0.8f * m.start
        leaf(x, 1.6f - 0.8f * (n % 2), (8.4f - 1.3f * n) * a, 3f, k * (1.1f - 0.5f * (n % 2)) + stir, tint(pick(n == 1, w2, w1), crest, 0.15f), pick(n == 1, w0, tint(w0, deep, 0.3f)))
    }
    val q = part(m.t * 0.16f)
    leaf(wide * 0.9f - 9f * q + 4f * sin(q * 9f), -30f * (1f - q), 6f * a, 2.2f, 1.2f * sin(q * 9f + 1f), w1, w0, sin(q * Pi))
}

/** Grass and flowers to both sides. */
private fun Pen.meadow(m: Mood, wide: Float) {
    save(); shift(0f, (1f - m.out) * 20f)
    for (i in 0 until 10) {
        val k = pick(i < 5, -1f, 1f)
        val n = i % 5
        val x = k * (wide - 2f + 2.5f * n)
        val high = 6f + 7f * hash(i + 31f)
        val sway = (0.8f * sin(m.t * 1.3f + i) + 1.4f * m.start) * high * 0.1f + k * 1.4f
        if (n % 2 == 0) {
            begin(); move(x, 1f); quad(x, -high * 0.6f, x + sway, -high); stroke(w0, 1.1f)
            bloom(x + sway, -high, 3.4f - 0.25f * n, i * 0.7f, if (n == 2) tint(w2, crest, 0.45f) else snow, if (n == 2) snow else w0)
        } else taper(x, 1f, 0f, -high * 0.5f, sway * 1.4f, -high * 0.8f, 2f, pick(n == 1, w1, w0))
    }
    restore()
}

/** A large leaf on its stem that keeps the sun and the rain off. */
internal fun Pen.parasol(m: Mood, x: Float) {
    save(); shift(x, (1f - m.out) * 44f); turn(0.03f * sin(m.t * 1.1f) + 0.12f * m.start)
    begin(); move(0f, 1f); quad(2.6f, -18f, -1f, -34f); stroke(w0, 1.8f)
    save(); shift(-1f, -34f); turn(-0.2f)
    begin(); move(-19f, 5.4f); curve(-16f, -5f, -5f, -8f, 1f, -7f); curve(9f, -7f, 15f, -1.6f, 17f, 5.8f); quad(12f, 3f, 8f, 4.8f); quad(3f, 1.8f, -1.6f, 4.4f); quad(-6f, 1.8f, -10.4f, 4.6f); quad(-14.6f, 3f, -19f, 5.4f); close(); down(tint(w1, crest, 0.2f), w0, -7f, 6f)
    for (i in 0 until 5) { val k = i - 2f; begin(); move(0f, -6.6f); quad(k * 5f, -4.6f, k * 7f, 2.6f); stroke(tint(w0, deep, 0.35f), 0.8f, 0.8f) }
    restore(); restore()
}
