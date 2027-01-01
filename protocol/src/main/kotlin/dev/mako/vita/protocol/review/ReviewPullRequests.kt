package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.Millis
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Names one pull request on one environment. Every read and write carries it. */
@Serializable
data class PullRef(val projectId: String, val host: String? = null, val repository: String, val number: Int) {
    fun json(vararg extra: Pair<String, kotlinx.serialization.json.JsonElement?>): JsonObject = JsonObject(buildMap {
        put("projectId", JsonPrimitive(projectId))
        if (host != null) put("host", JsonPrimitive(host))
        put("repository", JsonPrimitive(repository))
        put("number", JsonPrimitive(number))
        extra.forEach { (key, value) -> if (value != null) put(key, value) }
    })
}

@Serializable
data class Actor(val login: String, val name: String? = null, val avatarUrl: String? = null, val isBot: Boolean? = null)

@Serializable
data class ForgeLabel(val name: String, val color: String? = null, val description: String? = null)

@Serializable
data class PullCheck(
    val name: String,
    val status: String,
    val description: String? = null,
    val url: String? = null,
    val required: Boolean? = null,
    val placeholder: Boolean? = null,
)

@Serializable
data class Reaction(val content: String, val count: Int, val actors: List<String> = emptyList(), val viewerHasReacted: Boolean = false)

@Serializable
data class StackPlace(val number: Int, val position: Int, val size: Int, val base: String)

@Serializable
data class PullEntry(
    val stack: StackPlace? = null,
    val viewer: String? = null,
    val provider: String,
    val host: String,
    val projectId: String,
    val projectTitle: String = "",
    val repository: String,
    val number: Int,
    val title: String,
    val url: String,
    val author: Actor? = null,
    val headBranch: String = "",
    val baseBranch: String = "",
    val state: String,
    val isDraft: Boolean = false,
    val mergeability: String = "unknown",
    val rebaseRequired: Boolean? = null,
    val additions: Int = 0,
    val deletions: Int = 0,
    val createdAt: Millis,
    val updatedAt: Millis,
    val observedAt: Double? = null,
    val viewerReviewRequested: Boolean = false,
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    val reviewDecision: String? = null,
    val checksState: String? = null,
    val visibility: String? = null,
) {
    val ref: PullRef get() = PullRef(projectId, host, repository, number)
    val key: String get() = "${host.lowercase()}:${repository.lowercase()}:$number"
}

@Serializable
data class PullProvider(
    val host: String,
    val kind: String,
    val searchesOnHost: Boolean = false,
    val projectIds: List<String>? = null,
    val configured: Boolean = true,
    val detail: String? = null,
)

@Serializable
data class ListProjectError(val projectId: String, val projectTitle: String, val message: String, val reason: String? = null)

@Serializable
data class PullListResult(
    val viewers: Map<String, String> = emptyMap(),
    val providers: List<PullProvider> = emptyList(),
    @Serializable(PullsOnce::class) val entries: List<PullEntry> = emptyList(),
    val errors: List<ListProjectError> = emptyList(),
    val truncated: Boolean = false,
    val nextCursors: Map<String, String> = emptyMap(),
)

@Serializable
data class PullStat(val projectId: String, val host: String? = null, val repository: String, val number: Int, val additions: Int, val deletions: Int)

@Serializable
data class PullStats(val stats: List<PullStat> = emptyList())

@Serializable
data class ReviewAbility(
    val inlineComment: Boolean = false,
    val rangeComment: Boolean? = null,
    val reply: Boolean = false,
    val resolve: Boolean = false,
    val verdicts: List<String> = emptyList(),
)

@Serializable
data class ReviewerAbility(val request: Boolean = false, val listCandidates: Boolean = false, val searchCandidates: Boolean? = null)

@Serializable
data class EditAbility(val changeRequest: Boolean = false, val comment: Boolean = false, val maintainerEdits: Boolean? = null)

