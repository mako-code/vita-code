package dev.mako.vita.protocol

import java.text.Normalizer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

data class GitFile(val path: String, val added: Int, val removed: Int)

data class GitPull(val number: Int, val title: String, val url: String, val state: String, val draft: Boolean)

/** One working copy, as its machine last reported it. Null counts are not known yet. */
data class GitStatus(
    val isRepository: Boolean,
    val branch: String?,
    val isDefault: Boolean,
    val hasRemote: Boolean,
    val changed: Boolean,
    val files: List<GitFile>,
    val fileCount: Int,
    val added: Int,
    val removed: Int,
    val hasUpstream: Boolean,
    val ahead: Int,
    val behind: Int,
    val aheadOfDefault: Int?,
    val pull: GitPull?,
    val providerKind: String?,
    val providerUrl: String?,
    /** False until the remote half has been read at least once. */
    val remoteKnown: Boolean,
) {
    val openPull: GitPull? get() = pull?.takeIf { it.state == "open" }

    /** What the forge calls a request to merge. */
    val request: RequestKind get() = when (providerKind) {
        "gitlab" -> RequestKind.Merge
        null, "github", "bitbucket", "azure-devops", "gitea", "forgejo", "codeberg" -> RequestKind.Pull
        else -> RequestKind.Change
    }

    val summary: String get() = with(ComposerWords.current) {
        if (!isRepository) return notRepository()
        listOfNotNull(
            if (branch == null) noBranch() else null,
            if (changed) filesChanged(fileCount) else null,
            if (ahead > 0) commitsAhead(ahead) else null,
            if (behind > 0) commitsBehind(behind) else null,
            openPull?.let { request.pick(pullRequestNumber(it.number), mergeRequestNumber(it.number), changeRequestNumber(it.number)) },
        ).ifEmpty { listOf(upToDate()) }.joinToString(" · ")
    }
}

enum class RequestKind {
    Pull, Merge, Change;

    fun <T> pick(pull: T, merge: T, change: T): T = when (this) {
        Pull -> pull
        Merge -> merge
        Change -> change
    }
}

/** The two halves of the status stream, joined. The local half comes first and changes often. */
class GitStatusReducer {
    private var local: JsonObject? = null
    private var remote: JsonObject? = null
    private var remoteKnown = false

    fun apply(event: JsonObject): GitStatus? {
        when (event["_tag"].str()) {
            "snapshot" -> {
                local = event["local"].obj()
                remote = event["remote"].obj()
                remoteKnown = remote != null
            }
            "localUpdated" -> local = event["local"].obj()
            "remoteUpdated" -> {
                remote = event["remote"].obj()
                remoteKnown = true
            }
        }
        return local?.let { gitStatus(it, remote, remoteKnown) }
    }
}

fun gitStatus(local: JsonObject, remote: JsonObject? = local, remoteKnown: Boolean = true): GitStatus {
    val tree = local["workingTree"].obj()
    val files = (tree?.get("files") as? JsonArray).orEmpty().mapNotNull { it.obj() }
        .map { GitFile(it["path"].str().orEmpty(), it["insertions"].long()?.toInt() ?: 0, it["deletions"].long()?.toInt() ?: 0) }.once("changed files") { it.path }
    val provider = local["sourceControlProvider"].obj()
    return GitStatus(
        isRepository = local["isRepo"].bool() != false,
        branch = local["refName"].str(),
        isDefault = local["isDefaultRef"].bool() == true,
        hasRemote = local["hasPrimaryRemote"].bool() == true,
        changed = local["hasWorkingTreeChanges"].bool() == true,
        files = files,
        fileCount = tree?.get("fileCount").long()?.toInt() ?: files.size,
        added = tree?.get("insertions").long()?.toInt() ?: 0,
        removed = tree?.get("deletions").long()?.toInt() ?: 0,
        hasUpstream = remote?.get("hasUpstream").bool() == true,
        ahead = remote?.get("aheadCount").long()?.toInt() ?: 0,
        behind = remote?.get("behindCount").long()?.toInt() ?: 0,
        aheadOfDefault = remote?.get("aheadOfDefaultCount").long()?.toInt(),
        pull = remote?.get("pr").obj()?.let {
            GitPull(it["number"].long()?.toInt() ?: 0, it["title"].str().orEmpty(), it["url"].str().orEmpty(), it["state"].str() ?: "open", it["isDraft"].bool() == true)
        },
        providerKind = provider?.get("kind").str(),
        providerUrl = provider?.get("baseUrl").str(),
        remoteKnown = remoteKnown,
    )
}

