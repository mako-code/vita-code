package dev.mako.vita.code.settings

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.protocol.RecapYear
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.YearHistory
import dev.mako.vita.protocol.YearProjection
import dev.mako.vita.protocol.YearReport
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import java.time.ZoneId
import kotlin.coroutines.coroutineContext

internal enum class HistoryAccess { Offline, Waiting, Restricted, Summary, Older }
internal data class YearSource(val connection: EnvironmentConnection, val access: HistoryAccess) {
    val id: String get() = connection.id
}

internal fun Machine.yearSource() = YearSource(connection, when {
    pending || ready && granted == null -> HistoryAccess.Waiting
    !ready -> HistoryAccess.Offline
    !may(Scope.OrchestrationRead) || !may(Scope.DiagnosticsRead) -> HistoryAccess.Restricted
    connection.descriptor.value?.has("wrappedHistory") == true || config.can("wrappedHistory") -> HistoryAccess.Summary
    else -> HistoryAccess.Older
})

internal data class YearRead(
    val report: YearReport? = null,
    val included: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    val pending: Set<String> = emptySet(),
    val scanned: Int = 0,
    val total: Int = 0,
    val scanning: String? = null,
)

/** Only alive while the page is open. An unavailable computer never hides the others' results. */
internal suspend fun readYear(
    sources: List<YearSource>,
    allowOlder: Set<String>,
    zone: ZoneId,
    show: (YearRead) -> Unit,
) = withContext(Dispatchers.Default) {
    val selected = sources.filter { it.access == HistoryAccess.Summary || (it.access == HistoryAccess.Older && it.id in allowOlder) }
    val history = YearHistory()
    var state = YearRead(pending = selected.mapTo(mutableSetOf()) { it.id })
    show(state)

    fun accept(source: YearSource, result: JsonObject?) {
        val included = result != null && try {
            history.add(result)
            true
        } catch (_: IllegalArgumentException) {
            false
        }
        state = state.copy(
            included = if (included) state.included + source.id else state.included,
            failed = if (included) state.failed else state.failed + source.id,
            pending = state.pending - source.id,
            scanning = null,
        )
        show(state)
    }

    // Keep at most four summary RPCs and one waiting result. Process on one coroutine, so the
    // accumulator never locks. Favor real phone/model attribution over a legacy copy of a thread.
    val summaries = selected.filter { it.access == HistoryAccess.Summary }
    val replies = Channel<Pair<YearSource, JsonObject?>>(1)
    val limit = Semaphore(4)
    for (source in summaries) launch {
        limit.withPermit {
            val result = yearRequest(20_000L) { source.connection.call("server.getWrappedHistory").obj() }
            replies.send(source to result)
        }
    }
    repeat(summaries.size) {
        val (source, result) = replies.receive()
        accept(source, result)
        // Show the first computer without waiting for a slow or unreachable one.
        if (state.included.isNotEmpty() && (state.report == null || it == summaries.lastIndex)) {
            state = state.copy(report = history.report(zone))
            show(state)
        }
    }
    for (source in selected.filter { it.access == HistoryAccess.Older }) {
        val result = yearRequest(180_000L) {
            source.connection.scanYear { read, total ->
                state = state.copy(scanned = read, total = total, scanning = source.id)
                show(state)
            }
        }
        accept(source, result)
        if (source.id in state.included) {
            state = state.copy(report = history.report(zone))
            show(state)
        }
    }
}

private suspend fun yearRequest(timeout: Long, request: suspend () -> JsonObject?): JsonObject? = try {
    withTimeoutOrNull(timeout) { request() }
} catch (cancelled: CancellationException) {
    coroutineContext.ensureActive()
    null
} catch (_: Exception) {
    null
}

private suspend fun EnvironmentConnection.scanYear(progress: (Int, Int) -> Unit): JsonObject {
    val result = YearProjection(requireNotNull(config.value))
    // The usual RPC path filters archived writing helpers and their children. The raw archive is for cleanup.
    val archived = requireNotNull(call("orchestration.getArchivedShellSnapshot").obj()?.get("threads").arr())
    val all = (shell.value.threads.values + archived.map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }).distinctBy { it.id }
    val (own, other) = all.partition { (it.latestUserAuthoredMessageAt ?: 0L) >= RecapYear.start }
    other.forEach { result.read(it, null) }

    suspend fun read(id: String) = requireNotNull(call("orchestration.getThreadProjection", buildJsonObject {
        put("threadId", id)
        putJsonArray("fields") { add("runs"); add("subagents") }
    }).obj())

    // Probe one first. A legacy host may return the entire thread, even when asked for two fields.
    progress(0, own.size)
    own.firstOrNull()?.let { result.read(it, read(it.id)) }
    var done = 1
    for (batch in own.drop(1).chunked(4)) {
        coroutineContext.ensureActive()
        val rows = coroutineScope { batch.map { thread -> async { read(thread.id) } }.awaitAll() }
        batch.forEachIndexed { index, thread -> result.read(thread, rows[index]) }
        done += batch.size
        progress(done, own.size)
    }
    return result.history()
}
