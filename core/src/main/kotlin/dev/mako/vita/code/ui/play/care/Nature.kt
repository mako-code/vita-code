package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.Room
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin

/** What one kind of pet is like, beyond how it looks. */
class Nature internal constructor(internal val stroked: Manner, internal val gait: Gait, val treat: Prop, val habits: List<Habit>)

/**
 * How one kind takes a hand: how much of each feeling comes up, how far its eyes [shut], how far it leans into the
 * finger and gives way under it, and how it [sways] then, [beat] times a second.
 */
internal class Manner(
    val glad: Float = 0f, val listen: Float = 0f, val work: Float = 0f, val sleep: Float = 0f, val worry: Float = 0f, val ask: Float = 0f,
    val shut: Float = 1f, val lean: Float = 0.14f, val press: Float = 0.06f, val sways: Float = 0.02f, val beat: Float = 0.6f,
)

private fun at(vararg places: Float) = places

/** Whoever swims, flies or drifts, and has no foot on the edge. */
private val Drifts = Gait(56f, 120f)

/** When a habit has its time. */
enum class Occasion { Monday, Friday, Morning, Night, Spring, Summer, Autumn, Winter, Long, Merged, Alone }

/** What a pet does then, and what it has with it. */
data class Habit(val on: Occasion, val act: Act, val prop: Prop? = null)

/** Small things that lie on the edge or fly over it. */
enum class Prop { Cup, Leaf, Flake, Petal, Firefly, Star, Bubble, Yarn, Paper, Fish, Shell, Berry, Seed, Drop, Spark }

/**
 * One small thing a pet does with its whole body, [lasts] seconds long. Each part of it is a function of how far it has
 * come, from 0 to 1, and is nothing at both ends, so it can begin from any pose and leaves none behind.
 */
enum class Act(internal val lasts: Float) {
    /** Up, long, and down again. */
    Stretch(2f),

    /** The head sinks, and comes up with a start. */
    Nod(2.8f),
    Dance(3f),

    /** It follows something through the air. */
    Gaze(3f),
    Shiver(1.6f),
    Bask(3.2f),
    Bow(1.8f),
    Cheer(1.5f),
    Pace(3.2f),

    /** It ducks behind the edge and looks over it. */
    Hide(2.6f),
    ;

    private fun whole(q: Float) = sin(q * Pi).coerceAtLeast(0f)
    private fun held(q: Float) = smooth(q / 0.2f) * smooth((1f - q) / 0.2f)

    internal fun lean(q: Float): Float = when (this) {
        Dance -> 0.16f * sin(q * Pi * 8f) * held(q)
        Shiver -> 0.05f * sin(q * Pi * 26f) * held(q)
        Gaze -> 0.12f * sin((q - 0.5f) * Pi) * held(q)
        Bow -> -0.2f * whole(q)
        Stretch -> -0.05f * sin(q * Pi * 2f)
        else -> 0f
    }

    /** Below nothing it is taller. */
    internal fun press(q: Float): Float = when (this) {
        Stretch -> -0.13f * whole(q) + 0.09f * whole(((q - 0.7f) / 0.3f).coerceIn(0f, 1f))
        Nod -> 0.1f * nodding(q)
        Bask -> 0.09f * held(q)
        Shiver -> 0.07f * held(q)
        Bow -> 0.08f * whole(q)
        else -> 0f
    }

    internal fun leap(q: Float): Float = when (this) {
        Dance -> 0.35f * abs(sin(q * Pi * 8f)) * held(q)
        Cheer -> max(0f, sin(q * Pi * 3f)) * (1f - 0.4f * q) * held(q)
        else -> 0f
    }

    internal fun x(q: Float): Float = if (this == Pace) 13f * sin(q * Pi * 2f) * held(q) else 0f
    internal fun shut(q: Float): Float = when (this) {
        Nod -> nodding(q)
        Bask -> held(q)
        Stretch -> whole(q)
        Bow -> whole(q)
        else -> 0f
    }

