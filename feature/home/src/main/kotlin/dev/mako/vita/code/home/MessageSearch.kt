package dev.mako.vita.code.home

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.protocol.MessageMatch
import dev.mako.vita.protocol.ProjectScope
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.foldQuery
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.searchesMessages
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Asks every machine in scope for messages that match, and for older settled threads by name. */
internal class MessageSearch(private val store: HomeStore) {
    data class Results(
        val query: String = "",
        val matches: List<MessageMatch> = emptyList(),
        val rows: Map<String, List<ThreadShell>> = emptyMap(),
        val loading: Boolean = false,
        val missing: List<String> = emptyList(),
        /** Results have been on screen long enough to be read, so they stay where they are. */
        val settled: Boolean = false,
    )

    val results = MutableStateFlow(Results())

    private val request = MutableStateFlow(0)
    fun retry() = request.update { it + 1 }

    init {
        store.scope.launch {
            val scope = combine(store.query, store.graph.prefs.flow(HomePrefs.filter), store.graph.environments.connections.filterNotNull(), ::Triple).distinctUntilChanged()
            var previous: Triple<String, HomeFilter, List<EnvironmentConnection>>? = null
            combine(scope, request, ::Pair).collectLatest { (next, _) ->
                val retry = previous == next
                previous = next
                search(next.first, next.second, next.third, retry)
            }
        }
    }

    private suspend fun search(words: String, filter: HomeFilter, computers: List<EnvironmentConnection>, retry: Boolean) = coroutineScope {
        val query = words.trim()
        if (query.length < 2) {
            results.value = Results(words)
            return@coroutineScope
        }
        val messages = searchesMessages(query)
        fun project() = store.snapshot.scopes.find { it.key == filter.projectKey }
        val only = filter.environmentId?.takeIf { id -> computers.any { it.id == id } }
        fun EnvironmentConnection.knowsMore() = (only == null || id == only) && (messages || shell.value.olderSettled != null) && project().let { one -> one == null || one.members.any { it.environmentId == id } }
        // Those that are being asked, or will be in a moment.
        val kept = results.value.takeIf { retry && it.query == words }
        var matches = kept?.matches.orEmpty()
        var rows = kept?.rows.orEmpty()
        val targets = computers.filter { it.knowsMore() }
        val pending = targets.filter { it.id !in rows }
        val awaited = pending.filter { it.link.value == Link.Online || it.link.value == Link.Connecting }.mapTo(HashSet()) { it.id }
        val soon = awaited.toSet()
        fun missing() = targets.filter { it.id !in rows }.map { it.id }
        var told = false
        // The last results stay while the query is only being refined, so rows do not blink.
        val related = foldQuery(results.value.query).let { before -> before.isNotEmpty() && (foldQuery(query).startsWith(before) || before.startsWith(foldQuery(query))) }
        results.update {
            val current = if (related && awaited.isNotEmpty()) Results(words, it.matches, it.rows) else Results(words, matches, rows)
            current.copy(loading = awaited.isNotEmpty(), missing = missing(), settled = kept?.settled == true)
        }
        delay(if (awaited.size > 1) 180 else 120)
        val lock = Any()
        fun tell(change: () -> Unit) = synchronized(lock) {
            change()
            results.update { now ->
                val loading = awaited.isNotEmpty()
                // Whoever has answered is among the rows, also with none.
                if (told || !loading) Results(words, matches, rows, loading, missing(), now.settled)
                else now.copy(loading = true, missing = missing())
            }
        }
        for (computer in pending) launch {
            while (true) {
                // One that is about to connect is worth a moment. After that nobody waits, but it is asked whenever it comes.
                if (computer.id in soon) withTimeoutOrNull(Patience) { computer.link.first { it != Link.Connecting } }
                if (computer.link.value != Link.Online) {
                    tell { awaited -= computer.id }
                    computer.link.first { it == Link.Online }
                }
                if (!computer.knowsMore()) return@launch tell { awaited -= computer.id }
                tell { awaited += computer.id }
                val answer = ask(computer, query, messages, project(), several = computers.size > 1)
                tell {
                    awaited -= computer.id
                    if (answer != null) {
                        matches = matches + answer["matches"].arr().orEmpty().mapNotNull { it.obj() }.mapNotNull { MessageMatch.of(computer.id, it) }
                        rows = rows + (computer.id to threadRows(answer["threads"]))
                    }
                    if (!told) launch {
                        delay(250)
                        results.update { now -> if (now.query != words) now else now.copy(settled = true) }
                    }
                    told = true
                }
                if (answer != null) return@launch
                // Over another line it can still answer.
                computer.link.first { it != Link.Online }
            }
        }
    }

    private suspend fun ask(computer: EnvironmentConnection, query: String, messages: Boolean, project: ProjectScope?, several: Boolean): JsonObject? = try {
        computer.call("orchestration.searchThreads", buildJsonObject {
            put("query", query.take(200))
            if (project != null) putJsonArray("projectIds") { project.members.filter { it.environmentId == computer.id }.forEach { add(it.project.id) } }
            computer.shell.value.olderSettled?.let { cut ->
                put("olderSettledBefore", cut.before)
                if (several) put("environmentLabel", computer.saved.label)
                if (!messages) put("titlesOnly", true)
            }
        }).obj()
    } catch (_: IOException) {
        null
    } catch (_: RpcException) {
        null
    }
}