/** What the host can do at all. */
@Serializable
data class PullCapabilities(
    val diff: Boolean = true,
    val comment: Boolean = false,
    val actions: List<String> = emptyList(),
    val mergeMethods: List<String> = emptyList(),
    val deleteBranch: Boolean? = null,
    val updateMethods: List<String>? = null,
    val search: Boolean = false,
    val reactions: Boolean? = null,
    val viewedFiles: String? = null,
    val review: ReviewAbility = ReviewAbility(),
    val reviewers: ReviewerAbility = ReviewerAbility(),
    val edit: EditAbility? = null,
    val artifacts: Boolean? = null,
    val stacks: Boolean? = null,
    val stackActions: Boolean? = null,
    val stackAutoMerge: Boolean? = null,
    val labels: Boolean? = null,
    val mentions: Boolean? = null,
    val referenceSigils: List<String>? = null,
    val checksAlwaysReport: Boolean? = null,
    val withheldFileDiff: Boolean? = null,
)

/** What the signed-in account may do. */
@Serializable
data class PullPermissions(
    val actions: List<String> = emptyList(),
    val comment: Boolean = false,
    val resolve: Boolean = false,
    val verdicts: List<String> = emptyList(),
    val requestReviewers: Boolean = false,
    val updateMethods: List<String>? = null,
    val labels: Boolean? = null,
    val editChangeRequest: Boolean? = null,
    val maintainerEdits: Boolean? = null,
    val approvalAdvisory: Boolean? = null,
)

@Serializable
data class MergeAllowed(
    val merge: Boolean = false,
    val squash: Boolean = false,
    val rebase: Boolean = false,
    @SerialName("fast-forward") val fastForward: Boolean? = null,
) {
    operator fun get(method: String): Boolean = when (method) {
        "merge" -> merge
        "squash" -> squash
        "rebase" -> rebase
        "fast-forward" -> fastForward == true
        else -> false
    }
}

@Serializable
data class MergeQueue(val state: String, val position: Int = 0)

@Serializable
data class PullDetail(
    val provider: String,
    val capabilities: PullCapabilities = PullCapabilities(),
    val viewerPermissions: PullPermissions = PullPermissions(),
    val projectId: String,
    val projectTitle: String = "",
    val workspaceRoot: String = "",
    val repository: String,
    val number: Int,
    val title: String,
    val body: String = "",
    val url: String,
    val author: Actor? = null,
    val state: String,
    val isDraft: Boolean = false,
    val mergeability: String = "unknown",
    val rebaseRequired: Boolean? = null,
    val additions: Int = 0,
    val deletions: Int = 0,
    val changedFiles: Int = 0,
    val headBranch: String,
    val headRepositoryNameWithOwner: String? = null,
    val headSha: String? = null,
    val baseBranch: String,
    val createdAt: Millis,
    val updatedAt: Millis,
    val observedAt: Double? = null,
    val mergedAt: Millis? = null,
    val mergeCommitSha: String? = null,
    val closedAt: Millis? = null,
    val reviewers: List<Actor> = emptyList(),
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    val checks: List<PullCheck> = emptyList(),
    val mergeCapabilities: MergeAllowed = MergeAllowed(),
    val viewer: String? = null,
    val baseComparison: String? = null,
    val behindBy: Int? = null,
    val autoMergeEnabled: Boolean? = null,
    val autoMergeMethod: String? = null,
    val mergeQueue: MergeQueue? = null,
    val workflowApprovalsRequired: Int? = null,
    val reviewDecision: String? = null,
    val maintainerCanModify: Boolean? = null,
    val visibility: String? = null,
    val unresolvedThreadsBlockMerge: Boolean = false,
)

@Serializable
data class PullChecks(
    val observedAt: Double? = null,
    val state: String,
    val checks: List<PullCheck> = emptyList(),
    val workflowApprovalsRequired: Int? = null,
)

@Serializable
data class PullComment(
    val id: String,
    val kind: String,
    val author: Actor? = null,
    val body: String = "",
    val createdAt: Millis,
    val editedAt: Millis? = null,
    val url: String? = null,
    val path: String? = null,
    val reviewState: String? = null,
    val reactions: List<Reaction>? = null,
    val canEdit: Boolean? = null,
    /** Whether the host counts this approval now. False means that it once was one. Null where the host does not say. */
    val approvalConfirmed: Boolean? = null,
    val internal: Boolean? = null,
)

