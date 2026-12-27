package dev.mako.vita.code.data

import android.util.AtomicFile
import dev.mako.vita.protocol.WireJson
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable

/** A line of a chat by its key, and how many pixels below the upper edge it stands. */
@Serializable
data class ReadLine(val key: String, val at: Int)

/** Where somebody was in a chat when they left it. */
@Serializable
data class ReadPlace(
    /** What was in sight, from the top. The first one that is still there says where to go on. Empty at the end of the chat. */
    val lines: List<ReadLine> = emptyList(),
    /** The message or step at the top and its turn, for a chat that no longer has it on this phone. */
    val entry: String? = null,
    val run: String? = null,
    /** The open turns that were in sight, and whether each had been a row before. */
    val open: Map<String, Boolean> = emptyMap(),
    /** The last turn there was, and whether it was [over]. */
    val turn: String? = null,
    val over: Boolean = false,
)

/** Where each chat was left, also after Android has ended the app. Only on this phone, and only for the chats that were read last. */
@OptIn(FlowPreview::class)
class ReadPlaces(file: File, scope: CoroutineScope) {
    private val file = AtomicFile(file)
    private val saved by lazy { runCatching { WireJson.decodeFromString<Map<String, ReadPlace>>(String(this.file.keptBytes())) }.getOrNull().orEmpty() }
    private val all by lazy { MutableStateFlow(saved) }

    init {
        // Read before the first chat opens, or by that itself when it is quicker.
        scope.launch(Dispatchers.IO) {
            all.since(saved).debounce(250).collect { places -> this@ReadPlaces.file.keep(WireJson.encodeToString(places).toByteArray()) }
        }
    }

    private fun key(environmentId: String, threadId: String) = "$environmentId/$threadId"

    fun of(environmentId: String, threadId: String): ReadPlace? = all.value[key(environmentId, threadId)]

    fun keep(environmentId: String, threadId: String, place: ReadPlace) = all.update { before ->
        val key = key(environmentId, threadId)
        if (before[key] == place) before else (before - key).entries.toList().takeLast(Most - 1).associateTo(LinkedHashMap()) { it.key to it.value }.also { it[key] = place }
    }

    fun forget(environmentId: String) = all.update { before -> before.filterKeys { !it.startsWith("$environmentId/") } }

    private companion object {
        const val Most = 200
    }
}
