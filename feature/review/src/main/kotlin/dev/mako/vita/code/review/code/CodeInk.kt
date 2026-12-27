package dev.mako.vita.code.review.code

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import dev.mako.vita.code.review.review
import dev.mako.vita.code.ui.CodeColors
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.review.FileContents
import dev.mako.vita.protocol.review.Ranges
import dev.mako.vita.protocol.review.Syntax
import dev.mako.vita.protocol.review.Tokens
import dev.mako.vita.protocol.review.cutNoteStart
import dev.mako.vita.protocol.review.highlight
import dev.mako.vita.protocol.review.wordChanges
import kotlin.math.ceil
import okhttp3.Call

/** Measurements and colors for drawing code. One is shared by everything on a screen. */
@Immutable
class CodeInk(typeface: Typeface, sizePx: Float, linePx: Float, val density: Float, colors: VitaColors) {
    /** Every one of them can be read on its line, also where that is tinted. */
    private val inks = CodeColors(colors, colors.ground)

    val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.typeface = typeface
        textSize = sizePx
    }
    val numbers = TextPaint(text).apply {
        textSize = sizePx * 0.86f
        textAlign = Paint.Align.RIGHT
        color = inks.number.toArgb()
    }
    val charWidth: Float = text.measureText("0000000000") / 10
    val numberWidth: Float = numbers.measureText("0000000000") / 10
    val lineHeight: Int = ceil(linePx).toInt().coerceAtLeast(1)
    val baseline: Float = text.fontMetrics.let { (lineHeight - (it.descent - it.ascent)) / 2 - it.ascent }

    val ground = colors.ground
    val plain = colors.ink.toArgb()
    val quiet = inks.quiet.toArgb()
    val faint = inks.number.toArgb()

    /** By [Syntax] kind. Green and red mean added and removed here, so code never uses them. */
    val loud = IntArray(9) { plain }.also {
        it[Syntax.Comment] = inks.comment.toArgb()
        it[Syntax.Text] = inks.amber.toArgb()
        it[Syntax.Number] = inks.amber.toArgb()
        it[Syntax.Keyword] = inks.violet.toArgb()
        it[Syntax.Type] = inks.iris.toArgb()
        it[Syntax.Call] = inks.iris.toArgb()
        it[Syntax.Name] = inks.iris.toArgb()
        it[Syntax.Note] = inks.violet.toArgb()
    }

    /** Unchanged lines stay gray, so the change is what the eye finds. */
    val still = IntArray(9) { quiet }.also { it[Syntax.Comment] = faint }

    val addedLine: Color = inks.addedLine
    val deletedLine: Color = inks.removedLine
    val addedWord: Int = inks.addedWord.toArgb()
    val deletedWord: Int = inks.removedWord.toArgb()
    val added: Color = colors.mint
    val deleted: Color = colors.rose
    val picked: Color = colors.ink.copy(alpha = if (colors.dark) 0.15f else 0.10f)
    val marked: Color = colors.iris.copy(alpha = 0.18f)

    /** Words that were looked for, and those of the hit that is shown, as in a chat. */
    val found: Int = colors.ink.copy(alpha = 0.14f).toArgb()
    val foundHere: Int = colors.iris.copy(alpha = 0.42f).toArgb()

    /** How wide the widest of [lines] is drawn. Other scripts and signs take more room than a letter of this typeface. */
    fun widest(lines: Sequence<DiffLine>): Float {
        // Measured away from the main thread, which changes its own paint while it draws.
        val paint = TextPaint(text)
        var most = 0f
        for (line in lines) {
            val plain = line.text.all { it.code in 32..126 }
            if (plain) most = maxOf(most, line.text.length * charWidth)
            // No sign is wider than two letters of the largest kind, so most lines need no measuring.
            else if (line.text.length * paint.textSize * 2.4f > most) most = maxOf(most, paint.measureText(ShownLine.of(line.text, null, null).text))
        }
        return most
    }

    fun gutter(digits: Int): Float = 14 * density + numberWidth * digits.coerceAtLeast(2) + 12 * density
}

@Composable
fun rememberCodeInk(): CodeInk {
    val density = LocalDensity.current
    val style = Vita.type.code
    val colors = Vita.colors
    val typeface = LocalFontFamilyResolver.current.resolve(style.fontFamily, style.fontWeight ?: androidx.compose.ui.text.font.FontWeight.Normal).value as Typeface
    return remember(density.density, density.fontScale, style, colors, typeface) {
        CodeInk(typeface, with(density) { style.fontSize.toPx() }, with(density) { style.lineHeight.toPx() }, density.density, colors)
    }
}

private const val Tab = 4

/** One line as it is drawn, with tabs opened up and everything counted in drawn characters. */
class ShownLine(val text: String, val tokens: Tokens?, val marks: Ranges?, val cut: Int, /** Where each character of the file is drawn, or null when it is all the same. */ private val moved: IntArray? = null) {
    fun drawnAt(position: Int): Int = (if (moved == null) position else moved[position.coerceIn(0, moved.lastIndex)]).coerceAtMost(text.length)

    val simple: Boolean = text.all { it.code in 32..126 }

    fun width(ink: CodeInk): Float = if (simple) text.length * ink.charWidth else ink.text.measureText(text)

    fun x(from: Int, to: Int, ink: CodeInk): Float = if (simple) (to - from) * ink.charWidth else ink.text.measureText(text, from, to)

