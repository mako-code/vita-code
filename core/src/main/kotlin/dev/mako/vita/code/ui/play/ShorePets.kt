package dev.mako.vita.code.ui.play

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Pets that take the edge of the box for a shore. Lengths are in dp from the seat of the pet on the edge, up is negative.

/** A sea otter. The edge is its water, and it changes its pose under it. */
internal object KelpDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val u = m.surface * clamp(m.out)
        val s = clamp(m.sleep)
        val w = clamp(m.work)
        val rub = m[Part.RubCheeks]
        val open = m[Part.PearlOut]
        val stone = m[Part.Pebble]
        val juggle = m[Part.Juggling]
        val toss = m[Part.PawToss]
        // The working paws already hold a closed shell. Ease it down to free them for a tap.
        val busy = if (m.pose == 0) w * (1f - max(max(rub, juggle), max(m.comfort, stone))) else 0f
        val shell = max(m[Part.Oyster], busy)
        val hand = max(rub, max(m.comfort, max(shell, juggle)))
        val hit = pow(max(0f, sin(m.phase * 5.2f)), 1.5f) * busy
        save(); shift(0f, (1f - u) * 46f + 0.7f * sin(m.t * 1.7f)); grow(1.14f, 1.14f)
        val g = m.go
        // It swims on its back, kicks with its feet and pulls with its paws. To turn round it goes under.
        val kick = sin(m.step * 4f * Pi)
        shift(0f, 30f * smooth(1f - m.body, 0.1f, 0.85f) + 1.1f * g * sin(m.step * 2f * Pi)); turn(g * (0.06f * m.fast + 0.045f * sin(m.step * 2f * Pi + 0.9f)))
        fun paw(x: Float, y: Float, a: Float, l: Float) {
            save(); shift(x, y); turn(a); begin(); box(-2.3f, -l, 4.6f, l + 2f, 2.3f); down(furLo, furDeep, -l, 2f); restore()
        }
        fun head(x: Float, y: Float, r: Float, a: Float) {
            save(); shift(x, y); turn(a + 0.13f * m.tip); dot(-r * 0.8f, -r * 0.52f, r * 0.25f, furLo); dot(r * 0.8f, -r * 0.52f, r * 0.25f, furLo)
            if (first > 0f) for (i in 0 until 4) { val k = pick(i < 2, -1f, 1f); val n = (i % 2).toFloat(); taper(k * r * (0.74f - 0.2f * n), r * (0.24f + 0.3f * n), k * r * 0.3f, r * 0.2f, k * r * (0.54f - 0.1f * n), r * (0.44f + 0.1f * n), r * 0.56f, tint(furLo, fur, 0.45f - 0.25f * n), first) }
            begin(); move(-r * 1.02f, r * 0.1f)
            curve(-r * 1.05f, -r * 0.75f, -r * 0.52f, -r * 0.97f, 0f, -r * 0.97f); curve(r * 0.52f, -r * 0.97f, r * 1.05f, -r * 0.75f, r * 1.02f, r * 0.1f)
            if (m.pose == 0) {
                curve(1.05f * r, 0.44f * r, 1.29f * r, 0.54f * r, 1.43f * r, 0.65f * r)
                quad(0.9f * r, 0.92f * r, 0.37f * r, 0.96f * r)
            } else quad(r, r, 0.37f * r, 0.96f * r)
            curve(-0.45f * r, 1.04f * r, -1.02f * r, 0.68f * r, -1.02f * r, 0.1f * r); close()
            ball(furHi, furLo, -r * 0.2f, -r * 0.4f, r * 1.75f)
            val gx = m.gx * r * 0.1f
            val gy = m.gy * r * 0.09f
            begin(); oval(gx - r * 0.21f, r * 0.38f + gy, r * 0.29f, r * 0.24f); oval(gx + r * 0.21f, r * 0.38f + gy, r * 0.29f, r * 0.24f); fill(snow); begin()
            move(gx - r * 0.2f, r * 0.12f + gy); quad(gx, r * 0.02f + gy, gx + r * 0.2f, r * 0.12f + gy); quad(gx + r * 0.12f, r * 0.33f + gy, gx, r * 0.34f + gy)
            quad(gx - r * 0.12f, r * 0.33f + gy, gx - r * 0.2f, r * 0.12f + gy); fill(pupil); eyes(m, gx * 0.6f, -r * 0.1f, r * 0.47f, r * 0.26f, r * 0.36f, pupil)
            if (first > 0f) {
                for (i in 0 until 6) {
                    val k = pick(i < 3, -1f, 1f)
                    val n = i % 3 - 1f
                    taper(gx + k * r * 0.56f, r * 0.4f + gy + n * r * 0.09f, k * r * 0.4f, n * r * 0.05f, k * r * (0.86f - 0.1f * abs(n)), n * r * 0.2f + r * 0.03f * sin(m.t * 2f + i), r * 0.06f, ink, first, 0.6f)
                }
            }
            if (second > 0f && worn.bare) {
                val on = 1f - 0.5f * s
                for (i in 0 until 7) {
                    val k = i - 3f
                    val at = k * 0.36f
                    val long = r * (0.62f - 0.05f * abs(k)) * second
                    leaf(r * 0.98f * sin(at), -r * 0.93f * cos(at) + r * 0.14f, long, r * 0.2f, k * 0.42f + 0.25f * pick(i % 2 == 0, 1f, -1f) + 0.06f * sin(m.t * 1.6f + i), tint(w1, crest, 0.2f), tint(w0, deep, 0.15f))
                }
                begin(); move(-r * 0.92f, -r * 0.22f); quad(-r * 0.6f, -r * 0.84f, 0f, -r * 0.84f); quad(r * 0.6f, -r * 0.84f, r * 0.92f, -r * 0.22f); stroke(w0, r * 0.13f, second)
                if (third > 0f) for (i in 0 until 5) {
                    val at = (i - 2f) * 0.5f
                    shine(r * 0.98f * sin(at), -r * 0.9f * cos(at) + r * 0.06f, r * 0.15f, tint(w1, call, m.ask), third * on)
                }
            }
            if (m.worry > 0.4f) {
                line(-r * 0.64f, -r * 0.32f, -r * 0.30f, -r * 0.46f, furDeep, r * 0.09f); line(r * 0.64f, -r * 0.32f, r * 0.30f, -r * 0.46f, furDeep, r * 0.09f)
            }
            lens(m, gx * 0.6f, -r * 0.1f, r * 0.47f, r * 0.36f); head(m, 0f, -r * 0.78f, 0f, r * 1.7f)
            restore()
        }
        fun play(headX: Float, headY: Float) {
            if (stone > 0f) {
                val x = headX - 12.9f + 11.5f * stone * stone
                val crown = when (worn.head) {
                    Thing.paperhat, Thing.beanie -> 4.65f
                    Thing.strawhat -> 2.3f
                    else -> 2.9f * second
                }
                val y = mix(6f, headY - 11.6f - crown, stone) - 7f * sin(Pi * stone)
                save(); shift(x, y); turn(2.8f * stone); begin(); oval(0f, 0f, 4.6f, 3.9f)
                ball(crest, w0, -2f, -2f, 7f); line(-1.6f, -2f, 1f, 0.6f, deep, 1.1f); restore()
            }
            if (m.pose == 0 || hand > 0.01f) {
                val cover = max(rub, m.comfort * 0.49f)
                val center = if (m.pose == 0) 1.6f else 0f
                val shellY = 7.4f - 17.4f * shell - 3.4f * hit
                val gape = min(open, smooth(shell, 0.49f, 0.95f))
                if (shell > 0f) {
                    save(); shift(center, shellY)
                    begin(); oval(0f, 1.1f, 7.3f, 3.6f); fill(deep)
                    // The pearl sits in the lower valve throughout. The upper one pivots about the hinge.
                    begin(); oval(0f, -1.8f, 3.35f, 3.35f); ball(snow, w1, -1.5f, -3.4f, 6f)
                    stroke(deep, 0.7f)
                    save(); shift(6.6f, 0f); turn(gape * 1.13f)
                    begin(); move(0f, 0f); curve(-1f, -8.2f, -12f, -8.2f, -13.2f, 0f)
                    quad(-7f, 1.6f, 0f, 0f); close(); stroke(deep, 0.86f); down(crest, w0, -6f, 0f)
                    for (i in 0..2) line(-6.5f, 0f, -10.6f + 3.8f * i, -3.8f, deep, 0.7f)
                    restore()
                    begin(); move(-7f, 0f); quad(0f, 8.6f, 7f, 0f); quad(0f, 1.9f, -7f, 0f); close()
                    stroke(deep, 0.77f); down(w1, w0, 0f, 4f)
                    for (i in -1..1) line(1f * i, 3.5f, 3.4f * i, 1f, deep, 0.67f)
                    restore()
                }
                for (i in -1..1 step 2) {
                    val near = i > 0
                    val shoulder = mix(center + i * 5.3f, if (near) -1.5f else -7f, cover)
                    val spread = 2.35f + 3.05f * shell + 4.7f * juggle
                    val hold = mix(-9.1f, shellY + 1.6f, shell) + i * 2.4f * toss - 1.3f * juggle
                    val reach = sin(m.step * 2f * Pi + i * 1.57f) * g
                    val x = mix(center + i * spread + 3f * reach, headX + 4.1f * i, cover)
                    val y = mix(hold + 1.6f * reach, headY + 1.1f + 1.7f * sin(13f * m.t + i), cover)
                    val elbow = (x + shoulder) * 0.5f + i * (1.25f - 1.1f * cover)
                    val start = -7.2f + 3.5f * hand
                    forepaw(shoulder, start, elbow, (y + start) * 0.5f + 1.6f * cover,
                        x, y, 2.62f + 0.25f * hand, hand, furLo, furDeep)
                }
                if (juggle > 0f) for (i in 0..2) {
                    val phase = 7.6f * m.t + i * 2f * Pi / 3f
                    val x = center + 8.7f * sin(phase)
                    val y = 6f - juggle * (18f + 9f * abs(cos(phase)))
                    begin(); oval(x, y, 3.35f, 3.35f); ball(if (i == 1) snow else crest, if (i == 0) w0 else w2, x - 1f, y - 1f, 4.5f)
                    stroke(deep, 0.78f)
                }
            }
        }
        if (m.pose < 1f) {
            turn(0.025f * sin(m.t * 1.2f))
            for (i in 0 until 2) {
                val heel = 17.8f + i * 4.6f
                val ankle = -1.6f - 2.6f * m.release
                begin(); move(heel - 8f, 2.6f)
                quad(heel - 3f, ankle - 4.2f, heel + 1.8f, ankle - 3.4f)
                quad(heel + 4.2f, ankle, heel - 0.7f, 3.2f); close(); fill(furDeep)
                save(); shift(heel, ankle); turn(0.27f * toss + 0.36f * m.comfort + 0.3f + i * 0.25f + 0.12f * sin(m.t * 1.7f + i) + g * (0.35f + 0.6f * (if (i == 0) kick else -kick))); begin(); oval(0f, -4f - g, 2.5f + 0.5f * g, 5f + 1.4f * g); fill(furDeep); restore()
            }
            val lift = 1.8f * m.release + 1.4f * shell - 0.85f * stone
            val hx = -12.3f + 2.9f * rub + 1.1f * shell - 0.95f * stone
            val hy = -9.6f - lift + 0.9f * rub
            begin(); move(-15.6f, 3f)
            curve(hx - 3f, hy, hx + 0.9f, hy - 4.7f, -4.3f, hy - 2f)
            curve(3.5f, hy + 1f, 9.8f, -10f, 15.8f, -5.7f)
            curve(19f, -3.6f, 21.3f, -5f, 22.1f, -3.4f)
            quad(24.4f, -1.3f, 21.7f, 3f); close()
            down(furLo, tint(furDeep, w0, 0.45f), -10f, 3f)
            if (s > 0.4f) {
                val a = clamp((s - 0.4f) * 2.5f)
                save(); clip()
                for (i in 0 until 3) {
                    val x = 4.5f + i * 6f
                    begin(); move(x - 3.5f, -13f); quad(x + 2.6f, -6f, x + 1.2f, 5f); stroke(pick(i < 1f, w0, pick(i < 2f, w2, w1)), 3f - i * 0.5f, a)
                }
                restore()
            }
            begin(); move(-12.2f, 1.4f)
            curve(-8.1f, -13.2f - lift, 7.8f, -11.2f, 13.2f, -4.5f)
            quad(15.1f, -0.6f, 5f, 1.1f); close(); down(tint(fur, furLo, 0.4f), tint(furDeep, w0, 0.45f), -9f, 3f)
            head(hx, hy, 8.6f, -0.28f - 0.1f * s + 0.05f * m.gx + 0.4f * shell + 0.28f * rub + 0.17f * stone)
            play(hx, hy)
        } else if (m.pose < 2f) {
            val wo = clamp(m.worry)
            begin(); oval(0f, 3f, 9.5f, 9f); down(furLo, tint(furDeep, w0, 0.45f), -6f, 4f)
            head(0f, -10.5f + 1.8f * wo, 9.4f, -0.07f * m.listen + 0.05f * sin(m.t * 1.1f) - 0.88f * stone)
            if (hand > 0.01f || stone > 0f) play(0f, -10.5f)
            if (wo > 0.4f && hand <= 0.01f) { paw(-8.2f, -4.5f, 0.35f, 6.5f); paw(8.2f, -4.5f, -0.35f, 6.5f) }
        } else {
            val wave = sin(m.t * 7f) * 0.28f + 0.25f * m.tip
            begin(); move(-9f, 6f); curve(-9.5f, -10f, -8f, -20f, 0f, -20f); curve(8f, -20f, 9.5f, -10f, 9f, 6f); close(); down(furLo, tint(furDeep, w0, 0.45f), -20f, 2f)
            begin(); oval(0f, -8f, 6f, 9f); fill(tint(fur, furLo, 0.25f))
            if (hand <= 0.01f) paw(-7.5f, -12f, mix(0.45f, -0.75f - wave, clamp(m.glad)), mix(6f, 9f, clamp(m.glad)))
            head(0f, -23.5f, 9.2f, 0.06f * sin(m.t * 2.2f) - 0.88f * stone)
            if (hand > 0.01f || stone > 0f) play(0f, -23.5f)
            if (hand <= 0.01f) paw(8f, -13f, 0.75f + wave * 1.2f, 9.5f)
        }
        restore()
    }

    override fun Pen.before(m: Mood) {
        val o = clamp(m.out) * clamp(m.surface * 1.5f)
        if (m.pose == 1 && m.worry < 0.4f && m[Part.RubCheeks] + m[Part.Oyster] + m[Part.Juggling] + m.comfort <= 0.01f) {
            for (i in 0 until 2) {
                val x = (i * 2f - 1f) * 10.9f
                val y = -3f + (1f - m.surface) * 13f
                save(); above(6f); begin(); box(x - 3.3f, y, 6.6f, 7f, 3.2f); fill(furHi, o); line(x - 1.05f, y + 4.4f, x - 1.05f, y + 6f, furLo, 0.7f, o)
                line(x + 1.05f, y + 4.4f, x + 1.05f, y + 6f, furLo, 0.7f, o); restore()
            }
        }
        water(m, pick(m.pose < 1f, 4f, 0f), pick(m.pose < 1f, 34f, 21f), (0.9f - 0.55f * clamp(m.sleep)) * m.out)
        wake(m, 27f, m.out)
        // Where the otter lives the kelp has grown up to the light.
        if (third > 0f) for (i in 0 until 4) {
            val x = pick(i < 2, -1f, 1f) * (pick(m.pose < 1f, 24f, 17f) + 5f * (i % 2)) + pick(m.pose < 1f, 3f, 0f)
            leaf(x, 1f, (6.4f - 2f * (i % 2)) * third * o * (1f - m.go), 2.1f, 0.35f * pick(i < 2, -1f, 1f) + 0.16f * sin(m.t * 1.3f + i), w1, w0, 0.95f)
        }
    }
}

