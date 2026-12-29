package dev.mako.vita.protocol

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

const val AppScheme = "vitacode"
const val HostedApp = "https://app.t3.codes"
const val MaxLinkedPrompt = 8_000

/** Where a link leads. Nothing a link says is ever sent or run by itself. */
sealed interface LinkTarget {
    /** [rest] is what follows the thread, such as `terminal` or `files/src/main.kt`. [item] names one terminal or browser tab. */
    data class Thread(val environmentId: String, val threadId: String, val rest: List<String> = emptyList(), val prompt: LinkedPrompt? = null, val item: String? = null) : LinkTarget
    data class NewTask(val prompt: LinkedPrompt? = null, val repository: LinkedRepository? = null, val provider: String? = null, val model: String? = null) : LinkTarget
    data class PullRequestTask(val repository: LinkedRepository, val number: Int, val prompt: LinkedPrompt? = null) : LinkTarget
    data class PullRequest(val environmentId: String, val projectId: String, val repository: String, val number: Int, val host: String? = null, val url: String? = null) : LinkTarget
    data class Issue(val environmentId: String, val projectId: String, val tracker: String, val scope: String, val key: String, val host: String? = null) : LinkTarget
    data class Workflow(val environmentId: String, val runId: String) : LinkTarget
    /** [url] is always a page of the computer's own localhost. */
    data class LocalPreview(val environmentId: String, val url: String) : LinkTarget
    data class Settings(val page: String?) : LinkTarget
    data object AddProject : LinkTarget
    data object Home : LinkTarget
    data class Tab(val tab: LinkedTab) : LinkTarget

    /** A relay for pushes. The page shows [address], and nobody asks it before the user has confirmed it. */
    data class Relay(val address: String, val password: String = "") : LinkTarget {
        /** Without the password, wherever this is written. */
        override fun toString() = "Relay($address)"
    }

    /** Carries the whole link. Nobody connects anywhere before the user has seen where it leads. */
    data class Pair(val link: String) : LinkTarget
    data class Refused(val reason: String) : LinkTarget
}

/** A list that has a tab of its own. */
enum class LinkedTab { Threads, PullRequests, Issues, Gallery }

/** [hidden] counts characters that were taken out because a person could not have seen them. */
data class LinkedPrompt(val text: String, val hidden: Int = 0) {
    val notice: String
        get() = if (hidden > 0) ConnectWords.current.promptWasHidden() else ConnectWords.current.promptFromLink()
}

data class LinkedRepository(val host: String, val path: String) {
    val name: String get() = if (host == "github.com") path else "$host/$path"
    val url: String get() = "https://$host/$path"

    /** GitCafe mirrors GitHub under the same path, so a checkout from there counts. */
    val keys: Set<String>
        get() = (listOf(host) + if (host == "github.com") listOf("git.cafe", "staging.git.cafe") else emptyList()).mapTo(HashSet()) { "$it/$path".lowercase() }
}

fun threadLink(environmentId: String, threadId: String): String = "$AppScheme://threads/${encode(environmentId)}/${encode(threadId)}"

/** The same as a web address, which is a link in every app. */
fun hostedThreadLink(environmentId: String, threadId: String): String = "$HostedApp/threads/${encode(environmentId)}/${encode(threadId)}"

/** Where a computer keeps a thread. The ids of helpers carry signs such as "%3A" of their own, which are lost unless they are encoded too. */
fun threadPath(threadId: String, part: String): String = "/api/orchestration/threads/${encode(threadId)}/$part"

/** A link that opens a new task with this text, for any T3 Code app. */
fun promptLink(prompt: String): String = "$HostedApp/new?prompt=${encode(prompt)}"

/** The page of the settings where a relay is entered. */
const val RelayPage = "push-relay"

/** A link that brings a relay for pushes to another phone. Whoever has it can use the relay. */
fun relayLink(address: String, password: String = ""): String = "$AppScheme://push?relay=${encode(address)}" + if (password.isEmpty()) "" else "&password=${encode(password)}"

