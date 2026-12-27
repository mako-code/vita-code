package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ProjectShell
import java.net.URI
import java.net.URLDecoder

/** What one code host calls a change, and how its links look. */
data class Forge(
    val kind: String,
    val label: String,
    val noun: String = "pull request",
    val short: String = "PR",
    val publicHost: String? = null,
    /** A single line break in a comment is a line break, as opposed to a space. */
    val hardBreaks: Boolean = false,
    val needsSummaryFor: Set<String> = emptySet(),
    private val pull: Regex,
    private val issue: Regex? = null,
    private val commitPath: String = "/commit/",
) {
    /** One of three wordings, by what this host calls a pull request. */
    fun <T> pick(pull: T, merge: T, change: T): T = when (noun) { "pull request" -> pull; "merge request" -> merge; else -> change }
    fun pullPath(path: String): Pair<String, Int>? = pull.find(path)?.let { m -> m.groupValues[2].toIntOrNull()?.let { m.groupValues[1] to it } }
    fun issuePath(path: String): Pair<String, String>? = issue?.find(path)?.let { it.groupValues[1] to it.groupValues[2] }
    fun commitUrl(repositoryUrl: String, sha: String): String = repositoryUrl.trimEnd('/') + commitPath + sha

    companion object {
        private val numbered = Regex("""^/([^/]+/[^/]+)/pull/(\d+)(?:/|$)""")
        private val issues = Regex("""^/([^/]+/[^/]+)/issues/(\d+)(?:/|$)""")

        val GitHub = Forge("github", "GitHub", publicHost = "github.com", hardBreaks = true, pull = numbered, issue = issues)
        val GitLab = Forge(
            "gitlab", "GitLab", "merge request", "MR", "gitlab.com",
            pull = Regex("""^/(?!groups/)([^/]+(?:/[^/]+)+)/-/merge_requests/(\d+)(?:/|$)"""),
            issue = Regex("""^/(?!groups/)([^/]+(?:/[^/]+)+)/-/(?:issues(?:/incident)?|work_items)/(\d+)(?:/|$)"""),
            commitPath = "/-/commit/",
        )
        val Forgejo = Forge(
            "forgejo", "Forgejo", publicHost = "codeberg.org", hardBreaks = true, needsSummaryFor = setOf("request-changes"),
            pull = Regex("""^/([^/]+(?:/[^/]+)+)/pulls/(\d+)(?:/|$)"""),
            issue = Regex("""^/([^/]+(?:/[^/]+)+)/issues/(\d+)(?:/|$)"""),
        )
        val Bitbucket = Forge("bitbucket", "Bitbucket", publicHost = "bitbucket.org", pull = Regex("""^/([^/]+/[^/]+)/pull-requests/(\d+)(?:/|$)"""), commitPath = "/commits/")
        val Azure = Forge("azure-devops", "Azure DevOps", hardBreaks = true, pull = Regex("""^/((?:[^/]+/)*_git/[^/]+)/pullrequest/(\d+)(?:/|$)"""))
        val GitCafe = Forge("gitcafe", "GitCafe", publicHost = "git.cafe", pull = Regex("""^/([^/]+/[^/]+)/pulls?/(\d+)(?:/|$)"""), issue = issues)
        val TanStack = Forge("tanstack-source", "TanStack Source", publicHost = "source.tanstack.com", pull = Regex("""^/(?:@|%40)?([^/@%]+/[^/]+)/pull/(\d+)(?:/|$)"""), issue = Regex("""^/(?:@|%40)?([^/@%]+/[^/]+)/issues/(\d+)(?:/|$)"""))
        val Origin = Forge("cursor-origin", "Cursor Origin", pull = Regex("""^/codebase/([^/]+/[^/]+)/pull/(\d+)(?:/|$)"""))

        private val all = listOf(GitHub, Origin, GitLab, GitCafe, TanStack, Forgejo, Bitbucket, Azure)

        fun of(kind: String?): Forge = all.find { it.kind == kind } ?: GitHub.copy(kind = kind ?: "unknown", label = if (kind == null || kind == "unknown") ReviewWords.current.unknownHost() else kind)
        fun known(kind: String?): Forge? = all.find { it.kind == kind }

        /** Hosts with a path shape of their own claim a link first, since the plain shapes match on any host. */
        private val claimOrder = listOf(GitCafe, TanStack, Origin, Azure, GitLab, GitHub, Forgejo, Bitbucket)

        internal fun claim(host: String, path: String): Pair<Forge, Pair<String, Int>>? {
            for (forge in claimOrder) {
                if (forge == GitCafe && host != "git.cafe") continue
                if (forge == TanStack && host != "source.tanstack.com") continue
                if (forge == Bitbucket && host.substringBefore(':') != "bitbucket.org" && "/pull-requests/" !in path) continue
                forge.pullPath(path)?.let { return forge to it }
            }
            return null
        }

        internal fun claimIssue(host: String, path: String): Pair<Forge, Pair<String, String>>? {
            for (forge in claimOrder) {
                if (forge == GitCafe && host != "git.cafe") continue
                if (forge == TanStack && host != "source.tanstack.com") continue
                forge.issuePath(path)?.let { return forge to it }
            }
            return null
        }
    }
}

