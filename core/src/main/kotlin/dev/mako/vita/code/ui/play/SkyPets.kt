package dev.mako.vita.code.ui.play

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Paper, weather and a light at sea. Lengths are in dp from the seat of the pet on the edge, up is negative.

/** A cloud with weather. It rains on the edge while it works. */
internal object CirrusDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val sun = m[Part.Sunshine]
        val arch = m[Part.Arc]
        val rain = m[Part.Downpour]
        val gust = m[Part.Gust]
        val hail = m[Part.Snowfall]
        val wind = m[Part.Funnel]
        val fly = -24f + 2.6f * sun - 1.6f * arch + 3f * m.comfort - 1.5f * m.release - 1.2f * sin(m.t * 1.5f) - 3f * m.ask - m.hop * 6f + 3f * m.poke + 2f * m.listen + 16f * s - 1.8f * m.go * sin(m.step * 2f * Pi)
        val x = 7f * sun + 3f * gust - 3f * m.comfort + 2.4f * sin(m.t * 0.7f) * (1f - s) + 3f * sin(m.phase * 0.9f) * m.work
        val go = m.go
        // The wind takes the top of it first, and what is light stays behind.
        val drift = 0.86f * gust + m.wind * go + 0.36f * m.tip
        val g = clamp(0.38f * hail + 0.72f * wind + 0.69f * rain + 0.55f * m.worry + 0.22f * m.work)
        val hi = tint(furHi, furLo, g)
        val lo = tint(fur, furDeep, g)
        save(); shift(0f, (1f - m.out) * 52f)
        if (sun > 0f) {
            val sx = x - 21f * sun
            val sy = fly - 5f * sun
            for (i in 0..9) {
                val angle = i * 0.6283f + m.t * 0.64f
                line(sx + 8.2f * cos(angle), sy + 8.2f * sin(angle), sx + 10.6f * cos(angle), sy + 10.6f * sin(angle), w1, 1.65f * sun)
            }
            begin(); oval(sx, sy, 7.3f * sun, 7.3f * sun); ball(snow, w1, sx - 2f, sy - 3f, 10f)
        }
        if (wind > 0f) {
            save(); shift(x, fly + 5f); grow(wind, wind)
            val lean = 2.4f * sin(m.t * 9f) - 2f * gust
            begin(); move(-12f, -1f); quad(-10f, 4f, lean - 1.5f, 13.6f)
            quad(lean, 16.4f, lean + 1.8f, 13.6f); quad(9f, 3f, 12f, -1f); close()
            down(furLo, w1, 0f, 15f)
            save(); clip()
            for (i in 0..2) {
                val y = 4f + 4f * i
                begin(); move(-12f, y - 4f); quad(-1f + lean, y + 3f, 12f, y)
                stroke(tint(crest, w1, 0.3f * i), 1.6f)
            }
            restore(); restore()
        }
        if (hail > 0f) for (i in 0..7) {
            val q = part(m.t * 1.9f + hash(i))
            val fall = if (q < 0.66f) q * q / 0.4356f else 1f - 0.28f * sin((q - 0.66f) * Pi / 0.34f)
            val h = mix(fly + 1f, -1.6f, fall)
            dot(x - 11f + 3.2f * i, h, 2.25f * hail * clamp((1f - q) * 8f), crest)
        }
        if (m.glad > 0.1f || arch > 0f) {
            for (i in 0 until 3) {
                begin()
                val r = 21f + 6f * arch - i * (2.6f + 1.2f * arch)
                val d = max(arch, clamp(m.st / 0.5f) * m.glad)
                for (k in 0..18) {
                    val a = Pi * (1f + 0.98f * d * k / 18f)
                    if (k < 1f) {
                        move(r * cos(a), r * sin(a) * 1.12f - 1f)
                    } else {
                        to(r * cos(a), r * sin(a) * 1.12f - 1f)
                    }
                }
                stroke(pick(i < 1f, w1, pick(i < 2f, w2, call)), 2f + 1.4f * arch, max(arch, m.glad * 0.85f))
            }
        }
        if (m.work > 0.03f || m.worry > 0.03f || rain > 0f) {
            for (i in 0 until 11) {
                val q = part(3.2f * m.t * rain + m.phase * (0.75f + 0.2f * hash(i)) + m.worry * m.t * 0.5f + hash(i + 5f))
                val dx = x - 10.5f + i * 2.1f + 1.2f * hash(i + 7f)
                val a = clamp(rain * 1.4f + m.work * (0.35f + 1.2f * m.effort) - hash(i + 30f) * 0.55f + m.worry * 0.6f)
                line(dx, mix(fly + 6f, -2.4f, q * q), dx - 0.5f, mix(fly + 6f, -2.4f, q * q) + 2.6f, w2, 1.2f, a * (1f - smooth(q, 0.9f, 1f)))
            }
        }
        if (m.ask > 0.05f) {
            val f = mix(1f, 0.6f + 0.4f * pick(part(m.st * 1.6f) < 0.16f, 1f, 0.35f), m.life)
            begin(); move(x + 2.4f, fly + 4f); to(x - 3f, fly + 12.6f); to(x + 0.5f, fly + 12.4f); to(x - 1.8f, fly + 20.4f); to(x + 5.4f, fly + 10f)
            to(x + 1.8f, fly + 10.2f); to(x + 5.6f, fly + 4f); close(); fill(call, m.ask * f)
        }
        if (third > 0f) {
            val my = fly - 8.6f + 7f * sun - 3.6f * s + 0.8f * sin(m.t * 0.9f)
            val on = 1f - 0.25f * m.worry
            glow(x + 7.6f, my, 19f, crest, 0.42f * third * on * (0.4f + 0.6f * dark))
            begin(); val r = 9.4f * third; val mx = x + 7.6f
            move(mx - r * 0.35f, my - r * 0.94f); curve(mx + r * 1.05f, my - r * 1.12f, mx + r * 1.4f, my + r * 0.75f, mx + r * 0.2f, my + r); curve(mx + r * 0.72f, my + r * 0.3f, mx + r * 0.5f, my - r * 0.62f, mx - r * 0.35f, my - r * 0.94f); close()
            fill(tint(crest, snow, 0.5f), on)
        }
        if (second > 0f) {
            val cx = x - 17.6f + 1.6f * sin(m.t * 0.8f + 1f)
            val cy = fly + 7.4f + 1.4f * sin(m.t * 1.2f + 2f) - 0.2f * s
            save(); shift(cx, cy)
            begin(); oval(-3f * second, 0.6f, 2.9f * second, 2.5f * second); oval(2.8f * second, 0.7f, 2.8f * second, 2.4f * second); oval(0f, -1.3f, 3.6f * second, 3.4f * second); box(-4.4f * second, 0f, 8.8f * second, 3.1f * second, 1.5f * second)
            down(hi, lo, -4f, 3f); restore()
        }
        if (go > 0f) for (i in 0 until 4) {
            val q = part(m.step * 1.4f + i / 4f)
            dot(x - drift * (12f + 26f * q), fly + 3f + 2.4f * sin(i * 2.3f) - 2f * q, (4.6f - 3f * q) * clamp(abs(drift) * 2.4f), lo, (1f - q) * go)
        }
        save(); shift(x, fly); turn(0.13f * drift); grow(1f + 0.13f * abs(drift), 1f - 0.07f * abs(drift)); grow(1f + 0.22f * s + 0.03f * sin(m.t * 1.5f), 1f - 0.34f * s - 0.08f * m.poke); begin(); val puff = go * sin(m.step * 2f * Pi + 1f)
        oval(-9.6f - 2f * drift, 1.2f, 6.6f + 0.5f * puff, 6.2f + 0.5f * puff)
        oval(9.8f - 2f * drift, 1.6f, 6.2f - 0.5f * puff, 5.8f - 0.5f * puff); oval(-3f + 5.5f * drift, -4.4f, 8.2f, 8f + 0.6f * puff); oval(6f + 4.5f * drift, -2.6f, 6.6f, 6.4f - 0.6f * puff); box(-13f, 0.4f, 26f, 7.2f, 3.6f); 
        if (first > 0f) { oval(-12.2f * first, -2.6f, 4.6f * first, 4.4f * first); oval(1.8f + 6.5f * drift, -8.6f * first, 5.4f * first, 5f * first) }
        down(hi, lo, -12f, 8f)
        if (first > 0f) {
            val curl = 0.5f * sin(m.t * 1.3f) + habit(m, 3f)
            begin(); move(11f, 6.4f); curve(18f, 7.4f, 22.6f, 4.6f + curl, 21.4f, 0.8f + curl); curve(20.6f, -1.8f + curl, 16.8f, -1.4f + curl, 17.4f, 1f + curl); stroke(lo, 2.3f, first)
            begin(); move(-3.4f, -1.4f - 5f); curve(-4.6f, -10.4f, 0.4f, -12f, 1.8f, -8.8f); curve(2.4f, -7.2f, 0.4f, -6.2f, -0.4f, -7.4f); stroke(tint(hi, lo, 0.75f), 1.2f, first)
        }
        if (second > 0f) {
            begin(); move(-15.6f, 2.6f); curve(-15.4f, 6.4f, -12.6f, 7.6f, -9.4f, 7.6f); to(9.4f, 7.6f); curve(13f, 7.6f, 15.8f, 5.4f, 15.8f, 2f); stroke(tint(w1, call, m.ask), 1.2f, second * (0.9f - 0.35f * s))
            glow(0f, 8f, 17f, tint(w1, call, m.ask), 0.3f * second * (0.35f + 0.65f * dark))
        }
        begin()
        move(-8.6f + 5.5f * drift, -6.6f); quad(-6f + 5.5f * drift, -11f, -1.6f + 5.5f * drift, -10.8f); stroke(snow, 1.4f, 0.7f * (1f - g)); eyes(m, -1f + 3f * drift, 0.9f, 4.3f, 2.3f, 3.4f, pupil)
        lens(m, -1f + 3f * drift + m.gx * 0.5f, 0.9f, 4.3f, 3.3f); neck(m, -0.6f, 6f, 15f); if (worn.head == Thing.headphones) head(m, -0.6f + 3f * drift, -11f, 0f, 29f) else head(m, mix(-3f, -1f, first) + 6f * drift, -10.6f - 0.8f * first, 0f, 14f)
        if (m.worry < 0.4f) { dot(-8.4f, 4f, 1.5f, w1, 0.35f); dot(6.4f, 4f, 1.5f, w1, 0.35f) }
        restore(); restore()
    }

    override fun Pen.before(m: Mood) {
        for (i in 0 until 5) {
            val q = part(m.phase * (0.9f + 0.3f * hash(i)) + hash(i + 15f))
            val px = -10f + 20f * hash(i + 21f)
            val a = m.work * (1f - q) * (0.4f + 0.6f * m.effort)
            begin(); move(px - 5f * q - 0.6f, 0.5f); to(px + 5f * q + 0.6f, 0.5f); stroke(w1, 1.2f, a * m.out)
        }
    }
}

