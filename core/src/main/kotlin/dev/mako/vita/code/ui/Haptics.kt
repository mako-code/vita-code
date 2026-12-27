package dev.mako.vita.code.ui

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibrationEffect.Composition
import android.os.Vibrator
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.annotation.VisibleForTesting
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import java.util.concurrent.Executors

/** What a beat is made of. [weight] says how firm one is beside the others at the same strength. */
enum class Grain(internal val primitive: Int, internal val weight: Float) {
    Low(Composition.PRIMITIVE_LOW_TICK, 0.5f),
    Tick(Composition.PRIMITIVE_TICK, 1f),
    Click(Composition.PRIMITIVE_CLICK, 2f),
    Rise(Composition.PRIMITIVE_QUICK_RISE, 1f),
    Spin(Composition.PRIMITIVE_SPIN, 0.8f),

    /** Deep and round, the heaviest there is. */
    Thud(Composition.PRIMITIVE_THUD, 2f),
}

/** One beat of [grain], from 0 to 1 strong, [pause] milliseconds after the one before it. */
data class Knock(val grain: Grain, val strength: Float, val pause: Int = 0)

/**
 * All that the phone can say to a hand, and how strong it is. This is the one place to change a strength.
 * [instead] is what a phone without a fine motor does.
 */
enum class Feel(internal val instead: Int, vararg beats: Knock) {
    /** A word of an answer arrives. How strong it is follows from the word, see [WordRhythm]. */
    Word(FineTick, Knock(Grain.Low, 0.3f)),

    /** A small mark of a scale passes. */
    Mark(FineTick, Knock(Grain.Low, 0.4f)),

    /** A whole mark of a scale passes. */
    WholeMark(ValueTick, Knock(Grain.Tick, 0.5f)),

    /** A scale or a track goes no further. */
    End(ValueTick, Knock(Grain.Click, 0.5f)),

    /** The choice moved on by one, or a gesture went far enough to count. */
    Tick(ValueTick, Knock(Grain.Tick, 0.5f)),

    /** A level of effort is reached. Its strength follows from the level, see [Haptics.level]. */
    Level(ValueTick, Knock(Grain.Tick, 0.5f)),

    /** A button gives way under the finger. */
    Press(HapticFeedbackConstants.CONTEXT_CLICK, Knock(Grain.Tick, 0.35f)),

    /** A key of the terminal. */
    Key(HapticFeedbackConstants.KEYBOARD_TAP, Knock(Grain.Tick, 0.4f)),

    /** Something was done for good: sent, saved, pinned, answered. */
    Commit(HapticFeedbackConstants.CONFIRM, Knock(Grain.Click, 0.55f)),

    /** It was refused, or did not work. */
    Reject(HapticFeedbackConstants.REJECT, Knock(Grain.Click, 0.6f), Knock(Grain.Click, 0.6f, 80)),

    /** Something comes up under a finger that was held: a menu, a row that can be moved. */
    Lift(HapticFeedbackConstants.LONG_PRESS, Knock(Grain.Low, 0.4f), Knock(Grain.Click, 0.65f, 16)),

    /** The phone begins to listen or to record. */
    Begin(ValueTick, Knock(Grain.Low, 0.4f), Knock(Grain.Click, 0.5f, 36)),

    /** It stops listening or recording. */
    Finish(ValueTick, Knock(Grain.Click, 0.4f), Knock(Grain.Low, 0.4f, 36)),

    /** What was asked for has arrived: an answer is complete, a text is polished. */
    Arrive(ValueTick, Knock(Grain.Low, 0.35f), Knock(Grain.Tick, 0.55f, 40)),

    /** An agent needs the user. */
    Needed(ValueTick, Knock(Grain.Tick, 0.6f), Knock(Grain.Tick, 0.6f, 120)),

    /** A press fills up. Its strength follows from how full it is, see [Haptics.charge]. */
    Charge(FineTick, Knock(Grain.Low, 0.6f)),

    /** A finger strokes something soft. Its strength follows from how fast the finger goes. */
    Stroke(FineTick, Knock(Grain.Low, 0.35f)),

    /** That press lets go, with one knock that has weight: the click is its edge, the thud its body. */
    Release(HapticFeedbackConstants.CONFIRM, Knock(Grain.Click, 1f), Knock(Grain.Thud, 0.7f)),
    ;

    val beats: List<Knock> = beats.toList()
}

private val FineTick = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else HapticFeedbackConstants.CLOCK_TICK
private val ValueTick = if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.CLOCK_TICK

/**
 * What the phone says back to the hand. One meaning always feels the same, and one touch is answered once.
 * Scrolling and moving between screens stay silent.
 */