data class PullLink(val forge: Forge, val host: String, val repository: String, val number: Int, val repositoryUrl: String)
data class IssueLink(val tracker: String, val host: String, val scope: String, val key: String)

private val referenceFormat = Regex("""^((?:https?:)?//[^?#]+/-/(?:issues(?:/incident)?|work_items|epics|merge_requests)/\d+)\+s?(?=$|[/?#])""", RegexOption.IGNORE_CASE)

/**
 * [url] as an address that opens. GitLab lets people end a link in `+` or `+s` to show its title, and
 * has no page there.
 */
fun plainLink(url: String): String = referenceFormat.replace(url, "$1")

private fun web(url: String): URI? = runCatching { URI(plainLink(url.trim())) }.getOrNull()
    ?.takeIf { (it.scheme == "https" || it.scheme == "http") && it.host != null }

private val URI.authorityName: String get() = host.lowercase() + if (port == -1 || port == 443 || port == 80) "" else ":$port"

fun parsePullLink(url: String): PullLink? {
    val uri = web(url) ?: return null
    val path = uri.rawPath ?: return null
    val (forge, found) = Forge.claim(uri.authorityName, path) ?: return null
    if (found.second < 1) return null
    val at = path.indexOf(found.first)
    return PullLink(forge, uri.authorityName, found.first, found.second, "${uri.scheme}://${uri.rawAuthority}${path.substring(0, at)}${found.first}")
}

fun parseIssueLink(url: String): IssueLink? {
    val uri = web(url) ?: return null
    val host = uri.authorityName
    val path = uri.rawPath ?: return null
    if (host == "linear.app") {
        return Regex("""^/[^/]+/issue/(([A-Za-z][A-Za-z0-9]*)-\d+)(?:/|$)""").find(path)
            ?.let { IssueLink("linear", host, it.groupValues[2].uppercase(), it.groupValues[1].uppercase()) }
    }
    Regex("""^/browse/(([A-Za-z][A-Za-z0-9_]*)-\d+)(?:/|$)""").find(path)
        ?.let { return IssueLink("jira", host, it.groupValues[2].uppercase(), it.groupValues[1].uppercase()) }
    val (forge, found) = Forge.claimIssue(host, path) ?: return null
    return IssueLink(forge.kind, host, found.first, found.second)
}

private fun projectHost(project: ProjectShell) = project.repositoryIdentity?.canonicalKey?.substringBefore('/')?.lowercase()

/** The project a pull request link opens through: its own repository first, else any on the same host. */
fun projectFor(host: String, repository: String, projects: Collection<ProjectShell>, lend: Boolean = true): ProjectShell? {
    val key = "$host/$repository".lowercase()
    return projects.find { it.repositoryIdentity?.canonicalKey?.lowercase() == key }
        ?: if (lend) projects.find { projectHost(it) == host.lowercase() } else null
}

/**
 * Which project of which computer reads what a link names, among [places] of a computer's id and its projects: the
 * link's own repository on any of them first, then the project [near] in whose text it stood, and only then any other
 * on the same host, whose sign-in may be somebody else's.
 */
fun projectNear(host: String, repository: String, places: List<Pair<String, Collection<ProjectShell>>>, near: Pair<String, String>? = null): Pair<String, ProjectShell>? {
    val (first, rest) = places.partition { it.first == near?.first }
    val order = first + rest
    for ((id, projects) in order) projectFor(host, repository, projects, lend = false)?.let { return id to it }
    first.firstOrNull()?.let { (id, projects) -> projects.find { it.id == near?.second && projectHost(it) == host.lowercase() }?.let { return id to it } }
    for ((id, projects) in order) projectFor(host, repository, projects)?.let { return id to it }
    return null
}

