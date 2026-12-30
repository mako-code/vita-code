package dev.mako.vita.code.data

import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.TurnUse
import dev.mako.vita.protocol.UsageSpan
import dev.mako.vita.protocol.UsageSummary
import dev.mako.vita.protocol.UsageWindow
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.readTurns
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What a computer is asked for. Whatever the page shows is cut from these, so going from one period to another asks nothing. */
enum class UsageAsk {
    /** By the hour. Both days, since a limit of a few hours may have begun before midnight. */
    Today, Yesterday,
    /** Days: a month and the month before it. */
    Recent,
    /** Days: more than any computer keeps by itself. */
    Ever,
    /** How many sessions there were. One goes on over days, so nobody can add them up, and each period is asked for by itself. */
    Sessions7, Sessions30, Sessions90;

    /** Of these only the count is kept. The rest is in the others. */
    val counts: Boolean get() = this >= Sessions7

    fun window(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): UsageWindow = when (this) {
        Today -> UsageWindow.hoursOf(now.atZone(zone).toLocalDate(), now, zone)
        Yesterday -> UsageWindow.hoursOf(now.atZone(zone).toLocalDate().minusDays(1), now, zone)
        Recent -> UsageWindow.last(60, now, zone)
        Ever -> UsageWindow.last(730, now, zone)
        Sessions7 -> UsageWindow.last(7, now, zone)
        Sessions30 -> UsageWindow.last(30, now, zone)
        Sessions90 -> UsageWindow.last(90, now, zone)
    }
}

/** What the days or hours of a period are cut from. */
val UsageSpan.ask: UsageAsk get() = if (this == UsageSpan.Today) UsageAsk.Today else if (far) UsageAsk.Ever else UsageAsk.Recent

/** Where the sessions of a period are counted. */
val UsageSpan.sessions: UsageAsk
    get() = when (this) {
        UsageSpan.Today -> UsageAsk.Today
        UsageSpan.Week -> UsageAsk.Sessions7
        UsageSpan.Month -> UsageAsk.Sessions30
        UsageSpan.Quarter -> UsageAsk.Sessions90
        UsageSpan.All -> UsageAsk.Ever
    }

/** Everything a period needs of a computer, what is seen first before the rest. */
val UsageSpan.asks: List<UsageAsk> get() = (listOf(UsageAsk.Recent, UsageAsk.Today) + ask + sessions + UsageAsk.Yesterday).distinct()

/** One computer's answer. The last good one stays while a new one is on its way. */
data class MachineUsage(val summary: UsageSummary? = null, val window: UsageWindow? = null, val loading: Boolean = false, val failed: Boolean = false, val readAt: Long = 0) {
    /** The day the hours are of. An answer from before the app was started has only the time it was read. */
    val day: LocalDate? get() = if (summary == null) null else window?.since ?: Instant.ofEpochMilli(readAt).atZone(ZoneId.systemDefault()).toLocalDate()
}

/** The turns of one thread, read when it was last changed at [stamp]. [root] is the thread the user sees it under. */
@Serializable
data class ThreadTurns(val stamp: Long, val root: String, val projectId: String, val title: String, val turns: List<TurnUse>) {
    fun helps(id: String) = root != id
}

/** The threads of one computer as far as they were read, back to [since]. */
data class MachineTurns(val threads: Map<String, ThreadTurns> = emptyMap(), val since: Long = Long.MAX_VALUE, val loading: Boolean = false, val done: Int = 0, val all: Int = 0, val failed: Boolean = false, val readAt: Long = 0, /** Older threads that were left out. */ val left: Int = 0)

/** Usage totals and limit checks. They stay on the phone, so the page is never empty while a computer reads its files. */
class UsageStore private constructor(private val graph: Graph) {
    private val _answers = MutableStateFlow<Map<Pair<String, UsageAsk>, MachineUsage>>(emptyMap())
    val answers: StateFlow<Map<Pair<String, UsageAsk>, MachineUsage>> = _answers.asStateFlow()

    private val _turns = MutableStateFlow<Map<String, MachineTurns>>(emptyMap())
    val turns: StateFlow<Map<String, MachineTurns>> = _turns.asStateFlow()

    /** Computers whose last limits check failed. */
    private val _limitsFailed = MutableStateFlow<Set<String>>(emptySet())
    val limitsFailed: StateFlow<Set<String>> = _limitsFailed.asStateFlow()

    /** The computers whose numbers count. Null is all of them. */
    val computers = MutableStateFlow<Set<String>?>(null)

