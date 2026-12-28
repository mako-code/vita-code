package dev.mako.vita.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** The recap of one finished turn. Written once and kept, so the names on disk are short and stay as they are. */
@Serializable
data class TurnRecap(
    @SerialName("t") val text: String,
    @SerialName("c") val completedAt: Long? = null,
    @SerialName("o") val ordinal: Long = 0,
    /** When the last of the turns after it ended that said nothing, such as one that only made room in the context. */
    @SerialName("u") val until: Long? = null,
)

/** The newest turn that said something, and when it or a silent one after it ended. */
class LatestTurn(val turn: TurnSpan, val run: Run, val until: Long?)

/** The entries of one run, from the user's message to the agent's last reply. */
class TurnSpan(val runId: String, val items: List<TurnItem>, private val askedBefore: String? = null) {
    private val message get() = items.firstOrNull { it.type == "user_message" && !it.text.isNullOrBlank() }

    /** What the turn was started with. Without a message of its own, that is the last thing the user asked for before. */
    val prompt: String? get() = message?.text?.trim() ?: askedBefore

    /** What the user asked for in this turn. Commands to the app or the agent, like "/compact", ask for nothing. */
    internal val asked: String? get() = message?.takeIf { startedBy == null }?.text?.trim()?.takeIf { !it.startsWith("/") || ' ' in it }

    /** Who or what started the turn when it was not the user, in English for a model to read. */
    val startedBy: String? get() {
        val own = message
        return when {
            own == null -> if (items.any { it.type == "notification" }) "itself, after background work finished" else "itself"
            own.scheduledTaskId != null -> "a schedule"
            own.senderThreadId != null || own.linkedSender != null -> "another thread"
            own.createdBy == "agent" -> "another agent"
            else -> null
        }
    }

    /** The agent's last answer, or its last note about the work when there is none. */
    val reply: String? get() {
        val said = items.filter { it.type == "assistant_message" && !it.text.isNullOrBlank() }
        return (said.lastOrNull { it.phase != "commentary" } ?: said.lastOrNull())?.text?.trim()
    }

    /** The work in a few words a step. */
    fun steps(most: Int = 30): List<String> {
        if (most <= 0) return emptyList()
        val steps = RecapSteps(most)
        for (item in items) {
            if (item.isWorkspacePreparation) continue
            when (item.type) {
                "command_execution" -> steps.add {
                    "ran: " + (commandLine(item) ?: item.title ?: "a command") +
                        item.exitCode?.takeIf { it != 0 }?.let { " (exit $it)" }.orEmpty()
                }
                "file_change" -> steps.add {
                    val counts = listOfNotNull(item.additions?.let { "+$it" }, item.deletions?.let { "-$it" })
                    "edited: " + (item.fileName ?: item.title ?: "a file") +
                        if (counts.isEmpty()) "" else counts.joinToString(" ", " (", ")")
                }
                "dynamic_tool" -> steps.add { "tool: " + (toolWords(item) ?: item.title ?: item.toolName?.substringAfterLast("__") ?: "a tool") }
                "web_search" -> steps.add { "searched the web" + item.title?.let { ": $it" }.orEmpty() }
                "file_search" -> steps.add { "searched files" + item.title?.let { ": $it" }.orEmpty() }
                "subagent" -> steps.add { "subagent: " + (item.title ?: "a task") }
                "proposed_plan" -> steps.add { "proposed a plan" }
                "error" -> steps.add { "error: " + (item.failure.obj()?.get("message").str() ?: "failed") }
            }
        }
        return steps.result()
    }

    /** Count the rest of the work without formatting thousands of lines that the helper won't see. */
    private class RecapSteps(private val most: Int) {
        private var count = 0
        private val lines = ArrayList<String>()

        inline fun add(describe: () -> String) {
            if (++count <= most) lines.add(describe().helperHead(140).replace('\n', ' '))
        }

        fun result(): List<String> {
            if (count > most) lines[most - 1] = "…and ${count - most + 1} more steps"
            return lines
        }
    }
}

