package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject

/** What decides how a sent message is shown. */
interface UserMessageSource {
    val role: String
    val text: String
    val id: String? get() = null
    val createdBy: String? get() = null
    val creationSource: String? get() = null
    val scheduledTaskId: String? get() = null
    val context: JsonObject? get() = null
    val inputIntent: String? get() = null
}

enum class MessageAttribution { Automation, Agent, Server, Guest }

data class UserMessagePresentation(
    val text: String,
    /** Null for the user's own words. */
    val attribution: MessageAttribution? = null,
    val scheduledTaskId: String? = null,
    /** Set for a guest's message. */
    val guestName: String? = null,
)

data class UserMessageGrouping(val groupedWithPrevious: Boolean, val groupedWithNext: Boolean, val continuesSteer: Boolean)

/** The working row while the server compacts by itself, by the item's `idleCompaction`. */
fun idleCompactingLabel(reason: String): String =
    if (reason == "beforeCacheExpires") threadWords.compactingBeforeExpiry() else threadWords.compactingSoon()

/** Leads the token counts of such a compaction, in place of "Summarized". */
fun idleCompactionTitle(reason: String): String = when (reason) {
    "beforeCacheExpires" -> threadWords.compactedBeforeExpiry()
    "onReturn" -> threadWords.compactedBeforeSending()
    else -> threadWords.compacted()
}

/** Why a run stopped. The server's fixed reasons and an agent's own words are shown alike. */
fun runStopReasonLabel(reason: String): String = reason

private const val LegacyAutomationStart = "[Triggered by schedule task: "
private val LegacyAutomationPrefix = Regex("\\[Triggered by schedule task: [^\\r\\n]+\\]\\r?\\n\\r?\\n")
private val LegacyAutomationMessageId = Regex("scheduled-task-message:($ToolAnyChar+):[0-9]+:(?:scheduled|manual)")
private val UltrathinkPrefix = Regex("Ultrathink:[$ToolSpace]*", RegexOption.IGNORE_CASE)

/** The agent needs words to start a turn, so a message of files alone carries this prompt. */
private fun isAttachmentOnlyPrompt(text: String): Boolean =
    text.length <= AttachmentOnlyPrompt.length + 64 && text.endsWith(AttachmentOnlyPrompt) &&
        text.substring(UltrathinkPrefix.matchAt(text, 0)?.value?.length ?: 0) == AttachmentOnlyPrompt

fun resolveUserMessagePresentation(message: UserMessageSource): UserMessagePresentation {
    if (message.role != "user") return UserMessagePresentation(message.text)
    // The stored text names the guest for the agent; people see the guest's own words.
    message.context?.get("guest").obj()?.let { guest ->
        return UserMessagePresentation(guest["text"].str().orEmpty(), MessageAttribution.Guest, guestName = guest["name"].str())
    }
    message.scheduledTaskId?.let { return UserMessagePresentation(message.text, MessageAttribution.Automation, it) }
    // This is asked of every message with every word an agent writes, and a pattern costs what the message is long.
    val legacyPrefix = if (message.text.startsWith(LegacyAutomationStart)) LegacyAutomationPrefix.matchAt(message.text, 0) else null
    if (legacyPrefix != null) {
        val taskId = message.id?.let { LegacyAutomationMessageId.matchEntire(it) }?.groupValues?.get(1)
        if (taskId != null || message.createdBy == "agent") {
            return UserMessagePresentation(message.text.substring(legacyPrefix.value.length), MessageAttribution.Automation, taskId)
        }
    }
    return UserMessagePresentation(
        if (isAttachmentOnlyPrompt(message.text)) "" else message.text,
        when {
            message.createdBy != "agent" -> null
            message.creationSource == "server" -> MessageAttribution.Server
            else -> MessageAttribution.Agent
        },
    )
}

fun resolveUserMessageGrouping(message: UserMessageSource?, previous: UserMessageSource?, next: UserMessageSource?): UserMessageGrouping {
    fun own(value: UserMessageSource?) = value?.role == "user" && resolveUserMessagePresentation(value).attribution == null
    fun steer(value: UserMessageSource?) = value?.inputIntent == "steer" || value?.inputIntent == "promoted_queued_to_steer"
    val mine = own(message)
    val withPrevious = mine && own(previous)
    return UserMessageGrouping(withPrevious, mine && own(next), withPrevious && steer(message) && steer(previous))
}

private val GenericMimeTypes =
    setOf("application/octet-stream", "binary/octet-stream", "application/unknown", "video/mp2t", "video/vnd.dlna.mpeg-tts")
