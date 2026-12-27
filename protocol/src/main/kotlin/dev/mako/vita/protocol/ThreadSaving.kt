package dev.mako.vita.protocol

import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.encodeToStream

/**
 * A row of a saved conversation. Nearly every row shows an entry that the conversation holds anyway, and [at] is its
 * place there. Only an entry it does not hold is written with the row.
 */
@Serializable
private class SavedRow(
    val position: Long = 0,
    val visibility: String,
    val sourceThreadId: String,
    val sourceItemId: String,
    val at: Int? = null,
    val item: TurnItem? = null,
    val workAnchorId: String? = null,
)

/** [state] is without its rows. */
@Serializable
private class SavedThread(val saved: Int, val state: ThreadState, val rows: List<SavedRow>)

private const val Form = 2

/** How a file in this form begins. Up to 0.6.1 a file was the state itself, with every entry in it twice. */
private const val Mark = "{\"saved\":"

@OptIn(ExperimentalSerializationApi::class)
fun ThreadState.saveTo(out: OutputStream) {
    val places = HashMap<String, Int>(items.size * 2)
    items.forEachIndexed { index, item -> places[item.id] = index }
    val saved = rows.map { row ->
        val at = places[row.item.id]?.takeIf { items[it] == row.item }
        SavedRow(row.position, row.visibility, row.sourceThreadId, row.sourceItemId, at, if (at == null) row.item else null, row.workAnchorId)
    }
    val texts = messages.associate { it.id to it.text }
    // Marked as a server marks what a message says already, so reading puts it back the same way.
    val slim = items.map { if (it.isMessage && !it.textOmitted && it.text != null && it.text == texts[it.messageId]) it.copy(text = null, textOmitted = true) else it }
    val zip = GZIPOutputStream(out)
    WireJson.encodeToStream(SavedThread.serializer(), SavedThread(Form, copy(items = slim, rows = emptyList()), saved), zip)
    zip.finish()
}

private val TurnItem.isMessage get() = type == "user_message" || type == "assistant_message"

/** Throws when the file is damaged or in a form this version does not know. */
fun savedThread(from: InputStream): ThreadState {
    val text = GZIPInputStream(from).readBytes().decodeToString()
    if (!text.startsWith(Mark)) {
        val old = WireJson.decodeFromString(ThreadState.serializer(), text)
        // The newest part of a long one was kept without its place, and a thread without a place counts as not there.
        return if (old.sequence < 0 && old.rows.isNotEmpty()) old.copy(sequence = 0, resumes = false) else old
    }
    val saved = WireJson.decodeFromString(SavedThread.serializer(), text)
    require(saved.saved == Form)
    val bodies = bodiesOf(saved.state.messages, emptyList(), emptyList())
    val items = saved.state.items.map { if (it.isMessage) it.restored(bodies) else it }
    return saved.state.copy(items = items, rows = saved.rows.map { row ->
        TimelineRow(row.position, row.visibility, row.sourceThreadId, row.sourceItemId, row.item ?: items[requireNotNull(row.at)], row.workAnchorId)
    })
}
