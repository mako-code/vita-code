package dev.mako.vita.protocol

/** What tells the things calls act on apart. Null when a call does not say. */
internal typealias ToolIdentity = (ToolSummaryItem) -> String?

private fun toolField(key: String): ToolIdentity = { it.id(key) }

internal val ToolThreads: ToolIdentity = {
    it.output?.get("threadId").toolId() ?: it.output?.get("thread").obj()?.get("threadId").toolId() ?: it.input?.get("threadId").toolId()
}

private val ToolProjects: ToolIdentity = { it.output?.get("id").toolId() ?: it.id("projectId") }

/** A name means one server per environment and project. The same name elsewhere is another server. */
private val ToolMcpServers: ToolIdentity = { call ->
    call.input?.get("name").toolId()?.let { name ->
        listOf(call.input?.get("environmentId").toolId().orEmpty(), call.input?.get("projectId").toolId().orEmpty(), name).joinToString("\n")
    }
}

/** The English wording for one kind of call. `#` stands for the count: of [by] when set, otherwise of calls. */
internal class ToolSummaryRow(
    private val done: String,
    private val tried: String,
    private val one: String,
    private val many: String,
    private val by: ToolIdentity?,
) {
    fun count(calls: List<ToolSummaryItem>): Int = if (by == null) calls.size else countToolEntities(calls.map(by))

    fun english(completed: Boolean, count: Int): String = "${if (completed) done else "Tried to $tried"} ${workCount(count, one, many)}"
}