object Haptics {
    /** The choice moved on by one, or a gesture went far enough to count. */
    fun tick(view: View) = play(view, Feel.Tick)

    /** A mark of a scale passes the needle. */
    fun mark(view: View, whole: Boolean) = play(view, if (whole) Feel.WholeMark else Feel.Mark)

    /** A scale or a track goes no further. */
    fun end(view: View) = play(view, Feel.End)

    /** A level of effort is reached, [share] of the way from the lowest to the highest. The [endless] one keeps turning for a moment. */
    fun level(view: View, share: Float, endless: Boolean = false) = play(view, Feel.Level, levelBeats(share, endless))

    /** A button gives way under the finger. What it does may say more in the same moment, and then only that is felt. */
    fun press(view: View) = play(view, Feel.Press)

    fun key(view: View) = play(view, Feel.Key)

    /** Something was done for good. */
    fun commit(view: View) = play(view, Feel.Commit)

    /** It was refused, or did not work. */
    fun reject(view: View) = play(view, Feel.Reject)

    /** Something comes up under a finger that was held. */
    fun lift(view: View) = play(view, Feel.Lift)

    /** The phone begins to listen or to record, and stops. */
    fun begin(view: View) = play(view, Feel.Begin)
    fun finish(view: View) = play(view, Feel.Finish)

    /** What was asked for has arrived. */
    fun arrive(view: View) = play(view, Feel.Arrive)

    /** An agent needs the user. Only for what can be seen right now, a notification has its own. */
    fun needed(view: View) = play(view, Feel.Needed)

    /** A word of an answer arrives, [strength] from 0 to 1. */
    fun word(view: View, strength: Float) = play(view, Feel.Word, strength)

    /** A finger strokes something soft, once for every bit of its way, [strength] from 0 to 1. */
    fun stroke(view: View, strength: Float) = play(view, Feel.Stroke, strength)

    /**
     * A press fills up, [share] from 0 to 1. To be called with every frame of it: the beats come at even steps of the
     * share and rise with it. A share that goes back starts anew.
     */
    fun charge(view: View, share: Float) {
        val step = (share.coerceIn(0f, 1f) * ChargeSteps).toInt()
        if (step == charged) return
        val rises = step > charged
        charged = step
        if (rises && step > 0) play(view, Feel.Charge, listOf(ChargeBeats[step - 1]))
    }

    /** That press lets go. */
    fun release(view: View) {
        charged = 0
        play(view, Feel.Release)
    }

    private var charged = 0

    /** From hardly there to strong. The last ones leave no doubt that it is about to happen. */
    private val ChargeBeats = listOf(
        Knock(Grain.Low, 0.2f), Knock(Grain.Low, 0.4f), Knock(Grain.Low, 0.65f), Knock(Grain.Tick, 0.45f), Knock(Grain.Tick, 0.65f),
        Knock(Grain.Click, 0.5f), Knock(Grain.Click, 0.72f), Knock(Grain.Click, 0.92f),
    )
    private val ChargeSteps = ChargeBeats.size

    @VisibleForTesting
    fun levelBeats(share: Float, endless: Boolean): List<Knock> {
        val at = share.coerceIn(0f, 1f)
        return when {
            endless -> listOf(Knock(Grain.Click, 0.8f), Knock(Grain.Spin, 0.35f, 20))
            at < 0.45f -> listOf(Knock(Grain.Tick, 0.28f + 0.6f * at))
            at < 1f -> listOf(Knock(Grain.Click, 0.3f + 0.6f * (at - 0.45f)))
            else -> listOf(Knock(Grain.Click, 0.85f), Knock(Grain.Low, 0.4f, 14))
        }
    }

    /** Takes the place of the motor in a test, whose clock may begin anew. */
    @VisibleForTesting
    var listener: ((Feel, List<Knock>) -> Unit)? = null
        set(value) {
            field = value
            next = null
            lastAt = Long.MIN_VALUE / 2
        }

    /** Asking the motor crosses into another process, which a finger on its way must not wait for. */
    private val worker by lazy { Executors.newSingleThreadExecutor { task -> Thread(task, "haptics").apply { isDaemon = true } } }
    @VisibleForTesting
    internal var able: Set<Grain>? = null

    private class Answer(val view: View, val feel: Feel, val beats: List<Knock>) {
        val weight = beats.maxOf { it.strength * it.grain.weight }
    }

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private var next: Answer? = null
    private var lastAt = Long.MIN_VALUE / 2
    private var lastWeight = 0f
    private var lastFeel: Feel? = null

    private fun play(view: View, feel: Feel, strength: Float) = play(view, feel, feel.beats.map { it.copy(strength = it.strength * strength.coerceIn(0f, 1f)) })