/** A lighthouse. Its light goes round while the agent works. */
internal object SkerryDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val c = tint(w1, call, m.ask)
        val on = (1f - 0.92f * s) * (1f - 0.55f * m.worry * pick(part(m.t * 3.1f) < 0.5f, 1f, 0.4f))
        val beam = m[Part.Beam]
        val aim = m[Part.SweepLight]
        val flags = m[Part.Flags]
        val signal = m[Part.Signal]
        val bird = m[Part.Seabird]
        val vanes = m[Part.Vanes]
        val a0 = 1.4f * m.comfort + 3f * m.release + 1.1f * m.tip + m.phase * 2.1f + m.t * 0.35f * (1f - m.work)
        val blink = mix(1f, pick(m.ask > 0.4f && part(m.st * 1.5f) > 0.55f, 0.12f, 1f), m.life)
        val sq = 1f + 0.05f * m.ask - 0.07f * m.poke - 0.03f * m.worry + 0.05f * m.start
        save(); shift(0f, (1f - m.out) * 50f - m.hop * 5f)
        val g = m.go
        if (g > 0f) {
            // Nobody has told it that lighthouses don't walk. It lifts its rock a little and hurries off on two short legs.
            for (i in 0 until 2) {
                val fx = mix(m.foot(i) * 0.4f, m.foot(i), g)
                val fy = -m.lift(i) * g
                line(-6f + 12f * i, -5f, fx, fy - 2.4f, if (i == 0) furDeep else coal, 3.6f)
                begin(); move(fx - 4.2f, fy); quad(fx - 4.6f, fy - 4.4f, fx, fy - 4f); quad(fx + 4.6f, fy - 4.4f, fx + 4.2f, fy); close(); fill(if (i == 0) furLo else furDeep)
            }
            shift(0f, -3.6f * g - 0.7f * g * abs(sin(m.step * 2f * Pi))); turn(g * (0.09f * sin(m.step * 2f * Pi) + 0.1f * m.wind))
        }
        val ly = -31.5f * sq
        val k = cos(a0) * (1f - m.ask)
        val front = sin(a0)
        val quiet = 1f - max(max(beam, flags), max(max(bird, vanes), 0.65f * m.comfort))
        val long = (30f * abs(k) + 30f * m.ask) * quiet
        if (beam > 0f || m.comfort > 0f) {
            val light = max(beam, m.comfort * 0.7f)
            for (i in -1..1 step 2) {
                val x = i * 22f + 6f * aim
                val y = -6f - 6f * aim * i
                begin(); move(0f, ly); to(x - 6.2f * light, y); quad(x, y + 3f, x + 6.2f * light, y); close()
                down(crest, w1, ly, y, 0.68f * light)
                begin(); oval(x, y, 6.1f * light, 1.9f * light); fill(crest, light)
            }
        }
        if (flags > 0f) for (i in -1..1 step 2) {
            val x = i * (5f + 14f * flags)
            val h = -20f - 8f * flags + 6f * i * signal
            line(i * 3f, -21f, x, h, furLo, 1.65f)
            begin(); move(x, h); to(x + i * 10f * flags, h + 4f + signal)
            to(x, h + 10f * flags); close(); fill(if (i == 1) w1 else crest)
        }
        if (long > 3f) {
            val dir = pick(k < 0f, -1f, 1f)
            val a = (0.16f + 0.46f * clamp(m.work + m.ask)) * on * blink * (0.55f + 0.45f * dark)
            begin(); move(0f, ly - 0.9f); to(dir * long, ly - 6.5f); to(dir * long, ly + 6.5f); to(0f, ly + 0.9f); close(); beam(c, 0f, dir * long, a)
            if (m.ask > 0.05f) {
                begin(); move(0f, ly - 0.9f); to(long * -1f * dir, ly - 6.5f); to(long * -1f * dir, ly + 6.5f); to(0f, ly + 0.9f); close()
                beam(c, 0f, long * -1f * dir, a * m.ask)
            }
        }
        if (third > 0f) {
            for (i in 0 until 10) {
                val side = pick(i < 5, -1f, 1f)
                val n = i % 5 - 2f
                val run = 0.75f + 0.25f * sin(m.t * 1.6f + m.phase * 4f - i)
                begin(); move(side * 5f, ly + n * 0.9f); quad(side * 14f, ly + n * 2.1f, side * 29f, ly + n * 4.4f); fade(tint(pick(i % 2 == 0, w1, w2), call, m.ask), side * 5f, side * 29f, 1.1f, third * quiet * run * blink * max(on, 0.25f))
            }
            for (i in 0 until 2) { begin(); oval(0f, ly, 8.6f + 3.6f * i, 8.6f + 3.6f * i); stroke(tint(w1, call, m.ask), 0.8f, third * quiet * (0.6f - 0.25f * i) * max(on, 0.3f) * blink) }
        }
        glow(0f, ly, 13f + 4f * max(0f, front) * m.work, c, 0.62f * on * blink * (0.5f + 0.5f * dark)); begin(); move(-15f, 0f); curve(-14f, -5f, -9f, -6.4f, -5f, -5.6f)
        curve(0f, -8f, 7f, -7.4f, 9.6f, -4.4f); curve(13f, -4.6f, 15.4f, -2f, 16f, 0f); close(); down(furDeep, coal, -7f, 0f)
        if (first > 0f) growSkerry(m)
        cape(m, 0f, -26f, 14f, 24f)
        save(); shift(0f, -4f)
        grow(1f + (1f - sq) * 0.6f, sq); begin(); move(-7.2f, 0f); quad(-5.4f, -12f, -4.7f, -23f); to(4.7f, -23f); quad(5.4f, -12f, 7.2f, 0f); close()
        across(furHi, fur, -6f, 7f); save(); clip(); begin(); box(-9f, -22.6f, 18f, 4.6f, 0f); box(-9f, -4.6f, 18f, 4.6f, 0f); across(w1, w0, -6f, 7f); restore()
        eyes(m, -0.4f, -12f, 2.7f, 2f, 3f, pupil); lens(m, -0.4f + m.gx * 0.4f, -12f, 2.7f, 2.4f); neck(m, 0f, -20f, 11.4f); begin(); box(-6.6f, -25f, 13.2f, 2.6f, 1.2f); fill(furDeep); begin(); box(-3.7f, -31f, 7.4f, 6.4f, 1.6f)
        fill(tint(sheet, crest, on * blink)); begin(); move(-5.4f, -30.6f); quad(-3f, -35f, 0f, -36f); quad(3f, -35f, 5.4f, -30.6f); close(); down(w1, w0, -36f, -30f)
        restore()
        if (bird > 0f) {
            save(); shift(25f - 13f * bird, 14f - 43f * bird)
            turn(-0.2f * (1f - bird))
            val flap = 6f * sin(21f * m.t) * (1f - bird)
            begin(); move(-2f, 0f); quad(-8f, -7f + flap, -13f, -4f + flap); quad(-7f, -8f + flap, 0f, -2f)
            quad(6f, -9f + flap, 12f, -4f + flap); quad(6f, -6f + flap, 2f, 0f); close(); fill(snow)
            begin(); oval(0f, 0f, 5f, 2.7f); oval(-4f, -1.6f, 2.8f, 2.8f); fill(furHi)
            dot(-4.6f, -1.9f, 0.88f, pupil)
            begin(); move(-6f, -2f); to(-10f, -0.5f); to(-6f, -0.5f); close(); fill(w1)
            restore()
        }
        if (vanes > 0f) {
            save(); shift(0f, -28f * sq)
            glow(0f, 1.6f, 6f * vanes, coal, 0.35f * vanes)
            turn(2.6f * Pi * m[Part.Rotor])
            val r = 10.1f * vanes
            for (i in 0..3) {
                turn(0.5f * Pi)
                begin(); move(0f, 0f); to(-0.9f * vanes, -r); to(3.4f * vanes, -r * 0.91f)
                to(2.2f * vanes, -r * 0.3f); close()
                down(if (i % 2 == 0) w1 else crest, w0, -r, 0f)
                line(0f, 0f, -0.9f * vanes, -r, tint(w0, deep, 0.37f), vanes)
            }
            dot(0f, 0f, 2.2f * vanes, w0); dot(0f, 0f, 1.2f * vanes, crest)
            restore()
        }
        restore()
    }

    override fun Pen.before(m: Mood) {
        water(m, 0f, 20f, (0.7f - 0.35f * clamp(m.sleep)) * m.out * (1f - 0.6f * m.go))
    }
}

