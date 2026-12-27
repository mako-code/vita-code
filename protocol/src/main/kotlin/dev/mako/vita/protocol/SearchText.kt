package dev.mako.vita.protocol

import java.text.Normalizer
import java.util.LinkedHashMap

/** Text prepared for matching. Folding keeps every character in place, so a match reads back into the source. */
internal class SearchField(source: String) {
    val text: String = foldInPlace(source)
    val starts: BooleanArray = wordStarts(source)

    fun wordEnd(from: Int): Int {
        var at = from + 1
        while (at < text.length && !starts[at] && text[at].isLetterOrDigit()) at++
        return at
    }

    /** Past the whole run of letters, across joins such as the one in "GitHub". */
    fun runEnd(from: Int): Int {
        var at = from + 1
        while (at < text.length && text[at].isLetterOrDigit()) at++
        return at
    }

    companion object {
        internal val cache = SearchFieldCache()
        fun of(source: String): SearchField = cache[source]
    }
}

/** Titles are small. Search excerpts and paths can be long, so a count limit alone
 * would let a few large searches displace all other working data in the app. */
internal class SearchFieldCache(private val entries: Int = 8_000, private val characters: Int = 512 * 1024) {
    private val fields = LinkedHashMap<String, SearchField>(256, 0.75f, true)
    private var used = 0

    operator fun get(source: String): SearchField {
        if (source.length > minOf(characters, 8_192)) return SearchField(source)
        synchronized(fields) { fields[source]?.let { return it } }
        // Folding a long Unicode string must not block another thread reading a title.
        val next = SearchField(source)
        synchronized(fields) {
            fields[source]?.let { return it }
            fields[source] = next
            used += source.length
            if (used > characters || fields.size > entries) {
                val keys = fields.keys.iterator()
                while (used > characters || fields.size > entries) {
                    used -= keys.next().length
                    keys.remove()
                }
            }
        }
        return next
    }

    fun clear() = synchronized(fields) {
        fields.clear()
        used = 0
    }
}

fun clearSearchCache() = SearchField.cache.clear()

private val strokes = mapOf('ł' to 'l', 'ø' to 'o', 'đ' to 'd', 'ð' to 'd', 'ħ' to 'h', 'ı' to 'i')

private fun fold(char: Char): Char {
    if (char < '\u0080') return char.lowercaseChar()
    if (char == '‘' || char == '’') return '\''
    val plain = Normalizer.normalize(char.toString(), Normalizer.Form.NFKD).filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.lowercase()
    val folded = plain.singleOrNull() ?: return char
    return if (folded == 'ς') 'σ' else strokes[folded] ?: folded
}

internal fun foldInPlace(text: String): String = String(CharArray(text.length) { fold(text[it]) })

/** [text] for comparing names: without case and accents, also where an accent is stored as a character of its own. */
fun foldText(text: String): String = foldInPlace(Normalizer.normalize(text, Normalizer.Form.NFC))

private fun cjk(char: Char) = when (Character.UnicodeScript.of(char.code)) {
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HANGUL -> true
    else -> false
}

private fun wordStarts(source: String) = BooleanArray(source.length) { at ->
    val char = source[at]
    if (!char.isLetterOrDigit()) return@BooleanArray false
    val before = source.getOrNull(at - 1) ?: return@BooleanArray true
    // The "s" of a possessive starts no word.
    if ((before == '\'' || before == '’') && source.getOrNull(at - 2)?.isLetterOrDigit() == true) return@BooleanArray false
    !before.isLetterOrDigit() || before.isDigit() != char.isDigit() || (before.isLowerCase() && char.isUpperCase()) ||
        (before.isUpperCase() && char.isUpperCase() && source.getOrNull(at + 1)?.isLowerCase() == true) || cjk(char)
}

private const val Quotes = "\"'`“”‘’"
private fun isDoubleQuote(char: Char) = char == '"' || char == '“' || char == '”'

/** Double quotes around the whole query ask for its words together, as typed. */
private fun isExact(query: String): Boolean = query.trim().let { it.length > 2 && isDoubleQuote(it.first()) && isDoubleQuote(it.last()) }

private fun unwrap(query: String) = query.trim { it.isWhitespace() || it in Quotes }

private val wordGap = Regex("\\s+")

/** The query as it is matched: folded, one space between words, in straight quotes when it is exact. */
fun foldQuery(query: String): String {
    val words = foldInPlace(Normalizer.normalize(unwrap(query), Normalizer.Form.NFC)).split(wordGap).filter { it.isNotEmpty() }.joinToString(" ")
    return if (words.isNotEmpty() && isExact(query)) "\"$words\"" else words
}

/** Whether servers can search messages for this: they need a word of three letters, or two in Chinese, Japanese or Korean. */
fun searchesMessages(query: String): Boolean = unwrap(query).split(wordGap).any { word -> word.length >= 3 || (word.length == 2 && word.any(::cjk)) }

internal val fillers = setOf("a", "an", "and", "for", "in", "of", "on", "the", "to", "with")

