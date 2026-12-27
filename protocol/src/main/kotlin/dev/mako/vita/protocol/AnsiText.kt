package dev.mako.vita.protocol

/** How a stretch of a command's output looks. Colors 0 to 255 are the terminal palette, others are 0x1RRGGBB. */
data class AnsiStyle(
    val color: Int? = null,
    val background: Int? = null,
    val bold: Boolean = false,
    val dim: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false,
    val strike: Boolean = false,
    val inverse: Boolean = false,
) {
    companion object {
        val Plain = AnsiStyle()
    }
}

data class AnsiSpan(val start: Int, val end: Int, val style: AnsiStyle)

data class AnsiLine(val text: String, val spans: List<AnsiSpan>)

/**
 * Reads what a command prints as a terminal would show it: colors, progress bars that rewrite their
 * line, and lines moved back to. Keeps the last [maxLines] lines. Feed it from one thread at a time.
 */
class AnsiText(private val maxLines: Int = 3_000) {
    private class Row {
        val text = StringBuilder()
        val styles = ArrayList<AnsiStyle>()
        var made: AnsiLine? = null

        fun put(column: Int, char: Char, style: AnsiStyle) {
            while (text.length < column) {
                text.append(' ')
                styles += AnsiStyle.Plain
            }
            if (column < text.length) {
                text.setCharAt(column, char)
                styles[column] = style
            } else {
                text.append(char)
                styles += style
            }
            made = null
        }

        fun cut(from: Int, until: Int = text.length) {
            if (from >= text.length) return
            if (until >= text.length) {
                text.setLength(from)
                while (styles.size > from) styles.removeAt(styles.lastIndex)
            } else {
                for (at in from until until) {
                    text.setCharAt(at, ' ')
                    styles[at] = AnsiStyle.Plain
                }
            }
            made = null
        }

        fun line(): AnsiLine = made ?: run {
            val spans = ArrayList<AnsiSpan>()
            var start = 0
            for (at in 1..styles.size) {
                if (at < styles.size && styles[at] == styles[start]) continue
                if (styles[start] != AnsiStyle.Plain) spans += AnsiSpan(start, at, styles[start])
                start = at
            }
            AnsiLine(text.toString(), spans).also { made = it }
        }
    }

    private val rows = ArrayDeque<Row>().apply { add(Row()) }
    private var row = 0
    private var column = 0
    private var style = AnsiStyle.Plain

    /** The start of an escape sequence whose rest has not arrived. */
    private var held = ""

    /** Lines that were dropped to stay within the limit. */
    var dropped = 0
        private set

    fun clear() {
        rows.clear()
        rows += Row()
        row = 0
        column = 0
        style = AnsiStyle.Plain
        held = ""
        dropped = 0
    }

    fun append(chunk: String) {
        val text = if (held.isEmpty()) chunk else held + chunk
        held = ""
        var at = 0
        while (at < text.length) {
            val char = text[at]
            when {
                char == '\u001b' -> {
                    val end = sequence(text, at)
                    if (end == -1) {
                        // Longer than any real sequence, so it is not one.
                        if (text.length - at < 4_096) held = text.substring(at)
                        return
                    }
                    at = end
                    continue
                }
                char == '\n' -> newLine()
                char == '\r' -> column = 0
                char == '\b' -> if (column > 0) column--
                char == '\t' -> column += 8 - column % 8
                char < ' ' || char == '\u007f' -> Unit
                else -> rows[row].put(column++, char, style)
            }
            at++
        }
    }

    /** The lines so far. Those that did not change are the same objects as last time. */
    fun lines(): List<AnsiLine> {
        val end = if (rows.last().text.isEmpty()) rows.size - 1 else rows.size
        return List(end) { rows[it].line() }
    }

    private fun newLine() {
        row++
        column = 0
        if (row == rows.size) rows += Row()
        if (rows.size > maxLines) {
            rows.removeFirst()
            row--
            dropped++
        }
    }

