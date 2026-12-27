package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.Reaction.*
import dev.mako.vita.code.ui.play.Part.*
import kotlin.math.sin

/** Small movements relative to the pose the pet is already in. The last one in each row answers a flurry of taps. */
internal enum class Reaction(val duration: Float, val readAt: Float) {
    Arch(1.34f, readAt = 0.52f), Wash(1.55f, readAt = 0.61f), Bat(1.18f, readAt = 0.4f), CatchYarn(1.6f, readAt = 0.6f),
    Brush(1.36f, readAt = 0.54f), Dig(1.46f, readAt = 0.4f), BlowLeaf(1.48f, readAt = 0.36f), Dive(1.6f, readAt = 0.58f),
    Retract(1.58f, readAt = 0.54f), CrossEyes(1.28f, readAt = 0.5f), Nibble(1.42f, readAt = 0.4f), RunawayShell(1.6f, readAt = 0.49f),
    Tuck(1.25f, readAt = 0.52f), Sniff(1.25f, readAt = 0.55f), Prickle(1.4f, readAt = 0.36f), Roll(1.6f, readAt = 0.6f),
    LookBehind(1.52f, readAt = 0.49f), HideEyes(1.43f, readAt = 0.58f), Hoot(1.2f, readAt = 0.59f), Hover(1.6f, readAt = 0.5f),

    LogIn(1.52f, readAt = 0.51f), Snap(1.3f, readAt = 0.45f), Type(1.52f, readAt = 0.45f), Swap(1.6f, readAt = 0.53f),
    PopLid(1.34f, readAt = 0.35f), Whistle(1.44f, readAt = 0.46f), Stir(1.56f, readAt = 0.57f), Pour(1.6f, readAt = 0.6f),
    FoldEars(1.45f, readAt = 0.51f), Thump(1.34f, readAt = 0.52f), Carrot(1.48f, readAt = 0.47f), Envelope(1.6f, readAt = 0.61f),
    Peck(1.32f, readAt = 0.47f), Preen(1.48f, readAt = 0.48f), Fan(1.42f, readAt = 0.55f), Plane(1.6f, readAt = 0.54f),
    Hail(1.36f, readAt = 0.47f), Squall(1.4f, readAt = 0.52f), ClearSky(1.44f, readAt = 0.46f), Rainbow(1.6f, readAt = 0.6f),
    Flower(1.36f, readAt = 0.42f), Dew(1.56f, readAt = 0.51f), Seedling(1.52f, readAt = 0.44f), Orchard(1.6f, readAt = 0.59f),
    Shutters(1.38f, readAt = 0.46f), Moth(1.56f, readAt = 0.46f), Twins(1.4f, readAt = 0.48f), FireWalk(1.6f, readAt = 0.55f),
    WindKey(1.48f, readAt = 0.46f), Periscope(1.38f, readAt = 0.59f), Gears(1.4f, readAt = 0.6f), Liftoff(1.6f, readAt = 0.56f),
    Search(1.55f, readAt = 0.49f), Pennants(1.45f, readAt = 0.52f), Gull(1.55f, readAt = 0.5f), Windmill(1.6f, readAt = 0.5f),
    Reef(1.36f, readAt = 0.43f), WeighAnchor(1.4f, readAt = 0.56f), FlyingFish(1.52f, readAt = 0.42f), Surf(1.6f, readAt = 0.5f),
    Perk(1.28f, readAt = 0.5f), Yawn(1.43f, readAt = 0.51f), Ripple(1.5f, readAt = 0.55f), Chorus(1.6f, readAt = 0.6f),
    Coil(1.55f, readAt = 0.51f), Spring(1.36f, readAt = 0.46f), Loop(1.52f, readAt = 0.55f), Knot(1.58f, readAt = 0.55f),
    Braid(1.48f, readAt = 0.48f), Pearl(1.46f, readAt = 0.52f), Parasol(1.4f, readAt = 0.5f), Brood(1.6f, readAt = 0.55f),
    FaceRub(1.43f, readAt = 0.51f), Shuck(1.48f, readAt = 0.51f), Balance(1.5f, readAt = 0.55f), Juggle(1.6f, readAt = 0.5f),
    Worm(1.54f, readAt = 0.51f), Salute(1.36f, readAt = 0.45f), Nest(1.4f, readAt = 0.51f), Quickstep(1.6f, readAt = 0.54f),
    Spout(1.38f, readAt = 0.5f), Flipper(1.44f, readAt = 0.53f), Flukes(1.52f, readAt = 0.58f), Calf(1.6f, readAt = 0.55f),
}