internal const val WholeName = 1.5

/** One text a thread can match by. */
internal class WeightedField(val value: String, val weight: Double, val midWord: Boolean = false, val context: Boolean = false)

internal class FieldMatch(val quality: Double, val wholeWords: Boolean, val strong: Boolean, val inFirst: Boolean)

private fun sameSlice(a: String, aFrom: Int, b: String, bFrom: Int, length: Int) = a.regionMatches(aFrom, b, bFrom, length)

/** One swap, or one wrong, missing or extra letter. */
private fun oneEdit(left: String, right: String, start: Int, length: Int, swapOnly: Boolean): Boolean {
    var at = 0
    while (at < left.length && at < length && left[at] == right[start + at]) at++
    if (at == left.length && at == length) return !swapOnly
    val swapped = left.length == length && at + 1 < length && left[at] == right[start + at + 1] && left[at + 1] == right[start + at] &&
        sameSlice(left, at + 2, right, start + at + 2, length - at - 2)
    if (swapOnly) return swapped
    return when (left.length - length) {
        0 -> swapped || sameSlice(left, at + 1, right, start + at + 1, maxOf(0, length - at - 1))
        1 -> sameSlice(left, at + 1, right, start + at, length - at)
        -1 -> sameSlice(left, at, right, start + at + 1, left.length - at)
        else -> false
    }
}

private fun typo(field: SearchField, token: String): Boolean {
    val short = token.length <= 4
    for (start in field.text.indices) {
        if (!field.starts[start]) continue
        // People rarely mistype the first letter, so a typo keeps it or swaps it with the second.
        val kept = field.text[start] == token[0] || (token.length > 3 && field.text[start] == token[1] && field.text.getOrNull(start + 1) == token[0])
        if (!kept) continue
        val length = field.runEnd(start) - start
        if (token.length <= length && oneEdit(token, field.text, start, token.length, short)) return true
        if (!short && token.length - 1 <= length && oneEdit(token, field.text, start, token.length - 1, false)) return true
        if (token.length + 1 <= length && oneEdit(token, field.text, start, token.length + 1, false)) return true
    }
    return false
}

/** Words typed together: "gomod" finds "go mod". */
private fun joined(field: SearchField, token: String): Boolean {
    val first = field.starts.indexOfFirst { it }
    for (start in field.text.indices) {
        if (!field.starts[start] || field.text[start] != token[0]) continue
        var at = start
        var used = 0
        val runs = ArrayList<IntRange>()
        while (used < token.length && at < field.text.length) {
            val end = field.wordEnd(at)
            val length = minOf(end - at, token.length - used)
            if (!sameSlice(token, used, field.text, at, length)) break
            runs += at until at + length
            used += length
            at = end
            while (at < field.text.length && !field.starts[at]) at++
        }
        if (used < token.length || runs.size < 2) continue
        val last = runs.last()
        // Short words with a short end are noise inside a title, but fine at its start.
        if (last.last + 1 == field.wordEnd(last.first) || last.count() >= 3 || start == first || runs.dropLast(1).all { it.count() >= 3 }) return true
    }
    return false
}

private fun matchToken(field: SearchField, token: String, typos: Boolean, primary: Boolean, midWord: Boolean): Double {
    var best = 0.0
    val ownBoundary = !token[0].isLetterOrDigit()
    var at = field.text.indexOf(token)
    while (at >= 0) {
        val end = at + token.length
        if (field.starts[at] || ownBoundary) {
            if (end >= field.text.length || field.starts[end] || !field.text[end].isLetterOrDigit()) return 1.0
            best = maxOf(best, 0.7 + 0.2 * token.length / (field.runEnd(end - 1) - at))
        } else if (midWord && token.length >= 4 && best == 0.0) {
            best = 0.3
        }
        at = field.text.indexOf(token, at + 1)
    }
    if (best <= 0.3 && primary && token.length >= 2 && joined(field, token)) return 0.6
    if (best > 0.3 || !typos || token.length < 3 || token.none { it.isLetter() }) return best
    return if (typo(field, token)) 0.45 else best
}

/** Shared by all rows and both passes of one search. The matcher belongs to one field at a time. */
internal class SearchTerms(val value: String) {
    val exact = value.startsWith('"')
    val tokens = value.trim('"').split(' ').filter { it.isNotEmpty() }
    val fillersOptional = tokens.any { it !in fillers }
    private val phrase = if (exact && tokens.isNotEmpty()) Regex(tokens.joinToString("\\s+") { Regex.escape(it) }).toPattern() else null

    fun range(field: SearchField): IntRange? {
        val match = phrase?.matcher(field.text) ?: return null
        while (match.find()) {
            val start = match.start()
            val end = match.end()
            if ((field.starts[start] || !field.text[start].isLetterOrDigit()) &&
                (end >= field.text.length || field.starts[end] || !field.text[end].isLetterOrDigit())) return start until end
        }
        return null
    }
}

/** Every word must match some field. The first field is the title. */
internal fun matchFields(query: String, fields: List<WeightedField>, typos: Boolean): FieldMatch? =
    matchFields(SearchTerms(query), fields, typos)

