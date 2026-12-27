package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Where this app's helper threads are on one computer: T3's folder for tasks without a project, and in it our [homes]. */
data class HelperPlaces(val scratchProjectId: String?, val homes: List<String> = emptyList())

/**
 * The hidden threads in which an app lets an agent write for the user: this app's own, and those of other apps that
 * work the same way. They are kept apart where threads enter the app, so nothing that lists or counts threads has
 * to know about them.
 *
 * Our own are side chats of one archived thread per computer, the home, because T3 lists a side chat nowhere. On a
 * server without side chats each is a thread of its own.
 */
object HelperThreads {
    /** For people who look at their threads elsewhere. It says nothing here: somebody can tag their own work with it. */
    const val Tag = "vita-code"
    const val HomeTag = "$Tag:home"
    const val HomeTitle = "Vita Code · Writing help"

    /** Every feature's key with what its threads are called after the app's name. */
    private val names = mapOf(
        "polish" to "Polish",
        "reply" to "Draft a reply",
        "catchup" to "Catch me up",
        "recap" to "Turn recaps",
        "progress" to "Live progress",
        "summary" to "Notification summaries",
    )

    /** What one of them was called before a drafted reply was a feature of its own. Some may still be there to be put away. */
    private const val Former = "Catch me up and Draft"
    private val ownTitles = names.entries.associate { (key, name) -> "Vita Code · $name" to key } + ("Vita Code · $Former" to "catchup")
    private val ownTags = names.keys.mapTo(HashSet(), ::featureTag)

    /** How other apps mark theirs. */
    private val anyTag = (names.keys + "ask").map { ":$it" }
    private val anyTitle = (names.values + Former + "Ask").map { " · $it" }

    // Asked for every row that changes, so without a pattern.
    private fun soundsLike(title: String) = '\n' !in title && anyTitle.any { title.length > it.length && title.endsWith(it) }
    private fun taggedLike(tag: String) = anyTag.any { end -> tag.length > end.length && tag.endsWith(end) && tag.indexOf(':') == tag.length - end.length && tag.none(Char::isWhitespace) }

    fun title(feature: String): String = "Vita Code · ${names.getValue(feature)}"

    /** Tag of a feature's threads, such as `vita-code:polish`. */
    fun featureTag(key: String) = "$Tag:$key"

