package dev.mako.vita.protocol

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.collections.immutable.toPersistentMap
import kotlinx.collections.immutable.toPersistentSet
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** Servers send ISO-8601 text. Rows compare and sort times constantly, so they hold epoch milliseconds. */
object IsoMillis : KSerializer<Long> {
    override val descriptor = PrimitiveSerialDescriptor("IsoMillis", PrimitiveKind.STRING)
    override fun deserialize(decoder: Decoder): Long = isoMillis(decoder.decodeString())
    override fun serialize(encoder: Encoder, value: Long) = encoder.encodeString(Instant.ofEpochMilli(value).toString())
}

/**
 * Every row has several times and comes with every update, and [Instant.parse] makes hundreds of objects for one.
 * This reads the one form servers write, like 2026-12-22T21:04:05.678Z, and leaves the rest to it.
 */
internal fun isoMillis(text: String): Long {
    fun number(from: Int, to: Int): Int {
        var value = 0
        for (at in from until to) {
            val digit = text[at] - '0'
            if (digit !in 0..9) return -1
            value = value * 10 + digit
        }
        return value
    }
    val plain = text.length == 24 && text[4] == '-' && text[7] == '-' && text[10] == 'T' && text[13] == ':' && text[16] == ':' && text[19] == '.' && text[23] == 'Z'
    if (plain) {
        val year = number(0, 4)
        val month = number(5, 7)
        val day = number(8, 10)
        val hour = number(11, 13)
        val minute = number(14, 16)
        val second = number(17, 19)
        val milli = number(20, 23)
        val time = hour in 0..23 && minute in 0..59 && second in 0..59 && milli >= 0
        if (time && year >= 0 && month in 1..12 && day >= 1 && day <= YearMonth.of(year, month).lengthOfMonth()) {
            return ((LocalDate.of(year, month, day).toEpochDay() * 24 + hour) * 60 + minute) * 60_000 + second * 1_000 + milli
        }
    }
    return Instant.parse(text).toEpochMilli()
}

typealias Millis = @Serializable(with = IsoMillis::class) Long

@Serializable
data class ModelSelection(val instanceId: String, val model: String, val options: JsonElement? = null)

@Serializable
data class ThreadGroup(val id: String, val name: String, val icon: ProjectIcon? = null)

@Serializable
data class ProjectIcon(
    val kind: String,
    val name: String? = null,
    val emoji: String? = null,
    val text: String? = null,
    val color: String? = null,
)

@Serializable
data class Lineage(
    val parentThreadId: String? = null,
    val relationshipToParent: String? = null,
    val rootThreadId: String? = null,
    val sideChat: Boolean = false,
    val workflowStep: Boolean = false,
) {
    /** Subagents, side chats and workflow steps live inside another view, never in a thread list. */
    val listed: Boolean get() = relationshipToParent != "subagent" && !sideChat && !workflowStep
}

@Serializable
data class PendingRequest(
    val id: String,
    val kind: String,
    val createdAt: Millis,
    val blocking: Boolean? = null,
    val userOnly: Boolean? = null,
)

@Serializable
data class LatestMessage(val id: String, val role: String, val text: String, val updatedAt: Millis)

internal object TasksOnce : OnceEach<BackgroundTask>(BackgroundTask.serializer(), "background tasks", { it.taskId })

@Serializable
data class BackgroundTask(
    val taskId: String,
    val kind: String = "background_task",
    val command: String? = null,
    val description: String? = null,
    val itemId: String? = null,
    val childThreadId: String? = null,
    val runId: String? = null,
    val awaited: Boolean = false,
    val needsUserAction: Boolean = false,
    val needsUserActionAt: Millis? = null,
    /** The provider's name for the entry that started this, when it is not [taskId]. */
    val nativeItemId: String? = null,
    val sourceThreadId: String? = null,
)

@Serializable
data class PullRequestSnapshot(
    val state: String,
    val title: String,
    val headBranch: String = "",
    val baseBranch: String = "",
    val isDraft: Boolean = false,
    val additions: Int? = null,
    val deletions: Int? = null,
    val updatedAt: Millis? = null,
    val reviewDecision: String? = null,
    val checksState: String? = null,
    val mergeability: String? = null,
    val changedFiles: Int? = null,
)

