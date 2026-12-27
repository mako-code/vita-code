package dev.mako.vita.protocol

/**
 * A message whose chips and gaps were set aside, so that an agent can rewrite the words around them. Each
 * leaves a stand-in with its name, such as `⟦1: note.txt⟧`, and [restore] puts them back whole.
 */
class SetAside internal constructor(val text: String, private val parts: List<Part>) {
    /** [source] comes back in its place. A [chip] is something the user put in, so it may not be lost. */
    internal class Part(val start: Int, val end: Int, val source: String, val label: String, val chip: Boolean)

    /** [answer] with everything in it again, for [readGaps]. A chip that the answer lost stands at its end, and nothing stands there twice. */
    fun restore(answer: String): String {
        if (parts.isEmpty()) return answer
        val placed = HashSet<Int>()
        val back = standIn.replace(answer) { match ->
            val index = match.groupValues[1].toIntOrNull()?.minus(1)
            val part = index?.let(parts::getOrNull)
            if (part == null) match.groupValues[2].trim() else if (placed.add(index)) part.source else part.label
        }
        val lost = parts.filterIndexed { index, part -> part.chip && index !in placed }
        return if (lost.isEmpty()) back else back.trimEnd() + lost.joinToString("") { " ${it.source}" } + " "
    }
}

private val standIn = Regex("⟦\\s*(\\d+)\\s*:?([^⟦⟧\\n]*)⟧")

fun setAside(text: String, skills: Map<String, String> = emptyMap(), models: Map<String, String> = emptyMap(), gaps: List<Gap> = emptyList()): SetAside {
    val left = gaps.filter { it.marked }.map { gap -> text.substring(gap.start, gap.end).let { SetAside.Part(gap.start, gap.end, gap.raw(it), plainComposerText(it, models), chip = false) } }
    val chips = composerTokens("$text ", skills, models).filter { chip -> chip.end <= text.length && left.none { chip.start < it.end && chip.end > it.start } }
        .map { SetAside.Part(it.start, it.end, it.source, it.label, chip = true) }
    val parts = (chips + left).sortedBy { it.start }
    if (parts.isEmpty()) return SetAside(text, parts)
    var at = 0
    val words = buildString {
        parts.forEachIndexed { index, part ->
            append(text, at, part.start).append("⟦${index + 1}: ${part.label.filter { it != '⟦' && it != '⟧' && it != '\n' }.take(60)}⟧")
            at = part.end
        }
        append(text, at, text.length)
    }
    return SetAside(words, parts)
}

/** Whether there are words to rewrite, and not only chips or a command. */
fun hasWords(text: String): Boolean {
    if (isSlashCommand(text, 0)) return false
    return standIn.replace(setAside(text).text, "").any(Char::isLetterOrDigit)
}

/** Words that stand in both texts in the same order: from [before] until [beforeEnd], and from [after] until [afterEnd]. */
data class KeptWords(val before: Int, val beforeEnd: Int, val after: Int, val afterEnd: Int)

private val word = Regex("\\S+")

/**
 * What a rewritten text keeps, word by word, so that kept words can move to their new place. Empty when the
 * texts are too long for it, and then one simply fades into the other.
 */
fun keptWords(before: String, after: String): List<KeptWords> {
    val old = word.findAll(before).toList()
    val new = word.findAll(after).toList()
    if (old.isEmpty() || new.isEmpty() || old.size.toLong() * new.size > 1_000_000) return emptyList()
    val lengths = Array(old.size + 1) { ShortArray(new.size + 1) }
    for (i in old.indices.reversed()) for (j in new.indices.reversed()) {
        lengths[i][j] = if (old[i].value == new[j].value) (lengths[i + 1][j + 1] + 1).toShort() else maxOf(lengths[i + 1][j], lengths[i][j + 1])
    }
    val kept = ArrayList<KeptWords>()
    var i = 0
    var j = 0
    while (i < old.size && j < new.size) {
        when {
            old[i].value == new[j].value -> {
                kept += KeptWords(old[i].range.first, old[i].range.last + 1, new[j].range.first, new[j].range.last + 1)
                i++
                j++
            }
            lengths[i + 1][j] >= lengths[i][j + 1] -> i++
            else -> j++
        }
    }
    return kept
}
