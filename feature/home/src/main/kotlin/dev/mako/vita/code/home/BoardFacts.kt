package dev.mako.vita.code.home

import androidx.compose.runtime.mutableStateMapOf
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.protocol.FileTotals
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.lastChanges
import dev.mako.vita.protocol.taskList
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/** How far an agent is with its own list. */
internal data class PlanProgress(val done: Int, val total: Int, val current: String?)

private const val MostTurns = 200

/** What the thread list does not know and a card tells: the agent's plan, and what a turn changed. Read only for cards on screen. */
internal class BoardFacts(private val store: HomeStore) {
    private val plans = mutableStateMapOf<String, PlanProgress>()
    private val changes = mutableStateMapOf<String, FileTotals>()
    /** In the order they were asked, so that the oldest go first. */
    private val asked = java.util.Collections.synchronizedSet(LinkedHashSet<String>())
    private val turns = Semaphore(2)

    /** What an agent said about its work, with the start of the turn it belongs to. */
    private val words = mutableStateMapOf<String, Pair<Long?, String>>()

    /** What was known when somebody last looked, until its computer tells more. */
    private val before = store.graph.prefs[HomePrefs.doing]

    fun plan(key: String): PlanProgress? = plans[key]

    /** What the agent did in the turn that began at [since], when somebody last looked. */
    fun kept(key: String, since: Long?): KeptDoing? = before[key]?.takeIf { it.since == since }

    /** The next start begins with this. */
    @Synchronized
    fun keep(key: String, since: Long?, said: String?) {
        val plan = plans[key]
        val prefs = store.graph.prefs
        val there = store.snapshot.threads.keys
        prefs[HomePrefs.doing] = prefs[HomePrefs.doing].filterKeys { it in there } + (key to KeptDoing(since, said, plan?.done ?: 0, plan?.total ?: 0))
    }

    /** Without [since] whatever it said last, for a turn that has just ended. */
    fun says(key: String, since: Long?): String? = words[key]?.takeIf { since == null || it.first == since }?.second

    fun changed(key: String, runId: String?): FileTotals? = runId?.let { changes["$key/$it"] }

    /** Follows a working thread until the job is cancelled. */
    fun follow(environmentId: String, threadId: String, key: String, since: Long?): Job = store.scope.launch {
        val connection = store.graph.environments.find(environmentId) ?: return@launch
        connection.work(threadId).map { seen -> seen.state.currentPlan() to seen.words }.distinctUntilChanged().conflate().collect { (list, said) ->
            if (said == null) words -= key else words[key] = since to said
            if (list == null || list.finished) plans -= key else plans[key] = PlanProgress(list.done, list.steps.size, list.current?.let(PlanStep::text))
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

/** The list the running turn works on. It may go on with one an earlier turn wrote, and then only the time tells. */
private fun ThreadState.currentPlan(): TaskList? {
    val run = activeRun ?: return null
    return taskList()?.takeIf { it.runId == null || it.runId == run.id || it.updatedAt >= (run.startedAt ?: run.requestedAt) }
}
