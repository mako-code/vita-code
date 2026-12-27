package dev.mako.vita.code.thread

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** No sooner than this one question gives way to the next. Nobody could read them quicker. */
private const val Calm = 400L

/** So much of a row has to be left at the upper edge to be what somebody reads there. */
private val Reads = 20.dp

/** What the user had asked, and the [line] of the chat where it stands. */
internal data class Asked(val words: String, val line: String)

/**
 * What the user had asked, for the text at the top of the screen, while somebody reads further up. Null at the end of the
 * chat, while the question itself can still be seen there, and where it is not loaded. Only the rows on the screen are looked at, so it costs a scroll nothing.
 */
@Composable
internal fun rememberAsked(view: State<FeedView>, scroll: FeedScroll): State<Asked?> {
    val shown = remember(scroll) { mutableStateOf<Asked?>(null) }
    val least = with(LocalDensity.current) { Reads.toPx() }
    LaunchedEffect(view, scroll, least) {
        var last = 0L
        snapshotFlow { if (scroll.offersEnd) scroll.readAt(least)?.let(view.value::indexOf)?.let(view.value::askedBefore) else null }.collectLatest { line ->
            delay(last + Calm - SystemClock.uptimeMillis())
            val asked = line?.asked()?.let { Asked(it, line.key) }
            if (asked == shown.value) return@collectLatest
            last = SystemClock.uptimeMillis()
            shown.value = asked
        }
    }
    return shown
}

/** The key of the row at the upper edge of which at least [least] pixels can be seen. */
private fun FeedScroll.readAt(least: Float): String? {
    val rows = list.layoutInfo.visibleItemsInfo
    for (index in rows.indices) rows[index].let { if (it.offset + it.size > least) return it.key as? String }
    return null
}

/** On one line. More than this is never seen. Null for a message of files alone. */
internal fun Line.asked(): String? = (if (this is Line.Sent) words.joinToString(" ") { it.plainText } else (this as? Line.Turn)?.turn?.asked.orEmpty()).take(400).split(' ', '\n', '\t').filter { it.isNotEmpty() }.joinToString(" ").take(160).ifEmpty { null }