/** A shore bird in the strokes of the icons. */
internal object DunlinDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val w = clamp(m.work)
        val probe = m[Part.Probe]
        val worm = m[Part.WormOut]
        val toe = m[Part.Toe]
        val salute = m[Part.WingUp]
        val nest = m[Part.Nestle]
        val trot = m[Part.Trot]
        val dance = m[Part.StepHigh]
        val way = 8f * dance + w * 20f * sin(m.phase * 0.55f)
        val dir = pick(w > 0.4f && cos(m.phase * 0.55f) > 0f, -1f, 1f)
        val up = m.hop * 11f
        val g = m.go
        // Its legs do all the work. The body floats above them and leans into the run.
        val lean = -0.16f * m.fast * g
        val yaw = mix(0.52f, 1f, m.body)
        val peck = 0.39f * abs(m.tip) * (1f - w) + w * pow(0.5f + 0.5f * sin(m.phase * 4.2f), 2.2f)
        save(); shift(way, (1f - m.out) * 46f - up); grow(dir, 1f)
        val by = -16.5f + 6.7f * nest + 1.35f * abs(dance) + 2f * m.comfort + 4f * clamp(m.worry) + 2.5f * clamp(m.poke) + 3f * s - 2.5f * m.ask + 0.35f * sin(m.t * 2.2f) - g * (0.6f + 0.5f * m.fast) * sin(m.step * 4f * Pi) + 1.2f * g * m.fast
        val tl = -0.3f + 0.58f * probe + 0.15f * dance + 0.16f * m.comfort - 0.3f * m.ask + 0.42f * w * (0.35f + 0.65f * peck) + 0.12f * m.listen + 0.1f * s - lean
        if (nest > 0f) {
            save(); shift(0f, 12f * (1f - nest))
            begin(); oval(1f, -4.4f, 16.4f, 5.8f); down(furLo, coal, -10f, -2f)
            restore()
        }
        val ct = cos(tl)
        val st = sin(tl)
        for (i in 0 until 2) {
            val q = 1f - i
            val step = sin(m.phase * 4.2f + q * Pi) * w
            val off = q * 3.4f - 0.2f
            val fold = q * clamp(1f - trot - m.worry - m.ask * 0.9f - m.poke - w * 3f)
            val fx = off - 13f * toe * q + (2f * q - 1f) * 11f * dance + w * sin(m.phase * 4.2f + q * Pi + 1.5f) * 4f + pick(up > 0.5f, 4f, 0f)
            val fy = -3f * toe * q - 5.2f * max(0f, dance * (1f - 2f * q)) + pick(up > 0.5f, by + 13f, -max(0f, step) * 4f - 6.5f * fold)
            val near = g > 0f && i == 1
            if (g > 0f) {
                val x = off * m.body + 1.5f * m.body + (i * 3.4f - 1.7f) * (1f - m.body)
                val u = mix(fx, m.foot(i), g)
                val v = mix(fy, -m.lift(i), g)
                val back = 3.4f * m.body * (0.4f + 0.6f * clamp(1.4f - abs(u - x) * 0.08f))
                begin(); move(x, by + 5f); to((x + u) / 2f + back, (by + 5f + v) / 2f - 0.6f - m.lift(i) * 0.25f); to(u, v); to(u - 3.2f * m.body, v + 0.12f * m.lift(i)); stroke(if (near) tint(w2, w0, 0.25f) else tint(w0, deep, 0.25f), 1.5f)
                continue
            }
            val hx = off + 1.5f
            val hy = by + 5f
            begin(); move(hx, hy); to((hx + fx) / 2f + 3f, (hy + fy) / 2f + 0.5f); to(fx, fy); to(fx - 3.2f, fy); stroke(tint(w2, w0, 0.25f), 1.5f)
        }
        val nx0 = 1.6f * nest + 2.6f * m.comfort - 2f * probe + mix(mix(-10.5f + m.worry, -13.5f - 1.3f * peck, w), -5.2f, s)
        val ny = 11.5f * probe + 0.6f * nest + 2.1f * m.comfort + 2.6f * m.fast * g + mix(mix(by - 8.5f - 4.5f * m.ask + 4.5f * clamp(m.worry) + 0.9f * m.listen, -14.5f + 6f * peck, w), by - 6.6f, s)
        val ba = -0.48f * probe - 0.63f * worm + 0.26f * toe + 0.17f * dance + mix(mix(mix(Pi - 0.28f - 0.32f * m.listen - 0.1f * m.gy + 0.25f * clamp(m.ask), Pi - 0.95f - 0.25f * peck, w), Pi - 0.5f, clamp(m.worry)), Pi - 0.15f, s)
        val nod = 1.8f * g * sin(m.step * 4f * Pi - 0.8f) * (1f - 0.5f * m.fast)
        val front = 1f - m.body
        // Seen from the front its neck stands in the middle, whichever way the bill points already.
        val nx = (nx0 - 2.4f * m.fast * g + nod) * (if (front > 0f) max(0f, m.head) * min(1f, m.body * 1.7f) else 1f)
        fun skull(a: Float) {
            knot(nx + cos(ba + a) * 4.5f * (if (m.body < 1f) mix(0.9f, 1f, m.body) else 1f), ny + sin(ba + a) * 4.5f)
        }
        fun body(x: Float, y: Float) {
            val on = if (m.body < 1f) (x - 5f) * yaw + 5f * m.body else x
            knot(on * ct - y * st, by + on * st + y * ct)
        }
        if (third > 0f) {
            save(); shift(0f, by); turn(tl); if (m.body < 1f) grow(yaw * 0.9f, 1f)
            for (i in 3 downTo 0) taper(1.4f + 2.8f * i, -3.4f, 4.4f, -6.6f - 3f * max(0f, sin(m.st * 34f)) * clamp(up * 0.2f) + i * 1.2f, 13.6f - 0.8f * i, -11.4f + 2.6f * i + 0.6f * sin(m.t * 1.8f - i) - 2f * habit(m, 3.1f, 0.05f * i), 4.4f, tint(pick(i % 2 == 0, w1, w2), crest, 0.3f), third, 1f - 0.35f * s)
            restore()
        }
        loop(0f); skull(0.45f); skull(1.35f); skull(2.35f); body(-1.5f + 14.6f * front * front, -6.4f); body(7f, -5.6f); body(13.5f, -3f); body(18.2f, -1.1f); body(17.6f, 0.3f); body(11f, 4f)
        body(3f, 6.9f); body(-4.6f, 5.4f); body(mix(-8.2f, -7.4f, w), mix(0.6f, -1.8f, w)); skull(-1.5f); skull(-0.55f); loop(1f); fill(ground)
        if (first > 0f) {
            save(); clip(); shift(0f, by); turn(tl); if (m.body < 1f) grow(yaw, 1f); begin(); move(-6.4f, 1.2f); curve(-3f, 3.4f, 4f, 2.6f, 11f, 2.2f); to(9f, 9f); to(-8f, 9f); close(); fill(tint(w0, deep, 0.35f), first)
            for (i in 0 until 4) dot(-6.6f + i * 0.9f, -2.6f + i * 1.5f, 0.75f, w0, first)
            restore()
        }
        if (second > 0f) {
            val lift = 1.6f * m.ask + 1.8f * habit(m, 2.9f)
            if (worn.bare) for (i in 0 until 2) taper(nx + 2.4f, ny - 3.6f + 2.4f * i, 4f, -2.6f - lift + i, 9.4f - i * 1.6f, -3.6f - lift * 1.6f + 2.4f * i, 2.4f, pick(i == 0, ink, w1), second)
            save(); shift(0f, by); turn(tl); if (m.body < 1f) { shift(16.4f * (m.tail - 1f), 0f); shift(16.4f, 0f); grow(sided(m.tail, 0.4f), 1f); shift(-16.4f, 0f) }
            for (i in 0 until 3) {
                val sway = 0.8f * sin(m.t * 1.7f + i) + 1.5f * m.glad * sin(m.t * 9f + i)
                taper(16.4f, -0.8f, 6f, 1.6f - 1.8f * i, 13.4f - 2.2f * i, 4.4f - 4.4f * i + sway, 2.9f, pick(i == 1, w2, w1), second)
                if (third > 0f) shine(16.4f + 12.2f - 2.2f * i, -0.8f + 4f - 4f * i + sway, 1.1f, tint(w1, call, m.ask), third * (1f - 0.5f * s))
            }
            restore()
        }
        if (first > 0f) { loop(1f) }
        stroke(ink, 1.9f)
        if (s < 0.5f) {
            val ax = nx + cos(ba) * 4.8f * m.head
            val ay = ny + sin(ba) * 4.8f
            val bx = nx + cos(ba) * 14f * m.head
            val bb = ny + sin(ba) * 14f + 1.3f * (1f - w)
            if (worm > 0f) {
                val len = 10f * worm
                begin(); move(bx, bb)
                curve(bx - 6f * worm, bb + 0.2f * len, bx + 4f * worm, bb + len * 0.72f, bx - 1f + 2f * sin(m.t * 13f), bb + len)
                stroke(w1, 2.45f * worm)
                dot(bx - 1f + 2f * sin(m.t * 13f), bb + len, 1.5f * worm, w0)
            }
            begin(); move(ax, ay); quad((ax + bx) / 2f, (ay + bb) / 2f - 0.9f, bx, bb); stroke(ink, 1.7f)
        } else {
            line(nx + 1.8f, ny + 1.6f, nx + 7f, ny + 3.6f, ink, 1.7f)
        }
        val flap = 0.9f * salute + 0.58f * trot - 0.63f * dance + 0.6f * m.release + sin(m.st * 34f) * clamp(up * 0.2f)
        save(); shift(0f, by); turn(tl - 0.47f * salute + 0.55f * dance - 0.36f * trot); if (m.body < 1f) { shift(5f * m.body, 0f); grow(yaw * 0.8f, 1f); shift(-5f, 0f) }; begin(); move(-4f, -1.5f); quad(5f, -6f - 14f * max(0f, flap), 15f, 0f); quad(4f, 4.8f - 3f * max(0f, flap), -4f, -1.5f); close()
        across(w1, w0, -4f, 15f)
        restore(); save(); shift(4f * (m.body - 1f), 0f); back(m, 6.4f, by - 0.6f, -1f, by - 4.6f, 0.9f); restore(); neck(m, mix(nx, -5.4f * m.body, 0.55f) + 1f, mix(ny, by, 0.5f) + 0.6f, 9.4f, 0.3f); head(m, nx + 0.4f, ny - 3.6f, ny + 0.6f, 9.6f, 0.12f)
        eye(m, nx - 1.2f * m.head, ny - 0.6f, 2.1f, 2.6f, tint(ink, call, m.ask))
        if (nest > 0f) {
            // The woven front hides the legs and the bottom of the belly.
            save(); shift(0f, 12f * (1f - nest))
            begin(); move(-17f, -8f); quad(-1f, -2.6f, 18.4f, -8.4f)
            quad(16.2f, 4f, 0f, 3f); quad(-13f, 3f, -17f, -8f); close()
            down(w1, deep, -8f, 1f)
            save(); clip()
            for (i in 0..6) {
                val x = i * 5.6f - 17f
                begin(); move(x - 2f, -7.5f); quad(x + 1f, -3f, x + 7f, 0f); stroke(w0, 1.8f)
            }
            begin(); move(-17f, -4f); quad(0f, 0.6f, 18f, -5f); stroke(w1, 1.35f)
            restore()
            begin(); move(-17f, -8f); quad(-1f, -2.6f, 18.4f, -8.4f); stroke(tint(crest, w1, 0.45f), 1.6f)
            restore()
        }
        restore()
    }
}

