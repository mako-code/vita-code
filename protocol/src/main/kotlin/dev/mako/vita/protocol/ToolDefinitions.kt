package dev.mako.vita.protocol

/**
 * How a tool of the server's own MCP server is presented. [labels] holds the verb as an instruction,
 * while running and once completed, then what it acts on.
 */
data class T3McpToolDefinition(
    val displayName: String,
    val labels: List<String>,
    /** One of `t3-code`, `browser`, `device` and `pull-request`. */
    val icon: String,
    /** The kind of work a group summary counts this call as, such as `thread-read`. */
    val summaryAction: String,
    /** What [ThreadWords] knows the tool by. */
    val tool: String,
)

private class ToolTable(private val icon: String, private val into: MutableMap<String, T3McpToolDefinition>) {
    fun tool(
        name: String,
        action: String,
        running: String,
        completed: String,
        detail: String,
        summaryAction: String,
        displayName: String = "$action $detail",
    ) {
        into[name] = T3McpToolDefinition(displayName, listOf(action, running, completed, detail), icon, summaryAction, name)
    }
}

private fun toolTable(icon: String, fill: ToolTable.() -> Unit): Map<String, T3McpToolDefinition> =
    LinkedHashMap<String, T3McpToolDefinition>().also { ToolTable(icon, it).fill() }

private val ToolsPullRequest = toolTable("pull-request") {
    tool("link_pull_request", "Link", "Linking", "Linked", "a pull request", "link-pr")
    tool("link_pull_requests", "Link", "Linking", "Linked", "pull requests", "link-pr")
    tool("unlink_pull_request", "Unlink", "Unlinking", "Unlinked", "a pull request", "unlink-pr")
    tool("unlink_pull_requests", "Unlink", "Unlinking", "Unlinked", "pull requests by state", "unlink-pr")
    tool("list_thread_pull_requests", "Check", "Checking", "Checked", "linked pull requests", "list-prs")
    tool("watch_pull_request", "Watch", "Watching", "Watching", "a pull request", "watch-pr")
    tool("unwatch_pull_request", "Stop watching", "Unwatching", "Stopped watching", "a pull request", "unwatch-pr")
    tool("write_pull_request_guides", "Write", "Writing", "Started writing", "review guides", "write-pr-guides")
    tool("read_pull_request_guide", "Read", "Reading", "Read", "a review guide", "read-pr-guide")
    tool("pull_request_read", "Read", "Reading", "Read", "a pull request", "read-pr")
    tool("pull_request_list", "List", "Listing", "Listed", "pull requests", "list-repo-prs")
    tool("pull_request_create", "Open", "Opening", "Opened", "a pull request", "create-pr")
    tool("pull_request_update", "Update", "Updating", "Updated", "a pull request", "update-pr")
    tool("pull_request_respond", "Respond", "Responding", "Responded", "on a pull request", "respond-pr")
    tool("pull_request_review", "Review", "Reviewing", "Reviewed", "a pull request", "review-pr")
    tool("ci_logs", "Read", "Reading", "Read", "CI logs", "ci-logs")
    tool("ci_rerun", "Re-run", "Re-running", "Re-ran", "CI", "ci-rerun")
    tool("pull_request_merge", "Merge", "Merging", "Merged", "a pull request", "merge-pr")
}

