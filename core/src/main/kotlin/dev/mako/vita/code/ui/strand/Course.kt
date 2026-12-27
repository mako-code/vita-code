package dev.mako.vita.code.ui.strand

import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.theme.WaveColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** What the wave measures and how it looks, on its way from what it was a moment ago. */
class WavePose {
    /** Seconds of its own time. Kept as fine after a day as in the first minute. */
    var time = 0.0
        private set

    /** How far the stream has flowed. It hurries and lingers, but never turns round. */
    var flowed = 0.0
        private set

    /** How much is going on, from 0, where the stream only drifts, to 1. */
    var lift = 0f

    /** How much something waits for the user, from 0 to 1. The stream swells at [callAt] while it does. */
    var call = 0f
    var callAt = 0.68f

    /** How far the stream has risen under a finger at [touchAt], and how much what is there waits for the user. */
    var touch = 0f
    var touchAt = 0.5f
    var touchCalls = 0f
    var lean = 0f

    /** A light that runs along the stream, and where its head is. */
    var run = 0f
    var runAt = 0f

    /** What the user has set: 1 is as drawn. */
    var high = 1f
    var dust = 1f
    var wide = 1f

    /** The agents' last steps, each a place of three: seconds since, strength, widths a second. One without strength is free. */
    internal val surges = FloatArray(Surges * 3)

    /** [Steps] colors from the start to the end, then the light and the waiting color, three channels each. */
    val dyes = FloatArray(Dyes)

    /** Goes on as [other] is now, thread for thread. */
    internal fun take(other: WavePose) {
        time = other.time
        flowed = other.flowed
        lift = other.lift; call = other.call; callAt = other.callAt
        touch = other.touch; touchAt = other.touchAt; touchCalls = other.touchCalls
        lean = other.lean; run = other.run; runAt = other.runAt
        high = other.high; dust = other.dust; wide = other.wide
        other.surges.copyInto(surges)
        other.dyes.copyInto(dyes)
    }

    /** Begins at any [moment] of its way. */
    fun begin(moment: Double) {
        time = moment
        flowed = moment * Pace
        surges.fill(0f)
    }

    fun flow(seconds: Float) {
        time += seconds
        flowed += seconds * max(Pace + 0.26f * Hills.at(time * 0.13, 4.2) + 0.2f * Hills.at(time * 0.41, 8.7), 0.035f)
        for (i in surges.indices step 3) if (surges[i + 1] > 0f) {
            surges[i] += seconds
            if (surges[i] * surges[i + 2] > Gone) surges[i + 1] = 0f
        }
    }

    /** So many steps are on their way. */
    internal val surging: Int get() { var many = 0; for (i in surges.indices step 3) if (surges[i + 1] > 0f) many++; return many }

    /** A step of an agent, from 0 to 1. False while as many are on their way as there may be. */
    fun surge(strength: Float): Boolean {
        for (i in surges.indices step 3) if (surges[i + 1] == 0f) {
            surges[i] = 0f
            surges[i + 1] = strength
            surges[i + 2] = 0.42f + 0.24f * strength
            return true
        }
        return false
    }

    companion object {
        /** As many as it takes to meet two, three and four colors exactly. */
        const val Steps = 7
        const val Light = Steps * 3
        const val Waiting = Light + 3
        const val Dyes = Waiting + 3
        internal const val Surges = 6

        /** Widths a second, in the long run. */
        private const val Pace = 0.15f

        /** So many widths from its beginning also the tail of a step has left. */
        private const val Gone = 2.1f

        fun dye(colors: WaveColors, into: FloatArray) {
            fun put(at: Int, color: Color) { into[at] = color.red; into[at + 1] = color.green; into[at + 2] = color.blue }
            for (step in 0 until Steps) put(step * 3, colors.at(step / (Steps - 1f)))
            put(Light, colors.light)
            put(Waiting, colors.waiting)
        }
    }
}

/**
 * Soft hills and dales from -1 to 1 without any beat, over a field of [Span] by [Span] that joins at its edges. Each
 * corner leans in a direction of its own.
 */
internal object Hills {
    const val Span = 64