/** A hermit crab whose shell is a tiny terminal. */
internal object HuskDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val away = m[Part.Retreat]
        val swap = m[Part.SideStep]
        val flag = m[Part.Flag]
        val wave = m[Part.Pincer]
        val open = m[Part.Nip]
        val console = m[Part.Console]
        val type = console * (1f - away)
        val press = m[Part.Key]
        val hide = 12.6f * away + 26f * swap + 11f * s + 7f * clamp(m.poke) + 3f * m.worry
        val bob = 0.5f * sin(m.t * 2f) - m.hop * 8f - g(m) * 0.9f * abs(sin(m.step * 2f * Pi))
        val claw = 10f * wave + 7f * m.comfort + 4f * m.release + 4.2f * abs(m.tip) + m.ask * 8f + m.glad * 7f
        save(); shift(0f, (1f - m.out) * 46f + bob)
        fun leg(x: Float, k: Float) {
            val step = 2f * sin(swap * 6f * Pi + k) * sin(swap * Pi) + sin(m.phase * 7f + k * 2f) * m.work * 1.6f
            begin(); move(x, -6f); quad(x - 3.4f + step, -6.5f, x - 3.8f + step, 0f); stroke(w0, 1.7f)
        }
        val g = g(m)
        // A crab goes sideways and never needs to turn. More legs come out from under the shell.
        if (g > 0f) for (i in 0 until 6) scuttle(m, i, g, bob) else { leg(-3f, 0f); leg(2f, 1f); leg(7f, 2f) }
        // The monitor rests on a continuous carapace. The face changes sides beneath the glass.
        val screenX = 9.6f - 10f * away - 21f * swap
        val tuck = sin(swap * Pi)
        val inside = max(away, tuck)
        // The narrowest part of the back still spans the three pairs of legs.
        if (inside > 0f) {
            begin(); oval(0f, -5.3f, 9.6f * inside, 4.2f * inside)
            down(w1, w0, -9f, -1.1f)
        }
        val face = -13f + hide
        val under = -9.6f - 2f * tuck
        begin(); move(face, -9.6f + 4f * away)
        quad(screenX, under - 5f, screenX + 6f * (1f - 2f * swap), under)
        quad(screenX + 9f * (1f - 2f * swap), -2f, screenX, -1.6f)
        quad((screenX + face) * 0.5f, 0f, face, -2f); close()
        down(tint(w1, w0, 0.38f), w0, -11f, 0f)
        // Lift the tips into the housing, leaving only the low belly and legs visible.
        save(); shift(hide, -4.8f * inside)
        shift(-13f, 0f); grow(1f - 0.6f * inside, 1f - 0.19f * inside); shift(13f, 0f)
        if (swap > 0.5f) { shift(-26f, 0f); grow(-1f, 1f) }
        begin(); move(-17f, -2f); curve(-20f, -11.5f, -9f, -13.6f, 0f, -10f); to(4f, -1.4f)
        quad(-8f, 0.4f, -17f, -2f); close(); down(w1, w0, -13f, 0f); begin(); move(-14.6f, -4.6f); quad(-13f, -3.4f + 1.2f * m.glad - 1.6f * m.worry, -11.4f, -4.8f)
        stroke(deep, 1f)
        for (i in 0 until 2) {
            val ex = -16.4f + i * 6f
            val ey = -15.4f - 3.2f * wave + 3f * type + 2f * m.comfort - 3f * m.release + 3f * flag * (i - 1f) - 2.6f * m.ask + 2.4f * m.worry + 1.2f * m.listen
            line(-14f + i * 3.6f, -9f, ex, ey + 2f, w0, 1.9f); dot(ex, ey, 2.9f, snow); eye(m, ex - 0.4f, ey, 2.1f, 2.9f, pupil)
        }
        lens(m, -13.4f, -15.4f - 3.2f * wave + 3f * type + 2f * m.comfort - 3f * m.release - 1.5f * flag - 2.6f * m.ask + 2.4f * m.worry + 1.2f * m.listen, 3.1f, 2.8f)
        val hand = max(max(wave, flag), max(type, max(m.comfort, m.release)))
        val cx = -19.5f - 3.7f * wave - 4.8f * flag + 12.5f * type
        val cy = -3.4f - claw * 1.15f - 7f * flag + press * 3f - g * (3f + 1.4f * sin(m.step * 2f * Pi))
        begin(); move(-15.9f, -7.5f)
        quad(cx + 2f, -4.6f - 1.2f * hand, cx + 1.7f, cy - 1.3f)
        to(cx - 2f, cy); quad(cx - 1.4f, -0.5f, -15.5f, -3f)
        quad(-14f, -5f, -15.9f, -7.5f); close(); down(tint(w0, deep, 0.45f), w0, cy - 1f, -3f)
        save(); shift(cx, cy); turn(-0.25f - 0.4f * wave + 0.4f * flag + 1.4f * type - 0.5f * m.ask + 0.18f * sin(m.phase * 7f) * m.work); begin(); move(3f, 2.6f)
        curve(-5f, 5f, -9f - 3f * open, -1f, -5.4f - 4f * open, -5f - 2f * open)
        curve(-5.4f - 3.8f * open, -2.6f, -3.6f, -1.6f, -2f, -2.2f + 2f * open)
        curve(-3f, -4f, -2f + 2f * open, -6f, -0.2f + 3.8f * open, -6.6f - 3f * open)
        curve(3.6f + 2f * open, -4f, 4.4f, 0f, 3f, 2.6f)
        close(); down(w1, w0, -6f, 4f); restore(); restore()
        save(); shift(screenX, -13.2f - 2f * tuck)
        glow(0f, 8.3f, 8.6f, coal, 0.44f)
        turn(-0.07f + 0.16f * sin(swap * 3f * Pi) - 0.11f * away + 0.12f * m.release + 0.05f * sin(m.phase * 7f) * m.work + 0.05f * m.start + g * (0.07f * sin(m.step * 2f * Pi) + 0.12f * m.wind))
        if (first > 0f) growHusk(m)
        begin()
        box(-13.5f, -10.5f, 27f, 21.5f, 6.5f); down(furLo, furDeep, -10f, 11f); begin(); box(-13.5f, -10.5f, 27f, 20f, 6.5f); down(fur, furLo, -10f, 10f); begin()
        box(-10.6f, -7.8f, 21.2f, 14.4f, 3.8f); fill(pupil)
        val on = 1f - 0.75f * s
        var c = w1
        // The prompt clears before the eyes or the next row appear.
        val eyes = max((away - 0.64f) * 5f, (m.comfort - 0.5f) * 4f)
        val rows = max((type - 0.14f) * 6f, (flag - 0.05f) * 16.8f)
        val change = if (eyes > 0f) eyes else if (rows > 0f) min(rows, -eyes) else min(-eyes, -rows)
        save()
        if (change < 0.84f) grow(1f, 0.01f + 0.99f * clamp(change / 0.84f))
        if (m.ask > 0.5f) { c = call }
        if (m.worry > 0.5f) { c = rose }
        if (m.ask > 0.5f) {
            begin(); move(-2.6f, -2.9f); curve(-2.6f, -6.4f, 3f, -6.2f, 2.8f, -2.7f); curve(2.7f, -0.8f, 0.1f, -0.7f, 0.1f, 1.5f); stroke(c, 1.9f)
            dot(0.1f, 4.3f, 1.1f, c)
        } else if (m.glad > 0.5f) {
            val d = clamp(m.st / 0.3f)
            begin(); move(-4.6f, -0.4f); to(-1.4f, 2.6f); to(mix(-1.4f, 4.8f, d), mix(2.6f, -4f, d)); stroke(c, 2f)
        } else if (m.worry > 0.5f) {
            line(-2.8f, -3.4f, 2.8f, 2.2f, c, 1.9f); line(2.8f, -3.4f, -2.8f, 2.2f, c, 1.9f)
        } else if (away > 0.64f || m.comfort > 0.5f) {
            for (i in -1..1 step 2) {
                val x = i * 4.3f
                if (away > 0.5f) {
                    dot(x, -0.7f, 3.1f, crest)
                    dot(x - 0.7f * console, -0.7f, 1.5f, pupil)
                } else {
                    begin(); move(x - 2.5f, 0f); quad(x, -4.4f, x + 2.5f, 0f); stroke(c, 1.6f)
                }
            }
        } else if (type > 0.14f || flag > 0.05f) {
            val lines = if (flag > 0.05f) 3f else 1f + (1f + press) * 1.2f
            for (i in 0..2) {
                val show = clamp(lines - i)
                if (show == 0f) break
                val y = -4f + 3.6f * i
                begin(); move(-7f, y - 1.2f); to(-5.6f, y); to(-7f, y + 1.2f); stroke(w0, 1.1f * show)
                line(-3f, y, mix(-3f, 3f + 3.2f * sin(i * 5f + press), show), y, c, 1.65f * show)
            }
        } else if (m.work > 0.5f) {
            save(); begin(); box(-9.4f, -6.6f, 18.8f, 12f, 2.4f); clip()
            val run = part(m.phase * 1.7f) * 3.4f
            val n = m.phase * 1.7f - part(m.phase * 1.7f)
            for (i in 0 until 5) {
                val w = 4f + 10f * hash(n + i)
                line(-7.4f + 3f * hash(n + i + 40f), -6.2f + i * 3.4f - run + 1.4f, -7.4f + w, -6.2f + i * 3.4f - run + 1.4f, pick(i < 4f, w0, c), 1.4f)
            }
            restore()
        } else {
            begin(); move(-7f, -4.2f); to(-4.4f, -1.8f); to(-7f, 0.6f); stroke(c, 1.7f, on)
            val typed = m.listen * (1f + 4.6f * part(m.t * 0.5f))
            val blink = pick(part(m.t * 1.1f) < 0.55f, 1f, 0.15f)
            if (typed > 0.4f) { line(-1.6f, 0.6f, -1.6f + typed, 0.6f, c, 1.6f, 0.8f) }
            line(-1.2f + typed * 1.4f, 0.7f, 1.4f + typed * 1.4f, 0.7f, c, 1.7f, on * blink)
        }
        restore()
        if (first > 0f) for (i in 0 until 3) dot(-12f, -3.4f + i * 2.9f, 0.7f, tint(pupil, c, pick(i == 0, on, 0.35f)), first)
        if (second > 0f) for (i in 0 until 3) {
            val bx = 9.6f + 2.3f * (i % 2) - 1.5f * (i / 2)
            val by = 8.4f - 2.2f * (i / 2) + 0.7f * (i % 2)
            dot(bx, by, 1.7f * second, snow); dot(bx, by - 0.1f, 0.75f * second, furDeep)
        }
        if (worn.head == Thing.headphones) head(m, 0f, -10f, 0f, 27f) else head(m, mix(-3f, -10f, second) + 15f * third, -9.8f - 9.4f * third, 0f, mix(16f, 11f, second), -0.06f)
        restore()
        if (type > 0.01f) {
            save(); shift(-8f, 5f - 8f * type)
            begin(); box(-10f, -4f, 20f, 8f, 2.4f); down(fur, furDeep, -4f, 4f)
            for (i in 0..4) pill(i * 3.4f - 6.8f, -1.2f + press * (i % 2 - 0.5f), 2.5f, 3.4f, if (i == 2) w1 else pupil)
            restore()
        }
        restore()
    }

    private fun g(m: Mood) = m.go

    private fun Pen.scuttle(m: Mood, i: Int, g: Float, bob: Float) {
        val hind = i > 2
        val x = if (hind) 8f + 4.4f * (i - 3) else -3f + 5f * i
        val fx = if (hind) mix(x, m.foot(i), g) else mix(x - 3.8f, m.foot(i), g)
        val fy = -m.lift(i) * g - bob
        begin(); move(x, -6f); quad((x + fx) / 2f + (if (hind) 2.4f else -2.4f), -8.4f - 0.6f * m.lift(i), fx, fy); stroke(if (i % 2 == 1) tint(w0, deep, 0.3f) else w0, 1.7f, if (hind) g else 1f)
    }
}

