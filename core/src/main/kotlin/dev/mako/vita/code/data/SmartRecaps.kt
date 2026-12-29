package dev.mako.vita.code.data

import android.util.AtomicFile
import androidx.compose.runtime.mutableStateMapOf
import dev.mako.vita.protocol.LatestTurn
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnRecap
import dev.mako.vita.protocol.TurnRecaps
import dev.mako.vita.protocol.TurnSpan
import dev.mako.vita.protocol.lately
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** Recaps of finished turns. Each is written once and kept on this phone. */
internal class SmartRecaps(
    private val directory: File,
    private val scope: CoroutineScope,
    /** Reads a thread that no screen has open. */
    private val read: suspend (ThreadKey) -> ThreadState,
    private val write: suspend (ThreadKey, TurnSpan, Run) -> String?,
) {
    private val threads = mutableStateMapOf<ThreadKey, Map<String, TurnRecap>>()

    /** The last reply of a thread, with the end of its latest run when it was read. */
    private val replies = mutableStateMapOf<ThreadKey, Pair<Long?, String>>()
    private val loading = ConcurrentHashMap<ThreadKey, Deferred<Unit>>()

    /** The threads above by when they were read. The first ones are let go and read again when they are asked for. */
    private val order = LinkedHashSet<ThreadKey>()

    /** Turns that are being written, and until when those that failed are left alone. */
    private val writing: MutableSet<String> = Collections.newSetFromMap(ConcurrentHashMap())
    private val failed = lately<String, Long>(200)
    private val saving = Mutex()

    /** Recaps on their way, by turn. Home asks for the newest and an open chat for each by name, which can be the same one. */
    private val making = ConcurrentHashMap<String, CompletableDeferred<Unit>>()

    /** Each recap is a turn of an agent on the user's computer, so only a few run at once. */
    private val gate = Semaphore(2)

    private fun file(thread: ThreadKey): AtomicFile {
        val hash = MessageDigest.getInstance("SHA-256").digest("${thread.environmentId}|${thread.threadId}".toByteArray()).take(16).joinToString("") { "%02x".format(it) }
        return AtomicFile(File(directory, "$hash.json"))
    }

    private fun load(thread: ThreadKey): Deferred<Unit> = loading.getOrPut(thread) {
        scope.async(Dispatchers.IO) {
            val saved = runCatching { TurnRecaps.decode(file(thread).keptBytes().decodeToString()) }.getOrDefault(emptyMap())
            threads[thread] = saved + threads[thread].orEmpty()
            synchronized(order) {
                order += thread
                while (order.size > MostThreads) order.first().let { old -> order -= old; loading -= old; threads -= old; replies -= old }
            }
        }
    }

    fun of(thread: ThreadKey, runId: String): String? {
        load(thread)
        return threads[thread]?.get(runId)?.text
    }

    /** The newest one, unless a turn has ended since. */
    fun newest(thread: ThreadKey, latestRunCompletedAt: Long?): String? {
        load(thread)
        return TurnRecaps.newest(threads[thread]?.values.orEmpty(), latestRunCompletedAt)?.text
    }

    fun want(thread: ThreadKey, state: ThreadState, runId: String) {
        val run = state.runs.find { it.id == runId }?.takeIf { TurnRecaps.finished(state, it) } ?: return
        once("${thread.environmentId}/${thread.threadId}/$runId") {
            if (threads[thread]?.containsKey(runId) != true) TurnRecaps.turns(state).find { it.runId == runId }?.let { put(thread, it, run) }
        }.also { load(thread) }
    }

    /** The last reply, for a thread whose list row does not carry it. Null until it was read, and once another turn has ended. */
    fun reply(thread: ThreadKey, latestRunCompletedAt: Long?): String? = replies[thread]?.takeIf { it.first == latestRunCompletedAt }?.second

    fun wantReply(thread: ThreadKey, latestRunCompletedAt: Long?) {
        if (reply(thread, latestRunCompletedAt) != null) return
        once("reply:${thread.environmentId}/${thread.threadId}@$latestRunCompletedAt") { look(thread, latestRunCompletedAt) }
    }

    private suspend fun look(thread: ThreadKey, latestRunCompletedAt: Long?): LatestTurn? {
        val latest = TurnRecaps.latest(read(thread)) ?: return null
        latest.turn.reply?.let { replies[thread] = latestRunCompletedAt to it }
        return latest
    }

    fun wantNewest(thread: ThreadKey, latestRunCompletedAt: Long?) {
        once("${thread.environmentId}/${thread.threadId}@$latestRunCompletedAt") {
            load(thread).await()
            if (TurnRecaps.newest(threads[thread]?.values.orEmpty(), latestRunCompletedAt) != null) return@once
            val latest = look(thread, latestRunCompletedAt) ?: return@once
            val known = threads[thread]?.get(latest.turn.runId)
            if (known == null) put(thread, latest.turn, latest.run, latest.until)
            else if (known.until != latest.until) keep(thread, latest.turn.runId, known.copy(until = latest.until))
        }
    }

    /** Does [work] unless it is under way or failed. Without a connection it may be asked for again soon. */
    private fun once(key: String, work: suspend () -> Unit) {
        if ((failed[key] ?: 0) > System.currentTimeMillis() || !writing.add(key)) return
        scope.launch(Dispatchers.Default) {
            try {
                work()
                failed[key] = System.currentTimeMillis() + SoonMs
            } catch (error: CancellationException) {
                throw error
            } catch (_: IOException) {
                failed[key] = System.currentTimeMillis() + SoonMs
            } catch (_: SmartOff) {
                failed[key] = System.currentTimeMillis() + SoonMs
            } catch (_: Exception) {
                failed[key] = Long.MAX_VALUE
            } finally {
                writing -= key
            }
        }
    }

    private suspend fun put(thread: ThreadKey, turn: TurnSpan, run: Run, until: Long? = null) {
        load(thread).await()
        if (threads[thread]?.containsKey(turn.runId) == true || turn.prompt == null && turn.reply == null) return
        val key = "${thread.environmentId}/${thread.threadId}/${turn.runId}"
        val mine = CompletableDeferred<Unit>()
        val other = making.putIfAbsent(key, mine)
        if (other != null) {
            other.await()
            threads[thread]?.get(turn.runId)?.takeIf { until != null && it.until != until }?.let { keep(thread, turn.runId, it.copy(until = until)) }
            return
        }
        try {
            // Written by somebody else since the look above.
            if (threads[thread]?.containsKey(turn.runId) != true) {
                val text = gate.withPermit { write(thread, turn, run) } ?: throw SmartException("")
                keep(thread, turn.runId, TurnRecap(text, run.completedAt, run.ordinal, until))
            }
            mine.complete(Unit)
        } catch (error: Throwable) {
            mine.completeExceptionally(error)
            throw error
        } finally {
            making.remove(key, mine)
        }
    }

    private suspend fun keep(thread: ThreadKey, runId: String, recap: TurnRecap) {
        saving.withLock {
            val all = threads[thread].orEmpty() + (runId to recap)
            val kept = if (all.size <= TurnRecaps.Kept) all else all.entries.sortedByDescending { it.value.ordinal }.take(TurnRecaps.Kept).associate { it.key to it.value }
            threads[thread] = kept
            withContext(Dispatchers.IO) {
                directory.mkdirs()
                val target = file(thread)
                val stream = target.startWrite()
                try {
                    stream.write(TurnRecaps.encode(kept).toByteArray())
                    target.finishWrite(stream)
                } catch (_: IOException) {
                    target.failWrite(stream)
                }
            }
        }
    }

    private companion object {
        const val SoonMs = 60_000L
        const val MostThreads = 300
    }
}
