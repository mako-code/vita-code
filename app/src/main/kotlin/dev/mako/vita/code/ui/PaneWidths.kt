package dev.mako.vita.code.ui

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp

/** What a conversation needs to be read well. It is as wide as a phone. */
internal val LeastMain = 360.dp
internal val LeastSide = 320.dp

/** The ground between a pane and the one before it. It belongs to neither. */
internal val PaneGap = 12.dp

/** So narrow a list can still be read. */
private val LeastList = 240.dp

/**
 * How a [window] with a rail is divided. A second or third pane comes only where the conversation keeps [LeastMain]:
 * a companion pushes the list away first. A list alone beside it gets narrower for that, down to [LeastList].
 */
internal class PaneWidths(private val window: Dp, hinge: Dp?, companion: Boolean, listWanted: Boolean) {
    private val room = window - RailWidth

    /** Half open like a book, each half of the screen holds one pane. */
    val list: Dp = hinge?.minus(RailWidth)?.takeIf { it >= 260.dp && room - it >= LeastMain + PaneGap }
        ?: minOf((window * 0.32f).coerceIn(300.dp, 380.dp), maxOf(room - LeastMain - PaneGap, LeastList))
    val sideOpen: Boolean = companion && room >= LeastMain + PaneGap + LeastSide
    val listFits: Boolean = listWanted && (!sideOpen || room - list >= LeastMain + PaneGap + LeastSide)

    /** Where the conversation begins, with the gap before it. */
    val start: Dp = RailWidth + if (listFits) list else 0.dp

    /** What the conversation and its companion share. */
    val rest: Dp = window - start

    /** The shares of [rest] a companion can have. */
    val shares: ClosedFloatingPointRange<Float> get() = LeastSide / rest..maxOf(LeastSide / rest, 1f - (LeastMain + PaneGap) / rest)

    fun side(share: Float): Dp = if (sideOpen) rest * share.coerceIn(shares) else 0.dp
    fun main(share: Float): Dp = rest - side(share) - PaneGap
}
