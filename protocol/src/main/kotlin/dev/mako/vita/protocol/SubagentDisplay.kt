package dev.mako.vita.protocol

import java.text.Normalizer

data class SubagentGroupSummary(val label: String, val active: Boolean, val failed: Boolean)

/** The heading over a row of subagents, from their statuses. */
fun subagentGroupSummary(statuses: List<String>): SubagentGroupSummary {
    val active = statuses.any(::isWorkActive)
    val label = if (active) threadWords.kickedOffAgents(statuses.size) else threadWords.ranAgents(statuses.size)
    return SubagentGroupSummary(label, active, "failed" in statuses)
}

/** "2 working · 1 done", leaving out what does not occur. */
fun summarizeSubagentStatuses(statuses: List<String>): String {
    val counts = statuses.groupingBy { status ->
        when {
            isWorkActive(status) -> "working"
            status == "completed" -> "done"
            status == "failed" || status == "idle" -> status
            else -> "stopped"
        }
    }.eachCount()
    return listOfNotNull(
        counts["working"]?.let(threadWords::countWorking), counts["done"]?.let(threadWords::countDone), counts["failed"]?.let(threadWords::countFailed),
        counts["stopped"]?.let(threadWords::countStopped), counts["idle"]?.let(threadWords::countIdle),
    ).joinToString(" · ")
}

private val SubagentPrefix = Regex("Subagent:[$ToolSpace]*", RegexOption.IGNORE_CASE)
private val AgentPath = Regex("/root/(?:[^/]+/)*([^/]+)/?")
private val NameSeparators = Regex("[_$ToolSpace]+")

/** Some providers title an agent by its path, which reads better as a name: `/root/code_review` is "Code Review". */
fun formatSubagentDisplayTitle(title: String): String {
    val shown = plainLine(title.substring(SubagentPrefix.matchAt(title, 0)?.value?.length ?: 0))
    val name = AgentPath.matchEntire(shown)?.groupValues?.get(1)?.replace(NameSeparators, " ")?.toolTrim() ?: return shown
    return name.split(' ').joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }.ifEmpty { shown }
}

data class SubagentMetadata(val modelLabel: String, val modelSlug: String?, val workspace: List<Field>) {
    data class Field(val label: String, val value: String)
}

private val ModelAliases = mapOf(
    "codex" to mapOf(
        "gpt-5-codex" to "gpt-5.4", "5.4" to "gpt-5.4", "5.3" to "gpt-5.3-codex", "gpt-5.3" to "gpt-5.3-codex",
        "5.3-spark" to "gpt-5.3-codex-spark", "gpt-5.3-spark" to "gpt-5.3-codex-spark",
    ),
    "cursor" to mapOf(
        "composer" to "composer-2.5", "composer-1" to "composer-1.5",
        "opus-4.6-thinking" to "claude-opus-4-6", "opus-4.6" to "claude-opus-4-6",
        "sonnet-4.6-thinking" to "claude-sonnet-4-6", "sonnet-4.6" to "claude-sonnet-4-6",
        "opus-4.5-thinking" to "claude-opus-4-5", "opus-4.5" to "claude-opus-4-5",
    ),
)

/** The catalog's own id for a model an agent named by its id, name or a nickname. */
fun resolveSelectableModel(provider: CatalogProvider, value: String?): String? {
    val wanted = value.toolText() ?: return null
    val models = provider.models
    val found = models.find { it.slug == wanted }
        ?: models.find { it.name.equals(wanted, ignoreCase = true) }
        ?: models.find { model -> model.aliases.any { it.equals(wanted, ignoreCase = true) } }
        ?: ModelAliases[provider.driver]?.get(wanted)?.let { slug -> models.find { it.slug == slug } }
    return found?.slug
}

private val GptName = Regex("gpt-[0-9]", RegexOption.IGNORE_CASE)
private val FamilyName = Regex("(?:claude-[a-z]+|gemini|grok|composer)-[0-9]", RegexOption.IGNORE_CASE)
private val DashedVersion = Regex("^(claude-[a-z]+-[0-9]+)-([0-9]{1,2})(?=-|\\[|\\z)", RegexOption.IGNORE_CASE)
private val DashedLetter = Regex("-([a-z])")

