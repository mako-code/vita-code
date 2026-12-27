package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.care.Prop
import dev.mako.vita.code.ui.play.care.prop
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// Pets that are made of the box or of its light. Lengths are in dp from the seat of the pet on the edge, up is negative.

/** The box itself, which has eyes. */
internal object NookDrawing : Drawing {
    override fun Pen.behind(m: Mood) { }

    override fun Pen.before(m: Mood) {
        val periscope = m[Part.EyePosts]
        val mouth = m[Part.Mouth]
        val left = m[Part.RippleLeft]
        val right = m[Part.RippleRight]
        val friends = m[Part.Friends]
        val sing = m[Part.Sing]
        val h = max(0f, (22f - 11f * periscope - 2f * friends - 3f * m.listen - 4f * m.work + 10f * m.ask + 2f * m.glad - 8f * m.worry - 19f * m.sleep - 15f * m.poke + 9f * m.hop + 0.5f * sin(m.t * 2.1f) * (1f - m.sleep)) * (1f - m.go * (0.14f * m.fast + 0.1f * sin(m.step * 4f * Pi))) - (1f - clamp(m.out)) * Sinks)
        val x = 5.5f * (right - left) + 5.3f * m.tip + m.work * 17f * sin(m.phase * 1.05f) - 6f * m.listen
        val w = (26f - 6f * friends - 5f * periscope) * pow(22f / max(9f, h), 0.36f)
        // It is a part of the edge, so it goes as a wave does: steep in front, long behind, and smaller ones after it.
        val g = m.go
        val push = 15f * m.wind * g
        if (third > 0f && h > 0.05f && worn.bare) {
            val up = clamp(h / 15f) * (1f - 0.9f * periscope)
            val lit = tint(w1, call, 0.85f * m.ask)
            for (i in 0 until 7) {
                val k = (i - 3f) / 3f
                val sway = sin(m.t * 1.4f + m.phase * 2f + i * 1.1f) * 1.8f + 2.4f + k * 3.6f
                taper(x + push * 0.8f + k * w * 0.33f, -h * 0.96f + 1.4f, k * 1.6f - 1.4f, -7f * up, sway, -(13.4f - 5f * abs(k)) * (0.1f + 0.9f * up), 4.4f, tint(pick(i % 2 == 0, lit, w2), crest, 0.3f), third, 1f - 0.4f * m.sleep)
            }
        }
        if (h > 0.05f) {
            begin()
            for (i in 0..44) {
                val u = (i - 22f) / 22f * 1.72f
                val y = -h * exp(-pow(abs(u) / 0.92f, 2.9f))
                if (i < 1f) { move(x + u * w, 0.6f) }
                val back = if (push * u < 0f) 1f + 0.4f * abs(m.wind) * g else 1f
                to(x + u * w * back + push * pow(-y / h, 1.4f), y + 0.3f * (1f - bell(u)))
            }
            to(x + 1.72f * w, 0.6f); close(); fill(sheet)
            if (g > 0f) for (i in 0 until 2) {
                val much = g * clamp(abs(m.wind) * 1.6f)
                val at = x - (if (push < 0f) -1f else 1f) * (w * 1.35f + 17f * i)
                val high = h * (0.3f - 0.12f * i) * much * (0.8f + 0.2f * sin(m.step * 4f * Pi - 1.4f * (i + 1)))
                begin(); move(at - 13f, 0.6f); curve(at - 6f, 0.4f, at - 5f, -high, at, -high); curve(at + 5f, -high, at + 6f, 0.4f, at + 13f, 0.6f); close(); fill(sheet)
            }
            if (first > 0f) growNook(m, x, w, h, push)
        }
        if (h > 0f) for (i in -1..1 step 2) {
            val ripple = if (i < 0) left else right
            val wave = max(ripple, 0.68f * m.comfort)
            if (wave > 0f) {
                val x0 = x + i * (17f + 20f * wave + 4f * m.release)
                val top = -20f * wave
                begin(); move(x0 - i * 19f, 0.4f)
                curve(x0 - i * 7f, -3f * wave, x0 - i * 13f, top, x0, top)
                quad(x0 + i * 11f, top, x0 + i * 7f, 0f); close(); fill(sheet)
                begin(); move(x0 - 4f, top * 0.55f); quad(x0, top * 0.95f, x0 + 4f, top * 0.55f)
                stroke(w1, 1.8f * wave)
            }
            if (friends > 0f) {
                val xx = i * (15f + 16f * friends)
                val yy = -friends * (13f + 2.8f * i * sin(m.t * 9f))
                begin(); move(xx - 16f, 0.5f); curve(xx - 9f, 0f, xx - 13f, yy, xx, yy)
                curve(xx + 13f, yy, xx + 9f, 0f, xx + 16f, 0.5f); close(); fill(sheet)
                for (j in -1..1 step 2) dot(xx + j * 3.6f, yy * 0.63f, 1.65f * friends, glint)
                begin(); oval(xx, yy * 0.3f, 2.2f * friends, 2.7f * sing); fill(w1)
            }
        }
        val lean = -m.work * cos(m.phase * 1.05f) * (1f + 2f * m.effort) * 2.6f
        if (h > 1.5f) {
            val cy = -10.6f * periscope - 3.8f * mouth - 1.5f * sing - h * 0.56f + m.gy * 2.2f + 1.5f * m.listen
            val c = tint(glint, call, 0.65f * m.ask)
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                val ex = x + m.gx * 4.4f + push * 0.35f + lean * 0.8f + k * (5.7f + 0.5f * m.ask)
                if (periscope > 0f) {
                    val root = x + k * 7.8f
                    val span = 5.4f * periscope
                    begin(); move(root - 1.65f * span, -1f)
                    curve(root - span, -h, ex - span, cy + span, ex - span, cy)
                    curve(ex - span, cy - 1.55f * span, ex + span, cy - 1.55f * span, ex + span, cy)
                    curve(ex + span, cy + span, root + span, -h, root + 1.65f * span, -1f)
                    close(); fill(sheet)
                }
                if (m.glad > 0.5f || sing > 0.12f) {
                    begin(); move(ex - 3.2f, cy + 2.4f); quad(ex, cy - 5f, ex + 3.2f, cy + 2.4f); stroke(c, 2.3f)
                } else if (m.sleep > 0.6f) {
                    pill(ex - 2f, -h * 0.38f - 0.6f, 5.4f, 1.5f, c, 0.55f * clamp(h / 3f))
                } else {
                    pill(ex, cy, 4.5f * (1f + 0.1f * k * m.gx) * (1f + 0.12f * m.ask), max(1.5f, (8f - 2.9f * m.work + 1.8f * m.ask - 3f * m.worry - 3.5f * m.poke) * m.lid), c, 1f, k * 0.4f * m.worry)
                }
            }
            val open = max(mouth, sing * 0.68f)
            if (open > 0f) {
                begin(); oval(x, -6.8f, 5f * open, 5.6f * open); fill(glint)
                begin(); oval(x, -6.8f + 2.8f * open, 3f * open, 1.9f * open); fill(w1)
            }
            lens(m, x + push * 0.35f + m.gx * 4.4f + lean * 0.8f, cy, 5.7f, 4.3f * clamp(h / 14f))
            if (worn.head == Thing.headphones) head(m, x + push * 0.9f, -h + 0.4f, -h * 0.5f, 31f * clamp(h / 14f)) else head(m, x + push * 0.95f + lean * 0.3f, -h + 1.4f, 0f, 19f * clamp(h / 12f))
        }
    }
}

