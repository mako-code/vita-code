package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject

/** Where a thread came from, for the one way back there. */
data class ThreadOrigin(val kind: Kind, val thread: ThreadReference) {
    enum class Kind { SideChat, Subagent, Fork, Launched }
}

/**
 * The closest origin counts. [shell] is the row of the list and [thread] the open conversation, which alone knows
 * who launched it. Null for a thread the user started.
 */
fun threadOrigin(shell: ThreadShell?, thread: JsonObject): ThreadOrigin? {
    val lineage = shell?.lineage ?: thread["lineage"].obj()?.let { runCatching { WireJson.decodeFromJsonElement(Lineage.serializer(), it) }.getOrNull() } ?: Lineage()
    val parent = lineage.parentThreadId
    if (lineage.sideChat && parent != null) return ThreadOrigin(ThreadOrigin.Kind.SideChat, ThreadReference(parent))
    if (lineage.relationshipToParent == "subagent" && parent != null) return ThreadOrigin(ThreadOrigin.Kind.Subagent, ThreadReference(parent))
    shell?.delegatedFrom?.let { return ThreadOrigin(ThreadOrigin.Kind.Subagent, ThreadReference(it.threadId, it.environmentId, it.title.ifEmpty { null })) }
    val forked = (shell?.forkedFrom ?: thread["forkedFrom"].obj())?.takeIf { it["type"].str() == "run" }?.get("threadId").str() ?: parent
    if (forked != null) return ThreadOrigin(ThreadOrigin.Kind.Fork, ThreadReference(forked))
    val launched = thread["launchedFrom"].obj() ?: return null
    return ThreadOrigin(ThreadOrigin.Kind.Launched, ThreadReference(launched["threadId"].str() ?: return null, launched["environmentId"].str(), launched["title"].str()))
}

/** The thread whose agent stopped the run that [result] tells about, or null when a person did. */
fun stoppedBy(state: ThreadState, result: TurnItem): ThreadReference? =
    result.stoppedBy ?: state.items.lastOrNull { it.type == "run_interrupt_request" && it.runId == result.runId && it.stoppedBy != null }?.stoppedBy