    private val locks = HashMap<String, Mutex>()
    private val limitsChecked = HashMap<String, Long>()
    private val saving = Mutex()
    private val known = CompletableDeferred<Unit>()

    init {
        // A computer that is gone counts no more. When none of those chosen is left, all of them do again, and one alone always does: there is nothing to choose.
        graph.scope.launch(Dispatchers.Default) {
            graph.environments.connections.collect { all ->
                val here = all?.mapTo(HashSet()) { it.id } ?: return@collect
                _answers.update { answers -> answers.filterKeys { it.first in here } }
                _turns.update { turns -> turns.filterKeys { it in here } }
                _limitsFailed.update { it.intersect(here) }
                synchronized(limitsChecked) { limitsChecked.keys.retainAll(here) }
                computers.update { chosen -> if (chosen == null || here.size < 2) null else chosen.intersect(here).takeUnless { it.containsAll(here) || it.isEmpty() && chosen.isNotEmpty() } }
            }
        }
        graph.scope.launch(Dispatchers.IO) {
            // The saved computers are read first.
            val here = graph.environments.connections.first { it != null }.orEmpty().map { it.id }
            for (id in here) {
                val saved = UsageFiles.read(graph.context, id, Saved.serializer()) ?: continue
                if (graph.environments.find(id) == null) continue
                val answers = saved.answers.mapNotNull { one -> UsageAsk.entries.find { it.name == one.ask }?.let { (id to it) to MachineUsage(one.summary, readAt = one.readAt) } }.toMap()
                // What a computer has said in the meantime is newer.
                _answers.update { if (graph.environments.find(id) == null) it else answers + it }
                _turns.update { if (graph.environments.find(id) == null) it else mapOf(id to MachineTurns(saved.turns)) + it }
            }
            known.complete(Unit)
        }
    }

    @Serializable
    private class SavedAnswer(val ask: String, val readAt: Long, val summary: UsageSummary)

    @Serializable
    private class Saved(val answers: List<SavedAnswer> = emptyList(), val turns: Map<String, ThreadTurns> = emptyMap())

    private fun save(id: String) = graph.scope.launch(Dispatchers.IO) {
        saving.withLock {
            val since = System.currentTimeMillis() - TurnDays * 86_400_000L
            val saved = Saved(
                _answers.value.filterKeys { it.first == id }.mapNotNull { (key, answer) -> answer.summary?.takeIf { it.settled }?.let { SavedAnswer(key.second.name, answer.readAt, it) } },
                _turns.value[id]?.threads.orEmpty().filterValues { it.stamp >= since },
            )
            if (id == ExampleWorld.Id) return@withLock
            UsageFiles.write(graph.context, id, Saved.serializer(), saved)
            // A computer that was removed in the meantime leaves nothing behind.
            if (graph.environments.find(id) == null) UsageFiles.forget(graph.context, id)
        }
    }

    private fun lock(id: String) = synchronized(locks) { locks.getOrPut(id, ::Mutex) }

    /** Goes on when the page that asked is left, so that nothing is read twice or stays half read. */
    private suspend fun apart(work: suspend () -> Unit) = graph.scope.launch(Dispatchers.Default) { work() }.join()

    /** Reads usage. A first read shows quick partial totals before the finished scan. */
    suspend fun load(connection: EnvironmentConnection, ask: UsageAsk, window: UsageWindow = ask.window(), force: Boolean = false) = apart { read(connection, ask, window, force) }

    /** A changed grant invalidates every cached time window for this computer. Leave
     * unrelated machines and the separately collected thread history alone. */
    fun invalidateUsage(id: String) {
        graph.scope.launch(Dispatchers.Default) {
            lock("usage:$id").withLock {
                known.await()
                _answers.update { answers -> answers.filterKeys { it.first != id } }
                save(id)
            }
        }
    }

