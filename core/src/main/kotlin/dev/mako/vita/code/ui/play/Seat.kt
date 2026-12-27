package dev.mako.vita.code.ui.play

import androidx.compose.runtime.Immutable
import kotlin.math.max
import kotlin.math.min

/** Where a pet sits, in dp from the left end of the bar, and how much of its height there is room for. Away it is not seen at all. */
@Immutable
data class Seat(val x: Float, val rise: Float) {
    val away: Boolean get() = rise <= 0f
}

/** The bar's corners are round, so nothing sits nearer to its ends. */
private const val Corner = 34f

/** How far its favorite place is from the end of the bar, over the buttons. */
private const val Favorite = 86f

/** A pet that only looks over the edge is not higher than this, which the page leaves free above the bar. */
const val Peeks = 20f

/** So far below the edge a pet is that has gone all the way down. */
internal const val Sinks = 46f

/** Between a pet and the words beside it. */
private const val Apart = 8f

/** How far one that is [high] comes out where only the strip above the bar is free. */
fun peeking(high: Float): Float = 1f - (high - Peeks).coerceAtLeast(0f) / Sinks

/**
 * Finds a free place on the edge. [gap] is what is free above the whole bar, [from] to [to] what is free beside the last
 * words, and [line] how high those are. It never covers words: it stands beside them, looks over the edge where the
 * place is too narrow to stand, or stays away. [left], [right] and [high] are what it needs.
 */
fun seatOf(wide: Float, gap: Float, from: Float, to: Float, line: Float, left: Float, right: Float, high: Float, rtl: Boolean): Seat {
    val wish = if (rtl) Favorite else wide - Favorite
    fun place(start: Float, end: Float): Float? {
        val first = max(start + left, Corner + left * 0.4f)
        val last = min(end - right, wide - Corner - right * 0.4f)
        return if (first <= last) wish.coerceIn(first, last) else null
    }
    if (gap >= high) place(0f, wide)?.let { return Seat(it, 1f) }
    if (gap > 0f && gap + line >= high) place(from + Apart, to - Apart)?.let { return Seat(it, 1f) }
    if (gap >= Peeks) place(0f, wide)?.let { return Seat(it, peeking(high)) }
    return Seat(wish, 0f)
}