/** Pull requests that build on each other. Layers run bottom to top. */
@Serializable
data class PullRequestStack(val id: String, val number: Int, val url: String = "", val layers: List<Layer> = emptyList()) {
    @Serializable
    data class Layer(val number: Int, val headBranch: String = "", val state: String = "open")
}

@Serializable
data class PullRequestLink(
    val projectId: String? = null,
    val repository: String,
    val number: Int,
    val url: String,
    val source: String = "manual",
    val snapshot: PullRequestSnapshot? = null,
    val host: String? = null,
    val linkedAt: Millis? = null,
    val stack: PullRequestStack? = null,
    val watch: PullRequestWatch? = null,
)

/** Only the active watch belongs here. An ended watch is history. */
@Serializable
data class PullRequestWatch(val until: String? = null)

/** An issue linked to a thread, as the tracker named it at that time. */
@Serializable
data class IssueLink(
    val tracker: String,
    val host: String = "",
    val scope: String,
    val key: String,
    val projectId: String,
    val url: String = "",
    val displayKey: String = key,
    val title: String = "",
)

/** Where a thread moved to, or is moving to. */
@Serializable
data class ThreadHandoff(
    val state: String,
    val handoffId: String = "",
    val environmentId: String,
    val label: String = "",
    val threadId: String? = null,
    val lastError: String? = null,
)

@Serializable
data class ThreadRef(val environmentId: String, val threadId: String, val title: String = "")

/** How often and when a thread was opened, for ranking a search. */
@Serializable
data class ThreadOpens(val openedAt: Double, val scoredAt: Double? = null, val score: Double = 0.0)

@Serializable
data class TitleRegeneration(val requestId: String, val status: String? = null, val message: String? = null)

@Serializable
data class ThreadGoal(val objective: String, val status: String = "active")

/** One row of the thread list. Defaults match what a compacted row leaves out. */
@Serializable
data class ThreadShell(
    val id: String,
    val projectId: String,
    val title: String,
    val modelSelection: ModelSelection,
    val providerInstanceId: String = modelSelection.instanceId,
    val runtimeMode: String = "full-access",
    val interactionMode: String = "default",
    val branch: String? = null,
    val worktreePath: String? = null,
    val linkedPullRequest: PullRequestLink? = null,
    val pullRequests: List<PullRequestLink>? = null,
    val branchPullRequest: PullRequestLink? = null,
    val lineage: Lineage = Lineage(),
    val latestRunId: String? = null,
    val latestRunRequestedAt: Millis? = null,
    val latestRunStartedAt: Millis? = null,
    val latestRunCompletedAt: Millis? = null,
    val latestRunStopRequested: Boolean = false,
    val latestRunBackgroundWake: Boolean = false,
    val latestRunQuiet: Boolean = false,
    val activeRunId: String? = null,
    val activityRunStartedAt: Millis? = null,
    val activityRunStatus: String? = null,
    val blockedOnThreadWait: Boolean = false,
    val status: String = "idle",
    val lastError: String? = null,
    val lastErrorClass: String? = null,
    val lastErrorCode: String? = null,
    val usageLimitResetAt: String? = null,
    val pendingRuntimeRequest: PendingRequest? = null,
    val pendingGuestMessageCount: Int = 0,
    val latestVisibleMessage: LatestMessage? = null,
    val latestUserMessageAt: Millis? = null,
    val latestUserAuthoredMessageAt: Millis? = null,
    val hasActionableProposedPlan: Boolean = false,
    @Serializable(TasksOnce::class) val pendingBackgroundTasks: List<BackgroundTask> = emptyList(),
    val runningSubagentCount: Int = 0,
    val itemCount: Int = 0,
    val createdAt: Millis,
    val updatedAt: Millis = createdAt,
    val archivedAt: Millis? = null,
    val settledOverride: String? = null,
    val settledAt: Millis? = null,
    val unsettledAt: Millis? = null,
    val snoozedUntil: Millis? = null,
    val snoozedAt: Millis? = null,
    val pinnedAt: Millis? = null,
    val autoSettleDisabledAt: Millis? = null,
    val pinOrderKey: String? = null,
    val activeOrderKey: String? = null,
    val activeOrderAt: Millis? = null,
    val tags: List<String> = emptyList(),
    val group: ThreadGroup? = null,
    val lastVisitedAt: Millis? = null,
    val deletedAt: Millis? = null,
    val creationSource: String? = null,
    val delegatedFrom: ThreadRef? = null,
    val handoff: ThreadHandoff? = null,
    val issues: List<IssueLink> = emptyList(),
    val opens: ThreadOpens? = null,
    val goal: ThreadGoal? = null,
    val providerInstanceHistory: List<String> = emptyList(),
    /** Set while the server writes a new title. */
    val titleRegeneration: TitleRegeneration? = null,
    val lastTitleRegeneration: TitleRegeneration? = null,
    /** The link another machine's agent started this thread over, and how far that link reaches. */
    val linkOrigin: JsonObject? = null,
    val forkedFrom: JsonObject? = null,
)