/**
 * A relay from what somebody has typed or pasted, which may be a [relayLink]. Null when it is none. An address without
 * encryption is given back as it is, so that whoever asked can say what is wrong with it.
 */
fun readRelay(text: String): LinkTarget.Relay? {
    val plain = text.trim()
    return if (plain.startsWith("$AppScheme:")) readLink(plain) as? LinkTarget.Relay else relayUrl(plain)?.let { LinkTarget.Relay(it) }
}

fun relayAddress(text: String): String? = readRelay(text)?.address

private fun relayUrl(plain: String): String? {
    val url = (if ("://" in plain) plain else "https://$plain").toHttpUrlOrNull() ?: return null
    val more = url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()
    return if (more || plain.length > MostRelayAddress) null else url.toString().trimEnd('/')
}

private const val MostRelayAddress = 300

/** As long as a relay takes one. */
private const val MostRelayPassword = 64

private fun encode(text: String) = URLEncoder.encode(text, "UTF-8").replace("+", "%20")

private val ownScheme = Regex("^(vitacode|t3code|t3nitro)(-[a-z]+)?$")

/** Null for text that is no link of ours, so a share of it stays a share. */
fun readLink(text: String): LinkTarget? {
    val uri = runCatching { URI(text.trim()) }.getOrNull() ?: return null
    val scheme = uri.scheme?.lowercase() ?: return null
    val hosted = scheme == "https" && uri.host.equals("app.t3.codes", ignoreCase = true)
    if (!hosted && !ownScheme.matches(scheme)) return null
    val raw = if (hosted) uri.rawPath.orEmpty() else "/" + uri.rawAuthority.orEmpty() + uri.rawPath.orEmpty()
    // A gap in the middle stays a gap, or what follows a missing id would be taken for the id.
    val path = raw.trim('/').split('/').map(::decode).let { if (it == listOf("")) emptyList() else it }
    val query = queryOf(uri.rawQuery)
    if ("pairingUrl" in query || (hosted && path.firstOrNull() == "pair")) return LinkTarget.Pair(text.trim())
    return route(path, query, hosted)
}

private fun route(path: List<String>, query: Map<String, String>, hosted: Boolean): LinkTarget = when (path.firstOrNull()) {
    null, "home" -> LinkTarget.Home
    "gallery" -> if (!hosted && path.size == 1) LinkTarget.Tab(LinkedTab.Gallery) else Unknown
    "threads" -> if (path.size == 1) LinkTarget.Tab(LinkedTab.Threads) else if (path.size < 3 || path[1].isBlank() || path[2].isBlank()) LinkTarget.Home else thread(path.drop(1), query)
    "new" -> when (path.getOrNull(1)) {
        "add-project" -> LinkTarget.AddProject
        // A draft link may not choose a branch or worktree. What it says about them is dropped here.
        else -> newTask(query)
    }
    "pull-requests" -> {
        val number = path.getOrNull(4)?.toIntOrNull()
        if (path.size == 1) LinkTarget.Tab(LinkedTab.PullRequests) else if (number == null) Unknown else LinkTarget.PullRequest(path[1], path[2], path[3], number, query.word("host"), query.word("url"))
    }
    "issues" -> if (path.size == 1) LinkTarget.Tab(LinkedTab.Issues) else if (path.size < 6) Unknown else LinkTarget.Issue(path[1], path[2], path[3], path[4], path[5], query.word("host"))
    "workflows" -> if (path.size < 3) Unknown else LinkTarget.Workflow(path[1], path[2])
    "environments" -> {
        // The page runs with a way into the computer's localhost, so no other page may be opened like this.
        val url = query["url"]?.let(::loopbackAddress)
        if (path.size == 3 && path[2] == "local-preview" && url != null) LinkTarget.LocalPreview(path[1], url) else Unknown
    }
    "settings" -> when (val page = path.drop(1).joinToString("/").ifEmpty { null }) {
        "environment-new" -> LinkTarget.Pair("")
        // Only this one word means costs. Any other tab, or none, means what is left.
        "usage" -> LinkTarget.Settings(if (query["tab"] == "usage") "usage?tab=usage" else page)
        // Whatever a link has behind this page is an address, which is read as any other or not at all.
        else -> if (path.getOrNull(1) == RelayPage && path.size > 2) relayUrl(path.drop(2).joinToString("/"))?.let { LinkTarget.Relay(it) } ?: Unknown else LinkTarget.Settings(page)
    }
    // Only in the app's own scheme, which no web page can answer for.
    "push" -> query["relay"]?.takeIf { !hosted }?.let { relayUrl(it.trim()) }?.let { LinkTarget.Relay(it, query["password"].orEmpty().trim().take(MostRelayPassword)) } ?: Unknown
    "connections" -> LinkTarget.Pair("")
    "wrapped" -> if (path.size == 1) LinkTarget.Settings("wrapped") else Unknown
    "connect-onboarding" -> LinkTarget.Settings("connect")
    // The web app's own address for a thread is only a link when it carries a prompt.
    else -> if (hosted && path.size == 2 && "prompt" in query) thread(path, query) else Unknown
}

