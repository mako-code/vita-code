package dev.mako.vita.protocol

/** One checkout of a project on one environment. */
data class ProjectMember(val environmentId: String, val project: ProjectShell)

/** Checkouts that belong together, wherever they are. */
data class ProjectGroup(
    val key: String,
    val label: String,
    val representative: ProjectMember,
    val members: List<ProjectMember>,
    /** Every checkout is archived. */
    val archived: Boolean,
) {
    val pinned: Boolean get() = members.any { it.project.pinnedAt != null }
}

enum class ProjectGroupMode { Repository, RepositoryPath, Separate }

// Asked for every project at every change on a computer. A pattern here filled the memory of a phone.
private fun onDrive(path: String) = path.length >= 2 && path[1] == ':' && (path[0] in 'a'..'z' || path[0] in 'A'..'Z') && (path.length == 2 || path[2] == '/' || path[2] == '\\')

private fun windows(path: String) = onDrive(path) || path.startsWith("\\\\")

private val networkShare = Regex("^//[^/\\\\]+/[^/\\\\]+")

/** One spelling per folder: no trailing separator, and no case or slash differences on Windows. */
fun comparablePath(path: String): String {
    val trimmed = path.trim().trimEnd('/', '\\').ifEmpty { path.trim().take(1) }
    val whole = if (trimmed.length == 2 && onDrive(trimmed)) "$trimmed\\" else trimmed
    return if (windows(whole)) whole.replace('/', '\\').lowercase() else whole
}

/** Where a checkout lies inside its repository: empty for the root, null when it lies outside. */
private fun ProjectShell.pathInRepository(): String? {
    val root = repositoryIdentity?.rootPath?.trim()?.ifEmpty { null } ?: return null
    val folder = comparablePath(workspaceRoot)
    val unc = folder.startsWith("\\\\") && networkShare.containsMatchIn(root)
    val top = comparablePath(if (unc) "\\\\" + root.drop(2) else root)
    if (folder == top) return ""
    val separator = if (windows(top)) '\\' else '/'
    val prefix = if (top.endsWith(separator)) top else top + separator
    return if (folder.startsWith(prefix)) folder.removePrefix(prefix).replace('\\', '/') else null
}

private val RepositoryIdentity.groupName: String? get() = origin?.let { it.displayName ?: it.canonicalKey } ?: displayName

fun projectGroups(projects: List<ProjectMember>, mode: ProjectGroupMode): List<ProjectGroup> {
    class Checkout(val member: ProjectMember, val identity: RepositoryIdentity?, val key: String)

    val checkouts = projects.groupBy { "${it.environmentId}:${comparablePath(it.project.workspaceRoot)}" }.map { (place, same) ->
        // A folder added twice counts once, as whichever entry is newer.
        val winner = same.maxWith(compareBy({ it.project.updatedAt }, { it.project.id }))
        val identity = winner.project.repositoryIdentity
            ?: same.filter { it.project.repositoryIdentity != null }.maxByOrNull { it.project.updatedAt }?.project?.repositoryIdentity
        val repository = identity?.groupingKey?.takeIf { it.isNotEmpty() }
        val inside = if (mode == ProjectGroupMode.RepositoryPath) winner.project.copy(repositoryIdentity = identity).pathInRepository() else null
        val key = when {
            mode == ProjectGroupMode.Separate || repository == null -> place
            inside.isNullOrEmpty() -> repository
            else -> "$repository::$inside"
        }
        Checkout(winner, identity, key)
    }
    return checkouts.groupBy { it.key }.map { (key, group) ->
        val open = group.filter { it.member.project.archivedAt == null }.ifEmpty { group }
        val lead = open.find { it.member.project.copy(repositoryIdentity = it.identity).pathInRepository() == "" } ?: open.first()
        val label = if (group.size == 1) lead.member.project.title else groupLabel(key, lead.member.project, group.map { it.member.project.copy(repositoryIdentity = it.identity) })
        ProjectGroup(key, label, lead.member, group.map { it.member }, archived = group.all { it.member.project.archivedAt != null })
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

private fun groupLabel(key: String, lead: ProjectShell, members: List<ProjectShell>): String {
    fun List<String?>.only(): String? = mapNotNull { it?.trim()?.ifEmpty { null } }.distinct().singleOrNull()
    members.filter { it.hasCustomTitle && !(it.repositoryIdentity?.groupingKey == key && !it.pathInRepository().isNullOrEmpty()) }
        .map { it.title }.only()?.let { return it }
    // A folder inside a repository is called as the folder is, never as the repository around it.
    if (members.any { member -> member.repositoryIdentity?.let { key.startsWith("${it.groupingKey}::") } == true }) return lead.title
    val displayNames = members.mapNotNull { it.repositoryIdentity?.groupName }.distinct()
    val names = members.mapNotNull { it.repositoryIdentity?.name }.distinct()
    members.map { it.title }.only()?.let { title ->
        if (members.any { it.hasCustomTitle } || (title !in displayNames && title !in names)) return title
    }
    displayNames.singleOrNull()?.let { return it }
    names.singleOrNull()?.let { return it }
    val identity = lead.repositoryIdentity ?: return lead.title
    return if (identity.groupingKey == key) identity.groupName ?: identity.name ?: lead.title else lead.title
}
