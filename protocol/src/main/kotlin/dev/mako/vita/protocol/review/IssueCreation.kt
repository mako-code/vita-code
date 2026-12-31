package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.OnceEach
import dev.mako.vita.protocol.once
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The same repository on two computers can use different accounts. Keep these choices separate. */
data class IssueDestination(val scope: IssueScope, val capabilities: IssueCapabilities)

/** Only explicit bindings can be written to. An issue in a listing may come from an unrelated repository. */
fun IssueListResult.destinations(): List<IssueDestination> =
    scopes.orEmpty().once("issue destinations") { it }.mapNotNull { place ->
        val tracker = trackers.singleOrNull { it.tracker == place.tracker && (place.host == null || it.host.equals(place.host, true)) }
        val rights = tracker?.capabilities
        if (tracker?.configured != true || rights?.create != true || errors.any { it.projectId == place.projectId }) null
        else IssueDestination(place, rights)
    }

@Serializable
data class IssueTemplate(
    val key: String, val name: String, val about: String = "", val title: String = "", val body: String = "",
    val labels: List<String> = emptyList(), val assignees: List<String> = emptyList(),
) {
    fun draft() = IssueDraft(title, body, labels.distinctBy { it.lowercase() }, assignees.distinct(), key)
}

@Serializable
data class ExternalIssueTemplate(val name: String, val about: String = "", val url: String)

private object TemplatesOnce : OnceEach<IssueTemplate>(IssueTemplate.serializer(), "issue templates", { it.key })
private object ExternalOnce : OnceEach<ExternalIssueTemplate>(ExternalIssueTemplate.serializer(), "external issue templates", { it.url })

@Serializable
data class IssueTemplates(
    val blankIssuesEnabled: Boolean,
    @Serializable(TemplatesOnce::class) val templates: List<IssueTemplate> = emptyList(),
    @Serializable(ExternalOnce::class) val externalTemplates: List<ExternalIssueTemplate> = emptyList(),
) {
    fun accepts(draft: IssueDraft): Boolean = blankIssuesEnabled || templates.any { it.key == draft.template }
}

/** A template is a starting point. Only the resulting text and choices are sent to the tracker. */
@Serializable
data class IssueDraft(
    val title: String = "",
    val body: String = "",
    val labels: List<String> = emptyList(),
    val assignees: List<String> = emptyList(),
    val template: String? = null,
    /** A write without a receipt must be checked before being sent again. */
    val unconfirmed: Boolean = false,
    /** A tracker can address people by opaque IDs. Retain the names the user actually picked. */
    val assigneeNames: Map<String, String> = emptyMap(),
    /** Edits made while waiting for a receipt must not change which issue the phone looks for. */
    val submittedTitle: String? = null,
) {
    fun request(destination: IssueDestination, templates: IssueTemplates?): JsonObject? {
        val rights = destination.capabilities
        if (!rights.create || unconfirmed || title.isBlank() || title.length > 1024 || body.length > 65_536) return null
        if (rights.templates && templates?.accepts(this) != true) return null
        if (labels.size > 50 || assignees.size > 25 || labels.any { it.isBlank() } || assignees.any { it.isBlank() }) return null
        if (!rights.labels && labels.isNotEmpty() || !rights.assignees && assignees.isNotEmpty()) return null
        return JsonObject(destination.scope.json() + mapOf(
            "title" to JsonPrimitive(title.trim()),
            "body" to JsonPrimitive(body),
            "labels" to JsonArray(labels.map(::JsonPrimitive)),
            "assignees" to JsonArray(assignees.map(::JsonPrimitive)),
        ))
    }
}

/** A project can have several trackers. Match on the phone so the submitted title never goes to the others. */
fun IssueListResult.possibleIssues(place: IssueScope, title: String): List<IssueEntry> {
    val host = place.host ?: trackers.singleOrNull { it.tracker == place.tracker }?.host ?: return emptyList()
    val spaces = Regex("\\s+")
    fun normalized(text: String) = folded(text.trim()).replace(spaces, " ")
    val expected = normalized(title)
    if (expected.isBlank()) return emptyList()
    return entries.filter { issue ->
        issue.projectId == place.projectId && issue.tracker == place.tracker &&
            issue.host.equals(host, true) && issue.scope.equals(place.scope, true)
    }.mapNotNull { issue ->
        val actual = normalized(issue.title)
        // Some trackers add a prefix. Rank an exact title ahead of a possible match.
        if (actual == expected || expected.length >= 8 && expected in actual) issue to (actual == expected) else null
    }.sortedWith(compareByDescending<Pair<IssueEntry, Boolean>> { it.second }.thenByDescending { it.first.createdAt })
        .map { it.first }
}

@Serializable
data class CreatedIssue(val key: String, val displayKey: String, val url: String) {
    init { require(key.isNotBlank() && displayKey.isNotBlank() && url.isNotBlank()) }
}
