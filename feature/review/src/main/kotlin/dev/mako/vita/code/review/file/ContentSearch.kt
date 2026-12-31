package dev.mako.vita.code.review.file

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.PathText
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Tick
import dev.mako.vita.code.review.placeOf
import dev.mako.vita.code.review.rememberSpot
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.spot
import dev.mako.vita.code.ui.Chip
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.listCard
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.review.ContentMatch
import dev.mako.vita.protocol.review.ContentMatches
import dev.mako.vita.protocol.review.excerpt

@Composable
internal fun SearchOptions(options: ContentOptions, change: (ContentOptions) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        @Composable fun option(label: Int, on: Boolean, toggle: () -> Unit) {
            Chip(say(label), Modifier.semantics { selected = on }, selected = on, onClick = toggle)
        }
        option(R.string.review_case_sensitive, options.caseSensitive) { change(options.copy(caseSensitive = !options.caseSensitive)) }
        option(R.string.review_whole_word, options.wholeWord) { change(options.copy(wholeWord = !options.wholeWord)) }
        option(R.string.review_regex, options.useRegex) { change(options.copy(useRegex = !options.useRegex)) }
    }
}

/** The lines that have the words, under the name of the file they stand in. A touch opens the file at that line. */
@Composable
internal fun ContentHits(
    found: ContentMatches,
    picks: Set<ContentMatch>? = null,
    onPick: ((ContentMatch) -> Unit)? = null,
    onOpen: (ContentMatch, Rect) -> Unit,
) {
    val files = remember(found) { found.matches.groupBy { it.path }.toList() }
    val list = rememberLazyListState()
    LazyColumn(Modifier.fillMaxSize().edgeFade(Vita.colors.ground, top = 16.dp, bottom = 24.dp) { if (list.canScrollBackward) 1f else 0f }, list, PaddingValues(bottom = 48.dp)) {
        files.forEachIndexed { at, (path, matches) ->
            item(key = "file:$path", contentType = "file") {
                Row(
                    Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = if (at == 0) 4.dp else 18.dp, bottom = 8.dp).semantics(mergeDescendants = true) { heading() },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(fileIcon(path.substringAfterLast('/')), size = 16.dp, color = Vita.colors.faint)
                    PathText(path, Modifier.weight(1f), Vita.type.label, Vita.colors.ink)
                }
            }
            itemsIndexed(matches, key = { index, _ -> "line:$path:$index" }, contentType = { _, _ -> "line" }) { index, match ->
                val spot = rememberSpot()
                val part = remember(match) { match.excerpt() }
                val ink = Vita.colors.accent
                val words = remember(part, ink) {
                    buildAnnotatedString {
                        append(part.text)
                        part.ranges.forEach { addStyle(SpanStyle(color = ink, fontWeight = FontWeight.Bold), it.start, it.end) }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().listCard(placeOf(index, matches.size), 24.dp).spot(spot)
                        .semantics { if (picks != null) selected = match in picks }
                        .touchRow(onLongPress = if (picks == null && onPick != null) ({ onPick(match) }) else null) {
                            if (picks != null) onPick?.invoke(match) else onOpen(match, spot.bounds)
                        }.heightIn(min = 48.dp).padding(start = if (picks == null) 24.dp else 12.dp, end = 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(if (picks == null) 14.dp else 8.dp),
                ) {
                    if (picks != null) Tick(match in picks, "", Modifier.clearAndSetSemantics { })
                    Text("${match.lineNumber}", Vita.type.code, Modifier.widthIn(min = 28.dp).padding(top = 14.dp), color = Vita.colors.faint)
                    BasicText(words, Modifier.weight(1f).padding(vertical = 14.dp), Vita.type.code.copy(color = Vita.colors.ink), maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (found.truncated) item(key = "cut") { Text(say(R.string.review_matches_cut), Vita.type.small, Modifier.padding(24.dp, 12.dp), color = Vita.colors.muted) }
    }
}
