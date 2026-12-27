package dev.mako.vita.code.data

import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge

/** What the agents of every computer do, step by step as it happens: how many at a time. It reads the rows of the lists and asks for nothing. */
@OptIn(ExperimentalCoroutinesApi::class)
fun Environments.steps(): Flow<Int> = connections.filterNotNull().flatMapLatest { all -> all.map { it.shell.steps() }.merge() }.flowOn(Dispatchers.Default)

/** The same for all agents of one list, or [only] for the one of a thread. What happened while the computer was away is not told afterwards. */
fun Flow<Shell>.steps(only: String? = null): Flow<Int> = flow {
    var before: Shell? = null
    collect { now ->
        val then = before
        before = now.takeIf { it.live }
        if (then == null || !now.live) return@collect
        val many = if (only != null) stepsTo(now.row(only), then.row(only)) else now.threads.values.sumOf { if (it.lineage.listed) stepsTo(it, then.threads[it.id]) else 0 }
        if (many > 0) emit(many)
    }
}

private fun Shell.row(id: String) = threads[id] ?: helpers[id]

/** Whatever a working agent adds to its thread is a step, and one that tells the user something counts twice. */
private fun stepsTo(now: ThreadShell?, before: ThreadShell?): Int {
    if (now == null || before == null || now === before || now.activeRunId == null) return 0
    val done = (now.itemCount - before.itemCount).coerceAtLeast(0)
    val said = now.latestVisibleMessage.let { it?.role == "assistant" && it.id != before.latestVisibleMessage?.id }
    return if (done > 0 && said) done + 1 else done
}
