package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ProjectGrouping
import dev.mako.vita.protocol.GitRef
import dev.mako.vita.protocol.GitStatusReducer
import dev.mako.vita.protocol.ProjectGroupMode
import dev.mako.vita.protocol.ProjectMember
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.agentReady
import dev.mako.vita.protocol.once
import dev.mako.vita.protocol.projectGroups
import dev.mako.vita.protocol.withAgent
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.gitRef
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How new work starts in a project unless the user says otherwise. What agents may do there is not known before the machine has said it. */
internal data class TaskDefaults(val worktree: Boolean, val fromRemote: Boolean, val runtimeMode: String?)

/** The project's own settings win over the machine's, and those over what the repository suggests. */
internal fun taskDefaults(config: ServerConfig?, project: ProjectShell?, file: JsonObject?, projectHasThreads: Boolean): TaskDefaults {
    val settings = config?.settings
    val own = settings?.get("projectSettingsOverrides").obj()?.get(project?.id.orEmpty()).obj()
    fun value(name: String) = own?.get(name) ?: settings?.get(name) ?: file?.get(name)
    val explicit = own?.get("defaultThreadEnvMode").str() ?: project?.defaultThreadEnvMode
    var mode = explicit ?: settings?.get("defaultThreadEnvMode").str() ?: file?.get("defaultThreadEnvMode").str()
    // A project that was only just created has nothing to branch from yet.
    val root = config?.newProjectsRoot?.trimEnd('/')
    if (explicit == null && !projectHasThreads && root != null && project?.workspaceRoot?.trimEnd('/')?.substringBeforeLast('/') == root) mode = "local"
    return TaskDefaults(mode == "worktree", value("newWorktreesStartFromOrigin").bool() == true, config?.defaultRuntimeMode(project?.id))
}

internal suspend fun projectFile(connection: EnvironmentConnection, cwd: String): JsonObject? = runCatching {
    val file = connection.call("projects.readFile", buildJsonObject { put("cwd", cwd); put("relativePath", "t3.json"); put("allowMissing", true) }).obj()
    file?.takeIf { it["exists"].bool() != false }?.get("contents").str()?.let { WireJson.parseToJsonElement(it).obj() }
}.getOrNull()

internal class Refs(val refs: List<GitRef>, val next: Long?, val isRepository: Boolean, val atRoot: Boolean?, val total: Long)

private val branchSpace = Regex("\\s+")

internal suspend fun listRefs(connection: EnvironmentConnection, cwd: String, query: String = "", cursor: Long? = null, limit: Int = 60, refresh: Boolean = false, local: Boolean = false): Refs {
    val answer = connection.call("vcs.listRefs", buildJsonObject {
        put("cwd", cwd)
        if (query.isNotBlank()) put("query", query.trim().replace(branchSpace, "-"))
        if (cursor != null) put("cursor", cursor)
        if (refresh) put("refresh", true)
        put("refKind", if (local) "local" else "all")
        put("limit", limit)
    }).obj()
    return Refs(
        answer?.get("refs").arr().orEmpty().mapNotNull { it.obj() }.map(::gitRef).once("branches") { it.remote to it.name }, answer?.get("nextCursor").long(), answer?.get("isRepo").bool() != false,
        answer?.get("isAtRepositoryRoot").bool(), answer?.get("totalCount").long() ?: 0,
    )
}

/** What a new worktree was to start from and another project has not. */
internal enum class Lacks { Branch, Remote }

/** Which of the choices in [place], made for another project, can't hold in [project]. Nothing where the computer does not say. */
internal suspend fun lacking(connection: EnvironmentConnection, project: ProjectShell, place: TaskPlace): Set<Lacks> = withTimeoutOrNull(8_000) {
    val base = place.branch
    val branch = async {
        val refs = if (base == null) null else runCatching { listRefs(connection, project.workspaceRoot, base) }.getOrNull()?.takeIf { it.isRepository }?.refs
        // From the remote a branch will do that is only there.
        refs != null && refs.none { it.name == base || place.fromRemote && it.remote && it.name.substringAfter('/') == base }
    }
    val remote = async {
        val reducer = GitStatusReducer()
        val status = if (!place.fromRemote) null else runCatching { connection.follow("subscribeVcsStatus", buildJsonObject { put("cwd", project.workspaceRoot) }).mapNotNull { event -> event.obj()?.let(reducer::apply) }.first() }.getOrNull()
        status != null && status.isRepository && !status.hasRemote
    }
    setOfNotNull(Lacks.Branch.takeIf { branch.await() }, Lacks.Remote.takeIf { remote.await() })
}.orEmpty()

