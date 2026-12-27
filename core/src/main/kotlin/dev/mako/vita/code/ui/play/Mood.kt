package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.care.Gait
import dev.mako.vita.code.ui.play.care.Habit
import dev.mako.vita.code.ui.play.care.Nature
import dev.mako.vita.code.ui.play.care.Way
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What a pet shows. All of it is known from the message box. */
enum class Feeling {
    /** Nothing goes on. It blinks and looks around now and then. */
    Idle,

    /** Somebody writes or dictates, and it looks at the words. */
    Listen,

    /** The agent works. */
    Work,

    /** Something waits for the user. */
    Ask,

    /** A turn has just ended well. */
    Glad,

    /** A turn has failed. */
    Worry,

    /** Nothing has happened for a while, or nobody works on this thread any more. */
    Sleep,

    /** It was touched. */
    Touched,
}

/**
 * How a pet is at this moment. Every quality of it is a spring, and a [feeling] only says where each of them goes, so
 * any of them turns into any other from wherever it is. Time runs for it only while something is on. Everything comes to
 * rest by itself, and then it is [still] and needs no frame. Its [nature] says how it takes a hand and how it walks.
 */
class Mood(private val nature: Nature? = null, private val turns: Boolean = false) {
    var feeling = Feeling.Idle
        private set
    private val at = FloatArray(Springs)
    private val speed = FloatArray(Springs)

    internal val ask get() = at[Ask]
    internal val glad get() = at[Glad]
    internal val poke get() = at[Poke]
    internal val work get() = at[Work]
    internal val sleep get() = at[Sleep]
    internal val worry get() = at[Worry]
    internal val listen get() = at[Listen]

    /** How far it has come out from behind the edge. */
    internal val out get() = at[Out]

    /** Where it looks. */
    internal val gx get() = at[LookX]
    internal val gy get() = at[LookY]

    /** Its own time, and that since the feeling began, in seconds. */
    internal var t = 0f
        private set
    internal var st = 9f
        private set

    /** How far its work has come. It runs faster with more [effort]. */
    internal var phase = 0f
        private set
    internal var effort = 0.6f
        private set

    /** 1 while its time runs, 0 at rest. */
    internal var life = 0f
        private set

    /** A hand strokes it, [along] from -1 to 1 beside its middle. */
    var stroked = false
        private set
    private var along = 0f
    private var crown = 0f
    private var quick = 0f
    private val answer = Answer()
    internal operator fun get(part: Part): Float = answer.parts[part]
    internal val rub get() = clamp(at[Stroke])
    internal val release get() = at[Release]
    private var letGo = 9f
    private var stayed = 0f
    private var following = false

    /** Keep watching the spot where the finger was until something else catches the eye. */
    private fun follow(x: Float, high: Float) {
        if (feeling == Feeling.Sleep || feeling == Feeling.Touched) feel(Feeling.Idle)
        drop()
        along = clamp(x, -1f, 1f)
        crown = smooth(high, 0.35f, 0.86f)
        following = true
    }
    internal val tip get() = at[Tip]
    internal val comfort get() = at[Comfort]
    internal val breath get() = (0.5f + 0.5f * sin(t * (2.4f - 0.84f * sleep))) * life

    internal fun answer(reaction: Reaction, still: Boolean, x: Float = 0f, high: Float = 0.7f) {
        if (stroked) return
        follow(x, high)
        letGo = 9f
        answer.begin(reaction, still)
        if (!still) stir = max(stir, reaction.duration)
    }

    /** How long it was stroked without a longer break, in seconds. */
    var strokes = 0f
        private set

    /** How it gets along the edge. Its steps are there to be drawn. */
    internal val way = Way(nature?.gait ?: Still)

    /** Where it has walked to, in dp from its seat. */
    val x: Float get() = way.x

    /** 0 where it sits and 1 where it is under way, with something gentle in between, and how much of that is a run. */
    internal val go: Float get() = smooth(way.go)
    internal val fast: Float get() = way.fast
    internal val step: Float get() = way.phase

    /** Which side it looks to for something that goes on there, from -1 to 1. */
    var watches = 0f

