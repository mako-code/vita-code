package dev.mako.vita.protocol

import kotlinx.serialization.Serializable

/**
 * A place in a message that was written for the user and that is theirs to decide. The message holds nothing but plain
 * words: from [start] until [end] stands an answer or, for as long as nobody has given one, the question itself.
 */
@Serializable
data class Gap(
    val start: Int,
    val end: Int,
    /** What is asked, or null where the model left only words to confirm. */
    val question: String? = null,
    /** What could stand there, at most [MostAnswers]. */
    val answers: List<String> = emptyList(),
    /** The message proposes the first of [answers], and those words stand in it already. */
    val proposes: Boolean = false,
    /** The user has said what it is to be. It is known for as long as they may still go back to it. */
    val answered: Boolean = false,
    /** They said it when they were asked the same before, or have not come to the end of it. It counts, and they can still change it here. */
    val taken: Boolean = false,
) {
    /** Nobody has an answer yet, so its question stands there. */
    val open: Boolean get() = !answered && !proposes

    /** The message shows that it can be changed. What was answered on the card just now is settled. */
    val marked: Boolean get() = !answered || taken

    /** What stands there while the user has said nothing. */
    val unsaid: String get() = if (proposes) answers.first() else question.orEmpty()

    /** The form a model writes it in, with the words that stand there now. */
    fun raw(words: String): String {
        val parts = if (open) listOf(words) + answers else listOf(words) + listOfNotNull(question) + answers.filter { it != words }
        return parts.joinToString(" | ", "[", "]") { escape(it) }
    }

    companion object {
        const val MostAnswers = 3
    }
}

/** A message in plain words, and where in it something is left to the user. */
data class Gapped(val text: String, val gaps: List<Gap> = emptyList()) {
    companion object {
        /** For whoever has nothing to say yet. Every chat keeps a draft, so they share it. */
        val None = Gapped("")
    }
}

private const val Opens = "[［【"
private const val Bars = "|｜"

/** Longer than this and it is no gap but something the message says in brackets. */
private const val MostPlain = 120
private const val MostRaw = 600

private val asks = Regex("[?？؟\\u037e][\\s\"'”’»›」』)）*_.…。]*$")

/** Questions that need no mark, as they end in Japanese, Chinese and Korean. */
private val asksInWords = Regex("(?:か|かな|吗|呢|까|까요|나요)[。.\\s]*$")
private val bracketed = Regex("\\[[^\\[\\]\\n]{1,$MostPlain}]")

/** Everything in [text] that stands in brackets. A message that quotes one of these asks nothing with it. */
fun bracketsIn(text: String): Set<String> = if ('[' !in text) emptySet() else bracketed.findAll(text).mapTo(HashSet()) { it.value }

private class ReadGap(val end: Int, val words: String, val gap: Gap?)

/**
 * Reads what a model wrote. It marks a gap as `[what stands there | the question | other answers]`, where the question
 * itself comes first if there is nothing to propose. Every part but the first may be missing, and any may be in the
 * wrong place: a part that ends with a question mark is the question. What stands in [known] was there before, so its
 * brackets are the user's or the chat's own, and links, boxes to tick and code are none either.
 */
fun readGaps(raw: String, known: Set<String> = emptySet()): Gapped {
    if (raw.none { it in Opens }) return Gapped(raw)
    val code = codeRanges(raw, inline = true, open = true)
    val gaps = ArrayList<Gap>()
    val text = StringBuilder()
    var at = 0
    while (at < raw.length) {
        val found = if (raw[at] in Opens) gapAt(raw, at, code.any { at in it }, known) else null
        if (found == null) {
            text.append(raw[at++])
            continue
        }
        if (found.gap != null) gaps += found.gap.copy(start = text.length, end = text.length + found.words.length)
        text.append(found.words)
        at = found.end
    }
    return Gapped(text.toString(), gaps)
}