private val ToolsServer = toolTable("t3-code") {
    tool("list_issues", "List", "Listing", "Listed", "issues", "list-issues")
    tool("read_issue", "Read", "Reading", "Read", "an issue", "read-issue")
    tool("create_issue", "File", "Filing", "Filed", "an issue", "create-issue")
    tool("comment_on_issue", "Comment on", "Commenting on", "Commented on", "an issue", "comment-issue")
    tool("set_issue_state", "Change", "Changing", "Changed", "an issue’s state", "set-issue-state")
    tool("link_issue", "Link", "Linking", "Linked", "an issue", "link-issue")
    tool("unlink_issue", "Unlink", "Unlinking", "Unlinked", "an issue", "unlink-issue")
    tool("list_thread_issues", "Check", "Checking", "Checked", "linked issues", "list-thread-issues")
    tool("orchestrator_capabilities", "Get", "Getting", "Got", "orchestration capabilities", "capabilities")
    tool("delegate_task", "Delegate", "Delegating", "Delegated", "a child task", "delegate")
    tool("task_status", "Get", "Getting", "Got", "delegated task status", "task-status")
    tool("task_cancel", "Cancel", "Canceling", "Requested cancellation of", "a delegated task", "task-cancel")
    tool("schedule_task", "Schedule", "Scheduling", "Scheduled", "a task", "schedule-create")
    tool("list_scheduled_tasks", "List", "Listing", "Listed", "scheduled tasks", "schedule-list")
    tool("update_scheduled_task", "Update", "Updating", "Updated", "a scheduled task", "schedule-update")
    tool("delete_scheduled_task", "Delete", "Deleting", "Requested deletion of", "a scheduled task", "schedule-delete")
    tool("request_secret", "Ask for", "Asking for", "Asked for", "a secret", "secret-request")
    tool("create_threads", "Create", "Creating", "Created", "T3 threads", "thread-create")
    tool("t3_thread_start", "Start", "Starting", "Started", "a T3 thread", "thread-create")
    tool("t3_thread_list", "List", "Listing", "Listed", "T3 threads", "thread-list")
    tool("t3_thread_read", "Read", "Reading", "Read", "a T3 thread", "thread-read")
    tool("t3_thread_send", "Send", "Sending", "Sent", "to a T3 thread", "thread-send")
    tool("t3_thread_wait", "Wait", "Waiting", "Waited", "for a T3 thread", "thread-wait")
    tool("t3_workflow_stop", "Stop", "Stopping", "Requested a stop for", "a workflow", "workflow-stop")
    tool("t3_background_wait", "Update", "Updating", "Updated", "background waits", "background-wait")
    tool("t3_thread_interrupt", "Interrupt", "Interrupting", "Requested an interrupt of", "a T3 thread", "thread-interrupt")
    tool("t3_thread_force_stop", "Interrupt", "Interrupting", "Requested an interrupt of", "a T3 thread", "thread-interrupt")
    tool("t3_worktree_handoff", "Hand off", "Handing off", "Handed off", "thread to a git worktree", "worktree-handoff")
    tool("t3_worktree_status", "Get", "Getting", "Got", "thread worktree status", "worktree-status")
    tool("run_scheduled_task_now", "Run", "Running", "Requested a run of", "a scheduled task", "schedule-run")
    tool("t3_queue", "Manage", "Managing", "Managed", "queued messages", "queue-edit")
    tool("t3_pending_request", "Handle", "Handling", "Handled", "pending questions", "question-respond")
    tool("t3_workflow", "Use", "Using", "Used", "workflow runs", "thread-send")
    tool("t3_submit_output", "Submit", "Submitting", "Submitted", "the result", "thread-send")
    tool("t3_queue_list", "List", "Listing", "Listed", "queued messages", "queue-list")
    tool("t3_queue_read", "Read", "Reading", "Read", "a queued message", "queue-read")
    tool("t3_queue_edit", "Edit", "Editing", "Edited", "a queued message", "queue-edit")
    tool("t3_queue_cancel", "Cancel", "Canceling", "Requested cancellation of", "a queued run", "queue-cancel")
    tool("t3_queue_reorder", "Reorder", "Reordering", "Reordered", "a queued run", "queue-reorder")
    tool("t3_queue_promote_to_steer", "Steer with", "Steering with", "Requested steering with", "a queued message", "queue-steer")
    tool("t3_pending_request_list", "List", "Listing", "Listed", "pending questions", "question-list")
    tool("t3_pending_request_read", "Read", "Reading", "Read", "pending questions", "question-read")
    tool("t3_pending_request_respond", "Answer", "Answering", "Answered", "pending questions", "question-respond")
    tool("t3_thread_configuration", "Read", "Reading", "Read", "thread configuration", "thread-configuration")
    tool("t3_thread_configure", "Use", "Using", "Used", "thread model settings", "thread-configure")
    tool("t3_thread_transfer", "Use", "Using", "Used", "thread transfers", "thread-fork")
    tool("t3_thread_fork", "Fork", "Forking", "Requested a fork of", "this thread", "thread-fork")
    tool("t3_thread_merge_back", "Merge", "Merging", "Requested a merge of", "thread context", "thread-merge")
    tool("t3_thread_search", "Search", "Searching", "Searched", "thread content", "thread-search")
    tool("t3_thread_transfers", "Read", "Reading", "Read", "thread transfers", "thread-transfers")
    tool("t3_thread_organize", "Organize", "Organizing", "Organized", "a thread", "thread-organize")
    tool("t3_thread_group", "Organize", "Organizing", "Organized", "a thread", "thread-organize")
    tool("t3_thread_update", "Update", "Updating", "Updated", "T3 thread metadata", "thread-update")
    tool("t3_worktree_list", "List", "Listing", "Listed", "workspace branches", "worktree-list")
    tool("t3_environment_read", "Read", "Reading", "Read", "environment preferences", "environment-read")
    tool("t3_thread_handoff", "Ask", "Asking", "Asked", "to move this thread to another environment", "thread-update")
    tool("t3_environment_links", "List", "Listing", "Listed", "linked environments", "environment-links")
    tool("t3_environment_link", "Ask to link", "Asking to link", "Asked to link", "an environment", "environment-link")
    tool("t3_environment_unlink", "Forget", "Forgetting", "Forgot", "a linked environment", "environment-unlink")
    tool("t3_environment_preferences_update", "Update", "Updating", "Updated", "environment preferences", "environment-update")
    tool("t3_theme_read", "Read", "Reading", "Read", "themes", "theme-read")
    tool("t3_theme_set", "Set", "Setting", "Set", "the theme", "theme-set")
    tool("t3_widget_set", "Set", "Setting", "Set", "a Home Screen widget", "widget-set")
    tool("t3_widget_list", "List", "Listing", "Listed", "Home Screen widgets", "widget-list")
    tool("t3_widget_delete", "Delete", "Deleting", "Deleted", "a Home Screen widget", "widget-delete")
    tool("t3_mcp_servers_read", "List", "Listing", "Listed", "MCP servers", "mcp-server-list")
    tool("t3_mcp_server_update", "Set up", "Setting up", "Set up", "an MCP server", "mcp-server-update")
    tool("t3_thread_launch", "Launch", "Launching", "Launched", "a project thread", "thread-create")
    tool("t3_thread_import", "Import", "Importing", "Imported", "a thread from another environment", "thread-create")
    tool("t3_project_list", "List", "Listing", "Listed", "projects", "project-list")
    tool("t3_project_read", "Read", "Reading", "Read", "a project", "project-read")
    tool("t3_project_create", "Register", "Registering", "Registered", "a project", "project-create")
    tool("t3_project_update", "Update", "Updating", "Updated", "a project", "project-update")
    tool("t3_project_delete", "Delete", "Deleting", "Deleted", "a project", "project-delete")
    tool("t3_project_clone", "Clone", "Cloning", "Cloned", "a repository", "project-clone")
    tool("t3_attachment_prepare_upload", "Prepare", "Preparing", "Prepared", "an attachment upload", "attachment-prepare")
    tool("t3_attachment_discard", "Discard", "Discarding", "Discarded", "a pending attachment", "attachment-discard")
    tool("t3_thread_send_attachments", "Send", "Sending", "Sent", "attachments", "attachment-send")
    tool("html_preview", "Preview", "Previewing", "Previewed", "an HTML page", "html-preview")
    tool("html_render", "Render", "Rendering", "Rendered", "an HTML page", "html-render")
    tool("send_to_user", "Send", "Sending", "Sent", "a message", "send-to-user")
    tool("t3_feedback", "Write", "Writing", "Wrote", "T3 feedback", "feedback")
    tool("tool_search", "Search", "Searching", "Searched", "T3 tools", "tool-search")
}