    /** The habit it is at, and for how long. */
    var habit: Habit? = null
        private set
    private var since = 0f
    internal val come: Float get() = habit?.let { clamp(since / it.act.lasts) } ?: 0f

    /** What its whole body does, for [posed]: how far its top is beside its foot for each dp of height, and how much lower it is. */
    internal val lean get() = at[Lean]
    internal val press get() = at[Press]
    internal val aside get() = if (habit == null && abs(at[Carry]) < 0.001f) x else x + at[Carry]

    /** Tasks done today, for the one that grows. */
    var leaves = 5f

    /** How much of it may be seen. */
    var rise = 1f
    private var strives = 0.6f
    private var glance = 0
    private var stir = 0f
    private var blink = 9f
    private var dived = 9f
    private var before = 0

    init { at[Out] = 0f; at[LookX] = -0.6f; at[Face] = 1f; at[Head] = 1f; at[Tail] = 1f }

    /** A pet that lives in water changes its [pose] below the surface: 0 floats, 1 looks over the edge, 2 stands. */
    internal val pose: Int get() = if (dived < Dive) before else posed
    private var posed = 0
    internal val surface: Float
        get() = if (dived < Dive) 1f - smooth(dived / Dive) else (dived - Dive).let { 1f - exp(-it * 9f) * cos(it * 13f) }
    internal val lid: Float
        get() {
            val open = 1f - smooth(blink, 0.17f, 0.228f) * (1f - smooth(blink, 0.252f, 0.38f))
            val shut = max((nature?.stroked?.shut ?: 0f) * clamp(at[Stroke]), habit?.act?.shut(come) ?: 0f)
            return clamp(open * (1f - max(shut, at[Lid])))
        }

    /** It is seen large and all around, and does not leave its seat for joy: what is below it is drawn for an edge that hides it. */
    var sits = false

    /** Two jumps for joy, the second one lower. */
    internal val hop: Float
        get() {
            if (sits) return 0f
            return max(at[Jump], max(bounds, habit?.act?.leap(come) ?: 0f))
        }

    /** How high it is on its way, for one that hops: down for a moment in each cycle, and otherwise in the air. */
    internal val bounds: Float
        get() {
            val gait = nature?.gait ?: return 0f
            if (gait.hops == 0f || way.go == 0f) return 0f
            val down = mix(gait.stands, gait.springs, fast)
            val flies = (part(step) - down) / (1f - down)
            return if (flies <= 0f) 0f else gait.hops * 4f * flies * (1f - flies) * go * (0.55f + 0.45f * fast)
        }
    internal val start: Float get() = if (feeling == Feeling.Touched) exp(-st * 2.6f) * sin(st * 19f) else 0f

    private fun poseOf(feeling: Feeling) = when (feeling) {
        Feeling.Idle, Feeling.Work, Feeling.Sleep -> 0
        Feeling.Listen, Feeling.Worry, Feeling.Touched -> 1
        Feeling.Ask, Feeling.Glad -> 2
    }

    /** Under way it always floats, whatever it feels. */
    private fun dives() {
        val next = if (way.go > 0f) 0 else poseOf(feeling)
        if (next == posed) return
        before = pose
        posed = next
        dived = 0f
    }

    fun feel(next: Feeling, strives: Float = this.strives) {
        this.strives = strives
        if (next == feeling) return
        if (feeling == Feeling.Sleep && next != Feeling.Sleep) {
            speed[Tip] += 6f
            speed[Press] += 2f
            blink = 0f
        }
        answer.stop()
        following = false
        feeling = next
        dives()
        st = 0f
    }

    /** Lets it look somewhere else and blink. While somebody writes, that is where they write. */
    fun nudge() {
        following = false
        glance++
        stir = 1.2f
        blink = 0f
    }

    /** Somebody has written on, so it goes on looking. [along] is how far the words have come, from -1 to 1. */
    fun reads(along: Float) {
        reading = along
        stir = max(stir, 0.7f)
    }

    private var reading = -0.7f

    /** Follow the sent words up from the field. The spring keeps its velocity when the agent starts. */
    fun noticeSend() {
        speed[LookY] -= 29f
        speed[Press] += 2.8f
        speed[Tip] += 9f
        stir = max(stir, 0.8f)
    }

