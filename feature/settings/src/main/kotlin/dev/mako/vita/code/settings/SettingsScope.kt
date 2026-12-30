package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ProjectGrouping
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.protocol.ProjectGroup
import dev.mako.vita.protocol.ProjectGroupMode
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.projectGroups
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One paired computer as the settings screens see it. */
@Immutable
data class Machine(
    val connection: EnvironmentConnection,
    val link: Link,
    val config: ServerConfig?,
    /** What this phone may do there. Null until the computer has said. */
    val granted: Set<String>?,
    val projects: Map<String, ProjectShell>,
    // Keep the label a user saw when a confirmation was opened, even if the host later renames itself.
    val label: String = connection.saved.label,
) {
    val id: String get() = connection.id
    val ready: Boolean get() = link == Link.Online && config != null
    val pending: Boolean get() = link == Link.Connecting || (link == Link.Online && config == null)
    val settings: JsonObject get() = config.settings()
    val policy: ManagedPolicy? get() = ManagedPolicy.of(config)
    fun may(scope: Scope): Boolean = granted?.contains(scope.wire) == true
}

/** Which computers and project the settings pages are about, and what they hold. */
@Immutable
data class ScopeState(
    val machines: List<Machine> = emptyList(),
    val selectedIds: Set<String>? = null,
    val projectKey: String? = null,
    val groups: List<ProjectGroup> = emptyList(),
) {
    val available: List<Machine> = machines.filter { it.ready }
    val selected: List<Machine> = available.filter { selectedIds == null || it.id in selectedIds }
    val pending: Boolean get() = available.isEmpty() && machines.any { it.pending && (selectedIds == null || it.id in selectedIds) }
    val project: ProjectGroup? = groups.find { it.key == projectKey }
    val projectSelected: Boolean get() = projectKey != null
    val filtered: Boolean get() = selectedIds != null || projectKey != null

    /** Projects with a checkout on a selected computer. */
    val offered: List<ProjectGroup> get() = groups.filter { group -> group.members.any { member -> selected.any { it.id == member.environmentId } } }

    val targets: List<SettingsTarget> = if (projectKey == null) {
        selected.map { SettingsTarget(it.id, it.label, null, it.settings, it.policy) }
    } else {
        project?.members.orEmpty().mapNotNull { member ->
            val machine = selected.find { it.id == member.environmentId } ?: return@mapNotNull null
            SettingsTarget(machine.id, machine.label, member.project.id, machine.settings, machine.policy)
        }
    }

    fun mayWrite(ids: Collection<String> = targets.map { it.environmentId }): Boolean =
        ids.isNotEmpty() && ids.all { id -> available.find { it.id == id }?.may(Scope.SettingsWrite) == true }
}

/** The computers a page about each of them shows, whatever is chosen under "Applies to". */
internal fun ScopeState.everywhere(): ScopeState = copy(selectedIds = null, projectKey = null)

data class SaveFailure(val label: String, val message: String)

/** The scope and every write in flight, shared by all settings pages and gone once the last one closes. */
@Stable
class SettingsScope private constructor(private val graph: Graph) {
    private class Pending(val targets: List<Pair<String, String?>>, val patch: JsonObject)

    private val selection = MutableStateFlow<Pair<Set<String>?, String?>>(null to null)

    /** What was saved but has not come back in the configuration yet, by computer. */
    private val ahead = MutableStateFlow<Map<String, List<JsonObject>>>(emptyMap())
    private val queue = ArrayDeque<Pending>()
    private var sending = false
    private var pages = 0

    /** Changes that some computer refused. Several pages can be open at once and only one of them tells the user. */
    val failures = Channel<List<SaveFailure>>(Channel.UNLIMITED)

    /** A server that was added a moment ago, by computer and name. The page of the tools signs in to it if it can. */
    var addedTool by mutableStateOf<Pair<String, String>?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    private val machines: Flow<List<Machine>> = graph.environments.connections.flatMapLatest { all ->
        if (all.isNullOrEmpty()) return@flatMapLatest flowOf(emptyList())
        combine(all.map(::machine)) { it.toList() }
    }

