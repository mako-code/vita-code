package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.care.Prop
import dev.mako.vita.code.ui.play.care.prop
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

// Pets from around the house. Lengths are in dp from the seat of the pet on the edge, up is negative.

/** A cat that pushes things off the edge. */
internal object SootDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val cyc = part(m.phase * 0.62f)
        val push = m.work * smooth(cyc, 0.18f, 0.5f) * (1f - smooth(cyc, 0.62f, 0.8f))
        val reach = m[Part.Forelegs]
        val crouch = m[Part.Gather]
        val backUp = m[Part.HighBack]
        val wipe = m[Part.WipeEar]
        val hug = m[Part.Hug]
        val strike = m[Part.Strike]
        val ready = m[Part.WindUp]
        val knead = m.comfort * (0.5f + 0.5f * sin(10f * m.t))
        val b = -m.hop * 8f
        val g = m.go
        val leap = leaps(m) * g
        val air = air(m)
        // In the air it is stretched out, and on the ground it gathers itself for the next leap.
        val long = 3f * max(0f, leap)
        val arch = 3.4f * max(0f, -leap) - 1.2f * max(0f, leap)
        save(); shift(0f, (1f - m.out) * 46f + b)
        if (g >= 0.6f) { shift(0f, -b - (1f - m.out) * 46f); hangs(m); shift(0f, b + (1f - m.out) * 46f) }
        if (g > 0f) for (i in 0 until 2) limb(m, 2 * i + 1, long, arch, air, b)
        shift(3f, -air)
        val down = 8f * s + 2f * m.worry + 3f * m.poke + 4f * crouch - backUp * 9f
        val yarn = m[Part.Yarn]
        val toss = m[Part.TossYarn]
        val block = m[Part.Block]
        if (block > 0f) {
            val hit = m[Part.BatAway]
            save(); shift(-19f - 10f * hit, 5f - 8.8f * block + 11f * hit * hit); turn(-2.2f * hit)
            begin(); box(-3.8f, -3.8f, 7.6f, 7.6f, 1.8f); down(crest, w0, -4f, 4f); restore()
        }
        if (s < 0.9f) {
            val fall = smooth(cyc, 0.5f, 0.66f)
            val bx = -15f - 9f * smooth(cyc, 0.2f, 0.5f)
            val by = -3.4f + 20f * fall * fall
            val a = clamp(m.work * 2f) * smooth(cyc, 0f, 0.12f)
            save(); shift(bx, by + 8f * (1f - a)); turn(-fall * 1.6f); begin(); box(-3.2f, -3.2f, 6.4f, 6.4f, 1.7f); down(w1, w0, -3f, 3f); restore()
        }
        if (third > 0f) {
            val sway = 3.6f * m.tip + 1.6f * sin(m.t * 1.3f) + 1.6f * m.glad * sin(m.t * 7f + 1f) + 1.8f * m.work * sin(m.phase * 3f + 1f) + 2f * habit(m, 3f)
            val high = max(0.34f, 1f - s) * (1f - 0.35f * m.worry)
            save(); shift(3f * (m.tail - 1f), 0f); round(m.tail, 14f, 0.5f) { shift(9.4f + 3f * g + long * 0.5f, -6f - 10f * g - 4f * backUp); turn((0.75f + 0.16f * leap) * g); shift(-11f, 2f)
            begin(); move(11f, -2f); curve(20.5f, -3f, 21f, -13f * high, 17.4f + sway * 0.5f + 4f * m[Part.TailUp], -16.5f * high); curve(14.8f + sway + 6f * m[Part.TailUp], -19.6f * high + 6f * m[Part.TailUp], 17f + sway + 10f * m[Part.TailUp], -24.4f * high + 10f * m[Part.TailUp], 20f + sway + 8f * m[Part.TailUp], -23.4f * high + 11.6f * m[Part.TailUp]); stroke(furDeep, 3.7f, third)
            begin(); move(17.4f + sway * 0.5f + 4f * m[Part.TailUp], -16.5f * high); curve(14.8f + sway + 6f * m[Part.TailUp], -19.6f * high + 6f * m[Part.TailUp], 17f + sway + 10f * m[Part.TailUp], -24.4f * high + 10f * m[Part.TailUp], 20f + sway + 8f * m[Part.TailUp], -23.4f * high + 11.6f * m[Part.TailUp]); stroke(tint(w0, furDeep, 0.35f), 2f, third)
            ember(m, 20f + sway + 8f * m[Part.TailUp], -23.4f * high + 11.6f * m[Part.TailUp], third) }; restore()
        }
        val turned = m.body < 1f
        if (turned) { save(); shift(3f * (m.body - 1f), 0f) }
        round(m.body, 3f, mix(0.8f, 0.52f, g)) {
            cape(m, mix(5.4f, 0f, g), mix(-19f + down, -21f, g), mix(14f, 17f, g), mix(18.6f - down, 11f, g))
            // From the throat to the withers, rump, hock and belly in one contour.
            val arching = backUp * (1f - g)
            val front = mix(-7.5f - 4.8f * reach, -14f - long, g)
            val bottom = mix(0f, -10.5f, g)
            val top = mix(-18.5f + down, -19.6f - arch, g)
            val hip = mix(13.6f, 13.4f + long, g)
            begin(); move(front, bottom)
            curve(front - 1.5f, bottom - 6f, front - 2f, top + 8f * arching, -4f - 4f * arching, top + 1.4f + 4f * arching)
            curve(-1f + 2f * arching, top - 4f * arching, hip - 6f, top - 2f, hip - 2f, top + 6f)
            curve(hip + 1.4f, top + 11f, hip + 0.3f, bottom - 5f, hip, bottom)
            val leg = 5.6f * arching
            quad(hip - 3.2f, bottom + 0.6f, hip - 5.5f, bottom)
            curve(hip - 7f, bottom - leg, 5f, bottom - 2.25f * leg, 2f, bottom - 2.15f * leg)
            quad(-2f, bottom - 1.9f * leg + 5f * g, front, bottom)
            close(); down(furDeep, coal, top, bottom)
            if (second > 0f) {
                save(); clip()
                for (i in 0..2) {
                    val y = top + 5f + i * 3.6f
                    taper(12.6f + i, y, -4f, -0.4f, -8.2f + i, 2.3f, 2.1f, tint(w1, crest, 0.2f), second)
                }
                restore()
            }
            if (g < 0.9f) {
                val knee = -7.5f - 4f * arching
                begin(); move(5f, -0.5f); curve(8.5f, -2.6f, 4f, knee + 2f, 7.5f, knee - 1.5f)
                curve(11.5f, knee - 5f, 14f, knee, 13.2f, -1.5f)
                quad(11f, 0f, 5f, -0.5f); close(); down(furDeep, coal, knee - 3f, 0f)
                pill(8.4f, -1.35f, 8.6f, 3.1f, furDeep)
            }
        }
        if (turned) restore()
        val warm = (0.75f + 0.25f * sin(m.t * 2.2f)) * (1f - 0.5f * s)
        val c0 = tint(w1, call, 0.8f * m.ask)
        if (worn.back != null && worn.back != Thing.cape) { save(); shift(3f * (m.body - 1f), 0f); round(m.body, 4f, 0.7f) { shift(-3f * g, -7.4f * g - arch); back(m, 8.4f, -7f + down * 0.4f, -3f, -14f + down * 0.8f) }; restore() }
        // The face always looks out at us, so its head is as wide as ever and only goes across.
        val hx = mix(-5.5f - 1.6f * m.listen - 1.4f * push - 6.3f * reach - 3.4f * strike + 3.8f * ready + 3.2f * hug + wipe * 2f, -17f - long, g).let { (it + 3f) * m.head - 3f }
        // Follow the work with a small nod, perk up for a question and bounce when it lands.
        val nod = m.life * (0.85f * m.work * sin(m.phase * 4f) - 2.2f * m.glad * abs(sin(m.t * 6f)))
        val hy = nod + mix(-22.5f + 12.4f * s + 3.1f * m.worry + 4.65f * m.poke + 6.9f * reach + 6f * crouch + 3f * strike + 2.6f * wipe + 2.4f * m[Part.WashPaw] + 1.5f * m.comfort - 1.3f * m.release, -20.4f - 0.6f * arch + 1.4f * leap, g) + 1.4f * m.listen + 0.5f * sin(m.t * 1.9f)
        val tilt = 0.16f * m.ask * m.life - 0.09f * m.listen + 0.14f * m.worry - 0.1f * push + 0.08f * m.start + 0.12f * s -
            0.35f * wipe - 0.16f * m[Part.WashPaw] + 0.18f * hug - 0.12f * reach + 0.1f * m.release
        // Below the chin, and behind the paw it lifts.
        if (first > 0f || worn.neck != null || worn.back == Thing.cape) {
            save(); shift(hx, hy); turn(tilt)
            if (first > 0f && worn.neck == null) {
                val soft = 0.4f * sin(m.t * 1.6f)
                begin(); move(-7.6f, 4.6f); curve(-9.4f, 8.4f, -7.4f, 9.4f, -6.2f, 11.4f * first); quad(-4.4f, 11f, -3.4f, 13.4f * first + soft); quad(-0.8f, 13f, 0.4f, 15.4f * first + soft); quad(2f, 12.8f, 4.2f, 12.8f * first); quad(4.8f, 10.6f, 7f, 10f * first); curve(8.6f, 8f, 8f, 6f, 7.4f, 4.6f); close(); down(tint(furLo, fur, 0.35f), rim, 7f, 15f)
            }
            if (worn.neck == Thing.scarf) {
                // The knot slides up onto the shoulder as the chin comes down.
                val lift = max(reach, max(crouch, s))
                shift(1.4f + 4.1f * lift, 7.8f - 2.6f * lift)
                turn(-0.67f * lift)
                val cloth = if (worn.pale) snow else w1
                val fold = if (worn.pale) fur else w0
                val stripe = if (worn.pale) w0 else snow
                // Let the end drape over the shoulder, bending down with gravity even in a stretch.
                save(); shift(5.2f, 1f)
                turn(-tilt + 0.67f * lift + 0.08f * sin(m.t * 2f) + 0.48f * m.wind)
                val hang = 7.8f - 1.6f * lift
                val side = 3.3f + 1.4f * lift
                begin(); move(-2.2f, -1.5f); quad(side - 2.2f, 1.6f, side - 2.1f, hang)
                quad(side + 0.3f, hang + 1.1f, side + 2.7f, hang - 0.2f)
                quad(side + 2.4f, 0.5f, 1.4f, -2f); close(); down(fold, cloth, 1f, hang)
                for (i in 0..1) {
                    val y = hang - 3f + 1.9f * i
                    begin(); move(side - 2.1f, y); quad(side, y + 0.4f, side + 2.3f, y - 0.35f); stroke(stripe, 0.88f)
                }
                for (i in 0..2) line(side - 1.3f + 1.7f * i, hang, side - 1.1f + 1.7f * i, hang + 1.55f, fold, 0.65f)
                restore()
                begin(); move(-8.6f, -2.5f); quad(0f, 1.7f, 8.9f, -2.5f)
                quad(11.6f, 0f, 8.4f, 2.1f); quad(0f, 5.6f, -8.2f, 2.2f)
                quad(-10.4f, 0.4f, -8.6f, -2.5f); close(); down(fold, cloth, -1f, 3.2f)
                for (i in -1..1) line(i * 6.6f, -0.9f, i * 6.4f + 0.5f, 3.3f - 1.1f * abs(i), stripe, 1.1f)
            } else neck(m, pick(worn.neck == Thing.bell, 4.4f, 1.2f), 6.8f, 17f, 0.06f)
            restore()
        }
        val lift = m.ask * 9f + m.glad * 6f + 3.6f * knead + 4f * m.release
        shift(-3f, air); if (g > 0f) for (i in 0 until 2) limb(m, 2 * i, long, arch, air, b); shift(3f, -air); save()
        shift(hx, hy)
        turn(tilt)
        if (first > 0f) {
            for (i in 0 until 4) { val k = pick(i < 2, -1f, 1f); val n = (i % 2).toFloat(); taper(k * (9.6f - 1.4f * n), 2f + 2.6f * n, k * 2.6f, 0.4f + n, k * (5.4f - n), -0.6f + 2.8f * n, 4.2f, rim, first) }
        }
        for (i in 0 until 2) {
            val k = i * 2f - 1f
            save(); shift(k * 6.3f, -6f); turn(0.2f * m.tip + k * (0.1f + 0.21f * m.comfort + 0.34f * crouch + (if (i == 0) 0.87f * wipe else -0.18f * ready) + 0.75f * m.worry + 0.3f * m.poke) + 0.12f * bell((part(m.t * 0.31f + i * 0.4f) - 0.5f) * 26f)); begin()
            move(-4.2f, 3.4f); quad(-2.6f, -4f, k * 1.4f, -8.4f); quad(3.4f, -3.6f, 4.2f, 3.4f); close(); fill(furDeep); begin(); move(-1.9f, 1.6f)
            quad(-1.2f, -2.6f, k * 0.9f, -5f); quad(1.8f, -2.4f, 2.2f, 1.6f); close(); fill(w0)
            if (first > 0f) taper(k * 1.2f, -6.6f, k * 0.5f, -2.6f, k * 1.8f, -4.6f, 1.8f, rim, first)
            restore()
        }
        begin(); move(0f, -8.4f); curve(8f, -8.6f, 11.6f, -3.6f, 10.8f, 1.8f); curve(10f, 6.8f, 5f, 8.4f, 0f, 8.4f); curve(-5f, 8.4f, -10f, 6.8f, -10.8f, 1.8f)
        curve(-11.6f, -3.6f, -8f, -8.6f, 0f, -8.4f); close(); down(rim, furDeep, -9f, 6f)
        val c = tint(w1, call, m.ask)
        if (second > 0f) for (i in 0 until 3) { val k = i - 1f; taper(k * 2.6f, -7.4f + 0.4f * abs(k), k * 0.1f, 1.6f, -k * 0.3f, 3.4f - 0.9f * abs(k), 1.5f, tint(c0, crest, 0.2f), second, warm) }
        val smile = smooth(max(max(wipe, hug), max(backUp, m.release)), 0.38f, 0.8f) * (1f - smooth(m.lid, 0.15f, 0.61f))
        if (smile > 0f) {
            for (i in 0..1) {
                val x = i * 9.4f - 4.7f
                begin(); move(x - 2.8f, 0.2f); quad(x, -0.1f - 3.2f * smile, x + 2.8f, 0.2f)
                stroke(c, 1f + 0.46f * smile)
            }
        } else if (m.glad > 0.5f || m.sleep > 0.55f) {
            eyes(m, 0f, -0.2f, 4.7f, 3f, 4f, c)
        } else {
            pill(-4.7f, -0.2f, 5f, 5.2f * max(0.12f, m.lid * (1f - 0.25f * m.worry - 0.5f * m.poke)), c, 1f, -0.1f - 0.3f * m.worry)
            pill(4.7f, -0.2f, 5f, 5.2f * max(0.12f, m.lid * (1f - 0.25f * m.worry - 0.5f * m.poke)), c, 1f, 0.1f + 0.3f * m.worry)
            pill(-4.7f + m.gx * 1.1f, -0.2f + m.gy * 0.6f, 1.7f + 0.3f * m.ask, 4.4f * max(0.1f, m.lid), pupil)
            pill(4.7f + m.gx * 1.1f, -0.2f + m.gy * 0.6f, 1.7f + 0.3f * m.ask, 4.4f * max(0.1f, m.lid), pupil)
        }
        begin(); move(-1.5f, 3.2f); to(1.5f, 3.2f); to(0f, 4.8f); close(); fill(fur); begin(); move(-2.4f, 6f); quad(-1.2f, 6.8f, 0f, 5.2f); quad(1.2f, 6.8f, 2.4f, 6f)
        stroke(fur, 0.8f, 0.8f)
        if (m.lid > 0.65f && m.sleep < 0.5f && m.glad < 0.5f) {
            val sheen = smooth(m.lid, 0.65f, 1f) * 0.85f
            for (i in 0..1) dot(9.4f * i - 5.18f + m.gx * 1.1f, -1.32f + m.gy * 0.6f, 0.51f, snow, sheen)
        }
        lens(m, m.gx * 0.3f, -0.2f, 4.7f, 3.9f); if (worn.head == Thing.headphones) head(m, 0f, -7f, 0f, 20f) else head(m, 0f, -7.2f, 0f, 10.6f)
        if (m[Part.Lick] > 0f) pill(-2f, 6.8f, 3f, 4.8f * m[Part.Lick], rose, 1f, 0.46f)
        restore()
        val washing = m[Part.WashPaw]
        val x = -20f + 16f * hug + 3f * toss
        val y = -5.8f - 17.5f * toss - 3.3f * hug + 13.2f * (1f - yarn)
        if (yarn > 0f) {
            begin(); move(x - 2f, y + 3f); val drape = 5f * (1f - yarn)
            quad(x - 6f, drape - 3f, x - 9f, drape - 2f); quad(x - 11f, drape - 1f, x - 13f, drape - 3.2f)
            stroke(w0, 0.95f)
            prop(Prop.Yarn, x, y + 6f, -2.8f * toss + 3f * hug, size = 1.2f)
        }
        // Keep the same two forelegs from rest to full extension. The elbow leads around the cheek.
        if (g < 0.6f) {
            val size = clamp(1f - 1.7f * g)
            val caught = clamp(toss + hug)
            val near = -4.8f - 3.1f * reach + 1.6f * hug
            val shoulder = -8.5f + 2.9f * reach + 1.5f * crouch
            val px = -8.2f - 8.6f * push - 13.6f * reach - 11.6f * strike - 5.8f * ready - knead * 3f
            val py = -2.1f - lift - 13.8f * ready - 2f * strike
            val pawX = mix(mix(px, hx - 3.1f - 8.9f * wipe, washing), x - 5f, caught)
            val pawY = mix(mix(py, hy + 8.4f - 13f * wipe, washing), y + 2.2f, caught)
            val bend = max(washing, max(ready, caught))
            val elbowX = mix((near + pawX) * 0.5f + 1.6f * reach, pawX - 5f - 1.6f * wipe, bend)
            val elbowY = mix(-3.3f - 2f * reach, (shoulder + pawY) * 0.5f + 5.4f, bend)
            val foot = mix(-1.4f - 12f * reach - 1.4f * m.comfort, x + 5.2f, hug)
            val up = mix(-1.85f - 2.8f * (m.comfort - knead), y + 2.5f, hug)
            forepaw(1.6f, -6.4f, 1.8f - 7f * reach + 4.2f * hug, -3f, foot, up,
                (2.58f + 0.38f * hug) * size, hug, furDeep, coal)
            forepaw(near, shoulder, elbowX, elbowY, pawX, pawY, (2.82f + 0.36f * bend) * size,
                bend, rim, furDeep)
        }
        restore()
    }

    override fun Pen.before(m: Mood) { if (m.go < 0.6f) hangs(m) }

    /** Its tail hangs over the edge. Under way it draws it along behind itself. */
    private fun Pen.hangs(m: Mood) {
        val sw = sin(m.t * 1.5f) * 2.4f + sin(m.t * 7f) * 2.4f * m.glad + sin(m.phase * 3f) * 2f * m.work
        val a = max(clamp((m.out - 0.6f) * 3f), m.go)
        val curl = 5f * m.ask - 3f * m.worry
        val high = clamp(m[Part.TailUp] + 0.68f * m.comfort + 0.47f * m.release)
        val bend = high * (1f - high)
        if (a > 0f && m.hop < 0.05f) round(m.tail, mix(18f, 14f, m.body), 0.4f) {
            val g = m.go
            val wave = 3f * sin(m.step * 2f * Pi - 1.2f) * g
            shift(0f, -air(m) + (1f - m.out) * 46f * g)
            // The curve straightens from the root. The tip follows a wider arc and curls in last.
            val tx = mix(mix(23.5f + sw, 35f, g), 19f + sw, high) + 17f * bend
            val ty = mix(mix(10.6f - curl, -21f + wave * 2f, g), -29f, high)
            val elbowX = mix(mix(18f + sw * 0.6f, 28f, g), 23f, high) + 11f * bend
            val elbowY = mix(mix(8f, -14.6f + wave, g), -19f, high)
            val u = mix(mix(17.6f + sw, 31f, g), 25f, high) + 18f * bend
            val v = mix(mix(11f, -15.6f + wave * 1.4f, g), -27f, high)
            val endX = mix(mix(21f + sw, 33f, g), 23f + sw, high) + 16f * bend
            val endY = mix(mix(13f - curl, -18f + wave * 1.8f, g), -31f, high)
            val hip = -4.9f - 6.6f * m[Part.HighBack]
            begin(); move(13f, mix(hip, -15.4f, g))
            curve(mix(18.9f, 21f, g), mix(hip - 0.3f, -19f, g), mix(18.5f + sw * 0.3f, 23f, g) + 4f * high, mix(5f, -13f + wave * 0.4f, g) - 16f * high, elbowX, elbowY)
            curve(u, v, endX, endY, tx, ty); stroke(furDeep, 3.7f, a)
            if (second > 0f) {
                begin(); move(elbowX, elbowY); curve(u, v, endX, endY, tx, ty)
                stroke(tint(w0, furDeep, 0.35f), 2f, a * second)
                ember(m, tx, ty, a * second)
            }
        }
    }

    /** So high it is above the edge between two leaps. */
    private fun air(m: Mood) = m.go * (4.4f * max(0f, leaps(m)) + 0.7f * (1f - m.fast) * abs(sin(m.step * 2f * Pi)))

    /** The two in front reach out, the two behind push off. One of each pair is further away. */
    private fun Pen.limb(m: Mood, i: Int, long: Float, arch: Float, air: Float, b: Float) {
        val hind = i > 1
        val x = hip(m, i, if (hind) 12f + long else -9f - long)
        val far = i % 2 == 1
        leg(x, -11.5f - air - (if (hind) arch * 0.5f else 0f), m.foot(i), high(m, i, air) - b, 13.5f, if (hind) 1f else -1f, if (hind) 5f else 4.4f, if (far) coal else furDeep, if (far) furDeep else rim, m.go)
    }

    /** The end of a tail, which glows on as soot does. */
    private fun Pen.ember(m: Mood, x: Float, y: Float, much: Float) {
        val on = much * (1f - 0.4f * clamp(m.sleep))
        val c = tint(w1, call, 0.8f * m.ask)
        val lick = 1f + 0.12f * sin(m.t * 6f) + 0.1f * sin(m.t * 9.7f)
        glow(x, y - 1f, 9f, c, 0.6f * on * (0.45f + 0.55f * dark))
        begin(); move(x + 0.5f * sin(m.t * 4f), y - 6.4f * much * lick); curve(x + 1f, y - 3.6f, x + 2.7f, y - 2f, x + 2.4f, y + 0.4f); curve(x + 2f, y + 2.6f, x - 2f, y + 2.6f, x - 2.4f, y + 0.4f); curve(x - 2.6f, y - 1.6f, x - 0.8f, y - 3f, x + 0.5f * sin(m.t * 4f), y - 6.4f * much * lick); close()
        down(crest, c, y - 6f, y + 2f, on)
    }
}