/** The keeper's house, then a jetty with a boat, and grass on the rock. Somebody is at home, also at night. */
private fun Pen.growSkerry(m: Mood) {
    val c = tint(crest, call, 0.7f * m.ask)
    save(); shift(11.4f, -2.8f); grow(first, first)
    begin(); box(-4.4f, -6.6f, 8.8f, 7.4f, 0.6f); down(furHi, fur, -7f, 1f); begin(); move(-5.9f, -6f); to(-1.8f, -10.6f); to(2.6f, -10.6f); to(5.9f, -6f); close(); down(w1, w0, -11f, -6f)
    begin(); box(2f, -12.4f, 1.9f, 3.6f, 0.3f); fill(furDeep); glow(0.4f, -3f, 6f, c, 0.7f * (0.4f + 0.6f * dark)); begin(); box(-1.4f, -4.7f, 3.4f, 3.4f, 0.5f); fill(tint(c, w1, 0.2f)); line(0.3f, -4.6f, 0.3f, -1.4f, furDeep, 0.5f)
    for (i in 0 until 2) { val q = part(m.t * 0.22f + i * 0.5f); dot(3f + 1.6f * sin(q * 5f) + 1.5f * q, -13f - 6f * q, 0.7f + 1.1f * q, faint, 0.55f * sin(q * Pi)) }
    restore()
    if (second > 0f) {
        save(); shift(-13f, 0f); grow(second, second)
        for (i in 0 until 3) line(-1f - 4.6f * i, -3f, -1f - 4.6f * i, 1f, furDeep, 1.3f)
        line(2.4f, -3.3f, -11.6f, -3.3f, furLo, 1.7f); line(-10.4f, -3.4f, -10.4f, -8.4f, furLo, 1.2f); shine(-10.4f, -9.2f, 1.35f, tint(w1, call, m.ask), 1f)
        val rock = 0.07f * sin(m.t * 1.9f)
        restore(); save(); shift(-26f, -0.6f); turn(rock); grow(second, second); begin(); move(-5f, -2.8f); quad(0f, -1.8f, 5f, -2.8f); quad(3.4f, 1.2f, 2.4f, 1.4f); to(-2.4f, 1.4f); quad(-3.4f, 1.2f, -5f, -2.8f); close(); fill(w0); restore()
        for (i in 0 until 5) taper(-8f + 1.4f * i, -5f, 0.2f, -1.4f, 0.7f * (i - 2f) + 0.4f * sin(m.t * 1.6f + i), -3.6f, 1.3f, pick(i % 2 == 0, w1, w0), second)
    }
}