/** An aerial, a coral that has settled on the shell, and a second small screen. It is drawn behind the first one. */
private fun Pen.growHusk(m: Mood) {
    val s = clamp(m.sleep)
    val on = 1f - 0.6f * s
    var c = w1
    if (m.ask > 0.5f) { c = call }
    if (m.worry > 0.5f) { c = rose }
    val sway = 0.7f * sin(m.t * 1.8f) + 1.6f * habit(m, 2.6f) + 0.8f * sin(m.phase * 7f) * m.work
    if (second > 0f) {
        for (i in 0 until 5) {
            val k = i - 2f
            taper(-7.6f + k * 1.4f, -9.4f, k * 0.9f, -4f, k * 2.5f + 0.4f * sway, -(8.6f - 1.3f * abs(k)), 3f, tint(w2, pick(i % 2 == 0, w0, crest), 0.35f), second)
            dot(-7.6f + k * 1.4f + (k * 2.5f + 0.4f * sway) * second, -9.4f - (8.6f - 1.3f * abs(k)) * second, 1.15f * second, tint(w2, crest, 0.5f))
        }
    }
    val rise = 9f * third
    val x = 9f - 1.4f * third
    line(x, -9.4f - rise, x + 2.4f * first + sway, -9.4f - rise - 7f * first, furLo, 1.3f)
    shine(x + 2.4f * first + sway, -9.4f - rise - 7f * first, 1.5f, c, first * on * mix(1f, 0.5f + 0.5f * sin(m.t * 5f), 0.6f * m.life))
    if (third > 0f) {
        save(); shift(5.4f, -9.6f); turn(0.09f); grow(third, third); begin(); box(-8f, -10f, 16f, 12f, 3.6f); down(fur, furLo, -10f, 1f); begin(); box(-6f, -8.1f, 12f, 7.6f, 2.2f); fill(pupil)
        begin()
        for (i in 0..14) {
            val q = i / 14f
            val y = -4.3f + (1f + 1.2f * m.work * m.effort + m.ask - 0.8f * s) * sin(q * 9f - m.t * 3f - m.phase * 6f) * sin(q * Pi)
            if (i == 0) move(-4.6f + 9.2f * q, y) else to(-4.6f + 9.2f * q, y)
        }
        stroke(c, 1.25f, on); restore()
    }
}