/** Ears, then light along its back, then a mane of it. */
private fun Pen.growNook(m: Mood, x: Float, w: Float, h: Float, push: Float) {
    val up = clamp(h / 15f) * (1f - m[Part.EyePosts])
    val lit = tint(w1, call, 0.85f * m.ask)
    fun ridge(low: Float, half: Float) {
        begin()
        for (i in 0..28) {
            val u = (i / 14f - 1f) * half
            val y = -h * low * exp(-pow(abs(u) / 0.92f, 2.9f)) + low * 0.5f * sin(u * 5f - m.t * 1.7f - m.phase * 2f) * (1f - bell(u * 0.6f))
            val at = u * w + push * pow(clamp(-y / h), 1.4f)
            if (i == 0) move(at, y) else to(at, y)
        }
    }
    for (i in 0 until 2) {
        val k = i * 2f - 1f
        val ear = first * (1f - m[Part.EyePosts])
        val flick = 0.45f * habit(m, 3.1f, i * 0.4f) + 0.2f * m.worry + 0.35f * m.listen * i
        save(); shift(x + push * 0.7f + k * w * 0.43f, -h * 0.9f + 0.6f); turn(k * (0.2f + flick + 0.75f * (1f - up))); grow(ear * (0.55f + 0.45f * up), ear * (0.25f + 0.75f * up))
        begin(); move(-5.4f, 3.6f); quad(-3.8f, -6.6f, k * 1.2f, -8.6f); quad(4f, -6.2f, 5.4f, 3.6f); close(); fill(sheet)
        begin(); move(-1.5f, 0.6f); quad(-1.2f, -4f, k * 0.9f, -5.8f); quad(1.8f, -3.8f, 1.9f, 0.6f); close(); fill(lit, 0.85f - 0.5f * m.sleep)
        restore()
    }
    if (second > 0f) {
        val a = second * (0.95f - 0.45f * clamp(m.sleep)) * (0.55f + 0.45f * up)
        // Its light goes along with it, so that no shader has to change.
        save(); shift(x, 0f)
        ridge(1f, 1.35f); crest(tint(lit, crest, 0.3f), 0f, 35f, 1.5f, a)
        if (third > 0f) for (i in 1..3) { ridge(1f - 0.2f * i, 1.45f); crest(pick(i % 2 == 0, lit, w2), 0f, 38f, 0.9f, a * third * (0.62f - 0.13f * i)) }
        else { ridge(0.8f, 1.4f); crest(w2, 0f, 37f, 0.8f, a * 0.4f) }
        restore()
    }
}