/** A readable name for a model that only has its id, because the catalog does not list it or its server had no label for it. */
fun formatModelSlugName(slug: String): String {
    val name = slug.substringAfterLast('/')
    val prefix = slug.dropLast(name.length)
    if (GptName.matchAt(name, 0) != null) {
        return prefix + "GPT" + name.substring(3).replace(DashedLetter) { it.value.uppercase() }
    }
    if (FamilyName.matchAt(name, 0) == null) return slug
    return prefix + name.replace(DashedVersion, "$1.$2").split('-').joinToString(" ") { part -> part.replaceFirstChar { it.uppercaseChar() } }
}

private val FamilyPrefixes = listOf("Claude ", "GPT-", "GPT ", "Gemini ", "Muse ", "Grok ")
private val NativeFamilies = mapOf(
    "codex" to setOf("GPT-", "GPT "), "claudeAgent" to setOf("Claude "), "antigravity" to setOf("Gemini "),
    "muse" to setOf("Muse "), "cursor" to setOf("Grok "),
)

// Words for a variant within a family. Alone they do not say which model is meant.
private val VariantWords = setOf(
    "pro", "flash", "mini", "max", "lite", "nano", "ultra", "plus", "fast", "turbo", "preview", "latest", "thinking", "reasoning",
    "build", "code", "image", "vision", "audio", "live", "custom", "tools", "exp", "experimental", "chat", "tts", "stt", "non", "transcribe",
)
private val VersionWord = Regex("v?[0-9]+(?:\\.[0-9]+)*[a-z]?", RegexOption.IGNORE_CASE)
private val VendorPrefix = Regex("[A-Z][A-Za-z0-9_.&\\- ]{0,24}: (?=[^$ToolSpace])")
private val Parenthesized = Regex("\\($ToolAnyChar*?\\)")
private val WordBreaks = Regex("[$ToolSpace-]+")

private fun nameWords(text: String) =
    text.replace(Parenthesized, " ").split(WordBreaks).filter { it.isNotEmpty() && !VersionWord.matches(it) }

private fun namesModel(text: String) = nameWords(text).any { it.lowercase() !in VariantWords }

/** The model's name without its family where the agent's icon already says it, or null when nothing can go. */
internal fun modelShortName(name: String, driver: String): String? {
    val plain = name.substring(VendorPrefix.matchAt(name, 0)?.value?.length ?: 0)
    val family = FamilyPrefixes.find { plain.startsWith(it) }
    val rest = family?.let { plain.substring(it.length).toolTrim() }?.takeIf {
        if (family in NativeFamilies[driver].orEmpty()) nameWords(it).isNotEmpty() else namesModel(it)
    }
    val short = rest?.let { text -> if (text.any { it.isWorkSpace() }) text else text.replace('-', ' ') }
        ?: if (namesModel(plain)) plain else name
    return short.takeIf { it != name }
}

private fun displayFileName(path: String): String {
    val separators = if (path.startsWith('/')) charArrayOf('/') else charArrayOf('/', '\\')
    val trimmed = path.trimEnd(*separators).ifEmpty { return path }
    return Normalizer.normalize(trimmed.substring(trimmed.lastIndexOfAny(separators) + 1), Normalizer.Form.NFC)
}

