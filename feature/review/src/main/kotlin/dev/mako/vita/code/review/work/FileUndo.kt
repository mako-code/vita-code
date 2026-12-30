package dev.mako.vita.code.review.work

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.menu.FileUndoing
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.fileRevision
import dev.mako.vita.protocol.review.undoable
import dev.mako.vita.protocol.review.withoutChange
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** A file before and after something was undone in it, for taking that back. */
internal class UndoneFile(val folder: String, val path: String, val before: String, val after: String)

/** Writes [next] over [now], and over nothing else: a computer that finds other words in the file leaves them. */
private suspend fun EnvironmentConnection.overwrite(folder: String, path: String, now: String, next: String) {
    call("projects.writeFile", buildJsonObject {
        put("cwd", folder)
        put("relativePath", path)
        put("contents", next)
        putJsonArray("ifRevisions") { add(fileRevision(now)) }
    })
}

private suspend fun EnvironmentConnection.wholeFile(folder: String, path: String): String? =
    call("projects.readFile", buildJsonObject { put("cwd", folder); put("relativePath", path) }).obj()
        ?.takeIf { it["truncated"].bool() != true && it["readOnly"].bool() != true && it["exists"].bool() != false }?.get("contents").str()

/** Takes the change that [file] shows out of the file on the computer. Null when only somebody who knows the code can. */
internal suspend fun EnvironmentConnection.undo(folder: String, file: DiffFile): UndoneFile? {
    if (!file.undoable) return null
    val now = wholeFile(folder, file.path) ?: return null
    val next = withoutChange(file, now)?.takeIf { it != now } ?: return null
    overwrite(folder, file.path, now, next)
    return UndoneFile(folder, file.path, now, next)
}

internal suspend fun EnvironmentConnection.putBack(undone: UndoneFile) = overwrite(undone.folder, undone.path, undone.after, undone.before)

/** Asks for it in the message of the thread, after what is written there. The user sends it. */
internal fun Draft.askToUndo(path: String, from: String) {
    val words = say(R.string.review_undo_request, path, from)
    setText(if (string.isBlank()) words else string.trimEnd() + "\n\n" + words)
}

/**
 * What a file's menu can take back, or null where nothing may be. It goes on when the page is left, and says how it went
 * wherever the user is by then.
 */
@Composable
internal fun rememberFileUndo(model: WorkModel): ((DiffFile) -> FileUndoing)? {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val machine = connection(model.environmentId)
    val operates = machine.may(Scope.OrchestrationOperate)
    val writes = machine.may(Scope.FilesystemWrite) && machine.may(Scope.FilesystemRead)
    if (machine == null || !machine.online() || !operates && !writes) return null
    return remember(model, machine, operates, writes) {
        { file ->
            fun ask() {
                val key = Drafts.thread(model.environmentId, model.threadId)
                graph.drafts.open(key).askToUndo(file.path, model.sourceName)
                navigator.open(Route.Thread(model.environmentId, model.threadId))
            }
            FileUndoing(
                run = if (!writes || !file.undoable) null else ({
                    val folder = model.cwd
                    if (folder != null) graph.scope.launch {
                        var undone: UndoneFile? = null
                        val failed = attempt { undone = model.wholeChange(file)?.let { machine.undo(folder, it) } }
                        val done = undone
                        if (done != null) model.wrote()
                        when {
                            failed != null -> navigator.toast(failed)
                            done != null -> navigator.toast(say(R.string.review_undone, file.path.substringAfterLast('/')), say(R.string.review_put_back)) {
                                graph.scope.launch { attempt { machine.putBack(done); model.wrote() }?.let { navigator.toast(it) } }
                            }
                            operates -> navigator.toast(say(R.string.review_undo_moved), say(R.string.review_ask_agent)) { ask() }
                            else -> navigator.toast(say(R.string.review_undo_moved))
                        }
                    }
                }),
                ask = if (operates) ({ ask() }) else null,
            )
        }
    }
}
