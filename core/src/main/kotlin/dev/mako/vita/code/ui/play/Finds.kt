package dev.mako.vita.code.ui.play

import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.nativeCanvas
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.WearId
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// The small things a pet brings home, 32 units wide and high around their middle. They lie still, so each is drawn once.

/** Something the pet brought home. One that is not [found] yet is only its shape. */
@Composable
fun FindPicture(find: FindId, modifier: Modifier = Modifier, found: Boolean = true) = Still(modifier, 34f, found) { find(find.key) }

/** Something to wear, without anybody in it. One that is not [there] yet is only its shape. */
@Composable
fun WearPicture(wear: WearId, modifier: Modifier = Modifier, there: Boolean = true) = Still(modifier, 34f, there) { alone(wear) }

@Composable
private fun Still(modifier: Modifier, wide: Float, known: Boolean, draw: Pen.() -> Unit) {
    val shades = rememberShades()
    val pen = remember { Pen() }
    val shape = remember(shades) { android.graphics.Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(shades.faint or (0xFF shl 24), android.graphics.PorterDuff.Mode.SRC_IN); alpha = 90 } }
    Spacer(modifier.drawBehind {
        val canvas = drawContext.canvas.nativeCanvas
        val layer = if (known) null else canvas.saveLayer(0f, 0f, size.width, size.height, shape)
        pen.at(canvas, shades, size.width / 2f, size.height / 2f, min(size.width, size.height) / wide) { draw() }
        if (layer != null) canvas.restoreToCount(layer)
    })
}

/** So high and wide is something found on the edge. */
const val FindHigh = 20f

/** One that lies on the edge with its foot at [x]. */
internal fun Pen.lies(find: FindId, x: Float) {
    save(); shift(x, 0f); grow(FindHigh / 34f, FindHigh / 34f); shift(0f, -foot(find.key)); find(find.key); restore()
}

/** How far below the middle of its picture it ends. `SceneTest` measures that. */
internal fun foot(key: String): Float = when (key) {
    "mapleseed" -> 9.4f
    "pebble" -> 9.8f
    "seaglass" -> 10.2f
    "bark", "bottle" -> 10.6f
    "star" -> 11f
    "echo" -> 11.4f
    "teaspoon", "thimble", "cork", "hailstone", "pearl" -> 11.9f
    "amber", "rope", "ripple", "feather" -> 12.4f
    "moon", "bolt" -> 12.8f
    else -> 14f
}

private val All = Fit(0f, 0f, false, Thing.entries.toSet())
private val Rest = Mood().apply { rise = 1f; settle() }

internal fun Pen.alone(wear: WearId) {
    val thing = Thing.entries.find { it.name == wear.key } ?: return
    worn.takes(Look(0, setOf(wear)))
    worn.suits(All)
    save()
    when (thing) {
        Thing.beanie, Thing.strawhat, Thing.paperhat -> { shift(0f, 2.5f); head(Rest, 0f, 0f, 0f, 24f) }
        Thing.headphones -> { shift(0f, -5f); head(Rest, 0f, 0f, 9f, 24f) }
        Thing.glasses -> lens(Rest, 0f, 0f, 7f, 5.8f)
        Thing.scarf -> { shift(-1f, -6f); neck(Rest, 0f, 0f, 24f) }
        Thing.bell -> { shift(0f, -6f); neck(Rest, 0f, 0f, 27f) }
        Thing.bowtie -> { shift(0f, -3f); neck(Rest, 0f, 0f, 32f) }
        Thing.satchel -> { begin(); move(-8f, -1f); curve(-7f, -17f, 7f, -17f, 8f, -1f); stroke(w0, 2f); back(Rest, 0f, 4f, -2f, 2f, 1.8f) }
        Thing.lantern -> back(Rest, -11.4f, 8.4f, 0f, -15f, 1.9f)
        Thing.cape -> { cape(Rest, 0f, -11f, 15f, 23f); neck(Rest, 0f, -11f, 15f) }
        Thing.cushion -> { shift(0f, -2f); cushion(Rest, 12.6f) }
        Thing.rug -> { shift(0f, -4.4f); rug(Rest, 13.4f) }
        Thing.driftwood -> { shift(0f, 1f); driftwood(Rest, 9.6f) }
        Thing.blossom -> {
            line(0f, 14f, 0f, -2f, w0, 1.6f); leaf(0f, 10f, 10f, 3.4f, 1f, w1, w0); leaf(0f, 12f, 9f, 3.2f, -1f, w1, w0)
            bloom(0f, -5f, 9.4f, -0.3f, snow, w0)
        }
        Thing.parasol -> { grow(0.76f, 0.76f); shift(0f, 20f); parasol(Rest, 0f) }
        Thing.leaves -> { leaf(-1f, 12f, 21f, 7.4f, -0.5f, tint(w1, crest, 0.15f), w0); leaf(1f, 13f, 16f, 6f, 0.75f, w2, tint(w0, deep, 0.25f)); leaf(-2f, 13f, 9f, 3.6f, -1.5f, w1, w0) }
        Thing.lights -> { shift(0f, -3f); lights(Rest, 9.4f) }
    }
    restore()
}

/** Light that falls on something from the left. */
private fun Pen.gleam(x: Float, y: Float, u: Float, v: Float, bend: Float, wide: Float = 1.4f, alpha: Float = 0.7f) {
    begin(); move(x, y); quad((x + u) / 2f - bend, (y + v) / 2f - bend, u, v); stroke(snow, wide, alpha)
}

private inline fun Pen.turned(angle: Float, draw: Pen.() -> Unit) { save(); turn(angle); draw(); restore() }