/** A whale that is far too big for the box, so there is never more of it to see. */
internal object BluffDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val g = m.go
        // Where it stops it comes up at once, and looks around.
        val spray = m[Part.Fountain]
        val fin = m[Part.FlipperUp]
        val wave = m[Part.FinWave]
        val sound = m[Part.Sound]
        val wag = m[Part.TailWave]
        val calf = m[Part.CalfJump]
        val swims = g * smooth(abs(m.wind), 0.02f, 0.16f)
        val dive = max(sound, clamp(max(m.work * (1.05f - max(calf, max(fin, spray))), max(swims, g * (1f - m.body)))))
        // It turns round where nobody sees it, below.
        val under = smooth(m.body, 0.1f, 0.9f)
        val out = dive * under
        val hy = 7f + 6f * calf + 2.4f * m.comfort - 2.4f * m.release - 1.8f * m.tip - m.breath - 13f * m.ask - 6f * m.glad + 3f * m.worry + 4f * s - 1.2f * sin(m.t * 1.2f) - 1.4f * m.listen + 6f * m.poke
        save(); shift(0f, (1f - m.out) * 44f)
        if (under < 1f) shift(0f, 9f * (1f - under))
        if (dive > 0.02f) {
            val q = mix(if (g > 0f) part(m.step + 0.12f) else part(m.phase * 0.42f + 0.62f), 0.65f + 0.06f * wag, sound)
            val back0 = sin(clamp(q / 0.5f) * Pi)
            val tail = sin(clamp((q - 0.34f) / 0.62f) * Pi)
            val bx = (15f - 26f * q) * m.body
            begin(); oval(bx, 15f - 17f * back0 * out, 18f + 4f * swims, 14f); down(furLo, coal, -3f, 12f); if (swims > 0f) { val y = 15f - 17f * back0 * out; begin(); move(bx - 21f, y - 2f); quad(bx - 14f, y - 6.4f, bx - 5f, y - 1f); quad(bx, y + 4f, bx - 2f, y + 12f); to(bx - 20f, y + 8f); close(); fill(fur, swims); eye(m, bx - 9f, y - 7.2f, 2.4f, 3.4f, snow); begin(); move(bx - 13f, y - 10.4f); quad(bx - 8f, y - 12.4f, bx - 2f, y - 12.4f); stroke(snow, 1.2f, 0.4f * swims) }; begin(); move(bx + 3f, 3f - 17f * back0 * out)
            quad(bx + 7f, -3.6f - 17f * back0 * out, bx + 11.4f, -2f - 17f * back0 * out); quad(bx + 9f, 0.6f - 17f * back0 * out, bx + 10f, 6f - 17f * back0 * out)
            close(); fill(furDeep); save(); shift((20f - 13f * q) * m.body, 10f - 24f * tail * out); turn((-0.22f + 0.5f * q + 0.36f * wag) * m.body); begin(); move(-2.6f, 16f)
            curve(-1.6f, 9f, -1.6f, 5f, -2f, 2.6f); curve(-5f, 2.8f, -10.6f, 1.4f, -14f, -5f); curve(-9.4f, -5.4f, -3.4f, -4.6f, 0f, -1.2f)
            curve(3.4f, -4.6f, 9.4f, -5.4f, 14f, -5f); curve(10.6f, 1.4f, 5f, 2.8f, 2f, 2.6f); curve(1.6f, 5f, 1.6f, 9f, 2.6f, 16f); close()
            down(furLo, furDeep, -6f, 8f); begin(); move(-10.6f, -3.2f); quad(-4f, -2.6f, 0f, 1f); quad(4f, -2.6f, 10.6f, -3.2f); stroke(fur, 0.9f, 0.6f)
            if (first > 0f) { begin(); move(-14f, -5f); curve(-10.6f, 1.4f, -5f, 2.8f, -2f, 2.6f); stroke(furHi, 1.1f, 0.8f * first); begin(); move(14f, -5f); curve(10.6f, 1.4f, 5f, 2.8f, 2f, 2.6f); stroke(furHi, 1.1f, 0.8f * first) }
            if (second > 0f) for (i in 0 until 6) { val k = pick(i < 3, -1f, 1f); val n = i % 3; shine(k * (3.4f + 3.6f * n), 0.2f - 1.5f * n, 1.05f, w1, second) }
            restore()
            if (third > 0f && sound == 0f) { save(); shift(bx - 3f + 7f * swims, 1.6f - 17f * back0 * out + 15f * g * (1f - min(1f, 2.5f * back0 * out))); island(m, third); restore() }
            if (swims > 0.6f) head(m, bx - 6.6f, 1.2f - 17f * back0 * out + 15f * (1f - min(1f, 2.5f * back0 * out)), 0f, 12.6f, -0.24f)
        }
        val a = (1f - clamp(dive * 1.6f)) * under
        if (a > 0.02f) {
            save(); shift(0f, hy + 22f * (1f - a)); turn(0.16f * m.ask + 0.04f * sin(m.t * 1.2f) + 0.06f * m.worry); begin(); move(-25f, 24f)
            curve(-27f, -7f, -15f, -20.5f, 2f, -20.5f); curve(17f, -20.5f, 27f, -7f, 30f, 24f); close(); down(furLo, coal, -20f, 8f); begin(); move(-25f, 24f)
            curve(-26f, 4f, -22f, -5.6f, -12f, -5.4f); curve(-5f, -5.2f, -1f, 4f, 0f, 24f); close(); fill(fur)
            for (i in 0 until 4) { begin(); move(-20.6f + i * 4f, -2.8f); quad(-20f + i * 4.2f, 6f, -19.6f + i * 4.6f, 20f); stroke(furLo, 1f, 0.8f) }
            begin(); move(-22.4f, -1.4f); quad(-15f, -7f + 2f * m.glad, -5.6f, -5.6f + 1.8f * m.worry - 1.6f * m.glad); stroke(coal, 1.2f, 0.85f)
            eye(m, -1.6f, -10.4f, 2.9f, 4.2f, snow); begin(); move(-13.4f, -16.2f); quad(-7f, -19f, 0f, -18.8f); stroke(snow, 1.3f, 0.4f)
            if (first > 0f) growBluff(m)
            head(m, -5.4f, -18.8f, 0f, 14f, -0.2f)
            restore()
        }
        if (fin > 0f || m.comfort > 0f) {
            val lift = max(fin, 0.66f * m.comfort)
            save(); shift(12f, 10f - 12f * lift); turn(1.43f - 0.81f * lift + 0.39f * wave)
            glow(0f, 0f, 6f, coal, 0.38f)
            begin(); move(-4f, 1f); curve(-7f, -9f, -3f, -20f, 2.5f, -21f)
            curve(7f, -17f, 7f, -9f, 3f, 2f); quad(-1f, 5f, -4f, 1f); close(); down(furHi, furDeep, -20f, 4f)
            begin(); move(-3f, -3f); quad(-4.4f, -12f, 2f, -19f); stroke(crest, 1.2f)
            restore()
        }
        if (spray > 0f) for (i in -2..2) {
            val h = (9.5f - 1.4f * abs(i) + sin(m.t * 8f + i)) * spray
            val wide = (i * (6.4f - 1.4f * third) - 5.2f * third) * spray
            begin(); move(-3f * third, hy - 19.7f); quad(-3f * third, hy - 20f - 1.4f * h, wide, hy - 20f - 0.62f * h)
            stroke(if (i % 2 == 0) w1 else crest, 2.2f * spray)
            dot(wide, hy - 20f - 0.62f * h, 1.6f * spray, w1)
        }
        if (calf > 0f) {
            val arc = m[Part.CalfPath]
            save(); shift(27f - 52f * arc, 14f - 28f * calf * sin(Pi * arc))
            turn(1.26f * cos(Pi * arc))
            begin(); move(-10f, 2f); curve(-12f, -7f, -2f, -9f, 5f, -3f)
            quad(9f, 0f, 13f, 0f); quad(0f, 8f, -10f, 2f); close(); down(w1, w0, -6f, 5f)
            begin(); move(-10f, 1f); quad(-4f, 5f, 9f, 1f); quad(-3f, 10f, -10f, 1f); close(); fill(snow)
            begin(); move(10f, 1f); quad(13f, -6f, 17f, -5f); to(15f, 0f); to(18f, 3f); quad(13f, 5f, 10f, 1f); close(); fill(w0)
            dot(-5f, -1.5f, 1.6f, deep)
            save(); shift(2f, 2f); turn(0.57f * sin(18f * m.t)); begin(); oval(0f, 1f, 1.8f, 3.8f); fill(deep)
            restore(); restore()
        }
        val jet = clamp(m.glad * 1.2f + m.ask * 0.9f * m.life * pick(part(m.st * 0.55f) < 0.6f, 1f, 0f) + 0.25f * m.start)
        if (jet > 0.03f) {
            val c = tint(w1, call, m.ask)
            val by = hy - 20.5f
            for (i in 0 until 18) {
                val q = part(m.t * 1.4f + hash(i))
                val k = (hash(i + 3f) - 0.5f) * 2f
                dot(4f + k * 14f * q * q, by - 19f * jet * sin(q * Pi * 0.78f) * (1f - 0.4f * abs(k)), (0.9f + 1.2f * hash(i + 6f)) * (1f - 0.4f * q), tint(c, crest, hash(i + 9f)), jet * (1f - q))
            }
        }
        if (s > 0.4f) {
            for (i in 0 until 2) {
                val q = part(m.t * 0.3f + i * 0.5f)
                dot(3f + 2f * sin(q * 5f), hy - 21f - 8f * q, 0.7f + 1.2f * q, w1, (1f - q) * 0.5f * clamp(4f - m.st))
            }
        }
        restore()
    }

    /** Barnacles on its brow, then lights along its side, then an island that has grown on its back. */
    private fun Pen.growBluff(m: Mood) {
        val on = 1f - 0.45f * clamp(m.sleep)
        for (i in 0 until 4) {
            val x = -13.4f + 2.9f * (i % 3) + 1.3f * (i / 3)
            val y = -14.2f - 1.5f * (i % 3) + 3.3f * (i / 3)
            dot(x, y, (1.75f - 0.3f * (i % 2)) * first, fur); dot(x + 0.2f, y - 0.3f, 0.7f * first, furLo)
        }
        for (i in 0 until 2) { begin(); move(11f + 3.4f * i, -15.6f + 2.2f * i); quad(14.6f + 3.2f * i, -13f + 2.4f * i, 16f + 3f * i, -8.6f + 2.6f * i); stroke(fur, 1.1f, 0.75f * first) }
        if (second > 0f) for (i in 0 until 7) {
            val run = 0.6f + 0.4f * sin(m.t * 1.8f - i * 0.8f)
            shine(4.4f + 2.7f * i, -12.6f + 0.09f * i * i + 1.1f * i, 1.35f - 0.07f * i, tint(w1, call, m.ask), second * on * run)
        }
        if (third > 0f) { save(); shift(9.4f, -18.6f); turn(0.28f); island(m, third); restore() }
    }

    private fun Pen.island(m: Mood, much: Float) {
        val sway = 0.05f * sin(m.t * 1.3f) + 0.12f * habit(m, 3.4f)
        grow(much, much); begin(); move(-8f, 1.6f); curve(-6.4f, -2.6f, -2f, -3.4f, 1.4f, -2.8f); curve(5f, -3f, 7.4f, -1f, 8.4f, 2.4f); close(); down(w1, tint(w0, deep, 0.4f), -3f, 2f)
        save(); shift(2f, -2.4f); turn(sway); line(0f, 0.6f, 0f, -5f, furDeep, 1.5f)
        begin(); oval(-2.3f, -5.6f, 2.7f, 2.4f); oval(2.2f, -5.9f, 2.6f, 2.3f); oval(0f, -8f, 3f, 2.7f); down(tint(w1, crest, 0.35f), w0, -10f, -3f); restore()
        begin(); box(-5.2f, -5f, 3.4f, 3f, 0.4f); fill(furHi); begin(); move(-6f, -4.8f); to(-3.5f, -7.2f); to(-1f, -4.8f); close(); fill(furDeep)
        shine(-3.5f, -3.4f, 0.75f, tint(crest, call, m.ask), 1f)
    }

    override fun Pen.before(m: Mood) {
        water(m, 2f, 28f, (0.95f - 0.55f * clamp(m.sleep)) * m.out)
        wake(m, 24f, m.out)
    }
}
