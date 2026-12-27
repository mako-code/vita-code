package dev.mako.vita.protocol

/** A template an agent made from earlier work, offered for the next piece of the same kind. */
data class ArtifactTemplate(val kind: Kind, val name: String, val skill: String) {
    enum class Kind(val wire: String, private val named: ThreadWords.() -> String, private val ask: ThreadWords.(String) -> String) {
        Document("document", ThreadWords::templateDocument, ThreadWords::askDocument),
        Presentation("presentation", ThreadWords::templatePresentation, ThreadWords::askPresentation),
        Spreadsheet("spreadsheet", ThreadWords::templateSpreadsheet, ThreadWords::askSpreadsheet),
        Site("site", ThreadWords::templateSite, ThreadWords::askSite),
        GoogleDocs("google-docs", ThreadWords::templateGoogleDoc, ThreadWords::askGoogleDoc),
        GoogleSlides("google-slides", ThreadWords::templateGoogleSlides, ThreadWords::askGoogleSlides),
        GoogleSheets("google-sheets", ThreadWords::templateGoogleSheet, ThreadWords::askGoogleSheet),
        Image("image", ThreadWords::templateImage, ThreadWords::askImage),
        Email("email", ThreadWords::templateEmail, ThreadWords::askEmail),
        Slack("slack", ThreadWords::templateSlack, ThreadWords::askSlack);

        val label: String get() = threadWords.named()
        internal fun prompt(skill: String): String = threadWords.ask("$$skill")
    }

    /** What to write in the message to use it. */
    val prompt: String get() = kind.prompt(skill)
}

/** An answer as Markdown, with the places in [text] where a template's card belongs. */
class DirectiveText(val text: String, val templates: Map<Int, ArtifactTemplate>)

private const val Citation = "codex-file-citation"
private const val FollowUp = "codex-followup"
private const val Template = "artifact-template"
private const val Label = "(?:\\[((?:[^\\[\\]\\n]|\\\\.)*+)])?"
private const val Fields = "(?:\\{((?:[^\"'{}\\n]++|\"[^\"\\n]*+\"|'[^'\\n]*+')*+)\\})?"
private val inline = Regex("(?<!:):($Citation|$FollowUp)(?![\\w-])$Label$Fields")
private val leaf = Regex("^ {0,3}::$Template(?![\\w-])$Label$Fields[ \\t]*$")
private val field = Regex("([A-Za-z_:][\\w:.-]*)(?:\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s\"'=<>`{}]+)))?")
private val fence = Regex("^ {0,3}(`{3,}|~{3,})")
private val absoluteOrUri = Regex("^(?:[a-z]:[\\\\/]|[\\\\/]|[a-z][a-z\\d+.-]*://|file:/|sandbox:)", RegexOption.IGNORE_CASE)
private val web = Regex("^https?://", RegexOption.IGNORE_CASE)

/**
 * Codex writes some links and cards in a notation of its own. This turns them into plain Markdown,
 * and leaves everything it does not know, and all code, as it was. While a text is still arriving,
 * a directive that has only begun is held back.
 */
fun readDirectives(written: String, finished: Boolean = true): DirectiveText = DirectiveStream().update(written, finished)

/**
 * [readDirectives] for a text that is still being written. Lines that have ended are read once, and
 * each update reads the new ones and the line being written. A text that changed further up is read
 * from its start again.
 *
 * Not for use from two threads at a time.
 */
class DirectiveStream {
    // Most replies have no directives. Allocate the conversion buffer and its
    // bookkeeping only if there is actually something to convert or hold back.
    private var lines: DirectiveLines? = null
    internal val work: Long get() = lines?.work ?: 0L

    fun update(written: String, finished: Boolean = false): DirectiveText {
        val source = withoutQuestionLines(written, finished)
        if (":codex-" !in source && "::$Template" !in source && (finished || !source.endsWithStart())) {
            return DirectiveText(source, emptyMap())
        }
        return (lines ?: DirectiveLines().also { lines = it }).update(source, finished)
    }
}

private class DirectiveLines {
    /** What the ended lines became, which are the first [read] characters of [source]. */
    private val out = StringBuilder()
    private val templates = HashMap<Int, ArtifactTemplate>()
    private var source = ""
    private var read = 0
    private var fenced: String? = null
    private var afterTemplate = false

    /** The app's own words in [out], which change with its language. */
    private var file = ""
    private val named = HashMap<ArtifactTemplate, String>()

    /** Characters in the lines looked at so far, for tests. */
    var work = 0L
        private set

    fun update(source: String, finished: Boolean): DirectiveText {
        if (!continues(source)) restart()
        this.source = source
        out.ensureCapacity(source.length)
        while (true) {
            val end = source.indexOf('\n', read)
            if (end == -1) break
            line(source.substring(read, end), growing = false)
            read = end + 1
        }
        // The last line may still change, so what it does is undone once it is handed out.
        val length = out.length
        val fencedBefore = fenced
        val afterTemplateBefore = afterTemplate
        line(source.substring(read), growing = !finished)
        val shown = DirectiveText(out.toString(), if (templates.isEmpty()) emptyMap() else HashMap(templates))
        out.setLength(length)
        templates.keys.removeAll { it >= length }
        fenced = fencedBefore
        afterTemplate = afterTemplateBefore
        return shown
    }

    /** Compares all that was read, since a card or link kept from an older text would be wrong. */
    private fun continues(next: String): Boolean =
        next.regionMatches(0, source, 0, read) && file == threadWords.file() && named.all { (template, words) -> words == template.words() }

    private fun restart() {
        out.setLength(0)
        templates.clear()
        named.clear()
        read = 0
        fenced = null
        afterTemplate = false
        file = threadWords.file()
    }

