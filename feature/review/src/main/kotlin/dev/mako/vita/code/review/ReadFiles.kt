package dev.mako.vita.code.review

import android.util.AtomicFile
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshotFlow
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.keep
import dev.mako.vita.code.data.keptBytes
import dev.mako.vita.code.data.since
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.ChangePrint
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** The files ticked off in one source of a thread's changes, with what their change was then, and when that was last touched. */
@Serializable
internal data class ReadThere(val environmentId: String, val threadId: String, val source: String, val at: Long, val files: Map<String, ChangePrint>)

/**
 * Which files somebody has read in the changes of their threads. It outlives the app, for [Lasts] after the last tick and
 * for the newest [Most] files, and goes with its computer.
 */
@OptIn(FlowPreview::class)
class ReadFiles internal constructor(file: File, environments: Environments, scope: CoroutineScope, private val now: () -> Long = System::currentTimeMillis) {
    private val file = AtomicFile(file)
    private val all = mutableStateMapOf<String, ReadThere>()

    /** Done once it is known what was ticked before the app was started. */
    private val read = CompletableDeferred<Unit>()
    suspend fun await() = read.await()

    init {
        scope.launch(Dispatchers.IO) {
            // Without a file, or with one that can't be read, nothing was ticked.
            val saved = runCatching { WireJson.decodeFromString<List<ReadThere>>(String(this@ReadFiles.file.keptBytes())) }.getOrNull().orEmpty()
            // What was ticked until now is newer.
            withContext(Dispatchers.Main) { bounded(saved, now()).forEach { all.putIfAbsent(key(it.environmentId, it.threadId, it.source), it) } }
            read.complete(Unit)
            launch {
                combine(environments.connections, environments.whole) { there, whole -> there?.takeIf { whole }?.mapTo(HashSet()) { it.id } }.collect { there ->
                    if (there != null) withContext(Dispatchers.Main) { all.entries.filter { it.value.environmentId !in there }.forEach { all.remove(it.key) } }
                }
            }
            snapshotFlow { all.values.toList() }.since(saved).debounce(200).collectLatest { next ->
                val bytes = WireJson.encodeToString(bounded(next, now())).toByteArray()
                // A phone that is full may have room later.
                var attempt = 0
                while (!this@ReadFiles.file.keep(bytes)) delay(minOf(60_000L, 1_000L shl attempt++.coerceAtMost(6)))
            }
        }
    }

    fun of(environmentId: String, threadId: String, source: String): Map<String, ChangePrint> = all[key(environmentId, threadId, source)]?.files.orEmpty()

    fun put(environmentId: String, threadId: String, source: String, files: Map<String, ChangePrint>) {
        val key = key(environmentId, threadId, source)
        if (files.isEmpty()) all.remove(key) else all[key] = ReadThere(environmentId, threadId, source, now(), files)
    }

    internal companion object {
        private const val Lasts = 60 * 24 * 60 * 60_000L
        const val Most = 4_000

        private fun key(environmentId: String, threadId: String, source: String) = "$environmentId\n$threadId\n$source"

        /** The newest first, as many as may stay. One that does not fit whole goes as a whole, but never the newest. */
        fun bounded(all: List<ReadThere>, now: Long): List<ReadThere> {
            var room = Most
            return all.filter { now - it.at < Lasts }.sortedByDescending { it.at }.filterIndexed { index, it -> room -= it.files.size; index == 0 || room >= 0 }
        }
    }
}