/** A lantern. The flame is what is awake in it, and the edge is lit by it. */
internal object WickDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val door = m[Part.Blinds]
        val visitor = m[Part.Visitor]
        val twin = m[Part.SplitFire]
        val free = m[Part.FreeFlame]
        val hop = m[Part.FireHop]
        val sw = 0.09f * m.tip + 0.05f * sin(m.t * 1.2f) + 0.17f * sin(m.t * 8f) * m.ask + 0.13f * m.start + 0.1f * sin(m.t * 9f) * m.glad
        val g = m.go
        // It swings along as if somebody carried it by its handle: the foot comes down ahead, and all of it passes over that.
        val swing = -m.foot(0) / 34f * g
        val lit = (1f - 0.88f * s) * (1f - 0.45f * m.worry)
        val c = tint(w1, call, m.ask)
        val flick = 0.5f + 0.5f * sin(m.t * 9f + 2f * sin(m.t * 5.3f))
        val hot = 0.42f * m.comfort + 0.38f * m.release + 0.71f + 0.13f * m.breath + 0.14f * abs(m.tip) + 0.3f * m.work * m.effort * flick
        save(); shift(0f, (1f - m.out) * 46f - m.hop * 7f); glow(0f, -14f, 27f + 5f * m.work * m.effort, c, 0.30f * lit * hot * (0.45f + 0.55f * dark)); if (g > 0f) { shift(0f, -34f); turn(swing); shift(0f, 34f) }; turn(sw); begin()
        val handle = 4.6f + 4f * m.comfort + 2.8f * door
        val base = -28.5f + 3.8f * max(m.comfort, door)
        move(-handle, base); curve(-handle, -36f + 4f * m.comfort, handle, -36f + 4f * m.comfort, handle, base); stroke(furLo, 1.7f)
        if (first > 0f) growWick(m, c, lit)
        begin(); box(-10f, -25f, 20f, 20.5f, 6.4f)
        down(tint(sheet, c, 0.20f * lit), tint(sheet, c, 0.42f * lit), -25f, -5f)
        if (third > 0f) for (i in 0 until 2) { val r = 7.4f + 2.4f * i + 0.5f * sin(m.t * 1.6f + i); save(); begin(); box(-10f, -25f, 20f, 20.5f, 6.4f); clip(); begin(); oval(0f, -13.4f, r, r * 1.08f); stroke(tint(c, crest, 0.5f), 0.9f, third * lit * (0.75f - 0.25f * i)); restore() }
        save()
        shift(-(26f + 3f * second) * free - 4.6f * twin, 6f * free - 7.5f * hop - 6.4f * sin(free * Pi))
        if (free > 0f || twin > 0f) {
            glow(0f, -12f, 12f, c, max(free, twin) * 0.48f)
            if (free > 0f) for (i in -1..1 step 2) {
                val k = 2.1f * i
                line(k, -10.6f, k + 1.8f * i * hop, -6.5f - 1.5f * hop * i, w0, 1.5f * free)
            }
        }
        val sway = -5f * visitor - 2f * m.tip + sin(m.t * 3.1f) * 1.1f + sin(m.phase * 7f) * 1.3f * m.work + m.gx * 0.8f - 5f * m.wind * g
        val h = (12.4f + 4f * m.release - 3.2f * m.comfort - 2.4f * twin + 2f * m.ask + 2.2f * flick * m.work - 3.6f * m.worry + 1.4f * m.glad) * (1f - 0.80f * s) + 1.6f * s
        val w = (5.7f + 1.2f * m.comfort - 1.4f * twin + 0.5f * m.glad) * (1f - 0.62f * s)
        begin(); move(sway, -7f - h); curve(sway * 0.4f + w * 0.5f, -7f - h * 0.62f, w, -7f - h * 0.44f, w, -10.6f + 2.4f * s)
        curve(w, -6f, -w, -6f, -w, -10.6f + 2.4f * s); curve(-w, -7f - h * 0.44f, -w * 0.2f + sway * 0.4f, -7f - h * 0.55f, sway, -7f - h); close()
        down(crest, c, -6f - h, -7f, 0.35f + 0.65f * lit)
        if (s < 0.55f) { eyes(m, sway * 0.15f, -10.8f, 2.4f, 1.8f, 2.7f, pupil); lens(m, sway * 0.15f, -10.8f, 2.4f, 2.1f) }
        restore()
        if (twin > 0f) {
            save(); shift(4.5f * twin, -7.5f)
            val h2 = 11f * twin
            begin(); move(0f, -h2); curve(8.5f * twin, 0f, 2.5f * twin, 0f, 0f, 0f)
            curve(-2.5f * twin, 0f, -8.5f * twin, 0f, 0f, -h2); close(); down(snow, w2, -h2, 0f)
            for (i in -1..1 step 2) dot(i * 1.6f * twin, -3.4f * twin, 0.85f * twin, pupil)
            restore()
        }
        if (door > 0f) for (i in -1..1 step 2) {
            save(); shift(i * 10f, -14f); grow(door, 1f)
            begin(); box(if (i == 1) -10f else 0f, -8.5f, 10f, 17f, 1.2f); down(furLo, furDeep, -8f, 8f)
            for (j in -1..1) line(-i * 8f, j * 3.8f, -i * 2f, j * 3.8f, w1, 1.35f)
            restore()
        }
        begin(); move(-6.6f, -22.4f); quad(-7.6f, -15f, -6.8f, -8.6f); stroke(snow, 1.2f, 0.34f * (1f - door)); begin(); move(-9.4f, -24f); quad(-5f, -29.8f, 0f, -29.8f)
        quad(5f, -29.8f, 9.4f, -24f); close(); down(furLo, furDeep, -30f, -24f); begin(); box(-11.2f, -25.4f, 22.4f, 2.9f, 1.4f); fill(furLo); begin()
        box(-11.2f, -5.8f, 22.4f, 5.8f, 2.4f); down(furLo, furDeep, -6f, 0f); line(-10f, -22.5f, -10f, -6f, furLo, 1.3f); line(10f, -22.5f, 10f, -6f, furLo, 1.3f)
        neck(m, 0f, -26f, 20f)
        if (m.worry > 0.2f || s > 0.4f) {
            val a = max(m.worry, s * 0.6f * clamp(3f - m.st * 0.5f))
            for (i in 0 until 4) {
                val q = part(m.t * 0.4f + i * 0.25f)
                dot(sin(q * 6f + i * 2f) * 2.4f, -31f - 11f * q, 0.8f + 1.5f * q, faint, a * 0.55f * (1f - q))
            }
        }
        restore()
        if (visitor > 0f) {
            save(); shift(-19f + 6f * visitor, 8f - 32f * visitor + 2f * sin(11f * m.t) + 46f * (1f - m.out))
            turn(0.35f * sin(m.t * 6f))
            val spread = 0.56f + 0.44f * abs(sin(16f * m.t))
            for (i in -1..1 step 2) {
                begin(); oval(i * 3.5f * spread, -1.5f, 3.8f * spread, 4.4f)
                oval(i * 2.4f * spread, 2.6f, 2.7f * spread, 2.9f); fill(crest)
                dot(i * 3.9f * spread, -1.6f, spread * 1.55f, w0)
                line(0f, -2f, i * 2f, -6f, fur, 0.9f)
            }
            pill(0f, 0f, 2f, 8.5f, deep); restore()
        }
        if (m.work > 0.05f) {
            val a = m.phase * 2.2f
            val r = 16f + 2.6f * sin(a * 2.7f)
            val mx = r * cos(a)
            val my = -18f + 7f * sin(a * 1.6f) + (1f - m.out) * 46f
            val f = abs(sin(m.t * 31f))
            save(); shift(mx, my); turn(0.5f * sin(a)); begin(); oval(-1.9f * f - 0.5f, -0.4f, 2f * f + 0.5f, 2.3f); oval(1.9f * f + 0.5f, -0.4f, 2f * f + 0.5f, 2.3f)
            fill(furHi, m.work); pill(0f, 0f, 1.1f, 4f, furLo, m.work); restore()
        }
    }

    override fun Pen.before(m: Mood) {
        val c = tint(w1, call, m.ask)
        val a = 0.75f * (1f - 0.9f * clamp(m.sleep)) * (1f - 0.4f * m.worry) * m.out
        begin(); move(0f, 0.5f); to(34f, 0.5f); fade(c, 0f, 34f, 1.4f, a); begin(); move(0f, 0.5f); to(-34f, 0.5f); fade(c, 0f, -34f, 1.4f, a)
    }
}