    /** Where each drawn row starts when the line may take several, [most] at the most. Null when one row is enough. */
    fun breaks(width: Float, ink: CodeInk, most: Int = Int.MAX_VALUE): IntArray? {
        if (width(ink) <= width) return null
        val starts = ArrayList<Int>()
        starts += 0
        var at = 0
        while (at < text.length && starts.size < most) {
            val fits = (if (simple) (width / ink.charWidth).toInt() else fitting(at, width, ink)).coerceAtLeast(1)
            if (at + fits >= text.length) break
            var end = at + fits
            // Breaking after a space or a mark near the edge keeps words whole.
            val limit = at + fits * 2 / 3
            for (candidate in end downTo limit + 1) {
                if (!text[candidate - 1].isLetterOrDigit() && text[candidate - 1] != '_') {
                    end = candidate
                    break
                }
            }
            if (text[end - 1].isHighSurrogate()) end--
            starts += end
            at = end
        }
        return starts.toIntArray()
    }

    /** How many characters from [at] on fit. Only as many are measured as a row may take, since all that is left of a long line would be gone through again for each row. */
    private fun fitting(at: Int, width: Float, ink: CodeInk): Int {
        var look = 256
        while (true) {
            val end = minOf(text.length.toLong(), at + look.toLong()).toInt()
            val fits = ink.text.breakText(text, at, end, true, width, null)
            if (fits < end - at || end == text.length) return fits
            look *= 4
        }
    }

    /** The line up to [end], and then [note], which looks like the one of a server that cut it. */
    fun cutAt(end: Int, note: String) = ShownLine(text.substring(0, end) + note, tokens, marks?.let { all -> IntArray(all.size) { minOf(all[it], end) } }, end, moved)

    companion object {
        fun of(source: String, tokens: Tokens?, marks: Ranges?): ShownLine {
            val raw = source.removeSuffix("\r")
            if ('\t' !in raw) return ShownLine(raw, tokens, marks, cutNoteStart(raw))
            val at = IntArray(raw.length + 1)
            val text = buildString(raw.length + 16) {
                raw.forEachIndexed { index, char ->
                    at[index] = length
                    if (char == '\t') repeat(Tab - length % Tab) { append(' ') } else append(char)
                }
                at[raw.length] = length
            }
            fun move(position: Int) = at[position.coerceIn(0, raw.length)]
            return ShownLine(
                text,
                tokens?.let { IntArray(it.size) { index -> if (index % 3 == 2) it[index] else move(it[index]) } },
                marks?.let { IntArray(it.size) { index -> move(it[index]) } },
                cutNoteStart(text), at,
            )
        }
    }
}

/** A file's colors and changed words. Until these are ready its lines show plain. */
class FilePaint(private val lines: Array<ShownLine>?) {
    operator fun get(index: Int): ShownLine? = lines?.get(index)

    companion object {
        /** For code that could not be colored. */
        val None = FilePaint(null)
    }
}

fun paintFile(file: DiffFile, contents: dev.mako.vita.protocol.review.FileContents? = null): FilePaint {
    val tokens = highlight(file, contents)
    val words = wordChanges(file)
    return FilePaint(Array(file.lines.size) { ShownLine.of(file.lines[it].text, tokens[it], words[it]) })
}

/** Where words that were looked for are drawn in a line, one after the other. The one at [first] is the hit [first] of its file. */
internal class FoundThere(val first: Int, val starts: IntArray, val ends: IntArray)

private fun CodeInk.box(canvas: Canvas, line: ShownLine, from: Int, start: Int, end: Int, x: Float, top: Float) {
    val left = x + line.x(from, start, this)
    val inset = lineHeight * 0.08f
    canvas.drawRoundRect(left - density, top + inset, left + line.x(start, end, this) + density, top + lineHeight - inset, 3 * density, 3 * density, text)
}

/** Draws part of a line, from character [from] up to [until], with its first character at [x]. [here] is the hit that is shown. */
internal fun CodeInk.draw(canvas: Canvas, line: ShownLine, from: Int, until: Int, x: Float, top: Float, change: Change, colorful: Boolean, found: FoundThere? = null, here: Int = -1) {
    if (until <= from) return
    line.marks?.let { marks ->
        text.color = if (change == Change.Add) addedWord else deletedWord
        for (at in marks.indices step 2) {
            val start = maxOf(marks[at], from)
            val end = minOf(marks[at + 1], until)
            if (end > start) box(canvas, line, from, start, end, x, top)
        }
    }
    if (found != null) {
        // A line can have thousands of hits, and only a few of them are in this part of it.
        var at = found.ends.binarySearch(from + 1).let { if (it < 0) -it - 1 else it }
        while (at < found.starts.size && found.starts[at] < until) {
            text.color = if (found.first + at == here) foundHere else this.found
            box(canvas, line, from, maxOf(found.starts[at], from), minOf(found.ends[at], until), x, top)
            at++
        }
    }
    val palette = if (colorful) loud else still
    val base = palette[0]
    val y = top + baseline
    val end = if (line.cut in from until until) line.cut else until
    var at = from
    fun run(to: Int, color: Int) {
        if (to <= at) return
        text.color = color
        canvas.drawText(line.text, at, to, x + line.x(from, at, this), y, text)
        at = to
    }
    line.tokens?.let { tokens ->
        for (index in tokens.indices step 3) {
            if (tokens[index + 1] <= at) continue
            if (tokens[index] >= end) break
            run(minOf(tokens[index], end), base)
            run(minOf(tokens[index + 1], end), palette[tokens[index + 2]])
        }
    }
    run(end, base)
    if (end < until) {
        text.textSkewX = -0.2f
        run(until, faint)
        text.textSkewX = 0f
    }
}
