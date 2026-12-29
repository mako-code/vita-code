package dev.mako.vita.code.composer

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.ThreadRead
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.QueuedMessage
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.control
import dev.mako.vita.protocol.formatReference
import dev.mako.vita.protocol.messageFields
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.replaceReferences
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.withoutAttachmentPrompt
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.put

/** So long a computer has to show the message in its queue again. */
private const val ShowsMs = 10_000L

/** Remove and Undo can outlive the sheet and the socket, but never the chat or pairing. */
internal class QueueAccess(val connection: EnvironmentConnection, val threadId: String) {
    private val read = ThreadRead(connection, threadId)
    private val owner = connection.chatAccess.value

    fun canWrite(): Boolean {
        val rights = connection.scopes.value
        return owner != null && connection.chatAccess.value === owner && read.current() &&
            rights.allow(Scope.OrchestrationRead) && rights.allow(Scope.OrchestrationOperate)
    }

    /** The computer may already have taken a command when its reply is lost. Retry with the same id. */
    suspend fun insist(type: String, build: JsonObjectBuilder.() -> Unit) {
        if (!canWrite()) return
        val id = UUID.randomUUID().toString()
        try {
            connection.dispatch(type, id, build)
        } catch (_: IOException) {
            delay(300)
            if (!canWrite()) return
            connection.awaitOnline(ShowsMs)
            if (canWrite()) connection.dispatch(type, id, build)
        }
    }
}

/** A message that was taken out of the queue, and what was [ahead] of it there: runs, and by [messageId] those that were taken out as well and can come back. */
internal class TakenOut(val entry: QueuedMessage, val ahead: Set<String>) {
    /** The name under which it comes back. */
    val messageId = UUID.randomUUID().toString()

    /** Where it is on its way out, or back. */
    enum class Step { Goes, Gone, Returns, Told }

    var step by mutableStateOf(Step.Goes)

    /** Why it did not come back to its place. */
    var told by mutableStateOf("")

    /** Asks the computer to take it out. */
    var going: Job? = null
}

/** Whether it can be sent again as it was. What a guest, another agent or a plan has put there would come back in the user's name. */
private val QueuedMessage.returns: Boolean
    get() = run.outputSchema == null && message.let { it != null && (it.createdBy == null || it.createdBy == "user") && it.senderThreadId == null && it.scheduledTaskId == null && it.context?.get("guest") == null }

/**
 * Undoes a removal. The computer knows no such thing, so the message is sent anew and goes back to its place. Where that
 * can't be, it goes into the message box, in front of what is written there. Returns what to say about that, or null when it waits again.
 * Nothing is written once the access is another one than when the message was taken out, and that is said as well.
 */
internal suspend fun QueueAccess.putBack(graph: Graph, taken: TakenOut): String? {
    val changed = Language.resources.getString(R.string.composer_undo_access_changed)
    if (!canWrite()) return changed
    val waits = taken.entry.returns && try {
        backInLine(taken)
    } catch (_: RpcException) {
        false
    } catch (_: IOException) {
        false
    }
    if (waits) return null
    if (!canWrite()) return changed
    val lost = intoBox(graph, taken.entry) ?: return changed
    val words = Language.resources
    return listOfNotNull(words.getString(R.string.composer_back_in_the_box), if (lost.isEmpty()) null else words.getString(R.string.composer_these_were_not_copied, listed(lost))).joinToString(" ")
}