internal val ToolSummaryRows: Map<String, ToolSummaryRow> = buildMap {
    fun row(action: String, done: String, tried: String, one: String, many: String = one + "s", by: ToolIdentity? = null) =
        put(action, ToolSummaryRow(done, tried, one, many, by))

    row("delegate", "Delegated", "delegate", "# task", by = toolField("taskId"))
    row("thread-interrupt", "Requested interrupts for", "interrupt", "# thread", by = ToolThreads)
    row("workflow-stop", "Requested stops for", "stop", "# workflow", by = toolField("subagentId"))
    row("task-cancel", "Requested cancellation of", "cancel", "# task", by = toolField("taskId"))
    row("schedule-create", "Scheduled", "schedule", "# task", by = toolField("scheduledTaskId"))
    row("schedule-update", "Updated", "update", "# scheduled task", by = toolField("scheduledTaskId"))
    row("schedule-delete", "Requested deletion of", "delete", "# scheduled task", by = toolField("scheduledTaskId"))
    row("schedule-run", "Requested", "request", "# scheduled task run")
    row("thread-fork", "Requested", "request", "# thread fork")
    row("thread-merge", "Requested", "request", "# context merge")
    row("thread-update", "Updated", "update", "# thread", by = ToolThreads)
    row("queue-read", "Read", "read", "# queued message", by = toolField("queuedRunId"))
    row("queue-edit", "Edited", "edit", "# queued message", by = toolField("queuedRunId"))
    row("queue-cancel", "Requested cancellation of", "cancel", "# queued run", by = toolField("queuedRunId"))
    row("queue-reorder", "Reordered", "reorder", "# queued run", by = toolField("queuedRunId"))
    row("queue-steer", "Requested steering", "steer", "with # queued message", by = toolField("queuedRunId"))
    row("question-read", "Read", "read", "# pending question request", by = toolField("requestId"))
    row("question-respond", "Answered", "answer", "# pending question request", by = toolField("requestId"))
    row("secret-request", "Asked", "ask", "for # secret")
    row("worktree-handoff", "Handed", "hand", "off to # worktree", by = toolField("worktreePath"))
    row("project-read", "Read", "read", "# project", by = ToolProjects)
    row("project-create", "Registered", "register", "# project", by = ToolProjects)
    row("project-update", "Updated", "update", "# project", by = ToolProjects)
    row("project-delete", "Deleted", "delete", "# project", by = ToolProjects)
    row("project-clone", "Cloned", "clone", "# repository", "# repositories", by = toolField("cwd"))
    row("environment-link", "Asked", "ask", "to link # environment")
    row("environment-unlink", "Forgot", "forget", "# linked environment", by = toolField("environmentId"))
    row("attachment-prepare", "Prepared", "prepare", "# attachment upload", by = toolField("attachmentId"))
    row("attachment-discard", "Discarded", "discard", "# pending attachment", by = toolField("attachmentId"))
    row("watch-pr", "Watching", "watch", "# pull request")
    row("unwatch-pr", "Stopped", "stop", "watching # pull request")
    row("read-pr-guide", "Read", "read", "# review guide")
    row("list-issues", "Listed", "list", "issues # time")
    row("read-issue", "Read", "read", "# issue")
    row("create-issue", "Filed", "file", "# issue")
    row("comment-issue", "Commented", "comment", "on # issue")
    row("set-issue-state", "Changed", "change", "the state of # issue")
    row("link-issue", "Linked", "link", "# issue")
    row("unlink-issue", "Unlinked", "unlink", "# issue")
    row("list-thread-issues", "Checked", "check", "linked issues", "linked issues # times")
    row("html-preview", "Previewed", "preview", "# HTML page")
    row("html-render", "Rendered", "render", "# HTML page")
    row("send-to-user", "Sent", "send", "# message")
    row("feedback", "Wrote", "write", "# T3 feedback report")
    row("tool-search", "Searched", "search", "T3 tools # time")
    row("thread-list", "Listed", "list", "threads # time")
    row("task-status", "Checked", "check", "task status # time")
    row("background-wait", "Updated", "update", "background waits # time")
    row("schedule-list", "Listed", "list", "scheduled tasks # time")
    row("thread-configuration", "Checked", "check", "thread configuration # time")
    row("thread-configure", "Set", "set", "thread model # time")
    row("thread-search", "Searched", "search", "threads # time")
    row("thread-transfers", "Checked", "check", "thread transfers # time")
    row("thread-organize", "Organized", "organize", "threads # time")
    row("queue-list", "Listed", "list", "queued messages # time")
    row("question-list", "Listed", "list", "pending questions # time")
    row("worktree-list", "Listed", "list", "workspace branches # time")
    row("worktree-status", "Checked", "check", "worktree status # time")
    row("project-list", "Listed", "list", "projects # time")
    row("environment-read", "Checked", "check", "environment preferences # time")
    row("environment-update", "Updated", "update", "environment preferences # time")
    row("theme-read", "Checked", "check", "themes # time")
    row("widget-set", "Set", "set", "a Home Screen widget # time", "Home Screen widgets # times")
    row("widget-list", "Listed", "list", "Home Screen widgets # time")
    row("widget-delete", "Deleted", "delete", "a Home Screen widget # time", "Home Screen widgets # times")
    row("theme-set", "Set", "set", "the theme # time")
    row("mcp-server-list", "Checked", "check", "MCP servers # time")
    row("mcp-server-update", "Set", "set", "up # MCP server", by = ToolMcpServers)
    row("mcp-server-remove", "Removed", "remove", "# MCP server", by = ToolMcpServers)
    row("environment-links", "Listed", "list", "linked environments # time")
    row("browser", "Used", "use", "browser # time")
    row("device", "Used", "use", "device controls # time")
    row("capabilities", "Checked", "check", "orchestration capabilities # time")
    row("list-prs", "Checked", "check", "linked pull requests", "linked pull requests # times")
    row("read-pr", "Read", "read", "# pull request")
    row("list-repo-prs", "Listed", "list", "pull requests # time")
    row("search-repo-prs", "Searched", "search", "pull requests", "pull requests # times")
    row("update-pr", "Updated", "update", "# pull request")
    row("respond-pr", "Responded", "respond", "on pull requests # time")
    row("ci-logs", "Read", "read", "CI logs # time")
    row("review-pr", "Reviewed", "review", "# pull request")
}

internal fun toolCallsInEnglish(action: String, completed: Boolean, count: Int): String =
    ToolSummaryRows[action]?.english(completed, count) ?: if (completed) workCount(count, "Used # tool", "Used # tools") else workCount(count, "Tried to use # tool", "Tried to use # tools")