    /** A finger is on it, [along] from -1 to 1 beside its middle. */
    fun stroke(along: Float, high: Float = 0.5f, speed: Float = 0f) {
        if (!stroked) follow(along, high)
        crown = smooth(high, 0.45f, 0.88f)
        quick = clamp(speed)
        answer.stop()
        this.along = clamp(along, -1f, 1f)
        if (stroked) return
        stroked = true
        letGo = 9f
        habit = null
        if (at[Stroke] < 0.1f) strokes = 0f
    }

    fun leave() {
        if (!stroked) return
        stroked = false
        letGo = 0f
        stayed = smooth(strokes, 0.12f, 1.65f)
        stir = max(stir, 0.92f * stayed)
    }

    /** Goes on towards [to] for [seconds], at most [most] dp a second, in its own way. True when it is there. */
    fun heads(to: Float, most: Float, seconds: Float): Boolean = way.heads(to, most, seconds, -way.wants * at[Face])

    /** Stands somewhere else at once. */
    fun stand(at: Float) = way.stand(at)

    /** -1 where its place is on the left half, so that one that turns looks at the words from there. */
    var faces = 1f

    /** Looks to the side of [faces] from the start, without turning round first. */
    fun looks(faces: Float) {
        this.faces = faces
        if (turns) for (part in intArrayOf(Face, Head, Tail)) { at[part] = faces; speed[part] = 0f }
    }

    /** The way it went last, and for how long it has stood there. It looks back only after a while. */
    private var went = 1f
    private var stood = 9f

    /** 1 where it looks to the left and -1 where it is mirrored. It changes in the middle of a turn, when it is seen from the front. */
    val side: Float get() = if (turns && at[Face] < 0f) -1f else 1f

    /** How far its body has turned, as it is drawn on its [side]: 1 is all of it, 0 seen from the front. Its head goes ahead and its tail comes after, so they may still be, or be already, on the other side. */
    internal val body: Float get() = if (turns) abs(at[Face]) else 1f
    internal val head: Float get() = if (turns) clamp(at[Head] * side, -1f, 1f) else 1f
    internal val tail: Float get() = if (turns) clamp(at[Tail] * side, -1f, 1f) else 1f

    /** The same for one whose picture is never mirrored: 1 when it goes to the left, -1 to the right. */
    internal val heading: Float get() = at[Face]

    /** Its speed, 1 for the fastest, seen from the side it looks to: below nothing it goes forwards. */
    internal val wind: Float get() = clamp(way.speed / 380f, -1f, 1f) * side

    /** Where foot [i] is beside its seat, and how high. */
    internal fun foot(i: Int): Float = (way.foot(i) - aside) * side
    internal fun lift(i: Int): Float = way.lift(i)

    /** It gives way for a moment, as whoever has just caught something. */
    fun land() { speed[Press] += 3f }

    fun begin(habit: Habit) {
        if (stroked) return
        this.habit = habit
        since = 0f
    }

    fun drop() { habit = null }