private fun gapAt(raw: String, at: Int, inCode: Boolean, known: Set<String>): ReadGap? {
    val before = raw.getOrNull(at - 1)
    if (before == '\\') return null
    val close = closing(raw, at)
    val inside = raw.substring(at + 1, if (close < 0) lineEnd(raw, at) else close)
    val end = if (close < 0) at + 1 + inside.length else close + 1
    if (inside.length > MostRaw || raw.substring(at, end) in known) return null
    val pieces = parts(inside)
    val marked = pieces.size > 1
    val said = pieces.map { unescape(it.trim()) }.filter { part -> part.any(Char::isLetterOrDigit) }
    if (said.isEmpty()) return if (marked && !inCode && inside.all { it.isWhitespace() || it in Bars }) ReadGap(end, "", null) else null
    val question = question(said, marked)
    // Code has bars and brackets of its own. Only what can be nothing else counts there.
    if (inCode && !(marked && question >= 0 && inside.any { it in Bars } && Regex("\\s[|｜]\\s").containsMatchIn(inside) && said[question].let { it.any(Char::isWhitespace) || it.any { letter -> letter > '\u02ff' } })) return null
    if (close < 0) {
        if (known.any { it.startsWith(raw.substring(at, end)) }) return null
        if (!marked && (end < raw.length || inside.length > MostPlain)) return null
    }
    if (!marked) {
        if (inside.length > MostPlain || raw[at] == '【' && question < 0) return null
        if (before != null && (before in 'a'..'z' || before in 'A'..'Z' || before in '0'..'9' || before in "_])!`")) return null
        if (inside.trim().let { it.equals("x", ignoreCase = true) || it.startsWith("!") || it.startsWith("^") } || raw.getOrNull(end) == '[') return null
    }
    if (linked(raw, end)) return null
    // It broke off, and nobody knows how its last part would have gone on.
    val whole = if (close < 0 && said.size > 1) said.dropLast(1) else said
    if (close < 0 && whole.size == 1 && said.size == 1 && question < 0) return ReadGap(end, whole[0] + "…?", Gap(0, 0, whole[0] + "…?"))
    val asked = if (question in whole.indices) whole[question] else null
    val answers = whole.filterIndexed { index, _ -> index != question }.map { part -> part.trimEnd('?', '？').trim().ifEmpty { part } }
        .distinctBy { it.lowercase() }.filter { it != asked }.take(Gap.MostAnswers)
    val proposes = question != 0
    return ReadGap(end, if (proposes) answers.first() else asked.orEmpty(), Gap(0, 0, asked, answers, proposes))
}

/** Which of [parts] is the question, or -1. Without a question mark only one that stands where questions do, and ends as they do. */
private fun question(parts: List<String>, marked: Boolean): Int {
    val sure = parts.indexOfFirst { asks.containsMatchIn(it) }
    if (sure >= 0 || !marked) return sure
    return parts.take(2).indexOfFirst { asksInWords.containsMatchIn(it) }
}

private fun lineEnd(raw: String, from: Int): Int = raw.indexOf('\n', from).let { if (it < 0) raw.length else it }

/** The end of a stretch of code that begins at [at], or [at] when nothing closes it on this line. */
private fun codeEnd(text: String, at: Int): Int {
    var run = at
    while (run < text.length && text[run] == '`') run++
    val close = text.indexOf(text.substring(at, run), run)
    return if (close < 0 || close > lineEnd(text, at)) at else close + run - at - 1
}

/** Where the bracket at [at] closes, past code and past brackets inside it, or -1. */
private fun closing(raw: String, at: Int): Int {
    val closes = if (raw[at] == '【') "】" else "]］"
    var deep = 0
    var next = at
    while (next < raw.length && next - at <= MostRaw + 1) {
        when (raw[next]) {
            '\n' -> return -1
            '\\' -> next++
            '`' -> next = codeEnd(raw, next)
            raw[at], '[' -> deep++
            in closes -> if (--deep == 0) return next
        }
        next++
    }
    return -1
}