private val ToolsBrowser = toolTable("browser") {
    tool("preview_status", "Get", "Getting", "Got", "preview browser status", "browser")
    tool("preview_open", "Open", "Opening", "Opened", "a page in the preview browser", "browser")
    tool("preview_navigate", "Navigate", "Navigating", "Navigated", "the preview browser", "browser")
    tool("preview_dialog", "Respond", "Responding", "Responded", "to a preview browser dialog", "browser")
    tool(
        "preview_snapshot",
        "Take a snapshot of",
        "Taking a snapshot of",
        "Took a snapshot of",
        "the preview page",
        "browser",
        "Snapshot the preview page",
    )
    tool("preview_act", "Use", "Using", "Used", "the preview browser", "browser")
    tool("preview_click", "Click", "Clicking", "Clicked", "in the preview browser", "browser")
    tool("preview_press", "Press", "Pressing", "Pressed", "a key in the preview browser", "browser")
    tool("preview_type", "Type", "Typing", "Typed", "in the preview browser", "browser")
    tool("preview_hover", "Hover", "Hovering", "Hovered", "in the preview browser", "browser")
    tool("preview_select", "Choose", "Choosing", "Chose", "an option in the preview browser", "browser")
    tool("preview_drag", "Drag", "Dragging", "Dragged", "in the preview browser", "browser")
    tool("preview_upload", "Upload", "Uploading", "Uploaded", "files to the preview browser", "browser")
    tool("preview_scroll", "Scroll", "Scrolling", "Scrolled", "the preview browser", "browser")
    tool("preview_resize", "Resize", "Resizing", "Resized", "the preview browser", "browser")
    tool("preview_evaluate", "Evaluate", "Evaluating", "Evaluated", "script in the preview browser", "browser")
    tool("preview_wait_for", "Wait", "Waiting", "Waited", "for the preview page", "browser")
    tool("preview_set_appearance", "Set", "Setting", "Set", "preview browser appearance", "browser")
    tool("preview_recording_start", "Start", "Starting", "Started", "recording the preview browser", "browser")
    tool("preview_recording_stop", "Stop", "Stopping", "Stopped", "recording the preview browser", "browser")
    tool("t3_preview_list", "List", "Listing", "Listed", "preview tabs", "browser")
    tool("t3_preview_close", "Close", "Closing", "Closed", "a preview tab", "browser")
}

