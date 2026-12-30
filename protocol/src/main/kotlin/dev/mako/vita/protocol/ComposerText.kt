package dev.mako.vita.protocol

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.text.Normalizer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val MessageMaxChars = 120_000
const val ContextMaxRecords = 200
const val ContextLabelMax = 200
const val AttachmentOnlyPrompt =
    "[User attached one or more files without additional text. Respond using the conversation context and the attached files.]"

private const val Space = "\\s\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff"

/** Punctuation that ends a word in Chinese, Japanese and Arabic text, which puts no space there. */
private const val Mark = "(?=[\\u3000-\\u303f\\uff00-\\uffef\\u060c\\u061b\\u061f\\u06d4])[\\p{P}\\p{S}]"

private fun Char.isBreak() = isWhitespace() || this == '\u00a0' || this == '\ufeff'

/** One stretch of the message that is shown as a chip. The text itself keeps [source]. */
data class ComposerToken(val kind: Kind, val start: Int, val end: Int, val source: String, val label: String, val value: String, val contextKind: String? = null) {
    enum class Kind { File, Skill, Context, Model, Quote, Secret }

    val contextId: String? get() = value.takeIf { kind == Kind.Context }
}

// References

private const val HrefPrefix = "t3-context://v1/"

/** Reads the patterns of this file, which takes most of a frame. Called beside the main thread, the first message box need not wait for it. */
fun readComposerPatterns() = Unit

private val contextLink = Regex("(!?)\\[([^\\[\\]\\n]{0,512})]\\((t3-context://v1/[^$Space)]{1,200})\\)")
private val contextKind = Regex("[a-z][a-z0-9-]{0,39}")
private val contextId = Regex("[a-zA-Z0-9_-]{1,128}")

data class ContextReference(val kind: String, val id: String, val label: String, val source: String, val start: Int, val end: Int)

/** Two 32-bit hashes, one from each end, as the other clients name records. */
private fun digest(value: String): String {
    var forward = 0x811c9dc5.toInt()
    var reverse = 0x9dc5811c.toInt()
    for (index in value.indices) {
        forward = (forward xor value[index].code) * 0x01000193
        reverse = (reverse xor value[value.length - 1 - index].code) * 0x01000193
    }
    fun hex(number: Int) = Integer.toHexString(number).padStart(8, '0')
    return hex(forward) + hex(reverse)
}

fun contextIdFor(kind: String, producer: String): String = contextIdOf("${kind}_$producer")

private val notInSlugs = Regex("[^a-zA-Z0-9_-]+")

fun contextIdOf(producer: String): String {
    if (contextId.matches(producer)) return producer
    val slug = producer.replace(notInSlugs, "-").trim('-').take(48)
    return "${slug.ifEmpty { "ctx" }}-${digest(producer)}"
}

private val notInLabels = Regex("[\\[\\]\\\\\r\n]")
private val spaceRuns = Regex("[$Space]+")

fun contextLabel(label: String, kind: String): String {
    val clean = label.replace(notInLabels, " ").replace(spaceRuns, " ").trim()
    if (clean.length <= ContextLabelMax) return clean.ifEmpty { kind }
    return clean.take(letterEnd(clean, ContextLabelMax)).trimEnd().ifEmpty { kind }
}

fun formatReference(kind: String, id: String, label: String): String =
    "${if (kind == "image") "!" else ""}[${contextLabel(label, kind)}]($HrefPrefix$kind/$id)"

fun contextReferences(text: String): List<ContextReference> {
    if ("](t3-context:" !in text) return emptyList()
    val fences = codeRanges(text, inline = false, open = false)
    return contextLink.findAll(text).mapNotNull { match ->
        val range = match.range.first..match.range.last
        if (fences.any { it.first <= range.last && range.first <= it.last }) return@mapNotNull null
        val parts = match.groupValues[3].removePrefix(HrefPrefix).split('/')
        if (parts.size != 2 || !contextKind.matches(parts[0]) || !contextId.matches(parts[1])) return@mapNotNull null
        ContextReference(parts[0], parts[1], contextLabel(match.groupValues[2], parts[0]), match.value, range.first, range.last + 1)
    }.toList()
}