/** A strip of the wave whose body writes what is going on. */
internal object LumeDrawing : Drawing {
    override fun Pen.before(m: Mood) = wake(m, 14f, 0.32f * m.out)

    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val rest = clamp(1f - m.listen - m.work - m.ask - m.glad - m.worry - m.sleep - m.poke)
        val all = max(0.001f, rest + clamp(m.listen) + clamp(m.work) + clamp(m.ask) + clamp(m.glad) + clamp(m.worry) + s + clamp(m.poke))
        val lit = (1f - 0.62f * s) * (1f - 0.3f * clamp(m.worry))
        save(); shift(0f, (1f - m.out) * 46f)
        val bend = max(max(m[Part.Spiral], m[Part.CoilUp]), max(m[Part.LoopTail], m[Part.BowTie]))
        if (first > 0f) growLume(m, rest / all, all, lit, bend)
        // Lay each passing section over the one behind, including its little lights.
        val points = 64 + (80f * bend).toInt()
        for (r in 0 until 2) {
            val n = if (r == 0) 8 else points
            for (j in 0..n) {
                val q = if (r == 0) j / 8f else 1f - j.toFloat() / n
                trace(m, q, rest / all, all)
                val c0 = tint(pick(q < 0.55f, tint(w1, w2, q / 0.55f), tint(w2, w0, (q - 0.55f) / 0.45f)), call, 0.8f * m.ask)
                val c = tint(c0, furLo, 0.5f * m.worry)
                val w = (1f + 0.12f * m.tip * sin(q * 7f)) * (5.7f * pow(1f - q, 0.8f) * (1f - 0.2f * bell((q - 0.24f) / 0.12f)) + 0.35f) * (1f - 0.44f * s)
                if (r < 1f) {
                    glow(px, py, 9f + w * 2.1f, c, 0.13f * lit * (0.5f + 0.5f * dark))
                } else {
                    val shade = (0.5f + 0.19f * bend * sin(q * 7f + 1.6f)) * smooth(q, 0.04f, 0.42f)
                    val skin = tint(ground, tint(c, deep, shade), min(1f, lit * 1.15f))
                    dot(px, py, w + 0.42f * bend, skin)
                }
            }
        }
        if (bend < 0.86f) for (r in 0 until 5) {
            if (s < 0.7f) {
                val f = pick(r > 3f, 0.95f, -1f + r * 0.46f)
                begin()
                for (j in 0..30) {
                    val q = 0.17f + 0.83f * j / 30f
                    trace(m, q + 0.02f, rest / all, all)
                    val ax = px
                    val ay = py
                    trace(m, q - 0.02f, rest / all, all)
                    val dx = px - ax
                    val dy = py - ay
                    val l = max(0.001f, sqrt(dx * dx + dy * dy))
                    val o = (5.7f * pow(1f - q, 0.8f) + 0.35f) * f * cos(q * 6.5f - m.t * 1.5f - m.phase * 2f) * 0.86f * smooth(q, 0.14f, 0.34f)
                    val x = (px + ax) / 2f - dy / l * o
                    val y = (py + ay) / 2f + dx / l * o
                    if (j < 1f) {
                        move(x, y)
                    } else {
                        to(x, y)
                    }
                }
                stroke(tint(tint(w1, call, 0.8f * m.ask), crest, pick(r > 3f, 0.85f, 0.4f)), pick(r > 3f, 1.05f, 0.5f), pick(r > 3f, 0.85f, 0.42f) * lit * (1f - smooth(bend, 0f, 0.86f)))
            }
        }
        for (i in 0 until 26) {
            if (i < 8f + m.work * 20f * m.effort + m.glad * 12f) {
                val q = part(hash(i) * 7f + m.t * (0.2f + 0.28f * hash(i + 50f)) * (1f + m.work * m.effort))
                trace(m, 0.2f + hash(i + 90f) * 0.75f, rest / all, all)
                dot(px + (hash(i + 3f) - 0.5f) * 12f * q, py - q * (9f + 9f * hash(i + 20f)) * 0.8f - 2f, 0.3f + 0.5f * hash(i + 7f), crest, sin(q * Pi) * 0.7f * lit * (1f - s))
            }
        }
        if (third > 0f) {
            for (i in 0 until 5) {
                trace(m, 0.2f + 0.15f * i, rest / all, all)
                shine(px, py, 1.15f - 0.12f * i, tint(crest, call, 0.5f * m.ask), third * lit * (1f - 0.9f * bend))
            }
        }
        trace(m, 1f, rest / all, all)
        if (m.ask > 0.4f) { dot(px, -3.9f + 0.9f * sin(m.t * 2.4f - 1f), 2.2f, tint(call, crest, 0.45f), clamp((m.ask - 0.4f) * 2f)) }
        if (worn.neck != null) {
            trace(m, 0.2f, rest / all, all)
            val ax = px
            val ay = py
            trace(m, 0.16f, rest / all, all)
            neck(m, px, py - 1f, 11.4f * (1f - 0.4f * s), atan2(py - ay, px - ax) + Pi / 2f)
        }
        trace(m, 0.015f, rest / all, all)
        if (s < 0.6f) {
            glow(px - 1.5f, py - 2f, 6f, crest, 0.75f * lit); eyes(m, px, py - 0.2f, 2.1f, 1.85f, 3.7f, pupil)
        } else {
            eyes(m, px, py, 1.4f, 1.1f, 1.6f, pupil)
        }
        lens(m, px, py - 0.2f, 2.3f * (1f - 0.35f * s), 2f * (1f - 0.35f * s)); head(m, px + 0.3f, py - 4.2f + 2f * s, py, 10f * (1f - 0.4f * s))
        restore()
    }
}

