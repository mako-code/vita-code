package dev.mako.vita.code.live.terminal

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.IntBuffer

/** One line of a terminal. Never changes, so whatever was drawn for it stays right. */
internal class TerminalRow(val cols: Int, private val cells: IntArray, private val clusters: Array<String?>?, val wraps: Boolean) {
    /** The character of a cell, 0 when it is empty, or -1 when [cluster] has it. */
    fun char(x: Int): Int = cells[x * CellWords].let { if (it < 0) -1 else it }
    fun cluster(x: Int): String? = clusters?.get(x)
    fun foreground(x: Int): Int = cells[x * CellWords + 1]

    /** 0 is the terminal's own background. */
    fun background(x: Int): Int = cells[x * CellWords + 2]
    fun flags(x: Int): Int = cells[x * CellWords + 3]
    fun underline(x: Int): Int = flags(x) ushr UnderlineShift and 7
    fun underlineColor(x: Int): Int = cells[x * CellWords + 4]

    fun blank(x: Int): Boolean = cells[x * CellWords].let { it == 0 || it == ' '.code } && background(x) == 0

    /** The text up to its last letter. */
    val text: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildString(cols) {
            for (x in 0 until cols) if (flags(x) and Skip == 0) appendCell(x)
            setLength(trimEnd().length)
        }
    }

    private fun StringBuilder.appendCell(x: Int) {
        val code = char(x)
        when {
            code < 0 -> append(cluster(x))
            code == 0 -> append(' ')
            else -> appendCodePoint(code)
        }
    }

    val blank: Boolean by lazy(LazyThreadSafetyMode.PUBLICATION) { (0 until cols).all(::blank) }

    companion object {
        const val CellWords = 5
        const val Bold = 1
        const val Italic = 2
        const val Strike = 4
        const val Overline = 8
        const val Wide = 16
        const val Link = 32
        const val Hidden = 64
        const val Skip = 128
        const val UnderlineShift = 12
    }
}

internal enum class CursorShape { Bar, Block, Underline, Hollow }

/** Everything a screen shows at one moment. Row 0 is the first visible one, and a few more lie above and below. */
internal class TerminalFrame(
    val cols: Int,
    val rows: Int,
    val firstRow: Int,
    val lines: Array<TerminalRow>,
    val cursorX: Int,
    val cursorY: Int,
    val cursorVisible: Boolean,
    val cursorBlinks: Boolean,
    val cursorShape: CursorShape,
    val foreground: Int,
    val background: Int,
    val cursorColor: Int,
    val rowsAbove: Int,
    val rowsBelow: Int,
    private val modes: Int,
    val selection: Selection?,
    /** How many rows up the view had been moved when this was taken. */
    val scrolled: Int,
    /** Goes up when the view jumped, so earlier scrolling no longer counts. */
    val jump: Int,
) {
    /** Both ends are inside the selection, and rows count from the first visible one. */
    data class Selection(val startX: Int, val startY: Int, val endX: Int, val endY: Int)

    val alternate: Boolean get() = modes and 2 != 0
    val followsMouse: Boolean get() = modes and 4 != 0
    val scrollsWithArrows: Boolean get() = modes and 8 != 0
    val atEnd: Boolean get() = modes and 32 != 0

    fun row(y: Int): TerminalRow? = lines.getOrNull(y - firstRow)

    /** The number of rows from the first to the last with anything in it, the cursor's included. */
    val usedRows: Int by lazy(LazyThreadSafetyMode.PUBLICATION) {
        maxOf((rows - 1 downTo 0).firstOrNull { row(it)?.blank == false } ?: -1, cursorY) + 1
    }

    fun visibleText(): String = (0 until rows).joinToString("\n") { row(it)?.text.orEmpty() }.trimEnd('\n')
}

/** Turns what the emulator writes into frames, and keeps rows that did not change. */
internal class TerminalFrameReader(private val handle: Long) {
    private var bytes: ByteBuffer = allocate(64 * 1024)
    private var words: IntBuffer = bytes.asIntBuffer()
    private var known = HashMap<Long, TerminalRow>()

    private fun allocate(words: Int) = ByteBuffer.allocateDirect(words * 4).order(ByteOrder.nativeOrder())