fun replaceReferences(text: String, replace: (ContextReference) -> String): String {
    val references = contextReferences(text)
    if (references.isEmpty()) return text
    return buildString {
        var cursor = 0
        for (reference in references) {
            append(text, cursor, reference.start).append(replace(reference))
            cursor = reference.end
        }
        append(text, cursor, text.length)
    }
}

/** Records the text still points at. A page annotation keeps the screenshot it was drawn on. */
fun referencedRecords(text: String, records: List<JsonObject>): List<JsonObject> {
    if (records.isEmpty()) return records
    val ids = contextReferences(text).mapTo(HashSet()) { it.id }
    for (record in records) {
        if (record["contextId"].str() in ids && record["kind"].str() == "preview-annotation") {
            record["screenshotContextId"].str()?.let { ids += it }
        }
    }
    return records.filter { it["contextId"].str() in ids }
}

/** A message whose text is nothing but picture chips is sent as the shared attachment-only prompt. */
fun wireText(text: String): String {
    val references = contextReferences(text)
    val onlyImages = references.isNotEmpty() && references.all { it.kind == "image" } && replaceReferences(text) { "" }.isBlank()
    return if (onlyImages) AttachmentOnlyPrompt else text
}

private val onlyUltrathink = Regex("Ultrathink:\\s*", RegexOption.IGNORE_CASE)

fun withAttachmentPrompt(text: String, hasAttachments: Boolean): String = when {
    !hasAttachments -> text
    text.isBlank() -> AttachmentOnlyPrompt
    onlyUltrathink.matches(text.trim()) -> "Ultrathink:\n$AttachmentOnlyPrompt"
    else -> text
}

private val ledByUltrathink = Regex("^Ultrathink:\\s*", RegexOption.IGNORE_CASE)

fun withoutAttachmentPrompt(text: String): String =
    if (text.replace(ledByUltrathink, "") == AttachmentOnlyPrompt) text.dropLast(AttachmentOnlyPrompt.length).trimEnd() else text

/** Pasted records get new names, so a paste can never overwrite what a draft already holds. */
fun renameRecords(text: String, records: List<JsonObject>, newId: () -> String): Pair<String, List<JsonObject>> {
    val ids = records.mapNotNull { it["contextId"].str() }.associateWith { newId() }
    val renamed = records.map { record ->
        JsonObject(buildMap {
            putAll(record)
            put("contextId", JsonPrimitive(ids[record["contextId"].str()] ?: newId()))
            record["screenshotContextId"].str()?.let { put("screenshotContextId", JsonPrimitive(ids[it] ?: it)) }
        })
    }
    return replaceReferences(text) { formatReference(it.kind, ids[it.id] ?: it.id, it.label) } to renamed
}

internal fun record(kind: String, id: String, label: String, build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) = buildJsonObject {
    put("version", 1)
    put("kind", kind)
    put("contextId", id)
    put("label", contextLabel(label, kind))
    build()
}

fun threadRecord(environmentId: String, threadId: String, title: String): JsonObject = record("thread", contextIdFor("thread", threadId), title) {
    put("environmentId", environmentId)
    put("threadId", threadId)
    put("title", contextLabel(title, "thread"))
}

fun environmentRecord(environmentId: String, label: String): JsonObject =
    record("environment", contextIdFor("environment", environmentId), label) { put("environmentId", environmentId) }

/** The record behind an attachment's chip. [attachmentId] is the draft's own id until the upload names it. */
fun attachmentRecord(image: Boolean, attachmentId: String, name: String, mimeType: String, sizeBytes: Long): JsonObject {
    val kind = if (image) "image" else "file"
    return record(kind, contextIdFor(kind, attachmentId), name) {
        put("attachmentId", attachmentId)
        put("name", name.trim().take(255).ifEmpty { "file" })
        put("mimeType", mimeType.take(100))
        put("sizeBytes", sizeBytes)
    }
}

fun JsonObject.reference(): String = formatReference(this["kind"].str().orEmpty(), this["contextId"].str().orEmpty(), this["label"].str().orEmpty())

