package dev.mako.vita.protocol

private val sentenceEnd = Regex("[.!?。！？](?=\\s|$)|[。！？]")

/** Where a thread stands, as three things to read and touch. What could not be read is in [rest]. */
data class CatchUp(
    val now: String = "",
    /** What the agent asked or wants allowed, while that is still open. */
    val asks: String? = null,
    val changed: List<Change> = emptyList(),
    val next: List<Step> = emptyList(),
    val rest: String = "",
) {
    /** What is different at [name], a file or a feature. A line that names nothing has only [what]. */
    data class Change(val name: String?, val what: String)

    /** Something to do now: a few [words] for it, and the whole [message] that asks the agent for it. */
    data class Step(val words: String, val message: String)

    val empty: Boolean get() = this == Nothing

    /** All of it as plain text, to copy or to be read out. */
    fun text(): String = listOf(
        listOf(now, rest, asks.orEmpty()), changed.map { change -> change.name?.let { "$it: ${change.what}" } ?: change.what }, next.map { it.words },
    ).map { part -> part.filter { it.isNotEmpty() }.joinToString("\n") }.filter { it.isNotEmpty() }.joinToString("\n\n")

    companion object {
        val Nothing = CatchUp()
        const val MostChanges = 5
        const val MostSteps = 3
        private const val NowMax = 420

        private enum class Part(vararg val names: String) {
            Now("now", "where it is", "where it stands", "status"),
            Asks("asks", "question", "waiting for you"),
            Changed("changed", "what changed", "changes"),
            Next("next", "what to do next", "next steps", "next step"),
        }

        private val parts = Part.entries.flatMap { part -> part.names.map { it to part } }.toMap()
        private val label = Regex("^(${parts.keys.sortedByDescending { it.length }.joinToString("|")})\\s*[*_]*\\s*[:：]\\s*[*_]*\\s*(.*)$", RegexOption.IGNORE_CASE)
        private val listMark = Regex("^(?:(?:[-+•>]|\\*(?!\\*)|#+|\\d+[.)])\\s+)+")
        private val lead = Regex("^[*_]+(?=\\p{L})")
        private val emphasis = Regex("\\*\\*|`")
        private val none = setOf("", "-", "none", "nothing", "n/a", "no", "null")

        /** How a model parts a name from what follows when it forgets the bar. */
        private val loose = Regex("^(.{1,60}?)(?:\\s+[—–-]\\s+|[:：]\\s+)(.+)$")

        /** A line this short may still turn out to be a label. */
        private const val Undecided = 24

        private fun shown(text: String, max: Int) = ProgressLines.oneLine(text.replace(emphasis, ""), max).let { if (it.lowercase().trimEnd('.') in none) "" else it }

        /** [text] up to its last whole word, so that no word moves to the next line while it is written. */
        private fun whole(text: String): String {
            val end = text.indexOfLast { it.isWhitespace() }
            // Some languages have no spaces between words.
            return if (end >= 0 && text.length - end <= Undecided) text.substring(0, end) else text
        }

        private fun sentences(text: String): String {
            if (text.length <= NowMax) return text
            val end = sentenceEnd.findAll(text.take(NowMax)).lastOrNull()?.range?.last
            return if (end != null && end > NowMax / 3) text.take(end + 1) else text.take(NowMax - 1).trimEnd() + "…"
        }

        private fun change(text: String, open: Boolean): Change? {
            val bar = text.indexOf('|')
            val pair = if (bar >= 0) text.substring(0, bar) to text.substring(bar + 1) else if (open) return null else loose.find(text)?.destructured?.let { (name, what) -> name to what }
            val name = shown(pair?.first ?: "", 90)
            val what = shown((pair?.second ?: text).let { if (open) whole(it) else it }, 160)
            return if (what.isEmpty() && (name.isEmpty() || !open)) name.takeIf { it.isNotEmpty() }?.let { Change(null, it) } else Change(name.ifEmpty { null }, what)
        }

        private fun step(text: String): Step? {
            val bar = text.indexOf('|')
            val words = shown(if (bar >= 0) text.substring(0, bar) else text, 90)
            val message = (if (bar >= 0) cleanMessage(text.substring(bar + 1)) else "").ifEmpty { words }
            return if (words.isEmpty()) (if (message.isEmpty()) null else Step(ProgressLines.oneLine(message, 90), message)) else Step(words, message)
        }

        /**
         * Reads an answer, also one that is still being written unless it is [complete]. Its lines may come in any
         * order. Of the last one only what is certain is shown: a step can be touched, so it waits until it is whole.
         */
        fun read(answer: String, complete: Boolean): CatchUp {
            var now = ""
            var asks: String? = null
            val changed = ArrayList<Change>()
            val next = ArrayList<Step>()
            val rest = ArrayList<String>()
            // A label on a line of its own is for the lines below it.
            var under: Part? = null
            val lines = answer.replace("\r", "").split('\n')
            lines.forEachIndexed { index, raw ->
                val open = !complete && index == lines.lastIndex
                val line = raw.trim().replace(listMark, "").replace(lead, "")
                if (line.isEmpty() || line.startsWith("```")) return@forEachIndexed
                val found = label.find(line)
                val part = found?.let { parts.getValue(it.groupValues[1].lowercase()) }
                val text = found?.groupValues?.get(2) ?: line
                if (found != null) under = part.takeIf { text.isBlank() }
                if (text.isBlank() || found == null && open && line.length < Undecided) return@forEachIndexed
                when (part ?: under) {
                    Part.Now -> now = listOf(now, shown(if (open) whole(text) else text, Int.MAX_VALUE)).filter { it.isNotEmpty() }.joinToString(" ")
                    Part.Asks -> if (!open && asks == null) asks = shown(text, 200).ifEmpty { null }
                    Part.Changed -> change(text, open)?.let(changed::add)
                    Part.Next -> if (!open) step(text)?.let(next::add)
                    null -> rest += shown(if (open) whole(text) else text, Int.MAX_VALUE)
                }
            }
            return CatchUp(sentences(now), asks, changed.take(MostChanges), next.distinctBy { it.words }.take(MostSteps), rest.filter { it.isNotEmpty() }.joinToString("\n"))
        }

        private val place = Regex("(?::\\d+(?:-\\d+)?|#L\\d+)$")

        /** Which of the changed [files] a [name] means, or null when it is none of them or could be several. */
        fun file(name: String?, files: List<String>): String? {
            val asked = name?.replace(place, "")?.removePrefix("./")?.takeIf { '.' in it || '/' in it } ?: return null
            return files.find { it == asked } ?: files.filter { it.endsWith("/$asked") || asked.endsWith("/$it") }.distinct().singleOrNull()
        }
    }
}