    /** One touch is answered once: of all that is said in the same moment, the firmest is felt. */
    private fun play(view: View, feel: Feel, beats: List<Knock> = feel.beats) {
        if (!view.isHapticFeedbackEnabled) return
        val answer = Answer(view, feel, beats)
        val before = next
        if (before == null) main.postAtFrontOfQueue(::say)
        if (before == null || answer.weight > before.weight) next = answer
    }

    private fun say() {
        val answer = next ?: return
        next = null
        val now = SystemClock.uptimeMillis()
        val word = answer.feel == Feel.Word
        // Words wait until the hand is left alone. That something is done is said once, by the button or by the page that did it.
        val quiet = if (word) AloneMs else if (answer.feel == Feel.Commit && lastFeel == Feel.Commit) DoneMs else OnceMs
        if (now - lastAt < quiet && answer.weight <= lastWeight) return
        lastAt = now
        lastFeel = answer.feel
        lastWeight = if (word) 0f else answer.weight
        listener?.let { return it(answer.feel, answer.beats) }
        val context = answer.view.context.applicationContext
        worker.execute {
            // Late feedback feels like a fault.
            if (SystemClock.uptimeMillis() - now > 50) return@execute
            val played = runCatching { drive(context, answer.beats) }.getOrDefault(false)
            if (!played) answer.view.post { answer.view.performHapticFeedback(answer.feel.instead) }
        }
    }

    /** False where the motor knows none of the beats. */
    private fun drive(context: Context, beats: List<Knock>): Boolean {
        val motor = context.getSystemService(Vibrator::class.java) ?: return false
        val can = able ?: Grain.entries.filterTo(HashSet()) { motor.areAllPrimitivesSupported(it.primitive) }.also { able = it }
        val known = beats.filter { it.grain in can }
        if (known.isEmpty()) return false
        val effect = VibrationEffect.startComposition().apply { known.forEach { addPrimitive(it.grain.primitive, it.strength.coerceIn(0f, 1f), it.pause) } }.compose()
        // As a touch, so that Android's own switch for touch feedback and its strength count.
        if (Build.VERSION.SDK_INT >= 33) motor.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
        else @Suppress("DEPRECATION") motor.vibrate(effect, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).build())
        return true
    }

    private const val OnceMs = 24L
    private const val AloneMs = 300L
    private const val DoneMs = 250L
}

/** What Compose itself wants to say, such as a word that is selected by holding it, in the same vocabulary. */
internal class OwnFeedback(private val view: View) : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = when (hapticFeedbackType) {
        HapticFeedbackType.LongPress -> Haptics.lift(view)
        HapticFeedbackType.TextHandleMove -> Haptics.mark(view, whole = false)
        HapticFeedbackType.Reject -> Haptics.reject(view)
        HapticFeedbackType.Confirm -> Haptics.commit(view)
        else -> Haptics.tick(view)
    }
}

/**
 * Turns words that arrive into the beats of a hand that reads along. Each beat belongs to a word: a long word takes
 * longer and is a little firmer, the end of a sentence is a pause. Whole paragraphs that come at once do not pile up,
 * and where the text pauses the hand is still. [read] is how much of the text was there before.
 */
class WordRhythm(private var read: Int = 0) {
    /** A beat [at] this time, [strength] from 0 to 1. */
    data class Word(val at: Long, val strength: Float)

    private var free = Long.MIN_VALUE / 2

    /** The beats for what [text] has more than the last time, at [now] in milliseconds. A word that is not whole yet waits for its end, unless the answer is [done]. */
    fun take(text: String, now: Long, done: Boolean = false): List<Word> {
        val words = ArrayList<Word>()
        read = read.coerceAtMost(text.length)
        while (true) {
            while (read < text.length && text[read].isWhitespace()) read++
            var end = read
            // Writing without spaces has no words to find, so a few signs stand for one.
            while (end < text.length && !text[end].isWhitespace() && (end - read < 4 || text[end].code < FirstWide)) end++
            if (end == read || end == text.length && !done && text[end - 1].let { it.code < FirstWide && it !in Stops }) break
            val at = maxOf(now, free)
            val long = (end - read).coerceAtMost(12)
            read = end
            // What came at once and is far behind is let go of.
            if (at - now > AheadMs) continue
            words += Word(at, 0.45f + 0.55f * long / 12f)
            free = at + LeastMs + 9L * long + if (text[end - 1] in Stops) StopMs else 0L
        }
        return words
    }

    companion object {
        /** Never more than eight a second. */
        const val LeastMs = 125L
        private const val StopMs = 130L

        /** So far a beat may come after its word. */
        private const val AheadMs = 420L
        private const val FirstWide = 0x2E80
        private const val Stops = ".,:;!?。、，！？"
    }
}