/** No random draws or timers in a frame. A new tap only redirects the springs, even halfway through another answer. */
internal class Reactions(pet: Pet) {
    val choices = when (pet) {
        Pet.Nook -> listOf(Perk, Yawn, Ripple, Chorus)
        Pet.Kelp -> listOf(FaceRub, Shuck, Balance, Juggle)
        Pet.Lume -> listOf(Coil, Spring, Loop, Knot)
        Pet.Tod -> listOf(Brush, Dig, BlowLeaf, Dive)
        Pet.Hush -> listOf(LookBehind, HideEyes, Hoot, Hover)
        Pet.Soot -> listOf(Arch, Wash, Bat, CatchYarn)
        Pet.Husk -> listOf(LogIn, Snap, Type, Swap)
        Pet.Glim -> listOf(Retract, CrossEyes, Nibble, RunawayShell)
        Pet.Burr -> listOf(Tuck, Sniff, Prickle, Roll)
        Pet.Dunlin -> listOf(Worm, Salute, Nest, Quickstep)
        Pet.Bluff -> listOf(Spout, Flipper, Flukes, Calf)
        Pet.Plume -> listOf(Braid, Pearl, Parasol, Brood)
        Pet.Cirrus -> listOf(Hail, Squall, ClearSky, Rainbow)
        Pet.Skiff -> listOf(Reef, WeighAnchor, FlyingFish, Surf)
        Pet.Skerry -> listOf(Search, Pennants, Gull, Windmill)
        Pet.Wick -> listOf(Shutters, Moth, Twins, FireWalk)
        Pet.Simmer -> listOf(PopLid, Whistle, Stir, Pour)
        Pet.Cog -> listOf(WindKey, Periscope, Gears, Liftoff)
        Pet.Fold -> listOf(FoldEars, Thump, Carrot, Envelope)
        Pet.Crease -> listOf(Peck, Preen, Fan, Plane)
        Pet.Sprig -> listOf(Flower, Dew, Seedling, Orchard)
    }

    private var last = Long.MIN_VALUE
    private var taps = 0
    private var specialUntil = 0L
    private var previous: Reaction? = null
    private var next = 0

    fun choose(at: Long, feeling: Feeling, look: Look): Reaction? {
        taps = if (last != Long.MIN_VALUE && at - last in 0..360) taps + 1 else 1
        last = at
        // The fourth tap in a burst used to cut off the special movement before it could be seen.
        if (taps > 3) {
            if (at < specialUntil) return null
            taps = 1
        }
        if (taps == 3) specialUntil = at + (choices.last().duration * 1_000).toLong()
        val start = (feeling.ordinal + look.stage + look.wear.hashCode()).mod(3)
        var index = (start + next) % 3
        if (choices[index] == previous) index = (index + 1) % 3
        next = (index + 1 - start).mod(3)
        return choices[if (taps == 3) 3 else index].also { previous = it }
    }
}

/** A brief crouch, then the main movement and a quieter return. These are targets, never screen coordinates. */
internal class Answer {
    private var kind: Reaction? = null
    private var elapsed = 0f
    val parts = Parts()
    val moving get() = kind != null || parts.moving
    var x = 0f
        private set
    var y = 0f
        private set
    var lid = 0f
        private set
    var tip = 0f
        private set

    fun begin(reaction: Reaction, still: Boolean) {
        kind = reaction
        elapsed = 0f
        sample(reaction, if (still) reaction.readAt else 0f)
        if (still) parts.settle()
    }

    fun step(dt: Float) {
        val reaction = kind
        if (reaction != null) {
            elapsed += dt
            if (elapsed >= reaction.duration) stop() else sample(reaction, elapsed / reaction.duration)
        }
        parts.step(dt)
    }

    fun stop() {
        kind = null
        clear()
    }

    private fun clear() {
        parts.clear()
        x = 0f; y = 0f; lid = 0f; tip = 0f
    }

