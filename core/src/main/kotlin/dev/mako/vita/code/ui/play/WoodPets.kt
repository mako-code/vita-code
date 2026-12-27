package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.care.Prop
import dev.mako.vita.code.ui.play.care.prop
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Pets from the wood. Lengths are in dp from the seat of the pet on the edge, up is negative.

/** A fox with its brush curled around its haunch. */
internal object TodDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val dig = pow(0.5f + 0.5f * sin(m.phase * 5f), 2f) * m.work
        val sweep = m[Part.Sweep]
        val paws = m[Part.Scrabble]
        val shovel = m[Part.Shovel]
        val dive = m[Part.DiveDown]
        val hind = m[Part.HindFeet]
        val flick = m[Part.Blow]
        val leaf = m[Part.Leaf]
        val duck = m[Part.Gather] * 6f + dive * 43f + 4.6f * paws + 1.5f * shovel + 2.1f * sweep
        val rise = -13f + duck - 2f * m.release - 9f * m.ask - 5f * m.glad - 1.5f * m.listen + 5f * m.worry + 5.5f * s + 9f * m.poke + 7f * dig - m.hop * 5f
        val g = m.go
        val leap = leaps(m, 0.1f) * g
        // Under way all of it comes up, and it trots along the edge.
        val air = g * (1.2f + 1.6f * m.fast) * abs(sin(m.step * 2f * Pi + 0.5f))
        save(); shift(0f, (1f - m.out) * 44f)
        val wag = 0.30f * m.comfort * sin(m.t * 6.7f) - 0.52f * m.release + 0.23f * shovel + 0.32f * m.tip - 0.045f * m.comfort + sin(m.phase * 5.4f + 1f) * m.work * 0.42f + sin(m.t * 9f) * m.glad * 0.4f + 0.1f * sin(m.t * 1.3f)
        val hip = (24.5f - 10.2f * dive - 7.6f * sweep - 1.8f * m.comfort) * m.tail
        val base = -3f - 2.4f * dive + 1.4f * s
        fun tail(angle: Float, size: Float, light: Float, curl: Float = 0f) {
            save(); shift(mix(hip, 13f * m.body, g), mix(base, -14.5f - air, g))
            if (m.tail < 1f) grow(sided(m.tail, 0.4f), 1f)
            turn(angle + g * 0.98f); grow(size, size * (1f - 0.15f * g))
            // The fan narrows at its root. Only the white end bends over the muzzle.
            begin(); move(-2.2f, 1.7f)
            curve(-8.6f, -2f, -9.6f + 2.3f * curl, -15.6f, 1.4f + 2.4f * curl, -24.4f)
            curve(9.2f + 1.8f * curl, -18.4f, 9.2f + 0.4f * curl, -6.8f, 3.9f, -1.2f)
            quad(0.7f, 2.3f, -2.2f, 1.7f); close()
            glow(-3.2f, -6.3f, 7.5f, coal, 0.46f)
            down(w1, w0, -21f, 1f)
            save(); clip()
            if (light > 0f) for (i in 0 until 3) { begin(); move(-1f + i * 1.6f, 2f); quad(-6.4f + i * 5.6f, -7f, -3.4f + i * 3.4f, -19f); stroke(crest, 0.8f, 0.6f * light * (1f - 0.5f * s)) }
            begin(); move(-12f, -17.5f)
            to(-5f, -15.6f); to(-2f, -18.8f); to(1.6f, -15.4f); to(5f, -18.4f); to(12f, -16f); to(12f, -32f); to(-12f, -32f); close(); fill(snow); restore()
            if (light > 0f) shine(1.4f + 2.4f * curl, -23.6f, 1.3f, tint(w1, call, m.ask), light * (1f - 0.45f * s))
            restore()
        }
        val lean = mix(0.39f + wag + 0.55f * m.worry + 0.5f * s - 0.16f * m.ask, 0.42f + 0.12f * shovel, dive)
        val fan = (1f - 0.45f * s - 0.35f * m.worry) * (1f - 0.82f * sweep)
        if (third > 0f) tail(lean - (0.96f + 0.08f * sin(m.t * 1.1f + 2f) + 0.2f * habit(m, 3.3f, 0.2f)) * fan * third - 0.2f * wag, 0.8f * third, third)
        if (second > 0f) tail(lean - (0.5f + 0.06f * sin(m.t * 1.2f + 1f) + 0.14f * habit(m, 3.3f, 0.1f)) * fan * second - 0.1f * wag, 0.92f * second, third)
        // The back rises between the ears and the feet as it tumbles over.
        if (g < 1f) {
            save(); shift(0f, 22f * g)
            val h = -9.5f - 6.4f * dive + 2.5f * s
            val left = -10.6f + 8.6f * dive
            val top = min(h, rise + 1.6f)
            begin(); move(left, 3.4f)
            curve(left - 1.4f, top + 5.4f * dive, -3f, top - 4.1f * dive, 6f, h - 1.7f * dive)
            curve(hip - 3f, h + 1.2f * dive, hip + 3.8f, h + 1f + 4f * dive, hip + 3.6f, base + 1f)
            quad(hip + 3f, 4f, hip - 6f, 4f); close()
            down(tint(w0, w1, dive), tint(deep, w0, dive), h, 5f)
            restore()
        }
        if (hind > 0f) {
            // Head first into the snow. The two dark socks kick in opposite directions.
            save(); shift(0f, 17f * (1f - hind))
            for (i in -1..1 step 2) {
                val heel = 7f + 7f * i + 3f * shovel
                val high = -10f - 12f * hind + 4f * i * shovel
                val thigh = 7f + 4.1f * i
                begin(); move(thigh - 3.8f, -6.8f)
                curve(thigh - 5.2f, -12.4f, heel - 3.1f, high + 4f, heel - 2.9f, high)
                to(heel + 2.9f, high); quad(heel + 4.2f, -11.2f, thigh + 3.6f, -6.8f)
                quad(thigh, -3f, thigh - 3.8f, -6.8f); close(); down(w0, w1, high, -6f)
                save(); shift(heel - 0.5f, high); turn(-0.4f + 0.32f * shovel)
                pill(0f, 0f, 7.4f, 9.4f, deep)
                dot(0f, 0.8f, 1.95f, fur)
                for (toe in -1..1) dot(toe * 1.94f, -2.25f + 0.66f * abs(toe), 0.8f, fur)
                restore()
            }
            restore()
        }
        if (g > 0f) runs(m, g, air)
        save(); shift(-14f * g * m.head + 5.2f * dive - 3.7f * sweep + 3f * m[Part.Snout] + 1.3f * shovel, mix(rise, -21.5f - air * 0.7f, g)); if (g > 0f) { val small = mix(1f, 0.84f, g); grow(small, small) }; turn(0.94f * dive - 0.23f * m[Part.Snout] + 0.16f * flick + 0.16f * sweep + 0.11f * shovel - 0.05f * m.listen + 0.05f * sin(m.t * 1.1f) + 0.09f * sin(m.phase * 5f) * m.work)
        fun ear(k: Float) {
            val fold = 0.32f * paws + 0.4f * leaf - 0.42f * m.release + 0.32f * dive + 0.72f * m.worry + 0.5f * s + 0.3f * m.poke + 0.34f * g * m.fast
            val tw = 0.2f * m.tip * k + 0.23f * m.comfort + 0.1f * m.start + 0.09f * bell((part(m.t * 0.27f + 0.3f * k) - 0.5f) * 24f)
            save(); shift(k * 8f, -5.5f); turn(k * (0.16f + fold + tw))
            if (first > 0f) {
                taper(k * 1.5f, -11.6f, k * 0.6f, -4f * first, k * 2.6f, -7.6f * first, 3.2f, snow, first)
                grow(1f + 0.06f * first, 1f + 0.1f * first)
            }
            begin(); move(-5.2f, 3f); quad(-3.6f, -7f, k * 1.6f, -13.4f); quad(4.4f, -6f, 5.2f, 3f); close()
            down(w1, w0, -13f, 3f); stroke(deep, 0.6f, 0.52f); begin(); move(-2.5f, 1.6f); quad(-1.6f, -4.4f, k * 0.9f, -8.6f); quad(2f, -4f, 2.7f, 1.6f); close(); fill(deep)
            restore()
        }
        ear(-1f); ear(1f)
        if (first > 0f) for (i in 0 until 6) {
            val k = pick(i < 3, -1f, 1f)
            val n = i % 3
            taper(k * (12.4f - 2.6f * n), 1.4f + 2.2f * n, k * 3f, 1.6f + n * 0.5f, k * (6.4f - 1.2f * n), 4.4f + 0.9f * n, 5.4f, pick(n == 1, snow, tint(w1, w0, 0.4f * n)), first)
        }
        begin(); move(0f, -9.6f); curve(7f, -9.8f, 12f, -5.5f, 15.6f, 1.6f); curve(12f, 5.6f, 5.4f, 9.5f, 0f, 13.4f)
        curve(-5.4f, 9.5f, -12f, 5.6f, -15.6f, 1.6f); curve(-12f, -5.5f, -7f, -9.8f, 0f, -9.6f); close(); down(w1, w0, -9f, 13f); save(); clip()
        for (i in 0 until 2) {
            val k = i * 2f - 1f
            begin(); move(k * 17f, 0.5f); curve(k * 9.5f, -1f, k * 4.2f, 2.4f, k * 1.2f, 8.4f); to(0f, 14f); to(k * 17f, 14f); close(); fill(snow)
        }
        restore()
        if (second > 0f) {
            for (i in 0 until 3) { val k = i - 1f; taper(k * 1.3f, -2.4f, k * 1.4f, -2.2f, k * 2.7f, -5.6f + 1.4f * abs(k), 1.7f, tint(crest, call, 0.6f * m.ask), second) }
            if (third > 0f) glow(0f, -5f, 7f, tint(w1, call, m.ask), 0.7f * third * (1f - 0.6f * s) * (0.45f + 0.55f * dark))
        }
        eyes(m, 0f, -0.4f, 6.1f, 2.7f, 3.9f, pupil); lens(m, m.gx * 0.6f, -0.4f, 6.1f, 4f); begin(); move(-2.4f, 9.4f); quad(0f, 8f, 2.4f, 9.4f); quad(1.4f, 12.6f, 0f, 12.8f)
        quad(-1.4f, 12.6f, -2.4f, 9.4f); fill(pupil); if (worn.head == Thing.headphones) head(m, 0f, -8f, 1f, 27f) else head(m, 0f, -8.2f, 0f, 12.6f); restore()
        // One depth order at every angle, including the first few degrees of the sweep.
        tail(mix(lean, -1.34f, sweep), 1f + 0.38f * sweep, third, sweep)
        if (leaf > 0f) {
            // A leaf on its nose is sent over its shoulder by one sneeze.
            val land = 1f - leaf
            save(); shift(3f + 6f * m[Part.Snout] + 33f * flick - 7f * land,
                -2f + 24f * land - 20f * sin(flick * Pi) * leaf - 2f * flick)
            turn(0.64f + 0.7f * land + 5.4f * flick)
            begin(); move(0f, 0f); curve(-6f, -3f, -4.4f, -9f, 0f, -12f)
            curve(5.2f, -8.5f, 5f, -3f, 0f, 0f); close()
            down(snow, tint(snow, crest, 0.42f), -12f, -1.6f); stroke(deep, 1.1f)
            line(0f, 1.4f, 0f, -8.4f, deep, 1f)
            line(0f, -4f, 2.2f, -6.4f, deep, 0.75f)
            restore()
        }
        if (m.work > 0.1f) {
            for (i in 0 until 9) {
                val q = part(m.phase * 0.8f + hash(i))
                val dir = pick(hash(i + 7f) < 0.5f, -1f, 1f)
                val px = dir * (7f + 17f * q * (0.5f + hash(i + 3f)))
                val py = -26f * q * (1f - q) * (0.7f + 0.6f * hash(i + 5f))
                dot(px, py + 1f, 0.7f + 0.8f * hash(i + 11f), tint(w0, furLo, hash(i + 13f)), m.work * (1f - q))
            }
        }
        restore()
    }

    private fun g(m: Mood) = clamp(m.go * 1.6f)

    private fun Pen.runs(m: Mood, g: Float, air: Float) {
        val low = air - (1f - g) * 16f
        for (i in 0 until 2) limb(m, 2 * i + 1, air, low)
        save(); shift(0f, -low); if (m.body < 1f) grow(mix(0.5f, 1f, m.body), 1f)
        begin(); move(-13f, -11f); curve(-15f, -17f, -11f, -22f, -5f, -20.6f); curve(1f, -19.4f, 6f, -20.6f, 11f, -20f); curve(16.5f, -19f, 17f, -13f, 13.6f, -9.4f); quad(3f, -10.6f, -5f, -7.6f); quad(-10f, -7f, -13f, -11f); close(); down(w1, w0, -21f, -7f)
        begin(); move(-13.4f, -13f); quad(-9f, -13.6f, -5f, -9.6f); quad(1f, -9f, 5f, -9.6f); quad(-1f, -8.6f, -5f, -7.6f); quad(-10f, -7f, -13.4f, -13f); close(); fill(snow)
        restore()
        for (i in 0 until 2) limb(m, 2 * i, air, low)
    }

    /** Dark socks, as foxes have. */
    private fun Pen.limb(m: Mood, i: Int, air: Float, up: Float) {
        val far = i % 2 == 1
        leg(hip(m, i, if (i > 1) 11f else -9f), -11.5f - up, m.foot(i), high(m, i, air), 11.6f, if (i > 1) 1f else -1f, 3.9f, if (far) tint(w0, deep, 0.5f) else w0, deep, m.go)
    }

    override fun Pen.before(m: Mood) {
        val paws = m[Part.Scrabble]
        val a = clamp(m.ask + m.glad * 0.9f + m.listen + paws + m.comfort + m.release) * m.out * (1f - g(m)) * (1f - m[Part.DiveDown])
        if (a > 0.05f) {
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                val dig = k * m[Part.Shovel]
                val x = k * (9.6f - 2.5f * m.comfort) + 2.3f * dig
                if (paws + m.rub + m.comfort + m.release > 0.001f) {
                    // The wrist stays behind the edge. The toes hook over its front.
                    val grip = smooth(a, 0.06f, 0.65f)
                    if (grip <= 0f) continue
                    val y = -2f - 3.4f * max(0f, -dig) - m.release - 0.95f * k * m.comfort * sin(7f * m.t)
                    save(); shift(x, 0f); grow(grip, grip)
                    begin(); move(-3.2f, 0f)
                    quad(-4.2f, -5.2f, -2.6f * k, y - 4.3f)
                    quad(3.2f, y - 3.4f, 3.4f, 0f); close(); fill(w0)
                    begin(); move(-3.9f, y + 2f); curve(-4.3f, y - 4f, 3.8f, y - 4.6f, 3.9f, y + 1.6f)
                    to(3.1f, 2.4f); quad(0f, 4.4f, -3.1f, 2.4f); close()
                    down(tint(w1, snow, 0.15f), deep, y - 3f, 3f)
                    for (toe in -1..1) {
                        val h = 2.6f - abs(toe) * 0.9f + 2f * max(0f, dig)
                        pill(toe * 2.35f, h * 0.5f, 2.6f, 2.8f + h, tint(w0, deep, 0.58f))
                        dot(toe * 2.35f, h, 0.57f, snow)
                    }
                    restore()
                } else {
                    save(); shift(x, 3.4f - 5.4f * a)
                    begin(); box(-3.5f, -0.5f, 7f, 6.6f, 3.2f); down(w0, deep, -1f, 9f)
                    for (toe in -1..1 step 2) line(toe * 1.1f, 3.6f, toe * 1.1f, 5f, deep, 0.7f)
                    restore()
                }
            }
        }
    }
}