/** Scrolls on its roof and feet, then an arm to each side with a small lantern that never goes out, then moths of light. */
private fun Pen.growWick(m: Mood, c: Int, lit: Float) {
    for (i in 0 until 2) {
        val k = i * 2f - 1f
        taper(k * 8.4f, -24.6f, k * 4.8f, 0.4f, k * 6.8f, -3.4f, 3f, furLo, first)
        begin(); move(k * 4f, -28f); curve(k * 6.4f, -32.6f, k * 10.6f, -31.6f, k * 9.8f, -28.8f); curve(k * 9.2f, -27.2f, k * 7.2f, -28f, k * 7.8f, -29.2f); stroke(furLo, 1.3f, first)
    }
    for (i in 0 until 2) { val k = i * 2f - 1f; begin(); move(k * 8f, -3.6f); quad(k * 13.4f, -4f, k * 13.2f, -0.2f); to(k * 9f, -0.2f); close(); fill(furLo, first) }
    if (second <= 0f) return
    for (i in 0 until 2) {
        val k = i * 2f - 1f
        val much = second
        val hang = 0.7f * sin(m.t * 1.5f + i * 2f) + 1.3f * habit(m, 2.8f, 0.2f * i) + 1.6f * m.ask * sin(m.t * 8f + i)
        begin(); move(k * 9.6f, -20f); curve(k * 13f, -19f, k * 15f, -25.4f, k * 18.4f * much, -23.4f); stroke(furLo, 1.4f, much)
        val x = k * 18.4f + hang
        line(k * 18.4f, -23.4f, x, -19.6f, furLo, 1.1f, much)
        glow(x, -15.4f, 9f + 3f * third, c, 0.55f * much * (0.45f + 0.55f * dark) * max(0.55f, lit))
        begin(); box(x - 3f, -19.4f, 6f, 7.6f, 1.8f); fill(tint(sheet, c, 0.35f), much); begin(); move(x, -18.6f); curve(x + 0.6f, -16.6f, x + 1.9f, -15.8f, x + 1.7f, -14.4f); curve(x + 1.4f, -12.7f, x - 1.4f, -12.7f, x - 1.7f, -14.4f); curve(x - 1.8f, -15.6f, x - 0.4f, -16.4f, x, -18.6f); close(); fill(tint(c, crest, 0.55f), much)
        begin(); box(x - 3.6f, -20.2f, 7.2f, 1.7f, 0.8f); box(x - 3.6f, -12.6f, 7.2f, 1.7f, 0.8f); fill(furLo, much)
    }
    if (third > 0f) for (i in 0 until 3) {
        // The moths have come to stay. One sits on the roof, two go round.
        val a = m.t * 0.7f + m.phase * 1.4f + i * 2.4f
        val sits = i == 0
        val x = if (sits) -17.6f else (13f + 3f * i) * cos(a)
        val y = if (sits) -25.4f else -31f + 4.4f * sin(a * 1.7f) - i
        val f = if (sits) 0.72f + 0.28f * cos(m.t * 2.2f) * m.life else 0.45f + 0.5f * abs(sin(m.t * 11f + i))
        glow(x, y, 6.5f, c, 0.5f * third * (0.45f + 0.55f * dark))
        for (j in 0 until 2) { val k = j * 2f - 1f; begin(); move(x, y + 1f); curve(x + k * 1.6f * f, y - 3.8f, x + k * 5f * f, y - 3.6f, x + k * 4.4f * f, y - 0.6f); curve(x + k * 3.8f * f, y + 1.8f, x + k * 1.6f * f, y + 2.4f, x, y + 1f); close(); fill(tint(c, crest, 0.45f + 0.3f * j), third * (0.95f - 0.25f * m.sleep)) }
        pill(x, y + 0.4f, 1f, 3.4f, furDeep, third)
    }
}

