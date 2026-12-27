package dev.mako.vita.code.data

import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn

/** [project] is null for a thread without one. Whoever shows it finds the words for that. */
data class ActiveThread(val environmentId: String, val machine: String, val project: String?, val thread: ThreadShell, val status: ThreadStatus)

/** What every agent on every machine is up to right now. */
data class Activity(
    val needsYou: List<ActiveThread> = emptyList(),
    val working: List<ActiveThread> = emptyList(),
    val loaded: Boolean = false,
)

val ThreadStatus.asksForUser: Boolean
    get() = this == ThreadStatus.Approval || this == ThreadStatus.Input || this == ThreadStatus.Action || this == ThreadStatus.Request

val ThreadStatus.busy: Boolean
    get() = this == ThreadStatus.Working || this == ThreadStatus.Preparing || this == ThreadStatus.Waiting

/** The kind of agent a [thread] is with, or its own name for one this computer does not list. */
fun EnvironmentConnection.driver(thread: ThreadShell): String {
    val agent = if (thread.latestRunId != null) thread.providerInstanceId else thread.modelSelection.instanceId
    return config.value.providers().find { it.instanceId == agent }?.driver ?: agent
}

private class Source(val connection: EnvironmentConnection, val shell: Shell, val link: Link)

@OptIn(ExperimentalCoroutinesApi::class)
fun Environments.activity(): Flow<Activity> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) return@flatMapLatest flowOf(Activity(loaded = true))
    combine(all.map { connection -> combine(connection.shell, connection.link) { shell, link -> Source(connection, shell, link) } }) { sources ->
        val needsYou = ArrayList<ActiveThread>()
        val working = ArrayList<ActiveThread>()
        for (source in sources) {
            for (thread in source.shell.threads.values) {
                if (thread.archivedAt != null || thread.deletedAt != null || !thread.lineage.listed) continue
                val status = thread.status(source.link == Link.Online, source.link == Link.Connecting)
                if (!status.asksForUser && !status.busy) continue
                val project = source.shell.projects[thread.projectId]?.title
                val row = ActiveThread(source.connection.id, source.connection.saved.label, project, thread, status)
                if (status.asksForUser) needsYou += row else working += row
            }
        }
        Activity(needsYou, working, loaded = sources.any { it.shell.sequence >= 0 })
    }
}.distinctUntilChanged().flowOn(Dispatchers.Default)
