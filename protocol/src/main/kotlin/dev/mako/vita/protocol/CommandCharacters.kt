package dev.mako.vita.protocol

// Android and the desktop JVM disagree on what \s, \w and \d match, and neither matches JavaScript.
// The command parser therefore names its character classes here and never uses those escapes.

/** Stands for "past the end". The parser never looks for this character. */
internal const val COMMAND_END = '\uFFFF'

/** JavaScript's `\s`, as a regex character class body. */
internal const val COMMAND_SPACE_CLASS =
    "\\t\\n\\u000B\\u000C\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"

/** What JavaScript's `\s` and `trim()` treat as space. */
internal fun Char.isCommandSpace(): Boolean = when {
    this == ' ' || this in '\t'..'\r' -> true
    this < '\u00A0' -> false
    else -> this == '\u00A0' || this == '\u1680' || this in '\u2000'..'\u200A' || this == '\u2028' ||
        this == '\u2029' || this == '\u202F' || this == '\u205F' || this == '\u3000' || this == '\uFEFF'
}

internal fun Char.isCommandLineBreak(): Boolean = this == '\n' || this == '\r' || this == '\u2028' || this == '\u2029'

internal fun Char.isCommandLetter(): Boolean = this in 'a'..'z' || this in 'A'..'Z'

internal fun Char.isCommandDigit(): Boolean = this in '0'..'9'

/** The first character of a shell variable name. */
internal fun Char.isCommandNameStart(): Boolean = isCommandLetter() || this == '_'

/** A later character of a shell variable name, which is also JavaScript's `\w`. */
internal fun Char.isCommandNamePart(): Boolean = isCommandNameStart() || isCommandDigit()

/**
 * Lower case as a JavaScript regex with the `i` and `u` flags folds it. Those flags also fold the
 * long s and the Kelvin sign onto ASCII letters.
 */
internal fun Char.commandFold(): Char = when (this) {
    in 'A'..'Z' -> this + 32
    '\u017F' -> 's'
    '\u212A' -> 'k'
    else -> this
}

internal fun String.commandChar(index: Int): Char = if (index in indices) this[index] else COMMAND_END

/** `slice` with JavaScript's tolerance for bounds that are out of range or reversed. */
internal fun String.commandSlice(start: Int, end: Int = length): String {
    val to = end.coerceIn(0, length)
    val from = start.coerceIn(0, length)
    return if (from >= to) "" else substring(from, to)
}

internal fun String.skipCommandSpace(start: Int): Int {
    var at = start
    while (at < length && this[at].isCommandSpace()) at++
    return at
}

internal fun String.skipCommandName(start: Int): Int {
    if (!commandChar(start).isCommandNameStart()) return start
    var at = start + 1
    while (at < length && this[at].isCommandNamePart()) at++
    return at
}

internal fun String.commandTrimStart(): String = substring(skipCommandSpace(0))

internal fun String.commandTrim(): String {
    val start = skipCommandSpace(0)
    var end = length
    while (end > start && this[end - 1].isCommandSpace()) end--
    return substring(start, end)
}

/** The last segment of a path written with either separator. */
internal fun String.commandBaseName(): String = substring(indexOfLast { it == '/' || it == '\\' } + 1)

internal fun String.hasCommandSpace(): Boolean = any { it.isCommandSpace() }

internal fun String.hasCommandPathSeparator(): Boolean = any { it == '/' || it == '\\' }
