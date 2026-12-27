package dev.mako.vita.code.review.file

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.error
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.attempt
import dev.mako.vita.code.review.bytes
import dev.mako.vita.code.review.connection
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.may
import dev.mako.vita.code.review.online
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

private const val MostBytes = 50L * 1024 * 1024
private const val PictureBytes = 10L * 1024 * 1024
private val pictures = setOf("image/png", "image/jpeg", "image/gif", "image/webp")

/** The most a computer takes for one file, or null when it takes none. */
@Composable
internal fun EnvironmentConnection?.fileLimit(): Long? {
    val known by (this ?: return null).descriptor.collectAsStateWithLifecycle()
    val told = known ?: return null
    if (!told.has("attachmentUploads")) return null
    return told.capability("fileAttachments").obj()?.get("maxUploadBytes").long()?.coerceAtMost(MostBytes)
}

/** Copies a file into a message, as if it had been picked on the phone. [write] fills the copy. */
internal suspend fun addToDraft(graph: Graph, draft: Draft, limit: Long, name: String, mimeType: String? = null, write: suspend (File) -> Unit) {
    val copy = graph.drafts.files.create(name.substringAfterLast('.', ""))
    try {
        write(copy)
        if (copy.length() > limit) error(say(R.string.review_too_large_to_send, name, bytes(limit)))
        // The message may have been sent while the file was on its way. Then it goes into the next one.
        if (!graph.drafts.open(draft.key).attachCopy(copy, name, mimeOf(name, mimeType))) error(say(R.string.review_no_room))
    } catch (failure: Throwable) {
        copy.delete()
        throw failure
    }
}

internal fun Draft.attachCopy(copy: File, name: String, mimeType: String): Boolean =
    attach(listOf(DraftFile(name = name, mimeType = mimeType, sizeBytes = copy.length(), file = copy.name, image = mimeType in pictures && copy.length() <= PictureBytes))) == 0

/**
 * Gets a file from its computer into the message, onto the phone or into another app. What can't be done now is null.
 * It goes on when the page is left, and what became of it is said wherever the user is by then.
 */
internal class FileReach(val add: ((String) -> Unit)? = null, val save: ((String) -> Unit)? = null, val share: ((String) -> Unit)? = null)

@Composable
internal fun rememberFileReach(environmentId: String, cwd: String, threadId: String?): FileReach {
    val graph = LocalGraph.current
    val navigator = LocalNavigator.current
    val context = LocalContext.current
    val machine = connection(environmentId)
    val limit = machine.fileLimit()
    if (!machine.online() || !machine.may(Scope.FilesystemRead)) return remember { FileReach() }
    return remember(environmentId, cwd, threadId, limit) {
        fun asset(path: String) = workspaceAsset(environmentId, cwd, path, threadId, download = true)
        fun name(path: String) = path.substringAfterLast('/')
        FileReach(
            add = if (threadId == null || limit == null) null else ({ path ->
                graph.scope.launch(Dispatchers.Main) {
                    val problem = attempt { addToDraft(graph, graph.drafts.open(Drafts.thread(environmentId, threadId)), limit, name(path)) { downloadTo(graph.environments.http, graph.assets.url(asset(path), renew = true).url, it) } }
                    navigator.toast(problem ?: say(R.string.review_added))
                }
            }),
            save = { path -> graph.scope.launch(Dispatchers.Main) { navigator.toast(attempt { saveAsset(context, graph, asset(path), name(path)) } ?: say(R.string.review_saved)) } },
            share = { path ->
                graph.scope.launch(Dispatchers.Main) {
                    attempt {
                        context.sendOutside(name(path), mimeOf(name(path)), share = true) { copy ->
                            downloadTo(graph.environments.http, graph.assets.url(asset(path), renew = true).url, copy)
                        }
                    }?.let { navigator.toast(it) }
                }
            },
        )
    }
}
