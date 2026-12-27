package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.RewindPoint
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.formatConjunctionList
import dev.mako.vita.protocol.isBackAt
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.put

/**
 * Takes the conversation back to before [message], and the files too when they were saved. It says first what goes away,
 * since nothing brings it back. The message itself comes into the box with all it had, before whatever is written there.
 */
internal fun ThreadHost.rewind(point: RewindPoint, message: FeedEntry.Message) = askBack(
    point, say(R.string.thread_go_back_to_before_this_message), many(R.plurals.thread_rewind_messages, maxOf(1, point.messages)),
    { files -> say(if (files) R.string.thread_go_back_and_restore_files else R.string.thread_go_back) }, say(R.string.thread_going_back),
) { files, busy, close ->
    // Whoever leaves meanwhile finds the message in the box all the same.
    act({ busy(false) }, graph.scope) {
        // Its files go with the message, so they are fetched before that.
        val sent = written(listOf(message))
        val back = goBack(point, files) {
            close()
            graph.drafts.open(Drafts.thread(environmentId, threadId)).giveBack(sent.text, sent.files, sent.records, null)
            if (sent.missing.isNotEmpty()) navigator.toast(say(R.string.thread_files_not_kept, formatConjunctionList(sent.missing)))
        }
        if (back is Back.No) navigator.toast(back.why) else if (back is Back.Untold) navigator.toast(back.why)
        busy(false)
    }
}

/** What became of going back. */
internal sealed interface Back {
    data object Done : Back

    /** Everything is as it was. */
    class No(val why: String) : Back

    /** Nobody knows whether it happened. */
    class Untold(val why: String) : Back
}

/** Says what going back to [point] does to the conversation and to the files, and lets somebody choose whether the files go back. [go] does it. */
internal fun ThreadHost.askBack(point: RewindPoint, title: String, about: String, action: (files: Boolean) -> String, doing: String, go: (files: Boolean, busy: (Boolean) -> Unit, close: () -> Unit) -> Unit) = navigator.sheet { close ->
    val colors = Vita.colors
    var files by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    SheetBody(title) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            Text(about, Vita.type.body, Modifier.padding(bottom = 12.dp), color = colors.muted)
            // The machine takes back files only where no other thread can have changed them.
            val alone = shell?.worktreePath != null
            if (point.files && alone) {
                ToggleRow(
                    say(R.string.thread_also_restore_the_files), files, Modifier.layoutWider(16.dp),
                    note = if (point.changed.isEmpty()) say(R.string.thread_to_how_they_were_at_that) else many(R.plurals.thread_changed_since, point.changed.size),
                ) { files = it }
                if (files && point.changed.isNotEmpty()) LazyColumn(Modifier.fillMaxWidth().heightIn(max = 180.dp).padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(point.changed, key = { it.path }) { file ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(file.path, Vita.type.small, Modifier.weight(1f), color = colors.muted, maxLines = 1)
                            Text("+${file.additions}", Vita.type.small, color = colors.mint)
                            Text("−${file.deletions}", Vita.type.small, color = colors.rose)
                        }
                    }
                }
                if (files) Text(say(R.string.thread_work_in_this_folder_that_is), Vita.type.small, Modifier.padding(vertical = 8.dp), color = colors.amber)
            } else {
                Text(say(if (point.files) R.string.thread_files_need_worktree else R.string.thread_the_files_stay_as_they_are), Vita.type.small, Modifier.padding(bottom = 8.dp), color = colors.muted)
            }
        }
        Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(if (busy) doing else action(files), Modifier.fillMaxWidth(), Tone.Danger, enabled = !busy) {
                busy = true
                go(files, { busy = it }, close)
            }
            Button(say(R.string.thread_cancel), Modifier.fillMaxWidth(), Tone.Quiet, enabled = !busy, onClick = close)
        }
    }
}

/** So long the computer has to say that it went back. */
private const val BackMs = 60_000L

/** How often it is asked, for whoever has left the chat meanwhile. */
private const val LooksMs = 3_000L

/** Goes back to [point] and waits until that is done. [taken] is called once the computer has begun. */
internal suspend fun ThreadHost.goBack(point: RewindPoint, files: Boolean, taken: suspend () -> Unit = {}): Back {
    val id = UUID.randomUUID().toString()
    try {
        connection.dispatch("checkpoint.rollback", id) {
            put("restoreFiles", files)
            put("threadId", threadId)
            put("scopeId", point.scopeId)
            put("checkpointId", point.checkpointId)
        }
    } catch (error: RpcException) {
        return Back.No(error.message ?: say(R.string.thread_refused_this, machine))
    }
    taken()
    fun ThreadState.said(what: String) = thread[what].obj()?.takeIf { it["requestId"].str() == id }
    // The answer to the command only says that the machine took it.
    val ended = withTimeoutOrNull(BackMs) {
        merge(states, flow { while (true) { delay(LooksMs); connection.look(threadId)?.let { emit(it) } } })
            .first { it.said("rollbackFailure") != null || it.said("rollbackUnrestored") != null || it.isBackAt(point) }
    } ?: return Back.Untold(say(R.string.thread_back_not_told, machine))
    ended.said("rollbackFailure")?.let { return Back.No(it["message"].str() ?: say(R.string.thread_refused_this, machine)) }
    ended.said("rollbackUnrestored")?.get("repositories").arr()?.mapNotNull { it.str() }?.let { navigator.toast(say(R.string.thread_went_back_these_folders_had_no, formatConjunctionList(it))) }
    return Back.Done
}
