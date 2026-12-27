package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.Millis
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
data class IssueRef(val projectId: String, val tracker: String, val host: String? = null, val scope: String, val key: String) {
    fun json(vararg extra: Pair<String, JsonElement?>): JsonObject = JsonObject(buildMap {
        put("projectId", JsonPrimitive(projectId))
        put("tracker", JsonPrimitive(tracker))
        if (host != null) put("host", JsonPrimitive(host))
        put("scope", JsonPrimitive(scope))
        put("key", JsonPrimitive(key))
        extra.forEach { (name, value) -> if (value != null) put(name, value) }
    })
}

@Serializable
data class IssueState(val category: String, val name: String, val closeReason: String? = null) {
    val open: Boolean get() = category == "open"
    val completed: Boolean get() = !open && closeReason == "completed"
}

@Serializable
data class IssueEntry(
    val projectId: String,
    val projectTitle: String = "",
    val tracker: String,
    val host: String,
    val scope: String,
    val key: String,
    val displayKey: String,
    val title: String,
    val url: String,
    val author: Actor? = null,
    val state: IssueState,
    val createdAt: Millis,
    val updatedAt: Millis,
    val closedAt: Millis? = null,
    val assignees: List<Actor> = emptyList(),
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    val commentCount: Int = 0,
) {
    val ref: IssueRef get() = IssueRef(projectId, tracker, host, scope, key)
    val identity: String get() = "$tracker:${host.lowercase()}:${scope.lowercase()}:${key.lowercase()}"

    /** Linear and Jira keys name their team. A bare number needs its repository beside it. */
    val shownKey: String get() = if (displayKey.startsWith("#")) "${scope.substringAfterLast('/')} $displayKey" else displayKey
}

@Serializable
data class IssueCapabilities(
    val create: Boolean = false,
    val edit: Boolean = false,
    val comment: Boolean = false,
    val labels: Boolean = false,
    val assignees: Boolean = false,
    val reactions: Boolean = false,
    val templates: Boolean = false,
    val linkedPullRequests: Boolean = false,
    val events: Boolean = false,
    val search: Boolean = false,
    val internalComments: Boolean? = null,
)

@Serializable
data class IssueTrackerInfo(val tracker: String, val host: String, val projectCount: Int = 0, val capabilities: IssueCapabilities? = null, val configured: Boolean = true, val detail: String? = null)

@Serializable
data class IssueScope(val projectId: String, val tracker: String, val host: String? = null, val scope: String) {
    fun json(query: String? = null): JsonObject = JsonObject(buildMap {
        put("projectId", JsonPrimitive(projectId))
        put("tracker", JsonPrimitive(tracker))
        if (host != null) put("host", JsonPrimitive(host))
        put("scope", JsonPrimitive(scope))
        if (query != null) put("query", JsonPrimitive(query))
    })
}

@Serializable
data class IssueListResult(
    val viewers: Map<String, String> = emptyMap(),
    val trackers: List<IssueTrackerInfo> = emptyList(),
    @Serializable(IssuesOnce::class) val entries: List<IssueEntry> = emptyList(),
    val errors: List<ListProjectError> = emptyList(),
    val nextCursors: Map<String, String> = emptyMap(),
    val scopes: List<IssueScope>? = null,
)

@Serializable
data class IssueComment(
    val id: String,
    val author: Actor? = null,
    val body: String = "",
    val createdAt: Millis,
    val url: String? = null,
    val reactions: List<Reaction>? = null,
    val internal: Boolean? = null,
)

@Serializable
data class IssueEventReference(val repository: String, val number: Int, val kind: String, val url: String)

@Serializable
data class IssueEvent(val id: String, val kind: String, val actor: Actor? = null, val createdAt: Millis, val detail: String? = null, val reference: IssueEventReference? = null)

@Serializable
data class IssuePull(val repository: String, val number: Int, val title: String, val url: String, val state: String, val isDraft: Boolean = false, val closesIssue: Boolean = false)

@Serializable
data class IssuePermissions(val setState: Boolean = false, val comment: Boolean = false, val edit: Boolean = false, val labels: Boolean = false, val assignees: Boolean = false)

@Serializable
data class IssueDetail(
    val projectId: String,
    val projectTitle: String = "",
    val tracker: String,
    val host: String,
    val scope: String,
    val key: String,
    val displayKey: String,
    val title: String,
    val url: String,
    val author: Actor? = null,
    val state: IssueState,
    val createdAt: Millis,
    val updatedAt: Millis,
    val closedAt: Millis? = null,
    val assignees: List<Actor> = emptyList(),
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    val commentCount: Int = 0,
    val writable: Boolean = false,
    val capabilities: IssueCapabilities = IssueCapabilities(),
    val viewerPermissions: IssuePermissions = IssuePermissions(),
    val states: List<IssueState> = emptyList(),
    val viewer: String? = null,
    val body: String = "",
    val reactions: List<Reaction>? = null,
    @Serializable(IssueCommentsOnce::class) val comments: List<IssueComment> = emptyList(),
    val commentAudiences: Boolean? = null,
    val commentsCursor: String? = null,
    val commentsUnavailable: Boolean? = null,
    @Serializable(IssueEventsOnce::class) val events: List<IssueEvent> = emptyList(),
    @Serializable(IssuePullsOnce::class) val linkedPullRequests: List<IssuePull> = emptyList(),
)

@Serializable
data class IssueCommentsPage(@Serializable(IssueCommentsOnce::class) val comments: List<IssueComment> = emptyList(), val nextCursor: String? = null)

@Serializable
data class AssigneeCandidate(val id: String, val login: String, val name: String? = null, val avatarUrl: String? = null)

@Serializable
data class IssueCandidates(
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    @Serializable(AssigneesOnce::class) val assignees: List<AssigneeCandidate> = emptyList(),
    val assigneeSearch: Boolean? = null,
    val truncated: Boolean = false,
)

fun trackerLabel(kind: String): String = when (kind) {
    "linear" -> "Linear"
    "jira" -> "Jira"
    else -> Forge.known(kind)?.label ?: kind
}
