package dev.mako.vita.code.data

import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.onlyPlans
import dev.mako.vita.protocol.ownWords
import dev.mako.vita.protocol.str
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Whether T3 names as the reason that it does not know a thread, or no longer. */
internal val RpcException.saysMissing: Boolean get() = "$message $error".let { said -> listOf("not found", "NotFound", "No orchestration projection exists").any { it in said } }

/** What a look at a working thread leaves behind: its runs and lists, and [words] of its agent about what it is at. */
class Glimpse(val state: ThreadState, val words: String?)

/** A thread as it was read, and its [row] in the list from before that. News of a later row may be missing in [state]. */
internal class Glance(
    val state: ThreadState, val row: ThreadShell?,
    /** Only set on a shared result. A reader with newer news can wait for this copy to expire. */
    val sharedUntilNanos: Long? = null,
)

/**
 * Looks at conversations now and then, for whoever shows a line about them and not the conversation. A followed thread
 * brings every word of its agent as a message of its own, some forty a second. The thread list tells anyway that
 * something happened, so only then is it looked at again.
 */
internal class Glances(private val connection: EnvironmentConnection, private val scope: CoroutineScope, private val every: Long = 3_000) {
    private val seen = ConcurrentHashMap<String, Glance>()
    private val looking = ConcurrentHashMap<String, Mutex>()

    /** The recent part of a thread as it is now, or was a moment ago when somebody else asked. Null when it can't be had. */
    suspend fun look(threadId: String): ThreadState? = glance(threadId)?.state

    /** Like [look], for whoever has to know which news it holds. */
    suspend fun glance(threadId: String): Glance? = looking.getOrPut(threadId, ::Mutex).withLock {
        val shared = seen[threadId]
        if (shared?.sharedUntilNanos?.let { System.nanoTime() < it } == true) return shared
        val row = connection.shell.value.threads[threadId]
        val state = page(threadId) ?: return null
        val saved = Glance(state, row, System.nanoTime() + FreshMs * 1_000_000)
        seen[threadId] = saved
        scope.launch {
            delay(FreshMs)
            seen.remove(threadId, saved)
        }
        Glance(state, row)
    }

    /** A server from before pages has none, so there the thread is followed until it has said what it is. */
    private suspend fun page(threadId: String): ThreadState? = attempt {
        try {
            latestPage(connection, threadId)
        } catch (error: HttpStatusException) {
            if (error.errorTag == "EnvironmentResourceNotFoundError") null
            else withTimeoutOrNull(LookMs) { connection.thread(threadId).firstOrNull { it.live } }
        }
    }

    /** Whether the computer says that it has no such thread. No answer is no. */
    suspend fun lacks(threadId: String): Boolean = try {
        latestPage(connection, threadId)
        false
    } catch (error: HttpStatusException) {
        error.errorTag == "EnvironmentResourceNotFoundError"
    }

    /** Whatever goes wrong, the line stays as it was and the next look comes soon. */
    private suspend fun <T> attempt(block: suspend () -> T?): T? = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    /**
     * The runs and the lists of a working thread and what its agent says, for as long as somebody collects them. A list
     * that is known is asked for by itself, and one that is not is found with the next look at the whole.
     */
    fun work(threadId: String): Flow<Glimpse> = flow {
        var known: ThreadState? = null
        var words: String? = null
        var row: ThreadShell? = null
        var looked = 0L
        var items = -1
        while (true) {
            val next = connection.shell.value.takeIf { it.live }?.threads?.get(threadId)
            if (next?.activeRunId != null) {
                val list = known?.items?.maxByOrNull { it.updatedAt }
                val waited = System.nanoTime() - looked >= (if (list == null) FindMs else WholeMs) * 1_000_000
                // A look somebody else had a moment ago can be older than this row. Then its news are still to come.
                var told: ThreadShell? = next
                val now = when {
                    known?.activeRun?.id != next.activeRunId || next.itemCount != items && waited -> glance(threadId)?.let { whole ->
                        words = whole.state.ownWords(System.currentTimeMillis())
                        looked = System.nanoTime()
                        told = whole.row
                        items = whole.row?.itemCount ?: -1
                        whole.state.onlyPlans()
                    }
                    list != null && next != row -> item(threadId, list.id)?.let { fresh -> known.run { copy(items = this.items.map { if (it.id == fresh.id) fresh else it }) } }
                    else -> null
                }
                row = told
                if (now != null) {
                    known = now
                    emit(Glimpse(now, words))
                }
            }
            delay(every)
        }
    }.flowOn(Dispatchers.Default)

    private suspend fun item(threadId: String, itemId: String): TurnItem? = attempt {
        connection.call("orchestration.getTurnItem", buildJsonObject { put("threadId", threadId); put("itemId", itemId) }).obj()?.get("item").obj()
            ?.takeIf { it["type"].str() != null }?.let { WireJson.decodeFromJsonElement(TurnItem.serializer(), it) }
    }

    private companion object {
        /** Two that show the same thread share one look. */
        const val FreshMs = 2_000L
        const val LookMs = 6_000L

        /** How long until a thread with new entries is looked at as a whole again: soon while it has no list, seldom while the list is known. */
        const val FindMs = 10_000L
        const val WholeMs = 30_000L
    }
}
