package dev.mako.vita.protocol

/** The pull request a row shows. [link] opens on a tap when it is the only one. */
data class PullBadge(val link: PullRequestLink, val count: Int, val stack: Boolean, val state: String)

val ThreadShell.pulls: List<PullRequestLink>
    get() = pullRequests?.filter { it.source != "stack-dismissed" } ?: listOfNotNull(linkedPullRequest)

private val PullRequestLink.open: Boolean get() = snapshot == null || snapshot.state == "open"
private val PullRequestLink.identity: String
    get() = "${(host ?: url.substringAfter("://", "").substringBefore('/')).lowercase()}/${repository.lowercase()}#$number"

private val ThreadShell.visibleBranchPull: PullRequestLink?
    get() = branchPullRequest?.takeUnless { branch ->
        pullRequests.orEmpty().any { it.source == "stack-dismissed" && (it.url.equals(branch.url, true) || it.identity == branch.identity) }
    }

/** Include the suggested branch PR once. Only an explicit link can be unwatched or unlinked. */
val ThreadShell.pullChoices: List<PullRequestLink>
    get() = (pulls + listOfNotNull(visibleBranchPull)).distinctBy { it.identity }

fun ThreadShell.canWatch(link: PullRequestLink): Boolean =
    link.open && (link.watch != null || (archivedAt == null && settledAt == null &&
        settledOverride != "settled" && lineage.relationshipToParent != "subagent"))

/** Links of one stack in one list, top first. Any other link stands alone. */
private fun chains(links: List<PullRequestLink>): List<List<PullRequestLink>> = links
    .groupBy { link -> link.stack?.let { "${link.host}/${link.repository.lowercase()}/${it.id}" } ?: link.identity }.values
    .map { chain ->
        val layers = chain.mapNotNull { it.stack }.maxByOrNull { stack -> stack.layers.count { layer -> chain.any { it.number == layer.number } } }?.layers.orEmpty()
        chain.sortedByDescending { link -> layers.indexOfFirst { it.number == link.number } }
    }

private fun current(links: List<PullRequestLink>): PullRequestLink {
    val open = links.filter { it.open }
    if (open.size == 1) return open[0]
    val chains = chains(links)
    if (open.size > 1) return chains.map { chain -> chain.filter { it.open } }.filter { it.isNotEmpty() }.maxBy { chain -> chain.maxOf { it.linkedAt ?: 0 } }.first()
    return if (chains.size == 1) chains[0][0] else links.maxBy { it.snapshot?.updatedAt ?: it.linkedAt ?: 0 }
}

fun ThreadShell.pullBadge(): PullBadge? {
    val links = pulls
    if (links.isEmpty()) {
        val branch = visibleBranchPull ?: return null
        return PullBadge(branch, 1, stack = false, state = branch.shownState)
    }
    val state = when {
        links.all { it.shownState == "draft" } -> "draft"
        links.any { it.open } -> "open"
        links.all { it.shownState == "merged" } -> "merged"
        else -> "closed"
    }
    return PullBadge(current(links), links.size, stack = links.size > 1 && chains(links).size == 1, state = state)
}

val PullRequestLink.shownState: String get() = if (snapshot == null) "open" else if (snapshot.state == "open" && snapshot.isDraft) "draft" else snapshot.state

/** A fork keeps its source's pull requests, so each one counts once. */
fun pullCount(threads: List<HomeThread>): Int =
    threads.flatMap { thread -> thread.shell.pulls.ifEmpty { listOfNotNull(thread.shell.visibleBranchPull) } }.distinctBy { it.identity }.size

/** Tells whether two rows show the same pull requests. */
internal fun ThreadShell.pullIdentity(): String = pulls.ifEmpty { listOfNotNull(visibleBranchPull) }.map { it.identity }.sorted().joinToString("\n")

/** What tells an issue apart in a list of [all]. A number needs its repository when they are of several, and a key like ABC-12 names its team anyway. */
fun IssueLink.keyAmong(all: List<IssueLink>): String =
    if (displayKey.startsWith("$scope-") || all.all { it.scope == scope }) displayKey else "$scope $displayKey"
