package dev.mako.vita.protocol

/** Nested syntax past this depth is not looked into, which also bounds the recursion. */
internal const val COMMAND_SHELL_MAX_NESTING = 256

// Operands such as `${a:-${b:-…}}` take several stack frames a level, and phone threads have small stacks.
private const val MAX_GATHER_NESTING = 64

/**
 * How many characters one scanner may read ahead for closers that turn out to be missing. Real commands stay
 * far below it; without it, thousands of unclosed openers would each scan to the end.
 */
private const val MAX_WASTED_LOOKAHEAD = 500_000

/** The source range of a script inside `$(…)`, backticks or `<(…)`. */
internal class CommandShellRegion(val start: Int, val end: Int, val closed: Boolean, val depth: Int)

/** A piece of a word. [value] is what it contributes to the word once quotes are resolved. */
internal class CommandShellPart(
    val kind: Kind,
    val start: Int,
    val end: Int,
    val value: String,
    val children: List<CommandShellPart> = emptyList(),
) {
    enum class Kind { Literal, SingleQuoted, DoubleQuoted, AnsiQuoted, Expansion }
}

internal fun isShellMeta(ch: Char): Boolean = when (ch) {
    '|', '&', ';', '(', ')', '<', '>', ' ', '\t', '\n' -> true
    else -> false
}

private fun isShellSpecial(ch: Char): Boolean = when (ch) {
    '\\', '\'', '"', '$', '`', '{' -> true
    else -> false
}

/** Recognises `name=`, `name+=` and `name[index]=` at the start of a word that arrives in pieces. */
private class CommandAssignmentMatcher {
    private enum class State { Start, Name, Index, AfterIndex, AfterPlus, Matched, No }

    private var state = State.Start
    private var brackets = 0
    var operatorAt = -1
        private set
    val inIndex get() = state == State.Index

    fun feed(source: String, start: Int, end: Int) {
        for (at in start until end) {
            val ch = source[at]
            when (state) {
                State.Start -> state = if (ch.isCommandNameStart()) State.Name else State.No
                State.Index -> {
                    if (ch == '[') brackets++
                    if (ch == ']' && --brackets == 0) state = State.AfterIndex
                }
                State.Matched, State.No -> return
                else -> when {
                    state == State.Name && ch.isCommandNamePart() -> Unit
                    state == State.Name && ch == '[' -> {
                        state = State.Index
                        brackets = 1
                    }
                    state != State.AfterPlus && ch == '+' -> state = State.AfterPlus
                    ch == '=' -> {
                        state = State.Matched
                        operatorAt = at
                    }
                    else -> state = State.No
                }
            }
        }
    }

    /** Quotes and expansions may only appear inside an index. */
    fun feedSpecial() {
        if (state != State.Index && state != State.Matched) state = State.No
    }
}

/**
 * Reads bash words and finds where nested syntax ends, within `[start, end)` of [source]. With [regions] it
 * also gathers the nested scripts it passes, in order, and the parts of the words it reads.
 */