private val checkout = Regex("""^(?:gh\s+(?:pr\s+(?:checkout|co)|co)|glab\s+mr\s+checkout|(?:fj|gt)\s+pr\s+(?:checkout|co)|tea\s+(?:pr|pulls?)\s+(?:checkout|co)|az\s+repos\s+pr\s+checkout|cafe\s+pr\s+checkout|src\s+pr\s+checkout|origin\s+pr\s+checkout)\s+(.+)$""", RegexOption.IGNORE_CASE)

private val quotedWord = Regex("""^(["'])((?:(?!\1)\S)+)\1$""")

/** What a pasted checkout command is about: a link or a number, without the quotes a shell takes. */
fun checkoutArgument(input: String): String? =
    checkout.matchEntire(input.trim())?.groupValues?.get(1)?.trim()?.let { quotedWord.matchEntire(it)?.groupValues?.get(2) ?: it }

/** The link in a search box, also when it was pasted as part of a checkout command. */
fun pastedPullLink(input: String): String? {
    val candidate = checkoutArgument(input) ?: input.trim()
    return candidate.takeIf { it.none(Char::isWhitespace) && parsePullLink(it) != null }
}

private val typedNumber = Regex("""^[#!]?(\d{1,9})$""")

/** Where a pull request is read: which project of which computer stands for its repository. */
data class PullPlace(val environmentId: String, val projectId: String, val host: String, val repository: String)

/** The repository of a project, unless its host is one that has no pull requests this app can read. */
fun placeOf(environmentId: String, project: ProjectShell): PullPlace? {
    val key = project.repositoryIdentity?.takeIf { Forge.known(it.provider) != null }?.canonicalKey ?: return null
    return PullPlace(environmentId, project.id, key.substringBefore('/'), key.substringAfter('/', "").ifEmpty { return null })
}

/**
 * A number submitted in the search means that pull request, as long as it can only be one: the one in
 * the list, or else the one of the only repository there is. Otherwise it is searched for like a word.
 */
