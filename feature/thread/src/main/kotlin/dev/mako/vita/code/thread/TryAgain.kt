package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.modelChosen
import dev.mako.vita.code.composer.otherModels
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Attachment
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.RewindPoint
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.control
import dev.mako.vita.protocol.formatConjunctionList
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.rewindBefore
import dev.mako.vita.protocol.sentAgain
import dev.mako.vita.protocol.str
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Something that was sent, ready to be written or sent once more. [missing] are the names of files that nobody has any more. */
internal class Written(val text: String, val files: List<DraftFile>, val records: List<JsonObject>, val missing: List<String>)

private data class SentFile(val messageId: String, val index: Int, val attachment: Attachment)

/** Takes [messages] together with new copies of all that came with them, since the computer gives up its own with the turn. */
internal suspend fun ThreadHost.written(messages: List<FeedEntry.Message>): Written = coroutineScope {
    val attachments = messages.flatMap { message ->
        message.attachments.mapIndexed { index, file -> SentFile(message.id, index, file) }
    }.distinctBy { it.attachment.id }
    val copies = attachments.map { (id, index, file) -> async { file.id to copyOf(file, id, index) } }.awaitAll().toMap()
    val records = copies.mapNotNull { (id, file) -> file?.let { id to it.record } }.toMap()
    // Pictures, films and sounds show by themselves. Anything else is only there as its chip.
    val chips = copies.filterValues { it?.visual == false }.keys
    val parts = messages.map { message ->
        val own = message.attachments.mapTo(HashSet()) { it.id }
        sentAgain(message.text, message.context?.get("records").arr().orEmpty().mapNotNull { it.obj() }, records.filterKeys { it in own }, chips)
    }
    Written(
        parts.map { it.first.trim() }.filter { it.isNotEmpty() }.joinToString("\n\n"), copies.values.filterNotNull(), parts.flatMap { it.second }.distinctBy { it["contextId"].str() },
        attachments.mapNotNull { (_, _, file) -> file.name.takeIf { copies[file.id] == null } },
    )
}

/** A copy on this phone of something that was sent. Null when nobody has it any more. */
private suspend fun ThreadHost.copyOf(sent: Attachment, messageId: String, index: Int): DraftFile? = withContext(Dispatchers.IO) {
    try {
        val fetched = mediaParts.sent.of(sent, messageId, index) ?: graph.fetch(MediaTarget(sent.name, sent.mimeType, asset = attachmentRef(environmentId, sent.id, sent.name, sent.mimeType)))
        val copy: File = graph.drafts.files.create(sent.name.substringAfterLast('.', "").takeIf { it.length in 1..8 && it.all(Char::isLetterOrDigit) }.orEmpty())
        fetched.copyTo(copy, overwrite = true)
        DraftFile(name = sent.name, mimeType = sent.mimeType, sizeBytes = copy.length(), file = copy.name, image = sent.type == "image", pasted = sent.source?.get("_tag").str() == "pasted-text")
    } catch (_: IOException) {
        null
    } catch (_: RpcException) {
        null
    }
}

/** What the user asked last and what came of it, for asking once more. Without a [point] there is nothing to go back to, and it is only sent anew. */
internal class LastAsked(val messages: List<FeedEntry.Message>, val point: RewindPoint?)

/** The turn that ended last, if the user began it. */
internal fun lastAsked(turns: List<FeedTurn>): FeedTurn? = turns.lastOrNull { it.byUser || it.answer != null }?.takeIf { it.byUser && it.over }

/** The same messages must be available when offering a retry and when taking it. */
internal fun FeedTurn.messagesToRetry(lines: List<Line>): List<FeedEntry.Message>? {
    val first = prompt ?: return null
    // What was sent while it worked belongs to it.
    val sent = lines.mapNotNull { line ->
        (line as? Line.Sent)?.takeIf { it.pending == null && it.attribution == null && it.guest == null && it.message.runId in runs }?.message
    }
    if (sent.firstOrNull()?.id == first.id) return sent
    // The summary replaces a bare /compact. Never append other messages to that command.
    if (outcome != FeedTurn.Outcome.Failed || sent.isNotEmpty()) return null
    return if (first.asksToCompact && first.idleCompaction == null && first.row?.visibility == "local") listOf(first) else null
}

/** What can be tried again where [run] ends. Null when that is not the last thing the user asked for, or while anything goes on. */
internal fun ThreadHost.triesAgain(view: FeedView, run: String?): LastAsked? {
    val turn = lastAsked(view.turns)?.takeIf { run in it.runs } ?: return null
    val state = states.value
    if (state.activeRun != null || !may(Scope.OrchestrationOperate)) return null
    val sent = turn.messagesToRetry(view.lines) ?: return null
    val point = state.rewindBefore(sent.first().id)
    return if (point == null && turn.outcome != FeedTurn.Outcome.Failed) null else LastAsked(sent, point)
}

/** The two ways to try again, for a menu. */
internal fun ThreadHost.againActs(asked: LastAsked): List<Entry> = listOfNotNull(
    Act(say(R.string.thread_try_again), icon = Icons.Refresh, note = say(if (asked.point == null) R.string.thread_again_sends_about else R.string.thread_again_about)) { tryAgain(asked, null) },
    againPage(asked),
)