    private suspend fun read(connection: EnvironmentConnection, ask: UsageAsk, window: UsageWindow, force: Boolean) = lock("usage:${connection.id}").withLock {
        known.await()
        val key = connection.id to ask
        val known = _answers.value[key]
        if (!force && known?.summary != null && !known.failed && known.window?.since == window.since && System.currentTimeMillis() - known.readAt < FreshMs) return@withLock
        fun show(change: (MachineUsage) -> MachineUsage) = _answers.update {
            if (graph.environments.find(connection.id) !== connection) it else it + (key to change(it[key] ?: MachineUsage()))
        }
        show { it.copy(loading = true, failed = false) }
        val input = window.input(connection.config.value.settings()["usageModelFilter"])
        suspend fun ask(base: UsageSummary?, vararg more: Pair<String, JsonElement>): UsageSummary {
            val revision = listOfNotNull(base?.revision?.let { "ifRevision" to JsonPrimitive(it) })
            return UsageSummary.read(connection.call("server.getUsageSummary", JsonObject(input + more + revision)))?.over(base)?.let { if (ask.counts) it.copy(buckets = emptyList()) else it } ?: throw java.io.IOException("No usage")
        }
        val stale = if (force) emptyArray() else arrayOf<Pair<String, JsonElement>>("maxStaleMs" to JsonPrimitive(60_000))
        // An unchanged answer can only be told apart from the same stretch of time.
        var base = known?.summary?.takeIf { known.window == window }
        attempt {
            // New prices first, so the scan that follows already uses them.
            if (force && ask == UsageAsk.Recent) attempt { connection.call("server.refreshUsageRates") }
            // Quick and partial numbers are better than none, and worse than those of an hour ago.
            if (known?.summary == null && !force) {
                attempt { ask(null, "provisional" to JsonPrimitive(true)) }.onSuccess { quick ->
                    base = quick
                    show { it.copy(summary = quick, window = window) }
                }
            }
            if (base == null || force || base?.settled == false || base === known?.summary) {
                val read = ask(base, *stale)
                if (read.settled || known?.summary == null) show { it.copy(summary = read, window = window) }
                base = read
            }
            if (base?.settled == false) {
                val finished = ask(base, "awaitRefresh" to JsonPrimitive(true), *stale)
                show { it.copy(summary = finished, window = window) }
            }
        }.onSuccess { show { it.copy(loading = false, readAt = System.currentTimeMillis()) }; save(connection.id) }.onFailure { show { it.copy(loading = false, failed = true) } }
    }

    /**
     * Reads what went into each turn of the threads that did something since [since]. A thread that has not changed is
     * not asked for again. Its helpers are threads of their own, and count for the one that started them.
     */
    suspend fun loadTurns(connection: EnvironmentConnection, since: Long, force: Boolean = false) = apart { readTurnsOf(connection, since, force) }

    private suspend fun readTurnsOf(connection: EnvironmentConnection, since: Long, force: Boolean) = lock("turns:${connection.id}").withLock {
        known.await()
        val id = connection.id
        val before = _turns.value[id] ?: MachineTurns()
        if (!force && !before.failed && before.since <= since && System.currentTimeMillis() - before.readAt < FreshMs) return@withLock
        fun show(change: (MachineTurns) -> MachineTurns) = _turns.update {
            if (graph.environments.find(id) !== connection) it else it + (id to change(it[id] ?: before))
        }
        show { it.copy(loading = true, failed = false, done = 0, all = 0) }
        val read = java.util.concurrent.ConcurrentHashMap(before.threads)
        val asked = attempt {
            val rows = connection.shell.value.threads.values
            val archived = attempt { connection.archivedThreads() }.getOrDefault(emptyList())
            val near = (rows + archived).distinctBy { it.id }.filter { it.changed >= since && it.deletedAt == null }
            val (roots, helpers) = near.partition { it.lineage.relationshipToParent != "subagent" }
            val wanted = roots.sortedByDescending { it.changed }
            val taken = wanted.take(MostThreads)
            val families = connection.joinsFamilies
            val stale = taken.filter { read[it.id]?.stamp != it.changed }
            show { it.copy(all = stale.size) }
            val next = AtomicInteger()
            val children = if (families) emptyMap() else helpers.groupBy { it.lineage.rootThreadId }
            suspend fun loadFamily(root: ThreadShell) {
                val family = if (families) familyOf(connection, root.id) else children[root.id].orEmpty()
                for (helper in family) {
                    if (helper.lineage.relationshipToParent != "subagent" || helper.lineage.rootThreadId != root.id) continue
                    if (read[helper.id]?.stamp != helper.changed) {
                        read[helper.id] = ThreadTurns(helper.changed, root.id, root.projectId, root.title, turnsOf(connection, helper.id))
                    }
                }
                read[root.id] = ThreadTurns(root.changed, root.id, root.projectId, root.title, turnsOf(connection, root.id))
            }
            // Only keep as many workers and decoded families alive as can use the connection.
            coroutineScope {
                repeat(minOf(AtOnce, stale.size)) {
                    launch {
                        while (true) {
                            val root = stale.getOrNull(next.getAndIncrement()) ?: break
                            // One thread that cannot be read does not keep the others back.
                            attempt { loadFamily(root) }
                            show { it.copy(done = it.done + 1) }
                        }
                    }
                }
            }
            if (stale.isNotEmpty() && stale.none { read[it.id]?.stamp == it.changed }) throw java.io.IOException("No thread could be read")
            // Gone from the computer means gone from the list, unless it only keeps back threads that were settled long ago.
            val there = (rows + archived).mapTo(HashSet()) { it.id }
            if (connection.shell.value.let { it.live && it.olderSettled == null }) read.entries.removeIf { (_, one) -> one.root !in there }
            wanted.size - taken.size
        }
        asked.onSuccess { left -> show { it.copy(threads = HashMap(read), since = minOf(since, before.since), loading = false, readAt = System.currentTimeMillis(), left = left) }; save(id) }
            .onFailure { show { it.copy(threads = HashMap(read), loading = false, failed = true) } }
    }

