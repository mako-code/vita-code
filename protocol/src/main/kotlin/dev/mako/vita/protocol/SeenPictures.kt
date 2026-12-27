package dev.mako.vita.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** What a computer or the web gives a picture out as. */
@Serializable
sealed interface PictureSource {
    @Serializable
    @SerialName("file")
    data class File(val threadId: String, val path: String, val hostOnly: Boolean = false) : PictureSource

    /** A picture inside a tool's result. It stays as long as its thread does, and never changes. */
    @Serializable
    @SerialName("output")
    data class Output(val threadId: String, val itemId: String, val index: Int) : PictureSource

    @Serializable
    @SerialName("attachment")
    data class Sent(val id: String, val name: String, val mimeType: String) : PictureSource

    @Serializable
    @SerialName("web")
    data class Web(val url: String) : PictureSource
}

/** A picture or film an agent made, looked at or showed, with where it did and what it said. */
@Serializable
data class SeenPicture(
    val source: PictureSource,
    val name: String,
    /** The entry of the conversation it stands in. */
    val entry: String,
    val ordinal: Long,
    val at: Long,
    /** Pictures with nothing said between them have the same one. */
    val moment: String,
    val run: String? = null,
    val film: Boolean = false,
    /** The agent put it into an answer. Any other it only looked at. */
    val shown: Boolean = false,
    /** Its tool usually gives a picture. Whether this call did is known once the computer was asked. */
    val guess: Boolean = false,
    val size: MediaSize? = null,
    val said: String? = null,
    /** What the column of a table it stands in is called, such as "Before". */
    val label: String? = null,
) {
    /** The same for the same picture at the same moment. A file that is written again later is another picture. */
    val id: String get() = "$entry $source"
}

private const val LongestSaid = 280
private const val LongestAddress = 2_048

/** Anything smaller is an icon, not something to look at. */
private const val SmallestSide = 160

fun MediaSize.isTiny(): Boolean = maxOf(width, height) < SmallestSide

private val Inputs = Regex("(?:^|[/\\\\])(?:node_modules|\\.git|mipmap[^/\\\\]*|drawable[^/\\\\]*|icons?|favicons?)[/\\\\]|\\.(?:ico|svg)$|(?:^|[/\\\\])(?:favicon|apple-touch-icon|ic_launcher)[^/\\\\]*$", RegexOption.IGNORE_CASE)
private val MayHoldMedia = Regex("!\\[|<img|<video|\\.(?:png|jpe?g|webp|gif|avif|mp4|mov|webm|m4v)\\b", RegexOption.IGNORE_CASE)
private val Screenshot = Regex("screen_?-?shot|screen_?capture", RegexOption.IGNORE_CASE)
private val SentenceEnd = Regex("[.!?。！？](?=\\s|$)|[。！？]")

/** The last words of [text] that can stand by themselves. */
internal fun lastWords(text: String): String? {
    val line = text.trim().replace(Regex("\\s+"), " ").trimEnd(':', ' ')
    if (line.isEmpty()) return null
    if (line.length <= LongestSaid) return line
    val end = SentenceEnd.findAll(line).map { it.range.last + 1 }.lastOrNull { it <= LongestSaid && it > 40 }
    return if (end != null) line.substring(0, end) else line.take(LongestSaid - 1).substringBeforeLast(' ') + "…"
}

private fun mediaKind(path: String): Boolean? {
    val name = pathName(path)
    val type = mediaMimeTypeFromExtension("." + name.substringAfterLast('.', "")) ?: return null
    return type.startsWith("video/")
}

private fun namesAFile(text: String) = text.isBlank() || Regex("[^\\s]+\\.[A-Za-z0-9]{2,5}").matches(text.trim())

private class Found(val source: PictureSource, val name: String, val film: Boolean, val size: MediaSize?, val said: String?, val label: String? = null)