/** Feelers, then a fin along its back, then a tail of threads. */
private fun Pen.growLume(m: Mood, rest: Float, all: Float, lit: Float, bend: Float) {
    val c = tint(w1, call, 0.8f * m.ask)
    val flat = 1f - 0.75f * clamp(m.sleep)
    if (third > 0f) {
        trace(m, 0.93f, rest, all)
        val ax = px
        val ay = py
        trace(m, 1f, rest, all)
        val l = max(0.001f, sqrt((px - ax) * (px - ax) + (py - ay) * (py - ay)))
        val dx = (px - ax) / l
        val dy = (py - ay) / l
        for (i in 0 until 3) {
            val k = i - 1f
            val wave = sin(m.t * 1.9f + m.phase * 3f + i * 1.3f) * 1.6f
            taper(ax, ay, dx * 6f + dy * k * 2.6f, dy * 6f - dx * k * 2.6f, dx * (11f - 3f * abs(k)) + dy * (k * 7f + wave), min(dy * (11f - 3f * abs(k)) - dx * (k * 7f + wave), -0.6f - ay), 2.6f, tint(c, pick(i == 1, crest, w2), 0.45f), third * (1f - 0.88f * bend), 0.85f * lit)
        }
    }
    // The fin stands on the outer side of every bend. It folds up and opens again when that is the other one.
    val side0 = clamp(1.6f * (m.listen + m.work + m.ask) - 0.8f, -1f, 1f) + 1.5f * clamp(m.worry) + 0.2f * clamp(m.poke)
    if (second > 0f && bend < 0.85f) {
        for (side in 0 until 2) {
            begin()
            for (j in 0..24) {
                val q = 0.2f + 0.7f * j / 24f
                trace(m, q + 0.02f, rest, all)
                val ax = px
                val ay = py
                trace(m, q - 0.02f, rest, all)
                val dx = px - ax
                val dy = py - ay
                val l = max(0.001f, sqrt(dx * dx + dy * dy))
                val o = side0 * (4.8f * pow(1f - q, 0.8f) + second * 6.6f * flat * pow(sin(j / 24f * Pi), 0.7f) * (0.86f + 0.14f * sin(q * 30f - m.t * 3f - m.phase * 5f)))
                val x = (px + ax) / 2f - dy / l * o
                val y = min((py + ay) / 2f + dx / l * o, -0.4f)
                if (j == 0) move(x, y) else to(x, y)
            }
            if (side == 0) {
                for (j in 24 downTo 0) { trace(m, 0.2f + 0.7f * j / 24f, rest, all); to(px, py) }
                close(); fill(tint(c, w2, 0.6f), 0.4f * second * lit * (1f - smooth(bend, 0f, 0.85f)))
            } else stroke(tint(c, crest, 0.6f), 0.9f, 0.85f * second * lit * (1f - smooth(bend, 0f, 0.85f)))
        }
    }
    trace(m, 0.02f, rest, all)
    for (i in 0 until 2) {
        val sway = sin(m.t * 1.6f + i * 1.4f) * 1.2f + 2f * habit(m, 2.7f, i * 0.3f)
        val x = px + 1f + i * 2.4f
        val tx = 1.5f + i * 5f + sway
        val ty = -(10.5f - i * 1.2f) * flat - 1f
        taper(x, py - 3.4f, -0.4f + i * 1.6f, -5f * flat, tx, ty, 2.5f, tint(c, crest, 0.25f), first, lit)
        if (first > 0.6f) shine(x + 0.87f * tx * first, py - 3.4f + 0.87f * ty * first, 1.15f, c, (first - 0.6f) * 2.5f * lit)
    }
}