/** [inside] at its bars. Those in code, in a link or behind a backslash part nothing. */
private fun parts(inside: String): List<String> {
    val all = ArrayList<String>()
    var from = 0
    var deep = 0
    var next = 0
    while (next < inside.length) {
        when (inside[next]) {
            '\\' -> next++
            '`' -> next = codeEnd(inside, next)
            '[' -> deep++
            ']' -> deep--
            in Bars -> if (deep <= 0) { all += inside.substring(from, next); from = next + 1 }
        }
        next++
    }
    return all + inside.substring(from.coerceAtMost(inside.length))
}

/** Whether an address follows at [end], which makes a link of what stands before it. */
private fun linked(raw: String, end: Int): Boolean {
    if (raw.getOrNull(end) != '(') return false
    val close = raw.indexOf(')', end)
    return close > end + 1 && (end until close).none { raw[it].isWhitespace() }
}

private fun escape(part: String): String {
    val out = StringBuilder()
    var next = 0
    while (next < part.length) {
        if (part[next] == '`') {
            val end = codeEnd(part, next)
            out.append(part, next, end + 1)
            next = end + 1
            continue
        }
        if (part[next] in Bars) out.append('\\')
        out.append(part[next++])
    }
    return out.toString()
}

private val escaped = Regex("\\\\([|｜])")
private fun unescape(part: String): String = part.replace(escaped, "$1")

// As a row of a list

/** Little words that only stand in a sentence, in every language of the app that has capitals. "and" and "or" are none: they stand between names too. */
private val sentenceWords = (
    "the a an this that these those them it its their his her my your our with without into onto from for to in on at by as of only all both each every everybody everyone nobody none no not yes which what who whom whose where when how why should " +
        "der die das den dem des ein eine einen einem einer diese dieser dieses mit ohne im am auf für von vom zu zum zur nur alle alles beide als nach vor bei sie es nicht ja nein welche welcher welches welchen welchem was wer wen wem wo wann wie soll sollen " +
        "el la los las un una unos unas del con sin en por para solo todos todas nada sí qué cuál cuáles quién dónde cuándo cómo " +
        "le les une du des avec sans dans pour seulement tous toutes rien oui non quel quelle quels quelles qui où quand comment " +
        "os as um uma do da dos das com sem em no na pelo pela só todos tudo sim não qual quais quem onde quando como " +
        "ze we na do bez dla tylko wszystkie wszystko od po jako tak nie który która które jaki jaka jakie kto kogo komu gdzie kiedy jak czy " +
        "на со без для по из только все всё от как да нет не этот эта это который которая какой какая какие кто кого кому где когда " +
        "en ett den det med utan för av till bara alla allt som ja nej vilken vilket vilka vem var när hur ska"
    ).split(' ').toSet()

/** Programs whose names begin a command. Those that are plain words of a language as well are not among them. */
private val programs = "npm npx pnpm yarn bun node deno git gh glab docker podman kubectl helm cargo rustc python python3 pip pip3 uv poetry ruby gem bundle rake java javac gradle gradlew mvn adb brew apt curl wget ssh scp rsync grep rg sed awk sudo bash zsh sh pytest jest vitest eslint prettier tsc vite expo xcodebuild terraform ansible psql mysql redis sqlite3 ffmpeg systemctl".split(' ').toSet()

/**
 * An answer or a question as it begins a line of its own. In the message it stands in the middle of a sentence and begins
 * small. It gets a capital only when it is sure to be plain words: a name, a command, a path or code stays as it is.
 */
fun onItsOwn(words: String): String {
    val first = words.takeWhile { !it.isWhitespace() }.trimEnd(',', '?', '？', '.', '!')
    if (first.isEmpty() || !first.all { it.isLetter() && it.isLowerCase() } || first in programs) return words
    if (words.any { it in "`$@#/\\=_{}<>*|" } || " -" in words || Regex("\\w\\.\\w|\\w\\(").containsMatchIn(words)) return words
    if (words.split(' ').none { word -> word.trim(',', '?', '.', '!') in sentenceWords }) return words
    return words.replaceFirstChar { it.titlecase() }
}