/** Uploading gives attachments their real ids, which the records then have to name. */
fun rebindRecords(records: List<JsonObject>, ids: Map<String, String>): List<JsonObject> = records.map { record ->
    val next = record["attachmentId"].str()?.let(ids::get) ?: return@map record
    JsonObject(record + ("attachmentId" to JsonPrimitive(next)))
}

/**
 * What was sent, for somebody who writes or sends it once more. Its files are new ones then, so [files] has for each of
 * them, by the name the computer knew it by, the record of the new one. One that only a chip shows gets one where it had none.
 */
fun sentAgain(text: String, records: List<JsonObject>, files: Map<String, JsonObject>, chips: Set<String>): Pair<String, List<JsonObject>> {
    val fresh = HashMap<String, JsonObject>()
    for (record in records) files[record["attachmentId"].str()]?.let { fresh[record["contextId"].str().orEmpty()] = it }
    val words = replaceReferences(withoutAttachmentPrompt(text)) { chip -> fresh[chip.id]?.let { formatReference(chip.kind, it["contextId"].str().orEmpty(), chip.label) } ?: chip.source }
    val there = contextReferences(words).mapTo(HashSet()) { it.id }
    val loose = files.filterKeys { it in chips }.values.filter { it["contextId"].str() !in there }
    val kept = records.map { record ->
        fresh[record["contextId"].str()] ?: fresh[record["screenshotContextId"].str()]?.let { JsonObject(record + ("screenshotContextId" to JsonPrimitive(it["contextId"].str()))) } ?: record
    }
    return (listOf(words) + loose.map { it.reference() }).filter { it.isNotBlank() }.joinToString(" ") to (kept + loose + files.values).distinctBy { it["contextId"].str() }
}

// Markdown code

/** Code stretches. [open] counts a fence that is still being typed as code. */
internal fun codeRanges(text: String, inline: Boolean, open: Boolean): List<IntRange> {
    if ('`' !in text && "~~~" !in text) return emptyList()
    val ranges = ArrayList<IntRange>()
    var lineStart = 0
    var fence: String? = null
    var fenceStart = 0
    var prose = 0
    fun addInline(from: Int, to: Int) {
        if (!inline) return
        var index = from
        while (index < to) {
            if (text[index] != '`') { index++; continue }
            var run = index
            while (run < to && text[run] == '`') run++
            val length = run - index
            var close = run
            var found = -1
            while (close < to) {
                if (text[close] != '`') { close++; continue }
                var end = close
                while (end < to && text[end] == '`') end++
                if (end - close == length) { found = end; break }
                close = end
            }
            if (found == -1) index = run else { ranges += index until found; index = found }
        }
    }
    while (lineStart <= text.length) {
        val lineEnd = text.indexOf('\n', lineStart).let { if (it == -1) text.length else it }
        val line = text.substring(lineStart, lineEnd)
        val bare = line.trimStart(' ', '\t', '>')
        val mark = bare.takeWhile { it == bare.firstOrNull() && (it == '`' || it == '~') }
        val current = fence
        if (current == null) {
            if (mark.length >= 3 && (mark[0] == '~' || '`' !in bare.drop(mark.length))) {
                addInline(prose, lineStart)
                fence = mark
                fenceStart = lineStart + (line.length - bare.length)
            }
        } else if (mark.length >= current.length && mark[0] == current[0] && bare.drop(mark.length).isBlank()) {
            ranges += fenceStart until lineEnd
            fence = null
            prose = lineEnd
        }
        if (lineEnd == text.length) break
        lineStart = lineEnd + 1
    }
    if (fence == null) addInline(prose, text.length) else if (open) ranges += fenceStart..text.length
    return ranges.sortedBy { it.first }
}

fun insideCode(text: String, cursor: Int): Boolean = codeRanges(text, inline = true, open = true).any { it.first < cursor && cursor <= it.last }

// File links

private fun encodeUri(text: String): String = buildString {
    for (byte in text.toByteArray()) {
        val char = (byte.toInt() and 0xff).toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.!~*';/:@=+$,") append(char)
        else append('%').append("%02X".format(byte.toInt() and 0xff))
    }
}

fun encodeUriComponent(text: String): String = buildString {
    for (byte in text.toByteArray()) {
        val char = (byte.toInt() and 0xff).toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-_.!~*'()") append(char)
        else append('%').append("%02X".format(byte.toInt() and 0xff))
    }
}

