package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.ui.AssetImage
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.rememberGuestShare
import dev.mako.vita.code.ui.thread.rememberPassed
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Who else can see this thread, for as long as anyone can. */
@Composable
internal fun GuestBar(host: ThreadHost) {
    val share = rememberGuestShare(host.states) ?: return
    val expired = rememberPassed(host.connection, share.expiresAt)
    val words = if (expired) say(R.string.thread_guest_link_expired) else if (share.guest == null) say(R.string.thread_guest_link_active) else say(R.string.thread_is_a_guest, share.guest.orEmpty())
    NoticeLine(words, if (host.may(Scope.OrchestrationOperate)) say(R.string.thread_stop_sharing) else null) {
        host.navigator.confirm(say(R.string.thread_stop_sharing_2), say(R.string.thread_the_guest_loses_access_and_the), say(R.string.thread_stop_sharing)) { host.act { host.command("thread.guest-share.close") } }
    }
}

/** A guest's message at the end of the conversation. The agent gets it only when the owner sends it on. */
@Composable
fun GuestMessage(host: ThreadHost, message: JsonObject, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val id = message["id"].str() ?: return
    val share = rememberGuestShare(host.states)
    val name = share?.guest ?: say(R.string.thread_guest)
    val text = message["text"].str().orEmpty()
    val files = remember(message) { message["attachments"].arr().orEmpty().mapNotNull { file -> runCatching { WireJson.decodeFromJsonElement(Attachment.serializer(), file) }.getOrNull() } }
    var busy by remember(id) { mutableStateOf(false) }
    fun decide(send: Boolean) {
        if (busy) return
        busy = true
        // It stays busy once it worked: the message leaves by itself, and a second tap would send it twice.
        host.act(onFailure = { busy = false }) { if (send) host.sendGuestMessage(id) else host.command("thread.guest-message.dismiss") { put("guestMessageId", id) } }
    }
    Column(modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(say(R.string.thread_wants_to_send, name), Vita.type.small, color = Vita.asks)
        Column(Modifier.widthIn(max = 320.dp).background(colors.lifted, Shapes.field).padding(horizontal = 16.dp, vertical = 11.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (text.isNotEmpty()) SelectionContainer { Text(text, Vita.type.body) }
            files.forEach { file ->
                val open = { host.navigator.open(Route.Attachment(host.environmentId, file.id, file.name, file.mimeType, file.sizeBytes, host.threadId)) }
                if (file.type == "image") AssetImage(AssetRef.attachment(host.environmentId, file.id), file.name, Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp).touchRow(label = say(R.string.thread_open_3, file.name), inset = 0.dp, covered = true) { open() })
                else Text(file.name, Vita.type.label, Modifier.touchRow(label = say(R.string.thread_open_file), inset = 0.dp) { open() }.heightIn(min = 48.dp).padding(vertical = 14.dp), color = colors.iris, maxLines = 1)
            }
        }
        if (host.may(Scope.OrchestrationOperate)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(say(R.string.thread_dismiss), Modifier.semantics { contentDescription = say(R.string.thread_dismiss_message_from, name) }, Tone.Quiet, enabled = !busy) { decide(false) }
            Button(say(R.string.thread_send), Modifier.semantics { contentDescription = say(R.string.thread_send_message_from, name) }, enabled = !busy) { decide(true) }
        }
    }
}

private suspend fun ThreadHost.sendGuestMessage(id: String) = UUID.randomUUID().toString().let { command ->
    connection.dispatch("message.dispatch", command) {
        put("threadId", threadId)
        put("messageId", command)
        put("guestMessageId", id)
        put("text", "")
        put("attachments", JsonArray(emptyList()))
        put("dispatchMode", buildJsonObject { put("type", "queue_after_active") })
        put("createdBy", "user")
        put("creationSource", "mobile")
    }
}
