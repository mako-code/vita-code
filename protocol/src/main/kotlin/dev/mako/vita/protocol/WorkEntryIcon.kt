package dev.mako.vita.protocol

/** The glyph a work-log row shows when no tool icon replaces it. */
enum class WorkEntryIconName {
    Bot, Brain, Browser, Check, ListTodo, CircleAlert, Computer, Code, Device, Eye, Globe, Hammer, MessageCircle,
    Search, SquarePen, Terminal, PullRequest, Server, Wrench, X, Zap,
}

private fun actionIcon(action: ToolGroupAction): WorkEntryIconName = when (action) {
    ToolGroupAction.LinkPr, ToolGroupAction.UnlinkPr, ToolGroupAction.ListPrs, ToolGroupAction.WatchPr, ToolGroupAction.UnwatchPr ->
        WorkEntryIconName.PullRequest
    ToolGroupAction.Read -> WorkEntryIconName.Eye
    ToolGroupAction.Edit -> WorkEntryIconName.SquarePen
    ToolGroupAction.Command -> WorkEntryIconName.Terminal
    ToolGroupAction.ThreadCreate -> WorkEntryIconName.Server
    ToolGroupAction.Browser -> WorkEntryIconName.Browser
    ToolGroupAction.Device -> WorkEntryIconName.Device
    ToolGroupAction.Search -> WorkEntryIconName.Globe
    ToolGroupAction.FileSearch, ToolGroupAction.CodeSearch -> WorkEntryIconName.Search
    ToolGroupAction.Other -> WorkEntryIconName.Wrench
    ToolGroupAction.Update -> WorkEntryIconName.Hammer
}

/** A group's glyph from what its steps have in common. */
fun toolGroupSummaryIconName(kind: ToolGroupSummaryKind): WorkEntryIconName = when (kind) {
    is ToolGroupSummaryKind.Action -> actionIcon(kind.action)
    ToolGroupSummaryKind.PullRequest -> WorkEntryIconName.PullRequest
    ToolGroupSummaryKind.DynamicTool, ToolGroupSummaryKind.Mixed -> WorkEntryIconName.Hammer
    ToolGroupSummaryKind.Reasoning -> WorkEntryIconName.Brain
    ToolGroupSummaryKind.AgentTool -> WorkEntryIconName.Bot
    ToolGroupSummaryKind.ToneTool -> WorkEntryIconName.Zap
}

/** A row's glyph: what it is, the surface it drove, its tool, its action, then its tone. */
fun workEntryIconName(entry: WorkEntry): WorkEntryIconName {
    val item = entry.item
    if (item.type == "notification") {
        if (item.outcome == "failed") return WorkEntryIconName.CircleAlert
        return when (item.source.obj()?.get("kind").str()) {
            "subagent", "delegated_task" -> WorkEntryIconName.Bot
            "command" -> WorkEntryIconName.Terminal
            "monitor" -> WorkEntryIconName.Eye
            "system" -> WorkEntryIconName.Server
            else -> WorkEntryIconName.Zap
        }
    }
    when (entry.itemType) {
        "system_notice" ->
            return if (item.type == "system_notice" && item.level == "info") WorkEntryIconName.Zap else WorkEntryIconName.CircleAlert
        "user_input_request", "approval_request" -> return WorkEntryIconName.MessageCircle
        "todo_list" -> return WorkEntryIconName.ListTodo
    }
    when (entry.toolSurface) {
        "browser" -> return WorkEntryIconName.Browser
        "computer" -> return WorkEntryIconName.Computer
    }
    if (item.type == "dynamic_tool" && isJavaScriptReplTool(item.toolName)) return WorkEntryIconName.Code
    when (resolveWorkEntryToolPresentation(entry)?.icon) {
        null -> Unit
        "browser" -> return WorkEntryIconName.Browser
        "device" -> return WorkEntryIconName.Device
        "pull-request" -> return WorkEntryIconName.PullRequest
        else -> return WorkEntryIconName.Server
    }
    val action = toolGroupAction(entry)
    if (action != ToolGroupAction.Other) return actionIcon(action)
    return when {
        entry.itemType == "dynamic_tool" -> WorkEntryIconName.Wrench
        entry.itemType == "subagent" -> WorkEntryIconName.Bot
        entry.tone == WorkTone.Error -> WorkEntryIconName.CircleAlert
        entry.tone == WorkTone.Thinking -> WorkEntryIconName.Brain
        entry.tone == WorkTone.Info -> WorkEntryIconName.Check
        else -> WorkEntryIconName.Zap
    }
}
