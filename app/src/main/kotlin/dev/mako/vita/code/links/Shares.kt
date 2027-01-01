package dev.mako.vita.code.links

import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.R
import dev.mako.vita.code.composer.importShared
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.system.RecentThreads
import dev.mako.vita.code.system.shareTarget
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HomeThread
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Asks where something that another app shared is to go, and puts it into the message there. Nothing is sent. A chat that was
 * picked in Android's own share sheet is not asked about again.
 */
suspend fun receive(graph: Graph, workspace: Workspace, share: Incoming.Share) {
    graph.drafts.awaitLoaded()
    val computers = graph.environments.connections.filterNotNull().first()
    // Before there is a computer there is no chat either, and the page for a new thread says what to do.
    if (computers.isEmpty()) return intoNew(graph, workspace, share)
    share.target?.let { picked -> knownTarget(graph, picked) }?.let { return intoChat(graph, workspace, share, it) }
    val open = workspace.open().main.lastOrNull { it is Route.Thread } as? Route.Thread
    workspace.fromOutside.sheet { close ->
        ShareSheet(
            share, open, writing = workspace.front is Route.NewThread,
            onChat = { chat -> close(); graph.launch { intoChat(graph, workspace, share, chat) } },
            onNew = { separate -> close(); graph.launch { intoNew(graph, workspace, share, separate) } },
        )
    }
}

/** The chat behind a target of the share sheet, as long as it is one of those this app offers there and still takes messages. */
private suspend fun knownTarget(graph: Graph, target: String): HomeThread? {
    val chat = graph.prefs[RecentThreads].find { shareTarget(it.environmentId, it.threadId) == target } ?: return null
    // The share can start the app, which then reads its lists first.
    return withTimeoutOrNull(3_000) {
        val connection = graph.environments.await(chat.environmentId) ?: return@withTimeoutOrNull null
        connection.shell.first { chat.threadId in it.threads }
        connection.shareChat(chat.threadId)
    }
}

/** It joins what is written in that chat already. */
private suspend fun intoChat(graph: Graph, workspace: Workspace, share: Incoming.Share, chat: HomeThread) {
    val draft = graph.drafts.open(Drafts.thread(chat.environmentId, chat.id))
    workspace.fromOutside.open(Route.Thread(chat.environmentId, chat.id, chat.shell.title))
    draft.join(share.text)
    draft.focusAsked++
    add(graph, workspace, draft, share.files) { chat.environmentId }
}

/** With a new thread already being written, the share joins it. The same share twice opens the draft it made the first time. */
private suspend fun intoNew(graph: Graph, workspace: Workspace, share: Incoming.Share, separate: Boolean = false) {
    val writing = if (separate) null else workspace.front as? Route.NewThread
    val joined = writing?.let { graph.drafts.onScreen ?: draftKey(it) }
    val key = joined ?: Drafts.task(if (separate) "idea-share-${share.key}" else "share-${share.key}")
    val draft = graph.drafts.open(key)
    val known = joined == null && !draft.blank
    if (joined == null) workspace.fromOutside.open(Route.NewThread(draftId = key))
    if (known) return
    draft.join(share.text)
    add(graph, workspace, draft, share.files) {
        draft.place?.environmentId ?: writing?.environmentId ?: graph.environments.connections.value.orEmpty().firstOrNull { it.saved.enabled }?.id
    }
}

private fun Draft.join(text: String) {
    if (text.isNotEmpty() && text !in string) setText(if (string.isBlank()) text else "${string.trimEnd()}\n\n$text")
}

/** Where the words of a new thread are kept that has just been opened and not shown yet. */
private fun draftKey(open: Route.NewThread): String? =
    open.draftId?.let { if (':' in it) it else Drafts.task(it) } ?: Drafts.task().takeIf { open == Route.NewThread(open.environmentId) }

/** Files are taken one by one, so that only those that failed are named and tried again. */
private suspend fun add(graph: Graph, workspace: Workspace, draft: Draft, files: List<Uri>, computer: () -> String?) {
    val left = files.mapNotNull { file -> importShared(graph, draft, computer(), listOf(file))?.let { file to it } }
    if (left.isEmpty()) return
    workspace.fromOutside.sheet { close ->
        LeftOut(left.map { it.second }.distinct(), left.size, close) {
            close()
            graph.launch { add(graph, workspace, draft, left.map { it.first }, computer) }
        }
    }
}

@Composable
internal fun LeftOut(reasons: List<String>, count: Int, onClose: () -> Unit, onRetry: () -> Unit) = SheetBody(pluralStringResource(R.plurals.app_left_out, count, count)) {
    Column(Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 320.dp).verticalScroll(rememberScrollState()).padding(start = 4.dp, end = 4.dp, bottom = 20.dp)) {
        reasons.forEach { Text(it, Vita.type.body, Modifier.padding(bottom = 8.dp), color = Vita.colors.muted) }
    }
    ButtonPair(
        back = { Button(stringResource(R.string.app_close), it, tone = Tone.Quiet, onClick = onClose) },
    ) { Button(stringResource(R.string.app_try_again), it, onClick = onRetry) }
}