/** Something Git can do next. [blocked] is the reason it cannot, in words for the user. */
data class GitStep(val label: String, val kind: Kind, val action: String? = null, val blocked: String? = null) {
    enum class Kind { Run, Pull, ViewPull, Hint }
}

/** The one thing worth offering first, in the order a change travels: commit, push, request. */
fun GitStatus?.quickStep(busy: Boolean = false): GitStep = with(ComposerWords.current) {
    fun hint(label: String, why: String) = GitStep(label, GitStep.Kind.Hint, blocked = why)
    fun run(label: String, action: String) = GitStep(label, GitStep.Kind.Run, action)
    val status = this@quickStep
    if (busy) return hint(commitStep(), gitBusy())
    if (status == null) return hint(commitStep(), gitUnknown())
    val request = status.request
    val view = GitStep(request.pick(viewPullRequest(), viewMergeRequest(), viewChangeRequest()), GitStep.Kind.ViewPull)
    val noRemote = hint(pushStep(), noRemote())
    if (!status.isRepository) return hint(commitStep(), folderNotRepository())
    if (status.branch == null) return hint(commitStep(), branchFirst())
    if (status.changed) {
        return when {
            status.behind > 0 || !status.hasRemote -> run(commitStep(), "commit")
            status.openPull != null || status.isDefault -> run(commitPushStep(), "commit_push")
            else -> run(request.pick(commitPullRequest(), commitMergeRequest(), commitChangeRequest()), "commit_push_pr")
        }
    }
    val pushing = if (status.openPull != null || status.isDefault) run(pushStep(), "push") else run(request.pick(pushPullRequest(), pushMergeRequest(), pushChangeRequest()), "create_pr")
    if (!status.hasUpstream) {
        return when {
            !status.hasRemote -> if (status.openPull != null && status.ahead == 0) view else noRemote
            status.ahead == 0 -> if (status.openPull != null) view else hint(pushStep(), nothingToPush())
            else -> pushing
        }
    }
    return when {
        status.ahead > 0 && status.behind > 0 -> hint(syncStep(), diverged())
        status.behind > 0 -> GitStep(pullStep(), GitStep.Kind.Pull)
        status.ahead > 0 -> if (status.hasRemote) pushing else noRemote
        status.openPull != null -> view
        (status.aheadOfDefault ?: status.ahead) > 0 && !status.isDefault -> if (status.hasRemote) run(request.pick(createPullRequest(), createMergeRequest(), createChangeRequest()), "create_pr") else noRemote
        else -> hint(commitStep(), upToDate())
    }
}

/** Commit, push and request, each with why it is not possible now. */
fun GitStatus?.steps(busy: Boolean = false): List<GitStep> = with(ComposerWords.current) {
    val status = this@steps ?: return emptyList()
    val request = status.request
    val commit = GitStep(commitStep(), GitStep.Kind.Run, "commit", if (busy) gitBusy() else if (!status.changed) nothingToCommit() else null)
    val push = GitStep(
        pushStep(), GitStep.Kind.Run, "push",
        when {
            busy -> gitBusy()
            status.branch == null -> branchFirst()
            status.changed -> commitFirst()
            status.behind > 0 -> pullFirst()
            !status.hasRemote -> noRemote()
            status.ahead == 0 -> nothingToPush()
            else -> null
        },
    )
    val asking = if (status.openPull != null) GitStep(request.pick(viewPullRequest(), viewMergeRequest(), viewChangeRequest()), GitStep.Kind.ViewPull, blocked = if (busy) gitBusy() else null) else GitStep(
        request.pick(createPullRequest(), createMergeRequest(), createChangeRequest()), GitStep.Kind.Run, "create_pr",
        when {
            busy -> gitBusy()
            status.branch == null -> branchFirst()
            !status.hasRemote -> noRemote()
            (status.aheadOfDefault ?: status.ahead) <= 0 -> nothingToRequest()
            status.behind > 0 -> pullFirst()
            else -> null
        },
    )
    return listOf(commit, push, asking)
}

/** Pushing straight to the shared branch is usually a slip, so it is asked about. */
fun GitStatus.asksBeforePushing(action: String): Boolean = isDefault && action != "commit"

data class GitRef(val name: String, val current: Boolean, val default: Boolean, val remote: Boolean, val worktree: String?)

