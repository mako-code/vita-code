package dev.mako.vita.code.data

import android.content.Context
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.ThreadState
import java.io.File
import okio.ByteString.Companion.encodeUtf8

/**
 * Where this phone keeps what it knows of the pictures agents made: which there are, for as long as the
 * computer is added, and small copies of those that were seen. Nothing here is in Android's own gallery.
 */
object PictureFiles {
    /** The computer names itself, so its folder has a name that no other can have too. */
    private fun of(id: String) = id.encodeUtf8().sha256().substring(0, 16).hex()

    fun known(context: Context, environmentId: String): File = File(File(context.filesDir, "seen-pictures"), of(environmentId))

    /** The small copies of all computers. Android may take them when space runs low. */
    fun copies(context: Context): File = File(context.cacheDir, "picture-copies")

    fun copies(context: Context, environmentId: String): File = File(copies(context), of(environmentId))

    /** A truncated RIFF header cannot contain a WebP thumbnail. The decoder checks the rest. */
    fun hasHeader(file: File): Boolean = file.length() >= 12L

    /** A notification may load the first thumbnail before there is an index for this chat. */
    fun copy(context: Context, key: ThreadKey, pictureId: String): File {
        val name = of("${key.environmentId} $pictureId") + ".webp"
        return File(File(copies(context, key.environmentId), of(key.threadId)), name)
    }

    internal fun forget(context: Context, key: ThreadKey, pictures: List<SeenPicture>) {
        val folder = copies(context, key.environmentId)
        File(folder, of(key.threadId)).deleteRecursively()
        // Previous releases saved all of a computer's thumbnails in one folder.
        if (folder.exists()) pictures.distinctBy { it.id }.forEach {
            File(folder, of("${key.environmentId} ${it.id}") + ".webp").delete()
        }
    }

    /** Takes files away, so call it off the main thread. */
    fun forget(context: Context, environmentId: String) {
        known(context, environmentId).deleteRecursively()
        copies(context, environmentId).deleteRecursively()
    }
}

/** Older computers and offline sessions may have no list of grants. An explicit restriction wins. */
fun Set<String>?.canReadChats(): Boolean = this == null || Scope.OrchestrationRead.wire in this

/**
 * The recent part of a thread, fetched once and not followed, and kept for reading offline. Null when it
 * can't be had now, or while the thread is open, since whoever has it open knows more.
 */
suspend fun ThreadCache.fetch(connection: EnvironmentConnection, threadId: String): ThreadState? {
    val read = ThreadRead(connection, threadId)
    fun allowed() = read.current() && connection.scopes.value.canReadChats()
    if (!allowed() || isOpen(connection.id, threadId)) return null
    val page = try {
        latestPage(connection, threadId)
    } catch (_: HttpStatusException) {
        null
    }
    return page?.takeIf { allowed() }?.also { if (!isOpen(connection.id, threadId)) save(read, it) }
}
