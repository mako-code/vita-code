package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement

/**
 * The whitespace of JavaScript's `trim` and `\s`, for use inside a character class. The JVM and
 * Android disagree with it, and with each other, on what `\s` and `.` match.
 */
internal const val ToolSpace = """\u0009-\u000D\u0020\u00A0\u1680\u2000-\u200A\u2028\u2029\u202F\u205F\u3000\uFEFF"""

/** What `.` matches in JavaScript. */
internal const val ToolAnyChar = """[^\n\r\u2028\u2029]"""

private fun Char.isToolSpace(): Boolean = when (this) {
    in '\u0009'..'\u000D', ' ', '\u00A0', '\u1680', in '\u2000'..'\u200A',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    else -> false
}

internal fun String.toolTrim(): String = trim { it.isToolSpace() }

/** The trimmed text, or null when nothing is left. */
internal fun String?.toolText(): String? = this?.toolTrim()?.takeIf { it.isNotEmpty() }

internal fun JsonElement?.toolText(): String? = str().toolText()

/** Drops one of [words] from the end, with the space that must come before it. */
internal fun String.toolWithoutLastWord(vararg words: String): String {
    val text = toolTrim()
    val word = words.firstOrNull { text.endsWith(it, ignoreCase = true) } ?: return text
    val rest = text.dropLast(word.length)
    return if (rest.lastOrNull()?.isToolSpace() == true) rest.toolTrim() else text
}
