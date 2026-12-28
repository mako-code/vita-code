package dev.mako.vita.code.data

import android.content.Context
import android.util.AtomicFile
import dev.mako.vita.protocol.ShellReducer
import dev.mako.vita.protocol.WireJson
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromStream

/** The last known thread list of each environment, so the app opens with its rows already there. */
@OptIn(ExperimentalSerializationApi::class)
class ShellCache(
    private val directory: File,
    private val scope: CoroutineScope,
    internal val onThreadDeleted: suspend (String, String) -> Unit = { _, _ -> },
) {
    /** Once it has [begun] to write, it knows nothing of what changes from then on. */
    private class Pending(val job: Job, val now: Channel<Unit>, val begun: AtomicBoolean)

    /** One for each computer. */
    private val pending = ConcurrentHashMap<String, Pending>()
    private val writing = Mutex()

    /** The [ShellReducer.edition] that each computer's file has. Without one it is not known what is in the file. */
    private val written = ConcurrentHashMap<String, Any>()

    init {
        directory.mkdirs()
    }

    suspend fun load(id: String): JsonObject? = withContext(Dispatchers.IO) {
        runCatching { file(id).kept().buffered().use { WireJson.decodeFromStream(JsonObject.serializer(), it) } }.getOrNull()
    }

    /** Lets [reducer] begin with the saved list, which is not written again before something in it changes. False when there is none that can be used. */
    suspend fun load(id: String, reducer: ShellReducer): Boolean {
        written.remove(id)
        val kept = load(id) ?: return false
        val edition = runCatching { reducer.restore(kept) }.getOrElse { return false }
        // Whatever was written meanwhile is newer than what was read.
        if (edition != null) written.putIfAbsent(id, edition)
        return true
    }

    /**
     * Writes the list a while from now. A busy computer changes it many times a second, and what is not written yet the
     * server says again after a start, so it is written at most every [PauseMs] and when the app is left. While nobody
     * looks, [rarely] is enough: a start after that only has a little more to catch up with. What somebody [decided] is
     * written at once, since the app can end at any moment, and a thread that was deleted would be back until its computer answers.
     * A list that is in the file already is not written again, as when a computer only says that nothing is new.
     */
    fun save(id: String, reducer: ShellReducer, rarely: Boolean = false, decided: Boolean = false) {
        if (reducer.edition !== written[id]) pending.compute(id) { _, waiting ->
            waiting?.takeIf { !it.begun.get() } ?: later(id, reducer, if (rarely) RarePauseMs else PauseMs)
        }
        if (decided) saveNow(id)
    }

    private fun later(id: String, reducer: ShellReducer, pauseMs: Long): Pending {
        val now = Channel<Unit>(Channel.CONFLATED)
        val begun = AtomicBoolean()
        return Pending(scope.launch(Dispatchers.IO) {
            withTimeoutOrNull(pauseMs) { now.receive() }
            writing.withLock {
                begun.set(true)
                // While the list is read anew, the one saved last is the better one: it knows where it is.
                if (reducer.place == null || reducer.edition === written[id]) return@launch
                val target = file(id)
                val stream = runCatching { target.startWrite() }.getOrNull() ?: return@launch
                runCatching {
                    val out = stream.buffered()
                    val edition = reducer.save(out)
                    out.flush()
                    if (target.finishChecked(stream)) written[id] = edition
                }.onFailure { target.failWrite(stream) }
            }
        }, now, begun)
    }

    /** What waits to be written is written at once. Android may end an app that nobody sees. */
    fun saveNow(id: String) {
        pending[id]?.now?.trySend(Unit)
    }

    suspend fun delete(id: String) {
        pending.remove(id)?.job?.cancel()
        writing.withLock {
            file(id).delete()
            written.remove(id)
        }
    }

    private fun file(id: String) = AtomicFile(File(directory, "$id.json"))

    companion object {
        private const val PauseMs = 60_000L
        private const val RarePauseMs = 15 * 60_000L

        /** Where the app keeps the lists. Android empties its cache folder when space runs low, and offline reading has to survive that. */
        fun folder(context: Context) = File(context.filesDir, "shells")
    }
}