/** A paper boat. The edge is the sea, and the sea is as rough as the work. */
internal object SkiffDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val sea = 0.35f + 1.9f * m.work * (0.35f + 0.65f * m.effort)
        val reef = m[Part.ReefSails]
        val anchor = m[Part.Anchor]
        val fish = m[Part.CatchFish]
        val swell = m[Part.Swell]
        val surf = m[Part.Ride]
        val roll = -0.34f * surf + 0.18f * anchor - 0.12f * m.tip + 0.05f * sin(m.t * 1.4f) * (1f - s) + 0.17f * sin(m.phase * 3.1f) * m.work * (0.4f + 0.6f * m.effort) - 0.42f * m.worry + 0.12f * m.start - 0.05f * m.listen + m.go * (0.07f * sin(m.step * 2f * Pi) - 0.2f * m.wind)
        val full = 6f * m.comfort - 6f * m.release + 7f * surf + 8f * m.wind * m.go
        val heave = sin(m.t * 1.9f) * 0.6f * (1f - s) + sin(m.phase * 3.1f + 1f) * sea - m.hop * 9f + 4.5f * m.worry + m.go * 1.1f * sin(m.step * 2f * Pi + 1.2f)
        if (swell > 0f) {
            save(); shift(0f, (1f - m.out) * 44f)
            for (i in 0..2) {
                val h = (16f - 4f * i) * swell
                val x = -6f + 6f * surf + 5f * i
                begin(); move(-27f, 1f); curve(-24f, -0.75f * h, x - 6f, -h * 1.6f, x + 9f, -h * 0.7f)
                curve(x - 3f, -h * 1.1f, x, -0.4f * h, 26f, 1f); close()
                down(if (i == 0) crest else w1, w0, -h, 0f)
                begin(); move(-23f, -h * 0.25f); quad(x, -h * 1.42f, x + 9f, -h * 0.7f); stroke(snow, 1.25f * swell)
            }
            restore()
        }
        save(); shift(6f * surf, (1f - m.out) * 44f + heave - 1.6f - 8f * swell); turn(roll)
        val short = clamp(reef * 0.77f + 0.21f * swell + 0.17f * m.comfort)
        // The keel of the mast stays behind the hull as the sails come down.
        line(0f, -2f, 0f, -9.8f, furLo, 1.4f)
        if (short > 0f) { save(); shift(0f, -7f); grow(1f, 1f - short); shift(0f, 7f) }
        if (first > 0f) growSkiff(m)
        begin(); move(-7f, -8f); if (full == 0f) to(0f, -25f + 6f * s) else quad(-3.5f + full, -15f, 0f, -25f + 6f * s); to(0f, -6f); close(); fill(furHi); begin()
        move(0f, -25f + 6f * s); if (full == 0f) to(7f, -8f) else quad(3.5f + full, -15f, 7f, -8f); to(0f, -6f); close(); fill(fur)
        if (third > 0f) for (i in 0 until 3) { val y = -10.6f - 3.4f * i - 0.6f * s; val half = 5.4f - 1.45f * i; begin(); move(-half, y); curve(-half * 0.4f, y - 1.7f, half * 0.3f, y + 2.2f, half, y + 0.2f); stroke(pick(i == 1, w2, w1), 1.3f, third * (1f - reef)) }
        line(0f, -24f + 6f * s, 0f, -31f - 6f * m.ask + 11f * s, furLo, 1.1f)
        val fly = sin(m.t * 6f + m.phase * 5f)
        val top = -31f - 6f * m.ask + 11f * s
        val c = tint(w1, call, m.ask)
        val big = 1f + 0.82f * swell + 0.54f * m.release + 1.1f * m.ask
        // The flag flies to where it comes from.
        if (m.go > 0f) { save(); grow(mix(1f, clamp(m.heading, -1f, 1f), m.go), 1f) }
        if (s < 0.8f) {
            begin(); move(0f, top); curve(3.4f * big, top - 1.4f + fly * 0.7f, 5.6f * big, top + 1.8f, 10f * big, top + 0.8f + fly)
            to(8.6f * big, top + 3.2f * big + fly * 0.8f); curve(5.6f * big, top + 5f * big, 3.4f * big, top + 2.4f * big, 0f, top + 4.6f * big); close()
            down(c, tint(c, w0, 0.45f), top, top + 7f, 1f - s)
            if (m.ask > 0.6f) {
                begin(); move(5.6f, top + 2.5f); curve(5.6f, top + 0.6f, 9.6f, top + 0.6f, 9.4f, top + 2.8f); curve(9.3f, top + 4.2f, 7.6f, top + 4f, 7.6f, top + 5.4f)
                stroke(pupil, 1.15f); dot(7.6f, top + 7.3f, 0.75f, pupil)
            }
        }
        if (m.go > 0f) restore()
        if (short > 0f) restore()
        if (anchor > 0f) {
            val h = 9f - 21f * anchor
            val x = 26f - 4f * anchor
            begin(); move(14f, -7f); quad(20f, h - 10f, x, h - 5f); stroke(furLo, 1.25f)
            begin(); oval(x, h - 5f, 1.8f, 1.8f); stroke(crest, 1.6f)
            line(x, h - 3f, x, h + 6f, crest, 2f)
            line(x - 3f, h - 1f, x + 3f, h - 1f, crest, 1.6f)
            val hook = smooth(anchor, 0.66f, 0.95f)
            if (hook > 0f) {
                begin(); move(x - 5f * hook, h + 5.5f - 4.5f * hook)
                quad(x, h + 5.5f + 4.5f * hook, x + 5f * hook, h + 5.5f - 4.5f * hook)
                stroke(crest, 2f)
            }
        }
        begin(); move(-20f, -10.5f); to(0f, -4.4f); to(-11.5f, 3f); close(); fill(snow); begin(); move(20f, -10.5f); to(0f, -4.4f); to(11.5f, 3f); close(); fill(fur)
        begin(); move(0f, -4.4f); to(11.5f, 3f); to(-11.5f, 3f); close(); fill(furHi); begin(); move(-20f, -10.5f); to(-11.5f, 3f); to(-13.4f, -6.6f); close(); fill(fur)
        if (second > 0f) {
            val c = tint(w1, call, m.ask)
            line(-18.4f, -8.6f, -1.6f, -3.4f, c, 1.5f, second); line(18.4f, -8.6f, 1.6f, -3.4f, tint(c, w0, 0.45f), 1.5f, second)
            val sway = 0.8f * sin(m.t * 1.8f) + 1.4f * habit(m, 2.9f)
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                if (i == 1 || third > 0f) {
                    line(k * 18.6f, -9.6f, k * 20f + sway, -15.4f, furLo, 1.1f, second)
                    begin(); box(k * 20f + sway - 1.7f, -15f, 3.4f, 4.4f, 1.2f); fill(furDeep); shine(k * 20f + sway, -12.8f, 1.3f, c, second * (1f - 0.3f * s))
                }
            }
        }
        eyes(m, -0.6f, -0.7f, 3.7f, 2f, 2.8f, pupil); lens(m, -0.6f + m.gx * 0.4f, -0.9f, 3.7f, 2.6f); back(m, 11.6f, -9.6f, 16.4f, -9f, 0.9f); restore()
        if (fish > 0f) {
            val t = m[Part.JumpFish]
            save(); shift(-25f + 50f * t, 9f - 34f * fish * sin(t * Pi) + (1f - m.out) * 44f)
            turn(-1.3f * cos(t * Pi))
            glow(0f, 1.8f, 8.6f, deep, 0.44f)
            begin(); oval(0f, 0f, 6.4f, 3.8f); down(crest, w0, -4f, 4f)
            begin(); move(-5f, 0f); to(-10f, -3.2f); to(-9f, 3.5f); close(); fill(w1)
            dot(3f, -0.4f, 1.1f, pupil); restore()
        }
        for (i in 0 until 8) {
            val q = part(m.phase * 0.9f + hash(i))
            val px = -13f - 13f * q * (0.4f + hash(i + 4f))
            dot(px, -15f * q * (1f - q) * (1f + hash(i + 6f)), 0.6f + 0.6f * hash(i + 8f), crest, m.work * (1f - q) * (0.3f + 0.7f * m.effort))
        }
    }

    override fun Pen.before(m: Mood) {
        water(m, 0f, 22f, (0.95f - 0.5f * clamp(m.sleep)) * m.out)
        wake(m, 13f, m.out)
    }
}

