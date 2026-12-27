package dev.mako.vita.protocol

/** One plain sentence in place of a long reply in the notification that an agent finished. */
object NotificationSummaries {
    /** After this the notification keeps the reply. */
    const val TimeoutMs = 15_000L

    /** The length the prompt asks for. A reply on one line this short already is a summary. */
    private const val Short = 120

    /** The longest one shown, with room for a model that runs over. */
    const val Longest = 150

    fun wanted(reply: String): Boolean = reply.trim().let { '\n' in it || it.length > Short }

    private val fence = Regex("</?\\s*agent_reply\\s*>", RegexOption.IGNORE_CASE)

    /** The reply as data. The start of a long one says what was done and its end how that went, so the middle goes. */
    fun prompt(reply: String): String {
        val said = reply.replace(fence, "").trim()
        val body = if (said.length > 4_000) said.take(1_500) + "\n[…]\n" + said.takeLast(2_500) else said
        return "<agent_reply>\n$body\n</agent_reply>\nWrite the notification's sentence for this reply."
    }

    private val wrapper = Regex("</?(summary|message)>", RegexOption.IGNORE_CASE)
    private val lineMark = Regex("^(#{1,6}|>|[-*+•]|\\d+[.)])\\s+")
    private val link = Regex("\\[([^\\]]+)]\\([^)]*\\)")
    private val emphasis = Regex("\\*\\*|\\*|`|~~")
    private val label = Regex("^(summary|notification|tl;dr)\\s*:\\s*", RegexOption.IGNORE_CASE)
    private val quoted = Regex("^[\"“'](.*)[\"”']$")

    /** The first paragraph of [answer] that says something, as one plain line. Null when nothing does. */
    fun clean(answer: String): String? {
        val lines = answer.replace("\r", "").replace(wrapper, "").split('\n').map { it.trim() }.filter { !it.startsWith("```") }
        val text = lines.joinToString("\n").split(Regex("\n\\s*\n")).firstNotNullOfOrNull { paragraph ->
            val plain = paragraph.split('\n').joinToString(" ") { it.trim().replace(lineMark, "") }.replace(link, "$1").replace(emphasis, "")
            ProgressLines.oneLine(plain, Int.MAX_VALUE).replace(label, "").replace(quoted, "$1").trim().ifEmpty { null }
        } ?: return null
        if (text.length <= Longest) return text
        val cut = text.take(Longest - 1)
        val space = cut.lastIndexOf(' ')
        return (if (space >= Longest / 2) cut.substring(0, space) else cut).trimEnd(' ', ',', ';', ':', '-', '–', '—') + "…"
    }
}
