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

private val risks = listOf(
    // `--rm` is an option of other commands. After xargs the names come later, so rm stands there without any.
    Regex("(?<!-)\\brm\\s+\\S|\\bxargs\\b[^|;&]{0,80}?(?<!-)\\brm(?![\\w.-])|\\brmdir\\b|\\bshred\\b|\\bfind\\b.*-delete|${GitCommand}clean\\b|\\btruncate\\b") to ThreadWords::riskDeletesFiles,
    Regex("${GitCommand}push\\b.*(?:--force|\\s-f\\b|--delete|\\s\\+)|${GitCommand}reset\\b[^|;&]*--hard|${GitCommand}(?:rebase|filter-branch|filter-repo)\\b|${GitCommand}branch\\s+-D") to ThreadWords::riskRewritesHistory,
    Regex("\\bsudo\\b|\\bdoas\\b|\\bchmod\\s+(?:-R\\s+)?[0-7]*7[0-7]{2}\\b|\\bchown\\b") to ThreadWords::riskAdministrator,
    Regex("(?:curl|wget)\\b[^|;&]*\\|\\s*(?:sudo\\s+)?(?:ba|z|da)?sh\\b|\\beval\\b.*\\$\\(\\s*(?:curl|wget)") to ThreadWords::riskInternetCode,
    Regex("\\bdrop\\s+(?:table|database|schema)\\b|\\bdelete\\s+from\\b|\\btruncate\\s+table\\b", RegexOption.IGNORE_CASE) to ThreadWords::riskDeletesData,
    Regex("\\b(?:mkfs|fdisk|diskutil|dd)\\b") to ThreadWords::riskWritesDisk,
    Regex("${GitCommand}push\\b|\\b(?:npm|pnpm|yarn|cargo|gem|twine)\\s+publish\\b|\\bgh\\s+(?:pr|release|repo)\\s+(?:create|merge|delete)\\b|\\bterraform\\s+(?:apply|destroy)\\b|\\bkubectl\\s+(?:apply|delete)\\b") to ThreadWords::riskPublic,
    Regex("\\b(?:curl|wget|scp|rsync|ssh|nc)\\b") to ThreadWords::riskNetwork,
)

/** The gravest thing a command plainly does, in a few words. Null says nothing about safety. */
fun commandRisk(command: String): String? = risks.firstOrNull { (pattern, _) -> pattern.containsMatchIn(command) }?.second?.invoke(threadWords)

/** Risks that cannot be taken back. Their card makes declining the easy answer. */
fun isGrave(risk: String?): Boolean = risk != null && risk != threadWords.riskNetwork() && risk != threadWords.riskPublic()
