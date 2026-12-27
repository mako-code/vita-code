package dev.mako.vita.protocol.play

import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.isSnoozed
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A deed as it is known from what the app asks a computer for. */
data class Called(val deed: Deed, val key: String, val how: Set<How> = emptySet())

private const val SoonMs = 5 * 60_000L
private const val OldMs = 7 * 24 * 60 * 60_000L

/**
 * What somebody does by asking [method] of a computer, or null when that is no deed. A message is none here, since only the
 * outbox knows when it was written. [shell] is how the computer's threads looked before, [now] its time, and [others] counts
 * the threads that stay open on all computers.
 */
fun calledFor(method: String, payload: JsonElement, shell: Shell, now: Long, others: () -> Int): Called? {
    val asked = payload.obj() ?: return null
    return when (method) {
        "orchestration.dispatchCommand" -> commanded(asked, shell, now, others)
        "pullRequests.runAction" -> if (asked["action"].str() == "merge" || asked["action"].str() == "enable-auto-merge") pullKey(asked)?.let { Called(Deed.Merge, it) } else null
        "pullRequests.submitReview" -> pullKey(asked)?.let { pull ->
            Called(Deed.Review, "$pull@${asked["expectedHeadSha"].str()}", setOfNotNull(when (asked["verdict"].str()) { "approve" -> How.Approves; "request-changes" -> How.Changes; else -> null }))
        }
        else -> null
    }
}

/** What stands for one pull request, from any request about it. */
fun pullKey(asked: JsonObject): String? = "${asked["repository"].str() ?: return null}#${asked["number"].long() ?: return null}".lowercase()

private fun commanded(asked: JsonObject, shell: Shell, now: Long, others: () -> Int): Called? {
    val id = asked["threadId"].str() ?: return null
    // What the app does with the threads that write for it is not the user's doing.
    if (id in shell.helpers) return null
    val thread = shell.threads[id]
    return when (asked["type"].str()) {
        "runtime-request.respond" -> {
            val request = asked["requestId"].str() ?: return null
            val since = thread?.pendingRuntimeRequest?.takeIf { it.id == request }?.createdAt
            Called(
                Deed.Answer, request,
                setOfNotNull(
                    How.Question.takeIf { asked["answers"] != null },
                    How.No.takeIf { asked["decision"].str() == "decline" },
                    How.Words.takeIf { !asked["feedback"].str().isNullOrBlank() },
                    How.Soon.takeIf { since != null && now - since <= SoonMs },
                ),
            )
        }
        "thread.settle" -> thread?.takeIf { it.settledOverride != "settled" }?.let {
            Called(Deed.Settle, "$id/${it.latestRunId}", setOfNotNull(How.Old.takeIf { _ -> now - it.updatedAt >= OldMs }, How.Last.takeIf { others() == 0 }))
        }
        "thread.snooze" -> thread?.let { Called(Deed.Snooze, "$id/${it.latestRunId}") }
        else -> null
    }
}

/** Threads that still want something of the user. */
fun Shell.openThreads(now: Long, but: (threadId: String) -> Boolean = { false }): Int = threads.values.count { !but(it.id) && it.lineage.listed && it.archivedAt == null && it.deletedAt == null && it.settledOverride != "settled" && !it.isSnoozed(now) }

/** The turn of this thread that is over and that nobody has looked at yet, or null. */
fun ThreadShell.unreadTurn(): String? {
    val ended = latestRunCompletedAt ?: return null
    if (!lineage.listed || latestRunQuiet || activeRunId != null || status == "failed" || latestRunStopRequested) return null
    return latestRunId.takeIf { ended > (lastVisitedAt ?: 0) }
}
