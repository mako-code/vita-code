package dev.mako.vita.protocol

import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromStream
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
    // Close the compressor promptly. AtomicFile still needs its own stream open for fsync.
    val target = object : OutputStream() {
        override fun write(byte: Int) = out.write(byte)
        override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
        override fun flush() = out.flush()
    }
    // On the 300-row fixtures level 4 roughly halves compression CPU for 4–6% more bytes.
    // Keep the normal level for short conversations, where compression costs little.
    val compressed = object : GZIPOutputStream(target, DEFAULT_BUFFER_SIZE) {
        init { if (rows.size >= 100) def.setLevel(4) }
    }
    compressed.use { zip ->
        WireJson.encodeToStream(SavedThread.serializer(), SavedThread(Form, copy(items = slim, rows = emptyList()), saved), zip)
    }
}

private val TurnItem.isMessage get() = type == "user_message" || type == "assistant_message"

/** Keep only the format marker in memory before decoding. The caller owns [from]. */
@OptIn(ExperimentalSerializationApi::class)
fun savedThread(from: InputStream): ThreadState {
    val source = object : FilterInputStream(from) {
        override fun close() = Unit
    }
    return GZIPInputStream(source, DEFAULT_BUFFER_SIZE).buffered().use { input ->
        input.mark(Mark.length)
        val current = Mark.all { it.code == input.read() }
        input.reset()
        if (current) WireJson.decodeFromStream(SavedThread.serializer(), input).restored()
        else WireJson.decodeFromStream(ThreadState.serializer(), input).let { old ->
            // The newest part of a long one was kept without its place, and a thread without a place counts as not there.
            if (old.sequence < 0 && old.rows.isNotEmpty()) old.copy(sequence = 0, resumes = false) else old
        }
    }
}

private fun SavedThread.restored(): ThreadState {
    require(saved == Form)
    val bodies = bodiesOf(state.messages, emptyList(), emptyList())
    val items = state.items.map { if (it.isMessage) it.restored(bodies) else it }
    return state.copy(items = items, rows = rows.map { row ->
        TimelineRow(row.position, row.visibility, row.sourceThreadId, row.sourceItemId, row.item ?: items[requireNotNull(row.at)], row.workAnchorId)
    })
}