@Serializable
data class RepositoryIdentity(
    val canonicalKey: String,
    val webUrl: String? = null,
    val rootPath: String? = null,
    val displayName: String? = null,
    val provider: String? = null,
    val owner: String? = null,
    val name: String? = null,
    val origin: Origin? = null,
) {
    @Serializable
    data class Origin(val canonicalKey: String, val displayName: String? = null)

    /** Clones of one repository group together across machines, forks by where they push. */
    val groupingKey: String get() = origin?.canonicalKey ?: canonicalKey
}

@Serializable
data class ProjectShell(
    val id: String,
    val title: String,
    val hasCustomTitle: Boolean = false,
    val workspaceRoot: String,
    val repositoryIdentity: RepositoryIdentity? = null,
    val defaultModelSelection: ModelSelection? = null,
    val defaultThreadEnvMode: String? = null,
    val faviconPath: String? = null,
    val projectIcon: ProjectIcon? = null,
    val pinnedAt: Millis? = null,
    val archivedAt: Millis? = null,
    val createdAt: Millis,
    val updatedAt: Millis = createdAt,
    /** Holds the threads that belong to no project. Servers do not send this, see [markScratch]. */
    val isScratch: Boolean = false,
    val scripts: List<ProjectScript> = emptyList(),
    /** Repositories in other folders that belong to the project, too. */
    val trackedFolders: List<TrackedFolder> = emptyList(),
)

@Serializable
data class TrackedFolder(val path: String)

/** Settled threads the server left out of the list: everything settled before [before]. */
data class OlderSettled(
    /** The cut as the server wrote it, which is how it wants it back. */
    val before: String,
    /** How many there are in each project, including any that are listed anyway. */
    val counts: Map<String, Int>,
    /** Removals since the snapshot also apply to older pages and search results outside the shell. */
    val removed: Set<String> = emptySet(),
    /** A saved cursor can be newer than the counts in its original snapshot. */
    val restored: Boolean = false,
) {
    val beforeMillis: Long = Instant.parse(before).toEpochMilli()

    companion object {
        fun of(cut: JsonObject): OlderSettled? = cut["before"].str()?.let { OlderSettled(it, countsOf(cut)) }

        fun countsOf(from: JsonObject): Map<String, Int> = from["counts"].arr().orEmpty().mapNotNull { it.obj() }
            .associate { it["projectId"].str().orEmpty() to (it["count"].long() ?: 0).toInt() }
    }
}

/** Everything one environment contributes to the thread list, and the point it is current to. */
data class Shell(
    val sequence: Long = -1,
    val projects: Map<String, ProjectShell> = emptyMap(),
    val threads: Map<String, ThreadShell> = emptyMap(),
    /** False while showing saved rows that the server has not confirmed yet. */
    val live: Boolean = false,
    val olderSettled: OlderSettled? = null,
    /** Threads that write for the user, see [HelperThreads]. They are never in [threads]. */
    val helpers: Map<String, ThreadShell> = emptyMap(),
    /** The computer's log that [sequence] counts in, see [LogPlace]. While [live], the one it writes now. */
    val eventLogId: String? = null,
) {
    /** The project for threads without one, once the server has named its folder. */
    val scratchProjectId: String? get() = projects.values.find { it.isScratch }?.id
}

/** Marks the project for threads without one. A server only tells its folder, as `scratchWorkspaceRoot` in its config. */
fun Shell.markScratch(root: String?): Shell {
    val path = comparablePath(root ?: return this)
    val scratch = projects.values.find { !it.isScratch && comparablePath(it.workspaceRoot) == path } ?: return this
    return copy(projects = projects + (scratch.id to scratch.copy(isScratch = true)))
}

