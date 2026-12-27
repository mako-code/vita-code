package dev.mako.vita.protocol

import kotlin.math.log2
import kotlin.math.min
import kotlin.math.pow

private const val DayMs = 24 * 60 * 60 * 1000.0

/** Activity and opens count half as much every two weeks. */
private fun decay(age: Double) = 2.0.pow(-maxOf(0.0, age) / (14 * DayMs))

private val worktreePrefix = Regex("^(?:(?:t3|t3code)/(?=\\S)|t3-(?=[0-9a-f]{8}$))")
private val flatPrefix = Regex("(^| )t3-(?=[0-9a-f]{1,8}(?: |$))")

/** How much a thread is used, which breaks ties between equal matches. */
private fun ThreadShell.use(now: Long): Double {
    // A thread only machines ever wrote in, and nobody opened.
    if (latestUserMessageAt != null && latestUserAuthoredMessageAt == null && opens == null) return 0.65
    val recency = decay((now - (latestUserAuthoredMessageAt ?: createdAt)).toDouble())
    val opened = opens?.let { it.score * decay(now - (it.scoredAt ?: it.openedAt)) } ?: 0.0
    return 1 + recency + (if (opened > 0) 0.5 * log2(1 + opened) else 0.0) + (if (pinnedAt != null) 0.15 else 0.0) - (if (settledOverride == "settled") 0.15 else 0.0)
}

/** The names around a thread that a search also finds it by. */
class SearchNames(
    val project: (HomeThread) -> String?,
    val machine: (HomeThread) -> String?,
    val folder: (HomeThread) -> String?,
) {
    constructor(project: (HomeThread) -> String?, machine: (HomeThread) -> String?) : this(project, machine, { null })
}

/** "#123", "pr 123", "ABC-12", "owner/repo#12" or a link, which name one pull request or issue exactly. */
private sealed interface NamedItem {
    class Key(val kind: String?, val key: String) : NamedItem
    class Scoped(val text: String) : NamedItem
    class Link(val url: String) : NamedItem
}

private val itemRoute = "/(?:pulls?|pull-requests|issues?|merge_requests)/(?:\\d+|[a-z][a-z0-9_]*-\\d+)(?=[/?#]|$)"
private val throughRoute = Regex("^.*$itemRoute")
private val linkShape = Regex("^(?:https?://[^\\s/]+|[^\\s/]+\\.[^\\s/]+)/\\S+$")
private val webStart = Regex("^https?://")
private val webRest = Regex("[?#].*$")

private fun plainLink(url: String): String {
    val bare = url.lowercase().replace(webStart, "").replace(webRest, "").trimEnd('/')
    return throughRoute.find(bare)?.value ?: bare
}

private val namedNumber = Regex("^(?:(pr|pull request|pull|issue)\\s*)?#?\\s*(\\d+)$")
private val issueKey = Regex("^[a-z][a-z0-9_]*-\\d+$")
private val itemRoutePattern = Regex(itemRoute)
private val scopedNumber = Regex("^[\\w.-]+(?:/[\\w.-]+)+#\\d+$")

private fun namedItem(query: String): NamedItem? {
    val text = query.trim('"').trim()
    namedNumber.find(text)?.let { match ->
        val kind = match.groupValues[1].ifEmpty { null }?.let { if (it == "issue") "issue" else "pr" }
        return NamedItem.Key(kind, match.groupValues[2])
    }
    if (issueKey.matches(text)) return NamedItem.Key("issue", text)
    val isRoute = linkShape.matches(text) && itemRoutePattern.containsMatchIn(text)
    if (scopedNumber.matches(text) && !isRoute) return NamedItem.Scoped(text)
    return if (linkShape.matches(text)) NamedItem.Link(plainLink(text)) else null
}

private fun NamedItem.names(key: String, kind: String, references: List<String>): Boolean = when (this) {
    is NamedItem.Key -> this.key == key && (this.kind ?: kind) == kind
    is NamedItem.Scoped -> references.any { it.lowercase() == text }
    is NamedItem.Link -> references.any { plainLink(it) == url }
}

private fun PullRequestLink.references() = listOf("$repository#$number", url)

private class Match(val quality: Double, val wholeWords: Boolean, val strong: Boolean, val score: Double, val use: Double, val linked: Boolean, val settled: Boolean, val byName: Boolean) {
    val rank: Int get() = if (quality >= WholeName) 3 else if (quality >= 0.7) 2 else if (quality >= 0.4) 1 else 0
}