/** A jib in front, and later a second mast behind it. */
private fun Pen.growSkiff(m: Mood) {
    val s = clamp(m.sleep)
    val top = -25f + 6f * s
    val full = 1.4f + 1.2f * m.work * m.effort + 0.5f * sin(m.t * 1.5f)
    if (third > 0f) {
        line(9.6f, -4.5f, 9.6f, -6f + (top + 4f) * third, furLo, 1.1f)
        begin(); move(10f, -8.4f); to(10f, top * 0.98f + 2f); quad(14f + full, -13f, 17f, -9.6f); close(); fill(furHi, third)
        for (i in 0 until 2) { val y = -11f - 3.2f * i; begin(); move(10.4f, y); quad(12.4f, y - 1.2f, 15.4f - 1.9f * i, y + 0.3f); stroke(pick(i == 0, w1, w2), 1.2f, third * (1f - m[Part.ReefSails])) }
    }
    line(0f, top + 1.6f, -15.4f * first, -8f, furLo, 0.95f, first)
    begin(); move(0f, top + 0.4f); to(-17f * first, -11f); quad(-8f - full, -13f, -7.6f, -9.4f); close(); down(w1, w0, top, -9f, first)
}

/** A paper crane, folded from the same sheet as the hare. */
internal object CreaseDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val peck = m[Part.PeckDown]
        val grain = m[Part.Grain]
        val groom = m[Part.Groom]
        val fan = m[Part.FanTail]
        val show = m[Part.FanWing]
        val jet = m[Part.Jet]
        val glide = m[Part.Glide]
        val beat = sin(m.phase * 5.4f)
        val fl0 = 0.35f + 0.55f * beat * m.work * (0.45f + 0.55f * m.effort) + 0.6f * m.ask + 0.7f * m.glad * (0.4f + 0.6f * sin(m.t * 15f)) - 0.95f * s - 0.55f * m.worry + 0.12f * sin(m.t * 1.4f)
        val g = m.go
        // Two strokes and it is up. The faster it is, the longer it glides on open wings.
        val stroke = sin(m.step * 2f * Pi) * (1f - 0.35f * m.fast)
        val flap = 0.43f * show - 0.3f * m.comfort + 0.25f * m.release + 0.23f * m.tip + mix(fl0, 0.42f + 0.5f * stroke + 0.12f * m.fast, g)
        val y = -m.hop * 10f - 1.6f * m.work * beat + 0.6f * m.poke * 3f - g * (6.5f + 1.5f * m.fast - 1.8f * stroke)
        val bow = 1.26f * peck - 1.14f * groom + 1.01f * jet + 0.76f * m.comfort - 0.12f * m.release + 0.34f * m.listen + 0.62f * m.worry + 0.95f * s - 0.16f * m.ask + 0.12f * m.work * sin(m.phase * 2.7f) + 0.08f * m.start + g * (0.42f + 0.05f * stroke)
        val held = if (m.head < 1f) bow * abs(m.head) - 0.3f * (1f - abs(m.head)) else bow
        save(); shift(1f, (1f - m.out) * 46f + y)
        if (g > 0f) { shift(0f, -7f); turn(0.1f * g * (1f - m.fast) + 0.9f * m.body * (1f - m.body)); shift(0f, 7f) }
        if (grain > 0f) {
            for (i in 0..2) {
                val x = -30f + i * 3.8f
                val y = 2f - 3.7f * grain - 1.2f * sin(grain * Pi)
                pill(x, y, 3.1f, 2.2f, w1, 1f, 0.5f * (i - 1))
            }
        }
        if (jet > 0f) { shift(-4f * glide, -9f * glide); turn(-0.15f * glide) }
        // The narrow underside folds up under the plane without poking through its keel.
        if (jet > 0f) {
            save()
            shift(0f, -7f); grow(1f, 1f - 0.8f * jet * jet); shift(0f, 7f)
        }
        val turns = m.body < 1f
        if (turns) { shift(m.body - 1f, 0f); save(); grow(mix(0.6f, 1f, m.body), 1f) }
        val wx = 5.5f - 2f * s + 14f * jet + 8f * show
        val wy = mix(-15.5f - 14f * flap, -10.6f, jet)
        // Fold the train into the fan before the near panels spread.
        if (first > 0f) {
            if (turns) { restore(); save(); grow(sided(m.tail, 0.3f), 1f) }
            growCrease(m, wx, wy)
            if (turns) { restore(); save(); grow(mix(0.6f, 1f, m.body), 1f) }
        }
        if (fan > 0f) for (i in 0..4) {
            save(); shift(6.5f, -5f); turn(0.99f + (i - 2f) * 0.37f * fan)
            val h = 14f + (11f - 1.5f * i) * fan
            begin(); move(0f, 0f); to(-4f * fan, -h + 3f); to(0f, -h); to(4f * fan, -h + 3f); close()
            fill(if (i % 2 == 0) w0 else w1)
            begin(); move(0f, 0f); to(0f, -h); to(4f * fan, -h + 3f); close(); fill(crest)
            restore()
        }
        begin(); move(-3.6f, -7f); to(6f, -6.4f); to(wx + 4.5f, wy + 2.6f); close(); fill(tint(w0, deep, 0.35f)); if (turns) { restore(); save(); grow(sided(m.tail, 0.3f), 1f) }
        begin(); move(4.5f, -7.3f)
        to(22f - 3f * jet, -17.5f + 5f * s + 5f * m.worry + 6.5f * jet); to(9.5f, -3f); close(); fill(w0); begin(); move(22f - 3f * jet, -17.5f + 5f * s + 5f * m.worry + 6.5f * jet); to(9.5f, -3f); to(3.4f, -1.6f)
        close(); fill(w1); if (turns) { restore(); save(); grow(mix(0.6f, 1f, m.body), 1f) }; begin(); move(-8f, -7.4f); to(1.4f, 0f); to(1f, -9.4f); close(); fill(w1); begin(); move(1f, -9.4f); to(1.4f, 0f); to(10.6f, -4f); close()
        fill(w0); begin(); move(-8f, -7.4f); to(1.4f, 0f); to(-4f, -1.2f); close(); fill(tint(w0, deep, 0.3f)); if (turns) { restore(); save(); grow(sided(m.head, 0.3f), 1f) }; save(); shift(-5.6f, -6.4f); turn(-held); begin()
        move(2.4f, -0.6f); to(-1.6f, 1.2f); to(-9.6f, -17.4f); close(); fill(crest); begin(); move(2.4f, -0.6f); to(-9.6f, -17.4f); to(-7f, -18.4f); close(); fill(w1)
        save(); shift(-8.6f, -17.9f); turn(-0.49f * groom + held * 0.55f - 0.1f * m.gy + 0.15f * groom * sin(18f * m.t) + 0.52f * jet); begin(); move(2.2f, -1.4f); to(-0.4f, 3f); to(-10f, 3.2f); close(); fill(crest); begin()
        move(2.2f, -1.4f); to(-10f, 3.2f); to(-3f, -1.8f); close(); fill(w1); eye(m, -1.8f, 0.5f, 1.5f, 2.2f, deep)
        if (first > 0f && worn.bare) for (i in 0 until 3) {
            save(); shift(1.6f, -1f); turn(0.5f + 0.5f * i + 0.12f * habit(m, 2.6f, 0.1f * i) - 0.15f * m.ask); grow(first, first); begin(); move(-1.1f, 0.4f); to(0f, -7.6f + 0.9f * i); to(0.2f, 0f); close(); fill(tint(crest, w1, 0.3f * i)); begin(); move(0.2f, 0f); to(0f, -7.6f + 0.9f * i); to(1.5f, 0.4f); close(); fill(tint(w0, w1, 0.2f * i))
            if (third > 0f) shine(0f, -7.6f + 0.9f * i, 0.95f, tint(w1, call, m.ask), third * (1f - 0.5f * s))
            restore()
        }
        head(m, -0.6f, -1.6f, 0f, 8.6f, 0.2f); restore(); neck(m, -4.4f, -9f, 8f, -0.5f); restore(); if (turns) { restore(); save(); grow(mix(0.6f, 1f, m.body), 1f) }; begin(); move(-5f, -8f)
        to(6.4f, -6f); to(wx, wy); close(); across(crest, w1, -4f, 8f); begin(); move(6.4f, -6f); to(wx, wy); to(8f, -8.6f); close(); fill(w0); if (turns) restore()
        if (jet > 0f) {
            restore()
            // The wing folds lengthwise against the beak, then the two sides open into a glider.
            val left = mix(3f, -26f, jet)
            val top = -6f - 12f * jet - 2.4f * glide
            val right = mix(3f, 21f, jet)
            begin(); move(left, -7f); to(right, top); to(right - 6f * jet, -5.8f); close(); fill(w0)
            begin(); move(left, -7f); to(right, -7f); to(right - 8f * jet, -7f + 8.2f * jet); close(); fill(crest)
            begin(); move(left, -7f); to(right - 9f * jet, -7f); to(3f + 2f * jet, -7f + 8.6f * jet); close(); fill(w1)
        }
        restore()
    }
}