/** Null when an escape is broken, as in a name that merely contains a percent sign. */
fun decodeUriComponent(text: String): String? {
    if ('%' !in text) return text
    val out = ByteArrayOutputStream()
    var index = 0
    while (index < text.length) {
        if (text[index] == '%') {
            val code = text.substring(index + 1, minOf(index + 3, text.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
            out.write(code)
            index += 3
        } else {
            val next = if (text[index].isHighSurrogate() && index + 1 < text.length) index + 2 else index + 1
            out.write(text.substring(index, next).toByteArray())
            index = next
        }
    }
    return out.toString("UTF-8")
}

private val rooted = Regex("(?:[a-zA-Z]:[\\\\/]|[\\\\/]).*", RegexOption.DOT_MATCHES_ALL)
private val scheme = Regex("[a-zA-Z][a-zA-Z\\d+.-]*:.*", RegexOption.DOT_MATCHES_ALL)
private const val PathWord = "[\\p{L}\\p{M}\\p{N}._\$+@()\\[\\]&',!#%?~-]+"
private val pathLike = Regex("(?:(?:$PathWord(?: +$PathWord)*)/)+(?:$PathWord(?: +$PathWord)*)?")
private val fileLike = Regex("(?:$PathWord(?: +$PathWord)*)?\\.[\\p{L}\\p{M}\\p{N}_-]+")
private val plainNames = setOf(
    "Dockerfile", "Makefile", "LICENSE", "README", "CHANGELOG", "Gemfile", "Rakefile", "Procfile", "Justfile", "Vagrantfile", "CODEOWNERS", "BUILD", "WORKSPACE",
)

/** A bare folder or an odd name reads as a web link unless `./` marks it as a file. */
private fun needsDotSlash(path: String): Boolean = when {
    path.isEmpty() || rooted.matches(path) -> false
    scheme.matches(path) -> true
    path.startsWith("~/") || path.startsWith("./") || path.startsWith("../") -> false
    path in plainNames -> false
    '@' in path && '/' !in path -> true
    else -> !pathLike.matches(path) && !fileLike.matches(path)
}

private fun basename(path: String) = path.substring(maxOf(path.lastIndexOf('/'), path.lastIndexOf('\\')) + 1)

private val toEscape = Regex("[\\\\\\[\\]*_~&`<]")

fun fileLink(path: String): String {
    val label = basename(path).replace(toEscape) {
        when (it.value) {
            "[" -> "&#91;"
            "]" -> "&#93;"
            else -> "\\" + it.value
        }
    }
    val target = encodeUri(path)
    return "[$label](${if (needsDotSlash(path)) "./" else ""}$target)"
}

private const val LinkTail = "*~)\"'«“‘‹.,!?;:…’”»›"
private val fileLinkPattern = Regex(
    "((?:^|[$Space]|$Mark)[(*~\"'“‘«»„‚‹›]*)\\[((?:\\\\.|&#9[13];|&(?!#9[13];)|[^\\[\\]\\\\&]){0,512})]\\(([^)$Space]+)\\)(?=[$LinkTail]*(?:[$Space]|$Mark))",
)
private val atMention = Regex("(^|[$Space])@(?:\"((?:\\\\.|[^\"\\\\])*)\"|([^$Space@\"]+))(?=[$Space])")
private val packageName = Regex("[a-z0-9][a-z0-9._-]*/[a-z0-9][a-z0-9._-]*(?:/[^$Space@\"]+)*")
private val decorator = Regex("[\\p{L}_$][\\p{L}\\p{M}\\p{N}_.$]*\\(.*")
private val escaped = Regex("\\\\(.)|&#9([13]);")
private val onDrivePath = Regex("[A-Za-z]:[\\\\/].*")
private val escapedQuote = Regex("\\\\([\"\\\\])")

private fun fileTokens(text: String): List<ComposerToken> {
    val found = ArrayList<ComposerToken>()
    if ("](" in text) {
        var from = 0
        while (true) {
            val match = fileLinkPattern.find(text, from) ?: break
            val (prefix, rawLabel, target) = match.destructured
            from = match.range.last + 1
            if (target.startsWith("//")) continue
            val label = rawLabel.replace(escaped) { it.groupValues[1].ifEmpty { if (it.groupValues[2] == "1") "[" else "]" } }
            val decoded = decodeUriComponent(target) ?: target
            if (scheme.matches(decoded) && !onDrivePath.matches(decoded)) continue
            val bare = decoded.removePrefix("./")
            val path = if (target.startsWith("./") && needsDotSlash(bare)) bare else decoded
            if (path.isEmpty() || label != basename(path)) continue
            val start = match.range.first + prefix.length
            found += ComposerToken(ComposerToken.Kind.File, start, from, text.substring(start, from), basename(path), path)
        }
    }
    if ('@' in text) {
        for (match in atMention.findAll(text)) {
            val quoted = match.groups[2]?.value
            val raw = match.groups[3]?.value.orEmpty()
            val path = quoted?.replace(escapedQuote, "$1") ?: trimMention(raw)
            if (path.isEmpty() || quoted == null && (packageName.matches(path) || decorator.matches(path))) continue
            val start = match.range.first + match.groupValues[1].length
            val end = match.range.last + 1 - if (quoted == null) raw.length - path.length else 0
            found += ComposerToken(ComposerToken.Kind.File, start, end, text.substring(start, end), basename(path).ifEmpty { path }, path)
        }
    }
    return found
}

private val markPattern = Regex(Mark)

/** Sentence punctuation after a path is not part of it, except brackets that the path itself opened. */
private fun trimMention(raw: String): String {
    var end = raw.length
    var extra = raw.count { it == ')' || it == '）' } - raw.count { it == '(' || it == '（' }
    while (end > 0) {
        val char = raw[end - 1]
        if (char == ')' || char == '）') {
            if (extra <= 0) break
            extra--
        } else if (char !in ".,!?;:…’”»›" && !markPattern.matches(char.toString())) break
        end--
    }
    return raw.take(end)
}

// Skills, models, quotes and secrets

private const val Amount = "[0-9][0-9_]*(?:[kK]|[mMbBtT]n?|[eE][0-9]+)?"
private const val SkillEnd = "(?:[$Space]|$|$Mark)"
private val skillPattern = Regex(
    "((?:^|[$Space]|$Mark)[*~]*)\\p{Sc}(?!$Amount(?:-$Amount)?(?![a-zA-Z0-9_-]|:[a-zA-Z0-9_-]))(?=[a-zA-Z0-9:_-]*[a-zA-Z])" +
        "([a-zA-Z0-9][a-zA-Z0-9_-]*(?::[a-zA-Z0-9_-]+)*)(?!:?$)(?=$SkillEnd|[*~.,;:!?…)\\]\\}\"'’”»]+$SkillEnd)",
)
private val modelPattern = Regex("(?<![^$Space,(\\[\"'])model:([a-zA-Z][a-zA-Z0-9_-]*)/([^$Space,\"']+)")

data class ModelMention(val instanceId: String, val model: String, val start: Int, val end: Int)

fun modelMention(instanceId: String, model: String): String = "model:$instanceId/$model"

fun modelMentions(text: String): List<ModelMention> {
    if ("model:" !in text) return emptyList()
    return modelPattern.findAll(text).mapNotNull { match ->
        val slug = trimSlug(match.groupValues[2])
        if (slug.isEmpty()) return@mapNotNull null
        val start = match.range.first
        ModelMention(match.groupValues[1], slug, start, start + 6 + match.groupValues[1].length + 1 + slug.length)
    }.toList()
}

private fun trimSlug(slug: String): String {
    val open = ArrayDeque<Char>()
    var end = slug.length
    for (index in slug.indices) {
        val char = slug[index]
        if (char == '(' || char == '[') open.addLast(char)
        if (char == ')' || char == ']') {
            if (open.removeLastOrNull() != if (char == ')') '(' else '[') { end = index; break }
        }
    }
    return slug.take(end).trimEnd('.', ';', ':', '!', '?')
}

private val secretPattern = Regex(
    "\\b([A-Za-z_][A-Za-z0-9_]{0,63}) \\(saved in `([^`\\r\\n]+[\\\\/]secrets[\\\\/]files[\\\\/][0-9a-f]{32})`; read it inside commands and never print it\\)",
)

fun secretReference(name: String, file: String): String = "$name (saved in `$file`; read it inside commands and never print it)"

fun secretNames(text: String): Set<String> = secretPattern.findAll(text).mapTo(HashSet()) { it.groupValues[1] }

data class Quote(
    val environmentId: String,
    val threadId: String,
    val messageId: String,
    val text: String,
    val start: Int,
    val end: Int,
    val prefix: String,
    val suffix: String,
    val comment: String? = null,
) {
    val label: String
        get() {
            val preview = (comment?.trim()?.ifEmpty { null } ?: text).replace(Regex("\\s+"), " ")
            if (preview.length <= 64) return preview
            return preview.take(letterEnd(preview, 64)) + "…"
        }
}

private const val QuoteMaxChars = 8_000
private val quotePattern = Regex("\\[Assistant quote]\\((t3-citation://v1/[^$Space)]+)\\)")

/** Marks [start]..[end] of an answer. Offsets count characters after runs of white space are folded. */
fun quoteOf(environmentId: String, threadId: String, messageId: String, answer: String, start: Int, end: Int): Quote? {
    if (start < 0 || end > answer.length || start >= end || answer.substring(start, end).isBlank()) return null
    val white = Regex("\\s+")
    val folded = answer.replace(white, " ")
    var from = answer.take(start).replace(white, " ").length
    if (start > 0 && answer[start - 1].isWhitespace() && answer[start].isWhitespace()) from--
    val to = answer.take(end).replace(white, " ").length
    var before = maxOf(0, from - 32)
    if (before > 0 && folded[before].isLowSurrogate()) before++
    var after = minOf(folded.length, to + 32)
    if (after < folded.length && folded[after].isLowSurrogate()) after--
    val text = answer.substring(start, end)
    if (text.length > QuoteMaxChars) return null
    return Quote(environmentId, threadId, messageId, text, from, to, folded.substring(before, from), folded.substring(to, after))
}

private fun formEncode(text: String) = java.net.URLEncoder.encode(text, "UTF-8")

private val leftByEncoder = Regex("[!'()*]")

fun formatQuote(quote: Quote): String {
    fun part(text: String) = encodeUriComponent(text).replace(leftByEncoder) { "%%%02X".format(it.value[0].code) }
    val path = listOf(quote.environmentId, quote.threadId, quote.messageId).joinToString("/", transform = ::part)
    val query = listOfNotNull(
        "text" to quote.text, "start" to quote.start.toString(), "end" to quote.end.toString(),
        "prefix" to quote.prefix, "suffix" to quote.suffix, quote.comment?.trim()?.ifEmpty { null }?.let { "comment" to it },
    ).joinToString("&") { (name, value) -> "$name=${formEncode(value)}" }
    return "[Assistant quote](t3-citation://v1/$path?$query)"
}

fun parseQuote(source: String): Quote? {
    val href = quotePattern.matchEntire(source)?.groupValues?.get(1) ?: return null
    val path = href.removePrefix("t3-citation://v1/").substringBefore('?').split('/').map { decodeUriComponent(it) ?: return null }
    if (path.size != 3) return null
    val query = href.substringAfter('?', "").split('&').associate {
        it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrElse { return null }
    }
    if ((query.keys - "comment") != setOf("text", "start", "end", "prefix", "suffix")) return null
    val start = query.getValue("start").toIntOrNull() ?: return null
    val end = query.getValue("end").toIntOrNull() ?: return null
    if (end <= start || query.getValue("text").isBlank()) return null
    return Quote(path[0], path[1], path[2], query.getValue("text"), start, end, query.getValue("prefix"), query.getValue("suffix"), query["comment"])
}

private val formula = Regex("""\$\$[\s\S]+?\$\$|\\\([\s\S]+?\\\)|\\\[[\s\S]+?\\]|(?<![\\$\w])\$(?![\s$])[^$\n]*?(?<![\s\\$])\$(?![\w$])""")

/** Every chip in [text], in order, never overlapping. */
fun composerTokens(text: String, skills: Map<String, String>, models: Map<String, String>): List<ComposerToken> {
    val fixed = ArrayList<ComposerToken>()
    contextReferences(text).mapTo(fixed) { ComposerToken(ComposerToken.Kind.Context, it.start, it.end, it.source, it.label, it.id, it.kind) }
    if ("(t3-citation:" in text) {
        quotePattern.findAll(text).forEach { match ->
            val quote = parseQuote(match.value) ?: return@forEach
            fixed += ComposerToken(ComposerToken.Kind.Quote, match.range.first, match.range.last + 1, match.value, quote.label, match.value)
        }
    }
    if ("never print it)" in text) {
        secretPattern.findAll(text).forEach {
            fixed += ComposerToken(ComposerToken.Kind.Secret, it.range.first, it.range.last + 1, it.value, it.groupValues[1], it.groupValues[1])
        }
    }
    val loose = ArrayList<ComposerToken>(fileTokens(text))
    if (text.any { Character.getType(it) == Character.CURRENCY_SYMBOL.toInt() }) {
        var from = 0
        while (true) {
            val match = skillPattern.find(text, from) ?: break
            val name = match.groupValues[2]
            val start = match.range.first + match.groupValues[1].length
            from = match.range.last + 1
            val label = skills[name] ?: continue
            loose += ComposerToken(ComposerToken.Kind.Skill, start, from, text.substring(start, from), label, name)
        }
    }
    modelMentions(text).forEach { mention ->
        val source = text.substring(mention.start, mention.end)
        val label = models[source] ?: return@forEach
        if (mention.end < text.length && text[mention.end].isBreak()) {
            loose += ComposerToken(ComposerToken.Kind.Model, mention.start, mention.end, source, label, source)
        }
    }
    val formulas = if (loose.isEmpty() || ('$' !in text && '\\' !in text)) emptyList() else formula.findAll(text).map { it.range }.toList()
    // A link's address may hold anything, but a bare name inside a formula is part of the formula.
    loose.removeAll { token -> !token.source.startsWith("[") && formulas.any { token.start <= it.last && token.end > it.first } }
    val kept = ArrayList(fixed)
    loose.sortedWith(compareBy({ it.start }, { -it.end })).forEach { token ->
        if (kept.none { token.start < it.end && token.end > it.start }) kept += token
    }
    return kept.sortedBy { it.start }
}

/** [text] with the models it mentions by the names they are known by. One that is not known stays as it was written. */
fun nameModels(text: String, models: Map<String, String>): String = modelMentions(text).foldRight(text) { mention, all ->
    models[text.substring(mention.start, mention.end)]?.let { all.replaceRange(mention.start, mention.end, it) } ?: all
}

/** The message as one line of plain words, for titles, queue rows and notifications. */
fun plainComposerText(text: String, models: Map<String, String> = emptyMap()): String {
    val padded = "$text "
    val tokens = composerTokens(padded, emptyMap(), models)
    return buildString {
        var cursor = 0
        for (token in tokens) {
            append(padded, cursor, token.start).append(token.label)
            cursor = token.end
        }
        append(padded, cursor, padded.length)
    }.trim().replace(spaceRuns, " ")
}

private fun fileReferences(text: String) = contextReferences(text).filter { it.kind == "file" || it.kind == "image" }

/** What was typed as an answer. Its files travel apart from it, so a chip becomes its name, and chips alone are no words. */
fun answerText(text: String): String {
    val files = fileReferences(text)
    if (files.isEmpty()) return text
    fun with(replacement: (ContextReference) -> String) = files.foldRight(text) { file, all -> all.replaceRange(file.start, file.end, replacement(file)) }
    return if (with { "" }.isBlank()) "" else with { it.label }
}

/** Only the files of an answer, for when its words are given up for a choice. */
fun answerFiles(text: String): String = fileReferences(text).joinToString("") { "${it.source} " }

private const val PlaybookLink = "[triage-playbook.md]("

/** A draft looks into an issue as long as its text links the playbook a machine wrote for it. */
fun isTriage(text: String): Boolean = PlaybookLink in text

/** Puts the playbook link of [prepared] in place of every one in [text]. The files exist only on the machine that wrote them. */
fun moveTriage(text: String, prepared: String): String {
    fun link(within: String, from: Int): IntRange? {
        val start = within.indexOf(PlaybookLink, from).takeIf { it >= 0 } ?: return null
        val end = within.indexOf(')', start + PlaybookLink.length).takeIf { it >= 0 } ?: return null
        return start..end
    }
    val fresh = link(prepared, 0)?.let(prepared::substring) ?: return text
    return buildString {
        var at = 0
        while (true) {
            val old = link(text, at) ?: break
            append(text, at, old.first).append(fresh)
            at = old.last + 1
        }
        append(text, at, text.length)
    }
}

data class TextEdit(val start: Int, val end: Int, val insert: String)

/**
 * What an edit has to become so that no chip is ever cut in half: deleting any part of one deletes
 * all of it, and typing can only happen beside it.
 */
fun wholeChips(before: String, after: String, chips: List<ComposerToken>): TextEdit? {
    if (chips.isEmpty() || before == after) return null
    var start = 0
    val shared = minOf(before.length, after.length)
    while (start < shared && before[start] == after[start]) start++
    var tail = 0
    while (tail < shared - start && before[before.length - 1 - tail] == after[after.length - 1 - tail]) tail++
    val end = before.length - tail
    val insert = after.substring(start, after.length - tail)
    if (start == end || insert.isEmpty()) {
        // The same change can often be read further to the left: `$` typed before `$review` looks like one typed after its first character.
        fun cuts(by: Int) = chips.any { chip -> if (start == end) chip.start < start - by && start - by < chip.end else chip.start < end - by && chip.end > start - by }
        val changed = insert.ifEmpty { before.substring(start, end) }
        var by = 0
        while (cuts(by) && by < start && before[start - by - 1] == changed[changed.length - 1 - by % changed.length]) by++
        if (!cuts(by)) return null
    }
    return wholeChips(TextEdit(start, end, insert), chips)
}

/** The changed range is known. Only a boundary inside a chip needs adjusting. */
fun wholeChips(edit: TextEdit, chips: List<ComposerToken>): TextEdit? {
    val (start, end, insert) = edit
    var from = start
    var to = end
    for (chip in chips) {
        if (start == end) {
            if (chip.start < start && start < chip.end) { from = chip.end; to = chip.end }
        } else if (chip.start < end && chip.end > start) {
            from = minOf(from, chip.start)
            to = maxOf(to, chip.end)
        }
    }
    return if (from == start && to == end) null else TextEdit(from, to, insert)
}

// Titles

/** The first name of a thread, before the agent finds a better one. */
fun titleSeed(text: String, attachments: List<Attachment>): String {
    val images = HashSet<String>()
    val prose = replaceReferences(text) { if (it.kind == "image") "".also { _ -> images += it.id } else it.label }
    val quoted = quotePattern.replace(prose) { parseQuote(it.value)?.let { quote -> listOfNotNull(quote.text, quote.comment?.let { c -> "Comment: $c" }).joinToString("\n") } ?: it.value }
    val slugs = modelMentions(quoted).foldRight(quoted) { mention, all -> all.replaceRange(mention.start, mention.end, mention.model) }
    val named = Normalizer.normalize(plainComposerText(slugs), Normalizer.Form.NFC)
    fun pictures(count: Int) = if (count == 1) "Attached image" else "Attached images"
    return when {
        named.isNotEmpty() -> cut(named, 50)
        images.isNotEmpty() -> pictures(images.size)
        attachments.any { it.type == "image" } -> pictures(attachments.count { it.type == "image" })
        voiceSeconds(attachments.firstOrNull()?.name.orEmpty()) != null -> "Voice"
        attachments.isNotEmpty() -> cut(attachments.first().name, 50)
        else -> "New thread"
    }
}

private fun cut(text: String, max: Int): String {
    val points = text.codePointCount(0, text.length)
    return if (points <= max) text else text.substring(0, letterEnd(text, text.offsetByCodePoints(0, max))).trimEnd() + "..."
}

private val voiceName = Regex("recording-\\d{13}-([1-9]\\d{0,8})ms\\.m4a")

/** Voice messages carry their length in their name, the only place every client reads it from. */
fun voiceSeconds(name: String): Double? = voiceName.matchEntire(name)?.groupValues?.get(1)?.toDouble()?.div(1000)