fun numberedPull(input: String, rows: List<PlacedPull>, places: List<PullPlace>): Pair<PullPlace, Int>? {
    val number = typedNumber.matchEntire(input.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
    val listed = rows.filter { it.entry.number == number }
    if (listed.size > 1) return null
    listed.singleOrNull()?.let { return PullPlace(it.environmentId, it.entry.projectId, it.entry.host, it.entry.repository) to number }
    return places.distinctBy { "${it.host}/${it.repository}".lowercase() }.singleOrNull()?.let { it to number }
}

sealed interface PullAnchor {
    data object Code : PullAnchor
    data object Commits : PullAnchor
    data object Checks : PullAnchor
    data object Artifacts : PullAnchor
    data class Diff(val digest: String, val line: Int?, val oldSide: Boolean, val endLine: Int?) : PullAnchor
    data class Timeline(val id: String) : PullAnchor
}

private val commentAlias = Regex("""^(?:r|discussion-diff-)(\d+)(?:[lr]\d+(?:-[lr]\d+)?)?$""")
private fun normalAnchor(anchor: String) = commentAlias.replace(anchor.lowercase()) { "discussion_r" + it.groupValues[1] }
private fun hash(url: String?): String = url?.substringAfter('#', "")?.let { runCatching { URLDecoder.decode(it.replace("+", "%2B"), "UTF-8") }.getOrDefault("") }.orEmpty()

private val pathTab = Regex("""/(?:pulls?|pull-requests|-/merge_requests)/\d+/([a-z]+)(?:/(.*))?$""", RegexOption.IGNORE_CASE)
private val commitId = Regex("""^(?:[a-f0-9]{40}|[a-f0-9]{64})$""", RegexOption.IGNORE_CASE)
private val diffHash = Regex("""^diff-([a-f0-9]{9}|[a-f0-9]{32}|[a-f0-9]{40}|[a-f0-9]{64})(?:([LR])(\d+)(?:-([LR])(\d+))?)?$""", RegexOption.IGNORE_CASE)
private val gitlabRapid = Regex("""^line_([a-f0-9]{9})_(A?)(\d+)$""", RegexOption.IGNORE_CASE)
private val gitlabCode = Regex("""^(?:diff-content-)?([a-f0-9]{40})(?:_(\d+)_(\d+))?$""", RegexOption.IGNORE_CASE)
private val timelineHash = Regex("""^(?:(?:issuecomment-|pullrequestreview-|discussion_r|r|commitcomment-|event-|comment-)\d+|discussion-diff-\d+(?:[LR]\d+(?:-[LR]\d+)?)?)$""", RegexOption.IGNORE_CASE)

fun parsePullAnchor(url: String?): PullAnchor? {
    val uri = web(url ?: return null) ?: return null
    val path = uri.path.orEmpty()
    val query = uri.rawQuery.orEmpty().split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    val tab = pathTab.find(path)
    val fallback: PullAnchor? = when (tab?.groupValues?.get(1)?.lowercase()) {
        "files", "changes", "diffs", "diff" -> PullAnchor.Code
        "commits" -> if (commitId.matches(tab.groupValues[2].trimEnd('/'))) PullAnchor.Code else PullAnchor.Commits
        "checks", "pipelines" -> PullAnchor.Checks
        "artifacts" -> PullAnchor.Artifacts
        else -> if (Regex("""/pullrequest/\d+/?$""", RegexOption.IGNORE_CASE).containsMatchIn(path) && query["_a"]?.lowercase() == "files") PullAnchor.Code else null
    }
    val anchor = hash(url)
    if (Regex("""/-/merge_requests/\d+(?:/|$)""").containsMatchIn(path)) {
        gitlabRapid.matchEntire(anchor)?.let { m ->
            return PullAnchor.Diff(m.groupValues[1].lowercase(), m.groupValues[3].toIntOrNull(), m.groupValues[2].isEmpty(), null)
        }
        gitlabCode.matchEntire(anchor)?.let { m ->
            val old = m.groupValues[2].toIntOrNull()
            val new = m.groupValues[3].toIntOrNull()
            return PullAnchor.Diff(m.groupValues[1].lowercase(), if (new == 0) old else new, new == 0, null)
        }
        if (anchor.isEmpty()) query["file"]?.takeIf { it.length == 40 }?.let { return PullAnchor.Diff(it.lowercase(), null, false, null) }
        if (Regex("""^note_\d+$""", RegexOption.IGNORE_CASE).matches(anchor)) return PullAnchor.Timeline(normalAnchor(anchor))
    }
    if (anchor.isEmpty()) return fallback
    diffHash.matchEntire(anchor)?.let { m ->
        val line = m.groupValues[3].toIntOrNull()
        if (m.groupValues[2].isNotEmpty() && (line == null || line < 1)) return fallback
        return PullAnchor.Diff(m.groupValues[1].lowercase(), line, m.groupValues[2].equals("L", true), m.groupValues[5].toIntOrNull())
    }
    if (timelineHash.matches(anchor)) return PullAnchor.Timeline(normalAnchor(anchor))
    return fallback
}

fun anchorMatches(anchor: String, url: String?): Boolean = url != null && normalAnchor(hash(url)) == normalAnchor(anchor)

/** Hosts name a file in a link by a digest of its path. */
fun digestNames(digest: String, path: String): Boolean {
    val algorithm = when (digest.length) { 32 -> "MD5"; 9, 40 -> "SHA-1"; else -> "SHA-256" }
    val hex = java.security.MessageDigest.getInstance(algorithm).digest(path.toByteArray()).joinToString("") { "%02x".format(it) }
    return hex.startsWith(digest)
}

/** The commit a link shows, when it shows one commit of a pull request. */
fun linkedCommit(url: String?): String? {
    val uri = web(url ?: return null) ?: return null
    val path = uri.path.orEmpty()
    val sha = if (Regex("""/-/merge_requests/\d+/diffs/?$""").containsMatchIn(path)) {
        uri.rawQuery.orEmpty().split('&').find { it.startsWith("commit_id=") }?.substringAfter('=')
    } else {
        Regex("""/(?:(?:pulls?|pull-requests)/\d+/commits|pull/\d+/changes)/([a-f0-9]+)/?$""", RegexOption.IGNORE_CASE).find(path)?.groupValues?.get(1)
    }
    return sha?.takeIf(commitId::matches)?.lowercase()
}
