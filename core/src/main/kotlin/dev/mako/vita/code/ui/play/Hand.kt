package dev.mako.vita.code.ui.play

import kotlin.math.abs
import kotlin.math.hypot

/**
 * What one finger on the pet means. In doubt it means the page, for the pet lies over a list that people scroll: a way
 * that goes up or down is a scroll, one to the side strokes, one that rests pets, and only a short touch
 * asks for a reaction. Lengths are in dp.
 */
internal class Hand {
    enum class Does { Nothing, Waits, Strokes, Held }

    var does = Does.Nothing
        private set
    private var x = 0f
    private var y = 0f

    /** [calm] is false while the page moves or has just moved. A finger then only stops it. */
    fun down(x: Float, y: Float, calm: Boolean) {
        this.x = x
        this.y = y
        does = if (calm) Does.Waits else Does.Nothing
    }

    /** True when the page must not hear of this move. */
    fun move(x: Float, y: Float): Boolean {
        val across = abs(x - this.x)
        val up = abs(y - this.y)
        if (does == Does.Waits && hypot(across, up) > Slop) does = if (across > up * Flat) Does.Strokes else Does.Nothing
        if (does == Does.Strokes && up > Leaves) does = Does.Nothing
        return does == Does.Strokes || does == Does.Held
    }

    /** It has rested for the system long press delay. */
    fun rests(): Boolean = (does == Does.Waits).also { if (it) does = Does.Held }

    /** Until the system long press, lifting a resting finger is a tap. */
    fun up(): Boolean = (does == Does.Waits).also { does = Does.Nothing }

    fun cancel() { does = Does.Nothing }

    companion object {
        private const val Slop = 8f
        private const val Flat = 1.3f
        private const val Leaves = 72f
    }
}
