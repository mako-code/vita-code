package dev.mako.vita.protocol

import java.util.IdentityHashMap

/** One entry of the project filter, and one folder of the list grouped by project. */
data class ProjectScope(val key: String, val title: String, val lead: ProjectMember, val members: List<ProjectMember>, val pinned: Boolean, val archived: Boolean) {
    val projectKeys: Set<String> = members.mapTo(HashSet()) { "${it.environmentId}:${it.project.id}" }
}

private const val NoProject = "\u0000no-project"

/** Checkouts of one repository are one entry, and threads without a project are one across all machines. */
fun projectScopes(projects: List<ProjectMember>, mode: ProjectGroupMode): List<ProjectScope> {
    val (scratch, real) = projects.partition { it.project.isScratch }
    val scopes = projectGroups(real, mode).map { group ->
        // A folder added twice is one checkout, but threads of both entries belong here.
        val places = group.members.mapTo(HashSet()) { "${it.environmentId}:${comparablePath(it.project.workspaceRoot)}" }
        val members = real.filter { "${it.environmentId}:${comparablePath(it.project.workspaceRoot)}" in places }
        ProjectScope(group.key, group.label, group.representative, members, group.pinned, group.archived)
    }
    return if (scratch.isEmpty()) scopes else scopes + ProjectScope(NoProject, scratch[0].project.takeIf { it.hasCustomTitle }?.title ?: HomeWords.current.noProject(), scratch[0], scratch, pinned = false, archived = false)
}

/** Remembers the scopes it worked out last. A busy computer changes its threads many times a second and its projects hardly ever. */
class ScopeMemory {
    private class Known(val projects: List<Pair<String, Map<String, ProjectShell>>>, val mode: ProjectGroupMode, val none: String, val scopes: List<ProjectScope>)
    private var last: Known? = null

    /** [projects] are each computer's own, by its id. */
    fun of(projects: List<Pair<String, Map<String, ProjectShell>>>, mode: ProjectGroupMode): List<ProjectScope> {
        val none = HomeWords.current.noProject()
        last?.let { known ->
            val same = known.mode == mode && known.none == none && known.projects.size == projects.size &&
                projects.indices.all { known.projects[it].first == projects[it].first && known.projects[it].second === projects[it].second }
            if (same) return known.scopes
        }
        return projectScopes(projects.flatMap { (id, all) -> all.values.map { ProjectMember(id, it) } }, mode).also { last = Known(projects, mode, none, it) }
    }
}

private fun ThreadShell.touchedAt() = latestUserAuthoredMessageAt ?: createdAt

/** Latest activity first. */
fun sortScopes(scopes: List<ProjectScope>, threads: List<HomeThread>, unsent: Map<String, Long> = emptyMap()): List<ProjectScope> {
    val latest = HashMap<String, Long>()
    threads.forEach { latest.merge(it.projectKey, it.shell.touchedAt(), ::maxOf) }
    unsent.forEach { (key, at) -> latest.merge(key, at, ::maxOf) }
    val at = scopes.associateWithTo(IdentityHashMap(scopes.size)) { scope -> scope.projectKeys.maxOfOrNull { latest[it] ?: Long.MIN_VALUE }?.takeIf { it != Long.MIN_VALUE } ?: scope.members.maxOf { it.project.updatedAt } }
    return scopes.sortedWith(compareByDescending<ProjectScope> { at.getValue(it) }.thenBy { it.title }.thenBy { it.key })
}

/** What a picker offers: no archived projects, and pinned ones first. */
fun pickable(scopes: List<ProjectScope>): List<ProjectScope> = scopes.filter { !it.archived }.sortedByDescending { it.pinned }

/** The saved choice, or null for all projects when it is gone. */
fun chosenScope(scopes: List<ProjectScope>, key: String?): ProjectScope? = key?.let { wanted -> scopes.find { !it.archived && it.key == wanted } }