/** An owl. Its head turns where its body does not. */
internal object HushDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val scan = sin(m.phase * 1.6f)
        val turning = m[Part.TurnHead]
        val callOut = m[Part.Call]
        val cover = max(m[Part.CoverLeft], m[Part.CoverRight])
        val ruff = m[Part.Ruff]
        val air = m[Part.Soar]
        val wingbeat = m[Part.Wings]
        val hx = m.gx * 2.4f + scan * 3.4f * m.work
        val tilt = -0.22f * m[Part.CoverLeft] + 0.19f * m[Part.CoverRight] - 0.19f * m.release + 0.22f * m.tip + 0.24f * scan * m.work + 0.12f * m.listen * -1f + 0.20f * m.worry + 0.10f * m.start
        val open = clamp(0.34f * m.comfort + 0.58f * m.release + 0.22f * ruff + 0.33f * abs(m.tip) + m.ask + m.glad * 0.8f + 0.6f * clamp(m.hop) + 0.5f * m.go * m.fast)
        val g = m.go
        save(); shift(0f, (1f - m.out) * 48f - m.hop * 8f - altitude(m))
        val sq = 1f - 0.05f * m.worry - 0.10f * s - 0.12f * m.poke + 0.05f * m.ask - g * 0.09f * cos((m.step - 0.16f) * 2f * Pi)
        grow(1f + (1f - sq) * 0.5f, sq); if (g > 0f) turn((0.1f + 0.14f * m.fast) * m.wind * g)
        fun wing(k: Float, high: Float) {
            val fan = clamp(wingbeat + 0.58f * air)
            val spread = 1.53f * wingbeat +
                open * (1.15f + 0.22f * sin(m.t * 13f) + 0.42f * g * m.fast * sin(m.step * 4f * Pi))
            // The leading edge bows out first. The tips sweep past the side, then over one eye.
            val raised = smooth(high, 0.39f, 1f)
            val sweep = mix(spread, 1.53f, smooth(high, 0f, 0.45f))
            val wide = 1f + 0.44f * fan
            val length = 15.8f + 3.9f * fan
            val x = mix(10.6f + length * sin(sweep), 5.2f, raised)
            val y = mix(-16.8f + length * cos(sweep), -23.6f, raised) - 6.4f * sin(Pi * raised)
            // Interpolate the normal along the bend so neither edge can cross the other.
            val root = -16.8f + 4f * raised
            val bendX = mix(13.7f + 6.2f * sin(sweep), 16.8f, raised)
            val bendY = mix(-9.8f - 9f * sin(sweep), -13f, raised)
            val end = 0.1f + 2.4f * raised + 0.9f * fan
            val dx = cos(sweep) * wide
            val dy = -sin(sweep) * wide
            save(); grow(k, 1f)
            begin()
            for (step in 0..21) {
                val t = (if (step <= 10) step else 21 - step) * 0.1f
                val side = if (step <= 10) 1f else -1f
                val ax = mix(9.4f, bendX, t)
                val ay = mix(root, bendY, t)
                val bx = mix(bendX, x, t)
                val by = mix(bendY, y, t)
                val mx = mix(ax, bx, t)
                val my = mix(ay, by, t)
                val vx = bx - ax
                val vy = by - ay
                val width = mix(2.4f, end, t) + 8.6f * wide * t * (1f - t)
                val scale = width / max(0.1f, kotlin.math.sqrt(vx * vx + vy * vy))
                val px = mx + side * scale * vy
                val py = my - side * scale * vx
                when (step) {
                    0 -> move(px, py)
                    11 -> quad(mx + 1.5f * vx * scale, my + 1.5f * vy * scale, px, py)
                    else -> to(px, py)
                }
            }
            close(); down(furDeep, coal, -18f, 0f)
            if (third + fan + high > 0f) {
                save(); clip()
                for (i in -1..1) {
                    val n = 1.46f * i
                    val from = 0.36f + i * 0.08f
                    begin(); move(mix(mix(10f, x, from) + n * dx, 11.6f + n, raised),
                        mix(mix(-16.8f, y, from) + n * dy, -12.4f, raised))
                    quad(mix(mix(13.4f, x, 0.58f) + n * dx, 11.6f + n, raised),
                        mix(mix(-16.8f, y, 0.58f) + n * dy, -17f - n, raised),
                        x + mix(n * dx - 2f * sin(sweep), n - 0.6f, raised),
                        y + mix(n * dy - 2f * cos(sweep), 2f - n * 0.64f, raised))
                    stroke(tint(furDeep, if (i == 0) w1 else w0, max(third, max(high, fan))), 1.1f * wide)
                }
                restore()
            }
            restore()
        }
        // While changing sides the wrist is clear of the face. Only the raised end comes over the cheek.
        val left = m[Part.CoverLeft]
        val right = m[Part.CoverRight]
        if (g > 0f && m.hop < 0.8f) for (i in 0 until 2) line(-4f + 8f * i, -3f, -4.4f + 8.8f * i + (m.foot(i) + 4.4f - 8.8f * i) * g, m.hop * 8f - 0.4f, w0, 2f, clamp(g * 2f) * clamp(1f - m.hop * 2.4f))
        cape(m, 0f, -19f, 23f, 18.4f)
        wing(-1f, left); wing(1f, right)
        begin(); move(0f, -29f); curve(9.6f, -29f, 12.4f, -19f, 12.2f, -11f); curve(12f, -3.5f, 7f, 0f, 0f, 0f)
        curve(-7f, 0f, -12f, -3.5f, -12.2f, -11f); curve(-12.4f, -19f, -9.6f, -29f, 0f, -29f); close(); down(furLo, furDeep, -28f, 0f); begin(); oval(0f, -8.5f, 8f + 2.8f * ruff, 8.4f)
        fill(fur)
        for (i in 0 until 7) {
            val row = pick(i < 3f, 0f, 1f)
            val puff = 0.48f * ruff + 0.52f * callOut
            val qx = (1f + 0.36f * puff) * pick(i < 3f, (i - 1f) * 4.6f, (i - 4.5f) * 4.2f)
            val h = -11.5f + row * 5f + puff * (1.3f - 0.05f * abs(qx))
            begin(); move(qx - 1.6f - 0.8f * puff, h); quad(qx, h + 2.8f + 1.2f * puff, qx + 1.6f + 0.8f * puff, h); stroke(furDeep, 1.1f, 0.8f)
            if (second > 0f) stroke(tint(w0, w1, 0.6f * row), 1.4f, second)
        }
        if (third > 0f) for (i in 0 until 9) {
            val k = (i - 4f) / 4f
            val on = 0.94f + 0.06f * sin(m.t * 1.7f - i * 0.8f)
            taper(k * 8.4f, -17.4f + 1.4f * (1f - k * k), k * 2.6f, 3.2f, k * (5.2f + 2f * ruff), 6.4f - 2.6f * k * k + 4f * callOut, 4.2f + 1.5f * ruff, tint(pick(i % 2 == 0, w1, w2), crest, 0.35f), third, on * (1f - 0.35f * s))
        }
        back(m, 9.6f, -7f, -8.6f, -16.6f); neck(m, 0f, -15.6f, 18f)
        val profile = sin(turning * Pi)
        val headY = -22.5f + 1.7f * g + 1.2f * m.listen + 2.4f * s + 3.1f * cover - 1.5f * callOut + 3.7f * air + 2.5f * m.comfort
        save(); shift(hx * 0.55f - 1.4f * profile, headY); turn(tilt - 0.12f * profile)
        // The chin rests in the collar. The back of the skull rounds out as it turns away.
        glow(0f, 7.6f, 10.4f, coal, 0.45f)
        val point = -12.9f + 3f * m.worry - 1.4f * turning
        val crown = -9.5f - 1.95f * turning
        begin(); move(-11.6f, point)
        curve(-7.2f, crown + 3f, -5.5f, crown - 1.1f, 0f, crown - 1.1f)
        curve(5.5f, crown - 1.1f, 7.2f, crown + 3f, 11.6f, point)
        curve(10.3f, -8f, 14f, -3.2f, 10.4f, 3.6f)
        curve(8.7f, 6.5f, 5.2f, 8.6f, 0f, 8.9f)
        curve(-5.2f, 8.6f, -9.8f, 6.4f, -11.4f, 2.4f)
        curve(-13.6f, -3f, -10.6f, -7.8f, -11.6f, point); close()
        ball(furLo, furDeep, -3.2f - 4f * profile, -7f, 16f)
        if (turning > 0f) {
            // The mask goes around the left side, revealing the rows of feathers on the nape.
            save(); clip()
            val nape = 25f * (1f - turning)
            for (row in 0..3) for (col in -2..2) {
                val x = nape + 5.3f * col + (row % 2) * 2.6f
                val y = -8.7f + 4.1f * row + x * x * 0.022f
                begin(); move(x - 2.4f, y); quad(x, y + 3.7f, x + 2.4f, y)
                stroke(if (row == 1) w0 else tint(furLo, furDeep, 0.2f), 1.48f)
            }
            shift(-18f * smooth(turning, 0f, 0.8f), 0f)
            grow(1f - 0.45f * turning, 1f)
        }
        begin(); oval(hx * 0.5f - 4.9f, -0.6f, 5.9f, 6.3f); oval(hx * 0.5f + 4.9f, -0.6f, 5.9f, 6.3f); fill(furHi)
        if (m.sleep < 0.55f && m.glad < 0.5f) {
            val c = tint(w1, call, m.ask)
            dot(hx * 0.5f - 4.6f, -0.6f, 3.9f, c, max(0.2f, m.lid)); dot(hx * 0.5f + 4.6f, -0.6f, 3.9f, c, max(0.2f, m.lid))
        }
        eyes(m, hx * 0.5f, -0.6f, 4.6f, 3.3f, 4.6f, pupil); begin(); move(hx * 0.62f - 1.9f, 2.4f); quad(hx * 0.62f, 1.4f, hx * 0.62f + 1.9f, 2.4f)
        quad(hx * 0.62f + 0.9f, 6f, hx * 0.62f, 6.6f); quad(hx * 0.62f - 0.9f, 6f, hx * 0.62f - 1.9f, 2.4f); fill(w0)
        if (callOut > 0f) {
            val x = hx * 0.62f
            begin(); oval(x, 4.9f, 2.45f * callOut, 3.6f * callOut); fill(pupil)
            begin(); move(x - 2.7f, 4.9f); quad(x, 6f + 5.6f * callOut, x + 2.7f, 4.9f)
            stroke(w0, 1.65f, callOut)
        }
        lens(m, hx * 0.5f, -0.6f, 4.9f, 4.6f)
        if (turning > 0f) restore()
        if (first > 0f) for (i in 0 until 4) {
            val k = pick(i < 2, -1f, 1f)
            val n = (i % 2).toFloat()
            val flick = 2.8f * callOut + 1.8f * m.release + 1.6f * habit(m, 2.8f, 0.3f * i) - 3.4f * m.worry - 2f * s
            val visible = 1f - 0.4f * profile - 0.18f * turning
            val root = hx * 0.4f + k * (2.2f + 2.6f * n + 2.1f * turning) - 1.3f * profile
            taper(root, -7f - 1.6f * n, k * (6.6f - 1.6f * n), -1.4f - 1.4f * n, k * (13.6f - 4.6f * n), -5.6f - flick - 1.6f * n, 3.4f, pick(i % 2 == 0, snow, fur), first * visible)
        }
        head(m, -sin(turning * Pi) * 1.8f, -8.6f, -1f, 20f)
        restore()
        for (k in -1..1 step 2) {
            val high = if (k < 0) left else right
            if (high > 0.25f) {
                save()
                val inside = 15f * (1f - smooth(high, 0.25f, 0.66f))
                begin(); box(if (k > 0) inside else -inside - 36f, -40f, 36f, 38f, 0f); clip()
                wing(k.toFloat(), high)
                restore()
            }
        }
        restore()
    }

    private fun altitude(m: Mood) = m[Part.Soar] * (5.4f + 1.45f * m[Part.Wings])

    override fun Pen.before(m: Mood) {
        val u = m.hop * 8f + (1f - m.out) * 48f
        val air = m[Part.Soar]
        if (air > 0f) { save(); shift(0f, -altitude(m) - 0.9f * air) }
        if (second > 0f && u < 6f && m.go < 0.99f) for (i in 0 until 3) {
            val k = i - 1f
            val sway = 0.04f * sin(m.t * 1.4f) + 0.1f * habit(m, 3.1f)
            save(); shift(k * 2.8f, 0f); turn(-k * (0.13f + air * 0.55f) + sway); begin(); box(-2.3f, -2f * air, 4.6f, (10.5f - 1.5f * abs(k)) * second + 2f * air, 2.2f); fill(furDeep, clamp(1f - u * 0.3f) * (1f - m.go))
            for (j in 0 until 2) line(-1f, (4.4f + 3f * j) * second, 1f, (4.4f + 3f * j) * second, tint(w1, w0, 0.4f * j), 1.2f, second * clamp(1f - u * 0.3f) * (1f - m.go))
            restore()
        }
        if (u < 6f) {
            if (m.go == 0f && air > 0f) for (k in -1..1 step 2) {
                begin(); move(3.1f * k, -1.3f - 4f * air); quad(k * 8.2f, -1.3f - 5.3f * air, k * 9.9f, -1.2f - air)
                quad(k * 6.4f, 0.8f - air, 3.6f * k, -1.1f); close(); fill(furDeep, clamp(1f - u * 0.3f))
            }
            for (i in 0 until 6) {
                val k = i - 2.5f
                val side = pick(i < 3f, -1.2f, 1.2f)
                pill(k * 2.9f + side + (if (m.go > 0f) (m.foot(i / 3) + 4.4f - 8.8f * (i / 3)) * m.go else 0f), 0.8f - u - 1.6f * air, 2.1f, 5f - 1.4f * air, w0, clamp(1f - u * 0.3f))
            }
        }
        if (air > 0f) restore()
    }
}

