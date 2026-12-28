package dev.mako.vita.code.thread

import androidx.compose.runtime.Immutable
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.TerminalList
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.data.terminals
import dev.mako.vita.protocol.AgentTree
import dev.mako.vita.protocol.ChildAsk
import dev.mako.vita.protocol.HeldSetup
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.SetupMode
import dev.mako.vita.protocol.SetupSnapshot
import dev.mako.vita.protocol.SideChat
import dev.mako.vita.protocol.Subagent
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.agentTree
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.canRetrySetup
import dev.mako.vita.protocol.childAsks
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.preparesWorktree
import dev.mako.vita.protocol.setupView
import dev.mako.vita.protocol.sideChats
import dev.mako.vita.protocol.take
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The parts of a conversation that agents and setups come from. They change far less often than its text. */
internal data class ThreadCore(
    val loaded: Boolean = false,
    val runs: List<Run> = emptyList(),
    val subagents: List<Subagent> = emptyList(),
    val sent: Map<String, Long> = emptyMap(),
    val notices: Map<String, TurnItem> = emptyMap(),
) {
    /** Each streamed chunk replaces the assistant message. Only a change to the user's
     * message IDs or timestamps can affect when to dismiss the worktree setup card. */
    fun next(state: ThreadState): ThreadCore {
        val loaded = state.sequence >= 0
        val sent = if (sameTimes(state)) sent else buildMap {
            for (message in state.messages) if (message.role == "user") put(message.id, message.createdAt)
        }
        val notices = completions(state.items)
        if (this.loaded == loaded && runs === state.runs && subagents === state.subagents && this.sent === sent && notices == this.notices) return this
        return ThreadCore(loaded, state.runs, state.subagents, sent, notices)
    }

    // Some hosts send a completion with a link but no subagent record.
    private fun TurnItem.child(): String? {
        if (type != "notification" || outcome !in terminalOutcomes) return null
        val link = source.obj() ?: return null
        val kind = link["kind"].str()
        if (kind != "delegated_task" && kind != "subagent") return null
        return link["childThreadId"].str()?.takeIf { it.isNotBlank() }
    }

    /** Streaming edits leave completed agent notices alone. Compare their identities in order
     * so we can reuse the index without keeping the rest of the conversation. */
    private fun completions(items: List<TurnItem>): Map<String, TurnItem> {
        if (sameNotices(items)) return notices
        var linked: MutableMap<String, TurnItem>? = null
        for (item in items) {
            val child = item.child() ?: continue
            if (linked == null) linked = LinkedHashMap()
            linked[child] = item
        }
        return linked.orEmpty()
    }

    private fun sameNotices(items: List<TurnItem>): Boolean {
        if (notices.isEmpty()) return false
        val previous = notices.values.iterator()
        var next: TurnItem? = previous.next()
        for (item in items) {
            if (item.type != "notification") continue
            if (item === next) next = if (previous.hasNext()) previous.next() else null
            else if (item.child() != null) return false
        }
        return next == null
    }

    private companion object {
        val terminalOutcomes = setOf("completed", "failed", "cancelled")
    }

    private fun sameTimes(state: ThreadState): Boolean {
        var count = 0
        for (message in state.messages) {
            if (message.role != "user") continue
            if (sent[message.id] != message.createdAt) return false
            count++
        }
        return count == sent.size
    }
}

/** Threads of one family the thread list leaves out. [complete] means whatever is missing from both is gone. */
internal class Family(val threads: List<ThreadShell> = emptyList(), val complete: Boolean = false)

/** The agents of a thread and the thread rows they were made from. */
internal data class AgentsNow(val loaded: Boolean, val tree: AgentTree, val threads: Map<String, ThreadShell>, val core: ThreadCore, val gone: Set<String>)

@Immutable
internal data class AgentList(val loaded: Boolean, val cards: List<AgentCard>, val running: Int) {
    val people = if (cards.none { it.phases != null }) cards else buildList {
        for (card in cards) card.eachAgent { add(it) }
    }
    val parked = people.count { it.parked }
}

