package dev.mako.vita.code.review.file

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Each viewer owns a distinct file, including two copies of the same path on different computers.
 * Release it on dismissal, on cancellation in the middle of a download and on parse failure. */
internal suspend fun <T> withPreviewFile(cache: File, extension: String, use: suspend (File) -> T): T {
    var owned: File? = null
    try {
        val file = withContext(Dispatchers.IO) {
            val folder = File(cache, "review-files")
            folder.mkdirs()
            removeOldPreviews(folder)
            val suffix = extension.takeIf { it.length in 1..12 && it.all(Char::isLetterOrDigit) } ?: "bin"
            // Publish ownership on the worker. Cancellation can discard the result on return to Main.
            File.createTempFile("preview-", ".$suffix", folder).also { owned = it }
        }
        return use(file)
    } finally {
        owned?.let { withContext(NonCancellable + Dispatchers.IO) { it.delete() } }
    }
}

/** A killed process cannot run finally. Only clean this app's preview directory, once per process,
 * before creating *any* new previews. Originals, exports and draft files live elsewhere. */
private val cleaned = mutableSetOf<File>()

@Synchronized
private fun removeOldPreviews(folder: File) {
    if (!cleaned.add(folder)) return
    folder.listFiles()?.forEach { old -> if (old.isFile) old.delete() }
}
