package dev.mako.vita.code.ui.chats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.asksForUser
import dev.mako.vita.code.data.busy
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.data.settings
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.say
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.protocol.HomeMachine
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.HomeThreads
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.askedAt
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.homeBoard
import dev.mako.vita.protocol.homeThreads
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.section
import dev.mako.vita.protocol.status
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.withoutMovedCopies
import dev.mako.vita.protocol.workingSince
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** A working, waiting or pinned chat. Only working and waiting chats join the swipe order. */
@Immutable
data class LiveChat(
    val environmentId: String, val threadId: String, val title: String, val project: TileProject?, val status: ThreadStatus, val agent: String?,
    /** What it asks, as a sentence of its own. Null while it works. */
    val asks: Int?,
    /** Since when it works or asks. */
    val since: Long?,
    val machine: String = "",
) {
    val live: Boolean get() = status.asksForUser || status.busy
    val key: String get() = threadKey(environmentId, threadId)
    val needsYou: Boolean get() = asks != null
    val route: Route.Thread get() = Route.Thread(environmentId, threadId, title)
}

private class Told(val connection: EnvironmentConnection, val shell: Shell, val link: Link, val config: ServerConfig?)

/** One traversal of the Home board for both the switcher and the wave. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun Environments.chatChoices(): Flow<List<LiveChat>> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) return@flatMapLatest flowOf(emptyList())
    val known = HomeThreads()
    combine(all.map { one -> combine(one.shell, one.link, one.config) { shell, link, config -> Told(one, shell, link, config) } }) { it.toList() }.conflate().map { told ->
        val by = told.associateBy { it.connection.id }
        fun status(thread: HomeThread) = by.getValue(thread.environmentId).link.let { thread.shell.status(it == Link.Online, it == Link.Connecting, thread.child, thread.remoteWorking) }
        val threads = withoutMovedCopies(homeThreads(told.map { HomeMachine(it.connection.id, it.shell.threads, it.config.hiddenTags()) }, known))
        fun choice(thread: HomeThread, status: ThreadStatus): LiveChat {
            val shell = thread.shell
            val from = by.getValue(thread.environmentId)
            val agent = if (shell.latestRunId != null) shell.providerInstanceId else shell.modelSelection.instanceId
            return LiveChat(
                thread.environmentId, shell.id, shell.title, from.shell.projects[shell.projectId]?.tile(thread.environmentId), status,
                from.config.providers().find { it.instanceId == agent }?.driver ?: agent, asked(status, thread),
                when {
                    status.asksForUser -> thread.askedAt
                    status.busy -> shell.workingSince
                    else -> null
                },
                from.connection.saved.label,
            )
        }
        val now = System.currentTimeMillis()
        val board = homeBoard(threads, now, emptySet(), statusOf = ::status)
        buildList {
            // Preserve the order of the swipe targets, which only include active chats.
            for (entry in board.everyone) {
                val status = entry.status
                if (status.asksForUser || status.busy) add(choice(entry.thread, status))
            }
            // The board drops quiet turns, new chats and old completions. Their pins still count.
            for (thread in threads) {
                if (thread.shell.pinnedAt == null || thread.shell.section(now, thread.child) != ThreadSection.Pinned) continue
                val status = status(thread)
                if (!status.asksForUser && !status.busy) add(choice(thread, status))
            }
        }
    }
}.distinctUntilChanged().flowOn(Dispatchers.Default)

private fun ServerConfig?.hiddenTags(): Set<String>? {
    val settings = settings()
    if (settings["hideTaggedThreads"].bool() != true) return null
    return settings["hiddenThreadTags"].arr().orEmpty().mapNotNullTo(HashSet()) { tag -> tag.str()?.trim()?.ifEmpty { null } }.ifEmpty { null }
}

/** What is asked, in words anyone understands. Null while nothing is. */
fun asked(status: ThreadStatus, thread: HomeThread): Int? = when (status) {
    ThreadStatus.Approval -> when (thread.shell.pendingRuntimeRequest?.kind) {
        null, "user_input", "auth_refresh" -> R.string.core_chat_asks_subagent
        "command" -> R.string.core_chat_asks_command
        "file-change" -> R.string.core_chat_asks_change
        "file-read" -> R.string.core_chat_asks_read
        "permission" -> R.string.core_chat_asks_access
        "mcp-elicitation" -> R.string.core_chat_asks_answer
        "dynamic_tool_call" -> R.string.core_chat_asks_tool
        else -> R.string.core_chat_asks_approval
    }
    ThreadStatus.Input -> if (thread.shell.pendingRuntimeRequest?.kind == "user_input") R.string.core_chat_asks_question else R.string.core_chat_asks_question_subagent
    ThreadStatus.Action -> R.string.core_chat_asks_action
    ThreadStatus.Request -> R.string.core_chat_asks_guest
    else -> null
}

/** What it asks or does at this moment. */
@Composable
internal fun chatWords(chat: LiveChat): String {
    val smart = LocalGraph.current.smart
    val doing = if (chat.needsYou) null else smart.progress(remember(chat.key) { ThreadKey(chat.environmentId, chat.threadId) })?.current
    return chat.asks?.let { say(it) } ?: doing ?: say(R.string.core_chat_working)
}