/** A second pair of wings behind the first, and a train of folded feathers. */
private fun Pen.growCrease(m: Mood, wx: Float, wy: Float) {
    val low = 5f * clamp(m.sleep) + 5f * m.worry
    if (third > 0f) for (i in 0 until 4) {
        val a = 0.62f + 0.3f * i + 0.05f * sin(m.t * 1.3f + i) + 0.12f * m.glad * sin(m.t * 9f + i) + low * 0.05f - 0.1f * habit(m, 3.2f, 0.08f * i)
        val long = (24f - 1.6f * i) * third * (1f - 0.82f * m[Part.Jet] - 0.65f * m[Part.FanTail] - 0.32f * m[Part.Groom])
        save(); shift(6.6f, -4.4f); turn(min(a, 1.5f)); begin(); move(-1.9f, 0f); to(0f, -long); to(0.3f, -2f); close(); fill(tint(w1, crest, 0.2f * (i % 2))); begin(); move(0.3f, -2f); to(0f, -long); to(2.1f, 0f); close(); fill(tint(w0, deep, 0.2f + 0.1f * i))
        begin(); move(-2f, -long + 3.4f); to(0f, -long - 1.8f); to(2f, -long + 3.4f); to(0f, -long + 5.6f); close(); fill(tint(w2, crest, 0.3f)); shine(0f, -long + 2.4f, 0.95f, tint(w1, call, m.ask), third * (1f - 0.5f * m.sleep)); restore()
    }
    if (second > 0f) {
        val bx = mix(3f, wx + 10.6f, second)
        val by = mix(-7f, wy * 0.86f - 0.6f, second)
        begin(); move(0f, -7f); to(10f, -5.6f); to(bx, by); close(); fill(tint(w2, deep, 0.25f)); begin(); move(10f, -5.6f); to(bx, by); to(11f, -7.6f); close(); fill(w2)
        val fx = mix(-1f, wx - 8.2f, second)
        begin(); move(-4.6f, -7.4f); to(3f, -7f); to(fx, by + 0.6f); close(); fill(tint(w2, crest, 0.25f)); begin(); move(-1f, -7f); to(3f, -7f); to(fx, by + 0.6f); close(); fill(tint(w0, w2, 0.6f))
    }
}