/** A hedgehog that rolls along the edge while it works. */
internal object BurrDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val g = m.go
        // Slowly it scurries. When it is in a hurry, or turns round, it rolls up.
        val stand = m[Part.Stand]
        val shake = m[Part.ShakeOff]
        val roll = m[Part.RollAlong]
        val ball = clamp(m[Part.Ball])
        val rock = m[Part.Rock]
        val quills = m[Part.Quills]
        val rolls = max(ball, clamp(max(1.5f * m.fast * g - 0.15f, 1.7f * (1f - m.body))))
        val working = m.work * (1f - max(max(stand, quills), ball))
        val ballof = clamp(max(max(working * 1.15f, m.poke * 1.3f), rolls))
        val way = 17f * sin(m.phase * 1.25f) * working - 16f * roll + 7f * rock + 1.3f * shake
        val far = m.x * m.side / 11f
        // Every second spine is alike, so nobody sees where it is counted from anew.
        val rot = way / 9.6f + part(far / 0.6283f) * 0.6283f * rolls * rolls
        val un = 1f - ballof
        val bristle = 1f + 0.19f * quills + 0.04f * shake - 0.20f * m.comfort + 0.11f * m.release + 0.055f * m.tip + 0.20f * m.worry + 0.14f * m.ask + 0.10f * m.start + 0.03f * sin(m.t * 2f)
        save(); shift(way, (1f - m.out) * 44f - m.hop * 9f - 1.2f * abs(sin(m.phase * 2.5f)) * m.work - 2.6f * rolls * g * abs(sin(far * 0.5f)) - 0.8f * g * (1f - rolls) * abs(sin(m.step * 2f * Pi)))
        val cx = 3f * un * m.body + 2.4f * stand
        val cy = -11f - 1.5f * stand + 1.8f * m.comfort
        fun coat() {
            shift(cx, cy)
            grow(1f + 0.16f * un, 1f - 0.02f * un - 0.10f * s)
            turn(rot * clamp(max(working * 2f, rolls)) + 0.12f * shake + 0.16f * m.comfort * sin(m.t * 4f))
        }
        // Long tips sit behind the head. Only the short coat is cut to the shape of the cheek.
        if (first > 0f) {
            save(); coat()
            for (i in 0 until 20) {
                val a0 = mix(-Pi, Pi, (i + 0.25f) / 20f)
                val low = un * bell((abs(a0) - Pi) * 0.9f)
                val forward = un * smooth(-cos(a0 + 0.12f), 0.14f, 0.52f)
                val long = (13f + (3.2f + 1.6f * third) * first + 1.1f * sin(i * 2.4f)) * bristle * (1f - 0.62f * low) * (1f - 0.55f * forward) + 0.9f * habit(m, 2.7f, i * 0.05f)
                val floor = mix(clamp((9f - 1.6f * m.comfort) / max(0.1f, long * sin(a0 + 0.12f))), 1f, m.work)
                val x = long * floor * cos(a0 + 0.12f)
                val y = long * floor * sin(a0 + 0.12f)
                line(5.5f * cos(a0), 5.5f * sin(a0), x, y, pick(i % 2 == 0, tint(w0, deep, 0.25f), w2), 1.3f, first)
                if (second > 0f && i % 2 == 0) shine(x, y, 1.05f + 0.25f * third, tint(w1, call, m.ask), second * (1f - low * 1.2f) * (1f - 0.5f * s))
                val sprout = third * (1f - smooth(low, 0.25f, 0.65f))
                if (sprout > 0f && i % 2 == 0) for (j in 0 until 3) {
                    val aj = a0 + 0.12f + (j - 1f) * 0.75f
                    line(x, y, x + 2.7f * sprout * cos(aj), y + 2.7f * sprout * sin(aj), tint(crest, call, 0.6f * m.ask), 0.6f, third * (0.9f - 0.45f * s))
                }
            }
            restore()
        }
        // Both feet draw up into the underside before the coat closes over them.
        if (un > 0.01f) for (i in 0 until if (g > 0f) 4 else 2) {
            val foot = if (g > 0f) i % 2 * 2 + i / 2 else i * 3
            val x = mix(-6f + 4f * stand + (i % 2) * (13f - 3f * stand), m.foot(foot), g) * un
            val y = -1.3f - g * m.lift(foot) - 7f * ballof
            val size = if (i > 1) g else 1f
            pill(x, y, 5.4f * size, 3.4f * size, if (i > 1) furDeep else furLo)
        }
        val fold = smooth(ballof, 0.05f, 0.96f)
        save(); shift(cx, cy); grow(1f - 0.56f * fold, 1f - 0.56f * fold); shift(-cx, -cy)
        begin(); move(cx - 10.4f, cy + 2f)
        quad(cx - 12f, cy + 9f, cx - 4.5f, cy + 10f)
        quad(cx + 6.5f, cy + 10.5f, cx + 7f, cy - 1f)
        close(); down(fur, furLo, cy, cy + 10f)
        restore()
        // The muzzle folds down behind the near quills. There is only one face through the whole turn.
        if (un > 0.001f) {
            val h = -6f - 6.2f * stand - 2f * m.release + 1.6f * m.comfort
            begin(); move(cx - 3f, cy - 1f); quad(-10f * un, h - 5f, -10.6f * un, h)
            curve(-9f * un, h + 4f, -8f * un, -0.5f - 5f * fold, cx - 4f * un, cy + 9.2f * un)
            quad(cx + 3f, cy + 8.2f, cx - 3f, cy - 1f); close()
            down(fur, furLo, h, cy + 10f)
            val hx = -6.4f + 5.6f * fold - 1.4f * m.listen - 1.5f * stand - 1.8f * m.comfort + shake
            val hy = -7.6f - 6.4f * stand - 1.6f * m[Part.Nose] - 3.4f * m.release + 1.4f * m.comfort + 1.3f * m.listen + 1.2f * m.worry - 1.6f * m.ask + 1.8f * s
            save(); shift(hx * m.head - 1.5f * g * un, mix(hy, cy, fold) + 0.7f * g * sin(m.step * 4f * Pi)); if (m.head < 1f) grow(sided(m.head, 0.6f), 1f); turn(-0.75f * fold + 0.79f * stand + 0.08f * m[Part.Nose] + 0.24f * m.release + 0.13f * shake - 0.14f * m.listen + 0.16f * m.ask + 0.05f * sin(m.t * 1.3f) + 0.08f * s); val out = 1f - 0.66f * fold
            grow(out, out); begin(); move(6.4f, -5.6f)
            curve(3f, -9.4f, -3.6f, -6.2f, -6f, -3f); quad(-9f, -1.4f, -12.2f, -0.6f); curve(-13.8f, 0.8f, -12.4f, 2.8f, -10f, 3f); curve(-5f, 7.4f, 4f, 7.6f, 7.4f, 4f)
            quad(9.4f, -1.6f, 6.4f, -5.6f); close(); down(furHi, fur, -7f, 6f); dot(-12.4f, 0.5f, 1.8f, pupil); dot(4.4f, -4.4f, 2.9f, furLo); dot(4f, -4.1f, 1.6f, fur)
            eye(m, -2.8f, -1.6f, 2.3f, 3.4f, pupil); dot(-1.6f, 2.8f, 1.5f, w1, 0.45f); begin(); move(-9.4f, 2.4f)
            quad(-7.6f, 3.8f + m.glad - 1.8f * m.worry, -5.8f, 2.8f); stroke(furLo, 0.9f)
            if (first > 0f) for (i in 0 until 3) taper(4.6f - 1.9f * i, -6.4f + 0.7f * i, -1.6f, -1.8f, -4.6f, -2.6f + 0.6f * i + 0.5f * sin(m.t * 1.9f + i), 2.8f, tint(w1, w0, 0.4f * i), first)
            lens(m, -2.8f, -1.6f, 0f, 2.7f); neck(m, 1.6f, 5.4f, 10f, -0.1f); head(m, -0.4f, -5.8f, -3f, 10.6f, -0.12f)
            restore()
        }
        if (stand > 0f) for (i in 0..1) {
            val x = -6f + i * 5.5f
            val y = -0.7f - stand * 5.8f + i
            forepaw(x + 2f, -2f - 6f * stand, x + 1.5f, y + 3f, x - 1.5f, y,
                2.3f * stand, stand, fur, furLo)
        }
        // The face and the paws are entirely behind the near coat, including between poses.
        val edge = cx - 4.1f - 4f * fold
        save()
        if (fold < 1f) {
            // Short quills point down the cheek. The whole opening travels under the coat.
            val opening = edge + 2.1f - 25f * fold * fold
            begin(); move(opening - 1f, cy - 30f)
            quad(opening + 0.6f, cy - 14f, opening - 0.4f, cy - 8.2f)
            quad(opening - 4f, cy - 7f, opening - 6.8f, cy - 3.3f)
            quad(opening - 4f, cy - 4.5f, opening - 1.6f, cy - 4.6f)
            quad(opening - 3.2f, cy - 2.8f, opening - 3.8f, cy - 0.6f)
            quad(opening - 2.3f, cy - 2.1f, opening - 0.5f, cy - 2.3f)
            quad(opening - 1.9f, cy - 0.1f, opening - 2f, cy + 2.4f)
            to(opening, cy + 0.8f)
            quad(opening - 0.6f, cy + 3.6f, opening - 2.5f, cy + 5.6f)
            to(opening + 0.4f, cy + 4.6f)
            quad(opening - 0.3f, cy + 8.1f, opening - 3f, cy + 9.6f)
            quad(opening, cy + 19f, opening, cy + 30f)
            to(cx + 34f, cy + 30f); to(cx + 34f, cy - 30f); close(); clip()
        }
        coat()
        for (r in 0 until 3) {
            begin()
            for (i in 0 until 20) {
                val a0 = mix(-Pi, Pi, (i + r * 0.5f) / 20f)
                val low = un * bell((abs(a0) - Pi) * 0.9f)
                val R = (13.2f - r * 3f) * (bristle + 0.14f * quills * sin(3f * a0 + 14f * m.t)) * (1f - 0.5f * low)
                val b0 = 8.6f - r * 2.9f
                move(b0 * cos(a0 - 0.19f), b0 * sin(a0 - 0.19f)); to(R * cos(a0 + 0.12f), R * sin(a0 + 0.12f)); to(b0 * cos(a0 + 0.19f), b0 * sin(a0 + 0.19f)); close()
            }
            oval(0f, 0f, 9.2f - r * 2.9f, 9.2f - r * 2.9f)
            ball(tint(w0, w1, 0.34f + r * 0.16f), tint(deep, w0, 0.72f), -3f, -5f, 16f)
        }
        restore()
        val berry = m[Part.Berry]
        if (berry > 0f) {
            // Carry it on the near side of the spines so it stays in sight through the roll.
            val caught = clamp(rock + 0.6f * roll)
            val h = 16f + 6f * third
            val x = mix(-26f - way, 1.5f, caught)
            val y = 12f * (1f - berry) - h * caught - 5.4f * sin(caught * Pi)
            val angle = 0.4f + roll
            dot(x - 0.5f * sin(angle), y - 4.5f + 0.5f * cos(angle), 4.75f, deep)
            prop(Prop.Berry, x, y, angle)
        }
        val leaf = m[Part.Leaf]
        if (leaf > 0f) {
            val away = m[Part.Blow]
            prop(Prop.Leaf, 3f + 20f * away + 1.6f * shake, -16.2f - 2.8f * first - 3.2f * third - 2.6f * quills + 15f * away * away + 37f * (1f - leaf),
                1.3f + 0.44f * shake + 5.7f * away, 1f, 0.95f + 0.25f * first)
        }
        if (m.ask > 0.1f) { save(); shift(-9.6f, -1.4f - 7f * m.ask); pill(0f, 0f, 3.6f, 6.8f, fur, m.ask, 0.5f + 0.35f * sin(m.t * 8f)); restore() }
        restore()
    }

    override fun Pen.before(m: Mood) {
        for (i in 0 until 6) {
            val q = part(m.phase * 1.6f + hash(i))
            val way = 17f * sin(m.phase * 1.25f)
            val dir = pick(cos(m.phase * 1.25f) > 0f, -1f, 1f)
            dot(way + dir * (6f + 10f * q), -0.6f - 4f * q * hash(i + 4f), 0.9f * (1f - q), faint, m.work * (1f - q) * 0.8f * m.out)
        }
    }
}