/** A jellyfish of light. It breathes as fast as the model thinks. */
internal object PlumeDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val beat = pow(0.5f + 0.5f * sin(m.phase * 4.4f + m.t * 1.5f * (1f - m.work)), 1.6f).let { mix(it, pow(0.5f + 0.5f * cos(m.step * 2f * Pi), 1.4f), m.go) }
        val g = m.go
        val c = tint(w1, call, 0.85f * m.ask)
        val low = tint(w2, call, 0.7f * m.ask)
        val lit = (1f - 0.62f * s) * (1f - 0.35f * m.worry)
        val braid = m[Part.BraidArms]
        val pearl = m[Part.PearlLift]
        val umbrella = m[Part.OpenBell]
        val shoal = m[Part.Shoal]
        val y = -21f - 2.8f * umbrella + 1.5f * pearl - 2.2f * shoal + 3.2f * m.comfort - 1.8f * m.release - 3f * sin(m.t * 1.1f) * (1f - s) - 2.4f * beat * m.work - 5f * m.ask - m.hop * 7f + 13f * s + 4f * m.worry + 3f * m.poke + 2f * m.listen - 3.4f * g * sin(m.step * 2f * Pi - 0.4f) + 2f * g * m.fast
        val wide = 1f - 0.27f * shoal + 0.31f * umbrella - 0.12f * braid + 0.06f * m.tip - 0.13f * (1f + 1.3f * g) * beat * (1f - s) + 0.14f * s
        val x = 1.6f * sin(m.t * 0.8f) * (1f - s)
        save(); shift(x, (1f - m.out) * 52f)
        // It pushes itself on, dome first, and all its threads come after.
        if (g > 0f) { shift(0f, y); turn(m.wind * g * (0.95f + 0.1f * beat)); shift(0f, -y) }
        val squash = 1f - 0.43f * umbrella + 0.10f * (1f + 1.2f * g) * beat - 0.22f * s - 0.1f * m.poke
        glow(0f, y - 1f, 25f, c, 0.24f * lit * (0.4f + 0.6f * dark))
        if (third > 0f) {
            save(); shift(0f, y - 0.6f); grow(wide * (1f + 0.36f * third), squash * (1f + 0.16f * third)); begin(); move(-12.4f, 5f)
            curve(-13.6f, -8f, -7f, -13.6f, 0f, -13.6f); curve(7f, -13.6f, 13.6f, -8f, 12.4f, 5f)
            for (i in 0 until 6) { val x0 = 12.4f - i * 4.133f; quad(x0 - 2.07f, 8f + 0.8f * sin(m.t * 1.6f + i), x0 - 4.133f, 5f) }
            close(); fill(tint(w2, c, 0.4f), 0.26f * third * lit); stroke(tint(c, crest, 0.55f), 0.8f, 0.75f * third * lit); restore()
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                begin(); move(k * 14.6f * wide, y + 4.2f * squash)
                for (j in 1..8) { val q = j / 8f; to(k * (14.6f * wide + 1f * q) + sin(q * 4f - m.t * 1.9f - m.phase * 3f + i * 2f) * 1.8f * q, y + 4.2f * squash + (14f - 6f * s) * q * third) }
                stroke(tint(c, crest, 0.3f), 1.1f, 0.75f * lit * third)
                for (j in 0 until 2) { val q = 0.5f + 0.5f * j; shine(k * (14.6f * wide + 1f * q) + sin(q * 4f - m.t * 1.9f - m.phase * 3f + i * 2f) * 1.8f * q, y + 4.2f * squash + (14f - 6f * s) * q, 1.05f, c, third * lit) }
            }
        }
        if (shoal > 0f) for (i in -1..1 step 2) {
            val xx = i * (7.5f + 9f * shoal)
            val yy = 10f - (19f + 3.6f * sin(m.t * 7f + i)) * shoal
            for (j in -1..1) {
                begin(); move(xx + 2f * j, yy); quad(xx + 3f * j - 1.8f, yy + 4f, xx + 3f * j, yy + 7f)
                stroke(w1, 1.2f)
            }
            begin(); move(xx - 6f, yy); curve(xx - 6f, yy - 10f, xx + 6f, yy - 10f, xx + 6f, yy)
            quad(xx, yy + 2f, xx - 6f, yy); close(); down(crest, w1, yy - 7f, yy)
            for (j in -1..1 step 2) dot(xx + 2.2f * j, yy - 2.4f, 0.92f, pupil)
        }
        if (pearl > 0f) {
            val yy = 7f - 19f * pearl
            glow(-15f, yy + 2f, 6.5f, deep, 0.6f)
            begin(); move(-6f, y + 3f); quad(-12f, yy, -17f, yy + 3f); stroke(w1, 2.2f)
            begin(); oval(-16f, yy, 5.5f, 5.5f); ball(snow, w0, -17.5f, yy - 2f, 8f)
            begin(); move(-18f, yy + 4f); quad(-10f, yy + 6.8f, -8f, y + 1f); stroke(crest, 1.85f)
        }
        for (i in 0 until 7) {
            val k = (i - 3f) / 3f
            val len = (17f + 5f * cos(k * 2f) + 4f * m.ask - 7f * s) * (1f - 0.10f * beat) * (1f + 0.22f * g * (beat - 0.3f))
            val root = 8.4f * k * wide
            begin(); move(root, y + 0.6f)
            for (j in 1..9) {
                val q = j / 9f
                val twist = 2.3f * Pi * q + 0.5f * sin(m.t * 5f)
                val bend = mix(root * (1f - 0.18f * q), root * cos(twist), braid) + k * q * (9f * umbrella + 4.5f * m.comfort)
                to(bend + sin(q * 4.2f - m.t * 2.3f - m.phase * 3.4f + i * 0.8f) * (2.6f * q + 1.4f * m.glad * q) + q * k * 4f * m.glad - q * 2f * m.listen, y + 3.4f + len * q * (1f - 0.65f * umbrella - 0.22f * m.comfort))
            }
            val arm = tint(ground, tint(c, low, hash(i)), (0.39f + 0.4f * hash(i + 2f)) * lit)
            stroke(arm, pick(abs(k) < 0.4f, 1.7f, 1.05f) + 1.26f * braid)
        }
        if (first > 0f) {
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                for (side in 0 until 2) {
                    begin(); move(k * 2.2f, y + 0.6f)
                    for (j in 1..14) {
                        val q = j / 14f
                        to(k * (2.2f + 1.6f * q) + sin(q * 3.4f - m.t * 1.8f - m.phase * 3f + i) * 2f * q + pick(side == 0, 0f, 1.1f * sin(q * 26f - m.t * 2f)), y + 3f + first * (15.5f - 7f * s) * (1f - 0.1f * beat) * q)
                    }
                    if (side == 0) stroke(tint(ground, tint(c, crest, 0.35f), 0.58f * lit), 3.4f) else stroke(tint(c, crest, 0.75f), 1f, 0.9f * lit)
                }
            }
        }
        save(); shift(0f, y); grow(wide, squash)
        turn(-0.08f * m.listen + 0.10f * m.worry + 0.06f * sin(m.t * 1.1f) + 0.1f * m.start); begin(); move(-12.4f, 3.4f); curve(-13.6f, -8f, -7f, -13.6f, 0f, -13.6f)
        curve(7f, -13.6f, 13.6f, -8f, 12.4f, 3.4f); quad(9.4f, 5.8f, 6.2f, 3.4f); quad(3.1f, 5.9f, 0f, 3.4f); quad(-3.1f, 5.9f, -6.2f, 3.4f)
        quad(-9.4f, 5.8f, -12.4f, 3.4f); close(); down(tint(ground, tint(c, crest, 0.42f), lit), tint(ground, tint(c, w0, 0.5f), lit), -13f, 5f)
        for (i in 0 until 3) {
            val k = i - 1f
            begin(); move(k * 3f, -11.6f); quad(k * 8.4f, -6f, k * 7.8f, 1.6f); stroke(crest, 0.8f, 0.4f * lit)
        }
        begin(); move(-8.4f, -5.4f); quad(-6.4f, -10.4f, -1.6f, -11.2f); stroke(snow, 1.4f, 0.6f * lit)
        if (second > 0f) {
            for (i in 0 until 5) { val k = i - 2f; shine(k * 5.5f, 3.3f - 0.22f * k * k, 1.25f, tint(crest, call, 0.4f * m.ask), second * lit) }
            for (i in 0 until 3) { val k = i - 1f; begin(); move(k * 4.6f - 1.8f, -7f + 0.7f * abs(k)); curve(k * 4.6f - 2f, -10f + 0.7f * abs(k), k * 4.6f + 2f, -10f + 0.7f * abs(k), k * 4.6f + 1.8f, -7f + 0.7f * abs(k)); stroke(tint(c, snow, 0.75f), 1.1f, 0.9f * second * lit) }
        }
        eyes(m, 0f, -1.6f, 4.1f, 2.3f, 3.5f, pupil); lens(m, m.gx * 0.5f, -1.6f, 4.1f, 3.2f); neck(m, 0f, 4.6f, 13f); head(m, 0f, -11.6f, -0.6f, 24f); restore(); restore()
    }

    override fun Pen.before(m: Mood) {
        val a = m.out * (0.7f - 0.4f * clamp(m.sleep))
        val c = tint(w1, call, 0.85f * m.ask)
        begin(); move(0f, 0.5f); to(22f, 0.5f); fade(c, 0f, 22f, 1.2f, a); begin(); move(0f, 0.5f); to(-22f, 0.5f); fade(c, 0f, -22f, 1.2f, a)
    }
}

