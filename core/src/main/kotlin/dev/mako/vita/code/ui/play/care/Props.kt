package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Pen
import dev.mako.vita.code.ui.play.Pi
import dev.mako.vita.code.ui.play.bell
import dev.mako.vita.code.ui.play.clamp
import dev.mako.vita.code.ui.play.smooth
import dev.mako.vita.code.ui.play.tint
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** One small thing with its foot at [x] and [y]. */
internal fun Pen.prop(prop: Prop, x: Float, y: Float, turned: Float = 0f, alpha: Float = 1f, size: Float = 1f) {
    if (alpha <= 0.01f || size <= 0.01f) return
    if (prop == Prop.Spark || prop == Prop.Firefly || prop == Prop.Star) {
        // They are light, and light has no foot.
        glow(x, y - 5f, 11f * size, if (prop == Prop.Star) crest else w1, 0.5f * alpha)
        dot(x, y - 5f, (if (prop == Prop.Firefly) 1.7f else 2.7f) * size, crest, alpha)
        return
    }
    save(); shift(x, y); grow(size, size); shift(0f, -4.5f); turn(turned); shift(0f, 4.5f)
    when (prop) {
        Prop.Cup -> {
            begin(); move(4f, -6.6f); quad(8f, -6.4f, 7f, -3.8f); quad(6.2f, -2f, 3.6f, -2.4f); stroke(fur, 1.3f, alpha)
            begin(); move(-5f, -8f); to(5f, -8f); quad(5f, -0.4f, 1.8f, 0f); to(-1.8f, 0f); quad(-5f, -0.4f, -5f, -8f); close(); down(furHi, fur, -8f, 0f, alpha)
            begin(); oval(0f, -8f, 5f, 1.3f); fill(w0, alpha)
        }
        Prop.Leaf, Prop.Petal -> {
            val leaf = prop == Prop.Leaf
            begin(); move(0f, 0f); curve(-5.4f, -3f, -4.4f, -8f, 0f, -10f); curve(4.4f, -8f, 5.4f, -3f, 0f, 0f); close()
            down(if (leaf) w1 else crest, if (leaf) w0 else w2, -10f, 0f, alpha)
            if (leaf) { begin(); move(0f, 1.6f); to(0f, -7f); stroke(deep, 0.9f, alpha) }
        }
        Prop.Flake -> for (i in 0 until 3) { val a = Pi / 3f * i; line(-3.4f * cos(a), -4.5f - 3.4f * sin(a), 3.4f * cos(a), -4.5f + 3.4f * sin(a), snow, 1f, alpha) }
        Prop.Bubble -> { begin(); oval(0f, -4.5f, 3.6f, 3.6f); stroke(w2, 1f, alpha * 0.9f); dot(-1.2f, -5.8f, 0.8f, snow, alpha) }
        Prop.Yarn -> {
            begin(); oval(0f, -5f, 5f, 5f); ball(crest, w1, -1.6f, -7f, 9f, alpha)
            for (i in -1..1) { begin(); move(-4.3f, -5f + i * 2.4f); quad(0f, -8f + i * 2.4f, 4.3f, -4f + i * 2.4f); stroke(deep, 0.7f, 0.6f * alpha) }
        }
        Prop.Paper -> { begin(); move(-8f, -5f); to(7f, -9.4f); to(-1f, -0.6f); close(); fill(snow, alpha); begin(); move(7f, -9.4f); to(-1f, -0.6f); to(-2.4f, -4f); close(); fill(fur, alpha) }
        Prop.Fish -> {
            begin(); move(4f, -4f); to(8.6f, -7.2f); to(8.6f, -0.8f); close(); fill(w0, alpha)
            begin(); oval(-1f, -4f, 6.4f, 3.5f); down(crest, w1, -8f, 0f, alpha); dot(-4.4f, -4.8f, 0.8f, pupil, alpha)
        }
        Prop.Shell -> {
            begin(); move(0f, 0f); curve(-8f, -2f, -7f, -9.4f, 0f, -9.4f); curve(7f, -9.4f, 8f, -2f, 0f, 0f); close(); down(crest, w2, -9f, 0f, alpha)
            for (i in -1..1) line(0f, -0.8f, i * 3.4f, -7.6f, w0, 0.8f, 0.7f * alpha)
        }
        Prop.Berry -> { begin(); move(0f, -7f); quad(1f, -10f, 3.4f, -10.6f); stroke(w0, 1.1f, alpha); begin(); oval(0f, -4f, 4f, 4f); ball(crest, w0, -1.4f, -5.6f, 7f, alpha) }
        Prop.Seed -> { begin(); oval(0f, -3.6f, 4.6f, 3.6f); ball(furHi, furLo, -1.4f, -5f, 7f, alpha); line(-2.4f, -3.6f, 2.4f, -3.6f, furDeep, 0.8f, alpha) }
        Prop.Drop -> { begin(); move(0f, -10f); curve(5.6f, -4f, 3.8f, 0f, 0f, 0f); curve(-3.8f, 0f, -5.6f, -4f, 0f, -10f); close(); down(crest, w2, -10f, 0f, alpha) }
        else -> Unit
    }
    restore()
}

/** What comes from above or goes up, and not what stands beside it. */
private val Prop.flies: Boolean get() = this == Prop.Leaf || this == Prop.Petal || this == Prop.Flake || this == Prop.Bubble || this == Prop.Firefly || this == Prop.Star

/** How much has to be free above the edge for it, around a pet [high] dp high. */
internal fun Prop.needs(high: Float): Float = if (flies) high + 16f else 12f

/** What a pet has with it for a habit, [q] of the way through it, beside or above a pet that is [high] dp high and reaches [far] on that [side]. */
internal fun Pen.beside(prop: Prop, q: Float, side: Float, far: Float, high: Float) {
    val seen = smooth(q, 0f, 0.14f) * smooth(1f - q, 0f, 0.14f)
    val top = high + 6f
    when (prop) {
        // What falls comes from above and lies down.
        Prop.Leaf, Prop.Petal, Prop.Flake -> for (i in 0 until if (prop == Prop.Leaf) 1 else 3) {
            val fall = clamp(q * 1.35f - 0.14f * i)
            if (fall > 0f) prop(prop, side * (30f - 9f * i) + 8f * sin(fall * 7f + i) * (1f - fall * 0.5f), -top * (1f - fall), if (prop == Prop.Flake) fall * 2f else 0.9f * sin(fall * 7f + i), smooth(fall, 0f, 0.15f) * smooth(1f - q, 0f, 0.14f), if (prop == Prop.Leaf) 0.85f else 0.62f)
        }
        Prop.Bubble -> for (i in 0 until 3) clamp(q * 1.5f - 0.22f * i).let { up -> prop(prop, side * (20f + 4f * i) + 3f * sin(up * 9f + i), -4f - top * up, 0f, smooth(up, 0f, 0.1f) * (1f - smooth(up, 0.8f, 1f)), 0.6f + 0.15f * i) }
        Prop.Firefly, Prop.Star -> prop(prop, side * 34f * sin((q - 0.5f) * Pi), -top * (0.55f + 0.35f * bell((q - 0.5f) * 3f)) + 3f * sin(q * 21f), 0f, seen * (0.75f + 0.25f * sin(q * 40f)))
        Prop.Yarn, Prop.Seed -> prop(prop, side * (max(26f, far + 15f) + 9f * sin(q * Pi * 2f)), 0f, 5f * sin(q * Pi * 2f), seen, 0.9f)
        else -> prop(prop, side * max(27f, far + 7f), 0f, 0f, seen, 0.9f)
    }
}