/** A plant that grows a leaf for every task that is done today. */
internal object SprigDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val wo = clamp(m.worry)
        val g = m.go
        // It bends with the wind of its way.
        val flower = max(m[Part.Blossom], 0.62f * m.comfort)
        val dew = m[Part.Dewdrop]
        val sapling = m[Part.Seed]
        val tree = m[Part.Trunk]
        val fruit = m[Part.Fruit]
        val lean = 0.65f * m[Part.BendStem] - 0.2f * m.release + 0.12f * m.tip - 0.1f - 0.42f * m.listen + 0.05f * m.ask + 0.75f * wo + 0.18f * s + 0.05f * sin(m.t * 1.15f) + 0.035f * sin(m.t * 2.3f + 1f) + 0.1f * m.work * sin(m.phase * 2f) * (0.4f + m.effort) + 0.5f * m.start + pick(m.glad > 0.1f, 0.22f * exp(-m.st * 2f) * sin(m.st * 13f), 0f) + g * (0.09f * sin(m.step * 4f * Pi) - pick(m.wind > 0f, 0.3f, 0.5f) * m.wind)
        val high = (33f - 28f * sapling - 4.5f * tree - 3.8f * dew) * (1f + 0.026f * m.breath + 0.08f * m.ask - 0.1f * wo - 0.08f * s - 0.12f * g)
        val n = min(9f, max(3f, m.leaves))
        save(); shift(0f, (1f - clamp(m.out)) * Sinks)
        if (g > 0f) {
            // A plant can't walk. So it pulls up its roots and runs on them, and plants itself again where it stops.
            for (i in 0 until 3) {
                val fx = m.foot(i) * g
                val fy = -m.lift(i) * g
                begin(); move(0f, -5.5f * g); quad(fx * 0.9f + 2.2f * (i - 1), -6.5f * g - m.lift(i) * 0.7f, fx, fy); to(fx - 2f * (1 - i), fy + 0.4f); stroke(tint(w0, deep, pick(i == 1, 0.55f, 0.25f)), 1.9f, clamp(g * 3f))
            }
            for (i in 0 until 5) { val q = clamp(m.way.go * 1.2f - 0.1f * hash(i)); dot((hash(i + 3) - 0.5f) * 26f * q, -14f * q * (1f - q) * (0.6f + hash(i + 8)), 1.1f * (1f - q * 0.5f), furLo, 4f * q * (1f - q)) }
            shift(0f, -5.5f * g - 0.8f * g * abs(sin(m.step * 3f * Pi)))
        }
        if (sapling > 0f) {
            begin(); oval(0f, -1f, 6f * sapling, 5f * sapling); down(fur, w0, -6f, 0f)
        }
        val young = 1f - max(sapling, tree)
        if (tree > 0f) for (i in -2..2) {
            val a = i * 0.64f
            val tx = sin(a) * 18f * tree
            val ty = -10f - (11f + 9f * cos(a)) * tree
            begin(); move(0f, -6f); quad(tx * 0.42f, ty + 2f, tx, ty); stroke(w0, 3.6f * tree)
            for (j in -1..1) leaf(tx, ty, 8.5f * tree, 4f * tree, j * 1.15f + a * 0.6f, w1, w0)
            if (fruit > 0f && i != 0) {
                line(tx, ty, tx - 1.5f, ty + 4f * fruit, w0, 1.6f * fruit)
                glow(tx - 1.5f, ty + 4f, 6f * fruit, deep, 0.5f * fruit)
                begin(); oval(tx - 1.5f, ty + 5.2f * fruit, 4.3f * fruit, 4.4f * fruit); ball(snow, w2, tx - 2.6f, ty + 3.6f, 6.4f)
            }
        }
        if (first > 0f && young > 0f) growSprig(m, lean, high, young)
        begin(); move(0f, 0f)
        for (i in 1..16) {
            val q = i / 16f
            val a = lean * q * q * 1.05f + 0.1f * sin(q * 4f)
            to(sin(a) * high * q * 0.95f + 1.5f * sin(q * 5f), -cos(a * 0.9f) * high * q)
        }
        stroke(w0, 1.7f)
        for (i in 0..n.toInt()) {
            val end = pick(i < n, 0f, 1f)
            val q = pick(i < n, 0.24f + 0.66f * i / max(4f, n), 0.98f)
            val a = lean * q * q * 1.05f + 0.1f * sin(q * 4f)
            val side = pick(i < n, pick(part(i * 0.5f) > 0.2f, 1f, -1f), -0.08f)
            val last = pick(i > n - 1.5f && i < n, 1f, 0f)
            val size = (1f - 0.5f * sapling - 0.6f * tree) * pick(i < n, (1f - 0.42f * q) * mix(1f, max(0.18f, mix(pick(m.glad > 0.1f, smooth(m.st / 0.7f), 1f), 0.35f + 0.2f * sin(m.phase), clamp(m.work))), last), 0.52f * (1f - clamp(m.ask)))
            val L = 13.5f * size * (1f - 0.74f * sapling)
            val w = 5.2f * size * (1f - 0.45f * s)
            val c = tint(tint(w0, w1, pick(i < n, 0.25f + 0.6f * q, 1f)), ground, 0.05f + 0.35f * s + 0.15f * wo)
            if (size > 0.02f) {
                save(); shift(sin(a) * high * q * 0.95f + 1.5f * sin(q * 5f), -cos(a * 0.9f) * high * q)
                turn(0.7f * side * m.comfort + 0.58f * side * sapling + pick(i < n, side * (mix(1.15f + 0.12f * sin(m.t * 1.4f + q * 9f), 0.3f, s) + 0.45f * wo), side) + lean * q); begin(); move(0f, 0f)
                curve(-w, -L * 0.28f, -w * 0.82f, -L * 0.72f, 0f, -L); quad(0.5f, -L * 0.5f, 0f, 0f); close(); fill(tint(c, crest, 0.16f)); begin(); move(0f, 0f)
                curve(w, -L * 0.28f, w * 0.82f, -L * 0.72f, 0f, -L); quad(0.5f, -L * 0.5f, 0f, 0f); close(); fill(tint(c, deep, 0.34f)); restore()
            }
        }
        if (flower > 0f || dew > 0f) {
            val a = lean * 1.05f + 0.1f * sin(4f)
            val tx = sin(a) * high * 0.95f + 1.5f * sin(5f)
            val ty = -cos(a * 0.9f) * high
            if (flower > 0f) bloom(tx, ty, 8.9f * flower, flower * 1.4f, tint(crest, snow, 0.55f), w0)
            if (dew > 0f) {
                val drop = m[Part.DropFalls]
                val r = 4.6f * smooth(dew, 0f, 0.38f)
                val dx = tx + 3.8f * sin(drop * Pi)
                val dy = mix(ty - 1f, 9f, drop)
                begin(); move(dx, dy - 1.8f * r); quad(dx + 2f * r, dy + r, dx, dy + r)
                quad(dx - 2f * r, dy + r, dx, dy - 1.8f * r); close(); ball(snow, w1, dx - 1f, dy - 2f, 7f)
            }
        }
        if (m.ask > 0.05f) {
            val a = lean * 1.05f + 0.1f * sin(4f)
            val tx = sin(a) * high * 0.95f + 1.5f * sin(5f)
            val ty = -cos(a * 0.9f) * high - 1f
            for (i in 0 until 5) {
                save(); shift(tx, ty); turn(i * 1.2566f + m.t * 0.15f); begin(); oval(0f, -3.7f * m.ask, 2.3f * m.ask, 3.9f * m.ask)
                fill(pick(part(i * 0.5f) > 0.2f, call, tint(call, crest, 0.35f))); restore()
            }
            dot(tx, ty, 1.9f * clamp(m.ask), crest)
        }
        val flowers = third * young * (1f - max(flower, dew))
        if (flowers > 0f) for (i in 0 until 4) {
            val q = 0.55f + 0.14f * i
            val a = lean * q * q * 1.05f + 0.1f * sin(q * 4f)
            val x = sin(a) * high * q * 0.95f + 1.5f * sin(q * 5f) + pick(i % 2 == 0, 3.4f, -3.6f) * (1.3f - 0.8f * q)
            val y = -cos(a * 0.9f) * high * q - 1f
            glow(x, y, 7f, tint(w1, call, m.ask), 0.4f * flowers * (1f - 0.6f * s) * (0.45f + 0.55f * dark))
            bloom(x, y, (3.3f - 0.3f * i) * flowers * (1f - 0.35f * s), 0.4f * i + 0.1f * sin(m.t + i), tint(snow, crest, 0.3f), w0)
        }
        if (worn.neck != null) { val a = lean * 0.0625f * 1.05f + 0.1f * sin(1f); neck(m, sin(a) * high * 0.24f + 1.5f * sin(1.25f), -cos(a) * high * 0.25f, 9f) }
        if (worn.head != null) { val a = lean * 1.05f + 0.1f * sin(4f); head(m, sin(a) * high * 0.95f + 1.5f * sin(5f), -cos(a * 0.9f) * high - 3f * (1f - m.ask), 0f, 9.6f, lean * 0.8f) }
        restore()
    }

    /** A shoot to each side, then lanterns on them, then a crown of blossoms that shines by itself. */
    private fun Pen.growSprig(m: Mood, lean: Float, high: Float, young: Float) {
        val s = clamp(m.sleep)
        val on = (1f - 0.45f * s) * (1f - 0.35f * m.worry)
        val lit = tint(w1, call, 0.8f * m.ask)
        for (i in 0 until 3) {
            val much = pick(i == 0, first, pick(i == 1, second, third)) * young
            if (much <= 0f) continue
            val k = pick(i == 1, -1f, 1f)
            val long = high * (0.76f - 0.05f * i) * much
            val a = lean * 0.6f + k * (0.34f * m.comfort + 0.66f - 0.36f * (i / 2) + 0.03f * sin(m.t * 1.3f + i * 2f))
            val tx = sin(a) * long
            val ty = -cos(a) * long
            begin(); move(0f, 0f); quad(tx * 0.25f, ty * 0.62f, tx, ty); stroke(tint(w0, deep, 0.2f), 1.5f)
            for (j in 0 until 4) {
                val q = 0.42f + 0.18f * j
                val side = pick(j % 2 == 0, 1f, -1f)
                val bx = 2f * q * (1f - q) * tx * 0.25f + q * q * tx
                val by = 2f * q * (1f - q) * ty * 0.62f + q * q * ty
                leaf(bx, by, (8f - 1.1f * j) * much, 2.9f * (1f - 0.4f * s), a + side * mix(1.05f, 0.35f, s) + 0.06f * sin(m.t * 1.5f + j), tint(w0, w1, 0.35f + 0.15f * j), tint(w0, deep, 0.4f))
            }
            if (second > 0f) {
                save(); shift(tx, ty); grow(young, young); shift(-tx, -ty)
                val hang = 1.5f * sin(m.t * 1.4f + i) + 2f * habit(m, 3f, 0.3f * i)
                line(tx, ty, tx + k * 1.6f + hang * 0.3f, ty + 2.4f, w0, 0.9f, second)
                glow(tx + k * 1.6f + hang * 0.4f, ty + 5f, 8f, lit, 0.6f * second * on * (0.45f + 0.55f * dark))
                val x = tx + k * 1.6f + hang * 0.4f
                val r = 2.7f * second
                begin(); move(x, ty + 5f - r); curve(x + r * 1.4f, ty + 5f - r * 0.8f, x + r, ty + 5f + r * 0.8f, x, ty + 5f + r * 1.35f); curve(x - r, ty + 5f + r * 0.8f, x - r * 1.4f, ty + 5f - r * 0.8f, x, ty + 5f - r); close()
                fill(tint(lit, crest, 0.55f * on)); line(x, ty + 5f - r * 0.7f, x, ty + 5f + r, w0, 0.6f, 0.7f * second)
                restore()
            }
        }
    }
}