private val SentImageTypes = setOf("image/gif", "image/jpeg", "image/png", "image/webp")
private val SentImageExtensions = setOf("gif", "jfif", "jpeg", "jpg", "png", "webp")
private val AudioExtensions = setOf("mp3", "wav", "ogg", "oga", "flac", "aac", "m4a", "opus", "aiff", "webm-audio", "weba")

/** A file shown as a card, as opposed to a picture, a clip or a recording. */
private fun isPlainFile(file: Attachment): Boolean {
    if (file.type != "file") return false
    val mime = file.mimeType.substringBefore(';').toolTrim().lowercase()
    val extension = file.name.substringAfterLast('.', "").lowercase()
    if (mime == "image/jpg" || mime in SentImageTypes) return false
    val generic = mime.isEmpty() || mime in GenericMimeTypes
    if (generic) return extension.toolTrim() !in SentImageExtensions && !isVideoExtension(extension) && extension !in AudioExtensions
    if (mime == "text/plain") return extension !in AudioExtensions
    if (mime.startsWith("video/")) return false
    if (!mime.startsWith("audio/")) return true
    val name = file.name.lowercase()
    val module = mime == "audio/x-mod" && name.substring(name.lastIndexOfAny(charArrayOf('/', '\\')) + 1) == "go.mod"
    return module || mime in PlaylistTypes
}

/** Lists of stations and songs. They count as sound and are text, which nothing can play. */
val PlaylistTypes = setOf("audio/x-scpls", "audio/x-ms-asx")

private fun isVideoExtension(extension: String) = mediaMimeTypeFromExtension(".$extension")?.startsWith("video/") == true

private fun records(context: JsonObject?): List<JsonObject> = context?.get("records").arr().orEmpty().mapNotNull { it.obj() }

/** The files of a message that holds nothing else, shown as cards without a bubble. Null for any other message. */
fun resolveUserMessageFileCards(text: String, attachments: List<Attachment>, context: JsonObject?): List<Attachment>? {
    if (attachments.isEmpty() || !attachments.all(::isPlainFile)) return null
    val fileIds = attachments.mapTo(HashSet()) { it.id }
    val records = records(context)
    val remaining = replaceReferences(text) { reference ->
        val record = records.find { it["contextId"].str() == reference.id }
        val shown = reference.kind == "file" && record?.get("kind").str() == "file" && record?.get("attachmentId").str() in fileIds
        if (shown) "" else reference.label
    }
    return attachments.takeIf { remaining.toolText() == null }
}

private val RecordedM4a = Regex("recording-[0-9]{13}-([1-9][0-9]{0,8})ms\\.m4a")
private val RecordedWav = Regex("(?:Voice(?: [1-9][0-9]*)?|recording-[0-9]{13})\\.wav")

/** The seconds a voice message lasts, or null when the file is not one. */
fun voiceMessageDuration(name: String, mimeType: String?, sizeBytes: Long): Double? {
    if (name.endsWith(".m4a")) {
        if (sizeBytes <= 0 || (!mimeType.isNullOrEmpty() && mimeType != "audio/mp4")) return null
        return RecordedM4a.matchEntire(name)?.let { it.groupValues[1].toDouble() / 1_000 }
    }
    if ((!mimeType.isNullOrEmpty() && mimeType != "audio/wav") || !RecordedWav.matches(name)) return null
    // A recorder's WAV has a 44-byte header and 32,000 bytes a second.
    return if (sizeBytes <= 44 || sizeBytes % 2 != 0L) null else (sizeBytes - 44) / 32_000.0
}

/** Leaves out the references to recordings, which show as players. */
fun withoutVoiceReferences(text: String, context: JsonObject?, attachments: List<Attachment>): String {
    val ids = records(context).filter { record ->
        val attachmentId = record["attachmentId"].str()
        record["kind"].str() == "file" && attachmentId != null && attachments.any { it.id == attachmentId } &&
            voiceMessageDuration(record["name"].str().orEmpty(), record["mimeType"].str(), record["sizeBytes"].safeInteger() ?: 0) != null
    }.mapNotNullTo(HashSet()) { it["contextId"].str() }
    if (ids.isEmpty()) return text
    val result = StringBuilder()
    var cursor = 0
    for (reference in contextReferences(text)) {
        if (reference.id !in ids) continue
        result.append(text, cursor, reference.start)
        cursor = reference.end
        val afterSpace = result.isEmpty() || result.last() == ' '
        if (text.getOrNull(cursor) == ' ' && afterSpace) cursor++
        if (cursor == text.length && result.isNotEmpty() && result.last() == ' ') result.setLength(result.length - 1)
    }
    return result.append(text, cursor, text.length).toString()
}

