package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.MarkExcerpts
import dev.mako.vita.code.data.MarkWords
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.plainWords
import dev.mako.vita.protocol.replaceReferences

// Keep only identifiers here. Excerpts come from the currently accessible conversation, or from [MarkExcerpts].
// Length-prefix the computer so that opaque identifiers containing separators cannot collide.
private fun ThreadHost.bookmarks() = pref("marks:${environmentId.length}:$environmentId:$threadId", emptyList<String>())

private fun ThreadHost.markKey(id: String) = "${threadId.length}:$threadId:$id"

/** Takes over [changed], where null forgets one. */
private fun ThreadHost.keepWords(changed: Map<String, MarkWords?>) =
    graph.marks.keep(connection.saved.pairing, changed.mapKeys { markKey(it.key) }, reads = connection.scopes.value.canReadChats())

private fun FeedModel.markWordsOf(id: String): MarkWords? {
    val words = markdownOf(id)?.let(::excerptOf)?.ifBlank { null } ?: return null
    val turn = view.value.turns.find { id in it.messages }
    return MarkWords(shortened(words), turn?.id, turn?.asked?.takeIf { turn.prompt?.id != id }?.let(::shortened))
}

private fun shortened(words: String) = words.take(letterEnd(words, Kept)).trim()

/** Marks by the turn they are in, in the order the turns were marked last. What was asked comes before what was answered. */
internal fun marksByTurn(ids: List<String>, turnOf: (String) -> String?, isRequest: (String) -> Boolean): List<List<String>> =
    ids.groupBy { turnOf(it) ?: "mark:$it" }.values.map { group -> group.sortedByDescending(isRequest) }

/** So much of a message is read for its excerpt, and so much of that is shown. */
private const val Glance = 600
private const val Excerpt = 240

/** So much of it stays on this phone. */
private const val Kept = 120

/** The beginning of a message as plain words. What a chip is made of can be long, so chips give way to their names before anything is cut. */
internal fun excerptOf(markdown: String): String {
    val words = replaceReferences(markdown) { it.label }
    val plain = plainWords(words.take(letterEnd(words, Glance))).orEmpty()
    return plain.take(letterEnd(plain, Excerpt)).trim()
}

internal fun ThreadHost.bookmarkAct(id: String): Act {
    val key = bookmarks()
    val marked = id in graph.prefs[key]
    return Act(say(if (marked) R.string.thread_unmark else R.string.thread_mark),
        icon = if (marked) Icons.Unpin else Icons.Pin) {
        val others = graph.prefs[key] - id
        graph.prefs[key] = if (marked) others else listOf(id) + others
        val words = if (marked) null else requestMap?.model?.markWordsOf(id)
        if (marked || words != null) keepWords(mapOf(id to words))
    }
}

internal fun ThreadHost.bookmarksAct(): Act? {
    val map = requestMap ?: return null
    val key = bookmarks()
    val count = graph.prefs[key].size
    if (count == 0) return null
    return Act(say(R.string.thread_bookmarks), count.toString(), Icons.Pin) {
        navigator.sheet { close ->
            val ids by graph.prefs.state(key)
            val view by map.model.view.collectAsStateWithLifecycle()
            // A new word changes no excerpt. Only messages that come or go do.
            val messages = remember(view) { view.turns.sumOf { it.messages.size } to view.arrived.size }
            val scopes by connection.scopes.collectAsStateWithLifecycle()
            val all by graph.prefs.state(MarkExcerpts.All)
            val reads = scopes.canReadChats()
            val saved = all[connection.saved.pairing].orEmpty()
            val live = remember(ids, messages, view.loaded) { ids.associateWith { map.model.markdownOf(it)?.let(::excerptOf) } }
            // Marks from before excerpts were kept get theirs once they are loaded.
            LaunchedEffect(ids, messages, view.loaded) {
                keepWords(ids.mapNotNull { id -> map.model.markWordsOf(id)?.let { id to it } }.toMap())
            }
            val turns = remember(ids, messages) { ids.associateWith { id -> view.turns.find { id in it.messages } } }
            fun kept(id: String) = if (reads) saved[markKey(id)] else null
            val groups = marksByTurn(ids, { turns[it]?.id ?: kept(it)?.turn }, { turns[it]?.prompt?.id == it || turns[it] == null && kept(it)?.let { mark -> mark.asked == null } == true })
            SheetBody(say(R.string.thread_bookmarks)) {
                LazyColumn(Modifier.fillMaxWidth()) {
                    groups.forEachIndexed { at, group ->
                        val turn = turns[group.first()]
                        // The request says itself where it belongs.
                        val asked = if (turn != null) turn.asked.takeIf { turn.prompt?.id !in group } else kept(group.first())?.asked
                        if (asked != null) item(key = "turn:${group.first()}", contentType = "turn") {
                            Text(asked, Vita.type.small, Modifier.padding(start = 16.dp, end = 16.dp, top = if (at == 0) 0.dp else 14.dp).semantics { heading() }, color = Vita.colors.muted, maxLines = 1)
                        } else if (at > 0) item(key = "room:${group.first()}", contentType = "room") { Spacer(Modifier.height(8.dp)) }
                        items(group, key = { it }, contentType = { "mark" }) { id ->
                            val words = live[id]
                            val label = when {
                                words == null -> kept(id)?.words ?: say(R.string.thread_bookmark_older, ids.size - ids.indexOf(id))
                                words.isBlank() -> say(R.string.thread_files)
                                else -> words
                            }
                            Row(Modifier.fillMaxWidth().padding(start = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, Vita.type.body, Modifier.weight(1f).touchRow {
                                    close()
                                    map.visitBookmark(id, words != null)
                                }.padding(12.dp), maxLines = 3)
                                IconButton(Icons.Unpin, say(R.string.thread_unmark), tint = Vita.colors.muted) {
                                    val left = graph.prefs[key] - id
                                    graph.prefs[key] = left
                                    keepWords(mapOf(id to null))
                                    if (left.isEmpty()) close()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