/**
 * Applies the thread-list stream. Patches name only the fields that changed, so the reducer keeps each row as it was
 * sent. A row as JSON objects is much larger than its bytes. Keep the bytes of even a very large list, and
 * combine only the small progress patches that would otherwise keep parsing and encoding the same row.
 */
class ShellReducer {
    private val rows = LinkedHashMap<String, ByteArray>()
    private val pending = LinkedHashMap<String, MutableMap<String, JsonElement>>(PendingRows, 0.75f, true)
    private var olderSettled: JsonObject? = null
    private var scratchPath: String? = null

    @Volatile var shell = Shell()
        private set

    enum class Outcome { Applied, SnapshotRequired, ThreadDeleted }

    /** Stands for what [save] writes, and is another object once that is different. Only good for telling whether it is still the same. */
    @Volatile var edition = Any()
        private set

    /** Set where [rows] are changed, until [noting] has seen it. */
    private var rowsChanged = false

    /** The version as [save] writes it, which is only next to the log it belongs to. */
    private val savedVersion: String? get() = namedBy.takeIf { shell.eventLogId != null }

    /** Gives a new [edition] when [change] leaves something else to save, also when it fails halfway. */
    private inline fun <T> noting(change: () -> T): T {
        val before = shell
        val version = savedVersion
        val older = olderSettled
        try {
            return change()
        } finally {
            val now = shell
            val same = !rowsChanged && now.sequence == before.sequence && now.eventLogId == before.eventLogId && savedVersion == version && (olderSettled === older || olderSettled == older) &&
                (now.projects === before.projects || now.projects.values.toList() == before.projects.values.toList())
            if (!same) edition = Any()
            rowsChanged = false
        }
    }

    /** Set when nothing can go on from what is here. It stays until the next snapshot takes its place. */
    private var lost = false

    /** The version of the server that named the log, and of the one that answers now. */
    private var namedBy: String? = null
    private var answering: String? = null

    /** What the answer that is read now goes on from. Null once it brought a snapshot. */
    private var from: LogPlace? = null

    /** From where the list can be asked for on. Null when it has to be read anew. */
    val place: LogPlace? @Synchronized get() = shell.takeIf { !lost && it.sequence >= 0 }?.let { LogPlace(it.sequence, it.eventLogId) }

    /** Call it before each request for the list, which is about to go to a server of [version], and ask from the place it gives. */
    @Synchronized
    fun ask(version: String): LogPlace? {
        answering = version
        return place.also { from = it }
    }

    /** Whether the last item only said that an agent goes on with what it does: more words, more entries, a later time. */
    @Volatile var murmur = false
        private set

    /** Something was [decided], and nobody has asked for it yet. */
    private var untold = false

    /**
     * Whether somebody has decided something about the list since this was asked last: what is in it, what it is called and
     * where it stands. A start from a list without that would show what is no longer so. While the list still catches up it says no, and tells it after.
     */
    @Synchronized
    fun decided(): Boolean = (shell.live && untold).also { if (it) untold = false }

    /** The folder for threads without a project. A server names it only in its configuration. */
    @Synchronized
    fun scratch(root: String?) {
        val path = root?.let(::comparablePath)
        if (path == scratchPath) return
        scratchPath = path
        noting { shell = shell.copy(projects = shell.projects.mapValues { (_, project) -> marked(project) }) }
    }

    /** After [Outcome.SnapshotRequired] the list has to be asked for again. */
    @Synchronized
    fun apply(item: JsonObject): Outcome = noting { take(item) }.also { if (it == Outcome.SnapshotRequired) lost = true }