/** All other models that can be asked the same. Null when there is none. */
private fun ThreadHost.againPage(asked: LastAsked): Page? {
    val shell = shell ?: return null
    val catalog = ModelCatalog.of(connection.config.value, shell.projectId, cwd)
    val models = otherModels(graph.prefs, catalog, shell.modelSelection, if (states.value.control().canSwitchProvider) null else shell.providerInstanceId)
    if (models.all.isEmpty()) return null
    fun act(model: Pair<CatalogModel, ModelSelection>, of: String?) = Act(model.first.name, of, Icons.Model) { tryAgain(asked, model.second) }
    val several = models.all.size > 1
    return Page(say(R.string.thread_try_again_other), icon = Icons.Model) {
        val shown = models.first.mapTo(HashSet()) { it.first.key }
        listOf(models.first.map { act(it, catalog.provider(it.first.instanceId)?.name.takeIf { several }) }).filter { it.isNotEmpty() } +
            models.all.map { (agent, all) -> all.filter { it.first.key !in shown }.map { act(it, agent.name.takeIf { several }) } }.filter { it.isNotEmpty() }
    }
}

/**
 * Goes back to before what was asked last and sends it once more, to [model] or to the one the thread has. Where files were
 * changed it says first what happens to them. What is written in the box stays there.
 */
internal fun ThreadHost.tryAgain(asked: LastAsked, model: ModelSelection?) {
    val point = asked.point
    val runs = if (point == null) emptySet() else states.value.runs.let { all -> all.dropWhile { it.id != point.run }.mapTo(HashSet()) { it.id } }
    val changed = point != null && (point.changed.isNotEmpty() || states.value.items.any { it.runId in runs && it.type == "file_change" })
    if (!changed) return sendAgain(asked, model, files = false)
    askBack(
        point, say(if (model == null) R.string.thread_try_again_ask else R.string.thread_try_again_other_ask), say(R.string.thread_again_about),
        { files -> say(if (files) R.string.thread_again_and_restore else R.string.thread_try_again) }, say(R.string.thread_going_back),
    ) { files, _, close ->
        close()
        sendAgain(asked, model, files)
    }
}

/** The message waits in the outbox while the computer goes back, so that nothing can lose it. It comes into the box when nobody can tell whether its turn is still there. */
private fun ThreadHost.sendAgain(asked: LastAsked, model: ModelSelection?, files: Boolean) {
    // What came while somebody was still choosing must not go with it.
    val now = states.value
    if (triesAgain || now.activeRun != null || now.rewindBefore(asked.messages.first().id) != asked.point) return
    if (connection.link.value != Link.Online) return navigator.toast(say(R.string.thread_isnt_connected, machine))
    triesAgain = true
    act(on = graph.scope) { bringAgain(asked, model, files) }.invokeOnCompletion { triesAgain = false }
}

private suspend fun ThreadHost.bringAgain(asked: LastAsked, model: ModelSelection?, files: Boolean) {
    val again = written(asked.messages)
    if (again.missing.isNotEmpty()) return navigator.toast(say(R.string.thread_again_without_files, formatConjunctionList(again.missing)))
    val shell = shell
    val entry = graph.outbox.send(
        environmentId, threadId, OutgoingMessage(text = again.text, files = again.files, records = again.records, model = model ?: shell?.modelSelection, plan = shell?.interactionMode == "plan"),
        held = asked.point != null,
    )
    if (model != null) modelChosen(graph.prefs, model)
    val point = asked.point ?: return
    var back: Back? = null
    try {
        back = goBack(point, files)
    } finally {
        withContext(NonCancellable) {
            when (back) {
                Back.Done -> graph.outbox.hold(entry.id, false)
                is Back.No -> graph.outbox.discard(entry.id)
                is Back.Untold, null -> graph.outbox.recall(entry.id)
            }
        }
    }
    if (back is Back.No) navigator.toast(back.why) else if (back is Back.Untold) navigator.toast(back.why)
}

/** Stands below a turn that went wrong. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgainRow(host: ThreadHost, view: () -> FeedView, line: Line.Again, modifier: Modifier) {
    val origin = rememberOrigin(18.dp, 12.dp)
    FlowRow(modifier.fillMaxWidth().menuOrigin(origin).padding(start = 12.dp, end = 12.dp, bottom = 6.dp)) {
        Word(say(R.string.thread_try_again)) { host.triesAgain(view(), line.run)?.let { host.tryAgain(it, null) } }
        Word(say(R.string.thread_try_again_other), color = Vita.colors.muted) { host.triesAgain(view(), line.run)?.let { host.chooseAgain(it, origin) } }
    }
}

private fun ThreadHost.chooseAgain(asked: LastAsked, from: Origin) {
    val page = againPage(asked) ?: return navigator.toast(say(R.string.thread_no_other_model))
    menus.open(Menu(MenuHead(page.name), groups = page.groups()), from)
}
