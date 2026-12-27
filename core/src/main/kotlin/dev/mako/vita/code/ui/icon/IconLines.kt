package dev.mako.vita.code.ui.icon

import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp

internal val IconCap = StrokeCap.Round
internal val IconJoin = StrokeJoin.Round

/** The width of the line on the grid of 24. Small icons get a little more, so that it never becomes thinner than 1.25 dp. */
fun iconLine(size: Dp): Float = maxOf(1.7f, 1.25f * 24f / size.value)

/** The lines of one path, read once and then shared by all who draw it. Only from the main thread. */
internal class IconLines private constructor(private val words: String) {
    val path: Path = parse(words)

    /** Measured only for what is drawn bit by bit. */
    private val lines by lazy(LazyThreadSafetyMode.NONE) {
        words.split('M').filter { it.isNotBlank() }.map { PathMeasure().apply { setPath(parse("M$it"), false) } }
    }
    private val whole by lazy(LazyThreadSafetyMode.NONE) { lines.sumOf { it.length.toDouble() }.toFloat() }

    /** Adds the first [share] of the lines to [into], one after the other, as a pen would. */
    fun take(share: Float, into: Path) {
        var left = whole * share
        for (line in lines) {
            if (left <= 0f) return
            line.getSegment(0f, minOf(left, line.length), into, startWithMoveTo = true)
            left -= line.length
        }
    }

    companion object {
        private val known = HashMap<String, IconLines>()

        fun of(words: String): IconLines = known.getOrPut(words) { IconLines(words) }

        private fun parse(words: String) = PathParser().parsePathString(words).toPath()
    }
}