private val Unknown get() = LinkTarget.Refused(ConnectWords.current.nowhere())

private fun thread(path: List<String>, query: Map<String, String>): LinkTarget = when (val prompt = readPrompt(query)) {
    is Read.Bad -> LinkTarget.Refused(prompt.reason)
    is Read.Good -> LinkTarget.Thread(path[0], path[1], path.drop(2), prompt.prompt, query.word("terminalId") ?: query.word("tabId"))
}

private fun newTask(query: Map<String, String>): LinkTarget {
    val prompt = when (val read = readPrompt(query)) {
        is Read.Bad -> return LinkTarget.Refused(read.reason)
        is Read.Good -> read.prompt
    }
    query["pr"]?.let { named ->
        val (repository, number) = readPullRequest(named) ?: return LinkTarget.Refused(ConnectWords.current.unreadablePullRequest())
        return LinkTarget.PullRequestTask(repository, number, prompt)
    }
    if (prompt == null) return if ("prompt" in query || "repo" in query) LinkTarget.Refused(ConnectWords.current.linkWithoutPrompt()) else LinkTarget.NewTask()
    val repository = query["repo"]?.let { readRepository(it) ?: return LinkTarget.Refused(ConnectWords.current.unreadableRepository()) }
    return LinkTarget.NewTask(prompt, repository, query["provider"]?.trim()?.lowercase()?.ifEmpty { null }, query["model"]?.trim()?.ifEmpty { null })
}

private fun Map<String, String>.word(name: String): String? = this[name]?.trim()?.ifEmpty { null }

private sealed interface Read {
    class Good(val prompt: LinkedPrompt?) : Read
    class Bad(val reason: String) : Read
}

private fun readPrompt(query: Map<String, String>): Read {
    val raw = query["prompt"] ?: return Read.Good(null)
    if (raw.length > MaxLinkedPrompt) return Read.Bad(ConnectWords.current.promptTooLong(MaxLinkedPrompt))
    val prompt = visiblePrompt(raw)
    if (prompt.text.isEmpty() && prompt.hidden > 0) return Read.Bad(ConnectWords.current.promptOnlyHidden())
    return Read.Good(prompt.takeIf { it.text.isNotEmpty() })
}