    /**
     * The same for one thread and its helpers, for whoever is in it. [threadId] can be a helper itself, and is then all there
     * is. What has not changed since it was read is not asked for again, unless an agent is at work there.
     */
    suspend fun loadThread(connection: EnvironmentConnection, threadId: String): Map<String, ThreadTurns> {
        known.await()
        val rows = connection.shell.value.threads
        val root = rows[threadId] ?: attempt { connection.archivedThreads() }.getOrNull()?.find { it.id == threadId } ?: throw java.io.IOException("No thread")
        val helpers = if (root.lineage.relationshipToParent == "subagent") emptyList()
        else (if (connection.joinsFamilies) familyOf(connection, root.id) else rows.values.toList())
            .filter { it.id != root.id && it.lineage.relationshipToParent == "subagent" && it.lineage.rootThreadId == root.id }
        val before = _turns.value[connection.id]?.threads.orEmpty()
        val gate = Semaphore(AtOnce)
        val read = coroutineScope {
            (listOf(root) + helpers).map { thread ->
                async {
                    val had = before[thread.id]?.takeIf { it.stamp == thread.changed && thread.activeRunId == null }
                    thread.id to (had ?: gate.withPermit { ThreadTurns(thread.changed, root.id, root.projectId, root.title, turnsOf(connection, thread.id)) })
                }
            }.awaitAll().toMap()
        }
        return read
    }

    private suspend fun turnsOf(connection: EnvironmentConnection, thread: String): List<TurnUse> =
        readTurns(connection.call("orchestration.getThreadProjection", buildJsonObject {
            put("threadId", thread)
            putJsonArray("fields") { add("providerTurns"); add("providerThreads") }
        }).obj() ?: throw java.io.IOException("No thread"))

    private suspend fun familyOf(connection: EnvironmentConnection, root: String): List<ThreadShell> =
        connection.call("orchestration.getThreadFamily", buildJsonObject { put("threadId", root) }).obj()?.get("threads").arr().orEmpty().mapNotNull { row ->
            runCatching { WireJson.decodeFromJsonElement(ThreadShell.serializer(), row) }.getOrNull()
        }

    /** The computer tells a thread and its helpers in one answer. */
    private val EnvironmentConnection.joinsFamilies: Boolean get() = config.value?.capabilities?.get("shellThreadFamilies").bool() == true

    private val ThreadShell.changed: Long get() = maxOf(latestRunStartedAt ?: 0, latestRunCompletedAt ?: 0).takeIf { it > 0 } ?: updatedAt

    /** Asks providers for their limits again. By itself this happens at most every five minutes. */
    suspend fun checkLimits(connections: List<EnvironmentConnection>, byHand: Boolean) = coroutineScope {
        connections.map { connection ->
            async {
                lock("limits:${connection.id}").withLock {
                    val last = synchronized(limitsChecked) { limitsChecked[connection.id] ?: 0 }
                    if (!byHand && System.currentTimeMillis() - last < LimitsPauseMs) return@withLock
                    val failed = attempt { connection.call("server.refreshProviders", buildJsonObject { put("limitsOnly", true); put("fresh", byHand) }) }.isFailure
                    if (graph.environments.find(connection.id) === connection) {
                        synchronized(limitsChecked) { limitsChecked[connection.id] = System.currentTimeMillis() }
                        _limitsFailed.update { if (failed) it + connection.id else it - connection.id }
                    }
                }
            }
        }.awaitAll()
    }

    companion object {
        /** As long as computers keep their history by themselves. */
        const val TurnDays = 92
        private const val FreshMs = 2 * 60_000L
        private const val LimitsPauseMs = 5 * 60_000L
        private const val AtOnce = 4
        private const val MostThreads = 400
        fun of(graph: Graph): UsageStore = graph.kept(UsageStore::class.java) { UsageStore(graph) }
    }
}