/** A hare from one sheet of paper. */
internal object FoldDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val wo = clamp(m.worry)
        val letter = m[Part.Letter]
        val close = m[Part.Flap]
        val root = m[Part.Root]
        val bite = m[Part.Bite]
        val stamp = m[Part.Stamp]
        val hit = m[Part.Heel]
        val sq = 1f - 0.02f * sin(m.t * 2f) - 0.38f * s - 0.12f * wo + 0.06f * m.ask - 0.2f * m.poke
        val lift = 6f * m.ask + 2.4f * stamp - 3.2f * root + 1.4f * bite - 14f * letter + 1.5f * m.release
        val a = -0.34f * root - 0.09f * bite + 0.24f * stamp - 0.22f * m.listen + 0.12f * m.work * sin(m.phase * 3f) - 0.25f * wo - 0.1f * m.gy
        val run = m.phase * 0.42f
        val g = m.go
        // It never walks. It pushes off with its hind legs, flies with its ears laid back, and comes down on its front ones.
        val air = g * (3.6f + 3.4f * m.fast) * max(0f, cos((m.step - 0.46f) * 2f * Pi))
        val pitch = g * (0.1f + 0.09f * m.fast) * cos((m.step - 0.28f) * 2f * Pi)
        // Where there is little room it lays its ears flat, so that its face is seen and not only them.
        val low = clamp((1f - m.out) * 3f) * smooth(m.out, 0.1f, 0.45f)
        save(); shift(0f, (1f - m.out) * 48f - m.hop * 8f - (9.5f - 8.5f * third) * low)
        if (g > 0f) { for (i in 0 until 2) limb(m, 2 * i + 1, air); for (i in 0 until 2) limb(m, 2 * i, air); shift(6f * m.body, -5f - air - 3f * g); turn(pitch); grow(1f + 0.1f * g * m.fast * cos((m.step - 0.42f) * 2f * Pi), 1f); shift(-6f * m.body, 5f) }
        grow(1f + (1f - sq) * 0.35f, 1f)
        fun tone(k: Float, l0: Float) {
            val l = clamp(l0 + clamp(m.work) * bell((part(run - k * 0.075f) - 0.5f) * 5f) * 0.45f)
            val c = pick(l < 0.33f, tint(deep, w0, 0.4f + l * 1.8f), pick(l < 0.7f, tint(w0, w1, (l - 0.33f) / 0.37f), tint(w1, crest, (l - 0.7f) / 0.3f)))
            fill(tint(tint(c, ground, 0.10f + 0.35f * s), furLo, 0.35f * wo))
        }
        fun on(x: Float, y: Float) {
            to(x, y * sq - pick(x < 4f, lift * clamp(-y / 20f), lift * 0.4f * clamp(-y / 20f)))
        }
        fun tri(a0: Float, b0: Float, c0: Float, d0: Float, e0: Float, f0: Float, k: Float, l: Float) {
            begin(); move(a0, b0 * sq - pick(a0 < 4f, lift * clamp(-b0 / 20f), lift * 0.4f * clamp(-b0 / 20f))); on(c0, d0); on(e0, f0); close(); tone(k, l)
        }
        val base = 1.22f * letter + 0.62f * m.comfort - 0.46f * m.release + 0.3f + 0.24f * m.comfort - 0.22f * m.listen - 0.25f * m.ask + 1.15f * wo + 1.3f * s - 0.15f * m.glad + m.poke + (0.75f * g * m.fast + 0.2f * g) * (1f - low) + 1.15f * low
        val tw = 0.28f * m.tip + 0.05f * sin(m.t * 1.3f) + bell((part(m.t / 3.7f) - 0.5f) * 26f) * 0.35f
        fun ear(x: Float, y: Float, b: Float, l: Float, z: Float, k: Float) {
            save(); shift(x - 2f * m.listen, (y + 2f * wo + 3f * s) * sq - lift); turn(b)
            val front = k > 1f
            val bent = if (front) m[Part.LeftTip] else m[Part.RightTip]
            val fold = clamp(bent + (if (front) 0.55f else 0.2f) * m.comfort)
            // A shared crease stays attached at both ends as the point folds down.
            turn((if (front) -1.12f else 0.69f) * fold * (1f - letter))
            val angle = (if (front) -2.05f else 1.98f) * fold
            val yMid = -7.4f * z
            val tipX = 10.1f * z * sin(angle)
            val tipY = yMid - 10.1f * z * cos(angle)
            val seam = 0.4f + 0.4f * fold
            val left = -2.5f * (1f - 7.4f / 17.5f)
            val right = 3.1f
            begin(); move(-2.5f, 0f); to(left, yMid); to(seam, yMid); to(0.4f, -0.4f); close()
            tone(k, l + 0.25f)
            begin(); move(0.4f, -0.4f); to(seam, yMid); to(right, yMid); to(2.2f, 0.6f); close()
            tone(k + 1f, l - 0.12f)
            begin(); move(left, yMid); to(tipX, tipY); to(seam, yMid); close()
            tone(k, l + 0.25f - 0.36f * fold)
            begin(); move(seam, yMid); to(tipX, tipY); to(right, yMid); close()
            tone(k + 1f, l - 0.12f + 0.45f * fold)
            restore()
        }
        if (letter > 0f) {
            save(); shift(5f, -6f); grow(1f - 0.45f * letter, 1f - 0.72f * letter)
            shift(-5f, 6f)
        }
        val turns = m.body < 1f
        round(m.head, -3f, 0.55f) { ear(-0.4f, -20f, base + 0.3f + tw + 0.55f * wo + 0.1f * m.work * sin(m.phase * 5f), 0.3f, 1f, 0f) }
        if (turns) { save(); shift(6f * m.body, 0f); grow(mix(0.6f, 1f, m.body), 1f); shift(-6f, 0f) }
        tri(15f, -5f, 20f + 2f * hit, -9f - 3f * stamp, 17f, -11f, 2f, 0.95f)
        tri(1f, 0f, 15.5f, 0f, 8.5f, -8.5f, 3f, 0.18f); tri(15.5f, 0f, 17.5f, -8f, 8.5f, -8.5f, 4f, 0.34f); tri(17.5f, -8f, 10.5f, -16.5f, 8.5f, -8.5f, 5f, 0.55f)
        tri(10.5f, -16.5f, 0f, -15f, 8.5f, -8.5f, 6f, 0.7f); tri(0f, -15f, 1f, 0f, 8.5f, -8.5f, 7f, 0.42f); tri(0f, -15f, 1f, 0f, -5.5f, 0f, 8f, 0.24f)
        tri(0f, -15f, -5.5f, 0f, -6.5f, -12f, 9f, 0.52f); tri(-5.5f, 0f, -10.5f, 0f, -5.8f, -4.5f, 10f, 0.8f)
        if (first > 0f) {
            for (i in 0 until 4) {
                val y = (-13.4f + 3.1f * i + 2f * wo + 2.4f * s) * sq - lift * 0.55f
                val o = -5.6f + 0.5f * i
                begin(); move(o + 3f, y - 2f * sq); to(o - (5.2f - 1.1f * i) * first, y + 2.4f * sq); to(o + 2f, y + 3f * sq); close(); tone(3f + i, 0.95f - 0.2f * i)
            }
            begin(); move(17f, -11f * sq); to(17f + 6.4f * first, (-11f - 5.6f * first) * sq); to(19.4f, -7f * sq); close(); tone(3f, 0.98f); begin(); move(15f, -5f * sq); to(17f + 6.4f * first, (-6.4f - 2f * first) * sq); to(19f, -8f * sq); close(); tone(2f, 0.72f)
        }
        if (turns) restore()
        round(m.head, -3f, 0.55f) { ear(-3.2f, -20.5f, base - 0.02f - tw * 0.6f - 0.12f * m.work * sin(m.phase * 5f + 1f), 0.55f, 1.08f, 11f) }
        round(m.body, 6f, 0.7f) { back(m, 10.4f, -11f * sq, 0.6f, -13.6f * sq, 0.92f) }
        if (root > 0f) {
            save(); shift(-14.6f, 12f - 21.6f * root + 1.1f * bite); turn(0.64f)
            begin(); move(-4f, 0f); to(0f, 14f); to(4f, 0f); close(); fill(snow)
            begin(); move(-2.8f, 0f); to(0f, 14f); to(0f, 1f); close(); fill(w0)
            for (i in -1..1) {
                begin(); move(0f, 2f); to(i * 4f - 1f, -6f + 2f * abs(i)); to(i * 4f + 1f, -4f + 2f * abs(i)); close()
                fill(if (i == 0) w2 else crest)
            }
            restore()
        }
        save(); if (m.head < 1f) { shift(-3f * m.head, 0f); grow(sided(m.head, 0.6f), 1f); shift(3f, 0f) }; neck(m, -2.4f - m.listen, (-11.6f + wo + 2.4f * s) * sq - lift * 0.8f, 12f, 0.12f)
        shift(-2f - 2f * m.listen, (-15f + 2f * wo + 3f * s) * sq - lift); turn(a); grow(1f, sq); begin(); move(-3.5f, 4f); to(4f, 2f); to(4.4f, -4f); close()
        tone(13f, 0.36f); begin(); move(-3.5f, 4f); to(4.4f, -4f); to(-0.5f, -8f); close(); tone(14f, 0.6f); begin(); move(-3.5f, 4f); to(-0.5f, -8f); to(-6.5f, -5.5f)
        close(); tone(15f, 0.74f); begin(); move(-3.5f, 4f); to(-6.5f, -5.5f); to(-10.6f, -0.8f); to(-9.4f, 2.4f); close(); tone(16f, 0.9f); begin(); move(-10.6f, -0.8f)
        to(-9.4f, 2.4f); to(-8.8f, 0f); close(); tone(17f, 0.3f); eye(m, -3.9f, -2.2f, 2.2f, 3.3f, deep)
        if (second > 0f && worn.bare) for (i in 0 until 2) {
            save(); shift(-3.4f + 2.6f * i, -5.6f + 0.6f * i); turn(-0.34f + 0.62f * i + 0.06f * habit(m, 3f) - 0.3f * wo); grow(second * (1f - 0.98f * letter) * (0.72f + 0.28f * third), second * (1f - 0.98f * letter) * (0.72f + 0.28f * third))
            val c = tint(crest, furHi, 0.35f)
            begin(); move(-1.1f, 1f); to(-1.6f, -6f); to(0.4f, -11.6f); to(0.7f, -6f); to(1.1f, 1f); close(); fill(c); begin(); move(-1.4f, -4f); to(-5f, -8.4f); to(-1f, -6.6f); close(); fill(tint(c, w1, 0.35f))
            if (third > 0f) {
                begin(); move(0.6f, -5.4f); to(4.2f * third, -10f); to(0.7f, -8f); close(); fill(tint(c, w1, 0.5f)); begin(); move(-1.2f, -7.6f); to(-3.4f * third, -12.6f); to(-0.2f, -9.8f); close(); fill(c)
                shine(0.4f, -11.6f, 1.05f, tint(w1, call, m.ask), third * (1f - 0.5f * s)); shine(-5f, -8.4f, 0.95f, tint(w1, call, m.ask), third * (1f - 0.5f * s)); shine(4.2f, -10f, 0.95f, tint(w1, call, m.ask), third * (1f - 0.5f * s))
            }
            restore()
        }
        head(m, -0.8f, -5.8f, -1.4f, 10.4f, -0.12f); restore(); restore()
        if (stamp > 0f) {
            val knee = 8.5f - 4.8f * stamp
            val toe = 1f - 10.4f * stamp
            val heel = -0.3f - 3.6f * (stamp + hit)
            val hip = -8.5f * sq - 0.17f * lift
            // The outer face of the haunch folds down over the shin.
            begin(); move(knee, hip); to(13.5f, -1.2f); to(knee + 2f, heel); to(toe, heel); close()
            fill(tint(w0, w1, 0.35f * stamp))
            begin(); move(knee, hip); to(knee + 2f, heel); to(toe, heel); close()
            fill(tint(w0, crest, 0.68f * stamp))
            begin(); move(10.5f, -16.5f * sq - 0.33f * lift); to(knee, hip); to(13.5f, -1.2f); close()
            tone(5f, 0.55f)
        }
        if (letter > 0f) {
            restore()
            // The body opens into four triangular panels. The last panel swings over the front.
            val left = mix(5f, -14f, letter)
            val right = mix(5f, 24f, letter)
            val top = -16.8f * letter
            begin(); move(left, 0f); to(left, top); to(right, top); to(right, 0f); close(); fill(w0)
            begin(); move(left, top); to(5f, 0.42f * top); to(right, top); close(); fill(deep)
            begin(); move(left, 0f); to(5f, 0.64f * top); to(right, 0f); close(); fill(w1)
            begin(); move(left, top); to(5f, top - 11f * letter * (1f - 2f * close)); to(right, top); close(); fill(tint(crest, w2, close))
            if (close > 0.5f) {
                val reach = 2f * close - 1f
                begin(); move(5f, top + 6f * reach); to(8f, top + 10f * reach); to(5f, top + 14f * reach); to(2f, top + 10f * reach); close(); fill(w0)
            }
        }
    }

    /** Folded from two pieces, and long behind. */
    private fun Pen.limb(m: Mood, i: Int, air: Float) {
        val hind = i > 1
        val far = i % 2 == 1
        val x = hip(m, i, if (hind) 12f else -3.5f)
        val y = -8f - air
        val u = mix(x, m.foot(i), m.go)
        val v = high(m, i, air) * m.go
        val k = if (hind) 3.6f else 2.4f
        val kx = (x + u) / 2f + (if (hind) 2.6f else -1.4f) * m.body
        val ky = (y + v) / 2f - 1f
        val light = tint(if (far) deep else w0, w1, if (far) 0.3f else 0.45f)
        val dark = tint(w0, deep, if (far) 0.6f else 0.25f)
        begin(); move(x - k, y); to(x + k, y - 1f); to(kx + 1.4f, ky); to(kx - 1f, ky + 1f); close(); fill(dark, clamp(m.go * 3f))
        begin(); move(kx - 1.2f, ky - 1f); to(kx + 1.4f, ky); to(u + 1.2f, v); to(u - (if (hind) 5f else 3.2f) * m.body - 1f, v); close(); fill(light, clamp(m.go * 3f))
    }
}
