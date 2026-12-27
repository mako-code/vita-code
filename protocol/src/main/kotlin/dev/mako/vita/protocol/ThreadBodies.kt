package dev.mako.vita.protocol

/**
 * A server leaves out text a record it already sent holds too, and marks the field. These functions
 * put it back. What no record holds stays marked, and is fetched when someone wants to read it.
 */
internal class BodySource(
    val message: (String) -> String?,
    val checkpoint: (String) -> List<CheckpointFile>?,
    val subagent: (String) -> Subagent?,
)

internal fun ThreadState.bodies() = BodySource(
    { id -> messages.lastOrNull { it.id == id }?.text },
    { id -> checkpoints.lastOrNull { it.id == id }?.files },
    { id -> subagents.lastOrNull { it.id == id } },
)

internal fun bodiesOf(messages: List<Message>, checkpoints: List<Checkpoint>, subagents: List<Subagent>): BodySource {
    val texts by lazy(LazyThreadSafetyMode.NONE) { messages.associate { it.id to it.text } }
    val files by lazy(LazyThreadSafetyMode.NONE) { checkpoints.associate { it.id to it.files } }
    val agents by lazy(LazyThreadSafetyMode.NONE) { subagents.associateBy { it.id } }
    return BodySource({ texts[it] }, { files[it] }, { agents[it] })
}

internal fun TurnItem.restored(from: BodySource): TurnItem = when (type) {
    "user_message", "assistant_message" -> {
        val whole = if (textOmitted) messageId?.let(from.message) else null
        if (whole == null) this else copy(text = whole, textOmitted = false)
    }
    "checkpoint" -> {
        val whole = if (filesOmitted) checkpointId?.let(from.checkpoint) else null
        when {
            whole == null || (whole.isEmpty() && (filesTotal?.count ?: 0) > 0) -> this
            filesTotal != null && whole.size < filesTotal.count -> copy(files = whole)
            else -> copy(files = whole, filesOmitted = false, filesTotal = null)
        }
    }
    "subagent" -> {
        val agent = if (promptOmitted || resultOmitted) subagentId?.let(from.subagent) else null
        if (agent == null) {
            this
        } else {
            val takesPrompt = promptOmitted && prompt.isNullOrEmpty() && agent.prompt.isNotEmpty()
            val takesResult = resultOmitted && result == null && agent.result != null
            copy(
                prompt = if (takesPrompt) agent.prompt else prompt,
                promptOmitted = if (takesPrompt) agent.promptOmitted else promptOmitted,
                result = if (takesResult) agent.result else result,
                resultOmitted = if (takesResult) agent.resultOmitted else resultOmitted,
            )
        }
    }
    else -> this
}

/** An update repeats an agent's record without the parts that did not change. */
internal fun Subagent.restored(previous: Subagent?): Subagent {
    if (previous == null || (!promptOmitted && !resultOmitted)) return this
    val takesPrompt = promptOmitted && prompt.isEmpty() && previous.prompt.isNotEmpty()
    val takesResult = resultOmitted && result == null && previous.result != null
    return copy(
        prompt = if (takesPrompt) previous.prompt else prompt,
        promptOmitted = if (takesPrompt) previous.promptOmitted else promptOmitted,
        result = if (takesResult) previous.result else result,
        resultOmitted = if (takesResult) previous.resultOmitted else resultOmitted,
    )
}

private val spaces = Regex("\\s+")

/** Whether [preview], as the server cuts settled reasoning, is the start of [text]. If not, the text was corrected. */
internal fun previewMatches(preview: String, text: String): Boolean =
    text.replace(spaces, " ").trim().startsWith(preview.removeSuffix("…").replace(spaces, " ").trim())
