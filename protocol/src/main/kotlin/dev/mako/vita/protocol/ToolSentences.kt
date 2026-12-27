package dev.mako.vita.protocol

/** What a row says about one call of the server's own tools, such as "Failed to link a pull request". */
class T3ToolSentence internal constructor(private val labels: List<String>) {
    fun detail(status: String): String = "${verb(status)} ${labels[3]}"

    /** Names the change request itself, as in "Linked PR #12". Null for tools that do not act on one. */
    fun changeRequest(status: String, changeRequest: String, number: String): String? =
        if (labels[0] in ToolChangeRequestVerbs && labels[3] in ToolChangeRequestDetails) {
            "${verb(status)} $changeRequest #$number"
        } else {
            null
        }

    private fun verb(status: String): String {
        val (action, running, completed) = labels
        return when (status) {
            "completed" -> completed
            "failed" -> "Failed to ${action.lowercase()}"
            "declined" -> "Declined to ${action.lowercase()}"
            // "Stopped stopping a workflow" says nothing.
            "stopped" -> (if (running == "Stopping" || running == "Starting") "Interrupted while " else "Stopped ") + running.lowercase()
            else -> running
        }
    }
}

private val ToolChangeRequestVerbs = setOf("Link", "Unlink", "Watch", "Stop watching")
private val ToolChangeRequestDetails = setOf("a pull request", "pull requests", "pull requests by state")

/** The sentence for a [T3McpToolDefinition.labels] list, or null when the list does not have its four parts. */
fun t3ToolSentence(labels: List<String>): T3ToolSentence? = if (labels.size == 4) T3ToolSentence(labels) else null