    /** The same ones in the words of the renderer, where `hills` also tells how steep it is from west to east. */
    const val Shader = """
        float mixed(float n) { return mod((34.0 * n + 1.0) * n, 289.0); }
        float2 corner(float x, float y) { float a = mixed(mixed(mod(x, 64.0)) + mod(y, 64.0)) * 0.0217411256; return float2(cos(a), sin(a)); }
        float2 hills(float x, float y) {
            float i = floor(x); float j = floor(y); float f = x - i; float g = y - j;
            float2 a = corner(i, j); float2 b = corner(i + 1.0, j); float2 c = corner(i, j + 1.0); float2 d = corner(i + 1.0, j + 1.0);
            float up = g * g * g * (g * (g * 6.0 - 15.0) + 10.0);
            float over = f * f * f * (f * (f * 6.0 - 15.0) + 10.0);
            float r = mix(a.x, c.x, up); float s = mix(b.x, d.x, up);
            float here = mix(a.y * g, c.y * (g - 1.0), up) + r * f;
            float next = mix(b.y * g, d.y * (g - 1.0), up) + s * (f - 1.0);
            return float2(mix(here, next, over), mix(r, s, over) + (next - here) * 30.0 * f * f * (f * (f - 2.0) + 1.0));
        }
    """
    val east = FloatArray(Span * Span)
    val north = FloatArray(Span * Span)

    init {
        // Whole numbers only, so that the renderer comes to exactly the same.
        fun mixed(n: Int) = (34 * n + 1) * n % 289
        for (y in 0 until Span) for (x in 0 until Span) {
            val angle = mixed(mixed(x) + y) * 2f * PI.toFloat() / 289f
            east[y * Span + x] = cos(angle)
            north[y * Span + x] = sin(angle)
        }
    }

    fun ease(f: Float) = f * f * f * (f * (f * 6f - 15f) + 10f)

    fun at(x: Double, y: Double): Float {
        val column = floor(x)
        val row = floor(y)
        val f = (x - column).toFloat()
        val g = (y - row).toFloat()
        val i = column.toLong().toInt() and Span - 1
        val j = row.toLong().toInt() and Span - 1
        fun corner(dx: Int, dy: Int) = ((j + dy and Span - 1) * Span + (i + dx and Span - 1)).let { east[it] * (f - dx) + north[it] * (g - dy) }
        val over = ease(f)
        val low = corner(0, 0) + (corner(1, 0) - corner(0, 0)) * over
        val high = corner(0, 1) + (corner(1, 1) - corner(0, 1)) * over
        return low + (high - low) * ease(g)
    }
}

/** One line through the [Hills], for many places along it. */
internal class Slice {
    private val rise = FloatArray(Most)
    private val level = FloatArray(Most)
    private var begin = 0f

    /** How steep it was where it was last asked for. */
    var slope = 0f
        private set

    /** From [x] on, at the height [y] of the field, for at most [long]. */
    fun lay(x: Float, y: Float, long: Float) {
        val row = floor(y)
        val g = y - row
        val over = Hills.ease(g)
        val column = floor(x)
        begin = x - column
        val lower = (row.toInt() and Hills.Span - 1) * Hills.Span
        val upper = (row.toInt() + 1 and Hills.Span - 1) * Hills.Span
        for (k in 0..min((begin + long).toInt() + 1, Most - 1)) {
            val i = column.toInt() + k and Hills.Span - 1
            rise[k] = Hills.east[lower + i] + (Hills.east[upper + i] - Hills.east[lower + i]) * over
            val from = Hills.north[lower + i] * g
            level[k] = from + (Hills.north[upper + i] * (g - 1f) - from) * over
        }
    }

    fun at(along: Float): Float {
        val x = begin + along
        val k = x.toInt()
        val f = x - k
        val here = level[k] + rise[k] * f
        val next = level[k + 1] + rise[k + 1] * (f - 1f)
        val over = Hills.ease(f)
        slope = rise[k] + (rise[k + 1] - rise[k]) * over + (next - here) * 30f * f * f * (f * (f - 2f) + 1f)
        return here + (next - here) * over
    }

    private companion object { const val Most = 8 }
}

