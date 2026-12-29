package dev.mako.vita.code.watch

import android.content.res.Resources
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.R
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import dev.mako.vita.code.data.AnswerTarget
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.vita
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.ThreadChange
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.phaseOf
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A notification action. A reply without a request is a message to the thread. */
@Serializable
data class Answer(
    val environmentId: String,
    val threadId: String,
    val requestThreadId: String,
    val requestId: String,
    val title: String,
    val question: String,
    val questionId: String? = null,
    val value: String? = null,
    val decision: String? = null,
    val action: FinishedAction? = null,
    val finishedAt: Long? = null,
) {
    val key: String get() = if (action != null) "$environmentId/$threadId/finished/$finishedAt/$action"
        else "$environmentId/$threadId/$requestId/${questionId.orEmpty()}/${decision ?: value ?: "reply"}"
    fun encode(): String = WireJson.encodeToString(serializer(), this)

    companion object {
        fun decode(text: String): Answer? = runCatching { WireJson.decodeFromString(serializer(), text) }.getOrNull()
    }
}

class AnswerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.vita
        if (intent.action == Hide) {
            app.watch.hideCard()
            return
        }
        val answer = Answer.decode(intent.getStringExtra(Extra) ?: return) ?: return
        val input = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notices.ReplyKey)?.toString()
        val target = if (answer.requestId.isNotEmpty() && answer.questionId != null && answer.decision == null &&
            answer.value == null && answer.action == null
        ) AnswerTarget(answer.environmentId, answer.requestThreadId, answer.requestId, answer.questionId) else null
        val typed = if (target != null) input else input?.trim()
        if (answer.action != null) {
            if (answer.finishedAt == null || answer.requestId.isNotEmpty() || typed != null || answer.decision != null || answer.value != null) return
        } else if (answer.decision == null && answer.value == null && typed.isNullOrBlank()) return
        if (typed != null && (answer.decision != null || answer.value != null)) return
        val pending = goAsync()
        app.scope.launch {
            val notices = Notices(app, app.graph)
            val text = Language.resources
            var saved = false
            fun failed(reason: String) {
                val line = if (saved) "$reason\n${text.getString(R.string.app_answer_saved)}" else reason
                notices.answered(answer, line, failed = true)
            }
            try {
                // Android gives a broadcast ten seconds, including the first vault read.
                var problem: String? = null
                withTimeoutOrNull(9_000) {
                    app.watch.answering {
                        if (target != null && typed != null) {
                            app.graph.drafts.answerFromNotification(target, typed) { kept ->
                                saved = kept
                                send(app.graph, answer, typed, text)
                            }
                        } else problem = send(app.graph, answer, typed, text)
                    }
                } ?: throw IOException()
                problem?.let(::failed) ?: notices.answered(answer, said(answer, typed, text), failed = false)
            } catch (error: RpcException) {
                failed(error.message ?: text.getString(R.string.app_already_answered))
            } catch (_: IOException) {
                failed(app.graph.environments.find(answer.environmentId)?.saved?.label?.let { text.getString(R.string.app_not_sent, it) } ?: text.getString(R.string.app_not_sent_computer))
            } finally {
                pending.finish()
            }
        }
    }

    private fun said(answer: Answer, typed: String?, text: Resources): String = when {
        answer.action != null -> text.getString(answer.action.done)
        answer.decision == "accept" -> text.getString(R.string.app_allowed)
        answer.decision != null -> text.getString(R.string.app_declined)
        else -> text.getString(R.string.app_you_said, typed ?: answer.value.orEmpty())
    }

    /** Null once the computer has it, or why it does not yet. */
    private suspend fun send(graph: Graph, answer: Answer, typed: String?, text: Resources): String? {
        if (answer.action == null && answer.requestId.isEmpty()) return reply(graph, answer, typed.orEmpty(), text)
        // The answer may have started the app, which then reads its computers first.
        val connection = graph.environments.await(answer.environmentId) ?: throw IOException()
        connection.hurry()
        if (!connection.awaitOnline(8_000)) throw IOException()
        if (answer.action != null) {
            val at = answer.finishedAt ?: throw IOException()
            val latest = connection.shell.first { it.live }.threads[answer.threadId]
            // An older alert must never settle a later run or mark a new question read.
            if (latest?.latestRunCompletedAt != at || phaseOf(latest, mainSession = graph.prefs[AlertPrefs.mainSession])?.finished != true ||
                latest.archivedAt != null || latest.deletedAt != null
            ) return text.getString(R.string.app_alert_changed)
            val change = when (answer.action) {
                FinishedAction.Read -> ThreadChange.Visit(at)
                FinishedAction.Settle -> ThreadChange.Settle
            }
            connection.dispatch(change.type, UUID.nameUUIDFromBytes(answer.key.toByteArray()).toString()) {
                put("threadId", answer.threadId)
                change.fields.forEach { (key, value) -> put(key, value) }
            }
        } else respond(connection, answer, typed)
        return null
    }

    /** A message like any other: it stands in its chat while it waits, and is back in the box there when it is refused. */
    private suspend fun reply(graph: Graph, answer: Answer, typed: String, text: Resources): String? {
        val message = OutgoingMessage(text = typed, mode = SendMode.Steer.takeIf { graph.running(answer) }, asItIs = true)
        var sent: Outgoing? = null
        try {
            // Android may stop the app as soon as the broadcast is handed back, so it is kept until the message is out.
            withTimeoutOrNull(8_000) {
                val entry = graph.outbox.send(answer.environmentId, answer.threadId, message).also { sent = it }
                graph.environments.await(answer.environmentId)?.hurry()
                graph.outbox.entries.first { waiting -> waiting.none { it.id == entry.id } }
            }
        } catch (error: IOException) {
            graph.drafts.awaitLoaded()
            graph.drafts.open(Drafts.thread(answer.environmentId, answer.threadId)).giveBack(typed, emptyList(), emptyList(), DraftNote(DraftNote.Kind.Said, error.message.orEmpty()))
            return error.message
        }
        val entry = sent ?: throw IOException()
        if (graph.outbox.entries.value.none { it.id == entry.id }) return graph.outbox.refusalOf(entry.id)
        val computer = graph.environments.find(answer.environmentId)?.saved?.label ?: return text.getString(R.string.app_not_sent_computer)
        return text.getString(R.string.app_reply_waits, computer)
    }

    private fun Graph.running(answer: Answer) =
        environments.find(answer.environmentId)?.shell?.value?.threads?.get(answer.threadId)?.activeRunId != null

    private suspend fun respond(connection: EnvironmentConnection, answer: Answer, typed: String?) {
        connection.dispatch("runtime-request.respond", UUID.nameUUIDFromBytes("${answer.requestId}/${typed ?: answer.key}".toByteArray()).toString()) {
            put("threadId", answer.requestThreadId)
            put("requestId", answer.requestId)
            if (answer.decision != null) put("decision", answer.decision)
            else put("answers", buildJsonObject { put(answer.questionId.orEmpty(), typed ?: answer.value) })
        }
    }

    companion object {
        const val Act = "dev.mako.vita.code.ANSWER"
        const val Hide = "dev.mako.vita.code.HIDE_CARD"
        const val Extra = "answer"
    }
}