/** A snail. What it has walked stays behind it as light. */
internal object GlimDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val way = m.work * 13f * sin(m.phase * 0.42f) * (1f - m[Part.ShellAway])
        val g = m.go
        // To turn round it goes into its shell and comes out on the other side.
        val hide = m[Part.Inside]
        val peek = m[Part.FirstEye]
        val cross = m[Part.Tangle]
        val nibble = m[Part.Chew]
        val leaf = m[Part.Salad]
        val long = m[Part.Reach]
        val loose = m[Part.ShellAway]
        val feelers = m[Part.Stalks]
        val shut = max(hide, 1f - smooth(m.body, 0.05f, 0.95f))
        val dash = g * (0.35f + 0.65f * m.fast)
        val in0 = max(clamp(s + m.poke * 0.8f), shut)
        val shellX = mix(8f, 3.5f, m.body) + 1.6f * dash + 10.4f * loose - 2.6f * hide
        val x = way
        val up = (1f + 0.24f * long) * (1f - in0) * (1f + 0.24f * dash + 0.05f * g * sin(m.step * 2f * Pi))
        save(); shift(x - 8f * (1f - m.body), (1f - m.out) * 40f)
        val reach = (4.5f * m.ask - 2.6f * m.worry - 1.5f * m.listen - 2f * dash) * up
        val nod = 1.2f * m.tip + 1.4f * m.listen + 1.6f * nibble - 0.95f * m.release + 2f * m.comfort
        // The foot contracts behind the lip of the shell. One feeler checks the way out.
        save(); shift(2f * hide, 4.7f * hide)
        if (peek > 0f) {
            val x = -3f - 11.6f * peek
            val y = -8f - 9f * peek
            begin(); move(2f, -10.6f); quad(x + 2.1f, -8.6f, x, y); stroke(furLo, 2f)
            dot(x, y, 3.1f, w1); dot(x - 0.8f * peek, y, 1.6f, pupil)
            dot(x - 1.2f * peek, y - 0.7f, 0.55f, snow)
        }
        begin(); move(-15f * up - 2f, 0f); curve(-19f * up - 2f, -0.5f, -19.5f * up - 2f, -9f * up - reach * 0.6f, -14f * up - 2f, -10f * up - reach * 0.6f + nod)
        curve(-9f * up - 1f, -10.5f * up - reach * 0.4f + nod, -9.5f * up - 1f, -4.5f, -4f, -4.2f)
        // The rolling shell rides the same ridge from nose to tail.
        val ridge = shellX - 2f * hide
        curve(ridge - 9f, -4f - 2.6f * loose, ridge, -6.4f - 3.1f * loose - 5f * hide, ridge + 5.5f, -4f - 3f * hide)
        quad(ridge + 12.5f, -1f, ridge + 14.5f, 0f); close()
        down(fur, furLo, -11f, 0f)
        if (up > 0.25f) {
            if (first > 0f) {
                taper(-18f * up - 1f, -5.4f - reach * 0.5f + nod, -2.4f, 0.4f, -4.4f, -0.8f + 0.6f * sin(m.t * 2.1f), 1.8f, furLo, first * up)
                taper(-17.6f * up - 1f, -4f - reach * 0.4f + nod, -2f, 1f, -3.6f, 2f + 0.5f * sin(m.t * 2.1f + 1f), 1.6f, furLo, first * up)
            }
            for (i in 0 until 2) {
                val k = 2f * i - 1f
                val near = mix(1f, up, max(shut, abs(long)))
                val bx = (-15.4f + i * 3.8f) * near
                val sw = 0.7f * sin(m.t * 1.7f + i * 2f)
                val bend = 2.7f * feelers * k - 10.7f * cross * k + m.comfort * (3f * k + 1.45f * sin(m.t * 6f + i)) - 1.8f * m.release * k
                val tx = bx + bend + 4f * loose - 2.2f + i * 2.4f + sw + m.gx * 0.8f + 4f * dash * (1f + 0.15f * sin(m.step * 4f * Pi + i))
                val ty = -16.5f - 3.1f * feelers + 1.6f * k * cross + 1.6f * nibble * k - 1.7f * m.release - reach * 1.5f + nod * 1.6f + (1f - min(1f, up)) * (8f + 6f * shut) + 2.4f * dash
                val root = -8.5f * near - reach * 0.6f + nod
                begin(); move(bx, root + 2.3f); curve(bx + 4f * cross * k, root - 6f, tx - 3f * cross * k, ty + 5.2f, tx, ty)
                if (i == 1 && cross > 0f) glow((bx + tx) * 0.5f, (root + ty) * 0.5f, 3.4f, coal, 0.6f * cross)
                stroke(furLo, 1.65f)
                if (second > 0f) glow(tx, ty, 6f, tint(w1, call, m.ask), 0.9f * second * (0.45f + 0.55f * dark))
                dot(tx, ty, 1.9f + 0.3f * second + 0.75f * feelers, tint(furHi, tint(w1, call, m.ask), 0.75f * second))
                val happy = smooth(m.comfort, 0.28f, 0.67f)
                if (happy > 0f) {
                    begin(); move(tx - 1.36f, ty); quad(tx, ty - 1.64f, tx + 1.36f, ty); stroke(pupil, 0.92f, happy)
                }
                if (happy < 1f) dot(tx + m.gx * 0.6f + k * cross, ty + m.gy * 0.5f, (1.05f + 0.36f * feelers) * max(0.25f, m.lid), pupil, 1f - happy)
            }
            if (shut > 0f || long != 0f) { save(); grow(up, up) }
            begin()
            if (m.glad > 0.5f) {
                move(-17f, -5.4f); quad(-15f, -3f, -12.8f, -5f)
            } else {
                move(-16.6f, -4.2f); quad(-15.2f, -3.6f - 1.6f * m.worry, -13.6f, -4.2f)
            }
            stroke(furDeep, 0.95f)
            if (shut > 0f || long != 0f) restore()
            if (leaf > 0f) {
                val size = 1.15f - 0.15f * nibble
                prop(Prop.Leaf, -15.6f * up - 4.8f * size, -2.6f - 1.8f * nibble + 15f * (1f - leaf), -0.75f + 0.24f * nibble, 1f, size)
                begin(); oval(-16.4f * up, -4.1f, 1.8f * leaf, (1.45f + 0.85f * nibble) * leaf); fill(furDeep)
            }
            neck(m, -9.4f * mix(1f, up, abs(long)), -5.6f, 9.6f * up, 0.75f)
            if (worn.eyes) {
                val near = mix(1f, up, max(hide, abs(long)))
                val fit = 1f - smooth(hide, 0.22f, 0.69f)
                if (fit > 0.01f) lens(m, -15.7f * near + 4f * loose + m.gx * 0.8f + 4f * dash,
                    -16.5f - 3.1f * feelers - reach * 1.5f + nod * 1.6f + (1f - min(1f, up)) * (8f + 6f * hide) + 2.4f * dash,
                    (2.4f + 2.7f * feelers) * fit, (2.1f + 0.75f * feelers) * fit)
            }
        }
        if (second > 0f) {
            for (i in 0 until 7) {
                val fx = -5.4f + i * (3.8f + 1.5f * loose)
                val lap = 0.35f * sin(m.t * 2.4f + i * 0.9f + m.phase * 5f)
                begin(); move(fx - 2.3f, -2.9f + i * 0.2f); curve(fx - 2.6f, 0.2f + lap, fx + 2.6f, 0.2f + lap, fx + 2.3f, -2.9f + i * 0.2f); close(); fill(tint(w2, crest, 0.25f + 0.25f * (i % 2)), second * (0.95f - 0.35f * s))
            }
        }
        // Its foot runs in waves from behind to the front.
        if (g > 0f) for (i in 0 until 4) { val q = part(m.step + i / 4f); pill(17f - (30f + 6f * dash) * q, -0.9f, 5f, 1.5f, furHi, g * sin(q * Pi) * (1f - shut)) }
        restore()
        // The spiral can spin freely. The house rocks only as far as the mushrooms can lean.
        save(); shift(shellX, -11.4f - 0.95f * loose + 1.6f * s - m.hop * 6f - 1.2f * m.poke)
        turn(0.42f * loose - 0.24f * peek + 0.16f * m.release - m.hop * 0.5f + 0.08f * m.start + 0.2f * dash + 0.05f * g * sin(m.step * 2f * Pi))
        glow(-1.6f, 8.2f, 7.7f, coal, 0.44f)
        if (first > 0f) {
            begin(); oval(1.5f * first, -0.9f * first, 10.6f + 1.9f * first, 10.2f + 1.9f * first); fill(tint(w0, deep, 0.45f))
            for (i in 0 until 7) { val a = -2.55f + i * 0.52f; line(1.5f + 10.6f * cos(a), -0.9f + 10.2f * sin(a), 1.5f + 12f * cos(a + 0.05f), -0.9f + 11.6f * sin(a + 0.05f), tint(w1, crest, 0.5f), 1.5f, 0.9f * first * (1f - 0.55f * s)) }
        }
        begin(); oval(0f, 0f, 10.6f, 10.2f)
        ball(w1, w0, -3f, -4f, 14f)
        val spin = 2.2f * loose + 0.87f * cross + 2.2f * m.comfort - 0.35f * m.release + 0.42f * m.tip + m.phase * 2.6f
        begin()
        for (i in 0..40) {
            val a = spin + i * 0.36f
            val r = 0.4f + i * 0.222f
            if (i < 1f) {
                move(r * cos(a), r * sin(a) * 0.96f)
            } else {
                to(r * cos(a), r * sin(a) * 0.96f)
            }
        }
        stroke(crest, 1.35f, 0.9f - 0.55f * s)
        head(m, 1.4f * first, -9.2f - 1.8f * first, 0f, 15f, 0.1f)
        if (third > 0f && worn.bare) {
            val on = third * (1f - 0.45f * s)
            begin(); move(-7.6f, -9.4f); curve(-5.4f, -13.4f, -1.6f, -14.6f, 1.4f, -14.4f); curve(6f, -14.6f, 10f, -12f, 11.4f, -8.4f); curve(8.6f, -10.6f, 6.4f, -10f, 4.4f, -11.2f); curve(1.4f, -9.8f, -1.4f, -11.6f, -3.6f, -10.2f)
            quad(-5.8f, -9.8f, -7.6f, -9.4f); close(); down(w1, tint(w0, deep, 0.35f), -14f, -8f, third)
            for (i in 0 until 3) {
                val gx = -2.6f + i * 4.6f
                val gy = -13.6f + 0.5f * abs(i - 1f)
                val tall = (5.4f - 1.5f * abs(i - 1f)) * third
                val sway = 0.5f * sin(m.t * 1.4f + i * 1.7f) + 1.2f * habit(m, 3.3f, i * 0.2f)
                line(gx, gy, gx + sway, gy - tall, furHi, 1.2f, third)
                glow(gx + sway, gy - tall, 5.4f, tint(w1, call, m.ask), 0.7f * on * (0.45f + 0.55f * dark))
                begin(); move(gx + sway - 2.5f * third, gy - tall + 0.7f); quad(gx + sway - 2f * third, gy - tall - 2.6f * third, gx + sway, gy - tall - 2.7f * third); quad(gx + sway + 2f * third, gy - tall - 2.6f * third, gx + sway + 2.5f * third, gy - tall + 0.7f); close()
                fill(tint(tint(w2, call, m.ask), crest, 0.55f - 0.4f * s))
            }
            for (i in 0 until 4) { val a = spin + (14 + i * 7) * 0.36f; val r = 0.4f + (14 + i * 7) * 0.222f; shine(r * cos(a), r * sin(a) * 0.96f, 1.1f, tint(crest, call, 0.6f * m.ask), on) }
        }
        begin(); move(-7.4f, -5.6f); quad(-4f, -9.6f, 1f, -9.2f); stroke(snow, 1.1f, 0.5f - 0.4f * s); restore(); restore()
    }

    override fun Pen.before(m: Mood) {
        val way = m.work * 13f * sin(m.phase * 0.42f) * (1f - m[Part.ShellAway])
        val long = (16f + 46f * clamp(m.work) + 12f * m.glad + 66f * m.go * clamp(-m.wind * 1.3f)) * m.body
        val a = (0.85f - 0.7f * clamp(m.sleep)) * m.out
        val tail = way + 15.5f + 10.4f * m[Part.ShellAway]
        begin(); move(tail, 0.4f); to(tail + long, 0.4f); fade(w1, tail, tail + long, 1.5f, a); begin(); move(tail, 0.4f)
        to(tail + long * 0.5f, 0.4f); fade(crest, tail, tail + long * 0.5f, 0.8f, a)
        for (i in 0 until 7) {
            val q = part(hash(i) + m.t * (0.12f + 0.1f * hash(i + 9f)))
            val px = tail + 1.5f + long * hash(i + 20f)
            dot(px, -1f - 7f * q, 0.75f * (1f - q), crest, a * sin(q * Pi) * clamp(m.work + m.glad + m.go * m.fast))
        }
    }
}