/**
 * Where the stream runs at one moment and how it is lit, for [columns] places along it. The threads, the particles and
 * the mirror all follow it. Lengths are in shares of the picture's height, or in [unit]s, of which it is [Tall] high.
 */
internal class Course(val columns: Int) {
    /** Where its middle runs, and how steep that is over a whole width. */
    val axis = FloatArray(columns)
    val slope = FloatArray(columns)

    /** From 0, where the threads lie together, to 1, and how far they then reach from the middle. */
    val open = FloatArray(columns)
    val round = FloatArray(columns)

    /** The two lights that wander, the light of the steps, and how much one waits or a finger is there. */
    val sheen = FloatArray(columns)
    val surge = FloatArray(columns)
    val heave = FloatArray(columns)
    val called = FloatArray(columns)
    val touched = FloatArray(columns)
    val sides = FloatArray(columns)

    /** Both circles of time from 0 to 1, whose ends join: [turn] is [Long] seconds, and [stream] is [Far] of what has flowed. */
    var turn = 0f
    var stream = 0f

    /** How much is going on, 1 in a row and 0 behind a headline, and how lively the light is. */
    var energy = 0f
    var low = 0f
    var lively = 0f
    var tall = 0f
    var unit = 0f

    /** How far the noise goes along the width. In a row it is less, so that this stays calm. */
    var long = 1f
    var threads = 0f
    var slow = 0f
    var call = 0f
    var sun = 0f
    var other = 0f

    /** For each step where its head is, its light and its swell. */
    val heads = FloatArray(WavePose.Surges * 3)
    private val great = Slice()
    private val fine = Slice()
    private val wide = Slice()

    /** What the whole stream has in common. */
    fun begin(pose: WavePose, stage: StrandStage) {
        tall = stage.height
        unit = tall / Tall
        low = 1f - smooth((stage.height / stage.dp - 60f) / 60f)
        // At rest it has less of everything. Something that waits lifts even a quiet one.
        energy = 0.4f + 0.6f * max(pose.lift, 0.3f * max(pose.call, pose.touch))
        lively = (0.76f + 0.24f * smooth(pose.lift * 3f)) * (1f - 0.12f * low)
        long = 1f - 0.3f * low
        threads = Threads.Many - (Threads.Many - Threads.Few) * low
        val t = pose.time
        turn = part(t / Long)
        stream = part((pose.flowed - pose.lean * 0.16f) / Far)
        slow = 0.07f * Hills.at(t * 0.09, 21.0)
        // What waits breathes, at no beat either.
        call = pose.call * (0.86f + 0.3f * Hills.at(t * 0.17, 33.4))
        sun = 0.5f + 1.05f * Hills.at(t * 0.085, 13.4)
        other = 0.5f + 1.2f * Hills.at(t * 0.117, 57.1)
        for (i in heads.indices step 3) {
            val since = pose.surges[i]
            val head = Start + since * pose.surges[i + 2]
            val strength = pose.surges[i + 1] * (1f - 0.45f * smooth(head))
            heads[i] = head
            heads[i + 1] = strength * smooth(since / 0.8f)
            heads[i + 2] = strength * smooth(since / 0.5f)
        }
    }

