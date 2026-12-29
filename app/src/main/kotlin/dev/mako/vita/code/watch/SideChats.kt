package dev.mako.vita.code.watch

import dev.mako.vita.protocol.Shell

/**
 * The list as alerts read it. A side chat that ends is news of its own, like any thread. What it asks belongs to the
 * thread it hangs on, as with a subagent, so there it stands a second time as one.
 */
internal fun Shell.withSideChatNews(): Shell {
    val chats = threads.values.filter { it.lineage.sideChat && it.archivedAt == null && it.deletedAt == null }
    if (chats.isEmpty()) return this
    val news = HashMap(threads)
    for (chat in chats) {
        news[chat.id] = chat.copy(lineage = chat.lineage.copy(sideChat = false), pendingRuntimeRequest = null, pendingBackgroundTasks = chat.pendingBackgroundTasks.map { it.copy(needsUserAction = false) })
        if (chat.pendingRuntimeRequest != null || chat.pendingBackgroundTasks.any { it.needsUserAction }) news["${chat.id} asks"] = chat.copy(lineage = chat.lineage.copy(sideChat = false, relationshipToParent = "subagent", rootThreadId = chat.lineage.parentThreadId))
    }
    return copy(threads = news)
}