private val recapTag = Regex("</?recap>")
private val recapMarks = Regex("[*`]{1,3}")
private val recapSpace = Regex("\\s+")

object TurnRecaps {
    private val Finished = setOf("completed", "failed", "interrupted", "cancelled")

    /** A thread keeps this many. Older turns rarely come back into view. */
    const val Kept = 300

    fun turns(state: ThreadState): List<TurnSpan> {
        val items = if (state.rows.isEmpty()) state.items.sortedBy { it.ordinal } else state.rows.map { it.item }
        val runs = items.filter { !it.runId.isNullOrEmpty() }.groupBy { it.runId!! }
        // What was asked for before the oldest turn at hand can still be among the messages.
        var asked = state.messages.lastOrNull { it.role == "user" && it.runId !in runs && it.createdBy != "agent" && it.scheduledTaskId == null && it.text.isNotBlank() }?.text?.trim()
        return runs.map { (id, own) -> TurnSpan(id, own, asked).also { asked = it.asked ?: asked } }
    }

    /** Runs with something the user has to answer first. */
    fun waiting(state: ThreadState): Set<String> {
        if (state.requests.isEmpty()) return emptySet()
        val open = state.requests.filter { it.status == "pending" }.mapTo(HashSet()) { it.id }
        if (open.isEmpty()) return emptySet()
        return state.items.filter { it.requestId in open }.mapNotNullTo(HashSet()) { it.runId }
    }

    /** Whether [run] is over and has said something to sum up. */
    fun finished(state: ThreadState, run: Run?): Boolean = run != null && !run.active && run.status in Finished && run.id !in waiting(state)

    /**
     * The newest turn with a reply. Turns after it are passed over when nothing came of them, as when the context was
     * compacted. Null while something goes on or waits, and after a turn that did something but said nothing, since
     * an older reply would not tell about that.
     */
    fun latest(state: ThreadState): LatestTurn? {
        if (state.activeRun != null) return null
        var until: Long? = null
        for (turn in turns(state).asReversed()) {
            val run = state.runs.find { it.id == turn.runId }?.takeIf { finished(state, it) } ?: return null
            until = listOfNotNull(until, run.completedAt).maxOrNull()
            if (turn.reply != null) return LatestTurn(turn, run, until)
            if (turn.steps().isNotEmpty()) return null
        }
        return null
    }

    /** The newest recap, unless a later turn has ended since that it does not know of. */
    fun newest(recaps: Collection<TurnRecap>, latestRunCompletedAt: Long?): TurnRecap? {
        val recap = recaps.maxByOrNull { it.ordinal } ?: return null
        val end = listOfNotNull(recap.completedAt, recap.until).maxOrNull()
        return recap.takeIf { latestRunCompletedAt == null || end != null && end >= latestRunCompletedAt - 5_000 }
    }

    private val label = Regex("^(recap|summary)\\s*:\\s*", RegexOption.IGNORE_CASE)

    /** One paragraph without a label, quotes or Markdown around it. */
    fun clean(answer: String): String? {
        val text = answer.replace(recapTag, "").trim().replace(label, "").replace(recapMarks, "").replace(recapSpace, " ").trim().trim('"', '“', '”')
        return if (text.isEmpty()) null else if (text.length <= 420) text else text.helperHead(420).substringBeforeLast(' ') + "…"
    }

    fun encode(recaps: Map<String, TurnRecap>): String = JsonObject(recaps.mapValues { WireJson.encodeToJsonElement(TurnRecap.serializer(), it.value) }).toString()

    fun decode(text: String?): Map<String, TurnRecap> = if (text.isNullOrBlank()) emptyMap() else WireJson.parseToJsonElement(text).obj().orEmpty().mapNotNull { (run, recap) ->
        runCatching { run to WireJson.decodeFromJsonElement(TurnRecap.serializer(), recap) }.getOrNull()
    }.toMap()
}