internal class CommandShellScanner(
    val source: String,
    start: Int,
    private var end: Int,
    private val closedByParen: Boolean = false,
    private var depth: Int = 0,
    private val regions: MutableList<CommandShellRegion>? = null,
) {
    var pos = start

    val limit: Int get() = end

    /** Set when something was left open or nested too deeply. */
    var failed = false

    private var nesting = 0
    private var wastedLookahead = 0

    private fun at(index: Int): Char = source.commandChar(index)

    /** The character at [index], or [COMMAND_END] when that is outside the window. */
    private fun inside(index: Int): Char = if (index < end) source.commandChar(index) else COMMAND_END

    private fun lineEnd(from: Int): Int {
        var at = from
        while (at < end && source[at] != '\n') at++
        return at
    }

    private fun skipContinuations(from: Int, limit: Int): Int {
        var at = from
        while (at + 1 < limit && at(at) == '\\' && at(at + 1) == '\n') at += 2
        return at
    }

    /** Skips spaces, tabs and line continuations. */
    fun skipBlanks(newlines: Boolean = false) {
        while (pos < end) {
            val ch = source[pos]
            if (ch == ' ' || ch == '\t' || (newlines && ch == '\n')) pos++
            else if (ch == '\\' && inside(pos + 1) == '\n') pos += 2
            else return
        }
    }

    fun skipComment() {
        pos = lineEnd(pos)
    }

    // region Finding where quotes and brackets end. `pos` starts after the opening character.

    private inline fun nested(block: () -> Unit) {
        if (nesting >= COMMAND_SHELL_MAX_NESTING) {
            failed = true
            pos = end
            return
        }
        nesting++
        block()
        nesting--
    }

    private fun skipSingleQuoted(): Boolean {
        while (pos < end && source[pos] != '\'') pos++
        if (pos >= end) return false
        pos++
        return true
    }

    private fun skipBackticks(): Boolean {
        while (pos < end && source[pos] != '`') pos += if (source[pos] == '\\') 2 else 1
        if (pos >= end) {
            pos = end
            return false
        }
        pos++
        return true
    }

    private fun skipDoubleQuoted() = nested {
        while (pos < end) {
            when (source[pos]) {
                '"' -> {
                    pos++
                    return@nested
                }
                '\\' -> pos += 2
                '`' -> {
                    pos++
                    skipBackticks()
                }
                '$' -> when (inside(pos + 1)) {
                    '(' -> {
                        pos += 2
                        if (!skipParens()) failed = true
                    }
                    '{' -> {
                        pos += 2
                        skipQuotedBraces()
                    }
                    else -> pos++
                }
                else -> pos++
            }
        }
        pos = end
    }

    private fun skipQuotedBraces() {
        var open = 1
        while (pos < end) {
            val ch = source[pos++]
            when (ch) {
                '}' -> if (--open == 0) return
                '{' -> if (at(pos - 2) == '$') open++
                '\\' -> pos++
                '\'' -> skipSingleQuoted()
                '"' -> skipDoubleQuoted()
            }
        }
        pos = minOf(pos, end)
    }

    /**
     * The index of [closing], ignoring brackets inside nested syntax, or -1. Only array values take
     * [comments]; in patterns `#` is data. `$[ … ]` does not look into `${ }`.
     */
    private fun findClosing(from: Int, limit: Int, closing: Char, comments: Boolean = false, braces: Boolean = true): Int {
        if (wastedLookahead > MAX_WASTED_LOOKAHEAD) return -1
        val savedPos = pos
        val savedEnd = end
        end = minOf(limit, end)
        pos = from
        val open = StringBuilder().append(closing)
        var wordStart = true
        var found = -1
        while (pos < end) {
            val ch = source[pos]
            val next = inside(pos + 1)
            var startsWord = false
            if (ch == '\\') {
                startsWord = wordStart && (pos + 1 >= end || next == '\n')
                pos += 2
            } else if (ch == '#' && comments && open.length == 1 && wordStart) {
                startsWord = true
                skipComment()
            } else if (ch == '\'' || ch == '"' || ch == '`') {
                pos++
                if (ch == '\'') skipSingleQuoted() else if (ch == '"') skipDoubleQuoted() else skipBackticks()
            } else if ((ch == '$' || ch == '<' || ch == '>') && next == '(') {
                pos += 2
                skipParens()
            } else if (ch == '$' && next == '$') {
                pos += 2 // `$$` consumes its second `$`, so a `{` after it opens nothing
            } else if (ch == '$' && next == '{' && braces) {
                open.append('}')
                pos += 2
            } else if (ch == open.last()) {
                open.setLength(open.length - 1)
                if (open.isEmpty()) {
                    found = pos
                    break
                }
                pos++
            } else {
                if (ch == '[' && open.last() == ']') open.append(']')
                else if (ch == '(' && open.last() == ')') open.append(')')
                startsWord = isShellMeta(ch)
                pos++
            }
            wordStart = startsWord
        }
        if (found < 0) wastedLookahead += maxOf(0, end - from)
        pos = savedPos
        end = savedEnd
        return found
    }

    private class PendingBody(val delimiter: String, val stripTabs: Boolean, val quoted: Boolean)

    /** Moves past the `)` that closes a substitution, minding quotes, comments, heredocs and `case`. */
    private fun skipParens(): Boolean {
        var closed = false
        nested { closed = skipParensHere() }
        if (!closed) pos = end
        return closed
    }

    private fun isCaseAt(index: Int): Boolean =
        index + 3 < end && source.startsWith("case", index) && (index + 4 >= end || isShellMeta(source[index + 4]))

    private fun skipParensHere(): Boolean {
        val start = pos
        var wordStart = true
        while (pos < end) {
            val ch = source[pos]
            if (ch == ')') {
                pos++
                return true
            }
            if (ch == '(' || ch == '\\' || ch == '\'' || ch == '"' || ch == '`') break
            if (ch == '<' && inside(pos + 1) == '<') break
            if (wordStart && (ch == '#' || (ch == 'c' && isCaseAt(pos)))) break
            wordStart = isShellMeta(ch)
            pos++
        }

        var open = 1
        var cases = 0
        // Parentheses opened since the innermost `case` began. A `)` only ends a case pattern when nothing
        // is open; otherwise it closes a pattern's leading `(`, an extglob group or a subshell in the body.
        var caseParens = 0
        // Word-form parentheses resume mid-word; grammar ones resume where `#` can open a comment.
        val startsWordAfter = ArrayList<Boolean>()
        var bodies: ArrayList<PendingBody>? = null
        var arithmeticBase = -1
        // Bash's arithmetic scanner finds the extent of `$((`, where `#` is ordinary, even for a command body.
        val arithmeticExtent = at(start) == '(' && at(start - 1) == '(' && at(start - 2) == '$'
        var substitutions = 0
        var continuedParen = -1
        while (pos < end) {
            val ch = source[pos]
            if (ch == '(') {
                val previous = if (pos > start) source[pos - 1] else COMMAND_END
                val substitution = previous == '$' || pos == continuedParen
                val inWord = substitution || previous in "<>=@?*+!" ||
                    (previous == '(' && startsWordAfter.lastOrNull() == false) || (arithmeticExtent && pos == start)
                startsWordAfter += !inWord
                wordStart = true
                // `((` opens arithmetic, whose shifts must not be taken for heredocs.
                if (arithmeticBase < 0 && inside(pos + 1) == '(') arithmeticBase = open
                if (substitution && ++substitutions + depth >= COMMAND_SHELL_MAX_NESTING) failed = true
                continuedParen = -1
                open++
                if (cases > 0) caseParens++
                pos++
            } else if (ch == ')') {
                pos++
                if (cases > 0 && caseParens == 0) {
                    wordStart = true
                } else {
                    if (cases > 0) caseParens--
                    if (--open == 0) return true
                    if (open <= arithmeticBase) arithmeticBase = -1
                    wordStart = startsWordAfter.removeAt(startsWordAfter.lastIndex)
                }
            } else if (ch == '\\') {
                if (pos > start && source[pos - 1] == '$') {
                    val logical = skipContinuations(pos, end)
                    if (logical > pos && at(logical) == '(' && at(logical + 1) != '(') continuedParen = logical
                }
                if (pos + 1 < end && source[pos + 1] != '\n') wordStart = false
                pos += 2
            } else if (ch == '\'' || ch == '"' || ch == '`') {
                pos++
                if (ch == '\'') skipSingleQuoted() else if (ch == '"') skipDoubleQuoted() else skipBackticks()
                wordStart = false
            } else if (ch == '<' && arithmeticBase < 0 && inside(pos + 1) == '<') {
                if (inside(pos + 2) == '<') {
                    pos += 3
                } else {
                    pos += 2
                    val stripTabs = inside(pos) == '-'
                    if (stripTabs) pos++
                    skipBlanks()
                    val delimiter = readHeredocDelimiter()
                    if (delimiter.text.isNotEmpty() || delimiter.quoted) {
                        bodies = (bodies ?: ArrayList()).apply { add(PendingBody(delimiter.text, stripTabs, delimiter.quoted)) }
                    }
                }
                wordStart = false
            } else if (ch == '\n' && bodies != null) {
                pos++
                for (body in bodies) skipHeredocBody(body.delimiter, body.stripTabs, body.quoted, parenEnds = true)
                bodies = null
                wordStart = true
            } else if (ch == '#' && arithmeticBase < 0 && !arithmeticExtent && wordStart) {
                skipComment()
            } else {
                val from = pos
                while (pos < end && !isShellMeta(source[pos]) && !isShellSpecial(source[pos])) pos++
                if (pos == from) {
                    wordStart = isShellMeta(ch)
                    pos++
                    continue
                }
                if (wordStart && pos - from == 4) {
                    if (source.startsWith("case", from)) {
                        cases++
                    } else if (cases > 0 && source.startsWith("esac", from) && --cases == 0) {
                        caseParens = 0
                    }
                }
                wordStart = false
            }
        }
        return false
    }

    // endregion
    // region Heredocs

    class Delimiter(val text: String, val quoted: Boolean)

    /** Reads a heredoc delimiter: the word after quote removal. Any quote or escape makes the body literal. */
    fun readHeredocDelimiter(): Delimiter {
        val text = StringBuilder()
        var quoted = false
        while (pos < end) {
            val ch = source[pos]
            when {
                ch == '\'' -> {
                    quoted = true
                    val from = ++pos
                    text.append(source, from, if (skipSingleQuoted()) pos - 1 else pos)
                }
                ch == '"' -> {
                    quoted = true
                    pos++
                    while (pos < end && source[pos] != '"') {
                        val next = inside(pos + 1)
                        if (source[pos] == '\\' && next == '\n') {
                            pos += 2
                            continue
                        }
                        if (source[pos] == '\\' && next in "\$`\"\\") pos++
                        text.append(source[pos++])
                    }
                    if (pos < end) pos++
                }
                ch == '\\' && inside(pos + 1) == '\n' -> pos += 2
                ch == '\\' -> {
                    quoted = true
                    pos++
                    text.append(if (pos < end) source[pos++] else '\\')
                }
                ch == '`' -> {
                    val from = pos++
                    skipBackticks()
                    text.append(source, from, pos)
                }
                ch == '$' -> {
                    val next = inside(pos + 1)
                    if (next == '\'' || next == '"') quoted = true
                    val from = pos
                    val reader = CommandShellScanner(source, pos, end, closedByParen, depth, ArrayList())
                    reader.readDollar()
                    pos = reader.pos
                    failed = failed || reader.failed
                    val part = reader.lastPart
                    text.append(if (part == null) source.substring(from, pos) else reader.partValue(part))
                }
                isShellMeta(ch) -> break
                else -> {
                    text.append(ch)
                    pos++
                }
            }
        }
        return Delimiter(text.toString(), quoted)
    }

    private fun partValue(part: CommandShellPart): String =
        if (part.kind != CommandShellPart.Kind.DoubleQuoted) part.value
        else part.children.joinToString("") { it.value }

    // `join` crosses backslash-newline pairs, which an unquoted delimiter may straddle.
    private fun matchDelimiter(delimiter: String, start: Int, limit: Int, join: Boolean): Int {
        var at = start
        for (expected in delimiter) {
            if (join) at = skipContinuations(at, limit)
            if (at >= limit || source[at] != expected) return -1
            at++
        }
        return at
    }

    private fun logicalLineEnd(start: Int, join: Boolean): Int {
        var from = start
        while (true) {
            val newline = lineEnd(from)
            if (!join || newline >= end) return newline
            var backslashes = newline
            while (backslashes > from && source[backslashes - 1] == '\\') backslashes--
            if ((newline - backslashes) % 2 == 0) return newline
            from = newline + 1
        }
    }

    /**
     * Moves past a heredoc body and its delimiter line and returns where the body ends. Inside `$(…)` a line
     * that opens with the delimiter and holds a `)` ends the body too, and reading resumes mid-line: bash
     * treats the closing parenthesis as the end of the file.
     */
    fun skipHeredocBody(delimiter: String, stripTabs: Boolean, quoted: Boolean, parenEnds: Boolean = closedByParen): Int {
        while (pos < end) {
            val bodyEnd = pos
            val lineEnd = logicalLineEnd(pos, !quoted)
            var lineStart = pos
            while (true) {
                val before = lineStart
                if (stripTabs) while (lineStart < lineEnd && source[lineStart] == '\t') lineStart++
                if (!quoted) lineStart = skipContinuations(lineStart, lineEnd)
                if (lineStart == before) break
            }
            var after = matchDelimiter(delimiter, lineStart, lineEnd, !quoted)
            if (after >= 0 && !quoted) after = skipContinuations(after, lineEnd)
            val nextLine = if (lineEnd < end) lineEnd + 1 else lineEnd
            if (after == lineEnd) {
                pos = nextLine
                return bodyEnd
            }
            if (parenEnds && after >= 0) {
                var paren = after
                while (paren < lineEnd && source[paren] != ')') paren++
                if (paren < lineEnd || (closedByParen && lineEnd == end)) {
                    pos = after
                    return bodyEnd
                }
            }
            pos = nextLine
        }
        return pos
    }

    /** Gathers the scripts in an unquoted heredoc body, where quotes have no meaning. */
    fun readHeredocBody() {
        while (pos < end) {
            when (source[pos]) {
                '\\' -> pos += if (inside(pos + 1) in "\n\$`\\") 2 else 1
                '$' -> readDollar()
                '`' -> readBackticks()
                else -> pos++
            }
        }
    }

    // endregion
    // region Expansions. What was read last is described by the `last…` fields.

    /** Null when the `$` stands for itself, or when parts are not gathered. */
    private var lastPart: CommandShellPart? = null
    private var lastIsRaw = true
    private var lastExpands = false
    private var lastIsEmpty = false

    private fun region(start: Int, end: Int, closed: Boolean) {
        regions?.add(CommandShellRegion(start, maxOf(start, end), closed, depth + 1))
    }

    private fun setLast(from: Int, raw: Boolean = true, expands: Boolean = false, empty: Boolean = false) {
        lastIsRaw = raw
        lastExpands = expands
        lastIsEmpty = empty
        lastPart = if (regions == null) null else {
            CommandShellPart(CommandShellPart.Kind.Expansion, from, pos, continuedText(from, pos))
        }
    }

    /** The text of an expansion, without line continuations between its `$` and `(`. */
    private fun continuedText(from: Int, to: Int): String {
        val open = if (source[from] == '`') from + 1 else skipContinuations(from + 1, to)
        return if (open > from + 1 && at(open) == '(') source[from] + source.substring(open, to) else source.substring(from, to)
    }

    private fun readDollar() {
        val dollar = pos++
        val logical = skipContinuations(pos, end)
        if (logical > pos && at(logical) == '(' && at(logical + 1) != '(') pos = logical
        val ch = inside(pos)
        when {
            ch == '(' -> {
                if (inside(pos + 1) == '(' && readArithmeticExpansion(dollar)) return
                val open = pos++
                val closed = skipParens()
                if (!closed) failed = true
                region(open + 1, if (closed) pos - 1 else pos, closed)
                setLast(dollar, raw = open == dollar + 1, expands = true)
            }
            ch == '{' -> {
                val after = inside(pos + 1)
                when (after) {
                    ' ', '\t', '\n' -> readBraceSubstitution(dollar, pos + 1)
                    '|' -> readBraceSubstitution(dollar, pos + 2)
                    else -> readParameter(dollar)
                }
            }
            ch == '\'' -> {
                pos++
                val value = readAnsiQuoted()
                setLast(dollar, raw = false, empty = value.isEmpty())
                if (regions != null) lastPart = CommandShellPart(CommandShellPart.Kind.AnsiQuoted, dollar, pos, value)
            }
            ch == '"' -> {
                pos++
                val quoted = readDoubleQuoted(dollar)
                setLast(dollar, raw = false, expands = quotedExpands, empty = quotedIsEmpty)
                if (regions != null) lastPart = quoted
            }
            ch in "@*#?-$!" || ch.isCommandDigit() -> {
                pos++
                setLast(dollar)
            }
            ch.isCommandNameStart() -> {
                while (inside(pos).isCommandNamePart()) pos++
                setLast(dollar)
            }
            else -> {
                // `$[ expr ]` is bash's deprecated spelling of `$(( expr ))`.
                val close = if (ch == '[') findClosing(pos + 1, end, ']', braces = false) else -1
                if (close >= 0) {
                    gather(pos + 1, close)
                    pos = close + 1
                }
                setLast(dollar)
                if (close < 0) lastPart = null
            }
        }
    }

    /** Reads `$((…))` at [pos], or returns false without moving when it is a substitution after all. */
    private fun readArithmeticExpansion(dollar: Int): Boolean {
        val open = pos
        val hadFailed = failed
        when (skipArithmetic()) {
            Arithmetic.No -> {
                pos = open
                failed = hadFailed
                return false
            }
            Arithmetic.Open -> {
                failed = true
                gather(open + 2, pos)
            }
            Arithmetic.Closed -> gather(open + 2, pos - 2)
        }
        setLast(dollar)
        return true
    }

    enum class Arithmetic { Closed, Open, No }

    /** Moves past the arithmetic whose `((` is at [pos]. */
    fun skipArithmetic(): Arithmetic {
        pos += 2
        val outerParens = ArrayList<Int>()
        var parens = 0
        var expansions = 0
        while (pos < end) {
            val ch = source[pos]
            val next = inside(pos + 1)
            when {
                ch == '\\' -> pos += 2
                ch == '\'' || ch == '"' || ch == '`' -> {
                    pos++
                    if (ch == '\'') skipSingleQuoted() else if (ch == '"') skipDoubleQuoted() else skipBackticks()
                }
                ch == '$' && next == '(' && pos + 2 < end && source[pos + 2] != '(' -> {
                    pos += 2
                    if (!skipParens()) failed = true
                }
                ch == '$' && next == '{' -> {
                    val close = findClosing(pos + 2, end, '}')
                    pos = if (close < 0) end else close + 1
                }
                (ch == '<' || ch == '>') && next == '(' -> {
                    pos += 2
                    skipParens()
                }
                ch == '(' && at(pos - 1) == '$' && at(pos + 1) == '(' -> {
                    outerParens += parens
                    parens = 0
                    if (++expansions + depth >= COMMAND_SHELL_MAX_NESTING) failed = true
                    pos += 2
                }
                ch == '(' -> {
                    parens++
                    pos++
                }
                ch == ')' && parens > 0 -> {
                    parens--
                    pos++
                }
                ch == ')' && next == ')' -> {
                    pos += 2
                    if (outerParens.isEmpty()) return Arithmetic.Closed
                    parens = outerParens.removeAt(outerParens.lastIndex)
                }
                // Bash reads `((` as arithmetic only when the inner pair is directly followed by `)`.
                ch == ')' && outerParens.isEmpty() -> return Arithmetic.No
                else -> pos++
            }
        }
        pos = end
        return Arithmetic.Open
    }

    /** Reads bash 5.3's `${ command; }` and `${| command; }`, whose script starts at [from]. */
    private fun readBraceSubstitution(dollar: Int, from: Int) {
        pos = from
        var open = 1
        while (pos < end && open > 0) {
            when (source[pos++]) {
                '{' -> open++
                '}' -> open--
                '\'' -> skipSingleQuoted()
                '"' -> skipDoubleQuoted()
                '\\' -> pos++
            }
        }
        var start = from
        var last = (pos - 1).coerceIn(from, maxOf(from, end))
        pos = minOf(pos, end)
        while (start < last && source[start].isCommandSpace()) start++
        while (last > start && source[last - 1].isCommandSpace()) last--
        region(start, last, closed = false)
        setLast(dollar, expands = true)
    }

    private fun readBackticks() {
        val start = ++pos
        var escapes = false
        while (pos < end && source[pos] != '`') {
            if (source[pos] == '\\') {
                escapes = true
                pos++
            }
            pos++
        }
        pos = minOf(pos, end)
        val close = pos
        if (pos < end) pos++ else failed = true
        // Escapes are removed before the script runs, so its characters no longer map onto the source.
        if (!escapes) region(start, close, closed = false)
        setLast(start - 1, raw = false, expands = true, empty = close == start)
    }

    private fun readParameter(dollar: Int) {
        val start = pos++
        var open = 1
        while (pos < end) {
            val ch = source[pos]
            val next = inside(pos + 1)
            if (ch == '$' && next == '{') {
                open++
                if (depth + open > COMMAND_SHELL_MAX_NESTING) failed = true
                pos += 2
            } else if (ch == '$' && next == '$') {
                pos += 2
            } else if (ch == '$' && next == '(') {
                pos += 2
                if (!skipParens()) failed = true
            } else {
                pos++
                when (ch) {
                    '}' -> if (--open == 0) break
                    '\\' -> if (pos < end) pos++
                    '`' -> skipBackticks()
                    '"' -> skipDoubleQuoted()
                    '\'' -> if (at(pos - 2) == '$') readAnsiQuoted() else skipSingleQuoted()
                }
            }
        }
        if (open > 0) failed = true
        val close = pos
        if (regions != null) {
            gatherParameter(start + 1, if (open == 0) close - 1 else close)
            pos = close
        }
        setLast(dollar)
    }

    private fun parameterNameEnd(start: Int, limit: Int): Int {
        if (start >= limit) return start
        val first = source[start]
        if (first in "@*#?-$!") return start + 1
        var at = start
        if (first.isCommandDigit()) while (at < limit && source[at].isCommandDigit()) at++
        else if (first.isCommandNameStart()) while (at < limit && source[at].isCommandNamePart()) at++
        return at
    }

    /** Gathers the scripts in the index and operand of the parameter expansion written in `[start, limit)`. */
    private fun gatherParameter(start: Int, limit: Int) {
        if (limit <= start) return
        val prefixed = limit - start > 1
        if (prefixed && source[start] == '#') {
            val nameEnd = parameterNameEnd(start + 1, limit)
            var close = -1
            if (nameEnd < limit && source[nameEnd] == '[') close = findClosing(nameEnd + 1, limit, ']')
            if (nameEnd > start + 1 && (if (close >= 0) close + 1 else nameEnd) == limit) {
                if (close >= 0) gather(nameEnd + 1, close)
                return
            }
        }
        var at = parameterNameEnd(if (prefixed && source[start] == '!') start + 1 else start, limit)
        if (at < limit && source[at] == '[') {
            val close = findClosing(at + 1, limit, ']')
            if (close >= 0) {
                gather(at + 1, close)
                at = close + 1
            }
        }
        if (at >= limit) return
        when (source[at]) {
            '-', '=', '+', '?', ':', '#', '%', '^', ',', '@' -> gather(at + 1, limit)
            '/' -> {
                val second = if (at + 1 < limit) source[at + 1] else COMMAND_END
                at += if (second in "/#%") 2 else 1
                var from = at
                if (second == '/') {
                    // After `//` a leading slash belongs to the pattern; `/#` and `/%` allow empty patterns.
                    from = skipContinuations(at, limit)
                    if (from < limit && source[from] == '/') from++
                }
                val separator = replacementSeparator(from, limit)
                gather(at, separator)
                gather(separator + 1, limit)
            }
        }
    }

    /** The `/` between pattern and replacement, or [limit]. */
    private fun replacementSeparator(start: Int, limit: Int): Int {
        var braces = 0
        var at = start
        while (at < limit) {
            when (source[at]) {
                '\\' -> at++
                '{' -> braces++
                '}' -> if (braces > 0) braces--
                '\'' -> {
                    at++
                    while (at < limit && source[at] != '\'') at++
                }
                '"' -> {
                    at++
                    while (at < limit && source[at] != '"') at += if (source[at] == '\\') 2 else 1
                }
                '/' -> if (braces == 0) return at
            }
            at++
        }
        return limit
    }

    /** Gathers the scripts in text that is read like a word but may hold spaces and operators. */
    fun gather(start: Int, limit: Int) {
        if (regions == null || start >= limit || depth >= MAX_GATHER_NESTING) return
        val savedPos = pos
        val savedEnd = end
        pos = start
        end = limit
        depth++
        while (pos < end) {
            val ch = source[pos]
            when {
                ch == '\\' -> pos += 2
                ch == '\'' -> {
                    pos++
                    skipSingleQuoted()
                }
                ch == '"' -> {
                    pos++
                    readDoubleQuoted(pos - 1)
                }
                ch == '$' -> readDollar()
                ch == '`' -> readBackticks()
                (ch == '<' || ch == '>') && inside(pos + 1) == '(' -> readProcessSubstitution()
                else -> pos++
            }
        }
        depth--
        pos = savedPos
        end = savedEnd
    }

    /** Reads the `<(…)` or `>(…)` at [pos]. */
    fun readProcessSubstitution() {
        val start = pos
        pos += 2
        val closed = skipParens()
        if (!closed) failed = true
        region(start + 2, if (closed) pos - 1 else pos, closed)
        setLast(start)
    }

    /** Decodes a `$'…'` string whose content starts at [pos]. */
    private fun readAnsiQuoted(): String {
        val value = StringBuilder()
        while (pos < end && source[pos] != '\'') {
            if (source[pos] != '\\' || pos + 1 >= end) {
                value.append(source[pos++])
                continue
            }
            val escape = pos
            pos += 2
            when (val kind = source[escape + 1]) {
                'a' -> value.append('\u0007')
                'b' -> value.append('\b')
                'e', 'E' -> value.append('\u001B')
                'f' -> value.append('\u000C')
                'n' -> value.append('\n')
                'r' -> value.append('\r')
                't' -> value.append('\t')
                'v' -> value.append('\u000B')
                '\\', '\'', '"', '?' -> value.append(kind)
                '\n' -> Unit
                'c' -> appendControl(escape, value)
                'x', 'u', 'U' -> {
                    val limit = minOf(end, pos + if (kind == 'x') 2 else if (kind == 'u') 4 else 8)
                    val digits = pos
                    while (pos < limit && (source[pos].isCommandDigit() || source[pos].lowercaseChar() in 'a'..'f')) pos++
                    val code = if (pos == digits) -1 else source.substring(digits, pos).toLong(16)
                    if (code in 0..0x10FFFF) value.appendCodePoint(code.toInt()) else value.append(source, escape, pos)
                }
                in '0'..'7' -> {
                    while (pos < end && pos < escape + 4 && source[pos] in '0'..'7') pos++
                    value.append((source.substring(escape + 1, pos).toInt(8) and 0xFF).toChar())
                }
                else -> value.append('\\').append(kind)
            }
        }
        if (pos < end) pos++ else failed = true
        return value.toString()
    }

    private fun appendControl(escape: Int, value: StringBuilder) {
        val operand = inside(pos)
        if (pos >= end || operand == '\'') {
            value.append(source, escape, pos)
            return
        }
        pos++
        if (operand != '\\') {
            value.append(if (operand == '?') '\u007F' else (operand.code and 31).toChar())
            return
        }
        // Bash writes a backslash operand as a pair; a lone one leaves the character it escaped.
        value.append('\u001C')
        if (pos < end) {
            if (source[pos] != '\\') value.append(source[pos])
            pos++
        }
    }

    private var quotedExpands = false
    private var quotedIsEmpty = false
    private var quotedEnd = 0

    /** Reads double-quoted text whose content starts at [pos]. [from] is where its opening quote or `$` is. */
    private fun readDoubleQuoted(from: Int): CommandShellPart? {
        val start = pos
        val parts = if (regions == null) null else ArrayList<CommandShellPart>()
        val literal = StringBuilder()
        var literalStart = pos
        var expands = false
        var empty = true
        fun flush(to: Int) {
            if (to > literalStart) {
                parts?.add(CommandShellPart(CommandShellPart.Kind.Literal, literalStart, to, literal.toString()))
            }
            literal.setLength(0)
        }
        while (pos < end && source[pos] != '"') {
            val ch = source[pos]
            val next = inside(pos + 1)
            if (ch == '\\') {
                if (pos + 1 < end && next != '\n') {
                    empty = false
                    if (next !in "\$`\"\\") literal.append('\\')
                    literal.append(next)
                }
                pos = minOf(pos + 2, end)
            } else if (ch == '`' || (ch == '$' && next != '"' && next != '\'')) {
                val expansion = pos
                if (ch == '`') readBackticks() else readDollar()
                if (!lastIsEmpty) empty = false
                if (lastExpands) expands = true
                val part = lastPart
                if (part == null) {
                    literal.append('$')
                } else {
                    flush(expansion)
                    // Inside quotes an expansion keeps its exact spelling.
                    val text = source.substring(part.start, part.end)
                    parts?.add(CommandShellPart(part.kind, part.start, part.end, text))
                    literalStart = pos
                }
            } else {
                empty = false
                literal.append(ch)
                pos++
            }
        }
        quotedEnd = pos
        if (parts != null) {
            if (parts.isEmpty()) {
                parts += CommandShellPart(CommandShellPart.Kind.Literal, start, pos, literal.toString())
            } else {
                flush(pos)
            }
        }
        if (pos < end) pos++ else failed = true
        quotedExpands = expands
        quotedIsEmpty = empty
        return parts?.let { CommandShellPart(CommandShellPart.Kind.DoubleQuoted, from, pos, "", it) }
    }

    // endregion
    // region Words

    /** The word read last. */
    class Word(
        /** Its value is exactly its source text. */
        val raw: Boolean,
        /** It holds no quotes, escapes or expansions, so it can be a reserved word or operator. */
        val plain: Boolean,
        val expands: Boolean,
        val quoted: Boolean,
        val empty: Boolean,
        val assignmentAt: Int,
        /** It may go on, because it stopped inside `name[`. */
        val stoppedInIndex: Boolean,
        /** Null when the word has no structure of its own. */
        val parts: List<CommandShellPart>?,
    )

    /** Reads a word at [pos]. With [subscripts], spaces and operators inside `name[…]` belong to it. */
    fun readWord(subscripts: Boolean = false): Word {
        val start = pos
        val assignment = CommandAssignmentMatcher()
        val gathering = regions != null
        val parts = ArrayList<CommandShellPart>()
        val literal = StringBuilder()
        var literalStart = pos
        var last = COMMAND_END
        var raw = true
        var plain = true
        var expands = false
        var quoted = false
        var empty = true
        var ordinary = true
        fun text(from: Int, to: Int) {
            empty = false
            if (gathering) literal.append(source, from, to)
        }
        fun flush(to: Int) {
            if (gathering && to > literalStart) {
                parts += CommandShellPart(CommandShellPart.Kind.Literal, literalStart, to, literal.toString())
            }
            literal.setLength(0)
        }
        fun add(part: CommandShellPart?) {
            if (part == null) return
            flush(part.start)
            parts += part
            literalStart = pos
        }
        while (pos < end) {
            val ch = source[pos]
            if (isShellMeta(ch)) {
                val index = if (subscripts && assignment.inIndex) findClosing(pos, end, ']') else -1
                if (ch == '(' && last in "?@*+!=") {
                    ordinary = false
                    plain = false
                    readGlobGroup(last, literal, ::flush, parts) { literalStart = it }
                    empty = false
                    last = source[pos - 1]
                } else if (index >= 0) {
                    ordinary = false
                    assignment.feed(source, pos, index + 1)
                    text(pos, index + 1)
                    last = ']'
                    pos = index + 1
                } else {
                    break
                }
                continue
            }
            if (!isShellSpecial(ch)) {
                val from = pos
                while (pos < end && !isShellMeta(source[pos]) && !isShellSpecial(source[pos])) pos++
                last = source[pos - 1]
                assignment.feed(source, from, pos)
                text(from, pos)
                continue
            }
            ordinary = false
            val from = pos
            if (ch == '\\') {
                if (inside(pos + 1) == '\n') {
                    raw = false
                    pos += 2
                    continue
                }
                assignment.feedSpecial()
                quoted = true
                plain = false
                // A backslash at the end escapes nothing and stays as itself.
                val at = if (pos + 1 < end) pos + 1 else pos
                if (at > pos) raw = false
                last = source[at]
                text(at, at + 1)
                pos = at + 1
                continue
            }
            assignment.feedSpecial()
            when (ch) {
                '\'' -> {
                    quoted = true
                    plain = false
                    raw = false
                    pos++
                    val closed = skipSingleQuoted()
                    if (!closed) failed = true
                    val close = if (closed) pos - 1 else pos
                    if (close > from + 1) {
                        last = source[close - 1]
                        empty = false
                    }
                    if (gathering) {
                        add(CommandShellPart(CommandShellPart.Kind.SingleQuoted, from, pos, source.substring(from + 1, close)))
                    }
                }
                '"' -> {
                    quoted = true
                    plain = false
                    raw = false
                    pos++
                    val part = readDoubleQuoted(from)
                    if (quotedEnd > from + 1) last = source[quotedEnd - 1]
                    if (quotedExpands) expands = true
                    if (!quotedIsEmpty) empty = false
                    add(part)
                }
                '$', '`' -> {
                    plain = false
                    if (ch == '$') readDollar() else readBackticks()
                    if (!lastIsRaw) raw = false
                    if (lastExpands) expands = true
                    if (!lastIsEmpty) empty = false
                    last = source[pos - 1]
                    if (gathering && lastPart == null) literal.append('$')
                    add(lastPart)
                }
                else -> {
                    empty = false
                    val close = braceExpansionEnd(pos)
                    if (close < 0) {
                        last = '{'
                        text(pos, pos + 1)
                        pos++
                    } else {
                        plain = false
                        last = source[close - 1]
                        gather(pos + 1, close - 1)
                        pos = close
                        if (gathering) {
                            val text = source.substring(from, close)
                            add(CommandShellPart(CommandShellPart.Kind.Expansion, from, close, text))
                        }
                    }
                }
            }
        }
        flush(pos)
        val stoppedInIndex = ordinary && !subscripts && assignment.inIndex && pos < end &&
            (start + 1 until pos).none { source[it] == '=' }
        val simple = parts.isEmpty() || (parts.size == 1 && parts[0].kind == CommandShellPart.Kind.Literal)
        return Word(
            raw, plain, expands, quoted, empty, assignment.operatorAt, stoppedInIndex,
            if (simple) null else parts,
        )
    }

    /** Reads the `(…)` at [pos] after an extglob prefix, or an array value after `=`. */
    private fun readGlobGroup(
        prefix: Char,
        literal: StringBuilder,
        flush: (Int) -> Unit,
        parts: MutableList<CommandShellPart>,
        literalFrom: (Int) -> Unit,
    ) {
        val open = pos
        val close = findClosing(open + 1, end, ')', comments = prefix == '=')
        if (close < 0) failed = true
        pos = if (close < 0) end else close + 1
        if (regions == null) return
        if (prefix == '=') {
            literal.append(source, open, pos)
            return
        }
        var from = open - 1
        while (at(from) == '\n' && at(from - 1) == '\\') from -= 2
        if (literal.isNotEmpty()) {
            literal.setLength(literal.length - 1)
            flush(from)
        }
        gather(open + 1, if (close < 0) end else close)
        parts += CommandShellPart(CommandShellPart.Kind.Expansion, from, pos, continuedText(from, pos))
        literalFrom(pos)
    }

    /** The end of `{a,b}` or `{1..3}` at [start], or -1 when the brace is ordinary text. */
    private fun braceExpansionEnd(start: Int): Int {
        val next = inside(start + 1)
        if (next <= ' ' || next == '}' || next == COMMAND_END || wastedLookahead > MAX_WASTED_LOOKAHEAD) return -1
        var open = 1
        var separated = false
        var at = start + 1
        while (at < end) {
            val ch = source[at]
            if (ch == '{') open++
            else if (ch == '}') {
                if (--open == 0) return if (separated) at + 1 else -1
            } else if (ch <= ' ' || ch == ';' || ch == '|' || ch == '&') return -1
            else if (open == 1 && (ch == ',' || (ch == '.' && inside(at + 1) == '.'))) separated = true
            at += if (ch == '\\') 2 else 1
        }
        wastedLookahead += end - start
        return -1
    }

    /** Reads `[index]=value` in an array value. Returns false when the bracket does not close. */
    fun readArrayElement(): Boolean {
        val close = findClosing(pos + 1, end, ']')
        if (close < 0) return false
        gather(pos, close + 1)
        pos = close + 1
        readWord()
        return true
    }

    /** True when `[start, limit)` can name a variable that receives a file descriptor, as in `{fd}>file`. */
    fun isDescriptorVariable(start: Int, limit: Int): Boolean {
        val nameEnd = minOf(source.skipCommandName(start), limit)
        if (nameEnd == start) return false
        if (nameEnd == limit) return true
        return source[nameEnd] == '[' && nameEnd + 2 < limit && source[limit - 1] == ']' &&
            findClosing(nameEnd + 1, limit, ']') == limit - 1
    }

    /** Reads the right side of `=~`, where an open group swallows everything up to its `)`. */
    fun readTestRegex() {
        skipBlanks()
        val start = pos
        var groups = 0
        while (pos < end) {
            val ch = source[pos]
            when {
                ch == '(' -> {
                    groups++
                    pos++
                }
                ch == '\\' -> pos = minOf(pos + 2, end)
                ch == '\'' -> {
                    val ansi = pos > start && source[pos - 1] == '$'
                    pos++
                    while (pos < end && source[pos] != '\'') pos += if (ansi && source[pos] == '\\') 2 else 1
                    if (pos < end) pos++ else failed = true
                    pos = minOf(pos, end)
                }
                ch == '"' -> {
                    pos++
                    readDoubleQuoted(pos - 1)
                }
                ch == '`' -> readBackticks()
                groups > 0 -> {
                    if (ch == ')') groups--
                    pos++
                }
                ch == '$' -> readDollar()
                (ch == '<' || ch == '>') && inside(pos + 1) == '(' -> readProcessSubstitution()
                isShellMeta(ch) && ch != '|' -> return
                else -> pos++
            }
        }
    }

    /**
     * Reads the header of `for ((…; …; …))`, where [pos] is after the first parenthesis, and returns the
     * ranges of its expressions. Anything but three expressions fails.
     */
    fun readArithmeticForHeader(): List<IntRange> {
        while (inside(pos) == ' ' || inside(pos) == '\t') pos++
        if (inside(pos) == '(') pos++
        val ranges = ArrayList<IntRange>()
        var from = pos
        var open = 1
        while (pos < end) {
            val ch = source[pos++]
            when (ch) {
                '(' -> open++
                ')' -> if (--open == 0) {
                    ranges += from until pos - 1
                    if (ranges.size != 3) failed = true
                    while (inside(pos) == ' ' || inside(pos) == '\t') pos++
                    if (inside(pos) == ')') pos++
                    return ranges
                }
                ';' -> if (open == 1) {
                    ranges += from until pos - 1
                    from = pos
                }
                '\'' -> skipSingleQuoted()
                '"' -> skipDoubleQuoted()
            }
        }
        failed = true
        return ranges
    }

    // endregion
}