/** A kettle that comes to the boil. */
internal object SimmerDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val pour = m[Part.TipPot]
        val cup = m[Part.Cup]
        val stream = m[Part.Stream]
        val whistle = m[Part.WhistleJet]
        val spoon = m[Part.Spoon]
        val swirl = m[Part.Swirl]
        val puff = m[Part.Steam]
        val pop = m[Part.LiftLid]
        val heat = clamp(0.35f * m.comfort + 0.26f * whistle + m.work * (0.3f + 0.8f * m.effort) + m.ask)
        val rat = sin(m.t * 37f) * heat
        val b = -m.hop * 8f + rat * 0.35f
        save(); shift(2f, (1f - m.out) * 44f + b); turn(0.03f * rat + 0.16f * m.glad * sin(m.t * 8f) - 0.12f * m.listen + 0.08f * m.start + 0.1f * m.worry)
        if (cup > 0f) {
            if (stream > 0f) {
                val angle = -0.59f * pour
                val x = -10f - 9.5f * cos(angle) + 21.7f * sin(angle)
                val y = -9.5f * sin(angle) - 21.7f * cos(angle)
                begin(); move(x, y); quad(-32f, y, -32f, mix(y, -6.5f, stream))
                stroke(w1, 2.7f * stream)
            }
            shift(-10f, 0f); turn(-0.59f * pour); shift(10f, 0f)
        }
        val g = m.go
        if (g > 0f) {
            // From one foot to the other, and what is in it goes along.
            for (i in 0 until 2) {
                val fx = m.foot(i) - 2f
                val fy = -m.lift(i) * g - b
                line((-6f + 13f * i) * m.body + (5f * i - 2.5f) * (1f - m.body), -4f * g, mix(-7.4f + 16f * i, fx, g), fy - 2f, furDeep, 3f, g)
                pill(mix(-7.4f + 16f * i, fx - 0.8f, g), fy - 1.1f, 6.4f, 3f, furLo, clamp(g * 2f))
            }
            shift(0f, -3f * g - 0.8f * g * abs(sin(m.step * 2f * Pi))); turn(g * (0.12f * sin(m.step * 2f * Pi + 0.6f) + 0.06f * m.wind))
        }
        val sq = 1f - 0.05f * s - 0.1f * m.poke
        grow(1f + (1f - sq) * 0.6f, sq)
        // The steam curls up behind the bird. Leave the spout clear for the tea.
        val trail = third * (1f - max(max(pour, whistle), max(pop, spoon)))
        if (trail > 0f) for (i in 0 until 5) {
            val c = tint(pick(i % 2 == 0, w1, w2), crest, 0.45f - 0.08f * i)
            val far = (1f - 0.35f * m.ask) * (1f - 0.12f * i * 0.5f)
            if (m.head < 1f) { save(); grow(sided(m.head, 0.3f), 1f) }
            begin()
            for (j in 0..24) {
                val q = j / 24f
                val roll = sin(q * 7f - m.t * (1.3f + 2.2f * heat) + i * 0.55f) * (0.6f + 2f * q) * (1f + 0.4f * heat)
                val x = -19.4f - 5.5f * sin(min(1f, q * 2.2f) * Pi) * (1f - q) + 41f * q * q * far
                val y = -20.6f - (17.8f - 1.2f * i) * pow(sin(min(1f, q * 1.25f + 0.02f) * Pi * 0.5f), 0.8f) + roll + 4f * q * q + 9f * m.ask * q
                if (j == 0) move(x, y) else to(x, y)
            }
            fade(tint(c, call, 0.8f * m.ask), -6f, 22f, 1.5f - 0.12f * i, trail * (0.95f - 0.13f * i) * (1f - 0.7f * s) * (1f - 0.8f * m.ask))
            if (m.head < 1f) restore()
        }
        begin(); move(-8.6f, -19f); curve(-9f, -31f, 10f, -31f, 9.6f, -19f); stroke(furDeep, 2.6f); if (m.head < 1f) { save(); grow(sided(m.head, 0.3f), 1f) }; begin(); move(-10.5f, -13.6f)
        curve(-15.5f, -13f, -15f, -19f, -20.6f, -20.4f); to(-18.6f, -23.4f); curve(-11f, -22f, -12.4f, -17.4f, -7f, -18.4f); close(); down(w1, w0, -23f, -12f); if (m.head < 1f) restore(); begin()
        move(-6.4f, -21f); curve(-15f, -19f, -15f, -4f, -10.6f, -1f); quad(0f, 1.2f, 11.6f, -1f); curve(16f, -4f, 16f, -19f, 7.4f, -21f); close()
        ball(tint(w1, crest, 0.28f), w0, -5f, -15f, 22f); begin(); move(-9.4f, -8.4f); quad(-10.4f, -14.6f, -6f, -17.6f); stroke(snow, 1.6f, 0.5f)
        if (first > 0f) {
            save(); begin(); move(-6.4f, -21f); curve(-15f, -19f, -15f, -4f, -10.6f, -1f); quad(0f, 1.2f, 11.6f, -1f); curve(16f, -4f, 16f, -19f, 7.4f, -21f); close(); clip()
            for (r in 0 until 2) {
                begin()
                for (i in 0..20) { val x = -14f + 1.45f * i; val y = pick(r == 0, -16.4f, -2.6f) + 0.9f * sin(x * 0.95f + r); if (i == 0) move(x, y) else to(x, y) }
                stroke(pick(r == 0, crest, tint(w0, deep, 0.55f)), pick(r == 0, 1.5f, 1.7f), first * 0.95f)
            }
            for (i in 0 until 6) dot(-11.4f + 4.9f * i, -4.9f, 0.75f, crest, 0.8f * first)
            restore()
            for (i in 0 until 2) { val k = i * 2f - 1f; pill(0.6f + k * 8f, -0.7f, 5f, 2.4f, furLo, first * (1f - clamp(g * 2f))) }
        }
        if (pop > 0f) {
            begin(); oval(0.35f, -20.6f, 7f, 1.9f * pop); fill(deep)
            if (spoon > 0f) {
                val angle = 0.65f * swirl
                save(); shift(swirl * 3f, -20.6f); turn(angle)
                val top = -14f * spoon
                line(0f, 0f, 0f, top, furHi, 1.8f)
                begin(); oval(0f, top, 2.6f * spoon, 4f * spoon); down(furHi, furLo, top - 4f, top + 4f)
                restore()
            }
        }
        if (puff > 0f && whistle < 0.05f) for (i in -1..1) {
            val x = (7f + 5.4f * puff) * i
            val h = -20.5f - 8f * puff + 2f * abs(i)
            begin(); oval(x, h, puff * 4.5f, puff * 4.2f); oval(x - 2f * puff, h + 2f * puff, puff * 3.8f, puff * 3.1f)
            fill(tint(snow, w1, 0.4f))
        }
        val lid = -7.5f * pop - 3f * m.release - 2.3f * abs(m.tip) - 2.6f * heat * abs(sin(m.t * 21f)) - 1.8f * g * m.fast * abs(sin(m.step * 2f * Pi - 0.5f)) - 3.2f * m.poke - 8f * m.worry
        save(); shift(0.5f + 3f * m.worry + 9.4f * spoon, lid - 20.4f + 2.8f * spoon)
        turn(-0.23f * pop + 0.64f * spoon + 0.08f * rat + 0.36f * m.worry)
        shift(0f, 20.4f); begin(); move(-7.4f, -20.4f); quad(0f, -26.4f, 7.4f, -20.4f)
        quad(0f, -18.8f, -7.4f, -20.4f); close(); down(w1, w0, -25f, -19f); dot(0f, -24.8f, 2f, furLo)
        if (second > 0f) {
            val nod = 0.12f * sin(m.t * 1.7f) + 0.35f * habit(m, 2.8f)
            save(); shift(0f, -25.4f); turn(nod); grow(second * sided(m.head, 0.5f), second); begin(); move(-3.8f, -1.6f); quad(-1.6f, -5.4f, 1.4f, -3.4f); quad(3.4f, -2.6f, 6f, -4.6f); quad(5f, 0.6f, 0.8f, 0.8f); quad(-2.6f, 0.8f, -3.8f, -1.6f); close(); fill(furHi)
            begin(); move(-3.4f, -2.6f); to(-6f, -1.9f); to(-3.4f, -1.2f); close(); fill(w0); dot(-2.2f, -2.6f, 0.6f, pupil); restore()
        }
        restore(); eyes(m, 0.4f, -9.4f, 4.6f, 2.5f, 3.7f, pupil); lens(m, 0.4f + m.gx * 0.5f, -9.4f, 4.6f, 3.5f); neck(m, 0.4f, -18.6f, 17f); head(m, 0.5f, -28f, -11f, 26f)
        dot(-8.2f, -5.6f, 1.7f, crest, 0.35f); dot(9f, -5.6f, 1.7f, crest, 0.35f)
        if (whistle > 0f) for (i in 0..2) {
            val j = clamp(whistle * 1.6f - i * 0.3f)
            if (j > 0f) {
                save(); shift(-20f - (4f + 6f * i) * j, -22f - (3f + 3f * i) * j); turn(-0.84f)
                begin(); oval(0f, 0f, (2.5f + i) * j, (1.1f + 0.5f * i) * j); stroke(crest, 1.3f * j)
                restore()
            }
        }
        val st = (1f - pour) * clamp(0.10f * (1f - s) + heat + 0.75f * g * m.fast)
        for (i in 0 until 9) {
            val q = part(m.t * (0.35f + 0.75f * heat) + hash(i))
            val jet = m.ask
            val dx = -20.6f * m.head - q * (5f + 17f * jet) - 2.4f * sin(q * 7f + i) * (1f - jet) - 34f * q * m.wind * g
            val dy = -23.4f - q * (13f - 5f * jet) + 2f * q * q * jet
            dot(dx, dy, 1f + 2.7f * q, tint(crest, call, 0.5f * m.ask), st * 0.55f * sin(clamp(q * 1.05f) * Pi))
        }
        restore()
    }

    override fun Pen.before(m: Mood) {
        val cup = m[Part.Cup]
        if (second > 0f || cup > 0.01f) {
            // The cup slides across the edge. A young kettle brings it up from below.
            val x = mix(19.6f, -30f, cup)
            val warm = tint(w1, call, m.ask)
            val size = mix(second, 1.5f, cup) * (1f - m.go)
            save(); shift(x, (1f - m.out) * 30f); grow(size, size)
            if (m.out > 0.7f && m.go < 0.98f) {
                begin(); oval(3.6f, -3.4f, 1.9f, 1.8f); stroke(fur, 1.1f); begin(); move(-3.8f, -6f); to(3.8f, -6f); curve(3.8f, -1.6f, 2.4f, -0.2f, 0f, -0.2f); curve(-2.4f, -0.2f, -3.8f, -1.6f, -3.8f, -6f); close(); down(furHi, fur, -6f, 0f)
                begin(); oval(0f, -6f, 3.8f, 0.9f); fill(tint(warm, deep, 0.35f)); line(-3.1f, -3.2f, 3.1f, -3.2f, warm, 0.9f)
                for (i in 0 until 2) { begin(); move(-1.2f + 2.4f * i, -7.4f); quad(-2.4f + 2.4f * i + sin(m.t * 2f + i), -9.6f, -0.8f + 2.4f * i + 0.8f * sin(m.t * 1.6f + i), -12f); stroke(tint(crest, faint, 0.4f), 0.8f, 0.55f * (1f - 0.7f * clamp(m.sleep))) }
            }
            restore()
        }
        val h = clamp(m.work * (0.3f + 0.8f * m.effort) + m.ask * 0.8f) * m.out
        if (h > 0.02f) {
            begin(); move(2f, 0.5f); to(24f, 0.5f); fade(tint(w1, call, m.ask), 2f, 24f, 1.7f, h); begin(); move(2f, 0.5f); to(-20f, 0.5f)
            fade(tint(w1, call, m.ask), 2f, -20f, 1.7f, h)
        }
    }
}

