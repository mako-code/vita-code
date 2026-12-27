package dev.mako.vita.code.review.work

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.text.TextRange
import dev.mako.vita.code.data.AttachmentFiles
import dev.mako.vita.code.data.Draft
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.say
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.replaceReferences
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.LineSelection
import dev.mako.vita.protocol.review.findExcerpt
import dev.mako.vita.protocol.review.relocate
import dev.mako.vita.protocol.review.reviewCommentRecord
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** A comment waiting in a message, and the line it stands under. */
class DraftNote(val id: String, val path: String, val change: FileChange, val line: Int, val label: String, val text: String, /** The lines it is about are not there any more as they were. */ val outdated: Boolean = false)

private fun JsonObject.isNote(section: String) = this["kind"].str() == "review-comment" && this["sectionId"].str() == section

/** Puts lines into the message of a thread, with what the user says about them. False when it is full. */
fun Draft.addNote(selection: LineSelection, comment: String): Boolean {
    text.edit { this.selection = TextRange(length) }
    return mention(reviewCommentRecord(selection, comment, UUID.randomUUID().toString()))
}

/** The comments of this message on one source, each under the line it quotes now. */
fun Draft.notes(section: String, files: List<DiffFile>): List<DraftNote> {
    val byPath = files.groupBy { it.path }
    return liveRecords().filter { it.isNote(section) && !it["text"].str().isNullOrBlank() }.mapNotNull { record ->
        val from = record["startIndex"].long()?.toInt() ?: 0
        val to = record["endIndex"].long()?.toInt() ?: from
        // A file that became a link has two entries. The one that still holds the lines is meant.
        val candidates = byPath[record["filePath"].str()] ?: return@mapNotNull null
        val found = candidates.firstNotNullOfOrNull { file -> findExcerpt(file.lines, record["diff"].str().orEmpty(), from, to - from + 1)?.let { file to it.last } }
        val placed = found
            ?: candidates.firstOrNull { from < it.lines.size }?.let { it to to.coerceAtMost(it.lines.lastIndex) } ?: return@mapNotNull null
        DraftNote(record["contextId"].str().orEmpty(), placed.first.path, placed.first.change, placed.second, record["rangeLabel"].str().orEmpty(), record["text"].str().orEmpty(), outdated = found == null)
    }
}

/**
 * Comments that stand nowhere in [files], since their file left the changes or lost those lines. A file whose lines are
 * still to come says nothing about them.
 */
fun Draft.lostNotes(section: String, files: List<DiffFile>): List<DraftNote> {
    val shown = notes(section, files).mapTo(HashSet()) { it.id }
    val unread = files.filter { it.notice != null }.mapTo(HashSet()) { it.path }
    return liveRecords().filter { it.isNote(section) && !it["text"].str().isNullOrBlank() && it["contextId"].str().orEmpty() !in shown }.mapNotNull { record ->
        val path = record["filePath"].str()?.takeIf { it !in unread } ?: return@mapNotNull null
        DraftNote(record["contextId"].str().orEmpty(), path, FileChange.Modified, -1, record["rangeLabel"].str().orEmpty(), record["text"].str().orEmpty(), outdated = true)
    }
}

/** After the code changed, waiting comments move along with the lines they quote. */
fun Draft.moveNotes(section: String, files: List<DiffFile>) {
    val byPath = files.associateBy { it.path }
    val moved = liveRecords().filter { it.isNote(section) }.mapNotNull { record -> byPath[record["filePath"].str()]?.let { relocate(record, it.lines) } }.associateBy { it["contextId"].str() }
    if (moved.isEmpty()) return
    moved.values.forEach { remember(it) }
    val next = replaceReferences(string) { reference -> moved[reference.id]?.reference() ?: reference.source }
    if (next != string) setText(next)
}

fun Draft.removeNote(id: String) {
    val chip = contextReferences(string).firstOrNull { it.id == id } ?: return
    replace(chip.start, if (string.getOrNull(chip.end) == ' ') chip.end + 1 else chip.end, "")
}

/** Copies picked pictures into the app, so that they are still there when the message is sent. */
suspend fun importPictures(context: Context, files: AttachmentFiles, uris: List<Uri>): List<DraftFile> = withContext(Dispatchers.IO) {
    uris.mapNotNull { uri ->
        runCatching {
            val type = context.contentResolver.getType(uri) ?: "image/jpeg"
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: say(R.string.review_picture)
            val file = files.create(android.webkit.MimeTypeMap.getSingleton().getExtensionFromMimeType(type).orEmpty())
            context.contentResolver.openInputStream(uri)!!.use { input -> file.outputStream().use { input.copyTo(it) } }
            DraftFile(name = name, mimeType = type, sizeBytes = file.length(), file = file.name, image = true, origin = uri.toString())
        }.getOrNull()
    }
}