    private fun machine(connection: EnvironmentConnection): Flow<Machine> = combine(
        connection.link, connection.config, connection.scopes, connection.shell.map { it.projects }.distinctUntilChanged(), ahead,
    ) { link, config, granted, projects, ahead -> machine(connection, link, config, granted, projects, ahead) }
        .combine(connection.record.map { it.label }.distinctUntilChanged()) { current, label ->
            if (current.label == label) current else current.copy(label = label)
        }

    private fun machine(connection: EnvironmentConnection, link: Link, config: ServerConfig?, granted: Set<String>?, projects: Map<String, ProjectShell>, ahead: Map<String, List<JsonObject>>): Machine {
        val shown = ahead[connection.id].orEmpty().fold(config.settings()) { settings, patch -> applySettings(settings, patch) }
        return Machine(connection, link, if (shown === config.settings()) config else config?.copy(settings = shown), granted, projects)
    }

    /** The computers as they are at this moment, so that a page is not built without them first. */
    private fun atOnce() = ScopeState(graph.environments.connections.value.orEmpty().map { machine(it, it.link.value, it.config.value, it.scopes.value, it.shell.value.projects, emptyMap()) })

    val state: StateFlow<ScopeState> = combine(machines, selection, graph.prefs.flow(DevicePrefs.projectGrouping)) { machines, (ids, project), grouping ->
        val members = machines.flatMap { machine -> machine.projects.values.map { ProjectMember(machine.id, it) } }
        ScopeState(machines, ids, project, projectGroups(members, grouping.mode))
    }.flowOn(Dispatchers.Default).stateIn(graph.scope, SharingStarted.WhileSubscribed(5_000), atOnce())

    fun selectAll() = selection.update { null to it.second }

    fun toggle(id: String) = selection.update { (ids, project) ->
        toggleEnvironment(ids, state.value.available.map { it.id }.toSet(), state.value.machines.map { it.id }.toSet(), id) to project
    }

    fun selectProject(key: String?) = selection.update { it.first to key }

    fun pageOpened() {
        pages++
    }

    fun pageClosed() {
        pages--
        if (pages == 0) selection.value = null to null
    }

    /**
     * Changes settings everywhere in the scope. The screen shows the new value at once. Edits made while
     * a change is on its way wait for it, join into one, and go out after it.
     */
    fun write(patch: JsonObject, targets: List<SettingsTarget> = state.value.targets) {
        if (!state.value.mayWrite(targets.map { it.environmentId })) return
        val places = targets.map { it.environmentId to it.projectId }
        // Somebody who goes on typing while a computer is away means all of it for that one, too.
        waiting.forEach { (at, one) -> patch[at.first]?.let { if (one.together.containsAll(places)) one.value = joined(at.first, one.value, it) } }
        synchronized(queue) {
            val last = queue.lastOrNull()
            if (last != null && last.targets == places) queue.removeLast()
            queue.addLast(Pending(places, if (last != null && last.targets == places) joined(last.patch, patch) else patch))
            if (sending) return
            sending = true
        }
        graph.scope.launch { drain() }
    }

    /** A value for a place whose computer was just away, the one it replaces, and all places it was meant for. */
    private class Waiting(val over: JsonElement?, val together: Set<Pair<String, String?>>, var value: JsonElement)

    private val waiting = HashMap<Triple<String, String, String?>, Waiting>()

    /** Like [write], for what somebody typed or turned. Where it can't go now it waits for [sendTyped]. */
    fun writeTyped(key: String, value: JsonElement, targets: List<SettingsTarget>) {
        val (here, away) = targets.partition { state.value.mayWrite(listOf(it.environmentId)) }
        if (here.isNotEmpty()) write(change(key, value), here)
        val together = targets.mapTo(HashSet()) { it.environmentId to it.projectId }
        away.forEach { waiting[Triple(key, it.environmentId, it.projectId)] = Waiting(it.effective[key], together, value) }
    }

