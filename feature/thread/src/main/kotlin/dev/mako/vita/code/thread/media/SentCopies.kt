package dev.mako.vita.code.thread

import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.Upload
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.lately
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Keeps the local preview during delivery. Names, file sizes and even server ids can repeat
 * across computers. Only this chat's outbox can provide a local copy. */
internal class SentCopies(private val host: ThreadHost) {
    private data class Copy(val messageId: String, val file: DraftFile)
    private data class Slot(val messageId: String, val index: Int)

    private val byId = lately<String, Copy>(256)
    private val bySlot = lately<Slot, DraftFile>(128)

    init {
        host.scope.launch(Dispatchers.Main.immediate) {
            host.graph.outbox.unseen(host.environmentId, host.threadId).collect { list -> list.forEach(::remember) }
        }
    }

    private fun remember(entry: Outgoing) {
        if (entry.environmentId != host.environmentId || entry.threadId != host.threadId) return
        val message = entry.message ?: return
        message.files.forEachIndexed { index, file ->
            val copy = Copy(message.messageId, file)
            byId[file.id] = copy
            if (file.uploadedTo == host.environmentId) file.uploadedId?.let { byId[it] = copy }
            bySlot[Slot(message.messageId, index)] = file
        }
    }

    fun of(attachment: Attachment, messageId: String? = null, index: Int = 0): File? {
        // A message can arrive before the first collection or after a quick trip out of the chat.
        val outbox = host.graph.outbox
        outbox.delivered.value.forEach(::remember)
        outbox.entries.value.forEach(::remember)
        val exact = byId[attachment.id]?.takeIf { messageId == null || it.messageId == messageId }?.file
        // Delivery can change the attachment id. Match the exact slot within the sent message.
        val local = exact ?: messageId?.let { bySlot[Slot(it, index)] }?.takeIf {
            it.name == attachment.name && it.mimeType == attachment.mimeType && it.sizeBytes == attachment.sizeBytes
        } ?: return null
        return host.graph.drafts.files.of(local).takeIf { it.isFile }
    }

    /** True while the machine does not have the file, so only the phone's copy can be opened. */
    fun waiting(attachment: Attachment): Boolean = host.graph.outbox.entries.value.any { entry ->
        entry.environmentId == host.environmentId && entry.threadId == host.threadId && entry.message?.files?.any { it.id == attachment.id } == true
    }

    /** The id under which the machine knows a file that is still on its way, once it has arrived there. */
    fun uploadedId(attachment: Attachment): String? = (host.graph.uploads.states.value["${host.environmentId}/${attachment.id}"] as? Upload.Done)?.attachmentId
}
