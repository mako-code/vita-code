package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.clamp
import dev.mako.vita.code.ui.play.mix
import dev.mako.vita.code.ui.play.part
import dev.mako.vita.code.ui.play.smooth
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * How one kind gets along the edge. A cycle of its steps is [walk] dp long when it is slow and [run] when it is fast.
 * [feet] stand at these places beside its seat, [slow] and [quick] say when in a cycle each of them comes down, and each
 * stays there for [stands] of a slow cycle and [springs] of a quick one. It [hops], as a share of its highest jump,
 * [rocks] from side to side, and [rises] so far between its height at rest and the highest one.
 */
internal class Gait(
    val walk: Float, val run: Float, val hops: Float = 0f, val rocks: Float = 0f,
    val feet: FloatArray = None, val slow: FloatArray = feet, val quick: FloatArray = slow,
    val stands: Float = 0.62f, val springs: Float = 0.36f, val lifts: Float = 3f, val rises: Float = hops,
) {
    companion object { private val None = FloatArray(0) }
}

/**
 * The way of a pet along the edge, in dp from its seat. All of its steps follow from how far it has come, so they fit any
 * speed: a foot that is down stays where it is until the body has gone past it. It begins, brakes and turns by itself.
 */
internal class Way(private val gait: Gait) {
    var x = 0f
        private set

    /** In dp a second, to the right. */
    var speed = 0f
        private set

    /** Which way it wants to go: -1, 1, or 0 when it is where it wanted to be. */
    var wants = 0f
        private set

    /** How far it has got up to go, how much it runs and does not walk, and where in its cycle of steps it is. */
    var go = 0f
        private set
    var fast = 0f
        private set
    var phase = 0f
        private set

    private val at = FloatArray(gait.feet.size)
    private val from = FloatArray(gait.feet.size)
    private val high = FloatArray(gait.feet.size)

    /** How far a foot has come through the air, or -1 while it stands. [since] is where in its cycle it left, or -1 when it was only pulled along. */
    private val flown = FloatArray(gait.feet.size) { -1f }
    private val since = FloatArray(gait.feet.size)
    private var shown = 0f
    private var told = 1f

    /** For how long it has been on its way. */
    private var began = 0f

    init { stand(0f) }

    /** Goes on towards [to] for [seconds], at most [most] dp a second. True when it is there. [turned] is 1 when it looks where it goes, and -1 when it looks back. */
    fun heads(to: Float, most: Float, seconds: Float, turned: Float): Boolean {
        told = 0f
        var left = min(seconds, 0.1f)
        while (left > 0.0001f) {
            val dt = min(left, Tick)
            left -= dt
            val far = to - x
            if (abs(far) < 0.5f && abs(speed) < 20f) {
                x = to
                speed = 0f
                wants = 0f
                began = 0f
                return true
            }
            if (abs(far) > 5f || abs(speed) > 40f) wants = sign(far)
            began += dt
            val goal = clamp(far * Eases, -most, most)
            val gathers = goal * speed >= 0f && abs(goal) > abs(speed)
            // It crouches before it goes, and is not off before it has turned.
            val pull = if (gathers) Starts * smooth(began, -0.03f, 0.1f) * (0.12f + 0.88f * clamp(turned)) else Brakes
            speed += clamp(goal - speed, -pull * dt, pull * dt)
            x += speed * dt
        }
        return false
    }

    /** Is somewhere else at once. */
    fun stand(at: Float) {
        x = at
        speed = 0f
        wants = 0f
        go = 0f
        fast = 0f
        phase = 0f
        began = 0f
        shown = at
        for (i in this.at.indices) { this.at[i] = at + gait.feet[i]; flown[i] = -1f; high[i] = 0f }
    }

    /** Where foot [i] is, seen from the seat as [x] is, and how high above the edge. */
    fun foot(i: Int): Float = if (i < at.size) at[i] else shown
    fun lift(i: Int): Float = if (i < high.size) high[i] else 0f