private val ToolsDevice = toolTable("device") {
    tool("device_list", "List", "Listing", "Listed", "simulators and emulators", "device")
    tool("device_open", "Open", "Opening", "Opened", "a device in the Device panel", "device")
    tool("device_screenshot", "Take a screenshot of", "Taking a screenshot of", "Took a screenshot of", "the device", "device")
    tool("device_close", "Close", "Closing", "Closed", "a device", "device")
}

internal val ToolDefinitions: Map<String, T3McpToolDefinition> = ToolsPullRequest + ToolsServer + ToolsBrowser + ToolsDevice

/** Listing pull requests with a query reads as a search. */
internal val ToolPullRequestSearch = T3McpToolDefinition(
    "Search pull requests",
    listOf("Search", "Searching", "Searched", "pull requests"),
    "pull-request",
    "search-repo-prs",
    "pull_request_search",
)

/** Updating an MCP server to null removes it, so that call reads as a removal. */
internal val ToolMcpServerRemove = T3McpToolDefinition(
    "Remove an MCP server",
    listOf("Remove", "Removing", "Removed", "an MCP server"),
    "t3-code",
    "mcp-server-remove",
    "t3_mcp_server_remove",
)

/** The English for a tool, by the name its sentences go by. */
internal fun toolWords(tool: String): T3McpToolDefinition? = ToolDefinitions[tool] ?: when (tool) {
    ToolPullRequestSearch.tool -> ToolPullRequestSearch
    ToolMcpServerRemove.tool -> ToolMcpServerRemove
    else -> null
}
