package dev.mako.vita.protocol

import java.util.Locale

/** Codes that name the same spoken language. Speech services say Mandarin where phones say Chinese. */
private fun spoken(tag: String): String = when (val code = Locale.forLanguageTag(tag.replace('_', '-')).language) {
    "cmn" -> "zh"
    "iw" -> "he"
    "in" -> "id"
    "nb", "nn" -> "no"
    else -> code
}

/**
 * The tag in [offered] that fits [wanted] best: the same tag, then the same script and region, then the
 * same language. Null when the language is not there at all.
 */
fun matchSpeechLanguage(wanted: String, offered: Collection<String>): String? {
    offered.find { it.equals(wanted, ignoreCase = true) }?.let { return it }
    val asked = Locale.forLanguageTag(wanted)
    val same = offered.filter { spoken(it) == spoken(wanted) }
    fun score(tag: String): Int {
        val locale = Locale.forLanguageTag(tag.replace('_', '-'))
        return (if (asked.country.isNotEmpty() && locale.country == asked.country) 2 else 0) + (if (asked.script.isNotEmpty() && locale.script == asked.script) 1 else 0)
    }
    return same.maxByOrNull(::score)
}

private val unspaced = setOf(
    Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI,
    Character.UnicodeScript.LAO, Character.UnicodeScript.KHMER, Character.UnicodeScript.MYANMAR,
)

/** What a recogniser has understood so far. Finished parts stay, the part still being spoken can change. */
class SpokenText {
    private var done = ""
    private var open = ""

    val text: String get() = join(done, open)

    fun hearing(part: String) {
        open = part.trim()
    }

    /** Ends a part. An empty [part] keeps what was heard of it, because a late failure must not lose words. */
    fun finish(part: String) {
        done = join(done, part.trim().ifEmpty { open })
        open = ""
    }

    private fun join(left: String, right: String): String = when {
        left.isEmpty() || right.isEmpty() -> left + right
        Character.UnicodeScript.of(left.codePointBefore(left.length)) in unspaced || Character.UnicodeScript.of(right.codePointAt(0)) in unspaced -> left + right
        else -> "$left $right"
    }
}
