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

// Check a required literal before scanning a whole script. The same literal builds
// the expression, so the short path and the full match always use the same text.
private inline fun withText(
    text: String,
    ignoreCase: Boolean = false,
    expression: (String) -> String,
): (String) -> Boolean {
    val pattern = expression(Regex.escape(text))
    val regex = if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)
    return { it.contains(text, ignoreCase) && regex.containsMatchIn(it) }
}

private fun anyOf(vararg rules: (String) -> Boolean): (String) -> Boolean = { command ->
    rules.any { it(command) }
}

private fun words(vararg names: String): (String) -> Boolean {
    val matches = Regex("\\b(?:${names.joinToString("|") { Regex.escape(it) }})\\b")
    return { command -> names.any { it in command } && matches.containsMatchIn(command) }
}

private val otherGit = anyOf(
    withText("rebase") { "$GitCommand$it\\b" },
    withText("filter-branch") { "$GitCommand$it\\b" },
    withText("filter-repo") { "$GitCommand$it\\b" },
    withText("branch") { "$GitCommand$it\\s+-D" },
)

private fun changesHistory(command: String): Boolean {
    if ("git" !in command) return false
    // A long log may mention the same verb thousands of times. Look for an option once
    // before allocating a match for each mention, then check it belongs to that command.
    return otherGit(command) ||
        forced.containsMatchIn(command) && has(command, push, forced, lineEnd) ||
        hard.containsMatchIn(command) && has(command, reset, hard, partEnd)
}

// Only a line feed ends a line. Starting at the first find/eval prevents repeated work.
private val risks = listOf<Pair<(String) -> Boolean, ThreadWords.() -> String>>(
    anyOf(
        // After xargs, rm can stand alone. An option like --rm is not a command.
        withText("rm") { "(?<!-)\\b$it\\s+\\S" },
        withText("rm") { "\\bxargs\\b[^|;&]{0,80}?(?<!-)\\b$it(?![\\w.-])" },
        words("rmdir", "shred", "truncate"),
        withText("-delete") { "(?dm:^(?>.*?\\bfind\\b).*$it)" },
        withText("clean") { "$GitCommand$it\\b" },
    ) to ThreadWords::riskDeletesFiles,
    ::changesHistory to ThreadWords::riskRewritesHistory,
    anyOf(
        words("sudo", "doas", "chown"),
        withText("chmod") { "\\b$it\\s+(?:-R\\s+)?[0-7]*7[0-7]{2}\\b" },
    ) to ThreadWords::riskAdministrator,
    anyOf(
        withText("|") { "(?:^|[|;&])(?>[^|;&]*?(?:curl|wget)\\b)[^|;&]*+$it\\s*(?:sudo\\s+)?(?:ba|z|da)?sh\\b" },
        withText("eval") { "(?dm:^(?>.*?\\b$it\\b).*\\$\\(\\s*(?:curl|wget))" },
    ) to ThreadWords::riskInternetCode,
    anyOf(
        withText("drop", ignoreCase = true) { "\\b$it\\s+(?:table|database|schema)\\b" },
        withText("delete", ignoreCase = true) { "\\b$it\\s+from\\b" },
        withText("truncate", ignoreCase = true) { "\\b$it\\s+table\\b" },
    ) to ThreadWords::riskDeletesData,
    words("mkfs", "fdisk", "diskutil", "dd") to ThreadWords::riskWritesDisk,
    anyOf(
        withText("push") { "$GitCommand$it\\b" },
        withText("publish") { "\\b(?:npm|pnpm|yarn|cargo|gem|twine)\\s+$it\\b" },
        withText("gh") { "\\b$it\\s+(?:pr|release|repo)\\s+(?:create|merge|delete)\\b" },
        withText("terraform") { "\\b$it\\s+(?:apply|destroy)\\b" },
        withText("kubectl") { "\\b$it\\s+(?:apply|delete)\\b" },
    ) to ThreadWords::riskPublic,
    words("curl", "wget", "scp", "rsync", "ssh", "nc") to ThreadWords::riskNetwork,
)

// An odd run of backslashes before a line feed continues the line. Only the final
// backslash and the line feed disappear. Copy spans once, even in a long script.
private fun joinContinuations(command: String): String {
    var at = command.indexOf("\\\n")
    var start = 0
    var out: StringBuilder? = null
    while (at >= 0) {
        var first = at
        while (first > 0 && command[first - 1] == '\\') first--
        if ((at - first) % 2 == 0) {
            if (out == null) out = StringBuilder(command.length)
            out.append(command, start, at)
            start = at + 2
        }
        at = command.indexOf("\\\n", at + 2)
    }
    return out?.append(command, start, command.length)?.toString() ?: command
}

/** The gravest thing a command plainly does, in a few words. Null says nothing about safety. */
fun commandRisk(command: String): String? {
    val joined = joinContinuations(command)
    // As it is written counts too: in a comment or in single quotes the lines stay apart.
    return risks.firstOrNull { (names, _) -> names(command) || joined !== command && names(joined) }?.second?.invoke(threadWords)
}

/** Risks that cannot be taken back. Their card makes declining the easy answer. */
fun isGrave(risk: String?): Boolean = risk != null && risk != threadWords.riskNetwork() && risk != threadWords.riskPublic()
