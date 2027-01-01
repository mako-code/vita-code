package dev.mako.vita.code.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.replaceReferences

/** Read on a deliberate hold. No draft bodies, attachment paths or workflow source in Home state. */
private class Preview(val text: String, val discard: (() -> Boolean)?)

private fun excerpt(text: String, limit: Int = 1_200): String =
    if (text.length <= limit) text else text.take(letterEnd(text, limit)) + "…"

private fun Graph.preview(row: UnsentRow, owner: EnvironmentConnection?): Preview? {
    return when (val from = row.resume) {
        is ResumeDraft.Issue -> {
            val issue = issueDrafts.all.value?.find { it.address == from.address } ?: return null
            val draft = issue.draft
            if (draft.unconfirmed != row.checkIssue) return null
            Preview(excerpt(draft.body), if (draft.unconfirmed) null else ({ issueDrafts.discardIfUnchanged(issue) }))
        }
        is ResumeDraft.Schedule -> {
            val task = scheduledDrafts.all.value?.find { it.pairing == from.pairing && it.commandId == from.commandId } ?: return null
            Preview(excerpt(task.prompt)) { scheduledDrafts.discardIfUnchanged(task) }
        }
        is ResumeDraft.Workflow -> {
            val file = workflowDrafts.all.value?.find { it.pairing == from.pairing && it.draftId == from.draftId } ?: return null
            val lines = file.edit.source.count { it == '\n' } + if (file.edit.source.endsWith('\n') || file.edit.source.isEmpty()) 0 else 1
            Preview(say(R.string.home_draft_lines, lines)) { workflowDrafts.discardIfUnchanged(file) }
        }
        is ResumeDraft.Reply, null -> {
            val key = if (from is ResumeDraft.Reply) Drafts.thread(owner?.id ?: return null, from.threadId)
                else row.id.takeIf { it.startsWith("task:") } ?: return null
            val message = drafts.preview(key) ?: return null
            if (from == null && message.place?.environmentId != owner?.id) return null
            val text = excerpt(replaceReferences(message.text) { it.label })
            val files = message.files.joinToString(Between, limit = 5, truncated = "…") { excerpt(it.name, 80) }
            val body = listOf(text, files).filter { it.isNotBlank() }.joinToString("\n\n")
            Preview(body, if (message.planId != null) null else ({ drafts.discardIfUnchanged(key, message) }))
        }
    }
}

internal fun Navigator.previewDraft(graph: Graph, row: UnsentRow, discarding: Boolean, edit: () -> Unit) {
    if (!row.draft) return
    fun changed() = toast(say(R.string.home_draft_changed))
    val pairing = row.resume?.pairing ?: row.taskPairing
    val owner = pairing?.let { key ->
        graph.environments.connections.value.orEmpty().singleOrNull { it.saved.pairing == key } ?: return changed()
    }
    val read = (row.resume as? ResumeDraft.Reply)?.let { ThreadRead(owner ?: return changed(), it.threadId) }
    val access = owner?.chatAccess?.value
    fun current() = owner == null || graph.environments.find(owner.id) === owner && owner.saved.pairing == pairing &&
        (read == null || access != null && read.current() && owner.chatAccess.value === access && owner.scopes.value.canReadChats())
    if (!current()) return changed()
    val shown = graph.preview(row, owner) ?: return changed()
    val discard = shown.discard
    val excerpt = shown.text.trim()
    val place = listOf(row.state, row.project, row.machine).filter { it.isNotBlank() }.joinToString(Between)
    sheet { close ->
        var confirm by remember { mutableStateOf(discarding && discard != null) }
        val paired = owner == null || owner.record.collectAsStateWithLifecycle().value.pairing == pairing &&
            graph.environments.connections.collectAsStateWithLifecycle().value.orEmpty().contains(owner)
        val allowed = read == null || read.connection.chatAccess.collectAsStateWithLifecycle().value === access &&
            read.connection.scopes.collectAsStateWithLifecycle().value.canReadChats()
        if (!paired || !allowed || !current()) {
            SheetBody(stringResource(R.string.home_draft_changed)) {
                Button(stringResource(R.string.home_close), Modifier.fillMaxWidth(), onClick = close)
            }
            return@sheet
        }
        SheetBody(stringResource(if (confirm) R.string.home_discard_ask else R.string.home_draft_preview)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp).padding(bottom = 16.dp)) {
                Text(place, Vita.type.small, color = Vita.colors.muted)
                if (confirm) Text(stringResource(R.string.home_discard_about, row.title), Vita.type.body, Modifier.padding(top = 8.dp))
                else if (row.resume != null && row.resume !is ResumeDraft.Reply || excerpt.isEmpty()) Text(row.title, Vita.type.row, Modifier.padding(top = 8.dp))
                if (excerpt.isNotEmpty()) Text(excerpt, Vita.type.body, Modifier.padding(top = 8.dp))
            }
            ButtonPair(
                back = {
                    if (confirm || discard == null) Button(stringResource(R.string.home_cancel), it, Tone.Quiet, onClick = close)
                    else Button(stringResource(R.string.home_discard), it, Tone.Quiet) { confirm = true }
                },
                ahead = {
                    if (confirm) Button(stringResource(R.string.home_discard), it, Tone.Danger) {
                        close()
                        if (!current() || discard?.invoke() != true) changed()
                    } else Button(stringResource(if (row.checkIssue) R.string.home_unsent_check else R.string.home_edit), it) {
                        close()
                        if (current()) edit() else changed()
                    }
                },
            )
        }
    }
}
