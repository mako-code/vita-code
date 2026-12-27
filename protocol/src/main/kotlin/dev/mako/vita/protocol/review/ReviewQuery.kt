package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.WireJson
import java.text.Normalizer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class PullFilters(
    val draft: String? = null,
    val review: String? = null,
    val checks: String? = null,
    /** Every group must match, and any name in a group is enough. */
    val labels: List<List<String>>? = null,
    val excludedLabels: List<String>? = null,
    val author: String? = null,
)

@Serializable
data class PullListControls(
    val state: String = "open",
    val involvement: String = "all",
    val filters: PullFilters = PullFilters(),
    val projectId: String? = null,
    val projectEnvironmentId: String? = null,
    val sort: String = "updated",
)

/** Words typed into the search field, with the qualifiers taken out of them. */
data class PullQuery(val text: String, val filters: PullFilters, /** Two different authors were typed, which a request cannot ask for. */ val authorsConflict: Boolean = false)

private val reviewValues = mapOf("approved" to "approved", "changes_requested" to "changes-requested", "changes-requested" to "changes-requested", "required" to "review-required", "review-required" to "review-required", "none" to "none")
private val checkValues = mapOf("success" to "passing", "passing" to "passing", "failure" to "failing", "failing" to "failing")
private val ignored = (
    "archived assignee base closed commenter comments created head in interactions involves language linked mentions merged milestone no org project reactions repo " +
        "review-involves review-requested reviewed-by sort state team team-review-requested team-review-requested-user updated user user-review-requested"
    ).split(' ').toSet()