private val best = compareByDescending<Match> { it.linked }.thenByDescending { it.rank }.thenByDescending { it.wholeWords }
    .thenByDescending { it.score }.thenBy { it.settled }.thenByDescending { it.use }

private val pullWord = Regex("^(?:pr|pull request|pull)\\s*(?=#?\\d)")
private val hashStart = Regex("^#\\s*")

private class PreparedQuery(folded: String) {
    val named = namedItem(folded)
    val exact = folded.startsWith("\"")
    val plain = folded.trim('"')
    val words: String = run {
        val stripped = plain.replace(pullWord, "").replace(hashStart, "")
            .replace(worktreePrefix, "").replace(flatPrefix, "$1")
        if (exact && stripped.isNotEmpty()) "\"$stripped\"" else stripped
    }
    val terms = SearchTerms(words)
}

private fun score(query: PreparedQuery, thread: HomeThread, names: SearchNames, now: Long, typos: Boolean): Match? {
    val shell = thread.shell
    val pulls = shell.pulls + listOfNotNull(shell.branchPullRequest).filter { branch -> shell.pulls.none { it.url == branch.url } }
    val titled = pulls.sortedByDescending { it.snapshot?.updatedAt ?: it.linkedAt ?: 0 }.take(3).toSet()
    val branch = shell.branch?.replace(worktreePrefix, "")
    val project = names.project(thread)
    val folder = names.folder(thread)?.takeUnless { it == project }
    val machine = names.machine(thread)
    val fields = buildList {
        add(WeightedField(shell.title, 1.0, midWord = true))
        for (pull in pulls) {
            add(WeightedField("#${pull.number}", 1.0))
            // Only the newest few by title: a thread linked to dozens would match almost any word.
            if (pull in titled && pull.snapshot != null) add(WeightedField(pull.snapshot.title, 0.5))
        }
        if (branch != null) add(WeightedField(branch, 0.6))
        project?.let { add(WeightedField(it, 0.25, context = true)) }
        folder?.let { add(WeightedField(it, 0.25, context = true)) }
        machine?.let { add(WeightedField(it, 0.25, context = true)) }
    }
    val linked = query.named?.let { item ->
        pulls.any { item.names(it.number.toString(), "pr", it.references()) } || shell.issues.any { issue ->
            val scoped = if (issue.displayKey.startsWith("#")) listOf(issue.scope + issue.displayKey) else emptyList()
            item.names(issue.displayKey.lowercase().removePrefix("#"), "issue", scoped + issue.url)
        }
    } == true
    val use = shell.use(now)
    fun match(quality: Double, whole: Boolean, strong: Boolean, byName: Boolean = false) =
        Match(quality, whole, strong, quality * min(2.5, use), use, linked, shell.settledOverride == "settled", byName)
    if (linked) return match(WholeName, whole = true, strong = true)
    val found = matchFields(query.terms, fields, typos)
    if (found != null) {
        if (!found.inFirst && ' ' in query.words && !explained(query.terms, pulls, branch, listOfNotNull(project, folder, machine), typos)) return null
        return match(found.quality, found.wholeWords, found.strong, byName = !found.inFirst && onlyByName(query.terms, fields, typos))
    }
    if (query.plain.length < 8) return null
    val references = listOf(shell.id) + pulls.flatMap { it.references() }
    val anywhere = query.plain.any { it.isDigit() }
    val refers = references.any { reference ->
        val text = reference.lowercase()
        if (!anywhere) return@any text.startsWith(query.plain)
        val at = text.indexOf(query.plain)
        (at >= 0 && text.getOrNull(at + query.plain.length)?.isDigit() != true) || (query.plain.startsWith(text) && query.plain.getOrNull(text.length)?.isDigit() != true)
    }
    return if (refers) match(0.6, whole = false, strong = true) else null
}

/** Several words that miss the title must come from one place, or from the project and one other. Scattered hits read as junk. */
private fun explained(words: SearchTerms, pulls: List<PullRequestLink>, branch: String?, names: List<String>, typos: Boolean): Boolean {
    val places = pulls.map { "#${it.number} ${it.snapshot?.title.orEmpty()}" } + listOfNotNull(branch) + names
    fun holds(text: String, query: String) = matchFields(query, listOf(WeightedField(text, 1.0)), typos) != null
    if (places.any { matchFields(words, listOf(WeightedField(it, 1.0)), typos) != null }) return true
    if (words.exact) return false
    val tokens = words.tokens
    val rest = tokens.filter { token -> names.none { holds(it, token) } }
    if (rest.size == tokens.size) return false
    return rest.isEmpty() || places.any { holds(it, rest.joinToString(" ")) }
}