    /** One frame. A habit may carry it [aside], and it takes steps for that too. [faces] is 1 while it looks to the left. */
    fun step(seconds: Float, aside: Float, faces: Float) {
        told += seconds
        if (told > 0.03f && speed != 0f) {
            // Nobody leads it any more, so it comes to a stand.
            x += speed * seconds
            speed -= speed * min(1f, Eases * seconds)
            if (abs(speed) < 6f) { speed = 0f; wants = 0f; began = 0f }
        }
        val way = x + aside - shown
        val times = max(1, (seconds / Tick + 0.5f).toInt())
        for (i in 0 until times) tick(way / times, seconds / times, faces)
    }

    private fun tick(by: Float, dt: Float, faces: Float) {
        shown += by
        val pace = abs(by) / dt
        fast += (smooth(pace, 70f, 270f) - fast) * min(1f, dt * 9f)
        if (pace < 0.5f && go == 0f) return
        if (go == 0f) for (i in at.indices) at[i] = shown - by + rest(i, faces)
        val stride = mix(gait.walk, gait.run, fast)
        var stands = true
        for (i in at.indices) if (flown[i] >= 0f || abs(at[i] - shown - rest(i, faces)) > 1.2f) stands = false
        // Where it stops it takes the steps that are left to stand as it should.
        val shuffles = if (pace < 6f && !stands) Shuffles else 0f
        phase = (phase + abs(by) / stride + shuffles * dt) % 64f
        go = if (pace > 5f || !stands) min(1f, go + dt * 9f) else max(0f, go - dt * 5f)
        val down = mix(gait.stands, gait.springs, fast)
        val half = stride * down * 0.5f
        val ahead = clamp(by / dt / 60f, -1f, 1f) * half
        for (i in at.indices) swing(i, (part(phase + mix(gait.slow[i], gait.quick[i], fast)) - down) / (1f - down), rest(i, faces), ahead, half + 5f, dt)
        if (go == 0f) { fast = 0f; phase = 0f }
    }

    /** Where foot [i] stands beside the body. Seen from the front they stand beside each other. */
    private fun rest(i: Int, faces: Float) = gait.feet[i] * faces + (if (i % 2 == 0) -2.8f else 2.8f) * (1f - min(1f, abs(faces)))

    /** [own] is how far the foot should be on its way through the air by now, and below nothing while it should stand. No leg is longer than [far]. */
    private fun swing(i: Int, own: Float, rest: Float, ahead: Float, far: Float, dt: Float) {
        if (flown[i] < 0f) {
            val pulled = abs(at[i] - shown - rest) > far
            if (!pulled && (own <= 0f || own > 0.9f || abs(ahead) < 0.3f && abs(at[i] - shown - rest) < 1f)) return
            since[i] = if (own > 0f && own <= 0.9f) own else -1f
            flown[i] = 0f
            from[i] = at[i] - shown
        }
        flown[i] = if (since[i] < 0f) flown[i] + dt * Snaps else if (own <= 0f) 1f else max(flown[i], (own - since[i]) / (1f - since[i]))
        val q = clamp(flown[i])
        // In the air a foot goes along with the body, and ahead of it to where it comes down.
        val to = rest + ahead
        at[i] = shown + mix(from[i], to, q * q * (3f - 2f * q))
        high[i] = sin(q * Half) * gait.lifts * (0.6f + 0.4f * fast) * clamp(abs(to - from[i]) / 6f)
        if (flown[i] >= 1f) { flown[i] = -1f; high[i] = 0f }
    }

    /** Everything about it has come to rest. */
    val still: Boolean get() = go == 0f && speed == 0f

    /** It is there and stands, for whoever has animations turned off. */
    fun settle() = stand(x)

    private companion object {
        const val Tick = 1f / 240f
        const val Half = 3.1415927f
        const val Eases = 11f
        const val Starts = 5200f
        const val Brakes = 9000f
        const val Shuffles = 5.5f
        const val Snaps = 9f
    }
}