private fun hiddenCodePoint(c: Int): Boolean = when (c) {
    in 0x00..0x08, 0x0B, 0x0C, in 0x0E..0x1F, in 0x7F..0x9F, 0xAD, 0x34F, 0x61C, 0x115F, 0x1160, 0x17B4, 0x17B5, in 0x180B..0x180F,
    0x200B, 0x200C, 0x200E, 0x200F, in 0x202A..0x202E, in 0x2060..0x206F, 0x3164, in 0xFE00..0xFE0D, 0xFEFF, 0xFFA0, in 0xFFF0..0xFFFB,
    in 0x1BCA0..0x1BCA3, in 0x1D173..0x1D17A, in 0xE0000..0xE0FFF -> true
    else -> false
}

private fun emojiPart(c: Int?): Boolean = c != null && (c in 0x1F000..0x1FAFF || c in 0x2190..0x2BFF || c == 0xFE0F)

/** Models read characters people can't see, so a prompt from outside loses them. Joined emoji stay whole. */
fun visiblePrompt(raw: String): LinkedPrompt {
    var hidden = 0
    val points = raw.replace(Regex("\r\n?|[\u2028\u2029]"), "\n").codePoints().toArray().filter { point -> !hiddenCodePoint(point).also { if (it) hidden++ } }
    val text = StringBuilder()
    points.forEachIndexed { index, point ->
        if (point == 0x200D && !(emojiPart(points.getOrNull(index - 1)) && emojiPart(points.getOrNull(index + 1)))) hidden++ else text.appendCodePoint(point)
    }
    return LinkedPrompt(text.toString().trim(), hidden)
}

private val knownHosts = setOf("github.com", "gitlab.com", "bitbucket.org", "codeberg.org", "git.cafe", "staging.git.cafe")
private val owner = Regex("^[A-Za-z0-9](?:[A-Za-z0-9_-]{0,37}[A-Za-z0-9-])?$")
private val repoName = Regex("^[A-Za-z0-9._-]{1,100}$")

/** `owner/name` means GitHub. A full address must be on a host whose layout is known, since a clone may be offered from it. */
fun readRepository(value: String): LinkedRepository? {
    val text = value.trim()
    if ("://" !in text) {
        val parts = text.split('/')
        val name = parts.getOrNull(1)?.removeSuffix(".git") ?: return null
        val good = parts.size == 2 && owner.matches(parts[0]) && repoName.matches(name) && !name.all { it == '.' }
        return if (good) LinkedRepository("github.com", "${parts[0]}/$name") else null
    }
    val uri = runCatching { URI(text) }.getOrNull() ?: return null
    if (uri.scheme != "https" && uri.scheme != "http") return null
    val host = uri.host?.lowercase()?.removePrefix("www.")?.takeIf { it in knownHosts } ?: return null
    val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
    // GitLab nests groups and marks its own pages with a dash.
    val repository = if (host == "gitlab.com") segments.takeWhile { it != "-" } else segments.take(2)
    if (repository.size < 2 || repository.any { it.all { c -> c == '.' } } || (host != "gitlab.com" && segments.getOrNull(2) == "issues")) return null
    return LinkedRepository(host, repository.joinToString("/").removeSuffix(".git"))
}

private fun readPullRequest(value: String): Pair<LinkedRepository, Int>? {
    val text = value.trim()
    Regex("^([^/\\s#:]+/[^/\\s#]+)(?:/|#)(\\d+)$").find(text)?.let { match ->
        return (readRepository(match.groupValues[1]) ?: return null) to (match.groupValues[2].toIntOrNull() ?: return null)
    }
    val repository = readRepository(text) ?: return null
    val number = Regex("/(?:pull|pulls|merge_requests|pull-requests)/(\\d+)(?=[/?#]|$)").find(text)?.groupValues?.get(1)?.toIntOrNull() ?: return null
    return repository to number
}

private fun queryOf(raw: String?): Map<String, String> = raw.orEmpty().split('&').filter { it.isNotEmpty() }
    .associate { decode(it.substringBefore('=')) to decode(it.substringAfter('=', "")) }

private fun decode(text: String): String = runCatching { URLDecoder.decode(text, "UTF-8") }.getOrDefault(text)