private fun fileSource(url: String, threadId: String, cwd: String?): Pair<PictureSource, String>? = when (val place = classifyImage(url, cwd)) {
    is MdImageSource.Direct -> place.url.takeIf { it.length <= LongestAddress && !it.startsWith("data:", true) }?.let { PictureSource.Web(it) to pathName(percentDecoded(it.substringBefore('#').substringBefore('?'))) }
    is MdImageSource.HostFile -> place.path.replace(Regex(":[0-9]+(?::[0-9]+|-[0-9]+)?$"), "").let { PictureSource.File(threadId, it, place.relative) to pathName(it) }
    MdImageSource.Blocked -> null
}

/** Everything one answer shows, in the order it is read. */
private fun picturesOf(item: TurnItem, text: String, cwd: String?): List<Found> {
    if (!MayHoldMedia.containsMatchIn(text)) return emptyList()
    val found = ArrayList<Found>()
    var before: String? = null
    fun add(url: String, alt: String, film: Boolean, words: String?, label: String?) {
        val (source, name) = fileSource(url, item.threadId, cwd) ?: return
        found += Found(source, name, film, item.mediaSizes?.get(imageSizeKey(url)), alt.takeUnless(::namesAFile)?.let(::lastWords) ?: words, label)
    }
    fun spans(all: List<MdSpan>, words: String?, label: String? = null) = all.forEach { span ->
        val image = span.image
        val link = span.link
        if (image != null) add(image, span.text, mediaKind(image.substringBefore('?')) == true, words, label)
        else if (link != null) parseFileLink(link)?.path?.let { path -> mediaKind(path)?.let { add(link, span.text, it, words, label) } }
    }
    for (block in parseMarkdown(text)) when (block) {
        is MdBlock.Media -> if (block.kind != MdMediaKind.Audio) add(block.url, block.alt, block.kind == MdMediaKind.Video, before, null)
        is MdBlock.Paragraph -> { val words = lastWords(block.plainText); spans(block.text, before ?: words); words?.let { before = it } }
        is MdBlock.Heading -> { spans(block.text, before); lastWords(block.plainText)?.let { before = it } }
        is MdBlock.Table -> block.rows.forEach { row ->
            row.forEachIndexed { at, cell -> spans(cell, before, block.header.getOrNull(at)?.joinToString("") { span -> span.text }?.trim()?.ifEmpty { null }) }
        }
        else -> Unit
    }
    return found
}

/** A tool whose result is a picture. The thread itself does not say so, only that there is a result. */
private fun givesPicture(item: TurnItem): Boolean {
    val tool = item.toolName ?: return false
    if (item.input.obj()?.get("includeImage").let { (it as? JsonPrimitive)?.booleanOrNull } == true) return true
    return Screenshot.containsMatchIn(tool.substringAfterLast("__").substringAfterLast('.'))
}

/**
 * The pictures and films of the loaded part of a conversation, oldest first. The same file is there
 * once, where it was shown or seen last, since its computer only has what it holds now.
 */
fun ThreadState.seenPictures(threadId: String, cwd: String?): List<SeenPicture> {
    val all = ArrayList<SeenPicture>()
    // What the user sent comes back when the agent opens it. That is the user's picture, not the agent's.
    val sent = rows.flatMap { row -> if (row.item.type == "user_message") row.item.attachments.map { it.id } else emptyList() }
    var words: String? = null
    var moment = ""
    // Looked at before the agent said anything, these get its next words.
    var waiting = 0
    for (row in rows) {
        val item = row.item
        if (row.sourceThreadId != threadId && row.visibility != "local") continue
        val at = item.completedAt ?: item.updatedAt
        fun add(found: Found, shown: Boolean, guess: Boolean = false) {
            all += SeenPicture(found.source, found.name, row.sourceItemId, item.ordinal, at, moment, item.runId, found.film, shown, guess, found.size, found.said, found.label)
        }
        when (item.type) {
            "user_message" -> { words = null; moment = item.id; waiting = all.size }
            "assistant_message" -> {
                val text = item.text.orEmpty()
                if (text.isBlank() && item.attachments.isEmpty()) continue
                moment = item.id
                val last = lastWords(text.split("\n\n").lastOrNull { it.isNotBlank() && "](" !in it && "```" !in it && "|" !in it }.orEmpty())
                if (words == null) for (at in waiting until all.size) if (all[at].said == null) all[at] = all[at].copy(said = lastWords(text.trimStart().substringBefore("\n\n").takeIf { "](" !in it }.orEmpty()))
                words = last ?: words
                waiting = all.size
                item.attachments.filter { it.mimeType.startsWith("image/") || it.mimeType.startsWith("video/") }.forEach {
                    add(Found(PictureSource.Sent(it.id, it.name, it.mimeType), it.name, it.mimeType.startsWith("video/"), null, last), shown = true)
                }
                if (!item.streaming) picturesOf(item, text, cwd).forEach { add(it, shown = true) }
            }
            "dynamic_tool" -> {
                if (item.status != "completed") continue
                val path = viewedImagePreviewPath(item.viewedImagePath)
                if (path != null) {
                    if (item.viewedImageDimensions?.isTiny() == true || Inputs.containsMatchIn(path) || sent.any { it in path }) continue
                    val file = resolveViewedImageAsset(path, item.threadId, cwd) ?: continue
                    add(Found(PictureSource.File(item.threadId, file.path), file.alt, false, item.viewedImageDimensions, words), shown = false)
                } else if (!item.outputOmitted) {
                    turnItemOutputImages(item).forEach { add(Found(PictureSource.Output(it.threadId, it.itemId, it.index), "", false, null, words), shown = false) }
                } else if (givesPicture(item)) {
                    add(Found(PictureSource.Output(item.threadId, item.id, 0), "", false, null, words), shown = false, guess = true)
                }
            }
        }
    }
    return all.once()
}