    private fun take(item: JsonObject): Outcome {
        val kind = item["kind"].str()
        val sequence = item["sequence"].long()
        murmur = false
        if (sequence != null && sequence <= shell.sequence) return Outcome.Applied
        // Another server goes on from here, and only the end of its answer tells whether in the same log.
        if (sequence != null && from?.log != null && answering != namedBy) lost = true
        when (kind) {
            "snapshot" -> takeOver(item["snapshot"].obj() ?: return Outcome.Applied, item)
            "snapshot-required" -> return Outcome.SnapshotRequired
            "synchronized" -> {
                val said = item["eventLogId"].str()
                if (from?.goesOn(said, startedAgain = answering != namedBy) == false) return Outcome.SnapshotRequired
                from = null
                lost = false
                namedBy = answering
                shell = shell.copy(live = true, eventLogId = said ?: shell.eventLogId)
            }
            "cursor" -> {
                murmur = true
                advance(sequence)
            }
            "project.updated" -> {
                val project = keepIdentity(decodeProject(item["project"].obj() ?: return Outcome.Applied))
                advance(sequence, projects = if (shell.projects[project.id] === project) shell.projects else shell.projects + (project.id to project))
            }
            "project.removed" -> advance(sequence, projects = shell.projects - item["projectId"].str().orEmpty())
            "thread.updated" -> {
                val row = item["thread"].obj() ?: return Outcome.Applied
                val id = row["id"].str() ?: return Outcome.Applied
                if (item["location"].str() == "active") put(id, row, sequence) else remove(id, sequence)
            }
            "thread.patched" -> {
                val id = item["threadId"].str() ?: return Outcome.Applied
                if (item["location"].str() == "active") {
                    // A patch for a row this client never had cannot be completed locally.
                    val patch = item["patch"].obj().orEmpty()
                    if (sequence != null && progress(id, patch, sequence)) return Outcome.Applied
                    val row = merged(id) ?: return Outcome.SnapshotRequired
                    put(id, JsonObject(row + patch), sequence)
                } else {
                    remove(id, sequence)
                }
            }
            "thread.removed" -> {
                val id = item["threadId"].str()?.takeIf { it.isNotBlank() } ?: return Outcome.Applied
                remove(id, sequence)
                // Older hosts and archives send the same removal without this flag. Only a
                // new, sequenced deletion can discard the offline copy, even for an unlisted row.
                if (sequence != null && item["deleted"] == JsonPrimitive(true)) return Outcome.ThreadDeleted
            }
        }
        return Outcome.Applied
    }

    /** Loads a saved or downloaded snapshot. Rows that did not change keep their objects. */
    @Synchronized
    fun replace(snapshot: JsonObject, item: JsonObject? = null) = noting { takeOver(snapshot, item) }

    /** Goes on from what was [saved], and gives the [edition] that stands for it. Null when the list is already different from it. */
    @Synchronized
    fun restore(saved: JsonObject): Any? {
        val known = scratchPath
        replace(saved)
        shell.olderSettled?.let { shell = shell.copy(olderSettled = it.copy(restored = true)) }
        return edition.takeIf { known == null || known == saved[ScratchFolder].str()?.let(::comparablePath) }
    }

    private fun takeOver(snapshot: JsonObject, item: JsonObject?) {
        // Until its computer names the folder again, the one it named last is the right one.
        if (item == null && scratchPath == null) scratchPath = snapshot[ScratchFolder].str()?.let(::comparablePath)
        val resolvedRoots = item?.get("resolvedRepositoryIdentityRoots").arr()
        val projects = snapshot["projects"].arr().orEmpty().mapNotNull { it.obj() }.map(::decodeProject)
        if (resolvedRoots != null) {
            val byId = projects.associateBy { it.id }
            shell = shell.copy(projects = shell.projects.mapValues { (id, project) ->
                byId[id]?.takeIf { it.workspaceRoot == project.workspaceRoot }
                    ?.let { project.copy(repositoryIdentity = it.repositoryIdentity) } ?: project
            })
            return
        }
        val threads = LinkedHashMap<String, ThreadShell>()
        val helpers = LinkedHashMap<String, ThreadShell>()
        val nextRows = LinkedHashMap<String, ByteArray>()
        val folders = projects.associateBy { it.id }
        for (element in snapshot["threads"].arr().orEmpty()) {
            val row = element.obj() ?: continue
            val id = row["id"].str() ?: continue
            nextRows[id] = write(row)
            val thread = decodeThread(row).let { next -> (shell.threads[id] ?: shell.helpers[id])?.takeIf { it == next } ?: next }
            (if (isHelper(thread, folders[thread.projectId])) helpers else threads)[id] = thread
        }
        while (true) {
            val started = threads.values.filter { it.lineage.parentThreadId in helpers }.ifEmpty { break }
            started.forEach { helpers[it.id] = it; threads.remove(it.id) }
        }
        compact()
        if (!sameRows(nextRows)) rowsChanged = true
        rows.clear()
        rows.putAll(nextRows)
        olderSettled = snapshot["olderSettled"].obj()
        shell = shell.copy(
            sequence = snapshot["snapshotSequence"].long() ?: 0,
            projects = projects.associate { it.id to keepIdentity(it) },
            threads = threads.toPersistentMap(),
            olderSettled = olderSettled?.let(OlderSettled::of),
            helpers = helpers.toPersistentMap(),
            eventLogId = snapshot["eventLogId"].str(),
        )
        if (item != null) untold = true
        lost = false
        from = null
        namedBy = if (item == null) snapshot["serverVersion"].str() else answering
    }