/** What several parts of the open conversation read, worked out once and only while something shows it. */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ThreadParts private constructor(private val host: ThreadHost) {
    private val connection = host.connection

    private fun <T> Flow<T>.shared(first: T): StateFlow<T> =
        distinctUntilChanged().flowOn(Dispatchers.Default).stateIn(host.scope, SharingStarted.WhileSubscribed(3_000), first)

    val core: StateFlow<ThreadCore> = host.paced.runningFold(ThreadCore(), ThreadCore::next)
        .drop(1) // Do not publish the empty accumulator when a screen starts collecting again.
        .shared(ThreadCore())

    /** Every machine's threads, for children that work somewhere else. */
    private val machines: Flow<Map<String, Map<String, ThreadShell>>> = host.graph.environments.connections.flatMapLatest { all ->
        val connections = all.orEmpty().filter { it.saved.enabled }
        if (connections.isEmpty()) flowOf(emptyMap()) else combine(connections.map { one -> one.shell.map { one.id to it.threads }.distinctUntilChanged() }) { it.toMap() }
    }.conflate()

    val asks: StateFlow<List<ChildAsk>> = machines.map { childAsks(it, host.environmentId, host.threadId) }.shared(emptyList())

    val chats: StateFlow<List<SideChat>> = connection.shell.map { it.threads }.conflate().distinctUntilChanged { a, b -> a === b }
        .map { sideChats(it, host.threadId) }.shared(emptyList())

    /** What runs in the terminals of the computer, for as long as the thread is in front. */
    val terminals: StateFlow<TerminalList> = connection.scopes.map { it.allow(Scope.TerminalRead) }.distinctUntilChanged().flatMapLatest { if (it) connection.terminals() else flowOf(TerminalList()) }.shared(TerminalList())

    /** The rows of this thread, as the thread list knows them. */
    val shell: StateFlow<ThreadShell?> = connection.shell.map { it.threads[host.threadId] }.shared(host.shell)

    // Text deltas replace the state but retain the same thread metadata. Only forward a change
    // to the header and archived-thread lookup, and keep the latest conversation out of both.
    val metadata: StateFlow<JsonObject> = host.states.map { it.thread }
        .distinctUntilChanged { a, b -> a === b }.shared(host.states.value.thread)

    private val family: Flow<Family> = connection.link.map { it == Link.Online }.distinctUntilChanged().transformLatest { online ->
        if (!online) return@transformLatest
        // Servers without families list every child, so absent already means gone.
        if (connection.descriptor.value?.has("shellThreadFamilies") != true) return@transformLatest emit(Family(complete = true))
        try {
            emit(connection.threadFamily(host.threadId))
        } catch (_: IOException) {
            // The next connection reads it again.
        } catch (_: RpcException) {
            emit(Family())
        }
    }

    // A compact family is read when the connection opens. Never resurrect a child from that older snapshot.
    private val removed = MutableStateFlow<Set<String>>(emptySet())

    fun removed(ids: Set<String>) = removed.update { it + ids }

    val agents: StateFlow<AgentsNow?> = channelFlow {
        val read = MutableStateFlow(Family())
        launch { family.collect { read.value = it } }
        var from: Family? = null
        val seen = HashSet<String>()
        val listed = connection.shell.map { shell -> shell.threads.filterValues { it.lineage.relationshipToParent == "subagent" && !it.lineage.sideChat } }.distinctUntilChanged()
        combine(core, listed, read, removed, connection.childOutcomes) { core, listed, family, deleted, outcomes ->
            if (family !== from) {
                from = family
                seen.clear()
            }
            // A child that was listed after the read and is no longer has been removed since.
            family.threads.forEach { if (it.id in listed) seen += it.id }
            val rows = family.threads.filter { it.id !in seen }.associateBy { it.id } + listed
            val gone = buildSet {
                addAll(deleted)
                for ((id, row) in rows) if (row.archivedAt != null || row.deletedAt != null) add(id)
                if (family.complete) for (agent in core.subagents) {
                    agent.childThreadId?.takeIf { it !in rows }?.let(::add)
                }
            }
            val tree = agentTree(host.threadId, core.runs, core.subagents, rows.values, family.complete, deleted, outcomes)
            val threads = if (gone.isEmpty()) rows else rows.filterKeys { it !in gone }
            AgentsNow(core.loaded, tree, threads, core, gone)
        }.collect { send(it) }
    }.shared(null)

    private val catalogs = HashMap<String, Pair<ServerConfig, ModelCatalog>>()

    /** What a machine's agents and models are called. Read from one thread at a time. */
    private fun catalogOf(environmentId: String): ModelCatalog? {
        val config = host.graph.environments.find(environmentId)?.config?.value ?: return null
        catalogs[environmentId]?.let { (from, catalog) -> if (from === config) return catalog }
        val own = host.shell.takeIf { environmentId == host.environmentId }
        return ModelCatalog.of(config, own?.projectId, host.cwd.takeIf { own != null }).also { catalogs[environmentId] = config to it }
    }

    val list: StateFlow<AgentList?> = combine(
        agents, shell, connection.config, connection.shell.map { it.projects }.distinctUntilChanged(), Language.locales,
    ) { agents, shell, _, projects, _ ->
        if (agents == null) null else AgentList(agents.loaded, AgentWriter(host.environmentId, projects, ::catalogOf).cards(agents, shell), agents.tree.running)
    }.shared(null)

    val setup: StateFlow<SetupState?> = channelFlow {
        val held = MutableStateFlow<HeldSetup?>(null)
        launch {
            combine(core, shell, held) { core, shell, held ->
                val live = held?.snapshot
                core.runs.lastOrNull()?.status == "preparing" || shell?.activityRunStatus == "preparing" || live?.phase == "running" ||
                    core.runs.any { it.canRetrySetup } || (live == null && shell?.worktreePath != null)
            }.distinctUntilChanged().flatMapLatest { wanted -> if (wanted) connection.worktreeSetup(host.threadId) else emptyFlow() }
                .collect { latest -> held.update { it.take(latest) } }
        }
        val waiting = host.graph.outbox.forThread(host.environmentId, host.threadId)
        combine(core, held, waiting) { core, held, waiting ->
            val view = held?.snapshot?.let { setup ->
                val sent = if (waiting.isEmpty()) core.sent else core.sent + waiting.mapNotNull { entry ->
                    entry.message?.let { it.messageId to entry.createdAt }
                }
                setupView(setup, core.runs, sent)
            }
            when {
                view != null -> SetupState(view.snapshot, view.mode, view.turnStarted)
                held == null -> core.runs.lastOrNull { it.preparesWorktree }?.let { SetupState(null, SetupMode.Card, false) }
                else -> null
            }
        }.collect { send(it) }
    }.shared(null)

    companion object {
        private val open = ConcurrentHashMap<ThreadHost, ThreadParts>()

        fun of(host: ThreadHost): ThreadParts = open[host] ?: ThreadParts(host).also { made ->
            open[host] = made
            host.scope.coroutineContext[Job]?.invokeOnCompletion { open.remove(host) }
        }
    }
}

internal val ThreadHost.parts: ThreadParts get() = ThreadParts.of(this)

internal fun setupOf(event: JsonElement): SetupSnapshot? = event.obj()?.let { WireJson.decodeFromJsonElement(SetupSnapshot.serializer(), it) }

/** Each change of a thread's setup, and null once the server has none. */
internal fun EnvironmentConnection.worktreeSetup(threadId: String): Flow<SetupSnapshot?> =
    follow("subscribeWorktreeSetup", buildJsonObject { put("threadId", threadId); put("includeProjectCheck", true) }).map(::setupOf)
        .catch { if (it !is RpcException) throw it }

internal suspend fun EnvironmentConnection.threadFamily(threadId: String): Family {
    val rows = call("orchestration.getThreadFamily", buildJsonObject { put("threadId", threadId); put("compactShell", true) }).obj()?.get("threads").arr().orEmpty()
    return Family(rows.map { WireJson.decodeFromJsonElement(ThreadShell.serializer(), it) }, complete = true)
}

/** Whether [id] is a machine this phone can talk to right now. */
internal fun ThreadHost.reaches(id: String): Boolean = graph.environments.find(id)?.link?.value == Link.Online