internal fun matchFields(terms: SearchTerms, fields: List<WeightedField>, typos: Boolean): FieldMatch? {
    val query = terms.value
    if (terms.tokens.isEmpty() || fields.isEmpty()) return null
    if (terms.exact) {
        var best = Double.NEGATIVE_INFINITY
        var title: IntRange? = null
        fields.forEachIndexed { index, field ->
            if (field.value.isEmpty()) return@forEachIndexed
            val hit = terms.range(SearchField.of(field.value)) ?: return@forEachIndexed
            best = maxOf(best, field.weight)
            if (index == 0) title = hit
        }
        if (best == Double.NEGATIVE_INFINITY) return null
        val at = title
        val bonus = when {
            at != null && at.first == 0 && at.last + 1 == fields[0].value.length -> WholeName - 1
            at != null && terms.tokens.size > 1 -> 0.25
            else -> 0.0
        }
        return FieldMatch(best + bonus, best >= 1.0, strong = true, inFirst = at != null)
    }
    val tokens = terms.tokens
    val fillersOptional = terms.fillersOptional
    var total = 0.0
    var counted = 0
    var whole = true
    var strong = true
    var inFirst = false
    for (token in tokens) {
        var best = 0.0
        var atStart = false
        fields.forEachIndexed { index, field ->
            if (field.value.isEmpty()) return@forEachIndexed
            val score = matchToken(SearchField.of(field.value), token, typos, index == 0, field.midWord)
            if (score == 0.0) return@forEachIndexed
            if (index == 0) inFirst = true
            if (score >= 0.7 && !field.context) atStart = true
            best = maxOf(best, score * field.weight)
        }
        if (best == 0.0) {
            if (fillersOptional && token in fillers) continue
            return null
        }
        strong = strong && atStart
        total += best
        counted++
        if (token in fillers) whole = whole && fillersOptional else whole = whole && token.length >= 3 && best >= 1.0
    }
    var quality = total / counted
    val title = SearchField.of(fields[0].value).text
    if (title == query) quality += WholeName - 1 else if (tokens.size > 1 && query in title) quality += 0.25
    return FieldMatch(quality, whole, strong, inFirst)
}

/** Whether every word but the filler is found in this text, for lists that filter without ranking. */
fun matchesText(query: String, text: String): Boolean = foldQuery(query).let { it.isEmpty() || matchFields(it, listOf(WeightedField(text, 1.0, midWord = true)), typos = false) != null }

/** Where the words of [query] start in an excerpt, to mark them. */
fun markedRanges(query: String, text: String): List<IntRange> {
    val folded = foldQuery(query)
    if (folded.isEmpty()) return emptyList()
    val field = SearchField.of(text)
    if (folded.startsWith('"')) return listOfNotNull(SearchTerms(folded).range(field))
    val tokens = folded.split(" ").let { all -> all.filter { it !in fillers }.ifEmpty { all } }
    val hits = tokens.flatMap { token ->
        val every = generateSequence(field.text.indexOf(token)) { field.text.indexOf(token, it + 1) }.takeWhile { it >= 0 }.toList()
        every.filter { field.starts[it] }.ifEmpty { if (token.length >= 4) every else emptyList() }.map { it until it + token.length }
    }.sortedBy { it.first }
    val merged = ArrayList<IntRange>()
    for (hit in hits) {
        val last = merged.lastOrNull()
        if (last != null && hit.first <= last.last + 1) merged[merged.lastIndex] = last.first..maxOf(last.last, hit.last) else merged += hit
    }
    return merged
}

/**
 * Where [query] stands in [text], for marking it. Case does not count, and neither does how a dotted capital I,
 * a K or a quote was typed. The I can be stored as two characters, so a hit can be longer than the query.
 */
fun findOccurrences(text: String, query: String): List<IntRange> = buildList { WordsToFind(query).each(text) { start, end -> add(start until end) } }

/** What [findOccurrences] looks for, made once for many texts. Only for one thread at a time. */
class WordsToFind(query: String) {
    private val matcher = pattern(query)?.toPattern()?.matcher("")

    fun each(text: String, hit: (start: Int, end: Int) -> Unit) {
        val found = matcher?.reset(text) ?: return
        while (found.find()) hit(found.start(), found.end())
    }
}

private fun pattern(query: String): Regex? {
    val words = query.trim().replace("I\u0307", "i").replace('\u0130', 'i').split(wordGap).filter { it.isNotEmpty() }
    if (words.isEmpty()) return null
    val pattern = words.joinToString("\\s+") { word ->
        word.map { char ->
            when (char) {
                'i', 'I' -> "(?:i\u0307?|\u0130)"
                'k', 'K' -> "[k\u212a]"
                '\'', '‘', '’' -> "['‘’]"
                '"', '“', '”' -> "[\"“”]"
                else -> Regex.escape(char.toString())
            }
        }.joinToString("")
    }
    return Regex(pattern, RegexOption.IGNORE_CASE)
}
