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
 * The composer sets the pet's position. A changing last line only changes how high it can stand.
 * [gap] is free above the whole bar. Beside the last words, [from] to [to] has another [line] of height.
 */
fun seatOf(wide: Float, gap: Float, from: Float, to: Float, line: Float, left: Float, right: Float, high: Float, rtl: Boolean): Seat {
    val inset = min(Favorite, wide / 2)
    val wish = if (rtl) inset else wide - inset
    val first = max(left, Corner + left * 0.4f)
    val last = wide - max(right, Corner + right * 0.4f)
    if (first > last) return Seat(wish, 0f)
    val x = wish.coerceIn(first, last)
    val beside = gap > 0f && gap + line >= high && x - left >= from + Apart && x + right <= to - Apart
    return Seat(x, when {
        gap >= high || beside -> 1f
        gap >= Peeks -> peeking(high)
        else -> 0f
    })
}
