package dev.mako.vita.code.data

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import dev.mako.vita.protocol.LiveWords
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps files on this phone where its other apps look for them. */
object Gallery {
    const val Folder = "Vita Code"

    /** Where a file of this kind ends up, as a person would look for it. */
    fun place(mimeType: String): String = when {
        mimeType.startsWith("image/") -> "${Environment.DIRECTORY_PICTURES}/$Folder"
        mimeType.startsWith("video/") -> "${Environment.DIRECTORY_MOVIES}/$Folder"
        else -> "${Environment.DIRECTORY_DOWNLOADS}/$Folder"
    }

    /** Saves what [write] writes. Nothing shows up anywhere until it is complete. */
    suspend fun save(context: Context, name: String, mimeType: String, write: suspend (OutputStream) -> Unit): Uri = withContext(Dispatchers.IO) {
        val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
        val collection = when {
            mimeType.startsWith("image/") -> MediaStore.Images.Media.getContentUri(volume)
            mimeType.startsWith("video/") -> MediaStore.Video.Media.getContentUri(volume)
            else -> MediaStore.Downloads.getContentUri(volume)
        }
        val resolver = context.contentResolver
        val file = resolver.insert(collection, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, fileName(name))
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, place(mimeType))
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }) ?: throw IOException(LiveWords.current.noRoom())
        try {
            (resolver.openOutputStream(file) ?: throw IOException(LiveWords.current.cannotWrite())).use { write(it) }
            resolver.update(file, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            file
        } catch (error: Throwable) {
            resolver.delete(file, null, null)
            throw error
        }
    }
}
