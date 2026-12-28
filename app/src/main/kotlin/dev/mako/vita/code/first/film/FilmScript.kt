package dev.mako.vita.code.first.film

import dev.mako.vita.code.ui.light.ease
import kotlin.math.ln
import kotlin.reflect.KProperty

/** All that the film shows at one moment, in numbers alone, so that a touch can lead any moment to the last one. */
class FilmMoment {
    private val all = FloatArray(Many)

    /** Seconds the computers have written for. */
    var written by Number(0)
    var caret by Number(1)

    /** How large the main computer is, as a power of e, and how far the look has gone from its first line to all three. */
    var near by Number(2)
    var whole by Number(3)
    var computers by Number(4)
    var code by Number(5)

    /** How far the lines have been drawn out of the computers. */
    var pulled by Number(6)
    var wave by Number(7)

    /** From 0, where the stream comes towards the eye, to 1, where it lies in its place on the first page. */
    var settled by Number(8)
    var waveTime by Number(9)
    var lift by Number(10)

    /** How far the light has run along the edge of the screen, and how bright it is. */
    var edge by Number(11)
    var edgeLight by Number(12)

    /** The white line at the lower edge, and how much of a button it is. */
    var pill by Number(13)
    var grown by Number(14)
    var there by Number(15)
    var here by Number(16)
    var headline by Number(17)
    var about by Number(18)
    var button by Number(19)
    var second by Number(20)

    fun toward(end: FilmMoment, share: Float) {
        for (i in all.indices) if (i != WaveTime) all[i] += (end.all[i] - all[i]) * share
    }

    private class Number(private val at: Int) {
        operator fun getValue(moment: FilmMoment, name: KProperty<*>): Float = moment.all[at]
        operator fun setValue(moment: FilmMoment, name: KProperty<*>, value: Float) { moment.all[at] = value }
    }

    private companion object {
        const val Many = 21

        /** The wave does not hurry. It goes on from where it is. */
        const val WaveTime = 9
    }
}

/**
 * Your computers write, their lines are drawn out into the wave, and its light runs round the edge of this very phone
 * until it lies under the thumb as the one white button.
 */
object Film {
    /** Seconds. */
    const val Ends = 10f

    /** The wave of the first page goes on from here. */
    const val WaveTime = 46f
    const val WaveLift = 0.82f

    /** The caret stands there as a whole, and nothing is written yet. */
    const val CaretThere = 0.26f

    /** When the hand feels the lines come loose, and when it feels the light arrive. */
    const val Loosens = 4.1f
    const val Arrives = 8.35f

    /** What the film shows [t] seconds after its beginning, [rush] of the way to its end once somebody has touched it. */
    fun at(t: Float, into: FilmMoment, rush: Float = 0f) {
        lay(t.coerceIn(0f, Ends), into)
        if (rush > 0f) into.toward(End, ease(rush))
    }

    private val End = FilmMoment().also { lay(Ends, it) }

    private fun lay(t: Float, into: FilmMoment) = with(into) {
        written = t
        caret = between(t, 0.05f, 0.25f) * (1f - between(t, 3.95f, 4.15f))
        whole = ease(span(t, 1.15f, 3.95f))
        near = ln(3f) + (ln(0.8f) - ln(3f)) * whole + (ln(0.5f) - ln(0.8f)) * ease(span(t, 3.9f, 6.2f))
        computers = between(t, 1.4f, 2.5f) * (1f - between(t, 4.9f, 5.7f))
        code = 1f - between(t, 5.55f, 6.3f)
        pulled = span(t, Loosens, 5.95f)
        wave = between(t, 5.35f, 6.25f)
        settled = ease(span(t, 5.85f, 8f))
        // It rushes while it comes towards the eye, and has slowed down when it lies.
        waveTime = WaveTime - 1.33f * (Ends - t) - 6f * (1f - ease(span(t, 4.3f, 7.9f)))
        lift = 1f - (1f - WaveLift) * settled
        edge = span(t, 6.95f, Arrives).let { it * it * (2.2f - 1.2f * it) }
        edgeLight = between(t, 6.9f, 7.2f) * (1f - between(t, Arrives, 9.2f))
        pill = between(t, Arrives - 0.05f, Arrives + 0.2f)
        grown = ease(span(t, 8.6f, 9.25f))
        there = between(t, 1.05f, 1.65f) * (1f - between(t, 4.4f, 5f))
        here = between(t, 5.3f, 5.9f) * (1f - between(t, 8.05f, 8.65f))
        headline = between(t, 8.78f, 9.35f)
        about = between(t, 9.05f, 9.6f)
        button = between(t, 9.15f, 9.5f)
        second = between(t, 9.35f, 9.9f)
    }

    private fun span(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
    private fun between(t: Float, from: Float, to: Float) = span(t, from, to).let { it * it * (3f - 2f * it) }
}