@Serializable
data class ThreadComment(
    val id: String,
    val author: Actor? = null,
    val body: String = "",
    val createdAt: Millis,
    val editedAt: Millis? = null,
    val url: String? = null,
    val reviewUrl: String? = null,
    val reactions: List<Reaction>? = null,
    val canEdit: Boolean? = null,
    val internal: Boolean? = null,
)

/** A discussion on a line, a file, or (without a path) the whole change. */
@Serializable
data class Discussion(
    val id: String,
    val path: String? = null,
    val line: Int? = null,
    val side: String = "right",
    val isResolved: Boolean = false,
    val isOutdated: Boolean = false,
    @Serializable(ThreadCommentsOnce::class) val comments: List<ThreadComment> = emptyList(),
    val commentCount: Int? = null,
    val nextCommentsCursor: String? = null,
    val canResolve: Boolean? = null,
) {
    val count: Int get() = commentCount ?: comments.size
}

@Serializable
data class PullCommit(
    val oid: String,
    val messageHeadline: String = "",
    val committedDate: Millis,
    val additions: Int? = null,
    val deletions: Int? = null,
    val changedFiles: Int? = null,
    val authors: List<Actor>? = null,
)

@Serializable
data class PullActivity(
    val author: Actor? = null,
    val reviewers: List<Actor>? = null,
    @Serializable(PullCommentsOnce::class) val comments: List<PullComment> = emptyList(),
    val commentCount: Int = 0,
    val commentsTruncated: Boolean = false,
    val reviewThreadsTruncated: Boolean? = null,
    @Serializable(DiscussionsOnce::class) val reviewThreads: List<Discussion> = emptyList(),
    @Serializable(DiscussionsOnce::class) val overviewThreads: List<Discussion>? = null,
    @Serializable(CommitsOnce::class) val commits: List<PullCommit> = emptyList(),
    val reactions: List<Reaction>? = null,
    /** Who approves now, from hosts that know it although the history was too long to read whole. */
    val currentApprovers: List<Actor>? = null,
) {
    val discussions: List<Discussion> get() = if (overviewThreads.isNullOrEmpty()) reviewThreads else reviewThreads + overviewThreads
    val newestCommit: Millis by lazy { commits.maxOfOrNull { it.committedDate } ?: 0 }
}

@Serializable
data class StackLayer(val number: Int, val title: String? = null, val isDraft: Boolean? = null, val headSha: String? = null, val headBranch: String = "", val state: String)

@Serializable
data class PullStack(val id: String, val number: Int, val url: String = "", val base: String = "", val layers: List<StackLayer> = emptyList())

@Serializable
data class LinkedThread(val id: String, val projectId: String, val title: String, val archivedAt: Millis? = null, val settled: Boolean? = null)

@Serializable
data class LinkedThreads(@Serializable(LinkedThreadsOnce::class) val threads: List<LinkedThread> = emptyList())

@Serializable
data class OmittedStat(val path: String, val additions: Double = 0.0, val deletions: Double = 0.0)

@Serializable
data class DiffPage(
    val patch: String,
    val truncated: Boolean = false,
    val nextCursor: String? = null,
    val omittedFileStats: List<OmittedStat>? = null,
    val withheldFilesReadable: Boolean? = null,
)

@Serializable
data class FileContents(val oldContents: String, val newContents: String)

@Serializable
data class FileViewed(val path: String, val state: String)

@Serializable
data class FilesViewed(val files: List<FileViewed> = emptyList(), val truncated: Boolean = false)

@Serializable
data class LineCount(val additions: Int = 0, val deletions: Int = 0)

@Serializable
data class ChangeBreakdown(
    val code: LineCount = LineCount(),
    val tests: LineCount = LineCount(),
    val mocks: LineCount = LineCount(),
    val generated: LineCount = LineCount(),
    val docs: LineCount = LineCount(),
)

@Serializable
data class ReviewerCandidate(val id: String, val kind: String, val login: String, val name: String? = null, val avatarUrl: String? = null, val isRequested: Boolean = false)

@Serializable
data class ReviewerCandidates(@Serializable(ReviewersOnce::class) val candidates: List<ReviewerCandidate> = emptyList(), val truncated: Boolean = false)