    private fun goal(which: Int): Float {
        val act = habit?.act
        val manner = nature?.stroked
        val hand = clamp(at[Stroke])
        return when (which) {
            Stroke -> if (stroked) 1f else 0f
            Comfort -> if (stroked) smooth(strokes, 0.2f, 1.85f) else 0f
            Release -> stayed * cue(letGo, 0f, 0.18f, 0.32f, 0.8f)
            Lid -> max(answer.lid, release * 0.86f + hand * (0.34f * crown + 0.59f * comfort))
            Tip -> answer.tip + 0.64f * release + hand * (0.62f * along + 0.38f * crown + (0.16f + quick * 0.36f) * sin(t * 7f))
            Carry -> habit?.act?.x(come) ?: 0f
            Jump -> if (feeling != Feeling.Glad || sits) 0f else {
                val up = clamp((st - 0.07f) / 0.32f)
                val again = clamp((st - 0.43f) / 0.28f)
                4f * up * (1f - up) + 2.2f * again * (1f - again)
            }
            Lean -> hand * (along * ((manner?.lean ?: 0.1f) + 0.042f * quick) + (manner?.sways ?: 0f) * sin(t * 2f * Pi * (manner?.beat ?: 0f)) * clamp(strokes)) +
                (nature?.gait?.rocks ?: 0f) * sin(step * 2f * Pi) * go + (act?.lean(come) ?: 0f)
            Press -> -0.018f * breath + hand * ((manner?.press ?: 0.05f) + 0.055f * crown + 0.032f * comfort - 0.025f * quick) +
                (if (feeling == Feeling.Glad) 0.1f * (bell((st - 0.055f) * 32f) + bell((st - 0.405f) * 22f)) else 0f) + (act?.press(come) ?: 0f) + 0.13f * sin(way.go * Pi)
            Face, Head, Tail -> if (stood < Lingers) went else faces
            Out -> max(0f, rise + (act?.out(come) ?: 0f) * rise)
            LookX -> answer.x + mix(plain(which), along * 0.9f * side, hand) + (act?.lookX(come) ?: 0f) + clamp(watches * side, -1f, 1f) - 0.7f * go * (if (turns) 1f else heading)
            LookY -> answer.y + mix(plain(which), -0.2f - 0.6f * crown + 0.36f * quick, hand) + (act?.lookY(come) ?: 0f)
            Listen -> mix(plain(which), manner?.listen ?: 0f, hand) + (act?.listen(come) ?: 0f)
            Ask -> mix(plain(which), manner?.ask ?: 0f, hand)
            Glad -> mix(plain(which), manner?.glad ?: 0f, hand)
            Work -> mix(plain(which), manner?.work ?: 0f, hand)
            Sleep -> mix(plain(which) * (1f - clamp(at[Lid] * 2f)), manner?.sleep ?: 0f, hand)
            Worry -> mix(plain(which), manner?.worry ?: 0f, hand)
            else -> plain(which) * (1f - hand)
        }
    }

    /** Where [feeling] alone wants it. */
    private fun plain(which: Int): Float = when (which) {
        Ask -> on(Feeling.Ask)
        Glad -> on(Feeling.Glad)
        Poke -> on(Feeling.Touched)
        Work -> on(Feeling.Work)
        Sleep -> on(Feeling.Sleep)
        Worry -> on(Feeling.Worry)
        Listen -> on(Feeling.Listen)
        Out -> rise
        LookX -> when (feeling) {
            Feeling.Idle -> if (following) along * side else GlanceX[glance % GlanceX.size]
            Feeling.Listen -> reading
            Feeling.Work -> sin(t * (1.4f + 2f * effort)) * 0.8f
            Feeling.Worry -> -0.7f
            else -> 0f
        }
        else -> when (feeling) {
            Feeling.Idle -> if (following) -0.85f * crown + 0.25f else GlanceY[glance % GlanceY.size]
            Feeling.Listen -> 0.8f
            Feeling.Work -> 0.2f
            Feeling.Worry -> 0.6f
            Feeling.Sleep -> 0f
            else -> -0.2f
        }
    }

    private fun on(which: Feeling) = if (feeling == which) 1f else 0f

    /** Whether something is on that needs its time. */
    private val busy: Boolean
        get() = stir > 0f || answer.moving || stroked || habit != null || !way.still || stood < Lingers || when (feeling) {
            Feeling.Work -> true
            Feeling.Ask -> st < 6f
            Feeling.Worry, Feeling.Sleep -> st < 4f
            Feeling.Listen -> st < 1f
            Feeling.Glad, Feeling.Touched -> st < 1.8f
            Feeling.Idle -> false
        }