    /** Sends what waited for [targets], unless the value was changed there meanwhile. */
    suspend fun sendTyped(key: String, targets: List<SettingsTarget>) = targets.forEach { target ->
        val place = Triple(key, target.environmentId, target.projectId)
        if (place !in waiting || !state.value.mayWrite(listOf(target.environmentId))) return@forEach
        // A computer counts as back before it has told its settings anew, so what is known here can be from before.
        val now = attempt { graph.environments.find(target.environmentId)?.call("server.getConfig").obj()?.get("settings").obj() }.getOrNull() ?: return@forEach
        val one = waiting.remove(place) ?: return@forEach
        if (target.copy(stored = now).effective[key] == one.over) write(change(key, one.value), listOf(target))
    }

    private suspend fun drain() {
        while (true) {
            val next = synchronized(queue) { queue.removeFirstOrNull().also { if (it == null) sending = false } } ?: return
            // Read again here, because a project's entry is replaced whole and must include the last change.
            val fresh = next.targets.mapNotNull { (id, project) ->
                val connection = graph.environments.find(id)?.takeIf { it.config.value != null } ?: return@mapNotNull null
                SettingsTarget(id, connection.saved.label, project, currentSettings(connection))
            }
            send(planSettings(fresh, next.patch))
        }
    }

    private fun currentSettings(connection: EnvironmentConnection): JsonObject =
        ahead.value[connection.id].orEmpty().fold(connection.config.value.settings(), ::applySettings)

    /** Gives up the selected project's own values for [keys]. False when that can't be done now. */
    fun reset(keys: Set<String>): Boolean {
        val state = state.value
        // A change still on its way would bring the project's values straight back.
        if (!state.mayWrite() || synchronized(queue) { sending }) return false
        graph.scope.launch { send(planSettingsReset(state.targets, keys)) }
        return true
    }

    /** Sends [patch] to one computer, for lists that show every computer's own value. */
    fun writeTo(environmentId: String, patch: JsonObject) {
        graph.scope.launch { send(listOf(SettingsWrite(environmentId, patch))) }
    }

    /** Sends all [writes] side by side and reports together what was refused. */
    suspend fun send(writes: List<SettingsWrite>): Boolean {
        val refused = coroutineScope { writes.map { write -> async { send(write) } }.awaitAll() }.filterNotNull()
        if (refused.isNotEmpty()) failures.send(refused)
        return refused.isEmpty()
    }

    private suspend fun send(write: SettingsWrite): SaveFailure? {
        val connection = graph.environments.find(write.environmentId) ?: return null
        ahead.update { it + (write.environmentId to it[write.environmentId].orEmpty() + write.patch) }
        fun settle() = ahead.update { all ->
            val left = all[write.environmentId].orEmpty() - write.patch
            if (left.isEmpty()) all - write.environmentId else all + (write.environmentId to left)
        }
        return try {
            connection.call("server.updateSettings", buildJsonObject { put("patch", write.patch) })
            graph.scope.launch {
                withTimeoutOrNull(2_000) { connection.config.first { config -> config.settings().let { applySettings(it, write.patch) == it } } }
                settle()
            }
            null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            settle()
            SaveFailure(connection.saved.label, error.message.orEmpty())
        }
    }

    companion object {
        fun of(graph: Graph): SettingsScope = graph.kept(SettingsScope::class.java) { SettingsScope(graph) }
    }
}

val ProjectGrouping.mode: ProjectGroupMode
    get() = when (this) {
        ProjectGrouping.Repository -> ProjectGroupMode.Repository
        ProjectGrouping.RepositoryPath -> ProjectGroupMode.RepositoryPath
        ProjectGrouping.Separate -> ProjectGroupMode.Separate
    }

@Composable
fun rememberSettingsScope(): SettingsScope {
    val graph = LocalGraph.current
    val scope = remember(graph) { SettingsScope.of(graph) }
    // The settings stay in memory as a place. Somewhere else they are as good as closed.
    val shown = LocalTabShown.current
    if (shown) DisposableEffect(scope) {
        scope.pageOpened()
        onDispose { scope.pageClosed() }
    }
    return scope
}

@Composable
fun SettingsScope.observe(): State<ScopeState> = state.collectAsStateWithLifecycle()
