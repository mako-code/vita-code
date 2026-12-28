package dev.mako.vita.code.home

import androidx.compose.runtime.mutableStateMapOf
import dev.mako.vita.code.data.Glimpse
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.pairing
import dev.mako.vita.protocol.FileTotals
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.StepPosition
import dev.mako.vita.protocol.lastChanges
import dev.mako.vita.protocol.taskList
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** How far an agent is with its own list. */
@Serializable
internal data class PlanProgress(val done: Int, val total: Int, val current: String?, val updatedAt: Long = 0, val ordinal: Long = 0) {
    @Transient val position = StepPosition(done, current, updatedAt, ordinal)
}

/** Keep the last known agent update while a card is off screen. A new observation
 * replaces both the words and the checklist, even when the agent cleared them. */
internal class HomeProgress(private val prefs: Prefs) {
    private val working = mutableStateMapOf<String, KeptDoing>().apply {
        putAll(prefs[HomePrefs.doing].filterValues { it.runId != null && it.pairing != null })
    }

    operator fun get(key: String, runId: String?): KeptDoing? =
        if (runId == null) null else working[key]?.takeIf { it.runId == runId }

    @Synchronized
    fun show(key: String, update: KeptDoing, current: () -> Boolean = { true }): Boolean {
        if (!current() || working[key] == update) return false
        working[key] = update
        return true
    }

    /** Save only the agent's own update. Helper summaries stay in memory. */
    @Synchronized
    fun save(key: String, runId: String, threads: Map<String, HomeThread>) {
        if (working.size > MostTurns) working.entries.removeAll { (id, value) -> threads[id]?.shell?.activeRunId != value.runId }
        val entry = this[key, runId] ?: return
        if (threads[key]?.shell?.activeRunId != runId) return
        val previous = prefs[HomePrefs.doing]
        if (previous[key] == entry) return
        prefs[HomePrefs.doing] = previous.filter { (id, value) ->
            value.runId != null && threads[id]?.shell?.activeRunId == value.runId
        } + (key to entry)
    }

    @Synchronized
    fun retain(paired: Set<String>) {
        working.entries.removeAll { it.value.pairing !in paired }
        val saved = prefs[HomePrefs.doing]
        if (saved.values.any { it.pairing !in paired }) prefs[HomePrefs.doing] = saved.filterValues { it.pairing in paired }
    }
}

private const val MostTurns = 200

/** What the thread list does not know and a card tells: the agent's plan, and what a turn changed. Read only for cards on screen. */
internal class BoardFacts(private val store: HomeStore) {
    private val changes = mutableStateMapOf<String, FileTotals>()
    /** In the order they were asked, so that the oldest go first. */
    private val asked = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val turns = Semaphore(2)

    val progress = HomeProgress(store.graph.prefs)

    fun changed(key: String, runId: String?): FileTotals? = runId?.let { changes["$key/$it"] }

    /** A shared glance can be a little older than the row that asked for it. */
    fun follow(environmentId: String, threadId: String, key: String, runId: String): Job = store.scope.launch {
        val connection = store.graph.environments.find(environmentId) ?: return@launch
        val pairing = connection.saved.pairing
        var changed = false
        try {
            connection.work(threadId).mapNotNull { it.forRun(runId, pairing) }.distinctUntilChanged().conflate().collect { latest ->
                val fresh = progress.show(key, latest) {
                    store.graph.environments.find(environmentId) === connection &&
                        connection.shell.value.threads[threadId]?.activeRunId == runId
                }
                if (fresh) changed = true
            }
        } finally {
            if (changed) progress.save(key, runId, store.snapshot.threads)
        }
    }

    /** Reads once what the last turn changed, two threads at a time. */
    suspend fun wantChanges(environmentId: String, threadId: String, key: String, runId: String) {
        val id = "$key/$runId"
        if (id in changes || !asked.add(id)) return
        if (asked.size > MostTurns) synchronized(asked) { asked.first().let { old -> asked -= old; changes -= old } }
        var read = false
        try {
            turns.withPermit {
                val connection = store.graph.environments.find(environmentId) ?: return
                withTimeoutOrNull(20_000) {
                    coroutineScope {
                        val session = ThreadSession(connection, threadId, ThreadCache.of(store.graph.context))
                        val running = launch { session.run() }
                        // The saved copy is enough when it already knows this turn's end.
                        val state = session.state.first { state -> session.phase.value == ThreadPhase.Live && state.live || state.runs.any { it.id == runId && !it.active } }
                        running.cancel()
                        state.lastChanges()?.let { changes[id] = it }
                        read = true
                    }
                }
            }
        } finally {
            // Left the screen or the computer was away. It may be asked again.
            if (!read) asked -= id
        }
    }
}

/** Only a checklist and the agent's own words from this exact run can seed a Home row. */
internal fun Glimpse.forRun(runId: String, pairing: String): KeptDoing? {
    val run = state.activeRun?.takeIf { it.id == runId } ?: return null
    val plan = state.taskList()?.takeIf { it.belongsTo(run) && !it.finished }?.let {
        PlanProgress(it.done, it.steps.size, it.current?.text, it.updatedAt, it.ordinal)
    }
    return KeptDoing(runId, words, plan, pairing)
}
