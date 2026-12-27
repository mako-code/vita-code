package dev.mako.vita.protocol.review

import java.security.MessageDigest
import kotlinx.serialization.Serializable

/** What became of a file's change since somebody read it. */
enum class SinceRead {
    Same, Changed,

    /** Its lines are still on their way, and only they can tell. */
    Unsure,
}

/**
 * Names the change of a file as it was at some moment. [server] is the computer's own print. It is there before the lines
 * are, but it is another one too once the same change was staged or committed. [content] is made of the lines themselves.
 * So the change is the same as long as one of the two is.
 */
@Serializable
data class ChangePrint(val server: String? = null, val content: String? = null) {
    fun since(now: ChangePrint, loading: Boolean): SinceRead = when {
        server != null && server == now.server || content != null && content == now.content -> SinceRead.Same
        // It was read before anything was known of it.
        server == null && content == null -> SinceRead.Same
        loading && content != null -> SinceRead.Unsure
        else -> SinceRead.Changed
    }

    /** The same change as [now] has it, with what only this knows. */
    fun renewed(now: ChangePrint) = ChangePrint(now.server ?: server, now.content ?: content)
}

/** The prints of [files] by path. [version] names the whole they belong to, and stands in for what nothing else is known of. */
fun changePrints(files: Collection<DiffFile>, source: WorkSource?, version: String): Map<String, ChangePrint> {
    val told = source?.files.orEmpty().groupBy { it.path }
    // A file that became a link has two entries under one path.
    return files.groupBy { it.path }.mapValues { (path, entries) ->
        val content = joined(entries.map { it.contentPrint() })
        val server = told[path]?.let { stats -> joined(stats.map { it.fingerprint }) }
        ChangePrint(server ?: if (content == null && entries.none { it.notice == FileNotice.Loading }) print { add(version) } else null, content)
    }
}

/** Made of the lines of a change, wherever in the file they stand. Null when not all of them are known. */
fun DiffFile.contentPrint(): String? {
    if (binary || notice != null || lines.isEmpty() && isNonText(path)) return null
    return print {
        add(change.wire)
        add(previousPath.orEmpty())
        add("$noNewlineOld $noNewlineNew")
        for (line in lines) {
            update(line.change.marker.code.toByte())
            add(line.text)
        }
    }
}

private fun joined(prints: List<String?>): String? = if (null in prints) null else print { prints.forEach { add(it!!) } }

private fun print(write: MessageDigest.() -> Unit): String = MessageDigest.getInstance("SHA-256").apply(write).digest().take(12).joinToString("") { "%02x".format(it) }

private fun MessageDigest.add(text: String) {
    update(text.toByteArray())
    update(0)
}
