package dev.mako.vita.protocol

/** A stretch of a request. [named] stands for a character that would not show, or would hide others. */
data class ApprovalPart(val text: String, val named: Boolean)

private val unseen = Regex("[\\x00-\\x08\\x0B-\\x1F\\x7F-\\x9F\\u00AD\\u034F\\u061C\\u115F\\u1160\\u17B4\\u17B5\\u180B-\\u180F\\u200B-\\u200F\\u2028-\\u202E\\u2060-\\u206F\\u3164\\uFE00-\\uFE0F\\uFEFF\\uFFA0\\uFFF9-\\uFFFB]|\\uDB40[\\uDC00-\\uDFFF]")

/**
 * What an agent asks to run, with every invisible or reordering character written out, so a command
 * can never look like another one. Long text keeps its beginning and its end.
 */
fun approvalParts(text: String, limit: Int = 20_000): List<ApprovalPart> {
    val whole = if (text.length <= limit) text else {
        val tail = limit / 5
        text.take(limit - tail) + "\n… ${threadWords.charactersLeftOut(text.length - limit)} …\n" + text.takeLast(tail)
    }
    val parts = ArrayList<ApprovalPart>()
    var cursor = 0
    for (match in unseen.findAll(whole)) {
        val at = match.range.first
        // Emoji are built from joiners and selectors, which are harmless between pictures.
        if (match.value == "\u200D" || match.value == "\uFE0F" || match.value == "\uFE0E") {
            val before = if (at > 0) whole.codePointBefore(at) else 0
            if (before > 0x2190 && Character.getType(before).toByte() in setOf(Character.OTHER_SYMBOL, Character.SURROGATE, Character.UNASSIGNED, Character.MODIFIER_SYMBOL) || before == 0xFE0F) continue
        }
        if (at > cursor) parts += ApprovalPart(whole.substring(cursor, at), false)
        val name = when (match.value) {
            "\r" -> "\\r"
            "\u001B" -> "\\e"
            "\b" -> "\\b"
            else -> "U+%04X".format(match.value.codePointAt(0))
        }
        val last = parts.lastOrNull()
        if (last?.named == true && cursor == at) parts[parts.lastIndex] = last.copy(text = last.text + " " + name) else parts += ApprovalPart(name, true)
        cursor = match.range.last + 1
    }
    if (cursor < whole.length) parts += ApprovalPart(whole.substring(cursor), false)
    return parts
}

// Git takes options of its own, such as `-C folder`, before the name of what it is to do. Nothing goes back into them, or a long row of them would take for ever.
// A folder is one word as a shell reads it: quoted in parts, or with a backslash before a blank.
private const val OptionValue = "(?:\"[^\"]*\"|'[^']*'|\\\\[\\s\\S]|[^\\s\"'\\\\])++"
private const val GitCommand = "\\bgit(?:\\s+(?:(?:-[Cc]|--(?:git-dir|work-tree|namespace))\\s+$OptionValue|-{1,2}\\w[\\w-]*(?:=$OptionValue)?))*+\\s+"

private val lineEnd = Regex("\\n")
private val partEnd = Regex("[|;&]")

/** Whether [option] stands after [verb] and before [end]. What was looked through once is not looked through again for a later [verb]. */
private fun has(command: String, verb: Regex, option: Regex, end: Regex): Boolean {
    var tried = IntRange.EMPTY
    var match = verb.find(command)
    while (match != null) {
        val from = match.range.last + 1
        if (from !in tried) {
            val to = end.find(command, from)?.range?.first ?: command.length
            if (option.containsMatchIn(command.substring(from, to))) return true
            tried = from..to
        }
        match = verb.find(command, match.range.first + 1)
    }
    return false
}

private val push = Regex("${GitCommand}push\\b")
private val forced = Regex("--force|\\s-f\\b|--delete|\\s\\+")
private val reset = Regex("${GitCommand}reset\\b")
private val hard = Regex("--hard")

private fun has(pattern: String, option: RegexOption? = null): (String) -> Boolean = (if (option == null) Regex(pattern) else Regex(pattern, option))::containsMatchIn

// `(?dm:^(?>.*?x))` is the first x of a line, which only a line feed ends. Trying each of them would take for ever where there are many.
private val risks = listOf<Pair<(String) -> Boolean, ThreadWords.() -> String>>(
    // `--rm` is an option of other commands. After xargs the names come later, so rm stands there without any.
    has("(?<!-)\\brm\\s+\\S|\\bxargs\\b[^|;&]{0,80}?(?<!-)\\brm(?![\\w.-])|\\brmdir\\b|\\bshred\\b|(?dm:^(?>.*?\\bfind\\b).*-delete)|${GitCommand}clean\\b|\\btruncate\\b") to ThreadWords::riskDeletesFiles,
    has("${GitCommand}(?:rebase|filter-branch|filter-repo)\\b|${GitCommand}branch\\s+-D").let { other ->
        { it: String -> other(it) || has(it, push, forced, lineEnd) || has(it, reset, hard, partEnd) }
    } to ThreadWords::riskRewritesHistory,
    has("\\bsudo\\b|\\bdoas\\b|\\bchmod\\s+(?:-R\\s+)?[0-7]*7[0-7]{2}\\b|\\bchown\\b") to ThreadWords::riskAdministrator,
    has("(?:^|[|;&])(?>[^|;&]*?(?:curl|wget)\\b)[^|;&]*+\\|\\s*(?:sudo\\s+)?(?:ba|z|da)?sh\\b|(?dm:^(?>.*?\\beval\\b).*\\$\\(\\s*(?:curl|wget))") to ThreadWords::riskInternetCode,
    has("\\bdrop\\s+(?:table|database|schema)\\b|\\bdelete\\s+from\\b|\\btruncate\\s+table\\b", RegexOption.IGNORE_CASE) to ThreadWords::riskDeletesData,
    has("\\b(?:mkfs|fdisk|diskutil|dd)\\b") to ThreadWords::riskWritesDisk,
    has("${GitCommand}push\\b|\\b(?:npm|pnpm|yarn|cargo|gem|twine)\\s+publish\\b|\\bgh\\s+(?:pr|release|repo)\\s+(?:create|merge|delete)\\b|\\bterraform\\s+(?:apply|destroy)\\b|\\bkubectl\\s+(?:apply|delete)\\b") to ThreadWords::riskPublic,
    has("\\b(?:curl|wget|scp|rsync|ssh|nc)\\b") to ThreadWords::riskNetwork,
)

// A shell drops a backslash and the line break after it, even within a word. After an even number of them the line does end.
private val continuedLine = Regex("(?<!\\\\)((?:\\\\{2})*+)\\\\\\n")

/** The gravest thing a command plainly does, in a few words. Null says nothing about safety. */
fun commandRisk(command: String): String? {
    val joined = if ("\\\n" in command) command.replace(continuedLine, "$1") else command
    // As it is written counts too: in a comment or in single quotes the lines stay apart.
    return risks.firstOrNull { (names, _) -> names(command) || joined != command && names(joined) }?.second?.invoke(threadWords)
}

/** Risks that cannot be taken back. Their card makes declining the easy answer. */
fun isGrave(risk: String?): Boolean = risk != null && risk != threadWords.riskNetwork() && risk != threadWords.riskPublic()