    internal fun out(q: Float): Float = if (this == Hide) -0.42f * held(q) else 0f
    internal fun lookX(q: Float): Float = when (this) {
        Gaze -> 1.1f * sin((q - 0.5f) * Pi) * held(q)
        Pace -> sin(q * Pi * 2f + 1.2f) * held(q)
        else -> 0f
    }

    internal fun lookY(q: Float): Float = if (this == Gaze) (1.6f * q - 1.1f) * held(q) else 0f
    internal fun listen(q: Float): Float = if (this == Nod) 0.7f * nodding(q) else 0f

    /** How high a pet gets with it that needs [room]. */
    fun high(room: Room): Float = when (this) {
        Dance, Cheer -> room.high
        Stretch -> room.calm * 1.13f + 2f
        else -> room.calm
    }

    private fun nodding(q: Float) = if (q < 0.72f) smooth(q / 0.68f) else 1f - smooth((q - 0.72f) / 0.08f)

    private companion object {
        const val Pi = PI.toFloat()
        fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    }
}

private fun habits(vararg all: Habit) = all.toList()

val Pet.nature: Nature get() = Natures.getValue(this)

/** How high it gets when it runs along the edge, with [room] for it. */
fun Pet.running(room: Room): Float = room.calm + nature.gait.rises * (room.high - room.calm)

