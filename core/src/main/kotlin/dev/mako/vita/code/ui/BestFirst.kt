package dev.mako.vita.code.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember

/**
 * Lets [list] begin at its first row whenever something else is [asked], since the best match stands there. A list goes by
 * its keys and would follow the row that was first before, wherever that is among the new ones. [rows] that come
 * later for the same question leave a list alone that somebody has scrolled.
 */
@Composable
fun BestFirst(list: LazyListState, asked: Any, rows: List<Any>) {
    val before = remember(list) { arrayOf(asked, rows) }
    // Before the new rows are measured.
    SideEffect {
        if (before[0] != asked || before[1] != rows && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) list.requestScrollToItem(0)
        before[0] = asked
        before[1] = rows
    }
}
