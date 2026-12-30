package dev.mako.vita.code.thread

import android.content.ActivityNotFoundException
import android.net.Uri
import dev.mako.vita.code.composer.importShared
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Gallery
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.fileIn
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.menu.Copying
import dev.mako.vita.code.ui.menu.FileActs
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.fileMenu
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.readResponse
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/** Icons only pictures, sounds and pages need, on the same 24-unit grid as [Icons]. */
internal object MediaIcons {
    const val Play = Icons.Play
    const val Pause = Icons.Pause
    const val Save = Icons.Save
    const val Expand = Icons.Expand
}

private const val KeepSharedMs = 24 * 60 * 60_000L

/** A fresh place for one file that is on its way to somewhere else. Older ones go. */
private fun Graph.outgoing(name: String): File {
    val root = File(context.cacheDir, "thread-files")
    root.listFiles().orEmpty().filter { System.currentTimeMillis() - it.lastModified() > KeepSharedMs }.forEach { it.deleteRecursively() }
    val folder = File(root, UUID.randomUUID().toString()).also { it.mkdirs() }
    return fileIn(folder, name)
}

/** Copies a file to this phone. A signed address that fails is signed again once. Half a file is not kept. */
internal suspend fun Graph.fetch(target: MediaTarget): File = withContext(Dispatchers.IO) {
    val copy = outgoing(target.name)
    try {
        fetchInto(target, copy)
        copy
    } catch (error: Throwable) {
        copy.parentFile?.deleteRecursively()
        throw error
    }
}

private suspend fun Graph.fetchInto(target: MediaTarget, copy: File) {
    val url = target.url
    when {
        target.file != null -> target.file.copyTo(copy, overwrite = true)
        target.asset != null -> try {
            download(assets.url(target.asset).url, copy)
        } catch (_: IOException) {
            download(assets.url(target.asset, renew = true).url, copy)
        }
        url != null && url.startsWith("data:", ignoreCase = true) -> copy.writeBytes(dataBytes(url) ?: throw IOException(say(R.string.thread_the_picture_cant_be_read)))
        url != null -> download(url, copy)
        else -> throw IOException(say(R.string.thread_there_is_no_file))
    }
}

internal fun dataBytes(url: String): ByteArray? {
    val comma = url.indexOf(',').takeIf { it > 0 } ?: return null
    val body = url.substring(comma + 1)
    if (!url.substring(0, comma).trimEnd().endsWith(";base64", ignoreCase = true)) return percentBytes(body)
    return try {
        java.util.Base64.getMimeDecoder().decode(percentBytes(body.substringBefore('#')))
    } catch (_: IllegalArgumentException) {
        null
    }
}

private suspend fun Graph.download(url: String, into: File) {
    // Machines never redirect, but pictures on the web often do.
    val http = environments.http.newBuilder().followRedirects(true).build()
    http.newCall(Request.Builder().url(url).build()).readResponse { response ->
        if (!response.isSuccessful) throw IOException(if (response.code == 404 || response.code == 410) say(R.string.thread_the_file_is_no_longer_there) else say(R.string.thread_the_file_could_not_be_loaded, response.code))
        into.outputStream().use { out ->
            val input = response.body.byteStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                out.write(buffer, 0, count)
            }
        }
    }
}

/** Does something with a file, and says in words how it went. In the [scope] of the app it goes on when the page is left before the file is there. */
private fun ThreadHost.withFile(failure: String, scope: CoroutineScope = graph.scope, parts: HostParts = mediaParts, block: suspend () -> String?) = scope.launch(Dispatchers.Main.immediate) {
    val said = try {
        block()
    } catch (error: CancellationException) {
        throw error
    } catch (error: RpcException) {
        "$failure ${error.message.orEmpty()}".trim()
    } catch (_: dev.mako.vita.protocol.SocketClosedException) {
        "$failure ${say(R.string.thread_isnt_connected, machine)}"
    } catch (_: ActivityNotFoundException) {
        "$failure ${say(R.string.thread_no_app_on_this_phone_takes)}"
    } catch (error: Exception) {
        "$failure ${error.message.orEmpty()}".trim()
    }
    if (said != null) parts.navigator.toast(said)
}

internal fun ThreadHost.save(target: MediaTarget) = withFile(say(R.string.thread_not_saved)) {
    val copy = graph.fetch(target)
    try {
        Gallery.save(graph.context, target.name, target.mimeType) { out -> copy.inputStream().use { it.copyTo(out) } }
        say(R.string.thread_saved_to, Gallery.place(target.mimeType))
    } finally {
        copy.delete()
    }
}

internal fun ThreadHost.share(target: MediaTarget) = withFile(say(R.string.thread_not_shared), mediaParts.scope) {
    val source = if (target.disposition == null) target.url else {
        val url = target.url?.takeUnless { it.startsWith("data:", true) }
        "${url.orEmpty()}#${target.disposition}"
    }
    graph.context.sendOutside(target.name, target.mimeType, share = true, address = source) { graph.fetchInto(target, it) }
    null
}

internal fun ThreadHost.addToChat(target: MediaTarget) = withFile(say(R.string.thread_not_added)) {
    val copy = graph.fetch(target)
    try {
        val draft = graph.drafts.open(Drafts.thread(environmentId, threadId))
        importShared(graph, draft, environmentId, listOf(Uri.fromFile(copy))) ?: say(R.string.thread_added_to_your_message)
    } finally {
        copy.delete()
    }
}

/** Everything that can be done with a file of this conversation. [target] is null for one that can't be fetched, such as a folder. */
internal fun ThreadHost.mediaMenu(head: MenuHead, target: MediaTarget?, changes: (() -> Unit)? = null, copies: List<Copying> = emptyList()): Menu = fileMenu(
    head,
    FileActs(
        add = target?.takeIf { may(Scope.OrchestrationOperate) }?.let { { addToChat(it) } }, save = target?.let { { save(it) } }, share = target?.let { { share(it) } },
        changes = changes, copies = copies,
    ),
)

/** What a picture, a video, a sound or a file offers when it is held. It grows out of the thing itself. */
internal fun ThreadHost.openMediaMenu(target: MediaTarget, from: Origin? = null, over: Menus = menus, sizeBytes: Long? = null) =
    over.open(mediaMenu(MenuHead(target.name, listOfNotNull(fileTypeText(target.name, target.mimeType), sizeBytes?.takeIf { it > 0 }?.let(::sizeText)).joinToString(" · ")), target), from)