private val Natures: Map<Pet, Nature> = mapOf(
    Pet.Nook to Nature(
        Manner(glad = 0.8f, lean = 0.2f, press = 0.17f, sways = 0.03f), Gait(48f, 110f), Prop.Spark,
        habits(Habit(Occasion.Monday, Act.Nod, Prop.Cup), Habit(Occasion.Night, Act.Gaze, Prop.Star), Habit(Occasion.Alone, Act.Hide)),
    ),
    Pet.Kelp to Nature(
        Manner(glad = 0.75f, lean = 0.1f, press = 0.05f, sways = 0.06f, beat = 0.5f), Gait(34f, 84f), Prop.Shell,
        habits(Habit(Occasion.Summer, Act.Bask), Habit(Occasion.Merged, Act.Cheer, Prop.Shell), Habit(Occasion.Alone, Act.Gaze, Prop.Bubble)),
    ),
    Pet.Lume to Nature(
        Manner(listen = 0.35f, lean = 0.16f, press = 0.1f, sways = 0.07f, beat = 0.9f), Gait(40f, 78f), Prop.Spark,
        habits(Habit(Occasion.Friday, Act.Dance), Habit(Occasion.Long, Act.Stretch), Habit(Occasion.Night, Act.Gaze, Prop.Firefly)),
    ),
    Pet.Tod to Nature(
        Manner(glad = 0.7f, worry = 0.3f, lean = 0.13f, press = 0.04f), Gait(24f, 66f, feet = at(-7f, -4f, 9f, 12f), slow = at(0f, 0.5f, 0.5f, 0f), lifts = 4f, rises = 0.34f), Prop.Berry,
        habits(Habit(Occasion.Autumn, Act.Gaze, Prop.Leaf), Habit(Occasion.Morning, Act.Stretch), Habit(Occasion.Alone, Act.Hide)),
    ),
    Pet.Hush to Nature(
        Manner(sleep = 0.35f, lean = 0.1f, press = 0.09f, sways = 0.015f, beat = 0.4f), Gait(24f, 74f, hops = 0.6f, feet = at(-4.4f, 4.4f), slow = at(0f, 0f), stands = 0.45f, springs = 0.26f, rises = 0.75f), Prop.Star,
        habits(Habit(Occasion.Morning, Act.Nod), Habit(Occasion.Night, Act.Gaze, Prop.Star), Habit(Occasion.Winter, Act.Shiver, Prop.Flake)),
    ),
    Pet.Soot to Nature(
        Manner(glad = 0.6f, sleep = 0.25f, lean = 0.2f, press = 0.07f, sways = 0.04f, beat = 0.7f), Gait(26f, 92f, feet = at(-9f, -6f, 9f, 12f), slow = at(0f, 0.5f, 0.75f, 0.25f), quick = at(0.4f, 0.47f, 0f, 0.05f), springs = 0.32f, lifts = 4f), Prop.Fish,
        habits(Habit(Occasion.Monday, Act.Stretch), Habit(Occasion.Long, Act.Pace, Prop.Yarn), Habit(Occasion.Summer, Act.Bask)),
    ),
    Pet.Husk to Nature(
        Manner(glad = 0.35f, lean = 0.08f, press = 0.05f, sways = 0.05f, beat = 1.2f), Gait(13f, 36f, feet = at(-7f, -2f, 3f, 11f, 17f, 23f), slow = at(0f, 0.5f, 0.1f, 0.6f, 0.05f, 0.55f), springs = 0.45f, lifts = 2.6f), Prop.Shell,
        habits(Habit(Occasion.Monday, Act.Nod, Prop.Cup), Habit(Occasion.Merged, Act.Dance), Habit(Occasion.Alone, Act.Hide, Prop.Bubble)),
    ),
    Pet.Glim to Nature(
        Manner(glad = 0.65f, ask = 0.5f, lean = 0.12f, press = 0.05f, sways = 0.01f, beat = 0.3f), Gait(18f, 40f), Prop.Leaf,
        habits(Habit(Occasion.Spring, Act.Stretch, Prop.Drop), Habit(Occasion.Long, Act.Bask), Habit(Occasion.Night, Act.Gaze, Prop.Firefly)),
    ),
    Pet.Burr to Nature(
        Manner(worry = -0.8f, sleep = 0.15f, lean = 0.12f, press = 0.08f), Gait(11f, 30f, feet = at(-7f, -4f, 6f, 9f), slow = at(0f, 0.5f, 0.5f, 0f), lifts = 2f), Prop.Berry,
        habits(Habit(Occasion.Autumn, Act.Gaze, Prop.Leaf), Habit(Occasion.Winter, Act.Nod, Prop.Flake), Habit(Occasion.Alone, Act.Bask)),
    ),
    Pet.Dunlin to Nature(
        Manner(sleep = 0.4f, listen = 0.4f, lean = 0.12f, press = 0.1f), Gait(20f, 54f, feet = at(3.2f, -0.2f), slow = at(0f, 0.5f), stands = 0.6f, springs = 0.34f, lifts = 6f), Prop.Fish,
        habits(Habit(Occasion.Morning, Act.Pace), Habit(Occasion.Summer, Act.Gaze, Prop.Bubble), Habit(Occasion.Friday, Act.Dance)),
    ),
    Pet.Bluff to Nature(
        Manner(glad = 0.45f, lean = 0.07f, press = 0.04f, sways = 0.02f, beat = 0.3f), Gait(70f, 150f), Prop.Fish,
        habits(Habit(Occasion.Summer, Act.Bask), Habit(Occasion.Merged, Act.Bow), Habit(Occasion.Alone, Act.Hide, Prop.Bubble)),
    ),
    Pet.Plume to Nature(
        Manner(work = 0.35f, glad = 0.4f, lean = 0.16f, press = 0.08f, sways = 0.05f, beat = 0.5f), Gait(30f, 74f), Prop.Drop,
        habits(Habit(Occasion.Friday, Act.Dance), Habit(Occasion.Night, Act.Gaze, Prop.Firefly), Habit(Occasion.Long, Act.Bask)),
    ),
    Pet.Cirrus to Nature(
        Manner(glad = 0.65f, lean = 0.12f, press = 0.12f, sways = 0.03f), Drifts, Prop.Drop,
        habits(Habit(Occasion.Spring, Act.Gaze, Prop.Petal), Habit(Occasion.Winter, Act.Bask, Prop.Flake), Habit(Occasion.Monday, Act.Stretch)),
    ),
    Pet.Skiff to Nature(
        Manner(glad = 0.65f, lean = 0.05f, press = 0.03f, sways = 0.08f, beat = 0.45f), Gait(46f, 96f), Prop.Paper,
        habits(Habit(Occasion.Morning, Act.Stretch), Habit(Occasion.Autumn, Act.Gaze, Prop.Leaf), Habit(Occasion.Merged, Act.Bow, Prop.Paper)),
    ),
    Pet.Skerry to Nature(
        Manner(glad = 0.65f, work = 0.45f, lean = 0.05f, press = 0.05f, sways = 0.01f, beat = 0.3f), Gait(16f, 48f, feet = at(-7f, 7f), slow = at(0f, 0.5f), stands = 0.6f, springs = 0.42f, lifts = 4f, rises = 0.5f), Prop.Spark,
        habits(Habit(Occasion.Night, Act.Gaze, Prop.Star), Habit(Occasion.Winter, Act.Shiver, Prop.Flake), Habit(Occasion.Morning, Act.Nod)),
    ),
    Pet.Wick to Nature(
        Manner(glad = 0.6f, lean = 0.1f, press = 0.02f, sways = 0.06f, beat = 0.8f), Gait(24f, 62f, hops = 0.4f, feet = at(0f), slow = at(0f), stands = 0.5f, springs = 0.3f, rises = 0.45f), Prop.Spark,
        habits(Habit(Occasion.Night, Act.Gaze, Prop.Firefly), Habit(Occasion.Autumn, Act.Dance, Prop.Leaf), Habit(Occasion.Alone, Act.Bow)),
    ),
    Pet.Simmer to Nature(
        Manner(glad = 0.6f, work = 0.3f, lean = 0.08f, press = 0.05f), Gait(14f, 32f, feet = at(-7.4f, 8.6f), slow = at(0f, 0.5f), stands = 0.6f, springs = 0.42f, lifts = 3.4f), Prop.Drop,
        habits(Habit(Occasion.Monday, Act.Stretch, Prop.Cup), Habit(Occasion.Winter, Act.Bask, Prop.Flake), Habit(Occasion.Friday, Act.Dance)),
    ),
    Pet.Cog to Nature(
        Manner(glad = 0.3f, work = 0.2f, lean = 0.08f, press = 0.06f, sways = 0.012f, beat = 9f), Gait(10f, 30f, feet = at(-11.2f, -3.8f, 3.6f, -7f, 0.6f, 8f), slow = at(0f, 0.5f, 0f, 0.5f, 0f, 0.5f), springs = 0.45f, lifts = 2f), Prop.Seed,
        habits(Habit(Occasion.Monday, Act.Shiver), Habit(Occasion.Long, Act.Pace, Prop.Seed), Habit(Occasion.Friday, Act.Cheer)),
    ),
    Pet.Fold to Nature(
        Manner(worry = 0.45f, glad = 0.3f, lean = 0.12f, press = 0.1f), Gait(34f, 82f, feet = at(-8f, -5f, 7f, 10f), slow = at(0.42f, 0.48f, 0f, 0f), stands = 0.4f, springs = 0.3f, lifts = 3f, rises = 0.5f), Prop.Berry,
        habits(Habit(Occasion.Spring, Act.Cheer, Prop.Petal), Habit(Occasion.Morning, Act.Stretch), Habit(Occasion.Alone, Act.Hide)),
    ),
    Pet.Crease to Nature(
        Manner(glad = 0.3f, listen = 0.5f, lean = 0.1f, press = 0.05f, sways = 0.03f), Gait(60f, 130f, rises = 0.34f), Prop.Paper,
        habits(Habit(Occasion.Spring, Act.Gaze, Prop.Petal), Habit(Occasion.Merged, Act.Bow, Prop.Paper), Habit(Occasion.Long, Act.Stretch)),
    ),
    Pet.Sprig to Nature(
        Manner(sleep = 0.45f, glad = 0.05f, lean = 0.24f, press = 0.04f, sways = 0.06f, beat = 0.7f), Gait(15f, 46f, feet = at(-7f, 0.6f, 7f), slow = at(0f, 0.34f, 0.67f), stands = 0.62f, springs = 0.4f, lifts = 5f, rises = 0.34f), Prop.Drop,
        habits(Habit(Occasion.Spring, Act.Stretch, Prop.Petal), Habit(Occasion.Summer, Act.Bask), Habit(Occasion.Autumn, Act.Shiver, Prop.Leaf)),
    ),
)
