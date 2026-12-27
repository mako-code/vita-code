package dev.mako.vita.code.ui.light

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.VitaColors

/** A computer in fine lines, with its screen at [at]. [laptop] is 1 for one that folds, 0 for one on a foot, and between them while one becomes the other. */
fun DrawScope.drawComputer(at: Rect, laptop: Float, seen: Float, colors: VitaColors) {
    if (seen <= 0f) return
    // Drawn for a screen 300 wide.
    val s = at.width / 300f
    val round = CornerRadius(13f * s)
    val line = lerp(colors.line, colors.ink, 0.55f)
    drawRoundRect(lerp(colors.ground, colors.raised, 0.8f), at.topLeft, at.size, round, alpha = seen)
    drawRoundRect(line, at.topLeft, at.size, round, alpha = seen, style = Stroke(maxOf(2.1f * s, 1.dp.toPx())))
    if (laptop > 0f) drawRoundRect(line, Offset(at.left - 26f * s, at.bottom + 8f * s), Size(at.width + 52f * s, 5f * s), CornerRadius(2.5f * s), alpha = seen * laptop)
    if (laptop < 1f) {
        drawRect(line, Offset(at.center.x - 1.5f * s, at.bottom), Size(3f * s, 22f * s), alpha = seen * (1f - laptop))
        drawRoundRect(line, Offset(at.center.x - 42f * s, at.bottom + 22f * s), Size(84f * s, 5f * s), CornerRadius(2.5f * s), alpha = seen * (1f - laptop))
    }
}

/** The code on the screen of a computer, as somebody sees it from a little away. */
fun DrawScope.drawCode(on: Rect, seen: Float, colors: VitaColors) {
    if (seen <= 0f) return
    val side = on.height * 0.62f
    val one = side / Dots.size
    val left = on.center.x - side / 2
    val top = on.center.y - side / 2
    for (y in Dots.indices) for (x in Dots.indices) if (Dots[y][x] == '#') drawRect(colors.ink, Offset(left + x * one, top + y * one), Size(one * 1.04f, one * 1.04f), alpha = 0.85f * seen)
}

private val Dots = listOf(
    "#####.#.#.#####",
    "#...#..##.#...#",
    "#.#.#.#...#.#.#",
    "#...#.##..#...#",
    "#####.#.#.#####",
    "......##.......",
    "#.##.#..##.#.##",
    ".#..##.#..##..#",
    "##.#..##.#..##.",
    "......#.##.#..#",
    "#####..#..##.#.",
    "#...#.##.#..##.",
    "#.#.#..#.##...#",
    "#...#.#...#.##.",
    "#####.##.#..#.#",
)

/** Where the computer stands in a frame as large as [of]. The scene after it takes it from there. */
fun computerIn(of: Rect, dp: Float): Rect {
    val high = minOf(118f * dp, of.height * 0.44f)
    val wide = high * 1.53f
    return Rect(Offset(of.center.x - wide / 2, of.center.y - high / 2 - 4f * dp), Size(wide, high))
}
