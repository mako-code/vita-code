package dev.mako.vita.code.live

import android.content.Context
import android.webkit.MimeTypeMap
import dev.mako.vita.code.data.Gallery
import dev.mako.vita.code.data.fileName
import dev.mako.vita.code.data.sendOutside
import dev.mako.vita.code.ui.Action
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.actions
import dev.mako.vita.protocol.review.Preview
import dev.mako.vita.protocol.review.previewOf
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

internal fun mimeTypeOf(name: String, given: String? = null): String {
    val type = given?.substringBefore(';')?.trim()?.takeIf { '/' in it && it != "application/octet-stream" }
        ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
    // Android takes TypeScript for film.
    return type?.takeUnless { it.startsWith("video/") && previewOf(name, it) == Preview.Text } ?: "application/octet-stream"
}

/** What failed, followed by the reason when there is one. */
internal fun Context.failure(what: String, error: Exception): String =
    error.message?.takeIf { it.isNotBlank() }?.let { getString(R.string.live_failure_and_reason, what, it) } ?: what

/** Asks what to do with a file that is ready to be fetched, and does it. In [saving] it is saved, which may outlast the screen. */
internal fun Navigator.offerFile(context: Context, scope: CoroutineScope, given: String, mimeType: String, detail: String?, saving: CoroutineScope = scope, source: String? = null, fetch: suspend (OutputStream) -> Unit) {
    // The page or the computer chose the name. What is shown is what will be written.
    val name = fileName(given)
    fun CoroutineScope.attempt(block: suspend () -> Unit) = launch {
        try {
            block()
        } catch (error: IOException) {
            toast(context.failure(context.getString(R.string.live_cannot_save, name), error))
        }
    }
    actions(
        name,
        listOf(
            Action(context.getString(R.string.live_save_to_phone), LiveIcons.Release, listOfNotNull(detail, Gallery.place(mimeType)).joinToString(" · ")) {
                saving.attempt {
                    Gallery.save(context, name, mimeType, fetch)
                    toast(context.getString(R.string.live_saved_to, Gallery.place(mimeType)))
                }
            },
            Action(context.getString(R.string.live_share), Icons.Share) {
                scope.attempt {
                    context.sendOutside(given, mimeType, share = true, address = source) { file -> file.outputStream().use { fetch(it) } }
                }
            },
        ),
    )
}
