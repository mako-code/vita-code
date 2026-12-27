package dev.mako.vita.protocol

import kotlinx.serialization.Serializable

/** How far a new worktree is: one row per stage. */
@Serializable
data class SetupSnapshot(
    val threadId: String,
    val phase: String,
    val startedAt: Millis,
    val endedAt: Millis? = null,
    val branch: String? = null,
    val worktreePath: String? = null,
    val setupScript: Script? = null,
    val stages: List<Stage> = emptyList(),
    val error: String? = null,
    val sequence: Long = 0,
    /** Sequences only order snapshots of one attempt. */
    val attemptId: String? = null,
) {
    @Serializable
    data class Script(val name: String, val command: String = "", val terminalId: String = "")

    @Serializable
    data class Stage(
        val id: String,
        val status: String = "pending",
        val startedAt: Millis? = null,
        val endedAt: Millis? = null,
        val percent: Int? = null,
        val detail: String? = null,
        val tail: List<String> = emptyList(),
    )

    val agentStarted: Boolean get() = stages.any { it.id == "agent" && it.status == "done" }
    val shown: List<Stage> get() = stages.filter { it.id != "agent" }

    fun label(stage: Stage): String = when (stage.id) {
        "check-project" -> threadWords.setupCheckProject()
        "fetch" -> threadWords.setupFetch()
        "checkout" -> threadWords.setupCheckout()
        "submodules" -> threadWords.setupSubmodules()
        "setup-script" -> setupScript?.name ?: threadWords.setupScript()
        else -> stage.id.replace('-', ' ').replaceFirstChar { it.uppercase() }
    }

    val headline: String
        get() = when {
            phase == "running" -> threadWords.setupRunning()
            phase == "cancelled" -> threadWords.setupCancelled()
            phase == "failed" -> threadWords.setupFailed()
            stages.any { it.status == "failed" } -> threadWords.setupScriptFailed()
            else -> threadWords.setupReady()
        }

    val wentWrong: Boolean
        get() = phase == "failed" || phase == "cancelled" || (phase == "done" && stages.any { it.id == "setup-script" && it.status == "failed" })
}

/** The rows a setup starts with, so the card keeps its height when the first snapshot lands. */
val PlannedSetupStages: List<SetupSnapshot.Stage> = listOf("fetch", "checkout", "submodules", "setup-script").map { SetupSnapshot.Stage(it) }

/** The newest snapshot, kept after the server has dropped it. */
data class HeldSetup(val snapshot: SetupSnapshot, val released: Boolean = false)

fun HeldSetup?.take(latest: SetupSnapshot?): HeldSetup? {
    // The server only drops a setup that ended, so one that still reads as running is out of date.
    if (latest == null) return if (this == null || snapshot.phase == "running") null else copy(released = true)
    val newer = this != null && !released && snapshot.threadId == latest.threadId && snapshot.attemptId == latest.attemptId && snapshot.sequence > latest.sequence
    return if (newer) this else HeldSetup(latest)
}

enum class SetupMode {
    /** Under the first prompt, with every stage. */
    Card,

    /** The agent works while the setup script still runs. */
    Chip,

    /** It is over and something went wrong. */
    Summary,
}

data class SetupView(val snapshot: SetupSnapshot, val mode: SetupMode, val turnStarted: Boolean)

/** What to show of a setup, or null once it no longer matters. [sentAt] are the user's messages by id. */
fun setupView(snapshot: SetupSnapshot?, runs: List<Run>, sentAt: Map<String, Long>): SetupView? {
    if (snapshot == null) return null
    if (snapshot.phase != "running") {
        val sent = if (runs.none { it.status == "queued" }) sentAt else HashMap(sentAt).apply {
            for (run in runs) if (run.status == "queued") run.userMessageId?.let { putIfAbsent(it, run.requestedAt) }
        }
        val followUp = if (sent.size > 1) sent.values.max() else null
        if (followUp != null && (snapshot.endedAt ?: Long.MIN_VALUE) <= followUp) return null
        if (snapshot.phase == "done" && runs.any { it.startedAt != null } && snapshot.stages.none { it.status == "failed" }) return null
    }
    val turnStarted = (runs.lastOrNull { it.active } ?: runs.filter { it.status != "queued" }.maxByOrNull { it.ordinal })?.startedAt != null
    val mode = when {
        !turnStarted || !snapshot.agentStarted -> SetupMode.Card
        snapshot.phase == "running" -> SetupMode.Chip
        snapshot.wentWrong -> SetupMode.Summary
        else -> return null
    }
    return SetupView(snapshot, mode, turnStarted)
}

/** Whether a run still waits for its worktree, before the server said how far that is. */
val Run.preparesWorktree: Boolean get() = status == "preparing" && workspacePreparation?.get("type").str() == "worktree"

/** A worktree that could not be made and can be tried again. */
val Run.canRetrySetup: Boolean
    get() = workspacePreparation != null && startedAt == null &&
        (status == "failed" || (status == "interrupted" && workspacePreparation["type"].str() == "worktree"))