    private fun sameRows(next: Map<String, ByteArray>): Boolean {
        if (next.size != rows.size) return false
        val others = next.entries.iterator()
        return rows.entries.all { (id, row) -> others.next().let { it.key == id && it.value.contentEquals(row) } }
    }

    /** Writes everything for the next start, as [replace] reads it, and gives the [edition] that was written. */
    fun save(out: java.io.OutputStream): Any {
        val version: String?
        val written: Any
        val (shell, older, rows) = synchronized(this) {
            compact()
            version = namedBy
            written = edition
            Triple(shell, olderSettled, ArrayList(rows.values))
        }
        val log = shell.eventLogId?.let { mapOf("eventLogId" to JsonPrimitive(it), "serverVersion" to JsonPrimitive(version)) }
        val scratch = shell.projects[shell.scratchProjectId]?.let { mapOf(ScratchFolder to JsonPrimitive(it.workspaceRoot)) }
        val head = JsonObject(
            older?.let { mapOf("olderSettled" to it) }.orEmpty() + log.orEmpty() + scratch.orEmpty() + mapOf(
                "snapshotSequence" to JsonPrimitive(shell.sequence),
                "projects" to WireJson.encodeToJsonElement(kotlinx.serialization.builtins.ListSerializer(ProjectShell.serializer()), shell.projects.values.map { if (it.isScratch) it.copy(isScratch = false) else it }),
            ),
        )
        out.write(head.toString().dropLast(1).toByteArray())
        out.write(",\"threads\":[".toByteArray())
        rows.forEachIndexed { index, row ->
            if (index > 0) out.write(','.code)
            out.write(row)
        }
        out.write("]}".toByteArray())
        return written
    }

    @Synchronized
    fun markStale() {
        shell = shell.copy(live = false)
    }

    // The host can report these fields many times a second. Each has its own decoder,
    // so a progress update need not decode the title, project, other tasks, PRs and so on.
    // Anything else, including a reset to a default, goes through the full row decoder.
    private fun progress(id: String, patch: Map<String, JsonElement>, sequence: Long): Boolean {
        val before = shell.threads[id] ?: shell.helpers[id] ?: return false
        if (before.activeRunId == null || patch.isEmpty() || id !in rows) return false
        var count = before.itemCount
        var message = before.latestVisibleMessage
        var updated = before.updatedAt
        for ((key, value) in patch) when (key) {
            "itemCount" -> count = (value as? JsonPrimitive)?.intOrNull ?: return false
            "latestVisibleMessage" -> message = if (value === JsonNull) null else WireJson.decodeFromJsonElement(LatestMessage.serializer(), value)
            "updatedAt" -> updated = if (value === JsonNull) return false else WireJson.decodeFromJsonElement(IsoMillis, value)
            else -> return false
        }
        if (id !in pending && pending.size >= PendingRows) compact(pending.keys.first())
        // Keep the wire values (including fields a newer host added) for the offline copy.
        pending.getOrPut(id) { LinkedHashMap() }.putAll(patch)
        murmur = true
        val next = before.copy(itemCount = count, latestVisibleMessage = message, updatedAt = updated)
        if (next == before) advance(sequence) else publish(id, next, sequence)
        return true
    }

    private fun merged(id: String): JsonObject? {
        val row = rows[id]?.let(::read) ?: return null
        return pending[id]?.let { JsonObject(row + it) } ?: row
    }

    private fun compact(id: String) {
        merged(id)?.let { rows[id] = write(it) }
        pending.remove(id)
    }

    private fun compact() {
        while (pending.isNotEmpty()) compact(pending.keys.first())
    }