private const val Quoted = """"((?:[^"\\]|\\"(?![\s,]|$)|\\)*)""""
private val tokenPattern = Regex("""(?:[^\s"]|$Quoted)+""")
private val phrase = Regex("^$Quoted$")
private val quotedOrStray = Regex("""$Quoted|"""")
private val listItem = Regex("""(?:[^,"]|$Quoted)+""")
private val qualifierPattern = Regex("""^(-?)([A-Za-z][A-Za-z0-9_-]*):(.*)$""")
private const val MaxValues = 10
private const val MaxLength = 200

private fun bounded(value: String): String = value.take(if (value.length > MaxLength && value[MaxLength - 1].isHighSurrogate()) MaxLength - 1 else MaxLength).trim()
private fun value(raw: String): String {
    val out = StringBuilder()
    var at = 0
    for (match in quotedOrStray.findAll(raw)) {
        out.append(raw, at, match.range.first).append(match.groupValues[1].replace("\\\"", "\""))
        at = match.range.last + 1
    }
    return out.append(raw, at, raw.length).toString().trim()
}
private fun names(raw: String): List<String> = listItem.findAll(raw).map { value(it.value) }.filter { it.isNotEmpty() }.toList()
private fun boundedNames(names: List<String>) = names.map(::bounded).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(MaxValues)
private fun authorKey(login: String) = login.lowercase().let { if (it == "@me") "me" else it }
private fun groupKey(group: List<String>) = group.map { it.trim().lowercase() }.distinct().sorted()

fun parsePullQuery(raw: String): PullQuery {
    val text = ArrayList<String>()
    val labels = ArrayList<List<String>>()
    val excluded = ArrayList<String>()
    var author: String? = null
    var conflict = false
    var draft: String? = null
    var review: String? = null
    var checks: String? = null
    for (match in tokenPattern.findAll(raw)) {
        val token = match.value
        val qualifier = qualifierPattern.matchEntire(token)
        val rest = qualifier?.groupValues?.get(3).orEmpty()
        val value = value(rest)
        val negated = qualifier?.groupValues?.get(1) == "-"
        val name = qualifier?.groupValues?.get(2).orEmpty()
        val key = if (value.isEmpty()) "" else name.lowercase()
        val lower = value.lowercase()
        val consumed = when (key) {
            "" -> false
            "label" -> boundedNames(names(rest)).let { found ->
                if (found.isEmpty()) false else { if (negated) excluded += found else labels += found; true }
            }
            "author" -> {
                if (!negated) {
                    val login = bounded(if (value.startsWith("@") && lower != "@me" && value.length > 1) value.substring(1) else value)
                    if (author == null && !conflict) author = login else if (author == null || authorKey(author!!) != authorKey(login)) { conflict = true; author = null }
                }
                true
            }
            "draft" -> if (lower == "true" || lower == "false") { draft = if ((lower == "true") != negated) "only" else "hide"; true } else false
            "review" -> reviewValues[lower]?.let { if (!negated) review = it; true } ?: false
            "status", "checks" -> if (key == "status" && lower == "pending") true else checkValues[lower]?.let { if (!negated) checks = it; true } ?: false
            "is" -> { if (lower == "draft") draft = if (negated) "hide" else "only"; true }
            else -> when {
                key in ignored || (!negated && key == "type" && lower == "pr") -> true
                value.startsWith("/") || Regex("""^[A-Za-z]:\\""").containsMatchIn(token) -> false
                else -> {
                    // `team:x` alone is how many projects write their labels.
                    val found = boundedNames(names("$name:$rest").mapIndexed { index, part -> if (index == 0 || ':' in part) part else "$name:$part" }.filterIndexed { index, part -> index > 0 || part != "$name:" })
                    if (found.isEmpty()) false else { if (negated) excluded += found else labels += found; true }
                }
            }
        }
        if (!consumed) (if (phrase.matches(token)) value(token) else token).takeIf { it.isNotEmpty() }?.let { text += it }
    }
    return PullQuery(
        bounded(text.joinToString(" ")),
        PullFilters(
            draft, review, checks,
            labels.distinctBy(::groupKey).take(MaxValues).ifEmpty { null },
            excluded.distinctBy { it.trim().lowercase() }.take(MaxValues).ifEmpty { null },
            author,
        ),
        conflict,
    )
}

/** Typed qualifiers outrank the menu's choices, but labels from both apply together. */
fun PullFilters.combinedWith(typed: PullQuery): PullFilters = PullFilters(
    typed.filters.draft ?: draft,
    typed.filters.review ?: review,
    typed.filters.checks ?: checks,
    (labels.orEmpty() + typed.filters.labels.orEmpty()).distinctBy(::groupKey).ifEmpty { null },
    (excludedLabels.orEmpty() + typed.filters.excludedLabels.orEmpty()).distinctBy { it.trim().lowercase() }.ifEmpty { null },
    if (typed.authorsConflict) null else typed.filters.author ?: author,
)

/** What the menu shows as chosen: a typed qualifier in place of its own value. */
fun PullFilters.shownWith(typed: PullQuery): PullFilters = copy(
    author = (if (typed.authorsConflict) null else typed.filters.author ?: author)?.let { if (authorKey(it) == "me") "me" else it },
    draft = typed.filters.draft ?: draft,
    review = typed.filters.review ?: review,
    checks = typed.filters.checks ?: checks,
)

/** A menu choice takes the qualifier it replaces out of the typed text, which would keep outranking it. */
fun changeFilters(query: String, menu: PullFilters, next: PullFilters, reset: Boolean = false): Pair<String, PullFilters> {
    val shown = menu.shownWith(parsePullQuery(query))
    val author = reset || next.author?.let { if (authorKey(it) == "me") "me" else it } != shown.author
    val draft = reset || next.draft != shown.draft
    val review = reset || next.review != shown.review
    val checks = reset || next.checks != shown.checks
    val cuts = tokenPattern.findAll(query).filter { match ->
        val found = parsePullQuery(match.value).filters
        (author && found.author != null) || (draft && found.draft != null) || (review && found.review != null) || (checks && found.checks != null)
    }.toList()
    var text = query
    for (match in cuts.asReversed()) text = text.substring(0, match.range.first) + text.substring(match.range.last + 1).trimStart()
    return (if (cuts.isEmpty()) query else text.trim()) to next.copy(
        author = if (author) next.author else menu.author,
        draft = if (draft) next.draft else menu.draft,
        review = if (review) next.review else menu.review,
        checks = if (checks) next.checks else menu.checks,
    )
}

/** Lower case without accents, for matching what people type. */
fun folded(text: String): String = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(Regex("\\p{M}+"), "").lowercase()

const val PullPageSize = 30

/** [projects] are the only ones to be asked about, or null for all. */
fun pullListInput(controls: PullListControls, query: String, projects: List<String>? = null): JsonObject {
    val parsed = parsePullQuery(query)
    val filters = controls.filters.combinedWith(parsed).let { it.copy(labels = it.labels?.take(MaxValues), excludedLabels = it.excludedLabels?.take(MaxValues)) }
    return JsonObject(buildMap<String, JsonElement> {
        put("state", JsonPrimitive(controls.state))
        put("involvement", JsonPrimitive(controls.involvement))
        put("filters", WireJson.encodeToJsonElement(PullFilters.serializer(), filters))
        put("limit", JsonPrimitive(PullPageSize))
        if (controls.projectId != null) put("projectId", JsonPrimitive(controls.projectId))
        else if (projects != null) put("projectIds", JsonArray(projects.map(::JsonPrimitive)))
        if (parsed.text.isNotEmpty()) put("query", JsonPrimitive(parsed.text))
    })
}

/** The rows one environment has sent so far, first page and later ones together. */
data class PullPages(
    val head: PullListResult,
    val entries: List<PullEntry> = head.entries,
    val nextCursors: Map<String, String> = head.nextCursors,
    val truncated: Boolean = head.truncated,
    val limit: Int = PullPageSize,
    /** How many pages lie behind the first one. */
    val depth: Int = 0,
) {
    /** A new first page keeps the later ones, unless [fresh] asks to start over. */
    fun under(head: PullListResult, fresh: Boolean = false): PullPages = if (depth > 0 && !fresh) copy(head = head, entries = merged(entries, head.entries)) else PullPages(head)

    /**
     * These rows in place of the [held] ones, read again as far down. What is not among them any more is gone, unless its
     * project could not be read just now. A row that this phone has changed since stays as it is.
     */
    fun inPlaceOf(held: PullPages): PullPages {
        val unread = head.errors.mapTo(HashSet()) { it.projectId }
        val listed = entries.mapTo(HashSet()) { it.key }
        return copy(entries = merged(held.entries, entries).filter { it.key in listed || it.projectId in unread })
    }

    /** What to ask for next, or null at the end. Hosts without cursors are asked again for more. */
    fun next(input: JsonObject): JsonObject? = when {
        nextCursors.isNotEmpty() -> JsonObject(input + mapOf("limit" to JsonPrimitive(PullPageSize), "cursors" to JsonObject(nextCursors.mapValues { JsonPrimitive(it.value) })))
        truncated && limit < 500 -> JsonObject(input + ("limit" to JsonPrimitive(minOf(limit + PullPageSize, 500))))
        else -> null
    }

    fun plus(page: PullListResult, limit: Int) = copy(entries = merged(entries, page.entries), nextCursors = page.nextCursors, truncated = page.truncated, limit = limit, depth = depth + 1)
}

private fun merged(held: List<PullEntry>, fresh: List<PullEntry>): List<PullEntry> {
    val rows = held.associateByTo(LinkedHashMap()) { it.key }
    for (entry in fresh) {
        val old = rows[entry.key]
        if (old == null || (entry.observedAt ?: 0.0) >= (old.observedAt ?: 0.0)) rows[entry.key] = entry
    }
    return rows.values.sortedByDescending { it.updatedAt }
}

data class PlacedPull(val environmentId: String, val entry: PullEntry) {
    val key: String get() = "$environmentId:${entry.key}"
}

/** One environment's answer, as the merged list needs it. */
class PullSource(val environmentId: String, val connected: Boolean, val pages: PullPages, /** `host/repository` of every project it read without an error. */ val covers: Set<String>)

private val meAuthor = Regex("^@?me$", RegexOption.IGNORE_CASE)

/**
 * Merges what every environment answered. The same pull request shows once, preferring a connected
 * environment, and saved rows of an unreachable one hide where a connected one has the answer.
 */
fun mergePulls(sources: List<PullSource>, controls: PullListControls, query: String): List<PlacedPull> {
    val typed = parsePullQuery(query)
    val filters = controls.filters.combinedWith(typed)
    val words = folded(typed.text).split(Regex("\\s+")).filter { it.isNotEmpty() }
    val included = filters.labels?.map { group -> group.map { it.lowercase() } }
    val excluded = filters.excludedLabels?.map { it.lowercase() }
    val covered = sources.filter { it.connected }.flatMapTo(HashSet()) { it.covers }
    val rows = LinkedHashMap<String, Pair<PlacedPull, Boolean>>()
    for (source in sources) {
        val local = source.pages.head.providers.filter { !it.searchesOnHost }.mapTo(HashSet()) { it.host }
        for (entry in source.pages.entries) {
            val viewer = entry.viewer ?: source.pages.head.viewers[entry.host]
            if (controls.state != "all" && entry.state != controls.state) continue
            if (controls.projectId != null && entry.projectId != controls.projectId) continue
            if (controls.projectEnvironmentId != null && source.environmentId != controls.projectEnvironmentId) continue
            if (controls.involvement == "reviewing" && !entry.viewerReviewRequested) continue
            if (controls.involvement == "authored" && (viewer == null || !entry.author?.login.equals(viewer, true))) continue
            if (filters.draft == "only" && !entry.isDraft || filters.draft == "hide" && entry.isDraft) continue
            if (filters.author != null) {
                val wanted = filters.author.trim()
                val login = if (meAuthor.matches(wanted) && !viewer.isNullOrBlank()) viewer else wanted
                if (!entry.author?.login.orEmpty().equals(login, true)) continue
            }
            if (filters.review != null && entry.reviewDecision != null && entry.reviewDecision != filters.review) continue
            if (filters.checks != null && entry.checksState != null && entry.checksState != filters.checks) continue
            val labels = entry.labels.mapTo(HashSet()) { it.name.lowercase() }
            if (included?.any { group -> group.none { it in labels } } == true || excluded?.any { it in labels } == true) continue
            if (words.isNotEmpty() && entry.host in local) {
                val text = folded("${entry.repository} #${entry.number} ${entry.title} ${entry.author?.login.orEmpty()} ${entry.headBranch} ${entry.baseBranch} ${entry.labels.joinToString(" ") { it.name }}")
                if (!words.all { it in text }) continue
            }
            if (!source.connected && "${entry.host}/${entry.repository}".lowercase() in covered) continue
            val held = rows[entry.key]
            if (held == null || (!held.second && source.connected)) rows[entry.key] = PlacedPull(source.environmentId, entry) to source.connected
        }
    }
    val all = rows.values.map { it.first }
    return when (controls.sort) {
        "created" -> all.sortedByDescending { it.entry.createdAt }
        "oldest" -> all.sortedBy { it.entry.updatedAt }
        else -> all.sortedByDescending { it.entry.updatedAt }
    }
}

/** A list's filters under a name, kept on this device. */
@Serializable
data class SavedPullView(val id: String, val name: String, val environmentId: String? = null, val controls: PullListControls = PullListControls(), val query: String = "") {
    fun shows(environmentId: String?, controls: PullListControls, query: String) =
        this.environmentId == environmentId && this.query.trim() == query.trim() && this.controls.normal() == controls.normal()

    private fun PullListControls.normal() = copy(filters = filters.copy(labels = filters.labels?.map { it.sorted() }?.sortedBy { it.toString() }?.ifEmpty { null }, excludedLabels = filters.excludedLabels?.sorted()?.ifEmpty { null }))
}

fun viewNameError(name: String, taken: List<Pair<String, String>>, editing: String? = null): String? {
    val trimmed = name.trim()
    return when {
        trimmed.isEmpty() -> ReviewWords.current.viewNameMissing()
        trimmed.length > 80 -> ReviewWords.current.viewNameLong(80)
        taken.any { (id, other) -> id != editing && other.equals(trimmed, true) } -> ReviewWords.current.viewNameTaken()
        else -> null
    }
}

fun toggledLabels(selected: List<String>, label: String): List<String> =
    if (selected.any { it.equals(label, true) }) selected.filterNot { it.equals(label, true) } else (selected + label).take(MaxValues)

@Serializable
data class IssueFilters(
    val state: String = "open",
    val involvement: String = "all",
    val projectId: String? = null,
    val projectEnvironmentId: String? = null,
    val labels: List<String> = emptyList(),
    val assignee: String? = null,
    val assigneeName: String? = null,
    val sort: String = "updated",
) {
    /** [without] are the projects that are left out. */
    fun input(query: String, refresh: Boolean = false, without: List<String> = emptyList()): JsonObject = JsonObject(buildMap<String, JsonElement> {
        put("state", JsonPrimitive(state))
        put("involvement", JsonPrimitive(involvement))
        put("limit", JsonPrimitive(50))
        put("sort", JsonPrimitive(sort))
        if (projectId != null) put("projectId", JsonPrimitive(projectId))
        else if (without.isNotEmpty()) put("excludeProjectIds", JsonArray(without.take(MostLeftOut).map(::JsonPrimitive)))
        query.trim().take(MaxLength).takeIf { it.isNotEmpty() }?.let { put("query", JsonPrimitive(it)) }
        if (labels.isNotEmpty()) put("labels", kotlinx.serialization.json.JsonArray(labels.take(20).map(::JsonPrimitive)))
        assignee?.let { put("assignee", JsonPrimitive(it)) }
        if (refresh) put("refresh", JsonPrimitive(true))
    })
}

/** A computer takes no longer list of projects to leave out. */
private const val MostLeftOut = 1_000

@Serializable
data class SavedIssueView(val id: String, val name: String, val environmentId: String? = null, val filters: IssueFilters = IssueFilters(), val query: String = "") {
    fun shows(environmentId: String?, filters: IssueFilters, query: String) =
        this.environmentId == environmentId && this.query.trim() == query.trim() && this.filters.copy(labels = this.filters.labels.sorted()) == filters.copy(labels = filters.labels.sorted())
}

/** One environment's issues, with the pages loaded after the first. */
data class IssuePages(
    val head: IssueListResult,
    val entries: List<IssueEntry> = head.entries,
    val errors: List<ListProjectError> = head.errors,
    val nextCursors: Map<String, String> = head.nextCursors,
    val depth: Int = 0,
    /** What the computer was asked for. */
    val filters: IssueFilters = IssueFilters(),
) {
    /** Whose issues they are, the computer has seen to when it was asked just that. Of others only a row that says so itself is known to fit. */
    internal fun fits(entry: IssueEntry, wanted: IssueFilters): Boolean {
        val viewer = head.viewers[entry.host]
        fun assigned(login: String?) = login != null && entry.assignees.any { it.login.equals(login, true) }
        return (wanted.involvement == filters.involvement || when (wanted.involvement) {
            "all" -> true
            "assigned" -> assigned(viewer)
            "authored" -> viewer != null && entry.author?.login.equals(viewer, true)
            else -> false
        }) && (wanted.assignee == null || wanted.assignee == filters.assignee || assigned(wanted.assignee))
    }

    fun plus(page: IssueListResult): IssuePages {
        val rows = entries.associateByTo(LinkedHashMap()) { it.identity }
        page.entries.forEach { rows[it.identity] = it }
        return copy(entries = rows.values.toList(), errors = head.errors + page.errors, nextCursors = page.nextCursors, depth = depth + 1)
    }
}

data class PlacedIssue(val environmentId: String, val entry: IssueEntry) {
    val key: String get() = "$environmentId:${entry.identity}"
}

fun mergeIssues(sources: List<Pair<String, IssuePages>>, filters: IssueFilters, query: String): List<PlacedIssue> {
    val needle = query.trim().lowercase()
    val rows = LinkedHashMap<String, PlacedIssue>()
    for ((environmentId, pages) in sources) {
        val searches = pages.head.trackers.filter { it.capabilities?.search == true }.mapTo(HashSet()) { "${it.tracker} ${it.host.lowercase()}" }
        for (entry in pages.entries) {
            val searched = "${entry.tracker} ${entry.host.lowercase()}" in searches
            // Rows of the filters before stay until the answer to these is there, but only those that hold for both.
            if (filters.state != "all" && entry.state.open != (filters.state == "open")) continue
            if (!pages.fits(entry, filters)) continue
            if (filters.projectId != null && entry.projectId != filters.projectId) continue
            if (!entry.labels.map { it.name.lowercase() }.containsAll(filters.labels.map { it.lowercase() })) continue
            if (needle.isNotEmpty() && !searched && needle !in entry.title.lowercase() && needle !in entry.displayKey.lowercase()) continue
            rows.putIfAbsent(entry.url, PlacedIssue(environmentId, entry))
        }
    }
    return if (filters.sort == "created") rows.values.sortedByDescending { it.entry.createdAt } else rows.values.sortedByDescending { it.entry.updatedAt }
}

/**
 * News comes while somebody reads. What they have seen stays where it was [before], in its new state, and only what
 * is new to them comes in where it belongs.
 */
fun <T> steady(before: List<String>, now: List<T>, key: (T) -> String): List<T> {
    if (before.isEmpty()) return now
    val places = HashMap<String, Int>()
    before.forEachIndexed { index, it -> places[it] = index }
    val rows = now.filter { key(it) in places }.sortedBy { places.getValue(key(it)) }.toMutableList()
    now.forEachIndexed { index, it -> if (key(it) !in places) rows.add(minOf(index, rows.size), it) }
    return rows
}

// What a list may say about itself

/** Where one computer stands in answering for a list. */
enum class SourceState { Asking, Answered, Failed, Away }

/**
 * [online] is null while nothing is known about the computer yet. Saved rows are no answer. What failed stays failed
 * while it is tried again, also over a new connection, or the page would go back and forth between the two.
 */
fun sourceState(online: Boolean?, connecting: Boolean, answered: Boolean, failed: Boolean): SourceState = when {
    online == true -> if (answered) SourceState.Answered else if (failed) SourceState.Failed else SourceState.Asking
    online == null || connecting -> if (failed) SourceState.Failed else SourceState.Asking
    else -> SourceState.Away
}

enum class ListClaim {
    /** Some computer has yet to answer, and there is nothing to show meanwhile. */
    Looking,

    /** Everyone who can be reached has answered, and there is nothing. */
    Nothing,

    /** Nothing was found, but not everyone could be asked. */
    Unsure,

    /** These rows, and maybe more. */
    AtLeast,
    Exactly,
}

/**
 * Nothing is said to be empty before every computer within reach has said so. With [gaps] one of them could not read
 * all of its projects, so there may be more than it told.
 */
fun listClaim(rows: Int, hasMore: Boolean, sources: List<SourceState>, gaps: Boolean = false): ListClaim {
    val asking = SourceState.Asking in sources
    val failed = SourceState.Failed in sources || gaps
    return when {
        rows > 0 -> if (hasMore || asking || failed) ListClaim.AtLeast else ListClaim.Exactly
        asking -> ListClaim.Looking
        failed || SourceState.Answered !in sources -> ListClaim.Unsure
        else -> ListClaim.Nothing
    }
}
