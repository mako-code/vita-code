package dev.mako.vita.code.data

import dev.mako.vita.protocol.FinishedThreads
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.isWorking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Saves the latest page of threads that end while nobody has them open, so that they open at once. It only fetches
 * and never follows a thread, because a machine keeps the agent of a followed thread loaded.
 */
internal class ThreadPages(private val cache: ThreadCache, private val pause: Long = 2_000, private val gather: Long = 5 * 60_000L) {
    private val known = HashMap<String, FinishedThreads>()

    fun start(connections: StateFlow<List<EnvironmentConnection>?>, scope: CoroutineScope) = scope.launch(Dispatchers.Default) {
        connections.collectLatest { all ->
            coroutineScope { all.orEmpty().forEach { launch { watch(it, synchronized(known) { known.getOrPut(it.id) { FinishedThreads() } }) } } }
        }
    }

    /** The list saved on this phone comes first, so what ended since the app last ran counts too. */
    private suspend fun watch(connection: EnvironmentConnection, finished: FinishedThreads) {
        connection.shell.filter { it.sequence >= 0 }.conflate().collect { shell ->
            val ended = finished.next(shell.threads.values.filter { it.lineage.listed && it.archivedAt == null && it.deletedAt == null }, connection.serverNow())
            if (ended.isEmpty()) return@collect
            // Out of sight there is time, and a thread that ends three times meanwhile is fetched once.
            withTimeoutOrNull(gather) { connection.alertnessFlow.first { it == Alertness.Awake } }
            connection.alertnessFlow.first { it != Alertness.Asleep }
            // What is on screen goes first.
            delay(pause)
            // One that works again is saved when it ends.
            ended.filter { connection.shell.value.threads[it]?.isWorking != true }.forEach { save(connection, it) }
        }
    }

    private suspend fun save(connection: EnvironmentConnection, threadId: String) {
        val read = ThreadRead(connection, threadId)
        if (!read.current() || cache.isOpen(connection.id, threadId)) return
        val page = try {
            latestPage(connection, threadId)
        } catch (_: HttpStatusException) {
            null
        }
        if (page != null && !cache.isOpen(connection.id, threadId) && connection.shell.value.threads.containsKey(threadId)) cache.save(read, page)
    }
}