    private fun put(id: String, row: JsonObject, sequence: Long?) {
        if (id in pending) {
            if (sequence == null) compact(id) else pending.remove(id)
        }
        val bytes = write(row)
        if (!bytes.contentEquals(rows.put(id, bytes))) rowsChanged = true
        val now = shell
        val thread = decodeThread(row)
        now.olderSettled?.let { cut ->
            if (id in cut.removed) shell = now.copy(olderSettled = cut.copy(removed = cut.removed.toPersistentSet().removing(id)))
        }
        val before = now.threads[id] ?: now.helpers[id]
        murmur = before != null && thread.murmursAfter(before)
        if (thread == before) return advance(sequence)
        if (!murmur && thread.lineage.listed && (before == null || before.choices != thread.choices)) untold = true
        publish(id, thread, sequence)
    }

    private fun publish(id: String, thread: ThreadShell, sequence: Long?) {
        val now = shell
        if (isHelper(thread, now.projects[thread.projectId]) || thread.lineage.parentThreadId in now.helpers) {
            advance(sequence, threads = now.threads.without(id), helpers = now.helpers.toPersistentMap().putting(id, thread))
        } else {
            advance(sequence, threads = now.threads.toPersistentMap().putting(id, thread), helpers = now.helpers.without(id))
        }
    }

    // Keep insertion order and share unchanged rows with previously published lists.
    private fun Map<String, ThreadShell>.without(id: String): Map<String, ThreadShell> =
        if (id in this) toPersistentMap().removing(id) else this

    private fun ThreadShell.murmursAfter(before: ThreadShell): Boolean =
        this == before || activeRunId != null && this == before.copy(latestVisibleMessage = latestVisibleMessage, updatedAt = updatedAt, itemCount = itemCount)

    /** What people decide about a thread, and no agent by its work. */
    private val ThreadShell.choices: List<Any?>
        get() = listOf(title, projectId, archivedAt, deletedAt, settledOverride, settledAt, snoozedUntil, pinnedAt, pinOrderKey, activeOrderKey, group, tags)

    private fun remove(id: String, sequence: Long?) {
        pending.remove(id)
        if (rows.remove(id) != null) rowsChanged = true
        val now = shell
        now.olderSettled?.let { cut ->
            shell = now.copy(olderSettled = cut.copy(removed = cut.removed.toPersistentSet().adding(id)))
        }
        if (now.threads[id]?.lineage?.listed == true) untold = true
        advance(sequence, threads = now.threads.without(id), helpers = now.helpers.without(id))
    }

    private fun advance(sequence: Long?, projects: Map<String, ProjectShell> = shell.projects, threads: Map<String, ThreadShell> = shell.threads, helpers: Map<String, ThreadShell> = shell.helpers) {
        if (projects !== shell.projects) untold = true
        shell = shell.copy(sequence = sequence ?: shell.sequence, projects = projects, threads = threads, helpers = helpers)
    }

    /** Repositories resolve after the project row, so a later row without one does not undo it. */
    private fun keepIdentity(next: ProjectShell): ProjectShell {
        val previous = shell.projects[next.id] ?: return marked(next)
        val merged = marked(if (next.repositoryIdentity == null && previous.workspaceRoot == next.workspaceRoot) {
            next.copy(repositoryIdentity = previous.repositoryIdentity)
        } else {
            next
        })
        return if (merged == previous) previous else merged
    }

    /** A row can come before the configuration does, so only the folder's own name tells here, in every row alike. */
    private fun isHelper(thread: ThreadShell, project: ProjectShell?) =
        HelperThreads.isHelper(thread.title, thread.tags, if (project?.isScratch == true) project.copy(isScratch = false) else project)

    private fun marked(project: ProjectShell): ProjectShell {
        val scratch = scratchPath != null && comparablePath(project.workspaceRoot) == scratchPath
        return if (project.isScratch == scratch) project else project.copy(isScratch = scratch)
    }

    private fun write(row: JsonObject) = row.toString().toByteArray()
    private fun read(row: ByteArray) = WireJson.parseToJsonElement(String(row)).obj()
    private fun decodeThread(row: JsonObject) = WireJson.decodeFromJsonElement(ThreadShell.serializer(), row)
    private fun decodeProject(row: JsonObject) = WireJson.decodeFromJsonElement(ProjectShell.serializer(), row)

    private companion object {
        const val ScratchFolder = "scratchFolder"
        // Keep only the most recent rows even if a large number of agents report once each.
        const val PendingRows = 16
    }
}
