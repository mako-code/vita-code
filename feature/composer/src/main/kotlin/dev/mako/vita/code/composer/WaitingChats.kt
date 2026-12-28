package dev.mako.vita.code.composer

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.dock.DockReturn
import dev.mako.vita.code.ui.tour.LocalTour
import dev.mako.vita.protocol.SecretUse
import dev.mako.vita.protocol.TurnItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only the window remembers these. In particular no secret reaches a draft, saved state or the list of chats. */
internal class WaitingChat(val thread: ThreadKey, val item: String, val type: String, val request: String?, val owner: ChatAccess? = null) {
    var folded by mutableStateOf(false)
    val secrets = if (type == "secret_request") SecretEntry() else null
    val pages = HashMap<String, ScrollState>()
    var listed = false
    private var reading: TurnItem? = null
    private var read = ReadThrough()

    /** Coming back at the last line must not make somebody start over. Changed text always does. */
    fun reading(item: TurnItem): ReadThrough {
        if (reading != item) {
            reading = item
            read = ReadThrough()
        }
        return read
    }
}

private class Waiting {
    var chats by mutableStateOf(emptyList<WaitingChat>())
    var front by mutableStateOf<ThreadKey?>(null)

    fun forget(chat: WaitingChat) {
        chat.secrets?.clear()
        chats -= chat
    }

    fun show(thread: ThreadKey, chat: WaitingChat?) {
        val old = chats.find { it.thread == thread }
        if (old !== chat && old != null) forget(old)
        if (chat != null && chats.firstOrNull() !== chat) chats = listOf(chat) + (chats - chat)
    }
}

private val LocalWaiting = staticCompositionLocalOf<Waiting?> { null }
val LocalWaitingChats = compositionLocalOf { emptyList<DockReturn>() }

internal val TurnItem.folds get() = type == "user_input_request" || type == "approval_request" || type == "secret_request"

@Composable
internal fun rememberWaiting(connection: EnvironmentConnection, threadId: String, facts: ThreadFacts, answered: Boolean, typing: Boolean): WaitingChat? {
    val book = LocalWaiting.current
    val thread = remember(connection, threadId) { ThreadKey(connection.id, threadId) }
    val item = facts.pending.firstOrNull()?.item?.takeIf { it.folds }
    val owner = if (item?.type == "secret_request") connection.chatAccess.collectAsStateWithLifecycle().value else null
    val chat = remember(thread, item?.id, item?.requestId, item?.type, owner) {
        if (item == null) null else book?.chats?.find { it.thread == thread && it.item == item.id && it.type == item.type && it.request == item.requestId && it.owner === owner }
            ?: WaitingChat(thread, item.id, item.type, item.requestId, owner).also { it.folded = typing }
    }
    if (book != null && facts.loaded && book.front == thread) SideEffect {
        book.show(thread, chat.takeUnless { answered || it?.secrets != null && owner == null })
    }
    return chat
}

/** A folded card can lose access while another thread is on screen. */
@Composable
private fun canKeep(chat: WaitingChat, connection: EnvironmentConnection): Boolean {
    val entry = chat.secrets ?: return true
    val owner by connection.chatAccess.collectAsStateWithLifecycle()
    if (owner == null || owner !== chat.owner) return false
    if (entry.store != null) secretSources(connection, SecretUse.Request, entry)
    return true
}

/** Each entry is one tap, most recently visited first. A list never subscribes to a conversation. */
@Composable
fun WaitingChats(front: Route?, onReturn: (Route.Thread) -> Unit, content: @Composable () -> Unit) {
    val book = remember { Waiting() }
    val here = (front as? Route.Thread)?.let { ThreadKey(it.environmentId, it.threadId) }
    SideEffect { book.front = here }
    val open by rememberUpdatedState(onReturn)
    val graph = LocalGraph.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val ways = ArrayList<DockReturn>()
    for (chat in book.chats) key(chat) {
        val thread = chat.thread
        val connection = connections?.find { it.id == thread.environmentId }
        if (connection == null) {
            if (connections != null) LaunchedEffect(chat) { book.forget(chat) }
        } else if (!canKeep(chat, connection)) {
            LaunchedEffect(chat) { book.forget(chat) }
        } else {
            val shell by connection.shell.collectAsStateWithLifecycle()
            val row = shell.threads[thread.threadId]
            val id = row?.pendingRuntimeRequest?.id
            // Some computers only name a secret on its turn item. Look again when their list changes.
            LaunchedEffect(here == thread, shell.live, row?.updatedAt, row?.activeRunId, row?.itemCount, id, row == null) {
                if (!shell.live) return@LaunchedEffect
                if (chat.request != null && chat.request == id) chat.listed = true
                if (here == thread) return@LaunchedEffect
                if (row == null || chat.listed && id != chat.request) book.forget(chat)
                else if (!chat.listed) {
                    val state = connection.look(thread.threadId) ?: return@LaunchedEffect
                    val waiting = withContext(Dispatchers.Default) {
                        factsOf(state, row, connection.config.value, System.currentTimeMillis()).pending.any { it.item.id == chat.item }
                    }
                    if (!waiting) book.forget(chat)
                }
            }
            if (row != null) {
                val route = Route.Thread(thread.environmentId, thread.threadId, row.title)
                val label = stringResource(when (chat.type) {
                    "user_input_request" -> R.string.composer_question_title
                    "approval_request" -> R.string.composer_approval_title
                    else -> R.string.composer_secret
                })
                ways.add(DockReturn(route, label) { chat.folded = false; open(route) })
            }
        }
    }
    // Examples bring their own dock. A real request here would hide the tour's controls.
    // These screens draw to the system bars and own their bottom controls. A floating
    // return link would intercept the pairing buttons, film controls or gallery actions.
    val immersive = front is Route.Pair || front is Route.Film || front is Route.Onboarding || front is Route.Pictures ||
        front is Route.Attachment || front is Route.WebPdf || front is Route.Examples || LocalTour.current != null
    val shown = if (immersive) emptyList() else ways
    CompositionLocalProvider(LocalWaiting provides book, LocalWaitingChats provides shown, content = content)
}