/** Which model an agent runs, and where it works when that is not where its parent does. */
fun resolveSubagentMetadata(
    model: String?,
    modelSelection: ModelSelection? = null,
    provider: CatalogProvider? = null,
    parentThread: ThreadShell? = null,
    childThread: ThreadShell? = null,
    parentProject: ProjectShell? = null,
    childProject: ProjectShell? = null,
): SubagentMetadata {
    val reported = model.toolText() ?: modelSelection?.model.toolText()
    // An id outside the catalog, such as one that spells out the effort, can still have a catalog selection.
    val slug = if (provider == null) reported else resolveSelectableModel(provider, reported) ?: resolveSelectableModel(provider, modelSelection?.model)
    val listed = provider?.models?.find { it.slug == slug }
    val label = when {
        listed != null -> listed.shortName?.ifEmpty { null } ?: modelShortName(listed.name, provider.driver) ?: listed.name
        reported != null -> formatModelSlugName(reported)
        else -> threadWords.modelNotReported()
    }
    val qualifier = listed?.backend.toolText()
    val modelLabel = if (qualifier == null) label else {
        val lead = Regex("${Regex.escape(qualifier)}(?:[$ToolSpace]*[.:/-][$ToolSpace]*|[$ToolSpace]+)", RegexOption.IGNORE_CASE)
        label.substring(lead.matchAt(label, 0)?.value?.length ?: 0).toolText() ?: label
    }
    val parentWorkspace = parentThread?.worktreePath ?: parentProject?.workspaceRoot
    val childWorkspace = childThread?.worktreePath ?: childProject?.workspaceRoot
    val workspace = ArrayList<SubagentMetadata.Field>()
    if (parentThread != null && childProject != null && childProject.id != parentThread.projectId) {
        workspace += SubagentMetadata.Field(threadWords.fieldProject(), childProject.title)
    }
    if (!parentWorkspace.isNullOrEmpty() && !childWorkspace.isNullOrEmpty() && parentWorkspace != childWorkspace) {
        val branch = childThread?.branch
        val fieldLabel = if (!branch.isNullOrEmpty()) threadWords.fieldBranch() else if (!childThread?.worktreePath.isNullOrEmpty()) threadWords.fieldWorktree() else threadWords.fieldWorkspace()
        workspace += SubagentMetadata.Field(fieldLabel, branch ?: displayFileName(childWorkspace))
    }
    return SubagentMetadata(modelLabel, slug ?: reported, workspace)
}

private const val MaxPreview = 280

/** An agent's progress while it works, its result once it is done, on one line of at most 280 characters. */
fun subagentDetailPreview(status: String, result: String? = null, progress: String? = null): String? {
    val terminal = isTerminalSubagentStatus(status)
    val detail = (if (terminal) result else progress)?.toolTrimStart()?.ifEmpty { null }
        ?: (if (terminal) progress else result)?.toolTrimStart()?.ifEmpty { null }
        ?: return null
    val line = StringBuilder()
    var index = 0
    var gap = false
    while (index < detail.length) {
        if (detail[index].isWorkSpace()) {
            gap = true
            index++
            continue
        }
        if (gap) {
            if (line.length + 1 > MaxPreview) return line.toString().toolTrimEnd() + "…"
            line.append(' ')
            gap = false
        }
        val size = Character.charCount(detail.codePointAt(index))
        val end = line.length
        line.append(detail, index, index + size)
        if (line.length > MaxPreview) return line.substring(0, graphemeCut(line.toString(), end)).toolTrimEnd() + "…"
        index += size
    }
    return line.toString().ifEmpty { null }
}

private const val ChildTaskEnded = "Child task ended with status"

private fun isPlaceholder(text: String): Boolean =
    text.startsWith(ChildTaskEnded, ignoreCase = true) && text.getOrNull(ChildTaskEnded.length)?.isWorkWord() != true

private val MaybeMarkdown = Regex("[\\[#*`_-]")
private val Bullet = Regex("$WorkLineStart[ \\t]*[-*][ \\t]+")
private val Heading = Regex("$WorkLineStart[ \\t]{0,3}#{1,6}[ \\t]+(?=[^$ToolSpace])")
private val InlineCode = Regex("`([^`\\n]+)`")

// Marks must hug words, which leaves globs, products and snake_case alone.
private val Emphasis = Regex(
    "(?<![$WorkWord*\\\\/])([*_])(?=[\\p{L}\\p{N}\"'(])([^*_\\n]+?)(?<=[^$ToolSpace*_/])\\1(?![$WorkWord*/])",
)

private class StrongMark(val start: Int, val length: Int, val opens: Boolean, val closes: Boolean)