    /** The face leads, limbs follow, and the last part to move often stays out a little longer. */
    private fun sample(reaction: Reaction, t: Float) {
        clear()
        val ready = cue(t, 0f, 0.1f, 0.13f, 0.24f)
        val main = cue(t, 0.09f, 0.34f, 0.64f, 0.93f)
        val late = cue(t, 0.24f, 0.45f, 0.69f, 0.97f)
        when (reaction) {
            Arch -> {
                parts[HighBack] = main
                parts[TailUp] = late
                parts[Forelegs] = cue(t, 0.04f, 0.25f, 0.57f, 0.86f)
                lid = 0.92f * main
                y = ready
            }
            Wash -> {
                parts[WashPaw] = cue(t, 0.02f, 0.22f, 0.7f, 0.91f)
                parts[Lick] = cue(t, 0.19f, 0.25f, 0.32f, 0.4f)
                parts[WipeEar] = cue(t, 0.36f, 0.57f, 0.65f, 0.82f)
                lid = late
                y = main
            }
            Bat -> {
                parts[Block] = cue(t, 0f, 0.15f, 0.73f, 0.87f)
                parts[WindUp] = cue(t, 0.1f, 0.26f, 0.41f, 0.54f)
                parts[Strike] = cue(t, 0.41f, 0.54f, 0.69f, 0.94f)
                parts[BatAway] = cue(t, 0.51f, 0.86f, 0.9f, 0.99f)
                x = -main; y = main
            }
            CatchYarn -> {
                parts[Gather] = cue(t, 0f, 0.14f, 0.2f, 0.36f)
                parts[TailUp] = cue(t, 0.05f, 0.27f, 0.49f, 0.9f)
                parts[Yarn] = cue(t, 0f, 0.14f, 0.83f, 0.94f)
                val tossYarn = cue(t, 0.13f, 0.32f, 0.36f, 0.56f)
                parts[TossYarn] = tossYarn
                parts[Hug] = cue(t, 0.26f, 0.5f, 0.73f, 0.93f)
                x = -main; y = late - 1.35f * tossYarn
                lid = cue(t, 0.48f, 0.56f, 0.65f, 0.77f)
            }
            Brush -> {
                parts[Sweep] = cue(t, 0.11f, 0.39f, 0.58f, 0.89f)
                parts[Snout] = late
                x = 1.1f * main; lid = 0.88f * cue(t, 0.26f, 0.39f, 0.45f, 0.53f)
            }
            Dig -> {
                parts[Scrabble] = main
                parts[Shovel] = main * sin(t * Pi * 10f)
                y = main; tip = -0.8f * late
            }
            BlowLeaf -> {
                parts[Leaf] = cue(t, 0f, 0.17f, 0.78f, 0.94f)
                parts[Blow] = cue(t, 0.43f, 0.81f, 0.92f, 1f)
                parts[Snout] = cue(t, 0.04f, 0.28f, 0.44f, 0.58f)
                lid = cue(t, 0.34f, 0.42f, 0.49f, 0.6f)
                y = main - 1.5f * late; x = late
            }
            Dive -> {
                parts[Gather] = cue(t, 0f, 0.1f, 0.16f, 0.26f)
                parts[DiveDown] = cue(t, 0.23f, 0.43f, 0.66f, 0.9f)
                val hindFeet = cue(t, 0.35f, 0.47f, 0.66f, 0.8f)
                parts[HindFeet] = hindFeet
                parts[Shovel] = sin(12f * Pi * t) * hindFeet
                y = main; tip = -0.9f * late
            }
            Retract -> {
                parts[Inside] = cue(t, 0.06f, 0.25f, 0.65f, 0.89f)
                parts[FirstEye] = cue(t, 0.39f, 0.52f, 0.68f, 0.86f)
                x = -late
            }
            CrossEyes -> {
                parts[Stalks] = cue(t, 0.02f, 0.19f, 0.71f, 0.94f)
                parts[Tangle] = cue(t, 0.21f, 0.41f, 0.61f, 0.81f)
                y = main; lid = cue(t, 0.6f, 0.68f, 0.7f, 0.79f)
            }
            Nibble -> {
                parts[Salad] = cue(t, 0f, 0.2f, 0.46f, 0.76f)
                parts[Reach] = cue(t, 0.09f, 0.36f, 0.63f, 0.86f)
                parts[Chew] = late * sin(t * Pi * 12f)
                x = -main; y = main; lid = 0.65f * late
            }
            RunawayShell -> {
                parts[ShellAway] = cue(t, 0.11f, 0.42f, 0.5f, 0.82f)
                parts[Reach] = -cue(t, 0.28f, 0.49f, 0.55f, 0.84f)
                parts[Stalks] = main
                lid = cue(t, 0.71f, 0.79f, 0.83f, 0.93f); x = main
            }
            Tuck -> {
                parts[Ball] = main
                parts[Rock] = late * (0.68f + 0.46f * sin(t * Pi * 4f))
                lid = main
            }
            Sniff -> {
                parts[Stand] = main
                parts[Nose] = late * sin(t * Pi * 10f)
                y = -main
            }
            Prickle -> {
                parts[Quills] = cue(t, 0.1f, 0.23f, 0.46f, 0.85f)
                parts[ShakeOff] = main * sin(t * Pi * 14f)
                parts[Leaf] = cue(t, 0f, 0.1f, 0.74f, 0.93f)
                parts[Blow] = cue(t, 0.36f, 0.82f, 0.91f, 1f)
                lid = main
            }
            Roll -> {
                parts[Ball] = cue(t, 0.03f, 0.18f, 0.68f, 0.83f)
                parts[RollAlong] = cue(t, 0.15f, 0.43f, 0.47f, 0.77f)
                parts[Berry] = cue(t, 0.01f, 0.14f, 0.83f, 0.98f)
                parts[Rock] = cue(t, 0.4f, 0.57f, 0.63f, 0.86f)
                x = -main; y = -late
            }
            LookBehind -> {
                parts[TurnHead] = cue(t, 0.07f, 0.42f, 0.57f, 0.94f)
                x = -1.15f * main
            }
            HideEyes -> {
                parts[CoverLeft] = cue(t, 0.05f, 0.29f, 0.66f, 0.94f)
                parts[CoverRight] = cue(t, 0.08f, 0.33f, 0.42f, 0.62f)
                x = late
            }
            Hoot -> {
                parts[Ruff] = main
                val call = cue(t, 0.1f, 0.22f, 0.29f, 0.4f) + cue(t, 0.43f, 0.55f, 0.7f, 0.88f)
                parts[Call] = call
                lid = call * 0.9f
            }
            Hover -> {
                parts[Wings] = cue(t, 0.03f, 0.2f, 0.77f, 0.98f) * (1f - 0.45f * sin(t * Pi * 10f))
                parts[Soar] = cue(t, 0.15f, 0.35f, 0.65f, 0.85f)
                y = late
            }
            LogIn -> {
                parts[Retreat] = main
                parts[Console] = cue(t, 0.28f, 0.4f, 0.59f, 0.69f)
                x = late
            }
            Snap -> {
                parts[Pincer] = main
                parts[Nip] = cue(t, 0.17f, 0.29f, 0.46f, 0.5f) + cue(t, 0.52f, 0.62f, 0.69f, 0.73f)
                x = -main; y = -late
            }
            Type -> {
                parts[Console] = main
                parts[Key] = main * sin(t * Pi * 12f)
                x = late; y = main
            }
            Swap -> {
                parts[SideStep] = cue(t, 0.09f, 0.4f, 0.66f, 0.96f)
                parts[Flag] = cue(t, 0.32f, 0.43f, 0.64f, 0.77f)
                parts[Nip] = late * (0.5f + 0.5f * sin(t * Pi * 12f))
                lid = ready
            }
            PopLid -> {
                parts[LiftLid] = cue(t, 0.13f, 0.29f, 0.44f, 0.57f) + 0.37f * cue(t, 0.58f, 0.67f, 0.7f, 0.79f)
                parts[Steam] = late
                y = -main; lid = ready
            }
            Whistle -> {
                parts[WhistleJet] = main
                parts[Steam] = late * 0.5f
                x = -main; lid = main
            }
            Stir -> {
                parts[Spoon] = cue(t, 0.12f, 0.3f, 0.68f, 0.86f)
                parts[Swirl] = main * sin(t * Pi * 8f)
                parts[LiftLid] = 0.75f * main
                y = -main
            }
            Pour -> {
                parts[Cup] = cue(t, 0f, 0.19f, 0.75f, 0.98f)
                parts[TipPot] = cue(t, 0.17f, 0.37f, 0.64f, 0.84f)
                parts[Stream] = cue(t, 0.33f, 0.44f, 0.61f, 0.71f)
                x = -late; y = late
            }
            FoldEars -> {
                parts[LeftTip] = main
                parts[RightTip] = late
                x = -main; lid = late
            }
            Thump -> {
                parts[Stamp] = main
                parts[Heel] = main * sin(t * Pi * 10f)
                parts[RightTip] = 0.3f * late
                y = main
            }
            Carrot -> {
                parts[Root] = cue(t, 0f, 0.25f, 0.55f, 0.86f)
                parts[Bite] = main * sin(t * Pi * 12f)
                y = main; lid = late
            }
            Envelope -> {
                parts[Letter] = cue(t, 0.05f, 0.32f, 0.71f, 0.95f)
                parts[Flap] = cue(t, 0.35f, 0.51f, 0.61f, 0.73f)
                parts[LeftTip] = main
                parts[RightTip] = main
                lid = main
            }
            Peck -> {
                parts[PeckDown] = main * (0.87f + 0.13f * sin(t * Pi * 10f))
                parts[Grain] = cue(t, 0f, 0.16f, 0.51f, 0.65f)
                y = main
            }
            Preen -> {
                parts[Groom] = main
                parts[FanWing] = -late
                lid = late
            }
            Fan -> {
                parts[FanTail] = main
                parts[FanWing] = late
                x = late
            }
            Plane -> {
                parts[Jet] = cue(t, 0.03f, 0.35f, 0.72f, 0.98f)
                parts[Glide] = cue(t, 0.32f, 0.52f, 0.6f, 0.78f)
                y = -late
            }
            Hail -> {
                parts[Snowfall] = main
                y = main
            }
            Squall -> {
                parts[Gust] = main * sin(t * Pi * 8f)
                parts[Funnel] = main
                x = -main; lid = late
            }
            ClearSky -> {
                parts[Sunshine] = main
                x = -late; y = -late
            }
            Rainbow -> {
                parts[Downpour] = cue(t, 0.02f, 0.14f, 0.27f, 0.49f)
                parts[Arc] = cue(t, 0.26f, 0.5f, 0.71f, 0.97f)
                parts[Sunshine] = late
                x = -late; lid = ready
            }
            Flower -> {
                parts[Blossom] = main
                parts[BendStem] = 0.3f * late
            }
            Dew -> {
                parts[Dewdrop] = cue(t, 0.05f, 0.31f, 0.7f, 0.86f)
                parts[DropFalls] = cue(t, 0.39f, 0.69f, 0.91f, 0.98f)
                parts[BendStem] = main
            }
            Seedling -> {
                parts[Seed] = cue(t, 0.06f, 0.38f, 0.49f, 0.88f)
                parts[BendStem] = -late * 0.38f
            }
            Orchard -> {
                parts[Trunk] = main
                parts[Fruit] = late
                parts[Blossom] = cue(t, 0.13f, 0.3f, 0.4f, 0.61f)
            }
            Shutters -> {
                parts[Blinds] = main
                lid = late
            }
            Moth -> {
                parts[Visitor] = cue(t, 0.02f, 0.36f, 0.64f, 0.97f)
                x = -main; y = -late
            }
            Twins -> {
                parts[SplitFire] = main
                y = -main
            }
            FireWalk -> {
                parts[FreeFlame] = cue(t, 0.1f, 0.36f, 0.68f, 0.94f)
                parts[FireHop] = late * (0.5f + 0.5f * sin(t * Pi * 10f))
                x = -late
            }
            WindKey -> {
                parts[Wind] = main
                lid = late
            }
            Periscope -> {
                parts[Antenna] = main
                parts[Scan] = main * sin(t * 4f * Pi)
                y = -main
            }
            Gears -> {
                parts[Hatch] = main
                parts[Cogwheel] = late
                x = late
            }
            Liftoff -> {
                parts[Propeller] = cue(t, 0.02f, 0.23f, 0.76f, 0.95f)
                parts[Flight] = cue(t, 0.16f, 0.35f, 0.66f, 0.81f)
                x = -late
            }
            Search -> {
                parts[Beam] = main
                val sweepLight = main * sin(t * Pi * 3f)
                parts[SweepLight] = sweepLight
                x = sweepLight
            }
            Pennants -> {
                parts[Flags] = main
                parts[Signal] = late * sin(t * Pi * 6f)
            }
            Gull -> {
                parts[Seabird] = main
                x = late; y = -main
            }
            Windmill -> {
                parts[Vanes] = main
                parts[Rotor] = cue(t, 0.1f, 0.82f, 0.84f, 1f)
                y = -main
            }
            Reef -> {
                parts[ReefSails] = main
                y = main
            }
            WeighAnchor -> {
                parts[Anchor] = late
                x = main
            }
            FlyingFish -> {
                parts[CatchFish] = main
                parts[JumpFish] = smooth(t, 0.08f, 0.85f)
                y = -main
            }
            Surf -> {
                parts[Swell] = main
                parts[Ride] = late * sin(t * Pi * 4f)
                lid = ready
            }
            Perk -> {
                parts[EyePosts] = main
                x = sin(4f * Pi * t) * late
            }
            Yawn -> {
                parts[Mouth] = main
                lid = late; y = -ready
            }
            Ripple -> {
                val rippleLeft = cue(t, 0.02f, 0.21f, 0.36f, 0.75f)
                parts[RippleLeft] = rippleLeft
                val rippleRight = cue(t, 0.25f, 0.53f, 0.67f, 0.94f)
                parts[RippleRight] = rippleRight
                x = rippleRight - rippleLeft
            }
            Chorus -> {
                parts[Friends] = main
                parts[Sing] = late * (0.65f + 0.35f * sin(t * Pi * 10f))
                lid = late
            }
            Coil -> {
                parts[Spiral] = main
                x = late
            }
            Spring -> {
                parts[CoilUp] = main
                y = -main
            }
            Loop -> {
                parts[LoopTail] = main
                x = -late
            }
            Knot -> {
                parts[BowTie] = main
                lid = late
            }
            Braid -> {
                parts[BraidArms] = main
                y = main
            }
            Pearl -> {
                parts[PearlLift] = main
                x = -late; y = late
            }
            Parasol -> {
                parts[OpenBell] = main
                lid = late
            }
            Brood -> {
                parts[Shoal] = main
                x = sin(t * 5f * Pi) * late
            }
            FaceRub -> {
                parts[RubCheeks] = main
                lid = late
            }
            Shuck -> {
                parts[Oyster] = main
                parts[PearlOut] = late
                x = late; y = -late
            }
            Balance -> {
                parts[Pebble] = main
                y = -main
            }
            Juggle -> {
                val juggling = cue(t, 0.06f, 0.23f, 0.74f, 0.93f)
                parts[Juggling] = juggling
                parts[PawToss] = juggling * sin(t * 8f * Pi)
                y = -main; x = late
            }
            Worm -> {
                parts[Probe] = cue(t, 0.05f, 0.22f, 0.3f, 0.49f)
                parts[WormOut] = cue(t, 0.26f, 0.44f, 0.65f, 0.85f)
                y = main
            }
            Salute -> {
                parts[Toe] = main
                parts[WingUp] = late
                x = -main
            }
            Nest -> {
                parts[Nestle] = main
                lid = late
            }
            Quickstep -> {
                parts[Trot] = main
                parts[StepHigh] = main * sin(t * 14f * Pi)
                x = late
            }
            Spout -> {
                parts[Fountain] = main
                lid = late
            }
            Flipper -> {
                parts[FlipperUp] = main
                parts[FinWave] = late * sin(t * 8f * Pi)
                x = late
            }
            Flukes -> {
                parts[Sound] = main
                parts[TailWave] = late * sin(t * 6f * Pi)
            }
            Calf -> {
                parts[CalfJump] = main
                val calfPath = smooth(t, 0.06f, 0.94f)
                parts[CalfPath] = calfPath
                x = 1f - 2f * calfPath
            }
        }
    }
}