    fun lay(pose: WavePose, stage: StrandStage) {
        begin(pose, stage)
        val rise = (0.45f + 0.75f * energy) * pose.high
        val flow = stream * Far
        val seconds = turn * Long
        great.lay(-flow, seconds * 0.12f, 1.22f)
        fine.lay(7f - flow * 1.75f, seconds * 0.19f + 3f, 2.8f)
        wide.lay(31f - flow * 1.25f, seconds * 0.14f, 1.7f)
        val middle = 0.46f + 0.04f * (1f - energy) * (1f - low) + 0.03f * low + 6f / Tall
        for (i in 0 until columns) {
            val u = i / (columns - 1f)
            val w = u * long
            called[i] = if (call > 0f) call * bell((u - pose.callAt) / 0.16f) else 0f
            touched[i] = if (pose.touch > 0f) pose.touch * bell((u - pose.touchAt) / 0.13f) else 0f
            var light = 0f
            var swell = 0f
            for (k in heads.indices step 3) if (heads[k + 2] > 0f) {
                val from = u - heads[k]
                light += heads[k + 1] * bell(from / if (from > 0f) 0.17f else 0.36f)
                swell += heads[k + 2] * bell((from + 0.04f) / if (from > -0.04f) 0.17f else 0.27f)
            }
            surge[i] = min(light, 1f)
            heave[i] = min(swell, 1.4f)
            val gentle = great.at(w * 1.22f)
            val quick = fine.at(w * 2.8f)
            val up = (0.35f * gentle + 0.115f * quick + slow) * rise + 0.045f * heave[i] + 0.1f * called[i] + 0.085f * touched[i]
            // Held back at both ends: below lies the headline and above it the clock.
            val held = if (up < 0f) 1f / (1f - 3.4f * up) else 1f / (1f + 0.7f * up)
            axis[i] = (middle - up * held) * tall
            slope[i] = -(0.35f * 1.22f * great.slope + 0.115f * 2.8f * fine.slope) * long * rise * held * held * tall
            open[i] = smooth(0.5f + 1.15f * wide.at(w * 1.7f) + 0.22f * heave[i])
            round[i] = (4.5f + 5f * low + 27f * open[i]) * (0.55f + 0.55f * energy) * pose.wide * unit
            sheen[i] = bell((u - sun) / 0.25f) + 0.55f * bell((u - other) / 0.15f) + 0.16f * surge[i] + if (pose.run > 0f) 0.8f * ran(pose, u) else 0f
            sides[i] = (0.3f + 0.7f * smooth(u / 0.18f) * smooth((1f - u) / 0.14f)).let { it + (smooth(u / 0.16f) * smooth((1f - u) / 0.16f) - it) * low }
        }
    }

    /** The light of a question that is on its way: a soft front, and a longer tail behind it. */
    private fun ran(pose: WavePose, u: Float) = (u - pose.runAt).let { pose.run * bell(it / if (it > 0f) 0.12f else 0.28f) }

    companion object {
        const val Tall = 240f

        /** Seconds until the noise has gone round its field in time, and what flows until it has gone round along the width. */
        const val Long = 6_400f
        const val Far = 1_024f
        private const val Start = -0.12f

        private fun part(value: Double) = (value - floor(value)).toFloat()
    }
}

/** What makes each thread the one it is. */
internal object Threads {
    const val Many = 22
    const val Few = 10

    /** Several run nearly together, as a cord. */
    const val Cords = 4

    /** Numbers of a thread: its angle, how far it winds over the width, its rounds in [Course.Far], and how far out it lies. */
    const val Numbers = 8
    const val Angle = 0
    const val Winds = 1
    const val Rounds = 2
    const val Lane = 3

    /** Then how closely lights follow each other along it, how far they go in [Course.Far], its place among the colors, and to which side it leaves, or 0. */
    const val Lights = 4
    const val Speed = 5
    const val Hue = 6
    const val Leaves = 7

    val of = FloatArray(Many * Numbers).also { all ->
        fun some(n: Double) = (sin(n * 127.1) * 43_758.5453).let { (it - floor(it)).toFloat() }
        for (n in 0 until Many) {
            val cord = n % Cords
            val own = some(n.toDouble())
            val at = n * Numbers
            all[at + Angle] = cord * 1.63f + 1.15f * (some(n + 40.0) - 0.5f)
            all[at + Winds] = 2.2f + 1.5f * some(cord + 70.0) + 0.5f * own
            // Whole rounds, so that there is no seam where the circle joins.
            all[at + Rounds] = floor((2.4f + 1.5f * some(cord + 80.0) + 0.3f * own) / 6.2831855f * Course.Far)
            all[at + Lane] = 0.28f + 0.72f * sqrt(some(n + 60.0))
            all[at + Lights] = 2f + 1.6f * some(n + 3.0)
            all[at + Speed] = floor((2.4f + 1.3f * some(n + 5.0)) * 16f) / 16f * Course.Far
            all[at + Hue] = 0.35f * some(n + 1.0)
            all[at + Leaves] = if (n % 3 != 0) 0f else if (some(n + 4.0) < 0.62f) -1f else 1f
        }
    }
}