/** A beetle with a key in its back. It is wound up by the work. */
internal object CogDrawing : Drawing {
    override fun Pen.behind(m: Mood) {
        val s = clamp(m.sleep)
        val windUp = m[Part.Wind]
        val antenna = m[Part.Antenna]
        val scan = m[Part.Scan]
        val case = m[Part.Hatch]
        val gear = m[Part.Cogwheel]
        val propeller = m[Part.Propeller]
        val fly = m[Part.Flight]
        val run = m.phase * 8f
        val way = -6f * fly + 3f * fly * sin(m.t * 8f) + m.work * 9f * sin(m.phase * 0.6f)
        val open = clamp(0.42f * m.comfort + 0.92f * m.release + 0.48f * abs(m.tip) + m.glad + 0.5f * m.hop)
        val b = -4.1f * fly - 0.95f * fly * sin(m.t * 21f) - m.hop * 9f + 2.4f * s + 1.6f * m.poke - abs(sin(run)) * 0.5f * m.work
        val g = m.go
        // Tin on six quick legs: it shakes with every step.
        val rattle = g * (0.5f + 0.5f * m.fast)
        val shake = -1.1f * abs(sin(m.step * 2f * Pi)) * rattle
        save(); shift(way, (1f - m.out) * 42f + b)
        if (g > 0f) for (i in 3 until 6) lope(m, i, b)
        for (i in 0 until 3) {
            if (g > 0.3f) { lope(m, i, b); continue }
            val q = sin(run + i * 2.1f) * 2.2f * m.work
            val lx = -7f + i * 7.4f
            begin(); move(lx, -6f); to(lx - 3.6f + q, -4.6f - 1.2f * sin(run + i * 2.1f) * m.work); to(lx - 4.2f + q * 1.5f, -b * clamp(1f - m.hop * 3f) * (1f - fly) - 3f * fly)
            stroke(furDeep, 1.7f)
        }
        shift(0f, shake); turn(0.035f * sin(m.step * 4f * Pi + 1f) * rattle)
        if (third > 0f) for (i in 0 until 3) {
            val beat = 0.06f * sin(m.t * 2.2f + i) + 0.2f * habit(m, 2.8f, 0.05f * i) + 0.12f * m.glad * sin(m.t * 38f)
            save(); shift(9f * m.body, -13.6f); if (m.tail < 1f) grow(sided(m.tail, 0.3f), 1f); turn(1.12f + 0.3f * i + beat - 0.5f * open - (0.44f + 0.17f * sin(m.t * 31f)) * propeller); grow(third, third * (1f - 0.14f * propeller))
            begin(); move(-2.6f, 0f); curve(-5f, -9f, -3.4f, -17f, 0.6f, -19.6f + 1.6f * i); curve(4f, -15f, 4.6f, -7f, 2.4f, 0f); close(); fill(tint(ground, tint(pick(i == 1, w2, w1), crest, 0.35f), (0.58f - 0.065f * i) * (1f - 0.35f * s)))
            begin(); move(-2.6f, 0f); curve(-5f, -9f, -3.4f, -17f, 0.6f, -19.6f + 1.6f * i)
            stroke(crest, 0.8f, 0.75f * (1f - 0.45f * s))
            begin(); move(0f, -1f); quad(1.2f, -9f, 0.6f, -18f + 1.6f * i); stroke(crest, 0.6f, 0.6f * (1f - 0.45f * s)); restore()
        }
        if (propeller > 0f) for (i in -1..1 step 2) {
            if (i == 1 && third > 0f) continue
            save(); shift(3f, -14f)
            turn(i * (0.96f + 0.41f * sin(m.t * 31f)) * propeller)
            val r = propeller * 12f
            begin(); move(0f, 0f); curve(-10f * propeller, -r, -2f * propeller, -r - 3f, 0f, -r)
            curve(7f * propeller, -r, 4f * propeller, -r * 0.43f, 0f, 0f); close()
            down(crest, w0, -r, 0f)
            line(0f, 0f, 0f, -r, deep, propeller)
            restore()
        }
        save(); shift(3.4f * m.body, -18.4f - 2.7f * windUp + 1.8f * fly + 2.4f * m.comfort)
        val kt = 3.4f * Pi * windUp + 2.6f * m.comfort + 2f * m.release + 11f * propeller + m.phase * 3.4f + 0.11f * m.x * m.side + 0.4f * m.start + (m.ask * 0.35f * sin(m.t * 22f))
        val kx = cos(kt) * (1f + 0.48f * windUp)
        line(0f, 5f, 0f, -4.6f, furLo, 2f); begin(); oval(-4.1f * kx, -6.6f, 3.6f * abs(kx) + 0.5f, 3.7f); oval(4.1f * kx, -6.6f, 3.6f * abs(kx) + 0.5f, 3.7f)
        stroke(fur, 1.9f)
        if (second > 0f) shine(0f, -6.8f, 1.7f, tint(w1, call, m.ask), second * (1f - 0.5f * s))
        restore()
        if (third == 0f && open > 0.05f) {
            for (i in 0 until 2) {
                val k = i * 2f - 1f
                save(); shift(3f, -15f); turn(k * (0.5f + 0.5f * sin(m.t * 40f) * 0.3f) * open + 0.5f * open); begin(); oval(5f + 4f * open, -7f, 8.5f * open, 3.4f)
                fill(tint(ground, crest, 0.5f)); restore()
            }
        }
        save(); if (m.body < 1f) { shift(3.4f * m.body, 0f); grow(mix(0.72f, 1f, m.body), 1f); shift(-3.4f, 0f) }
        begin(); move(-10.5f, -4.5f); curve(-10.5f, -15f, -4f, -19.4f + m.worry * 2f, 3.2f, -19.4f + m.worry * 2f)
        curve(11.4f, -19.4f + m.worry * 2f, 17f, -13.6f, 17.4f, -4.5f); quad(4f, -1.6f, -10.5f, -4.5f); close(); ball(tint(w1, crest, 0.35f), w0, -1.5f, -17f, 20f)
        begin(); move(3.6f, -19.2f + m.worry * 2f); quad(6.4f, -11f, 4.4f, -3.2f); stroke(deep, 1.1f, 0.75f)
        for (i in 0 until 3) { dot(3.4f + (6.2f + i * 1.5f) * m.body, -13.6f + i * 3.4f, 0.95f, crest, 0.75f) }
        begin(); move(-5.6f, -11.4f); quad(-3.4f, -16.2f, 1.4f, -16.8f); stroke(snow, 1.3f, 0.55f)
        if (second > 0f) {
            save(); shift(3.4f + 6.8f * m.body - 2.2f * case, -9.6f - 0.4f * case)
            grow(1f - 0.55f * case, 1f - 0.55f * case); begin(); oval(0f, 0f, 4.9f * second, 4.7f * second); fill(tint(deep, pupil, 0.6f)); stroke(crest, 0.9f, 0.9f * second)
            for (i in 0 until 2) {
                val r = 2.5f - 0.7f * i
                val gx = -1.2f + 2.9f * i
                val gy = 0.9f - 2.3f * i
                val a0 = (0.63f * m.tip + m.phase * 3.4f + 0.3f * m.t) * pick(i == 0, 1f, -1.4f)
                begin()
                for (j in 0 until 6) { val a = a0 + j * 1.0472f; move(gx, gy); to(gx + r * cos(a), gy + r * sin(a)) }
                stroke(pick(i == 0, tint(w1, crest, 0.4f), furHi), 1.1f, second); dot(gx, gy, r * 0.62f, pick(i == 0, w1, fur), second); dot(gx, gy, r * 0.24f, deep, second)
            }
            restore()
        }
        if (case > 0f) {
            val r = 6.4f * case
            begin(); oval(8f, -10f, r, r); fill(pupil)
            save(); shift(8f, -10f); turn(gear * Pi * 2f)
            for (i in 0..7) {
                turn(Pi * 0.25f)
                pill(0f, -4.5f * case, 2.2f * case, 3f * case, crest)
            }
            begin(); oval(0f, 0f, r * 0.61f, r * 0.61f); stroke(crest, 2f * case)
            dot(0f, 0f, 1.7f * case, w0); restore()
            // The cover pivots on the upper edge of this opening as it widens.
            save(); shift(8f, -10f - r); turn(-1.98f * case)
            glow(0f, r * 0.5f, r, deep, 0.67f * case)
            begin(); oval(0f, r, r, r); down(crest, w0, 0f, 2f * r)
            dot(0f, 0f, 0.92f * case, w0)
            restore()
        }
        restore(); save()
        shift((-11.5f + 4f * s - 1.4f * g) * m.head, -8.6f + 1.6f * m.listen + 2.4f * m.worry + 2.6f * s + 0.8f * sin(m.step * 4f * Pi) * rattle); if (m.head < 1f) grow(sided(m.head, 0.62f), 1f); turn(-0.1f * m.listen + 0.12f * sin(m.phase * 4f) * m.work)
        for (i in 0 until 2) {
            val lift = 7f * antenna + 2.6f * scan * (2f * i - 1f) - 3f * m.comfort + 4f * m.ask - 3.4f * m.worry - 3f * s
            val w = 3.4f * scan + 3.2f * antenna * (2f * i - 1f) + sin(m.t * (2.4f + 7f * m.ask) + i * 1.4f) * (0.7f + 1.3f * m.ask)
            begin(); move(-1.6f + i * 3f, -5f); quad(-3.6f + i * 3.4f, -10f - lift * 0.6f, -6.4f + i * 4.6f + w, -11f - lift); stroke(furLo, 1.2f)
            dot(-6.4f + i * 4.6f + w, -11f - lift, 1.35f + 1.8f * antenna, tint(w1, call, m.ask))
        }
        if (first > 0f) {
            save(); shift(-3.4f, -4f); grow(first, first)
            begin(); move(-1.9f, 1.6f); curve(-6f, 0.4f, -8.6f, -3.6f, -7.8f, -9.6f); curve(-6f, -7.6f, -5.6f, -5.6f, -4.2f, -4.2f); curve(-3.8f, -5.8f, -3.2f, -7f, -2.2f, -8f); curve(-1.8f, -5f, 0.2f, -1.6f, 2.6f, -0.4f); close(); down(fur, furLo, -9f, 0f)
            if (second > 0f) { begin(); move(-1.8f, 0.2f); curve(-5f, -1f, -6.6f, -4f, -6.9f, -6.8f); stroke(tint(w1, call, m.ask), 1f, second * (1f - 0.4f * s)) }
            restore()
        }
        begin(); oval(0f, 0f, 6.4f, 6f); ball(furLo, furDeep, -2f, -3f, 9f); eyes(m, -1.4f, -0.4f, 2.6f, 2.3f, 3.2f, crest); lens(m, -1.4f, -0.4f, 2.6f, 2.3f); neck(m, 1.6f, 5f, 10f, -0.2f); head(m, 1f, -4.8f, 0f, 10.4f, 0.12f); restore()
        if (m.worry > 0.1f) {
            val k = sin(m.t * 14f) * 0.7f * m.worry
            begin()
            for (i in 0..22) {
                val q = i / 22f
                val sx = 9f + 3.4f * sin(q * 19f) * (1f - q * 0.2f) + k * q * 2f
                val sy = -16f - 11f * q * m.worry
                if (i < 1f) {
                    move(sx, sy)
                } else {
                    to(sx, sy)
                }
            }
            stroke(fur, 1.2f, m.worry)
        }
        restore()
    }

    private fun Pen.lope(m: Mood, i: Int, b: Float) {
        val x = hip(m, i, -7f + (i % 3) * 7.4f + (if (i > 2) 2f else 0f))
        val fx = m.foot(i)
        val fy = -m.lift(i) - b
        begin(); move(x, -6f); to((x + fx) / 2f - 1.6f, -5.4f - m.lift(i) * 0.6f); to(fx, fy); stroke(if (i > 2) coal else furDeep, 1.7f, if (i > 2) m.go else 1f)
    }
}