internal fun Pen.find(key: String) {
    when (key) {
        "thread" -> {
            glow(0f, 0f, 16f, w1, 0.35f)
            for (i in 0 until 5) {
                begin()
                for (j in 0..60) { val a = j / 60f * 2f * Pi; val r = 9.4f + 2.2f * sin(a * 3f + i * 0.5f) - i * 0.8f; val x = r * cos(a) * 1.18f; val y = r * sin(a + 0.5f * sin(a)) * 0.92f; if (j == 0) move(x, y) else to(x, y) }
                stroke(tint(pick(i % 2 == 0, w1, w2), crest, 0.18f * i), 1.5f - 0.12f * i, 0.95f - 0.1f * i)
            }
            begin(); move(9f, 4f); curve(13f, 8f, 9f, 13f, 14f, 13.6f); stroke(crest, 1.4f)
        }
        "foam" -> {
            for (i in 0 until 8) {
                val x = floatArrayOf(-10.4f, 10.8f, -5.6f, 6.4f, 0.4f, -8f, 3.6f, 11f)[i]
                val y = floatArrayOf(3.8f, 4.2f, -1.4f, 0f, 3.4f, -7f, -8.4f, -4.4f)[i]
                val r = floatArrayOf(4.4f, 3.8f, 5.4f, 5f, 4.4f, 2.4f, 3f, 1.6f)[i]
                begin(); oval(x, y, r, r); ball(snow, tint(fur, w2, 0.3f), x - r * 0.3f, y - r * 0.4f, r * 1.8f); stroke(tint(rim, w1, 0.35f), 0.7f, 0.8f); begin(); move(x - r * 0.62f, y - r * 0.06f); quad(x - r * 0.56f, y - r * 0.56f, x - r * 0.06f, y - r * 0.62f); stroke(snow, 0.9f)
            }
            begin(); move(-15f, 9f); for (i in 0..12) to(-15f + 2.5f * i, 9f + 1.1f * sin(i * 1.3f)); stroke(w1, 1.8f)
            begin(); move(-10f, 12.4f); for (i in 0..8) to(-10f + 2.5f * i, 12.4f + 0.9f * sin(i * 1.3f + 1f)); stroke(w2, 1.4f, 0.8f)
        }
        "echo" -> {
            for (i in 0 until 4) {
                val r = 7.4f + 4.8f * i
                begin(); for (j in 0..16) { val a = mix(-0.68f, 0.68f, j / 16f); val x = -13f + r * cos(a); val y = r * sin(a); if (j == 0) move(x, y) else to(x, y) }
                stroke(tint(w1, w2, i / 3f), 2.7f - 0.4f * i, 1f - 0.2f * i)
            }
            glow(-11f, 0f, 9f, w1, 0.5f); begin(); oval(-11f, 0f, 3.6f, 3.6f); ball(crest, w1, -12f, -1.4f, 5f)
        }
        "ripple" -> {
            for (i in 0 until 4) { begin(); oval(0f, 7f, 14.6f - 3.7f * i, 6.2f - 1.6f * i); stroke(tint(w2, w1, i / 3f), 1.7f, 0.45f + 0.18f * i) }
            begin(); move(0f, -14f); curve(1.6f, -8f, 5.4f, -5.6f, 5.4f, -1.6f); curve(5.4f, 1.6f, 3f, 3.6f, 0f, 3.6f); curve(-3f, 3.6f, -5.4f, 1.6f, -5.4f, -1.6f); curve(-5.4f, -5.6f, -1.6f, -8f, 0f, -14f); close(); down(tint(w1, crest, 0.5f), w0, -13f, 4f)
            gleam(-3f, -2.4f, -0.6f, 1.6f, -0.6f)
        }
        "bottle" -> turned(-0.5f) {
            begin(); box(-13f, -6.4f, 19.6f, 12.8f, 4.6f); move(6f, -4f); quad(8.4f, -3f, 9.4f, -2.6f); to(13f, -2.6f); to(13f, 2.6f); to(9.4f, 2.6f); quad(8.4f, 3f, 6f, 4f); close(); down(tint(w1, crest, 0.25f), w0, -6f, 6f, 0.62f)
            begin(); box(-9f, -3.2f, 12.4f, 6.4f, 1.2f); down(snow, fur, -3f, 3f); for (i in 0 until 2) line(-7f, -1f + 2f * i, 0.8f - 2f * i, -1f + 2f * i, furLo, 0.7f); begin(); oval(3.4f, 0f, 1.3f, 3.2f); fill(furHi); stroke(furLo, 0.5f); pill(-3f, 0f, 1.8f, 6.8f, w0)
            begin(); box(-13f, -6.4f, 19.6f, 12.8f, 4.6f); stroke(tint(w1, crest, 0.4f), 1f, 0.9f); begin(); box(10.4f, -3.4f, 2.2f, 6.8f, 1f); fill(w1); begin(); box(12.2f, -2.2f, 3.8f, 4.4f, 1f); fill(rim); gleam(-10.4f, -4.4f, 2f, -4.6f, 0.1f, 1.2f)
        }
        "bubble" -> {
            glow(-1f, 1f, 16f, w2, 0.22f); begin(); oval(-2f, 1.6f, 11.6f, 11.6f); ball(tint(sheet, w1, 0.12f), tint(w1, w2, 0.5f), -4f, 0f, 15f, 0.5f); stroke(tint(w1, crest, 0.5f), 1.2f)
            gleam(-10f, -0.6f, -4.4f, -7.4f, 1.6f, 1.9f, 0.9f); begin(); move(4f, 9.4f); quad(7f, 7f, 7.6f, 3.4f); stroke(w2, 1.3f, 0.9f); dot(-9.4f, 3f, 0.9f, snow, 0.85f)
            begin(); oval(11f, -9.6f, 4f, 4f); fill(tint(w1, w2, 0.5f), 0.4f); stroke(tint(w1, crest, 0.5f), 1f); dot(9.8f, -10.8f, 0.9f, snow); begin(); oval(4.6f, -13.6f, 1.6f, 1.6f); stroke(w2, 0.8f)
        }
        "glow" -> {
            glow(0f, 0f, 17f, w1, 0.8f)
            // A jar with some of it.
            begin(); box(-9.4f, -8f, 18.8f, 22f, 5.6f); down(tint(sheet, w1, 0.25f), tint(w1, w0, 0.4f), -8f, 14f, 0.75f); save(); clip()
            for (i in 0 until 3) { begin(); move(-11f, 6.4f - 3f * i); curve(-4f, 0.4f - 3f * i, 3f, 12f - 3.4f * i, 11f, 5f - 3f * i); stroke(tint(pick(i == 1, w2, w1), crest, 0.4f), 2f - 0.4f * i, 0.95f) }
            glow(0f, 3f, 10f, crest, 0.8f); restore(); for (i in 0 until 4) dot(-5.4f + 3.8f * i, 1.4f - 5f * (i % 2), 1.5f - 0.2f * i, crest)
            begin(); box(-9.4f, -8f, 18.8f, 22f, 5.6f); stroke(tint(w1, crest, 0.5f), 1.1f, 0.9f); begin(); box(-7.6f, -12.4f, 15.2f, 5f, 1.8f); down(furHi, furLo, -12f, -7f); line(-5.4f, -9.8f, 5.4f, -9.8f, rim, 0.8f); gleam(-6.8f, 6.4f, -6.4f, -3f, 0.4f, 1.6f, 0.8f)
        }
        "tide" -> {
            begin(); move(-15f, 10.6f); curve(-11f, 9f, -9.6f, -1f, -4.6f, -7f); curve(0f, -12.6f, 8.6f, -13f, 12f, -7f); curve(14.4f, -2.4f, 11f, 2f, 7f, 1f); curve(4.4f, 0.2f, 4.4f, -3f, 6.6f, -3.6f); curve(1.6f, -5f, -1f, 0f, 0.6f, 4.4f); curve(2.4f, 9f, 8f, 10.6f, 15f, 10.6f); close(); down(w1, w0, -12f, 10f)
            for (i in 0 until 3) { begin(); move(-11f + 2.6f * i, 9.6f); curve(-7.6f + 2.4f * i, 5f, -6.6f + 2.2f * i, -1f + i, -1.6f + 1.4f * i, -6f + 1.6f * i); stroke(tint(crest, w2, 0.3f * i), 1.1f, 0.9f) }
            for (i in 0 until 4) dot(12.6f - 2.6f * i, -8.6f - 2f * (i % 3), 1.8f - 0.25f * i, snow); dot(9.4f, 1.4f, 1.7f, snow); dot(12f, 0f, 1.4f, snow)
            line(-15f, 13f, 15f, 13f, w2, 1.6f, 0.8f)
        }
        "seaglass" -> {
            begin(); move(-10.6f, -3.6f); curve(-9.6f, -11f, -1f, -12.6f, 4f, -10f); curve(10.6f, -7f, 13.8f, -0.4f, 11f, 5f); curve(8f, 10.6f, -0.6f, 11.4f, -6f, 9f); curve(-12f, 6f, -11.6f, 1f, -10.6f, -3.6f); close(); down(tint(w1, snow, 0.45f), tint(w2, w0, 0.4f), -11f, 10f, 0.92f)
            begin(); move(-7f, -2f); curve(-6f, -7.6f, -0.4f, -8.6f, 3.4f, -6.6f); curve(8f, -4f, 10f, 0f, 8.4f, 3.6f); curve(6f, 7.4f, 0f, 8f, -3.6f, 6.4f); curve(-7.6f, 4.4f, -7.6f, 1f, -7f, -2f); close(); down(tint(w2, crest, 0.35f), w1, -8f, 8f, 0.55f)
            gleam(-8.2f, -4.6f, -0.6f, -9.4f, 1.4f, 1.7f, 0.85f); dot(6.4f, 5f, 0.7f, snow, 0.8f); dot(3.8f, 6.8f, 0.5f, snow, 0.8f)
        }
        "whelk" -> turned(0.5f) {
            begin(); move(0f, -15f); curve(3f, -9f, 9.4f, -5f, 8.8f, 2f); curve(8.4f, 8f, 3f, 10f, 0.6f, 15f); curve(-3f, 11f, -9.6f, 7f, -8.6f, 0f); curve(-8f, -5f, -3f, -9f, 0f, -15f); close(); down(snow, fur, -14f, 13f)
            for (i in 0 until 4) { val y = -10.6f + 3.7f * i; val half = 2.4f + 1.9f * i; begin(); move(-half, y + 1.4f); quad(0f, y + 3.6f, half, y - 1.4f); stroke(tint(w0, fur, 0.2f), 1.5f) }
            begin(); move(6f, 2.4f); curve(1f, 1.6f, -2f, 6f, 0.8f, 12.6f); curve(4f, 9f, 7.4f, 7f, 6f, 2.4f); close(); across(w0, deep, 0f, 7f); gleam(-5.4f, 1f, -2f, -5f, 0.6f)
        }
        "pebble" -> {
            begin(); move(-13f, 3f); curve(-13.4f, -5f, -5f, -9.6f, 3f, -8.8f); curve(10.6f, -8f, 14.6f, -2f, 13f, 3.4f); curve(11f, 9.6f, 2f, 10.4f, -4f, 9.6f); curve(-9.6f, 9f, -12.8f, 7.4f, -13f, 3f); close(); ball(furLo, furDeep, -4f, -5f, 22f)
            save(); clip(); begin(); move(-4f, -10f); curve(-1f, -3f, 1.4f, 3f, 1f, 11f); stroke(snow, 2.6f); begin(); move(3.4f, -10f); curve(5.4f, -3f, 6.6f, 3f, 6f, 10f); stroke(furHi, 1.1f); restore(); gleam(-9.6f, -1.6f, -4.6f, -6f, 1f, 1.7f, 0.5f)
        }
        "cork" -> turned(0.32f) {
            begin(); move(-8.4f, -8.4f); to(-6.2f, 10f); quad(0f, 13.4f, 6.2f, 10f); to(8.4f, -8.4f); close(); across(tint(furHi, w1, 0.12f), furLo, -8f, 8f); save(); clip()
            for (i in 0 until 16) { val x = -7f + 14f * hash(i + 3f); val y = -4f + 14f * hash(i + 40f); pill(x, y, 1.2f + 1.6f * hash(i + 9f), 0.9f, furDeep, 0.65f, 0.5f - hash(i + 21f)) }
            begin(); move(-8f, 7.4f); quad(0f, 10.8f, 8f, 7.4f); to(7f, 14f); to(-7f, 14f); close(); fill(w0, 0.75f); restore(); begin(); oval(0f, -8.4f, 8.4f, 3.2f); fill(fur); begin(); oval(0f, -8.4f, 5.6f, 1.9f); stroke(furLo, 0.7f, 0.8f); pill(2f, -8.8f, 2.4f, 0.8f, furDeep, 0.7f)
        }
        "rope" -> {
            for (r in 0 until 3) {
                val color = pick(r == 0, coal, pick(r == 1, fur, w0))
                begin(); move(-14.6f, 9f); curve(-6f, 9f, 9f, 6f, 9f, -2.4f); curve(9f, -11.6f, -9f, -11.6f, -9f, -2.4f); curve(-9f, 6f, 6f, 9f, 14.6f, 9f)
                if (r < 2) stroke(color, pick(r == 0, 6f, 4.6f))
            }
            for (i in 0..34) {
                val q = i / 34f
                val side = pick(q < 0.5f, 1f, -1f)
                val s = if (q < 0.5f) q * 2f else (1f - q) * 2f
                val part = s * 1.6f
                val x: Float
                val y: Float
                if (part < 1f) { val u = 1f - part; x = (u * u * u * -14.6f + 3 * u * u * part * -6f + 3 * u * part * part * 9f + part * part * part * 9f) * side; y = u * u * u * 9f + 3 * u * u * part * 9f + 3 * u * part * part * 6f - part * part * part * 2.4f }
                else { val v = (part - 1f) / 1.2f; val u = 1f - v; x = (u * u * u * 9f + 3 * u * u * v * 9f - 3 * u * v * v * 9f - v * v * v * 9f) * side; y = -(u * u * u * 2.4f + 3 * u * u * v * 11.6f + 3 * u * v * v * 11.6f + v * v * v * 2.4f) }
                line(x - 1.1f, y + 1.3f, x + 1.1f, y - 1.3f, tint(fur, coal, 0.45f), 0.9f)
            }
            for (i in 0 until 2) { val k = i * 2f - 1f; pill(k * 13f, 9f, 2.4f, 6.4f, w1) }
        }
        "sanddollar" -> {
            begin(); oval(0f, 0.6f, 13.2f, 12.8f); fill(fur); begin(); oval(0f, 0f, 13f, 12.4f); ball(snow, furHi, -4f, -5f, 20f)
            for (i in 0 until 5) turned(i * 1.2566f) { begin(); move(0f, -1.6f); curve(-3.4f, -4.4f, -2.8f, -9f, 0f, -9.8f); curve(2.8f, -9f, 3.4f, -4.4f, 0f, -1.6f); close(); fill(tint(furHi, w1, 0.3f)); stroke(w0, 1.1f); line(0f, -3.6f, 0f, -8f, w0, 0.6f, 0.7f) }
            dot(0f, 0f, 1.3f, w0); for (i in 0 until 20) { val a = i * 0.31416f; dot(11.4f * cos(a), 10.9f * sin(a), 0.5f, furLo) }
        }
        "pearl" -> {
            begin(); move(0f, 3f); curve(-9f, 3f, -14.4f, -2f, -13.6f, -7f); quad(-11f, -8.4f, -10f, -11f); quad(-6.6f, -10.6f, -5f, -13.2f); quad(-2f, -11.6f, 0f, -14f); quad(2f, -11.6f, 5f, -13.2f); quad(6.6f, -10.6f, 10f, -11f); quad(11f, -8.4f, 13.6f, -7f); curve(14.4f, -2f, 9f, 3f, 0f, 3f); close(); down(w0, tint(w1, crest, 0.3f), -13f, 3f)
            for (i in 0 until 5) { val k = i - 2f; line(k * 1.4f, 2f, k * 4.6f, -9.4f + 0.8f * abs(k), tint(w0, deep, 0.35f), 0.9f, 0.8f) }
            begin(); move(-13.4f, 4.6f); curve(-9f, 14.6f, 9f, 14.6f, 13.4f, 4.6f); quad(0f, 1f, -13.4f, 4.6f); close(); down(tint(w1, crest, 0.2f), tint(w0, deep, 0.3f), 3f, 13f); begin(); move(-11.6f, 4.8f); quad(0f, 9.4f, 11.6f, 4.8f); quad(0f, 2f, -11.6f, 4.8f); close(); fill(deep, 0.8f)
            glow(0f, 2.4f, 10f, crest, 0.55f); begin(); oval(0f, 2.4f, 4.8f, 4.8f); ball(snow, tint(fur, w2, 0.35f), -1.4f, 0.8f, 7f); dot(-1.7f, 0.7f, 1.2f, snow)
        }
        "compass" -> {
            begin(); oval(0f, -13.2f, 2.4f, 2.4f); stroke(furLo, 1.5f); dot(0f, 1.6f, 12.6f, coal); begin(); oval(0f, 1.6f, 12.2f, 12.2f); ball(furHi, furLo, -4f, -4f, 20f); dot(0f, 1.6f, 9.6f, tint(pupil, deep, 0.4f))
            for (i in 0 until 12) { val a = i * 0.5236f; val r = pick(i % 3 == 0, 6.8f, 7.9f); line(r * cos(a), 1.6f + r * sin(a), 8.6f * cos(a), 1.6f + 8.6f * sin(a), pick(i % 3 == 0, crest, furLo), 0.8f) }
            save(); shift(0f, 1.6f); turn(0.62f); begin(); move(0f, -7.6f); to(2f, 0f); to(-2f, 0f); close(); fill(w1); begin(); move(0f, 7.6f); to(2f, 0f); to(-2f, 0f); close(); fill(snow); dot(0f, 0f, 1.1f, coal); restore(); gleam(-7.4f, -1.4f, -2.6f, -6f, 1f, 1.1f, 0.5f)
        }
        "acorn" -> turned(0.3f) {
            begin(); move(-7.6f, -2f); curve(-7.6f, 6f, -3f, 10.4f, 0f, 14f); curve(3f, 10.4f, 7.6f, 6f, 7.6f, -2f); close(); across(tint(w1, crest, 0.2f), w0, -7f, 7f); gleam(-4.8f, 1f, -2.4f, 7.6f, 0.4f, 1.5f, 0.55f)
            begin(); move(0f, -10f); quad(0.4f, -13f, 2.6f, -14.4f); stroke(furDeep, 2f); begin(); move(-9.4f, -1.4f); curve(-10f, -8.4f, -4f, -10.8f, 0f, -10.8f); curve(4f, -10.8f, 10f, -8.4f, 9.4f, -1.4f); quad(0f, 1.4f, -9.4f, -1.4f); close(); down(furLo, furDeep, -11f, 0f)
            for (r in 0 until 3) for (i in 0 until 5 - r) { val x = (i - (4 - r) / 2f) * 3.6f; begin(); move(x - 1.4f, -2.8f - 2.6f * r); quad(x, -1.2f - 2.6f * r, x + 1.4f, -2.8f - 2.6f * r); stroke(fur, 0.8f, 0.8f) }
        }
        "cone" -> turned(-0.24f) {
            line(0f, -13f, 0f, -15f, furDeep, 2f)
            for (r in 0 until 6) {
                val y = 10.6f - 4.2f * r
                val half = floatArrayOf(4f, 7.4f, 9f, 8.6f, 6.8f, 4f)[r]
                val n = pick(r % 2 == 0, 3, 4)
                for (i in 0 until n) { val x = (i - (n - 1) / 2f) * half * 2f / n; val w = half * 1.5f / n + 0.9f; begin(); move(x - w, y - 3.6f); curve(x - w, y + 1.4f, x - w * 0.4f, y + 3f, x, y + 3.6f); curve(x + w * 0.4f, y + 3f, x + w, y + 1.4f, x + w, y - 3.6f); close(); down(tint(furLo, fur, 0.4f), furDeep, y - 3f, y + 4f); stroke(coal, 0.5f, 0.7f); pill(x, y + 1.6f, 1.6f, 1f, w1) }
            }
        }
        "mapleseed" -> turned(Pi) {
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                begin(); move(k * 1.6f, 6f); curve(k * 3f, -3f, k * 8f, -9.6f, k * 14f, -9.4f); curve(k * 16.6f, -4f, k * 12f, 5f, k * 4f, 8.4f); close(); down(tint(w1, crest, pick(i == 0, 0.35f, 0.1f)), w0, -9f, 8f)
                for (j in 0 until 4) { begin(); move(k * 3.4f, 6f); quad(k * (5f + j), 0f + j, k * (12.6f - 0.9f * j), -6.6f + 3f * j); stroke(tint(w0, deep, 0.35f), 0.7f, 0.8f) }
                begin(); oval(k * 3.3f, 7.4f, 3.4f, 2.8f); ball(fur, furDeep, k * 3.3f - 1f, 6f, 4.6f)
            }
            line(0f, 7f, 0f, 14f, furLo, 1.5f)
        }
        "moss" -> {
            begin(); move(-14f, 10f); quad(-12f, 13f, 0f, 13f); quad(12f, 13f, 14f, 10f); close(); down(furLo, furDeep, 9f, 13f)
            begin(); move(-14.4f, 10.4f); curve(-14f, 2f, -7f, 0f, -4f, 1f); curve(0f, -5f, 9f, -4f, 9.4f, 2f); curve(13f, 3f, 14.6f, 7f, 14.4f, 10.4f); close(); down(w1, tint(w0, deep, 0.35f), -4f, 11f)
            for (i in 0 until 26) { val x = -12f + 24f * hash(i + 1f); val y = 9f - 9f * hash(i + 20f) * bell((x - 2f) / 10f); line(x, y, x + 0.7f, y - 1.6f, pick(i % 3 == 0, crest, w0), 0.8f, 0.8f) }
            for (i in 0 until 4) { val x = -8f + 5.2f * i; val y = -5.4f - 3.6f * (i % 2); begin(); move(x + 0.6f, 3f); quad(x - 0.6f, y + 4f, x + 1.2f, y); stroke(tint(w0, w1, 0.4f), 0.9f); pill(x + 1.6f, y - 0.6f, 1.9f, 3.4f, tint(w2, crest, 0.4f), 1f, 0.5f) }
        }
        "hazelnut" -> {
            for (i in 0 until 5) { val k = i - 2f; taper(k * 3.8f, -2f, k * 1.2f, -4.6f, k * 0.5f + pick(i % 2 == 0, 1.6f, -1.6f), -9f + 1.4f * abs(k), 6.8f, tint(w1, w0, 0.24f * i)) }
            begin(); move(0f, -7.4f); curve(7f, -7f, 11.4f, -2f, 10.4f, 4f); curve(9.4f, 9.6f, 4f, 12.6f, 0f, 14f); curve(-4f, 12.6f, -9.4f, 9.6f, -10.4f, 4f); curve(-11.4f, -2f, -7f, -7f, 0f, -7.4f); close(); ball(furHi, furLo, -3f, 0f, 16f)
            begin(); move(-10f, 1.2f); curve(-9f, -8f, 9f, -8f, 10f, 1.2f); quad(6.6f, -1.8f, 5f, 1.4f); quad(2.4f, -1.6f, 0f, 1.6f); quad(-2.4f, -1.6f, -5f, 1.4f); quad(-6.6f, -1.8f, -10f, 1.2f); close(); down(w1, w0, -7f, 1f); for (i in 0 until 3) { val k = i - 1f; begin(); move(k * 4f, 4f); quad(k * 4.6f, 8f, k * 2f, 11.6f); stroke(rim, 0.7f, 0.6f) }; gleam(-7f, 4f, -4.6f, 8.8f, 0.4f, 1.4f, 0.6f)
        }
        "bark" -> turned(-0.3f) {
            begin(); move(-13f, -5f); quad(-8f, -8f, -3f, -6.4f); quad(4f, -8.6f, 9f, -6.2f); to(13.6f, -4f); quad(12f, 0f, 14f, 3f); to(10f, 6.6f); quad(3f, 5.4f, -2f, 7.6f); quad(-8f, 6f, -13.6f, 6.4f); quad(-11.6f, 1f, -13f, -5f); close(); down(furLo, furDeep, -7f, 7f)
            for (i in 0 until 4) { begin(); move(-11f, -3.4f + 2.8f * i); curve(-5f, -5.4f + 3f * i, 1f, -0.6f + 2.2f * i, 11f, -3.4f + 2.5f * i); stroke(coal, 1f, 0.75f) }
            begin(); oval(3f, 0.4f, 3f, 1.8f); fill(coal); begin(); oval(3f, 0.4f, 1.6f, 0.8f); fill(furLo)
            for (i in 0 until 7) dot(-9f + 5f * hash(i + 2f), 1f + 4.4f * hash(i + 14f), 1f + 1.2f * hash(i + 5f), pick(i % 2 == 0, w1, w0)); for (i in 0 until 3) dot(8f + 1.8f * i, -4f + 1.4f * (i % 2), 1.3f, w2)
        }
        "clover" -> {
            begin(); move(0f, 1f); curve(0.6f, 7f, 2f, 10f, 5f, 14f); stroke(w0, 1.8f)
            for (i in 0 until 4) { save(); shift(0f, -1.4f); turn(0.785f + i * 1.5708f); begin(); move(0f, 0f); curve(-7.8f, -3f, -7.4f, -11.6f, -3f, -11.4f); quad(-0.6f, -11.2f, 0f, -9f); quad(0.6f, -11.2f, 3f, -11.4f); curve(7.4f, -11.6f, 7.8f, -3f, 0f, 0f); close(); down(tint(w1, crest, 0.1f * i), w0, -11f, 1f); begin(); move(-4f, -5.6f); quad(0f, -8.6f, 4f, -5.6f); stroke(crest, 1.2f, 0.75f); line(0f, -1f, 0f, -7f, tint(w0, deep, 0.3f), 0.6f, 0.8f); restore() }
        }
        "amber" -> {
            glow(0f, 0f, 16f, w1, 0.3f); begin(); move(-10f, -5f); curve(-6f, -13f, 5f, -13.4f, 9.6f, -7f); curve(14f, -1f, 11.6f, 8f, 5f, 11.4f); curve(-2f, 14.4f, -10f, 10f, -12f, 3.6f); curve(-12.6f, 0f, -11.6f, -2.4f, -10f, -5f); close(); ball(tint(w1, crest, 0.6f), w0, -3f, -4f, 19f, 0.95f)
            turned(0.5f) { leaf(1f, 6f, 11f, 3f, 0f, tint(deep, w0, 0.25f), deep); line(1f, 6f, 1f, 8.6f, deep, 0.8f) }
            for (i in 0 until 3) dot(-6f + 1.7f * i, 5.6f - 2.4f * (i % 2), 0.6f + 0.25f * i, crest, 0.8f); gleam(-8.4f, -3.4f, -1.6f, -9f, 1.4f, 1.9f, 0.85f)
        }
        "feather" -> turned(0.62f) {
            begin(); move(0f, 9f); curve(-8f, 5f, -7f, -8f, 0f, -15f); quad(0.4f, -4f, 0f, 9f); close(); down(snow, tint(w1, snow, 0.2f), -14f, 9f); begin(); move(0f, 9f); curve(8f, 5f, 7f, -8f, 0f, -15f); quad(0.4f, -4f, 0f, 9f); close(); down(furHi, w0, -14f, 9f)
            for (i in 0 until 5) { val y = 5f - 3.6f * i; val far = 4.2f * sin(Pi * (i + 1.4f) / 6.6f); line(0f, y, -far, y - far * 0.7f, fur, 0.7f); line(0f, y, far, y - far * 0.7f, tint(fur, w0, 0.6f), 0.7f) }
            begin(); move(-5.6f, 2.4f); to(-1.6f, 3.6f); to(-5f, 5.4f); close(); fill(ground); begin(); move(0f, -13f); quad(0.5f, 2f, -0.6f, 15f); stroke(furLo, 1.2f)
        }
        "kite" -> {
            save(); shift(1f, -3f); turn(0.35f); begin(); move(0f, -12f); to(-8.4f, -2f); to(0f, -2f); close(); fill(tint(w1, crest, 0.45f)); begin(); move(0f, -12f); to(8.4f, -2f); to(0f, -2f); close(); fill(w1); begin(); move(-8.4f, -2f); to(0f, 11f); to(0f, -2f); close(); fill(w2); begin(); move(8.4f, -2f); to(0f, 11f); to(0f, -2f); close(); fill(w0); line(0f, -12f, 0f, 11f, snow, 0.8f); line(-8.4f, -2f, 8.4f, -2f, snow, 0.8f); restore()
            begin(); move(-3f, 7.4f); curve(-8f, 9f, -2f, 12f, -7f, 13f); quad(-11f, 13.8f, -13f, 10.6f); stroke(furLo, 1f); for (i in 0 until 3) { val x = floatArrayOf(-5.2f, -6.6f, -12f)[i]; val y = floatArrayOf(9.4f, 13f, 12.2f)[i]; turned(0f) { begin(); move(x, y); to(x - 2.4f, y - 1.8f); to(x - 2.2f, y + 1.8f); close(); move(x, y); to(x + 2.4f, y - 1.8f); to(x + 2.2f, y + 1.8f); close(); fill(pick(i == 1, snow, w1)) } }
        }
        "cloud" -> {
            begin(); oval(-7f, 2.6f, 6.2f, 5.6f); oval(7.6f, 3f, 5.8f, 5.2f); oval(-1.4f, -3f, 7.6f, 7.4f); oval(5.6f, -1f, 5.4f, 5.2f); box(-12f, 1.6f, 24.6f, 6.6f, 3.2f); down(snow, fur, -10f, 9f); gleam(-6.4f, -4.4f, -1f, -8.6f, 1.2f, 1.4f, 0.9f)
            begin(); move(-3.4f, 3.4f); curve(-3.4f, 0f, 1.4f, 0f, 1.4f, 2.8f); curve(1.4f, 4.6f, -0.8f, 4.6f, -0.8f, 3.2f); stroke(furLo, 1.1f, 0.8f); for (i in 0 until 3) line(-6f + 6f * i, 10.6f, -6.8f + 6f * i, 13.4f, w2, 1.6f)
        }
        "hailstone" -> {
            begin(); for (i in 0 until 7) { val a = i * 0.8976f + 0.2f; val r = 11.4f + 1.4f * sin(i * 2.3f); if (i == 0) move(r * cos(a), r * sin(a)) else to(r * cos(a), r * sin(a)) }; close(); ball(snow, tint(fur, w2, 0.4f), -4f, -5f, 20f); stroke(snow, 1.6f, 0.9f)
            for (i in 0 until 3) { begin(); oval(0.8f, 0.6f, 8f - 2.5f * i, 7.6f - 2.4f * i); stroke(tint(w2, snow, 0.3f), 1.1f, 0.85f) }; dot(0.8f, 0.6f, 1.2f, w1)
            begin(); move(-6f, -8.4f); to(-2.6f, -4.4f); to(-7.6f, -2.6f); close(); fill(snow, 0.8f); line(6.4f, 4f, 9.6f, 6.6f, snow, 0.9f, 0.8f)
        }
        "dandelion" -> {
            begin(); move(-1f, -2f); quad(1.6f, 6f, -1f, 15f); stroke(w0, 1.7f); leaf(-0.4f, 13f, 8f, 2.4f, 1.1f, w1, w0)
            for (i in 0 until 20) { val a = i * 0.31416f; val r = 9.2f + 0.9f * (i % 2); val x = -1f + r * cos(a); val y = -4f + r * sin(a); if (i in 4..5) continue; line(-1f, -4f, x, y, furLo, 0.5f); for (j in 0 until 3) { val b = a + (j - 1) * 0.7f; line(x, y, x + 2.4f * cos(b), y + 2.4f * sin(b), snow, 0.7f) }; dot(x, y, 0.6f, crest) }
            for (i in 0 until 9) { val a = i * 0.698f; dot(-1f + 5.4f * cos(a), -4f + 5.4f * sin(a), 0.6f, furHi) }; begin(); oval(-1f, -4f, 2.6f, 2.6f); ball(w1, w0, -2f, -5f, 4f)
            line(11.4f, 7.4f, 9f, 11f, furLo, 0.7f); for (j in 0 until 3) line(11.4f, 7.4f, 11.4f + 2.8f * cos(-1f + (j - 1) * 0.7f), 7.4f + 2.8f * sin(-1f + (j - 1) * 0.7f), snow, 0.8f)
        }
        "balloon" -> {
            begin(); move(0f, 8f); curve(3.4f, 10f, -3.4f, 12f, 1f, 15f); stroke(furLo, 1f); begin(); move(0f, 6.6f); to(-1.9f, 9f); to(1.9f, 9f); close(); fill(w0); begin(); move(0f, 7f); curve(-6f, 4f, -9.4f, -1f, -9.4f, -5.6f); curve(-9.4f, -11.4f, -5f, -15f, 0f, -15f); curve(5f, -15f, 9.4f, -11.4f, 9.4f, -5.6f); curve(9.4f, -1f, 6f, 4f, 0f, 7f); close(); ball(tint(w1, crest, 0.5f), w0, -3f, -8f, 17f)
            gleam(-6.6f, -5.6f, -2.6f, -11.8f, 1.1f, 2f, 0.75f); begin(); move(5.8f, -1.4f); quad(7.4f, -4f, 7.4f, -6.4f); stroke(w2, 1.1f, 0.7f)
        }
        "star" -> {
            glow(0f, 0f, 17f, crest, 0.45f)
            for (i in 0 until 5) turned(i * 1.2566f) { begin(); move(0f, 0f); to(-3.6f, -4.95f); quad(-1f, -9f, 0f, -14f); close(); fill(tint(crest, snow, 0.5f)); begin(); move(0f, 0f); to(3.6f, -4.95f); quad(1f, -9f, 0f, -14f); close(); fill(tint(w1, crest, 0.12f * i)) }
        }
        "moon" -> {
            glow(0f, 0f, 17f, crest, 0.4f); begin(); move(3f, -13.6f); curve(-8f, -14.6f, -14.6f, -6f, -13f, 2.6f); curve(-11.4f, 11.6f, -1f, 15.6f, 7.4f, 11f); curve(9.6f, 9.8f, 11.4f, 8f, 12.4f, 6f); curve(5f, 8.6f, -3f, 5f, -4f, -2.4f); curve(-4.8f, -7.6f, -1.4f, -11.6f, 3f, -13.6f); close(); ball(snow, tint(furHi, w1, 0.45f), -8f, -4f, 20f)
            dot(-8f, -2f, 1.8f, fur, 0.7f); dot(-6.6f, 5f, 2.3f, fur, 0.7f); dot(0f, 9.4f, 1.4f, fur, 0.7f); dot(-9.4f, 2.4f, 0.9f, fur, 0.7f); begin(); move(2.6f, -4f); quad(4.6f, -2.6f, 6.6f, -4f); stroke(w1, 1.2f, 0f)
        }
        "button" -> {
            dot(0f, 0.9f, 13f, coal); begin(); oval(0f, 0f, 12.8f, 12.8f); ball(tint(w1, crest, 0.45f), w0, -4f, -5f, 21f); begin(); oval(0f, 0f, 9f, 9f); stroke(deep, 1.4f, 0.55f); begin(); oval(0f, 0.7f, 8.6f, 8.6f); stroke(crest, 0.7f, 0.7f)
            for (i in 0 until 4) { val x = pick(i % 2 == 0, -2.8f, 2.8f); val y = pick(i < 2, -2.8f, 2.8f); dot(x, y, 1.7f, deep) }; line(-2.8f, -2.8f, 2.8f, 2.8f, snow, 1.3f); line(2.8f, -2.8f, -2.8f, 2.8f, snow, 1.3f); gleam(-10.6f, -2.6f, -4.6f, -9.6f, 1.6f, 1.5f, 0.8f)
        }
        "sock" -> {
            begin(); move(-4.6f, -13f); to(5.4f, -13f); to(5.4f, 1f); curve(5.4f, 3f, 6f, 4f, 4f, 6f); curve(0f, 10f, -3f, 12.6f, -7f, 13f); curve(-13f, 13.4f, -14f, 6.4f, -9f, 4.6f); curve(-5.6f, 3.4f, -4.6f, 2f, -4.6f, 0f); close(); down(w1, w0, -13f, 13f)
            save(); clip(); for (i in 0 until 3) line(-7f, -5.4f + 3.6f * i, 8f, -5.4f + 3.6f * i, snow, 1.7f); dot(-11.4f, 9.4f, 5f, snow); begin(); move(8f, -0.4f); quad(0f, 2f, 3.4f, 8f); to(9f, 8f); close(); fill(snow); restore()
            begin(); box(-5.8f, -14.4f, 12.4f, 4.8f, 1.8f); fill(snow); for (i in 0 until 5) line(-3.6f + 2.1f * i, -13.2f, -3.6f + 2.1f * i, -10.8f, fur, 0.8f)
        }
        "marble" -> {
            dot(0f, 0.6f, 12.6f, coal); begin(); oval(0f, 0f, 12.4f, 12.4f); ball(tint(sheet, w1, 0.4f), tint(deep, w0, 0.4f), -3f, -4f, 19f); save(); clip()
            for (i in 0 until 4) { begin(); move(-14f, 5f - 3f * i); curve(-5f, -9f + 2f * i, 4f, 14f - 5f * i, 14f, -3f - 1.6f * i); stroke(pick(i == 0, w1, pick(i == 1, snow, pick(i == 2, w2, w1))), 2.8f - 0.5f * i, 0.95f) }
            restore(); begin(); oval(0f, 0f, 12.2f, 12.2f); stroke(crest, 0.8f, 0.6f); begin(); oval(-5f, -6f, 2.8f, 1.9f); fill(snow, 0.95f); dot(6f, 7f, 1.1f, snow, 0.6f)
        }
        "thimble" -> {
            begin(); move(-7f, 7.6f); curve(-7f, -2f, -6.6f, -12f, 0f, -12.4f); curve(6.6f, -12f, 7f, -2f, 7f, 7.6f); close(); across(furHi, furLo, -7f, 8f); for (r in 0 until 5) for (i in 0 until 5) { val x = (i - 2f + 0.5f * (r % 2)) * 2.5f; if (abs(x) < 5.6f) dot(x, -8.4f + 2.9f * r + 0.05f * x * x, 0.75f, rim) }
            begin(); box(-8.6f, 6.4f, 17.2f, 5.4f, 2.2f); across(tint(w1, crest, 0.3f), w0, -8f, 8f); line(-6.6f, 9f, 6.6f, 9f, crest, 0.8f, 0.8f); gleam(-4.6f, 2f, -3.4f, -7f, 0.6f, 1.4f, 0.8f)
        }
        "paperclip" -> turned(0.6f) {
            for (r in 0 until 2) { begin(); move(-3f, -5f); to(-3f, 6f); curve(-3f, 10.6f, 3.6f, 10.6f, 3.6f, 6f); to(3.6f, -8f); curve(3.6f, -15f, -6.6f, -15f, -6.6f, -8f); to(-6.6f, 7f); curve(-6.6f, 15.4f, 7f, 15.4f, 7f, 7f); to(7f, -6f); if (r == 0) stroke(tint(w0, deep, 0.4f), 2.9f) else stroke(tint(w1, crest, 0.25f), 1.6f) }
        }
        "teaspoon" -> turned(0.72f) {
            begin(); move(-1.1f, -2f); quad(-0.7f, 6f, -1.9f, 12f); quad(-2f, 15f, 0f, 15f); quad(2f, 15f, 1.9f, 12f); quad(0.7f, 6f, 1.1f, -2f); close(); across(furHi, furLo, -2f, 2f); begin(); oval(0f, -8.4f, 5.4f, 7f); fill(furLo); begin(); oval(0f, -8.8f, 4.6f, 6.1f); down(rim, furHi, -15f, -2f); gleam(-2.8f, -7f, -0.8f, -12.6f, 0.8f, 1.2f, 0.9f); begin(); oval(0f, 12.4f, 1.1f, 1.4f); fill(w1)
        }
        "key" -> turned(0.7f) {
            for (r in 0 until 2) { val c = pick(r == 0, coal, w1); val e = pick(r == 0, 0.7f, 0f); begin(); for (i in 0 until 3) { val a = -Pi / 2f + (i - 1) * 1.75f; oval(3.1f * cos(a), -8.6f + 3.1f * sin(a), 2.9f, 2.9f) }; stroke(c, 2f + 2f * e); line(0f, -4f, 0f, 13f, c, 2.6f + 2f * e); line(0f, 12.4f, 5f, 12.4f, c, 2.4f + 2f * e); line(0f, 7.6f, 3.6f, 7.6f, c, 2.4f + 2f * e) }
            pill(0f, -3.4f, 5f, 2f, tint(w1, crest, 0.5f)); line(-0.6f, -1f, -0.6f, 11f, crest, 0.7f, 0.9f)
        }
        "bolt" -> turned(0.6f) {
            begin(); box(-3.4f, -5f, 6.8f, 18.6f, 1.4f); across(furHi, furLo, -4f, 4f); for (i in 0 until 6) line(-3.6f, -0.6f + 2.4f * i, 3.6f, -2f + 2.4f * i, rim, 1.1f); begin(); move(-7.8f, -5f); to(-7.8f, -11f); to(-4f, -13.4f); to(4f, -13.4f); to(7.8f, -11f); to(7.8f, -5f); close(); across(tint(w1, crest, 0.35f), w0, -8f, 8f); line(-3f, -12.6f, -3f, -5.4f, deep, 0.9f, 0.5f); line(3f, -12.6f, 3f, -5.4f, deep, 0.9f, 0.5f); gleam(-6.2f, -6.4f, -6.2f, -10f, 0.2f, 1.1f, 0.8f)
        }
    }
}