    /** Goes on by [seconds]. In steps so small that no spring runs away. */
    fun step(seconds: Float) {
        var left = min(seconds, 0.1f)
        way.step(left, aside - x, if (turns) at[Face] else 1f)
        dives()
        while (left > 0.0001f) {
            val dt = min(left, 1f / 240f)
            left -= dt
            life += ((if (busy) 1f else 0f) - life) * min(1f, dt * 5f)
            if (life < 0.004f && !busy) life = 0f
            t += dt * life
            st += dt
            if (letGo < 1f) letGo += dt
            blink += dt
            dived += dt
            stir = max(0f, stir - dt)
            if (stroked) strokes += dt
            if (quick > 0f) quick = max(0f, quick - dt * 3f)
            answer.step(dt)
            habit?.let { since += dt; if (since >= it.act.lasts) habit = null }
            if (way.wants != 0f) { went = -way.wants; stood = 0f } else if (watches == 0f) stood = min(9f, stood + dt)
            effort += (strives - effort) * min(1f, dt * 3f)
            phase += dt * work * (0.8f + 2.2f * effort)
            for (i in 0 until Springs) {
                val w = Speeds[i] * 2f * Pi
                speed[i] += (w * w * (goal(i) - at[i]) - 2f * Damping[i] * w * speed[i]) * dt
                at[i] += speed[i] * dt
            }
        }
    }

    /** Nothing about it changes any more until something happens. */
    val still: Boolean
        get() {
            if (life > 0f || busy || blink < 0.5f || dived < 1.2f || abs(effort - strives) > 0.02f) return false
            for (i in 0 until Springs) if (abs(speed[i]) > 0.02f || abs(goal(i) - at[i]) > 0.004f) return false
            return true
        }

    /** It has gone behind the edge and stays there, so nobody sees what it does. */
    val gone: Boolean get() = rise <= 0f && at[Out] < 0.01f && abs(speed[Out]) < 0.02f && habit == null && !stroked

    /** Seconds until it does something by itself, or null if it never does. [chance] is from 0 to 1. */
    fun rests(chance: Float): Float? = when (feeling) {
        Feeling.Idle -> 2.4f + 4f * chance
        Feeling.Ask, Feeling.Worry -> 4f + 3f * chance
        Feeling.Listen -> 3f + 3f * chance
        else -> null
    }

    /** At its end at once, in the pose that says most, for people who turned animations off. */
    fun settle() {
        habit = null
        way.settle()
        answer.parts.settle()
        posed = poseOf(feeling)
        stood = 9f
        // The others follow from how much of a hand is on it.
        at[Stroke] = goal(Stroke)
        at[Lid] = goal(Lid)
        for (i in 0 until Springs) {
            at[i] = goal(i)
            speed[i] = 0f
        }
        effort = strives
        life = 0f
        stir = 0f
        blink = 9f
        dived = 9f
        st = if (feeling == Feeling.Glad) 0.9f else 1.9f
        if (feeling == Feeling.Work) phase = 1.4f
    }

    internal companion object {
        private const val Ask = 0
        private const val Glad = 1
        private const val Poke = 2
        private const val Work = 3
        private const val Sleep = 4
        private const val Worry = 5
        private const val Listen = 6
        private const val Out = 7
        private const val LookX = 8
        private const val LookY = 9
        private const val Stroke = 10
        private const val Lean = 11
        private const val Press = 12
        private const val Face = 13
        private const val Head = 14
        private const val Tail = 15
        private const val Tip = 16
        private const val Lid = 17
        private const val Comfort = 18
        private const val Carry = 19
        private const val Jump = 20
        private const val Release = 21
        private const val Springs = 22

        /** So long it looks where it has gone to. */
        private const val Lingers = 0.8f
        private val Still = Gait(40f, 80f)
        private val Speeds = floatArrayOf(2.6f, 3f, 4.5f, 2.4f, 1.3f, 2.2f, 2.8f, 3f, 4f, 4f, 2.6f, 4f, 3.4f, 4.6f, 6.4f, 3.3f, 3.2f, 5f, 1.8f, 5f, 7f, 3.8f)
        private val Damping = floatArrayOf(0.6f, 0.7f, 0.5f, 0.85f, 1f, 0.8f, 0.75f, 0.78f, 0.85f, 0.85f, 0.95f, 0.7f, 0.65f, 1f, 1f, 1f, 0.62f, 0.96f, 0.95f, 0.93f, 0.85f, 0.82f)
        private const val Dive = 0.17f
        private val GlanceX = floatArrayOf(-0.8f, -0.6f, 0.5f, -0.9f, 0f)
        private val GlanceY = floatArrayOf(0.3f, -0.1f, -0.3f, 0.7f, -0.5f)
    }
}