    /** Where the sequence at [start] ends, or -1 when it is not complete. */
    private fun sequence(text: String, start: Int): Int {
        val kind = text.getOrNull(start + 1) ?: return -1
        if (kind == ']' || kind == 'P' || kind == '_' || kind == '^' || kind == 'X') {
            for (at in start + 2 until text.length) {
                if (text[at] == '\u0007') return at + 1
                if (text[at] == '\u001b') return if (at + 1 == text.length) -1 else if (text[at + 1] == '\\') at + 2 else at
            }
            return -1
        }
        if (kind != '[') {
            if (kind in ' '..'/') return if (start + 2 < text.length) start + 3 else -1
            return start + 2
        }
        for (at in start + 2 until text.length) {
            if (text[at] !in '@'..'~') continue
            control(text.substring(start + 2, at), text[at])
            return at + 1
        }
        return -1
    }

    private fun control(body: String, final: Char) {
        if (body.startsWith('?') || body.startsWith('>') || body.startsWith('=')) return
        val numbers = body.split(';', ':').map { it.toIntOrNull() ?: 0 }
        val count = numbers[0].coerceAtLeast(1)
        when (final) {
            'm' -> paint(numbers)
            'A' -> row = (row - count).coerceAtLeast(0)
            'B' -> down(count)
            'C' -> column = (column + count).coerceAtMost(4_000)
            'D' -> column = (column - count).coerceAtLeast(0)
            'E' -> { down(count); column = 0 }
            'F' -> { row = (row - count).coerceAtLeast(0); column = 0 }
            'G' -> column = (count - 1).coerceAtMost(4_000)
            'K' -> when (numbers[0]) {
                0 -> rows[row].cut(column)
                1 -> rows[row].cut(0, column + 1)
                2 -> rows[row].cut(0)
            }
            'J' -> when (numbers[0]) {
                0 -> {
                    rows[row].cut(column)
                    while (rows.size > row + 1) rows.removeLast()
                }
                // A program that redraws the whole screen starts over. What it drew before is gone in a terminal too.
                2, 3 -> { rows.clear(); rows += Row(); row = 0; column = 0 }
            }
        }
    }

    private fun down(count: Int) {
        row = (row + count).coerceAtMost(row + 200)
        while (row >= rows.size) rows += Row()
    }

    private fun paint(codes: List<Int>) {
        var at = 0
        while (at < codes.size) {
            when (val code = codes[at]) {
                0 -> style = AnsiStyle.Plain
                1 -> style = style.copy(bold = true)
                2 -> style = style.copy(dim = true)
                3 -> style = style.copy(italic = true)
                4 -> style = style.copy(underline = true)
                7 -> style = style.copy(inverse = true)
                9 -> style = style.copy(strike = true)
                21, 22 -> style = style.copy(bold = false, dim = false)
                23 -> style = style.copy(italic = false)
                24 -> style = style.copy(underline = false)
                27 -> style = style.copy(inverse = false)
                29 -> style = style.copy(strike = false)
                in 30..37 -> style = style.copy(color = code - 30)
                39 -> style = style.copy(color = null)
                in 40..47 -> style = style.copy(background = code - 40)
                49 -> style = style.copy(background = null)
                in 90..97 -> style = style.copy(color = code - 82)
                in 100..107 -> style = style.copy(background = code - 92)
                38, 48 -> {
                    val color = when (codes.getOrNull(at + 1)) {
                        5 -> codes.getOrNull(at + 2)?.takeIf { it in 0..255 }.also { at += 2 }
                        2 -> if (codes.size > at + 4) (0x1000000 or (codes[at + 2] and 255 shl 16) or (codes[at + 3] and 255 shl 8) or (codes[at + 4] and 255)).also { at += 4 } else null
                        else -> null
                    }
                    if (color != null) style = if (code == 38) style.copy(color = color) else style.copy(background = color)
                }
            }
            at++
        }
    }
}

/** The palette's fixed part: the 6 by 6 by 6 cube and the grays, as RRGGBB. Null for the 16 colors a theme decides. */
fun ansiCubeColor(index: Int): Int? = when (index) {
    in 16..231 -> {
        fun level(step: Int) = if (step == 0) 0 else 55 + step * 40
        val at = index - 16
        (level(at / 36) shl 16) or (level(at / 6 % 6) shl 8) or level(at % 6)
    }
    in 232..255 -> (8 + (index - 232) * 10).let { (it shl 16) or (it shl 8) or it }
    else -> null
}