    fun read(scrolled: Int, jump: Int): TerminalFrame? {
        var used = Ghostty.frame(handle, bytes)
        if (used < 0) {
            bytes = allocate(-used + -used / 4)
            words = bytes.asIntBuffer()
            used = Ghostty.frame(handle, bytes)
        }
        if (used <= 0) return null
        val cols = words[Cols]
        val count = words[RowCount]
        val cellsAt = HeaderWords + count * RowWords
        val next = HashMap<Long, TerminalRow>(count * 2)
        val lines = Array(count) { index ->
            val at = HeaderWords + index * RowWords
            val hash = (words[at].toLong() and 0xffffffffL) or (words[at + 1].toLong() shl 32)
            next.getOrPut(hash) { known[hash] ?: row(cellsAt + index * cols * TerminalRow.CellWords, cols, words[at + 2] and 1 != 0) }
        }
        known = next
        val cursor = words[CursorFlags]
        return TerminalFrame(
            cols = cols, rows = words[Rows], firstRow = words[FirstRow], lines = lines,
            cursorX = words[CursorX], cursorY = words[CursorY],
            cursorVisible = cursor and 1 != 0, cursorBlinks = cursor and 2 != 0,
            cursorShape = CursorShape.entries.getOrElse(words[CursorStyle]) { CursorShape.Block },
            foreground = words[Foreground], background = words[Background], cursorColor = words[CursorColor],
            rowsAbove = words[RowsAbove], rowsBelow = words[RowsBelow], modes = words[Modes],
            selection = if (words[Selected] == 0) null
            else TerminalFrame.Selection(words[SelectStartX], words[SelectStartY], words[SelectEndX], words[SelectEndY]),
            scrolled = scrolled, jump = jump,
        )
    }

    private fun row(at: Int, cols: Int, wraps: Boolean): TerminalRow {
        val cells = IntArray(cols * TerminalRow.CellWords)
        words.position(at)
        words.get(cells)
        words.position(0)
        var clusters: Array<String?>? = null
        for (x in 0 until cols) {
            val offset = -cells[x * TerminalRow.CellWords]
            if (offset <= 0) continue
            val points = IntArray(words[offset]) { words[offset + 1 + it] }
            val all = clusters ?: arrayOfNulls<String>(cols).also { clusters = it }
            all[x] = String(points, 0, points.size)
        }
        return TerminalRow(cols, cells, clusters, wraps)
    }

    private companion object {
        // The same order as in terminal.cpp.
        const val Cols = 0
        const val Rows = 1
        const val RowCount = 2
        const val FirstRow = 3
        const val CursorX = 4
        const val CursorY = 5
        const val CursorFlags = 6
        const val CursorStyle = 7
        const val Foreground = 8
        const val Background = 9
        const val CursorColor = 10
        const val RowsAbove = 11
        const val RowsBelow = 12
        const val Modes = 13
        const val Selected = 14
        const val SelectStartX = 15
        const val SelectStartY = 16
        const val SelectEndX = 17
        const val SelectEndY = 18
        const val HeaderWords = 19
        const val RowWords = 3
    }
}

/** An address in the text of a terminal, with the cells it covers. */
internal data class TerminalLink(val url: String, val y: Int, val fromX: Int, val toX: Int)

private val address = Regex("(?:https?://|www\\.|localhost:\\d|127\\.0\\.0\\.1:\\d|0\\.0\\.0\\.0:\\d)[^\\s\"'<>`│┃|]*", RegexOption.IGNORE_CASE)

/** Finds the address under a cell, also when the line it is in was wrapped. */
internal fun TerminalFrame.linkAt(x: Int, y: Int): TerminalLink? {
    var top = y
    while (row(top - 1)?.wraps == true) top--
    val text = StringBuilder()
    val cells = ArrayList<Pair<Int, Int>>()
    var line = top
    while (true) {
        val row = row(line) ?: break
        for (column in 0 until row.cols) {
            if (row.flags(column) and TerminalRow.Skip != 0) continue
            val code = row.char(column)
            val before = text.length
            if (code > 0) text.appendCodePoint(code) else if (code < 0) text.append(row.cluster(column)) else text.append(' ')
            repeat(text.length - before) { cells += column to line }
        }
        if (!row.wraps) break
        line++
    }
    val at = cells.indexOfFirst { it.second == y && it.first >= x }.takeIf { it >= 0 && cells[it].first == x } ?: return null
    val match = address.findAll(text).firstOrNull { at in it.range } ?: return null
    val url = trimAddress(match.value)
    val end = match.range.first + url.length - 1
    if (at > end) return null
    val onRow = (match.range.first..end).filter { cells[it].second == y }
    val whole = if (url.startsWith("http", ignoreCase = true)) url else if (url.startsWith("www.", ignoreCase = true)) "https://$url" else "http://$url"
    return TerminalLink(whole, y, cells[onRow.first()].first, cells[onRow.last()].first)
}

/** Leaves out punctuation that belongs to the sentence around an address, but keeps brackets that belong to it. */
private fun trimAddress(text: String): String {
    var end = text.length
    while (end > 0) {
        val last = text[end - 1]
        val open = when (last) { ')' -> '('; ']' -> '['; '}' -> '{'; else -> null }
        val inside = text.substring(0, end)
        if (last in ".,;:!?" || (open != null && inside.count { it == last } > inside.count { it == open })) end-- else break
    }
    return text.substring(0, end)
}