    private fun line(line: String, growing: Boolean) {
        work += line.length
        // A blank line on either side keeps a template a paragraph of its own.
        if (afterTemplate && line.isNotBlank()) out.append('\n')
        afterTemplate = false
        if (read > 0) out.append('\n')
        val mark = fence.find(line)?.groupValues?.get(1)
        val open = fenced
        when {
            open != null -> {
                if (mark != null && mark[0] == open[0] && mark.length >= open.length && line.trim().all { it == mark[0] }) fenced = null
                out.append(line)
            }
            mark != null -> {
                fenced = mark
                out.append(line)
            }
            else -> {
                val template = leaf.matchEntire(line.trimEnd('\r'))?.let { templateOf(fields(it.groupValues[2])) }
                if (template != null) {
                    if (out.isNotEmpty() && !out.endsWith("\n\n")) out.append('\n')
                    templates[out.length] = template
                    out.append(template.words().also { if (!growing) named[template] = it })
                    afterTemplate = true
                } else {
                    val shown = if (growing) line.substring(0, line.unfinishedDirective()) else line
                    out.append(if (":codex-" in shown) inlineIn(shown) else shown)
                }
            }
        }
    }

    private fun ArtifactTemplate.words() = threadWords.templateNamed(name, kind.label)
}

private fun String.endsWithStart(): Boolean = substringAfterLast('\n').let { it.unfinishedDirective() < it.length }

/** Where a directive begins that this line has not finished, or the line's end. */
private fun String.unfinishedDirective(): Int {
    val at = lastIndexOf(':').takeIf { it >= 0 } ?: return length
    for (name in listOf(":$Citation", ":$FollowUp", "::$Template")) {
        val from = lastIndexOf(name)
        if (from >= 0) {
            val rest = substring(from)
            if ('}' !in rest && (rest.length == name.length || rest[name.length] == '{' || rest[name.length] == '[')) return from
        }
        val start = if (name.startsWith("::") && at > 0 && this[at - 1] == ':') at - 1 else at
        val tail = substring(start)
        if (tail.length in 2 until name.length && name.startsWith(tail)) return start
    }
    return length
}

private fun inlineIn(line: String): String {
    val code = codeSpans(line)
    return inline.replace(line) { match ->
        if (code.any { match.range.first in it }) return@replace match.value
        val fields = fields(match.groupValues[3])
        val shown = if (match.groupValues[1] == Citation) citation(fields)
        else match.groupValues[2].takeIf { it.isNotBlank() && !fields["prompt"].isNullOrBlank() }
        shown ?: match.value
    }
}

private val tickRuns = Regex("`+")

private fun codeSpans(line: String): List<IntRange> {
    if ('`' !in line) return emptyList()
    val runs = tickRuns.findAll(line).toList()
    val spans = ArrayList<IntRange>()
    var at = 0
    while (at < runs.size) {
        val end = (at + 1 until runs.size).firstOrNull { runs[it].value.length == runs[at].value.length }
        if (end != null) {
            spans += runs[at].range.first..runs[end].range.last
            at = end
        }
        at++
    }
    return spans
}

private fun fields(text: String): Map<String, String> =
    field.findAll(text).associate { match -> match.groupValues[1] to (match.groupValues.drop(2).firstOrNull { it.isNotEmpty() } ?: "").unescaped() }

private fun String.unescaped() = if ('&' !in this) this else replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

private fun templateOf(fields: Map<String, String>): ArtifactTemplate? {
    val kind = ArtifactTemplate.Kind.entries.find { it.wire == fields["artifact_kind"] } ?: return null
    val name = fields["display_name"]?.trim()?.ifEmpty { null } ?: return null
    val folder = fields["skill_directory"] ?: return null
    val skill = fields["skill_name"]?.takeIf { it.startsWith("artifact-template-") } ?: return null
    if (fields["gallery_kind"] !in setOf(null, "imagegen", "product-design")) return null
    if (!(folder.startsWith("/") && !folder.startsWith("//")) && !isWindowsAbsolutePath(folder) && !folder.startsWith("//")) return null
    return ArtifactTemplate(kind, name, skill)
}

private val marksInNames = Regex("[\\\\\\[\\]*_`~<&|$^]")

private fun citation(fields: Map<String, String>): String? {
    val path = fields["path"]?.takeIf { it.isNotBlank() } ?: return null
    val uri = path.startsWith("file:/", ignoreCase = true) || path.startsWith("sandbox:/", ignoreCase = true)
    val readable = if (uri) percentDecoded(path) else path
    val name = readable.replace('\\', '/').trimEnd('/').let { it.substringAfterLast('/').ifEmpty { it } }.ifEmpty { threadWords.file() }
    val line = fields["line_range_start"]?.trim()?.toIntOrNull()?.takeIf { it > 0 }
    val target = when {
        web.containsMatchIn(path) -> path
        else -> {
            // Only what is not an address yet needs its percent signs protected.
            val escaped = (if (uri) path else path.replace("%", "%25")).replace("#", "%23").replace("?", "%3F")
            val known = parseFileLink(escaped) != null
            when {
                uri -> escaped
                absoluteOrUri.containsMatchIn(path) -> if (path.startsWith("/") && !path.startsWith("//") && !known) "file://$escaped" else escaped
                known && ':' !in path.substringBefore('/') -> escaped
                else -> "./$escaped"
            }
        }
    }
    val spot = if (line == null || '#' in target) target else "$target#L$line"
    val label = name.replace(marksInNames) { "\\" + it.value }
    return "[$label](<${spot.replace("\\", "%5C").replace("<", "%3C").replace(">", "%3E")}>)"
}