    /**
     * Whether a thread writes for an app and not for the user. Other apps' threads are only known by their form, which
     * a user's thread can have by chance, so one in a [project] that can't be T3's folder for tasks without a project is
     * the user's. Null is a project nobody has told us about.
     */
    fun isHelper(title: String?, tags: List<String>, project: ProjectShell?): Boolean =
        title in ownTitles || title == HomeTitle || tags.any { it in ownTags || it == HomeTag } ||
            (project == null || project.isScratch || project.workspaceRoot.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\') == "scratch") &&
            (title != null && soundsLike(title) || tags.any(::taggedLike))

    /**
     * Threads that have this app's signs: what the thread is called or tagged, and where it is. That is T3's folder
     * for tasks without a project, and for a side chat also one of our homes. Somebody else can write all of these,
     * so they keep a thread apart but permit nothing by themselves, see [mayDelete].
     */
    fun isOwn(thread: ThreadShell, places: HelperPlaces): Boolean =
        places.scratchProjectId != null && thread.projectId == places.scratchProjectId && (thread.title in ownTitles || thread.tags.any { it in ownTags }) &&
            thread.lineage.parentThreadId.let { parent -> parent == null || thread.lineage.sideChat && parent in places.homes }

    /**
     * Whether [thread] may be deleted without anybody being asked, which nothing brings back. A title, a tag, rights
     * and a folder can all be written on the computer, by an agent too, so they only narrow this down. What decides
     * is a sign nobody can give a thread afterwards: this phone wrote down that it made it ([known]), or it hangs on
     * our home, which a thread does from its first moment or never.
     */
    fun mayDelete(thread: ThreadShell, places: HelperPlaces, known: Boolean): Boolean =
        thread.title in ownTitles && isOwn(thread, places) && thread.runtimeMode == RuntimeMode &&
            (known || thread.lineage.sideChat && thread.lineage.parentThreadId?.let { it in places.homes } == true)

    /**
     * Whether to check [mayDelete] again soon. A computer may still be reporting rights and home threads,
     * but waiting won't undo a rename or move. Only [mayDelete] can authorize removal.
     */
    fun mayStillQualify(thread: ThreadShell, places: HelperPlaces): Boolean =
        thread.title in ownTitles && (places.scratchProjectId == null || thread.projectId == places.scratchProjectId) &&
            (thread.lineage.parentThreadId == null || thread.lineage.sideChat)

    /**
     * Whether [thread] looks like a helper that an earlier version left behind. Every sign of that can be written on
     * the computer, so such a thread is only shown to the user, who is asked before it goes.
     */
    fun looksLeftBehind(thread: ThreadShell, places: HelperPlaces): Boolean {
        val feature = ownTitles[thread.title] ?: return false
        return isOwn(thread, places) && thread.runtimeMode == RuntimeMode && (thread.lineage.sideChat || featureTag(feature) in thread.tags)
    }

    /**
     * The thread our side chats hang on. Each of them starts from what its home holds, so a home is one in which
     * nothing was ever asked or said. Somebody could put a thread under this name with words of their own in it.
     */
    fun isHome(thread: ThreadShell, scratchProjectId: String?): Boolean =
        scratchProjectId != null && thread.projectId == scratchProjectId && thread.title == HomeTitle && HomeTag in thread.tags &&
            thread.runtimeMode == RuntimeMode && thread.lineage.parentThreadId == null && thread.deletedAt == null &&
            thread.latestRunId == null && thread.latestRunRequestedAt == null && thread.activeRunId == null && thread.latestUserMessageAt == null && thread.latestVisibleMessage == null

    /** The same, seen in the thread itself right before a side chat is made of it. */
    fun isUntouched(home: ThreadState): Boolean =
        home.runs.isEmpty() && home.messages.isEmpty() && home.items.none { it.type.endsWith("message") || !it.text.isNullOrBlank() }

    /** The places seen in [threads]. Every phone takes the first home, so two of them end up with the same. */
    fun places(threads: Collection<ThreadShell>, scratchProjectId: String?) =
        HelperPlaces(scratchProjectId, threads.filter { isHome(it, scratchProjectId) }.sortedWith(compareBy({ it.createdAt }, { it.id })).map { it.id })

    /** Calls whose answers carry threads that are not in the shell. */
    private val lists = setOf("orchestration.getArchivedShellSnapshot", "orchestration.getOlderSettledThreads", "orchestration.searchThreads", "pullRequests.linkedThreads", "issues.linkedThreads")

    /** [answer] to [method] without helper threads. [shell] knows the projects, and the helpers it keeps apart. */
    fun without(method: String, answer: JsonElement, shell: Shell): JsonElement {
        if (method !in lists) return answer
        val body = answer.obj() ?: return answer
        val threads = body["threads"].arr()
        val rows = threads.orEmpty().mapNotNull { it.obj() }
        val hidden = rows.filter { row -> isHelper(row["title"].str(), row["tags"].arr().orEmpty().mapNotNull { it.str() }, shell.projects[row["projectId"].str()]) }.mapNotNullTo(HashSet(shell.helpers.keys)) { it["id"].str() }
        // What a helper started is no more the user's than the helper itself.
        while (rows.any { row -> row["lineage"].obj()?.get("parentThreadId").str() in hidden && row["id"].str()?.let(hidden::add) == true }) Unit
        if (hidden.isEmpty()) return answer
        val next = HashMap(body)
        if (threads != null) next["threads"] = JsonArray(threads.filter { it.obj()?.get("id").str() !in hidden })
        body["matches"].arr()?.let { matches -> next["matches"] = JsonArray(matches.filter { it.obj()?.get("threadId").str() !in hidden }) }
        return JsonObject(next)
    }

    /** How long one answer may take. */
    const val AnswerTimeoutMs = 6 * 60_000L

    /** A helper untouched for this long is done with. The next line of live progress can be ten minutes away. */
    const val SweepIdleMs = 15 * 60_000L

    private fun lastTouched(thread: ThreadShell): Long =
        listOfNotNull(thread.updatedAt, thread.latestRunCompletedAt, thread.latestRunStartedAt, thread.activityRunStartedAt, thread.latestUserMessageAt, thread.createdAt).max()

    /** Helpers that a phone left behind: idle and untouched for [idleMs]. [known] are those this phone wrote down. Only what [mayDelete] allows. */
    fun toSweep(helpers: Collection<ThreadShell>, places: HelperPlaces, known: Set<String>, now: Long, idleMs: Long = SweepIdleMs): List<String> = helpers.filter { thread ->
        mayDelete(thread, places, thread.id in known) && thread.archivedAt == null && thread.deletedAt == null && thread.activeRunId == null && thread.activityRunStatus == null &&
            now - lastTouched(thread) >= idleMs
    }.map { it.id }

    /** Helpers that still run long after anybody waits for them, because the app was closed. */
    fun toStop(helpers: Collection<ThreadShell>, places: HelperPlaces, known: Set<String>, now: Long, idleMs: Long = AnswerTimeoutMs): List<String> = helpers.filter { thread ->
        mayDelete(thread, places, thread.id in known) && thread.archivedAt == null && thread.deletedAt == null && (thread.activeRunId != null || thread.activityRunStatus != null) &&
            now - (thread.latestRunStartedAt ?: thread.latestRunRequestedAt ?: thread.createdAt) >= idleMs
    }.map { it.id }

    /** A helper has to ask before everything. A server treats an agent that does not know this mode the same way. */
    const val RuntimeMode = "approval-required"
}

/**
 * T3 writes down its own preparation of the folder as a command, in the first turn of every launch. An agent's call
 * always comes with the agent's own name for it, and a colon in that name would be escaped in the id.
 */
internal val TurnItem.isWorkspacePreparation: Boolean get() =
    type == "command_execution" && nativeItemRef == null && providerTurnId == null && input.str() == "Preparing workspace" && ":native-item:workspace-preparation%3A" in id

/** One turn of a helper thread, seen in the thread's state. [before] are the runs that were there when it was asked. */
class HelperTurn(private val before: Set<String> = emptySet()) {
    private fun mine(state: ThreadState) = state.runs.filter { it.id !in before }