/** False when the message does not wait in its place now, nor anywhere else. */
private suspend fun QueueAccess.backInLine(taken: TakenOut): Boolean = coroutineScope {
    val message = taken.entry.message ?: return@coroutineScope false
    val states = MutableStateFlow<ThreadState?>(null)
    // The chat may have been left since, so its page does not have to follow it.
    val follows = launch { connection.thread(threadId).collect { if (it.live || states.value != null) states.value = it } }
    suspend fun shown(ready: (ThreadState) -> Boolean): ThreadState? = withTimeoutOrNull(ShowsMs) { states.filterNotNull().first(ready) }
    try {
        val now = shown { true }?.control() ?: return@coroutineScope false
        // With no turn to wait for it would start at once, and a paused queue goes on with whatever is sent.
        if (!now.running || now.held || now.stop != null) return@coroutineScope false
        if (!canWrite()) return@coroutineScope false
        val id = taken.messageId
        val fields = messageFields(
            id, message.text, message.attachments.map { WireJson.encodeToJsonElement(Attachment.serializer(), it) }, emptyList(),
            // One that follows the thread takes the model the thread has by then.
            taken.entry.run.modelSelection.takeIf { !message.followsThreadSelection }, SendMode.Queue, freshContext = taken.entry.run.freshContext,
        )
        insist("message.dispatch") {
            put("threadId", threadId)
            fields.forEach { (name, value) -> put(name, value) }
            message.context?.let { put("context", it) }
        }
        if (!canWrite()) return@coroutineScope false
        // From here on the computer has it. Whatever breaks now, it waits there, and in the box it would be there twice.
        val run = shown { state -> state.runs.any { it.userMessageId == id } }?.runs?.first { it.userMessageId == id } ?: return@coroutineScope true
        repeat(2) {
            val queue = states.value?.control()?.queue.orEmpty().map { it.run }
            // It goes before the first that was not ahead of it, also when others came since. With none it is in its place, or its turn has come.
            val before = queue.firstOrNull { it.id != run.id && it.id !in taken.ahead && it.userMessageId !in taken.ahead }?.id
            if (before == null || queue.none { it.id == run.id }) return@coroutineScope true
            try {
                insist("queued-run.reorder") { put("threadId", threadId); put("runId", run.id); put("beforeRunId", before) }
                return@coroutineScope true
            } catch (_: IOException) {
                return@coroutineScope true
            } catch (_: RpcException) {
                // The other one can have started just now.
                withTimeoutOrNull(1_000) { states.filterNotNull().first { state -> state.control().queue.none { it.run.id == before } } }
            }
        }
        // At the end of the queue it would not be undone.
        try {
            insist("queued-run.cancel") { put("threadId", threadId); put("runId", run.id) }
            false
        } catch (_: IOException) {
            true
        } catch (_: RpcException) {
            true
        }
    } finally {
        follows.cancel()
    }
}

/** Puts the words and copies of the files into the message box. Returns the names of files that could not be had. */
private suspend fun QueueAccess.intoBox(graph: Graph, entry: QueuedMessage): List<String>? = withContext(Dispatchers.Main.immediate) {
    val message = entry.message ?: return@withContext emptyList()
    graph.drafts.awaitLoaded()
    if (!canWrite()) return@withContext null
    val draft = graph.drafts.open(Drafts.thread(connection.id, threadId))
    val attacher = Attacher(graph, draft, { connection.id }) {}
    val records = message.context?.get("records").arr().orEmpty().mapNotNull { it.obj() }
    val lost = ArrayList<String>()
    val files = ArrayList<DraftFile>()
    // Those of files that had no chip.
    val added = ArrayList<JsonObject>()
    // The chip of a file has the name of its copy here.
    val moved = HashMap<String, JsonObject>()
    var inserted = false
    draft.importing++
    try {
        for (one in message.attachments) try {
            if (!canWrite()) return@withContext null
            val copy = attacher.copyFrom(connection.id, one.id, one.name, one.mimeType, one.type == "image")
            val old = records.find { it["attachmentId"].str() == one.id }
            files += copy
            if (old != null) moved[old["contextId"].str().orEmpty()] = JsonObject(old + ("attachmentId" to JsonPrimitive(copy.id)) + ("contextId" to copy.record.getValue("contextId")))
            else added += copy.record
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            lost += one.name
        }
        if (!canWrite()) return@withContext null
        val ids = message.attachments.mapTo(HashSet()) { it.id }
        val gone = records.filter { it["attachmentId"].str() in ids && it["contextId"].str() !in moved }.mapNotNullTo(HashSet()) { it["contextId"].str() }
        val text = replaceReferences(withoutAttachmentPrompt(entry.text)) { if (it.id in gone) it.label else formatReference(it.kind, moved[it.id]?.get("contextId").str() ?: it.id, it.label) }
        val kept = records.filter { it["contextId"].str() !in gone }.map { moved[it["contextId"].str()] ?: it }
        // A picture shows by itself, but a document is only there with its chip.
        val chips = files.filter { !it.visual && it.record in added }.map { it.record.reference() }
        draft.giveBack((listOf(text) + chips).filter { it.isNotEmpty() }.joinToString(" "), files, kept + added, null)
        // It goes to the account it waited for, unless another one was picked for the next message.
        if (draft.model == null && !message.followsThreadSelection) {
            draft.model = entry.run.modelSelection?.takeIf { it != connection.shell.value.threads[threadId]?.modelSelection }
        }
        inserted = true
    } finally {
        if (!inserted) files.forEach { graph.drafts.files.of(it).delete() }
        draft.importing--
    }
    lost
}
