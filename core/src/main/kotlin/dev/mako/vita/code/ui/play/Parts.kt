package dev.mako.vita.code.ui.play

import kotlin.math.abs

/** One value per independently moving part. The names describe the motion at 1. */
internal enum class Part {
    HighBack, TailUp, Forelegs, WashPaw, WipeEar, Lick, WindUp, Strike, Block, BatAway, Yarn, TossYarn, Hug,
    Sweep, Snout, Scrabble, Shovel, Leaf, Blow, Gather, DiveDown, HindFeet,
    Inside, FirstEye, Stalks, Tangle, Salad, Chew, ShellAway, Reach,
    Ball, Rock, Stand, Nose, Quills, ShakeOff, RollAlong, Berry,
    Retreat, Pincer, Nip, Console, Key, SideStep, Flag,
    LiftLid, Steam, WhistleJet, Spoon, Swirl, Cup, TipPot, Stream,
    LeftTip, RightTip, Stamp, Heel, Root, Bite, Letter, Flap,
    PeckDown, Grain, Groom, FanTail, FanWing, Jet, Glide,
    Snowfall, Gust, Funnel, Sunshine, Downpour, Arc,
    Blossom, Dewdrop, DropFalls, BendStem, Seed, Trunk, Fruit,
    Blinds, Visitor, SplitFire, FreeFlame, FireHop,
    Wind, Scan, Antenna, Hatch, Cogwheel, Propeller, Flight,
    SweepLight, Beam, Flags, Signal, Seabird, Vanes, Rotor,
    ReefSails, Anchor, CatchFish, JumpFish, Swell, Ride,
    EyePosts, Mouth, RippleLeft, RippleRight, Friends, Sing,
    Spiral, CoilUp, LoopTail, BowTie,
    BraidArms, PearlLift, OpenBell, Shoal,
    RubCheeks, Oyster, PearlOut, Pebble, PawToss, Juggling,
    Probe, WormOut, Toe, WingUp, Nestle, Trot, StepHigh,
    Fountain, FlipperUp, FinWave, Sound, TailWave, CalfJump, CalfPath,
    TurnHead, CoverLeft, CoverRight, Call, Ruff, Wings, Soar,
}

/** A target that eases in, waits to be seen, then eases out. */
internal fun cue(t: Float, begin: Float, arrive: Float, leave: Float, end: Float) =
    smooth(t, begin, arrive) * (1f - smooth(t, leave, end))

/**
 * A tap can come in the middle of any movement. Retarget the joints without resetting their positions
 * or velocities. As in Mood, time advances in steps no longer than 1/240 s. Only moving joints are visited.
 */
internal class Parts {
    private val to = FloatArray(Part.entries.size)
    private val at = FloatArray(to.size)
    private val speed = FloatArray(to.size)
    private val active = IntArray(to.size)
    private val live = BooleanArray(to.size)
    private var count = 0

    val moving get() = count > 0
    operator fun get(part: Part) = at[part.ordinal]

    operator fun set(part: Part, target: Float) {
        if (target == 0f) return
        val i = part.ordinal
        if (!live[i]) { live[i] = true; active[count++] = i }
        to[i] = target
    }

    fun clear() { for (index in 0 until count) to[active[index]] = 0f }

    fun settle() {
        for (index in count - 1 downTo 0) {
            val i = active[index]
            at[i] = to[i]
            speed[i] = 0f
            if (at[i] == 0f) { live[i] = false; active[index] = active[--count] }
        }
    }

    fun step(dt: Float) {
        val w = 2f * Pi * 8f
        for (index in count - 1 downTo 0) {
            val i = active[index]
            speed[i] += (w * w * (to[i] - at[i]) - 1.8f * w * speed[i]) * dt
            at[i] += speed[i] * dt
            if (to[i] == 0f && abs(at[i]) < 0.0004f && abs(speed[i]) < 0.01f) {
                at[i] = 0f
                speed[i] = 0f
                live[i] = false
                active[index] = active[--count]
            }
        }
    }
}