private val PictureSource.same: Any get() = if (this is PictureSource.File) path else this

/** An answer that shows a file says more about it than the look the agent took at it on the way. */
private fun List<SeenPicture>.once(): List<SeenPicture> {
    val kept = LinkedHashMap<Any, SeenPicture>()
    for (picture in this) {
        val before = kept[picture.source.same]
        if (before != null && before.shown && !picture.shown && before.run == picture.run) continue
        kept.remove(picture.source.same)
        kept[picture.source.same] = if (picture.size == null && before?.size != null && before.run == picture.run) picture.copy(size = before.size) else picture
    }
    return kept.values.toList()
}

/**
 * [before] brought up to what [state] says. What the state has not loaded, such as older turns and long
 * folds, stays as it was known.
 */
fun mergePictures(before: List<SeenPicture>, state: ThreadState, threadId: String, cwd: String?): List<SeenPicture> {
    val now = state.seenPictures(threadId, cwd)
    if (before.isEmpty()) return now
    val own = state.rows.filter { it.visibility == "local" || it.sourceThreadId == threadId }
    val first = own.minOfOrNull { it.item.ordinal } ?: return before
    val folds = own.mapNotNull { row -> row.item.deferredWork?.let { row.item.ordinal..it.lastOrdinal } }
    val known = before.associateBy { it.id }
    fun unread(ordinal: Long) = state.partial && (ordinal < first || state.gaps.any { ordinal > it.afterOrdinal && ordinal < it.ordinal }) || folds.any { ordinal in it }
    val here = now.mapTo(HashSet()) { it.entry }
    val kept = before.filter { it.entry !in here && unread(it.ordinal) }
    // The state never says what the computer answered about a picture.
    return (kept + now.map { one -> known[one.id]?.let { one.copy(size = one.size ?: it.size, guess = one.guess && it.guess) } ?: one }).sortedBy { it.ordinal }.once()
}

private val UserFiles = Regex("[/\\\\]attachments[/\\\\]")
private const val Tellable = 3

/**
 * The pictures of the turn [run] that can stand for it where only one can, the best first: what its answer showed last,
 * and with none shown the last one a tool of the agent took. What it only opened may be anybody's, so that does not
 * count, nor does anything on the web or what the user had sent.
 */
fun ThreadState.picturesToTell(threadId: String, cwd: String?, run: String): List<SeenPicture> {
    val own = seenPictures(threadId, cwd).filter { one ->
        val from = one.source
        one.run == run && one.size?.isTiny() != true && from !is PictureSource.Web && !(from is PictureSource.File && UserFiles.containsMatchIn(from.path))
    }
    return own.filter { it.shown }.ifEmpty { own.filter { it.source is PictureSource.Output } }.asReversed().take(Tellable)
}
