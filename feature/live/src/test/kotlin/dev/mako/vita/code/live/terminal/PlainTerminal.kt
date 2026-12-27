package dev.mako.vita.code.live.terminal

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/** Plays the emulator, which is not built for this computer: plain lines that can be scrolled and selected, and nothing else. */
@Implements(Ghostty::class, isInAndroidSdk = false)
internal class PlainTerminal {
    companion object {
        private const val Overscan = 12
        private var cols = 80
        private var rows = 24
        private var up = 0
        private val lines = ArrayList<String>()

        /** Two ends as row and column, both inside. The rows count from the first line there is. */
        private var selection: Pair<Pair<Int, Int>, Pair<Int, Int>>? = null

        /** Where words were asked for, as column and visible row. */
        @Volatile var asked = emptyList<Pair<Int, Int>>()

        private fun top() = (lines.size - rows).coerceAtLeast(0) - up

        @JvmStatic @Implementation fun __staticInitializer__() = Unit

        @JvmStatic @Implementation fun create(cols: Int, rows: Int): Long {
            this.cols = cols
            this.rows = rows
            up = 0
            lines.clear()
            lines += ""
            selection = null
            asked = emptyList()
            return 1
        }

        @JvmStatic @Implementation fun destroy(handle: Long) = Unit
        @JvmStatic @Implementation fun theme(handle: Long, foreground: Int, background: Int, cursor: Int, palette: IntArray, dark: Boolean) = Unit

        @JvmStatic @Implementation fun feed(handle: Long, data: ByteArray, from: Int, length: Int): ByteArray? {
            val before = lines.size
            String(data, from, length).split("\r\n").forEachIndexed { index, part -> if (index == 0) lines[lines.size - 1] += part else lines += part }
            if (up > 0) up += lines.size - before
            return null
        }

        @JvmStatic @Implementation fun resize(handle: Long, cols: Int, rows: Int, cellWidth: Int, cellHeight: Int): ByteArray? {
            this.cols = cols
            this.rows = rows
            // At the top of the history more rows show more of what follows.
            up = up.coerceAtMost((lines.size - rows).coerceAtLeast(0))
            return null
        }

        @JvmStatic @Implementation fun reset(handle: Long) {
            lines.clear()
            lines += ""
            up = 0
            selection = null
        }

        @JvmStatic @Implementation fun scroll(handle: Long, rows: Int): Int {
            val before = up
            up = (up - rows).coerceIn(0, (lines.size - this.rows).coerceAtLeast(0))
            return before - up
        }

        @JvmStatic @Implementation fun scrollToEnd(handle: Long) { up = 0 }
        @JvmStatic @Implementation fun held(handle: Long) = false
        @JvmStatic @Implementation fun wantsPasteMarkers(handle: Long) = false

        @JvmStatic @Implementation fun frame(handle: Long, target: ByteBuffer): Int {
            val top = top()
            val above = minOf(Overscan, top)
            val below = minOf(Overscan, (lines.size - top - rows).coerceAtLeast(0))
            val count = rows + above + below
            val words = IntArray(19 + count * 3 + count * cols * 5)
            if (target.capacity() / 4 < words.size) return -words.size
            val chosen = selection
            val head = intArrayOf(
                cols, rows, count, -above, -1, -1, 0, 0, -1, 0xFF000000.toInt(), -1, top, (lines.size - top - rows).coerceAtLeast(0), if (up == 0) 32 else 0,
                if (chosen == null) 0 else 1, chosen?.first?.second ?: 0, (chosen?.first?.first ?: 0) - top, chosen?.second?.second ?: 0, (chosen?.second?.first ?: 0) - top,
            )
            head.copyInto(words)
            for (index in 0 until count) {
                val line = lines.getOrNull(top - above + index).orEmpty()
                words[19 + index * 3] = line.hashCode()
                words[19 + index * 3 + 1] = line.length
                for (x in 0 until minOf(cols, line.length)) {
                    words[19 + count * 3 + (index * cols + x) * 5] = line[x].code
                    words[19 + count * 3 + (index * cols + x) * 5 + 1] = -1
                }
            }
            target.duplicate().order(ByteOrder.nativeOrder()).asIntBuffer().put(words)
            return words.size
        }

        @JvmStatic @Implementation fun selectWord(handle: Long, x: Int, y: Int): Boolean {
            asked = asked + (x to y)
            val row = top() + y
            val line = lines.getOrNull(row).orEmpty()
            if (x !in line.indices || line[x] == ' ') return false
            selection = (row to line.lastIndexOf(' ', x) + 1) to (row to (line.indexOf(' ', x).takeIf { it > 0 } ?: line.length) - 1)
            return true
        }

        @JvmStatic @Implementation fun holdHandle(handle: Long, start: Boolean) = false
        @JvmStatic @Implementation fun extendTo(handle: Long, x: Int, y: Int) = false

        @JvmStatic @Implementation fun selectAll(handle: Long): Boolean {
            selection = (0 to 0) to (lines.size - 1 to lines.last().length - 1)
            return true
        }

        @JvmStatic @Implementation fun clearSelection(handle: Long) { selection = null }

        @JvmStatic @Implementation fun selectedText(handle: Long): ByteArray? {
            val (start, end) = selection ?: return null
            return (start.first..end.first).joinToString("\n") { row ->
                lines[row].substring(if (row == start.first) start.second else 0, if (row == end.first) end.second + 1 else lines[row].length)
            }.toByteArray()
        }

        @JvmStatic @Implementation fun linkAt(handle: Long, x: Int, y: Int): ByteArray? = null
        @JvmStatic @Implementation fun mouse(handle: Long, button: Int, release: Boolean, x: Int, y: Int): ByteArray? = null
    }
}