/** Lines of a file the user quoted. [start] is where the quote sat in the message's source. */
data class FileQuote(val record: JsonObject, val start: Int)

data class FileQuoteSplit(val text: String, val quotes: List<FileQuote>)

/** Takes the quoted files out of a message, so they show above its words. */
fun splitUserMessageFileQuotes(source: String, context: JsonObject?): FileQuoteSplit {
    val records = records(context)
    if (records.none { it["kind"].str() == "review-comment" }) return FileQuoteSplit(source, emptyList())
    val quotes = ArrayList<FileQuote>()
    val text = StringBuilder()
    var cursor = 0
    for (reference in contextReferences(source)) {
        if (reference.kind != "review-comment") continue
        val record = records.find { it["contextId"].str() == reference.id } ?: continue
        val isQuote = record["kind"].str() == "review-comment" && record["sectionId"].str()?.startsWith("file:") == true &&
            record.present("pullRequest") == null && record["text"].toolText() == null
        if (!isQuote) continue
        quotes += FileQuote(record, reference.start)
        text.append(source, cursor, reference.start)
        cursor = reference.end
        if (source.getOrNull(cursor) == ' ' && (text.isEmpty() || text.last() == ' ')) cursor++
    }
    return FileQuoteSplit(text.append(source, cursor, source.length).toString(), quotes)
}

data class FileQuotePreview(val lines: List<Line>, /** Null when a line is too long to highlight. */ val code: String?) {
    data class Line(val number: Long, val text: String)
}

private val FirstLineLabel = Regex("L([0-9]+)")
private val LineBreak = Regex("\\r?\\n")

/** The first two lines of a quoted file. */
fun fileQuotePreview(record: JsonObject): FileQuotePreview {
    // A selection within an excerpt can have an index that counts from the excerpt's start.
    val labelled = FirstLineLabel.matchAt(record["rangeLabel"].str().orEmpty(), 0)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 }
    val first = labelled ?: ((record["startIndex"].safeInteger() ?: 0) + 1)
    val lines = record["diff"].str().orEmpty().split(LineBreak, 3).take(2).mapIndexed { index, line -> FileQuotePreview.Line(first + index, line) }
    return FileQuotePreview(lines, if (lines.any { it.text.length > 1_000 }) null else lines.joinToString("\n") { it.text })
}

// Entries that prepare a workspace, and replies that were taken back

private const val WorkspacePreparationInput = "Preparing workspace"
private const val WorkspacePreparationFailed = "workspace_preparation_failed"

private fun TurnItem.preparationFailed(): Boolean = type == "error" && failure.obj()?.get("code").str() == WorkspacePreparationFailed

fun turnItemIsWorkspacePreparation(item: TurnItem): Boolean =
    (item.type == "command_execution" && item.input.str() == WorkspacePreparationInput) ||
        (item.status == "cancelled" &&
            (item.type == "run_interrupt_request" || item.type == "run_interrupt_result" || item.preparationFailed()))

/** A reply the provider withdrew after a retry replaced it. It has nothing to show. */
fun turnItemIsWithdrawnReply(item: TurnItem): Boolean =
    item.type == "assistant_message" && item.status == "cancelled" && item.text.isNullOrEmpty() && item.attachments.isEmpty()

/** Runs whose workspace could not be prepared and can be tried again. */
fun workspacePreparationRetryRunIds(runs: List<Run>, items: List<TurnItem>): Set<String> {
    val stopped = HashMap<String, String>()
    for (run in runs) {
        val preparation = run.workspacePreparation ?: continue
        val interrupted = run.status == "interrupted" && run.startedAt == null && preparation["type"].str() == "worktree"
        if (run.status == "failed" || interrupted) stopped[run.id] = run.status
    }
    if (stopped.isEmpty()) return emptySet()
    return items.mapNotNullTo(LinkedHashSet()) { item ->
        val retryable = when (stopped[item.runId]) {
            "failed" -> item.status == "failed" && item.preparationFailed()
            "interrupted" -> item.type == "command_execution" && item.status == "interrupted" && item.input.str() == WorkspacePreparationInput
            else -> false
        }
        item.runId.takeIf { retryable }
    }
}

/** What became of a message, for the label below it. A delivered one needs none, apart from saying that it steered. */
enum class MessageDelivery { Unread, Cancelled, Failed, Delivered }

fun messageDelivery(message: FeedEntry.Message): MessageDelivery = when {
    // Also a queued message whose turn could not start.
    message.item?.status == "failed" -> MessageDelivery.Failed
    message.steers && message.item?.status == "cancelled" -> MessageDelivery.Cancelled
    message.waitsToSteer -> MessageDelivery.Unread
    else -> MessageDelivery.Delivered
}