/** Whether none of the words is found in the thread itself, only in what its project or computer is called. */
private fun onlyByName(words: SearchTerms, fields: List<WeightedField>, typos: Boolean): Boolean {
    val own = fields.filter { !it.context }
    if (words.exact) return matchFields(words, own, typos) == null
    val tokens = words.tokens
    return tokens.filter { it !in fillers }.ifEmpty { tokens }.none { matchFields(it, own, typos) != null }
}

/** A thread that a search found. [byName] is one that nothing speaks for but the name of its project or computer. */
class FoundThread(val thread: HomeThread, val byName: Boolean)

fun searchThreads(threads: List<HomeThread>, query: String, names: SearchNames, now: Long): List<HomeThread> = findThreads(threads, query, names, now).map { it.thread }

/** Threads by title, branch, project, machine, pull request and issue, the best first. Typos count only when nothing matches cleanly. */
fun findThreads(threads: List<HomeThread>, query: String, names: SearchNames, now: Long): List<FoundThread> {
    val folded = foldQuery(query)
    if (folded.isEmpty()) return emptyList()
    val prepared = PreparedQuery(folded)
    fun rank(typos: Boolean) = threads.mapNotNull { thread -> score(prepared, thread, names, now, typos)?.let { thread to it } }
    val clean = rank(false)
    val ranked = if (clean.any { it.second.strong }) clean else rank(true)
    return ranked.sortedWith(compareBy(best) { it.second }).map { (thread, match) -> FoundThread(thread, match.byName) }
}

/**
 * The message that stands above the threads found [FoundThread.byName], which can be all of a project: the best one with
 * whole words in a thread that is neither listed nor [open]. Null when there is none. Once the results are [settled] the
 * [held] one stays, and none is added above rows that somebody may already reach for.
 */
fun leadingMessage(found: List<FoundThread>, ranked: List<MessageMatch>, open: String?, settled: Boolean, held: String?): String? {
    if (found.none { it.byName }) return null
    val listed = found.mapTo(HashSet()) { it.thread.key }
    return ranked.firstOrNull { it.key !in listed && if (settled) it.key == held else it.quality >= WordsQuality && it.key != open }?.key
}

/** One thread whose messages match, as its server found it. */
data class MessageMatch(
    val environmentId: String,
    val threadId: String,
    val snippet: String,
    val messageId: String?,
    val fromUser: Boolean,
    val quality: Double,
    val hits: Int,
    val at: String,
) {
    val key: String get() = threadKey(environmentId, threadId)

    companion object {
        fun of(environmentId: String, from: kotlinx.serialization.json.JsonObject): MessageMatch? = MessageMatch(
            environmentId,
            threadId = from["threadId"].str() ?: return null,
            snippet = from["snippet"].str().orEmpty(),
            messageId = from["messageId"].str(),
            fromUser = from["source"].str() == "user",
            quality = (from["quality"] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toDoubleOrNull() ?: 1.0,
            hits = (from["hits"].long() ?: 1).toInt(),
            at = from["messageCreatedAt"].str().orEmpty(),
        )
    }
}

/** From here on a message holds the words, and not just a part of one. */
private const val WordsQuality = 0.8

fun rankMessages(matches: List<MessageMatch>, threads: Map<String, HomeThread>, now: Long): List<MessageMatch> {
    fun tier(match: MessageMatch) = if (match.quality >= 1.25) 2 else if (match.quality >= WordsQuality) 1 else 0
    fun score(match: MessageMatch) =
        (1 + log2(1.0 + match.hits)) * min(2.5, threads.getValue(match.key).shell.use(now)) * if (match.fromUser) 1.35 else 1.0
    return matches.filter { it.key in threads }.sortedWith(
        compareByDescending<MessageMatch>(::tier).thenByDescending { it.quality }.thenByDescending(::score).thenByDescending { it.at },
    )
}

/** Results already read keep their place. What a slower machine adds goes below them. */
fun keepPlaces(shown: List<String>, ranked: List<String>): List<String> {
    val listed = ranked.toHashSet()
    val kept = shown.filter { it in listed }
    val held = kept.toHashSet()
    return kept + ranked.filter { it !in held }
}

/** The last ten searches, newest first. */
fun rememberSearch(history: List<String>, query: String): List<String> =
    query.trim().let { if (it.isEmpty()) history else (listOf(it) + (history - it)).take(10) }