fun gitRef(row: JsonObject): GitRef = GitRef(
    row["name"].str().orEmpty(), row["current"].bool() == true, row["isDefault"].bool() == true, row["isRemote"].bool() == true,
    row["worktreePath"].takeIf { it !is JsonNull }.str(),
)

/** What a typed branch name has to become for Git to take it. */
fun branchName(text: String): String = text.trim().replace(Regex("\\s+"), "-").replace(Regex("[~^:?*\\[\\\\\\x00-\\x1f\\x7f]|\\.\\.|@\\{"), "").trim('/', '.')

/** Whether a branch is one of those [typed] looks for, with a hyphen for each space and whatever the accents. */
fun branchMatches(name: String, typed: String): Boolean {
    val wanted = typed.trim().replace(branchSpaces, "-")
    // Letter by letter as well, so that the first part of a Korean syllable finds the whole one.
    fun parts(text: String) = Normalizer.normalize(text, Normalizer.Form.NFD).lowercase()
    return foldText(wanted) in foldText(name) || parts(wanted) in parts(name)
}

private val branchSpaces = Regex("\\s+")

private val repositoryPages = setOf(
    "tree", "blob", "blame", "raw", "pull", "pulls", "issues", "commit", "commits", "compare", "releases", "tags", "branches", "actions", "discussions", "wiki",
)

/** First parts of a GitHub address that name no owner. */
private val reservedOwners = setOf("orgs", "enterprises", "settings", "marketplace", "sponsors", "apps", "topics", "collections", "users", "pulls", "issues")

/** Codeberg has no groups in groups, so a repository is always the first two parts of an address. */
private val codebergPages = setOf(
    "src", "raw", "blame", "commit", "commits", "issues", "pulls", "compare", "releases", "tags", "branches", "labels", "milestones", "activity", "actions", "wiki",
)
private val codebergAccounts = setOf("org", "user", "-")

/** Web addresses of repositories clone too, once the parts of the page are taken off. */
fun cloneUrl(text: String): String {
    val url = text.trim()
    val match = Regex("(https?://[^/\\s]+)/([^?#\\s]+)").find(url) ?: return url
    val (host, rest) = match.destructured
    val path = rest.trimEnd('/').split('/')
    if (("github" in host || ".ghe.com" in host) && path[0] in reservedOwners) return url
    if (host.substringAfter("//").equals("codeberg.org", ignoreCase = true)) return if (path.size > 2 && path[0] !in codebergAccounts && path[2] in codebergPages) "$host/${path[0]}/${path[1]}" else url
    val page = path.indexOfFirst { it == "-" }.takeIf { it > 0 } ?: path.indices.firstOrNull { it >= 2 && path[it] in repositoryPages }
    return "$host/${path.take(page ?: path.size).joinToString("/")}"
}

private val device = Regex("""(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\..*)?""", RegexOption.IGNORE_CASE)
private val scpAddress = Regex("""[\w.-]+@([\w.-]+):(.+)""")
private val localName = Regex("""[<>:"/\\|?*\x00-\x1f\x7f\uFFFD]""")

private fun usableDirectory(part: String): Boolean =
    part.isNotBlank() && part.last() != '.' && part.last() != ' ' &&
        !localName.containsMatchIn(part) && !device.matches(part)

/** A folder suggestion only. The clone itself always uses the original remote address. */
fun repositoryPath(url: String): String? {
    val host: String
    val path: String
    if ("://" in url) {
        val uri = try {
            java.net.URI(url)
        } catch (_: java.net.URISyntaxException) {
            return null
        }
        host = uri.host ?: return null
        path = uri.path ?: return null
    } else {
        val scp = scpAddress.matchEntire(url) ?: return null
        host = scp.groupValues[1]
        path = scp.groupValues[2].substringBefore('?')
    }
    val parts = path.trimEnd('/').removeSuffix(".git").split('/').filter { it.isNotEmpty() }
    if (parts.isEmpty() || !usableDirectory(host) || !parts.all(::usableDirectory)) return null
    return host + "/" + parts.joinToString("/")
}

fun repositoryName(url: String): String {
    val remote = cloneUrl(url)
    val raw = remote.substringBefore('?').trimEnd('/').substringAfterLast('/').substringAfterLast(':')
    val name = if ("://" in remote) decodeUriComponent(raw) ?: return "" else raw
    return name.removeSuffix(".git").takeIf(::usableDirectory).orEmpty()
}