internal data class Repository(val name: String, val path: String, val ready: Boolean)

/** The repositories a project keeps track of besides its own folder. */
internal suspend fun trackedRepositories(connection: EnvironmentConnection, projectId: String): List<Repository> = runCatching {
    connection.call("workspace.listFolders", buildJsonObject { put("projectId", projectId) }).obj()?.get("folders").arr().orEmpty().mapNotNull { it.obj() }
        .filter { it["state"].str() == "git" }.map { Repository(it["name"].str().orEmpty(), it["path"].str().orEmpty(), it["hasCommits"].bool() != false) }.once("repositories") { it.path }
}.getOrDefault(emptyList())

/** Every folder a project keeps track of besides its own, repositories or not. */
internal suspend fun projectFolders(connection: EnvironmentConnection, projectId: String): List<Folder> = runCatching {
    connection.call("workspace.listFolders", buildJsonObject { put("projectId", projectId) }).obj()?.get("folders").arr().orEmpty().mapNotNull { it.obj() }
        .filter { it["state"].str() != "missing" }.map { Folder(it["name"].str().orEmpty(), it["path"].str().orEmpty()) }.once("folders") { it.path }
}.getOrDefault(emptyList())

internal fun Graph.groupMode(): ProjectGroupMode = when (prefs[DevicePrefs.projectGrouping]) {
    ProjectGrouping.Repository -> ProjectGroupMode.Repository
    ProjectGrouping.RepositoryPath -> ProjectGroupMode.RepositoryPath
    ProjectGrouping.Separate -> ProjectGroupMode.Separate
}

internal fun EnvironmentConnection.agentReady(projectId: String): Boolean? = agentReady(link.value == Link.Online, config.value, projectId)

/** [project], or the same one on a computer that has an agent for it when [host] is known to have none. */
internal fun withAgent(graph: Graph, all: List<EnvironmentConnection>, host: EnvironmentConnection, project: ProjectShell): Pair<EnvironmentConnection, ProjectShell> {
    if (project.isScratch || host.agentReady(project.id) != false) return host to project
    val asked = ProjectMember(host.id, project)
    val group = projectGroups(all.flatMap { one -> one.shell.value.projects.values.filter { !it.isScratch }.map { ProjectMember(one.id, it) } }, graph.groupMode())
        .find { group -> group.members.any { it.environmentId == host.id && it.project.id == project.id } } ?: return host to project
    val best = withAgent(asked, group.members) { member -> all.find { it.id == member.environmentId }?.agentReady(member.project.id) }
    return (all.find { it.id == best.environmentId } ?: host) to best.project
}

/** The same project on another machine: by repository, then folder, then name. */
internal fun counterpart(project: ProjectShell, on: EnvironmentConnection): ProjectShell? {
    val there = on.shell.value.projects.values.filter { it.archivedAt == null }
    val folder = project.workspaceRoot.trimEnd('/').substringAfterLast('/')
    return project.repositoryIdentity?.groupingKey?.let { key -> there.find { it.repositoryIdentity?.groupingKey == key } }
        ?: there.find { it.workspaceRoot.trimEnd('/').substringAfterLast('/') == folder }
        ?: there.find { it.title.equals(project.title, ignoreCase = true) }
}

/** "main", "a new worktree from main": where the work happens, the way one would say it. */
internal fun placeWords(place: TaskPlace, checkedOut: String?, defaultBranch: String?): String {
    val from = place.branch ?: defaultBranch ?: "…"
    return when {
        place.pullRequest != null -> Language.resources.getString(R.string.composer_the_worktree_of, place.pullRequest.orEmpty().substringAfterLast('/').let { if (it.all(Char::isDigit)) "#$it" else it })
        place.newWorktree -> if (place.fromRemote) Language.resources.getString(R.string.composer_a_new_worktree_from_remote, from) else Language.resources.getString(R.string.composer_a_new_worktree_from, from)
        place.worktreePath != null -> Language.resources.getString(R.string.composer_the_worktree_of, place.branch ?: place.worktreePath.orEmpty().substringAfterLast('/'))
        else -> place.switchTo ?: place.branch ?: checkedOut ?: Language.resources.getString(R.string.composer_its_current_branch)
    }
}