/** Removes pairs of two or three asterisks around words on one line. Looks at each asterisk once. */
private fun withoutStrong(text: String): String {
    if ("**" !in text) return text
    fun hugs(char: Char?) = char != null && !char.isWorkSpace() && char != '/'
    fun touches(char: Char?) = char != null && (char.isWorkWord() || char == '/')
    val marks = ArrayList<StrongMark>()
    var at = text.indexOf('*')
    while (at >= 0) {
        var end = at
        while (end < text.length && text[end] == '*') end++
        if (end - at in 2..3) {
            val before = text.getOrNull(at - 1)
            val after = text.getOrNull(end)
            marks += StrongMark(at, end - at, hugs(after) && !touches(before) && before != '\\', hugs(before) && !touches(after))
        }
        at = text.indexOf('*', end)
    }
    val closers = IntArray(marks.size)
    val next = intArrayOf(-1, -1)
    for (index in marks.indices.reversed()) {
        val length = marks[index].length - 2
        closers[index] = next[length]
        if (marks[index].closes) next[length] = index
    }
    val out = StringBuilder(text.length)
    var cursor = 0
    var lineEnd = -1
    var index = 0
    while (index < marks.size) {
        val open = marks[index]
        val close = marks.getOrNull(closers[index])
        index++
        if (!open.opens || close == null) continue
        if (lineEnd < open.start) lineEnd = text.indexOf('\n', open.start).let { if (it < 0) text.length else it }
        if (close.start > lineEnd) continue
        out.append(text, cursor, open.start).append(text, open.start + open.length, close.start)
        cursor = close.start + close.length
        while (index < marks.size && marks[index].start < cursor) index++
    }
    return if (cursor == 0) text else out.append(text, cursor, text.length).toString()
}

private fun withoutMarks(text: String): String = withoutStrong(text.replace("`", "")).replace(Emphasis, "$2")

/**
 * Markdown as the text it stands for, lines kept. Headings and bullets are read by line, so this
 * runs before anything joins the lines: after that, a `#` in a sentence looks like a heading.
 */
private fun markdownText(markdown: String): String {
    if (!MaybeMarkdown.containsMatchIn(markdown)) return markdown
    val text = unlinkMarkdown(markdown, emptyLabels = false).replace(Bullet, "").replace(Heading, "")
    val out = StringBuilder(text.length)
    var cursor = 0
    for (code in InlineCode.findAll(text)) {
        out.append(withoutMarks(text.substring(cursor, code.range.first))).append(code.groupValues[1])
        cursor = code.range.last + 1
    }
    return out.append(withoutMarks(text.substring(cursor))).toString()
}

/** A whole result or progress note as plain text on one line. */
fun subagentCardDetail(detail: String?): String? =
    if (detail.isNullOrEmpty() || isPlaceholder(detail)) null else markdownText(detail).collapseWorkSpace().toolText()

/** The one-line preview of an agent's progress or result, as plain text. */
fun subagentCardPreview(status: String, result: String? = null, progress: String? = null): String? =
    subagentDetailPreview(status, result?.let(::markdownText), progress?.let(::markdownText))?.takeUnless(::isPlaceholder)

private val longPath = Regex("(?:~|(?<![\\w.:/]))(?:/[^\\s/\"']+){2,}/?")
private val shellWork = Regex("^(cd|sudo|env|sh|bash|zsh|set|export|for|if|while)\\b|&&|\\|\\||[|;<>$]")
private val flag = Regex("\\s--?[a-z]")
private const val Running = "Running "

/** A shell command, and not a sentence about one. */
private fun isCommand(text: String) = text.first() in "/." && ' ' in text || text.first().isLowerCase() && (flag.containsMatchIn(text) || shellWork.containsMatchIn(text))

/** What an agent says it does, without the shell and the long paths in it: "Reading effort.png", "Running a command". */
fun spokenProgress(text: String): String {
    val line = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: return text
    if (line.startsWith(Running)) {
        val what = line.removePrefix(Running)
        // A described command brings a sentence of its own, which starts with a capital letter.
        if (what.firstOrNull()?.isUpperCase() == true && ' ' in what) return what
        if (isCommand(what) || shellWork.containsMatchIn(what)) return commandProgramName(what)?.let(threadWords::runningProgram) ?: threadWords.runningCommand()
    } else if (isCommand(line)) {
        return commandProgramName(line)?.let(threadWords::runningProgram) ?: threadWords.runningCommand()
    }
    return longPath.replace(line) { it.value.trimEnd('/').substringAfterLast('/') }
}

/** A notification the server writes when it has nothing to say about what changed. */
val TurnItem.saysNothing: Boolean get() = type == "notification" && threads.isEmpty() && summary?.trim() == "Background activity updated"
