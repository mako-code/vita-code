package dev.mako.vita.protocol

// Where a text may be cut. What a reader sees as one letter can be several characters.

private const val Joiner = '\u200d'

private fun isMark(code: Int) = when (Character.getType(code).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
}

private fun isFlagHalf(code: Int) = code in 0x1F1E6..0x1F1FF

/** Signs that take the vowel from a letter, so that it is written as one with the next. Khmer and Thai have none. */
private val linkers = setOf(0x094D, 0x09CD, 0x0ACD, 0x0B4D, 0x0C4D, 0x0D4D, 0x1039)
private const val SinhalaLinker = 0x0DCA

/** Whether the characters on both sides of [at] are one letter, one flag or one emoji. */
private fun joined(text: String, at: Int): Boolean {
    if (at <= 0 || at >= text.length) return false
    if (Character.isSurrogatePair(text[at - 1], text[at])) return true
    val before = text.codePointBefore(at)
    val next = text.codePointAt(at)
    return when {
        isMark(next) || text[at] == Joiner || text[at - 1] == Joiner -> true
        // Skin tones, and the letters a flag such as Scotland's is spelled with.
        next in 0x1F3FB..0x1F3FF || next in 0xE0020..0xE007F -> true
        // The vowel "am" of Thai and Lao, also as the two characters it can be stored as.
        next == 0x0E33 || next == 0x0EB3 || before == 0x0E4D && next == 0x0E32 || before == 0x0ECD && next == 0x0EB2 -> true
        before in linkers -> Character.isLetter(next)
        before == SinhalaLinker -> text.getOrNull(at - 2) == Joiner
        // Korean stored letter by letter.
        next in 0x1160..0x11FF -> before in 0x1100..0x11FF || before in 0xAC00..0xD7A3
        isFlagHalf(before) && isFlagHalf(next) -> {
            var halves = 0
            var from = at
            while (from >= 2 && isFlagHalf(text.codePointBefore(from))) { halves++; from -= 2 }
            halves % 2 == 1
        }
        else -> false
    }
}

/** The last place up to [limit] where [text] can end. A first letter longer than that is cut, so that something is left. */
fun letterEnd(text: String, limit: Int): Int {
    if (limit >= text.length) return text.length
    var at = limit
    while (joined(text, at)) at--
    return if (at > 0 || limit <= 0) at.coerceAtLeast(0) else if (Character.isSurrogatePair(text[limit - 1], text[limit])) limit - 1 else limit
}

/** The first place from [from] on where [text] can begin. */
fun letterStart(text: String, from: Int): Int {
    var at = from.coerceIn(0, text.length)
    while (joined(text, at)) at++
    return at
}
