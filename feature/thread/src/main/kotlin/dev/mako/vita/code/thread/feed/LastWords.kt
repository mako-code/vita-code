package dev.mako.vita.code.thread

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.dock.Beside
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.beside

/** Below the last line of a conversation, above the bar. */
internal val FeedEnd = 24.dp

/** Tells the bar how far the last words of the conversation reach, for whoever stands beside them. There is one for the last row only. */
@Stable
internal class LastWords(private val beside: Beside) {
    private var box = Rect.Zero
    private var text: TextLayoutResult? = null
    private var row = 0f
    private var covered = false
    private val starts = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE)

    /** The room the words have in their row. */
    fun within(place: LayoutCoordinates) {
        if (!place.isAttached) return
        box = place.boundsInWindow(clipBounds = false)
        tell()
    }

    /** A row that holds nothing but one line of words, and so is free beside them from top to bottom. */
    fun row(high: Float) {
        row = high
        tell()
    }

    /** Something stands below the words in the same row and has the place beside them. */
    fun below(stands: Boolean) {
        covered = stands
        if (stands) beside.closed() else tell()
    }

    fun read(words: TextLayoutResult) {
        text = words
        tell()
    }

    private fun tell() {
        val words = text ?: return
        if (covered || box.isEmpty || words.lineCount == 0) return
        val last = words.lineCount - 1
        val ltr = words.getParagraphDirection(words.getLineStart(last)) == ResolvedTextDirection.Ltr
        beside.from = if (ltr) box.left + words.getLineRight(last) else box.left
        beside.to = if (ltr) box.right else box.left + words.getLineLeft(last)
        val line = words.getLineBottom(last) - words.getLineTop(last)
        beside.line = if (last == 0) maxOf(line, row) else line
    }

    /** One of the two things at the end of the row, which leave free what is before them. */
    fun starts(which: Int, place: LayoutCoordinates) {
        if (!place.isAttached) return
        val at = place.boundsInWindow(clipBounds = false)
        if (which == 0) beside.line = at.height
        starts[which] = at.left
        beside.from = 0f
        beside.to = starts.min()
    }
}

internal fun Modifier.within(last: LastWords?): Modifier = if (last == null) this else onGloballyPositioned(last::within)

internal fun Modifier.lastRow(last: LastWords?): Modifier = if (last == null) this else onSizeChanged { last.row(it.height.toFloat()) }

/** On what may stand below the words. The space around it alone does not count. */
internal fun Modifier.belowLast(last: LastWords?): Modifier = if (last == null) this else onSizeChanged { last.below(it.height > 0) }

internal fun Modifier.startsLast(last: LastWords?, which: Int): Modifier = if (last == null) this else onGloballyPositioned { last.starts(which, it) }

internal val LocalLastWords = compositionLocalOf<LastWords?> { null }

/** The last words of a list whose last line is [last], and what is free below them all the time that somebody asks. */
@Composable
internal fun rememberLastWords(scroll: FeedScroll, last: String?): LastWords? {
    val beside = LocalDockHeight.current.beside ?: return null
    val end = with(LocalDensity.current) { FeedEnd.toPx() }
    LaunchedEffect(beside, scroll, end) {
        snapshotFlow { if (!beside.wants || scroll.beyond == Int.MAX_VALUE) -1f else end - scroll.beyond }.collect { beside.gap = it }
    }
    DisposableEffect(beside) { onDispose { beside.gap = Float.NaN } }
    // A row that says nothing about itself reaches from one side to the other.
    remember(beside, last) { beside.closed() }
    val words = remember(beside, last) { LastWords(beside) }
    return words.takeIf { beside.wants }
}