    /** Entries of this turn. One without a run belongs to the first turn. */
    private fun items(state: ThreadState) = state.items.filter { if (it.runId == null) before.isEmpty() else it.runId !in before }

    fun answer(state: ThreadState): String =
        items(state).filter { it.type == "assistant_message" }.sortedBy { it.ordinal }.mapNotNull { it.text }.joinToString("\n\n").trim()

    fun finished(state: ThreadState): Boolean = mine(state).let { runs -> runs.isNotEmpty() && state.runs.none { it.unfinished } && runs.all { it.status in Over } }

    fun failed(state: ThreadState): Boolean = mine(state).any { it.status == "failed" }

    /**
     * Whether the agent did more than write. T3 lets some agents use its own tools without asking, so text hidden in
     * what a helper reads could make it act. The first such entry ends the turn, and nothing it wrote is used.
     */
    fun acted(state: ThreadState): Boolean = items(state).any { it.type in Acts && !it.isWorkspacePreparation }

    /** Threads this turn started before it could be stopped. */
    fun started(state: ThreadState): Set<String> =
        (items(state).filter { it.type == "thread_created" }.mapNotNull { it.targetThreadId } + items(state).mapNotNull { it.childThreadId }).toSet()

    private companion object {
        val Over = setOf("completed", "failed", "interrupted", "cancelled", "rolled_back")
        val Acts = setOf(
            "command_execution", "file_change", "dynamic_tool", "web_search", "file_search", "subagent", "thread_created",
            "approval_request", "user_input_request", "secret_request", "link_request", "handoff_request", "feedback_request",
        )
    }
}

/** The helper thread one working turn writes its progress lines in: one per turn, for a limited number of [lines]. */
data class ProgressThread(val environmentId: String, val threadId: String, val runId: String, val lines: Int, val runs: Set<String>, val lastAt: Long) {
    /**
     * Whether the next line of [runId] can go here. A thread left alone too long could be swept in the middle of it.
     * Where each line starts [fresh] one thread is enough for a turn. Elsewhere every line reads all those before it.
     */
    fun takes(environmentId: String, runId: String, now: Long, fresh: Boolean) =
        environmentId == this.environmentId && runId == this.runId && lines < (if (fresh) MostLines else MostShared) && now - lastAt < IdleMs

    companion object {
        const val MostLines = 60
        const val MostShared = 10

        /** Longer than the longest pause between two lines, and shorter than [HelperThreads.SweepIdleMs]. */
        const val IdleMs = 12 * 60_000L
    }
}
