package dev.mako.vita.code.review

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.TextDirection as Direction
import dev.mako.vita.protocol.textDirection

class PickItem(val key: String, val name: String, val detail: String?, val on: Boolean, val leading: @Composable () -> Unit)

/** Sends what was picked. [says] tells what will change, and is empty while nothing would. */
internal class PickCommit(val name: String, val says: String, val sending: Sending, val run: () -> Unit)

/** What the picks change, one sentence for each way. */
internal fun changes(@StringRes add: Int, added: List<String>, @StringRes remove: Int, removed: List<String>): String =
    listOfNotNull(if (added.isEmpty()) null else say(add, sayList(added)), if (removed.isEmpty()) null else say(remove, sayList(removed))).joinToString(" ")

/** A searchable list of things to tick, with whatever has to be said about it above and below. */
@Composable
internal fun PickSheet(
    title: String,
    searchLabel: String,
    query: String,
    onQuery: (String) -> Unit,
    items: List<PickItem>,
    enabled: Boolean,
    waiting: Boolean,
    note: String?,
    empty: String,
    error: String? = null,
    footnote: String? = null,
    onRetry: () -> Unit = {},
    /** What is picked here is seen by others, so it is sent by a button of its own and by nothing else. */
    commit: PickCommit? = null,
    /** Picks on a local draft are kept as they are made. */
    onDone: (() -> Unit)? = null,
    onToggle: (PickItem) -> Unit,
) = SheetBody(title) {
    TextBox(query, onQuery, searchLabel, leading = Icons.Search)
    if (note != null) Text(note, Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp), color = Vita.colors.muted)
    LazyColumn(Modifier.weight(1f, fill = false).padding(top = if (error == null) 8.dp else 0.dp)) {
        if (error != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(error, Vita.type.small, Modifier.weight(1f).padding(start = 4.dp, top = 12.dp, bottom = 12.dp), color = Vita.colors.rose)
                QuietAction(say(R.string.review_try_again), onClick = onRetry)
            }
        }
        items(items, key = { it.key }) { item ->
            Row(
                Modifier.fillMaxWidth().cardRow(4.dp).then(if (enabled) Modifier.touchRow(inset = 0.dp) { onToggle(item) } else Modifier).heightIn(min = 52.dp).padding(start = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item.leading()
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(item.name, Vita.type.body, color = if (enabled) Vita.colors.ink else Vita.colors.muted, maxLines = 1)
                    if (!item.detail.isNullOrBlank()) {
                        // Most of the words decide, so an English name at the start does not turn an Arabic sentence.
                        val direction = when (remember(item.detail) { textDirection(item.detail) }) { Direction.Rtl -> TextDirection.Rtl; Direction.Ltr -> TextDirection.Ltr; null -> TextDirection.Unspecified }
                        Text(item.detail, Vita.type.small.copy(textDirection = direction), Modifier.fillMaxWidth(), color = Vita.colors.muted, maxLines = 2)
                    }
                }
                Tick(item.on, item.name)
            }
        }
        if (items.isEmpty() && error == null) item { Text(if (waiting) say(R.string.review_loading) else empty, Vita.type.body, Modifier.padding(4.dp, 16.dp), color = Vita.colors.muted) }
        if (footnote != null) item { Text(footnote, Vita.type.small, Modifier.padding(4.dp, 12.dp), color = Vita.colors.muted) }
    }
    if (commit != null && enabled) {
        // The room for the sentence is always there, so that the first pick moves nothing.
        Text(commit.sending.problem ?: commit.says, Vita.type.small, Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = if (commit.sending.problem != null) Vita.colors.rose else Vita.colors.muted, maxLines = 3)
        Button(if (commit.sending.busy) say(R.string.review_saving) else commit.name, Modifier.fillMaxWidth().padding(top = 12.dp), enabled = commit.says.isNotEmpty() && !commit.sending.busy, onClick = commit.run)
    }
    if (onDone != null) Button(say(R.string.review_done), Modifier.fillMaxWidth().padding(top = 12.dp), onClick = onDone)
}
