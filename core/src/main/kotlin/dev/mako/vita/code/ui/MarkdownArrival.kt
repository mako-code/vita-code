package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextLayoutResult
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext

/**
 * Lets words that have just arrived come up out of the ground. The text itself is laid out and drawn
 * at once. Only a veil in the ground's color over the new words fades, and only drawing knows of it.
 */
internal class Arrival(previous: String? = null) {
    private class Piece(val start: Int, val end: Int) {
        /** The frame it was first drawn in. */
        var at = Unseen

        /** Range in the current layout's rectangles. Older pieces can finish between draws. */
        var first = 0
        var limit = 0
    }

    private val pieces = ArrayDeque<Piece>()
    private var rectangles: ArrayList<Rect>? = null
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var text: String? = previous
    private var now by mutableLongStateOf(0L)
    private var still = false

    /** Takes note of a new layout. Words beyond those of the last one are new while [live]. */
    fun laidOut(next: String, live: Boolean) {
        // A width or font change can reflow the very same text.
        rectangles = null
        val before = text
        text = next
        if (still || before == next) return
        val kept = when {
            before == null -> 0
            next.startsWith(before) -> before.length
            else -> before.commonPrefixWith(next).length
        }
        // A Markdown prefix can be rewritten, for example when a link closes.
        while (pieces.isNotEmpty() && pieces.last().end > kept) pieces.removeLast()
        if (!live || kept >= next.length) return
        forEachReveal(next, kept) { start, end -> pieces += Piece(start, end) }
        wake.trySend(Unit)
    }

    suspend fun run() {
        still = (currentCoroutineContext()[MotionDurationScale]?.scaleFactor ?: 1f) == 0f
        if (still) {
            pieces.clear()
            rectangles = null
            now++
        }
        for (signal in wake) {
            while (pieces.isNotEmpty()) {
                withFrameNanos { time ->
                    if (pieces.lastOrNull()?.at == Unseen) {
                        var earliest = time
                        for (piece in pieces) {
                            if (piece.at == Unseen) piece.at = minOf(earliest, time + MaxLead)
                            earliest = maxOf(time, piece.at + Step)
                        }
                    }
                    now = time
                }
                while (pieces.isNotEmpty() && now - pieces.first().at > Length) pieces.removeFirst()
            }
            rectangles = null
        }
    }

    fun DrawScope.veil(layout: TextLayoutResult, ground: Color) {
        // Reading the time here is what makes the next frame draw again.
        val time = now
        if (pieces.isEmpty()) return
        // Only opacity changes between layouts. Resolving both ends of a word in
        // Android's text layout can involve measuring a whole bidirectional run.
        val boxes = rectangles ?: ArrayList<Rect>(pieces.size).also { result ->
            for (piece in pieces) {
                piece.first = result.size
                layout.boxes(piece.start, piece.end) { result.add(it) }
                piece.limit = result.size
            }
            rectangles = result
        }
        for (piece in pieces) {
            val left = if (piece.at == Unseen) 1f else 1f - ((time - piece.at).toFloat() / Length).coerceIn(0f, 1f)
            if (left <= 0f) continue
            for (index in piece.first until piece.limit) {
                val box = boxes[index]
                drawRect(ground, Offset(box.left - 1f, box.top), box.size.copy(width = box.width + 2f), alpha = left)
            }
        }
    }

    private companion object {
        const val Step = 32_000_000L
        const val MaxLead = 384_000_000L
        const val Length = 142_000_000L
        const val Unseen = Long.MIN_VALUE
    }
}

/** Reveal in reading order without repeatedly parsing or laying out prefixes.
 * Cap the work for a large paste. Keep surrogate pairs together even without spaces. */
internal inline fun forEachReveal(text: String, from: Int, add: (Int, Int) -> Unit) {
    var start = from
    val minimum = ((text.length - from + 12) / 13).coerceAtLeast(1)
    while (start < text.length) {
        var end = (start + minimum).coerceAtMost(text.length)
        val limit = minOf(text.length, end + 12)
        while (end < limit && !text[end - 1].isWhitespace() && text[end - 1].code < 0x2e80) end++
        if (end < text.length && text[end].isLowSurrogate()) end++
        while (end < text.length && text[end].isWhitespace()) end++
        add(start, end)
        start = end
    }
}

/** Null until the text has been [live], so that finished texts carry nothing extra. */
@Composable
internal fun rememberArrival(live: Boolean, previous: () -> String?): Arrival? {
    val kept = remember { arrayOfNulls<Arrival>(1) }
    if (live && kept[0] == null) kept[0] = Arrival(androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation(previous))
    val arrival = kept[0] ?: return null
    LaunchedEffect(arrival) { arrival.run() }
    return arrival
}