/** Whether a mark that ends a sentence stands at [at] right behind an open question, which has a mark of its own. One of them is enough to be shown. */
fun doubled(text: String, at: Int): Boolean = at in 1..text.lastIndex && text[at] in ".。" && text[at - 1] in "?？؟" && text.getOrNull(at + 1).let { it == null || it.isWhitespace() || it > '\u2e7f' }

// While the user writes

/** The one stretch in which two texts differ, as far to the end as it can lie. */
private fun difference(before: String, after: String): TextEdit {
    val shared = minOf(before.length, after.length)
    var start = 0
    while (start < shared && before[start] == after[start]) start++
    var tail = 0
    while (tail < shared - start && before[before.length - 1 - tail] == after[after.length - 1 - tail]) tail++
    return TextEdit(start, before.length - tail, after.substring(start, after.length - tail))
}

/** The same edit further to the front, for one that could as well have happened there: a letter typed beside its like. */
private fun TextEdit.beside(before: String, free: (TextEdit) -> Boolean): TextEdit {
    var edit = this
    while (!free(edit)) {
        if (edit.start == 0) return this
        val letter = before[edit.start - 1]
        edit = when {
            edit.insert.isNotEmpty() && edit.start == edit.end && edit.insert.last() == letter -> TextEdit(edit.start - 1, edit.end - 1, letter + edit.insert.dropLast(1))
            edit.insert.isEmpty() && edit.end > edit.start && before[edit.end - 1] == letter -> TextEdit(edit.start - 1, edit.end - 1, "")
            else -> return this
        }
    }
    return edit
}

private fun TextEdit.touches(gap: Gap, before: String): Boolean {
    if (start < gap.end && end > gap.start) return true
    if (start != end || insert.isEmpty()) return false
    // A letter right at a word makes another word of it.
    return start > gap.start && start < gap.end || start == gap.end && insert.first().isLetterOrDigit() && before[start - 1].isLetterOrDigit() ||
        start == gap.start && insert.last().isLetterOrDigit() && before[start].isLetterOrDigit()
}

/** Where these gaps of [before] stand in [after]. One whose own words were written over is none any more. */
fun List<Gap>.follow(before: String, after: String): List<Gap> {
    if (isEmpty() || before == after) return this
    val edit = difference(before, after).beside(before) { edit -> none { edit.touches(it, before) } }
    val by = edit.insert.length - (edit.end - edit.start)
    return mapNotNull { gap ->
        when {
            edit.touches(gap, before) -> null
            edit.end <= gap.start -> gap.copy(start = gap.start + by, end = gap.end + by)
            else -> gap
        }
    }
}

/**
 * What an edit has to become so that no question is ever cut in half. It stands there for words that are still missing,
 * so whatever is typed into it takes its whole place, and deleting a part of it deletes it.
 */
fun wholeGaps(before: String, after: String, gaps: List<Gap>): TextEdit? {
    val open = gaps.filter { it.open }
    if (open.isEmpty() || before == after) return null
    val edit = difference(before, after).beside(before) { edit -> open.none { edit.start < it.end && edit.end > it.start || edit.start == edit.end && edit.start > it.start && edit.start < it.end } }
    return wholeGaps(edit, open)
}

/** Keep an exact replacement intact even when both answers begin with the same word. */
fun wholeGaps(edit: TextEdit, gaps: List<Gap>): TextEdit? {
    var from = edit.start
    var to = edit.end
    for (gap in gaps) {
        if (!gap.open) continue
        val inside = if (edit.start == edit.end) gap.start < edit.start && edit.start < gap.end else gap.start < edit.end && gap.end > edit.start
        if (inside) { from = minOf(from, gap.start); to = maxOf(to, gap.end) }
    }
    return if (from == edit.start && to == edit.end) null else TextEdit(from, to, edit.insert)
}
