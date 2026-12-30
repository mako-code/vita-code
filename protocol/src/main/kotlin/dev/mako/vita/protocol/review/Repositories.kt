package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RepositoryIdentity
import kotlinx.serialization.Serializable

/** A repository that one of the user's projects comes from. [key] is its host, owner and name in small letters. */
data class Repository(
    val key: String,
    val owner: String,
    val name: String,
    /** Where the user's own copy lies, when the project is a fork of it. */
    val copy: String? = null,
) {
    val ownerKey: String get() = ownerOf(key)
    val host: String get() = key.substringBefore('/')
}

private fun ownerOf(key: String) = key.substringBeforeLast('/')

/** Which repositories a page looks at. All of them, but for those the user does not want to see. */
@Serializable
data class RepositoryChoice(
    /** Owners of whom nothing is shown, also nothing that joins later. */
    val hiddenOwners: Set<String> = emptySet(),
    val hidden: Set<String> = emptySet(),
    /** Single ones that are shown although their owner is hidden. */
    val kept: Set<String> = emptySet(),
) {
    val everything: Boolean get() = hiddenOwners.isEmpty() && hidden.isEmpty()

    fun shows(key: String): Boolean = key in kept || key !in hidden && ownerOf(key) !in hiddenOwners

    fun toggled(repository: Repository): RepositoryChoice {
        val key = repository.key
        val ownerHidden = repository.ownerKey in hiddenOwners
        return if (shows(key)) copy(hidden = if (ownerHidden) hidden else hidden + key, kept = kept - key) else copy(hidden = hidden - key, kept = if (ownerHidden) kept + key else kept)
    }

    /** Shows all of an owner's repositories, or none of them once all are shown. */
    fun toggledOwner(owner: String, all: List<Repository>): RepositoryChoice {
        val whole = owner !in hiddenOwners && all.none { it.ownerKey == owner && !shows(it.key) }
        fun Set<String>.others() = filterNotTo(LinkedHashSet()) { ownerOf(it) == owner }
        return RepositoryChoice(if (whole) hiddenOwners + owner else hiddenOwners - owner, hidden.others(), kept.others())
    }

    /** Whether the pages behind this [cursor] of a computer are worth reading. It names a host and a repository there, or a team. */
    fun readsOn(cursor: String): Boolean {
        val host = cursor.substringBefore(' ')
        val path = cursor.substringAfter(' ')
        return '/' !in path || shows(if (path.startsWith("$host/")) path else "$host/$path")
    }

    /** The ones that were chosen one by one, each with its key. They can be chosen again, also when nothing else tells of them any more. */
    val named: List<Pair<String, String>> get() = (hidden + kept).map { it to it.substringAfter('/') }

    /** Whether a computer's [trouble] is only about a repository that nobody looks at. It names it by owner and name. */
    fun hushes(trouble: String, all: List<Repository>): Boolean = !everything && all.any { !shows(it.key) && it.owner.isNotEmpty() && Regex("(?i)(?<![\\w.-])${Regex.escape("${it.owner}/${it.name}")}(?![\\w-])").containsMatchIn(trouble) }

    /** Whether nothing of [project] is looked at. One that watches other folders can hold more repositories than its own, and one whose repository is not known yet can turn out to be any. */
    private fun leavesOut(project: ProjectShell) = project.trackedFolders.isEmpty() && project.repositoryIdentity?.let { shows(it.canonicalKey.lowercase()) } == false

    /** The projects to ask a computer about, or null for all of them. */
    fun projectsOf(all: Collection<ProjectShell>): List<String>? =
        if (everything) null else all.filterNot { it.isScratch && it.repositoryIdentity == null || leavesOut(it) }.map { it.id }.sorted().takeIf { it.size <= MostProjects }

    /** The other way round: the projects of which nothing is looked at. */
    fun leftOutOf(all: Collection<ProjectShell>): List<String> = if (everything) emptyList() else all.filter(::leavesOut).map { it.id }.sorted()

    private companion object {
        /** A computer takes no longer list. Then it is asked for everything, and the rest is left out here. */
        const val MostProjects = 100
    }
}

/** The key of the [repository] on [host] that [project] has told of. A checkout can know its host by another name than the host itself. */
fun repositoryKey(host: String, repository: String, project: ProjectShell?): String {
    val own = project?.repositoryIdentity?.canonicalKey?.lowercase()
    return if (own != null && own.substringAfter('/') == repository.lowercase()) own else "$host/$repository".lowercase()
}

/** Null for an issue of a tracker that knows no repositories, like a team's. It is looked at whatever is chosen. */
fun IssueScope.repositoryKey(project: ProjectShell?): String? = if (host == null || '/' !in scope) null else repositoryKey(host, scope, project)

/** Whether there are projects and none of them has a repository on a host. Nothing can ever show up in a list then, which is not the same as nothing being open. */
fun unhosted(projects: List<ProjectShell>): Boolean =
    projects.filter { it.archivedAt == null && !it.isScratch }.let { all -> all.isNotEmpty() && all.all { it.repositoryIdentity == null } }

/** Every repository of these [projects], and those that only what was [seen] tells of, each with its key, by owner and name. */
fun repositoriesOf(projects: List<ProjectShell>, seen: List<Pair<String, String>> = emptyList()): List<Repository> {
    val all = LinkedHashMap<String, Repository>()
    fun add(key: String, path: String, copy: String?) {
        val held = all[key]
        if (held == null || held.copy == null && copy != null) all[key] = Repository(key, path.substringBeforeLast('/', ""), path.substringAfterLast('/'), copy)
    }
    for (project in projects) project.repositoryIdentity?.let { add(it.canonicalKey.lowercase(), it.path(), it.fork()) }
    for ((key, path) in seen) add(key, path, null)
    return all.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Repository::owner).thenBy { it.host }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
}

/** Owner and name as they are written, where the computer has said so. */
private fun RepositoryIdentity.path(): String {
    val plain = canonicalKey.substringAfter('/')
    return listOfNotNull(displayName, if (owner != null && name != null) "$owner/$name" else null).firstOrNull { it.equals(plain, true) } ?: plain
}

private fun RepositoryIdentity.fork(): String? = origin?.takeIf { !it.canonicalKey.equals(canonicalKey, true) }?.let { it.displayName ?: it.canonicalKey.substringAfter('/') }