@Serializable
data class LabelCandidate(val name: String, val color: String? = null, val description: String? = null, val isApplied: Boolean = false)

@Serializable
data class LabelCandidates(@Serializable(LabelCandidatesOnce::class) val candidates: List<LabelCandidate> = emptyList(), val truncated: Boolean = false)

@Serializable
data class ReferenceCandidate(val reference: String, val kind: String, val number: Int, val title: String = "", val state: String = "open")

@Serializable
data class FilterOptions(
    @Serializable(LabelsOnce::class) val labels: List<ForgeLabel> = emptyList(),
    val authors: List<Actor> = emptyList(),
    val references: List<ReferenceCandidate> = emptyList(),
    val truncated: Boolean = false,
)

@Serializable
data class ThreadCommentsPage(@Serializable(ThreadCommentsOnce::class) val comments: List<ThreadComment> = emptyList(), val nextCursor: String? = null, val hiddenCount: Int? = null)

@Serializable
data class Artifact(
    val number: Int,
    val name: String,
    val author: String? = null,
    val commitSha: String? = null,
    val markdown: String? = null,
    val htmlUpdatedAt: String? = null,
)

@Serializable
data class Artifacts(@Serializable(ArtifactsOnce::class) val items: List<Artifact> = emptyList(), val hasNextPage: Boolean = false, val html: String? = null)

@Serializable
data class GuideAttention(val kind: String, val note: String)

@Serializable
data class GuideExcerpt(val path: String, val side: String, val start: Int, val end: Int, val caption: String = "")

@Serializable
data class GuideNote(val path: String, val line: Int, val title: String, val body: String = "")

@Serializable
data class GuideFile(val path: String, val note: String? = null)

@Serializable
data class GuideStop(
    val title: String,
    val summary: String = "",
    val attention: GuideAttention? = null,
    @Serializable(ExcerptsOnce::class) val excerpts: List<GuideExcerpt> = emptyList(),
    val files: List<GuideFile> = emptyList(),
    val notes: List<GuideNote> = emptyList(),
    val questions: List<String> = emptyList(),
)

@Serializable
data class ReviewGuide(val headSha: String, val generatedAt: Millis, val stops: List<GuideStop> = emptyList())

@Serializable
data class GuideRun(@SerialName("_tag") val tag: String, val headSha: String, val startedAt: Millis? = null, val failedAt: Millis? = null, val detail: String? = null)

@Serializable
data class GuideResult(val guide: ReviewGuide? = null, val run: GuideRun? = null, val currentHeadSha: String? = null)

/** Where a line comment sits. Added, deleted and unchanged lines are counted differently. */
@Serializable
data class LinePosition(val kind: String, val newLine: Int? = null, val oldLine: Int? = null, val side: String? = null) {
    val old: Boolean get() = kind == "deleted" || (kind == "context" && side == "left")
    val line: Int get() = (if (old) oldLine else newLine) ?: 0

    companion object {
        fun of(line: DiffLine): LinePosition? = when {
            line.change == Change.Add && line.new != null -> LinePosition("added", newLine = line.new)
            line.change == Change.Delete && line.old != null -> LinePosition("deleted", oldLine = line.old)
            line.old != null && line.new != null -> LinePosition("context", oldLine = line.old, newLine = line.new, side = "right")
            else -> null
        }
    }
}

/** A comment kept on this device until its review is sent. */
@Serializable
data class LineDraft(
    val id: String,
    val headSha: String,
    val path: String,
    val oldPath: String? = null,
    val position: LinePosition,
    val code: String,
    val body: String,
)

@Serializable
data class ReviewDraft(val summary: String = "", val comment: String = "", val comments: List<LineDraft> = emptyList(), /** Answers to discussions, by their id. */ val replies: Map<String, String> = emptyMap()) {
    val empty: Boolean get() = summary.isEmpty() && comment.isEmpty() && comments.isEmpty() && replies.isEmpty()

    fun withReply(id: String, text: String) = copy(replies = if (text.isEmpty()) replies - id else replies + (id to text))

    /** Drops what [sent] contained and keeps what was typed while it was on its way. */
    fun without(sent: ReviewDraft) = copy(summary = if (summary == sent.summary) "" else summary, comments = comments - sent.comments.toSet())
}
