package dev.mako.vita.protocol

/** The shell whose rules a command line is read by. Null means the host's shell, which is not known. */
internal enum class CommandShellKind { Posix, Fish, Windows }

internal val commandWindowsShells = setOf("cmd", "cmd.exe", "powershell", "powershell.exe", "pwsh", "pwsh.exe")

/** What the tokenizer noticed besides the words. */
internal class CommandWordNotes {
    /** Words that open with a redirection operator, and whether their operand was quoted. */
    val redirections = HashMap<Int, Boolean>()
    val tokenEnds = ArrayList<Int>()
    var hasCommandSubstitution = false
}

internal class CommandHeredoc(val delimiter: String, val stripTabs: Boolean, val quoted: Boolean)

private class CommandHeredocStart(val heredoc: CommandHeredoc, val end: Int)

internal class CommandSplit(val first: String, val remaining: String?, val separator: String?)

private enum class CommandQuote(val close: Char) { Double('"'), Single('\''), Ansi('\'') }

private enum class CommandFrame(
    val close: Char,
    val command: Boolean = false,
    val arithmetic: Boolean = false,
    val heredocs: Boolean = false,
) {
    DoubleQuote('"'),
    SingleQuote('\''),
    AnsiQuote('\''),
    Parameter('}'),
    QuotedParameter('}'),
    Substitution(')', command = true, heredocs = true),
    Group(')', command = true),
    WordGroup(')', command = true, heredocs = true),
    Arithmetic(')', arithmetic = true),
    ArithmeticGroup(')', arithmetic = true),
}

private class CommandArithmetic(var dirty: Boolean = false)

private const val HEX_DIGITS = "0123456789abcdefABCDEF"

/** Splits command lines into commands and words the way [shell] would, without running anything. */
internal class CommandTokenizer(val shell: CommandShellKind?) {
    // Unlike PowerShell and fish, POSIX shells keep Unicode spaces such as U+00A0 in words.
    fun isSeparator(ch: Char): Boolean =
        if (shell == CommandShellKind.Posix) ch == ' ' || ch in '\t'..'\r' else ch.isCommandSpace()

    fun hasSeparator(text: String): Boolean = text.any(::isSeparator)

    private fun quotedParameterFrame(text: String, brace: Int): CommandFrame {
        var at = brace + 1
        val first = text.commandChar(at)
        when {
            first.isCommandNameStart() -> {
                at = text.skipCommandName(at)
                if (text.commandChar(at) == '[') {
                    var close = at + 1
                    while (close < text.length && text[close] !in "]\${") close++
                    if (text.commandChar(close) == ']') at = close + 1
                }
            }
            first.isCommandDigit() -> while (text.commandChar(at).isCommandDigit()) at++
            first in "*@#?$!-" -> at++
            else -> return CommandFrame.Parameter
        }
        if (text.commandChar(at) == ':') at++
        return if (text.commandChar(at) in "-=+?") CommandFrame.QuotedParameter else CommandFrame.Parameter
    }

    /**
     * The last index of the expansion that opens at [start] inside double quotes, or [start] when none does.
     *
     * Like bash, `$((` and `((` are arithmetic only when the first inner `)` is directly followed by `)`.
     * Otherwise it is reread as a command substitution or subshell: in place when the arithmetic scan saw
     * no `#` or `<<` (the only syntax read differently), else from that opening, skipping openings already
     * settled inside it. Every opening is decided once, so the scan stays linear.
     */
    private fun expansionEnd(text: String, start: Int, quote: CommandQuote, notes: CommandWordNotes?): Int {
        if (quote != CommandQuote.Double || text[start] != '$') return start
        val open = text.commandChar(start + 1)
        if (open != '(' && open != '{') return if (open == '$') start + 1 else start

        val stack = ArrayList<CommandFrame>()
        val opens = ArrayList<Int>()
        val heredocFrames = ArrayList<ArrayList<CommandHeredoc>>()
        val arithmetic = ArrayList<CommandArithmetic>()
        val settledEnd = HashMap<Int, Int>()
        fun push(frame: CommandFrame, at: Int = -1) {
            if (frame == CommandFrame.Substitution) notes?.hasCommandSubstitution = true
            stack += frame
            opens += at
            if (frame.heredocs) heredocFrames += ArrayList<CommandHeredoc>()
        }
        fun pushArithmetic(at: Int) {
            push(CommandFrame.Arithmetic, at)
            push(CommandFrame.ArithmeticGroup)
            arithmetic += CommandArithmetic()
        }
        if (open == '(' && text.commandChar(start + 2) == '(') pushArithmetic(start)
        else push(if (open == '(') CommandFrame.Substitution else quotedParameterFrame(text, start + 1))

        var wordStart = true
        var i = start + stack.size
        while (++i < text.length) {
            val ch = text[i]
            val top = stack.last()
            val inCommand = top.command
            val allowSingle = inCommand || top.arithmetic || top == CommandFrame.Parameter
            val literal = top == CommandFrame.SingleQuote || top == CommandFrame.AnsiQuote
            val pair = if (ch == '$' && !literal) text.commandChar(i + 1) else COMMAND_END
            if (top.arithmetic && (ch == '#' || (ch == '<' && text.commandChar(i + 1) == '<'))) {
                arithmetic.last().dirty = true
            }
            if ((ch == '\\' && top != CommandFrame.SingleQuote) || pair == '$') {
                i++
            } else if (ch == top.close) {
                stack.removeAt(stack.lastIndex)
                val at = opens.removeAt(opens.lastIndex)
                if (top.heredocs) heredocFrames.removeAt(heredocFrames.lastIndex)
                if (top == CommandFrame.Arithmetic) arithmetic.removeAt(arithmetic.lastIndex)
                else if (at >= 0) settledEnd[at] = i
                if (top == CommandFrame.ArithmeticGroup && stack.lastOrNull() == CommandFrame.Arithmetic &&
                    text.commandChar(i + 1) != ')'
                ) {
                    val opening = opens.last()
                    val dollar = text[opening] == '$'
                    stack.removeAt(stack.lastIndex)
                    opens.removeAt(opens.lastIndex)
                    push(if (dollar) CommandFrame.Substitution else CommandFrame.Group, opening)
                    if (arithmetic.removeAt(arithmetic.lastIndex).dirty) i = opening + if (dollar) 1 else 0
                    wordStart = true
                    continue
                }
            } else if (pair == '(' || pair == '{' || (pair == '\'' && allowSingle)) {
                val settled = settledEnd[i]
                if (settled != null) {
                    i = settled
                    wordStart = false
                    continue
                }
                if (pair == '(' && text.commandChar(i + 2) == '(') {
                    pushArithmetic(i)
                    i += 2
                } else {
                    val inQuotes = top == CommandFrame.DoubleQuote || top == CommandFrame.QuotedParameter
                    push(
                        when {
                            pair == '(' -> CommandFrame.Substitution
                            pair == '\'' -> CommandFrame.AnsiQuote
                            inQuotes -> quotedParameterFrame(text, i + 1)
                            else -> CommandFrame.Parameter
                        },
                    )
                    i++
                }
            } else if (ch == '"' && (allowSingle || top == CommandFrame.QuotedParameter)) {
                push(CommandFrame.DoubleQuote)
            } else if (ch == '\'' && allowSingle) {
                push(CommandFrame.SingleQuote)
            } else if (ch == '(' && inCommand && wordStart && text.commandChar(i + 1) == '(') {
                val settled = settledEnd[i]
                if (settled != null) {
                    i = settled
                    continue
                }
                pushArithmetic(i)
                i++
            } else if (ch == '(' && (inCommand || top.arithmetic)) {
                push(
                    when {
                        top.arithmetic -> CommandFrame.ArithmeticGroup
                        wordStart -> CommandFrame.Group
                        else -> CommandFrame.WordGroup
                    },
                )
            } else if (ch == '<' && text.commandChar(i + 1) == '<' && inCommand) {
                if (text.commandChar(i + 2) == '<') {
                    i += 2
                } else {
                    val stripTabs = text.commandChar(i + 2) == '-'
                    val delimiter = readHeredocDelimiter(text, i + if (stripTabs) 3 else 2, stripTabs)
                    if (delimiter != null) {
                        heredocFrames.last() += delimiter.heredoc
                        i = delimiter.end - 1
                    } else {
                        i++
                    }
                }
            } else if (ch == '\n' && inCommand && heredocFrames.last().isNotEmpty()) {
                val heredocs = heredocFrames.last()
                val end = heredocBodyEnd(text, i + 1, heredocs)
                if (end < 0) return text.length
                heredocs.clear()
                i = end - 1
            } else if (ch == '#' && inCommand && wordStart) {
                val newline = text.indexOf('\n', i + 1)
                if (newline < 0) return text.length
                i = newline - 1
            }
            if (stack.isEmpty()) return i
            if (ch != '#' && !(ch == '\\' && text.commandChar(i) == '\n')) {
                wordStart = pair == '(' || (ch == ')' && top == CommandFrame.Group) ||
                    (inCommand && (isSeparator(ch) || ch in ";&|("))
            }
        }
        return text.length
    }

    /** The words of [command] with quotes resolved, or null when it does not end where a word can. */
    fun words(command: String, notes: CommandWordNotes? = null): List<String>? {
        val input = command.commandTrim()
        val redirections = notes?.redirections
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var quote: CommandQuote? = null
        var escaping = false
        var inBackticks = false
        var substitutionDepth = 0
        val parameterDepths = ArrayList<Int>()
        var started = false
        var hasQuotes = false
        var launchesWindowsShell: Boolean? = null
        fun pushToken(end: Int) {
            if (hasQuotes && redirections != null && tokens.size in redirections) redirections[tokens.size] = true
            tokens += current.toString()
            notes?.tokenEnds?.add(end)
            current.setLength(0)
            hasQuotes = false
        }

        var index = -1
        while (++index < input.length) {
            val ch = input[index]
            val next = input.commandChar(index + 1)
            val atEnd = index + 1 >= input.length
            if (escaping) {
                current.append(ch)
                escaping = false
                started = true
                hasQuotes = true
                continue
            }
            if (ch == '\\' && quote == CommandQuote.Ansi) {
                if (atEnd) return null
                index = appendAnsiEscape(input, index, current)
                continue
            }
            if (ch == '\\' && quote != CommandQuote.Single) {
                started = true
                var literal = quote == CommandQuote.Double
                if (quote == null) {
                    literal = shell == CommandShellKind.Windows || opensWindowsPath(current)
                    // A launcher's arguments are its payload, but `\ ` stays a POSIX escape.
                    if (!literal && !atEnd && !isSeparator(next) && tokens.isNotEmpty()) {
                        val launches = launchesWindowsShell
                            ?: (tokens[0].commandBaseName().lowercase() in commandWindowsShells)
                        launchesWindowsShell = launches
                        literal = launches
                    }
                }
                if (literal && !atEnd && next !in "\"\\$`\n") current.append(ch) else escaping = true
                continue
            }
            if (inBackticks) {
                current.append(ch)
                if (ch == '`') inBackticks = false
                started = true
                continue
            }
            if (ch == '`' && (quote == null || quote == CommandQuote.Double)) notes?.hasCommandSubstitution = true
            if (quote != null) {
                if (ch == quote.close) {
                    quote = null
                } else {
                    val end = expansionEnd(input, index, quote, notes)
                    current.append(input, index, minOf(end + 1, input.length))
                    index = end
                }
                started = true
                continue
            }
            if (ch == '`') {
                current.append(ch)
                inBackticks = true
                started = true
                continue
            }
            val inParameter = parameterDepths.isNotEmpty() && parameterDepths.last() == substitutionDepth
            val redirects = ch == '<' || ch == '>'
            if (ch == '$' && next == '{') {
                current.append("\${")
                parameterDepths += substitutionDepth
                started = true
                index++
                continue
            }
            if ((ch == '{' || ch == '}') && inParameter) {
                current.append(ch)
                if (ch == '{') parameterDepths += substitutionDepth else parameterDepths.removeAt(parameterDepths.lastIndex)
                started = true
                continue
            }
            if ((ch == '$' || (inParameter && redirects)) && next == '(') {
                if (ch == '$' && input.commandChar(index + 2) != '(') notes?.hasCommandSubstitution = true
                current.append(ch).append('(')
                substitutionDepth++
                started = true
                index++
                continue
            }
            if (!inParameter && (ch == '(' || (ch == ')' && substitutionDepth > 0))) {
                current.append(ch)
                substitutionDepth += if (ch == '(') 1 else -1
                started = true
                continue
            }
            if (ch == '$' && next == '$') {
                current.append("$$")
                started = true
                index++
                continue
            }
            if (ch == '$' && (next == '\'' || next == '"')) {
                quote = if (next == '\'') CommandQuote.Ansi else CommandQuote.Double
                started = true
                hasQuotes = true
                index++
                continue
            }
            if (ch == '"' || ch == '\'') {
                quote = if (ch == '"') CommandQuote.Double else CommandQuote.Single
                started = true
                hasQuotes = true
                continue
            }
            val topLevel = substitutionDepth == 0 && parameterDepths.isEmpty()
            if (topLevel && started &&
                ((redirects && (hasQuotes || !opensRedirection(current))) || (ch == '&' && next == '>'))
            ) {
                pushToken(index)
            }
            if (redirections != null && redirects && topLevel && !hasQuotes && opensRedirection(current)) {
                redirections[tokens.size] = false
            }
            if (isSeparator(ch) && topLevel) {
                if (started) {
                    pushToken(index)
                    started = false
                }
                continue
            }
            current.append(ch)
            started = true
        }

        if (quote != null || escaping || inBackticks || substitutionDepth > 0 || parameterDepths.isNotEmpty()) return null
        if (started) pushToken(input.length)
        return tokens
    }

    /** Reads the escape at [index] of a `$'…'` word into [out] and returns the index of its last character. */
    private fun appendAnsiEscape(input: String, index: Int, out: StringBuilder): Int {
        var at = index
        var bytes: ArrayList<Byte>? = null
        while (input.commandChar(at) == '\\') {
            val hex = input.commandChar(at + 1) == 'x'
            val digitsStart = if (hex) at + 2 else at + 1
            val end = digitsEnd(input, digitsStart, if (hex) 2 else 3, if (hex) HEX_DIGITS else "01234567")
            if (end == digitsStart) break
            val value = input.substring(digitsStart, end).toInt(if (hex) 16 else 8)
            bytes = (bytes ?: ArrayList()).apply { add(value.toByte()) }
            at = end
        }
        if (bytes != null) {
            out.append(bytes.toByteArray().toString(Charsets.UTF_8))
            return at - 1
        }
        val kind = input[index + 1]
        if (kind == 'u' || kind == 'U') {
            val end = digitsEnd(input, index + 2, if (kind == 'u') 4 else 8, HEX_DIGITS)
            val code = if (end > index + 2) input.substring(index + 2, end).toLong(16) else -1
            // Surrogates and values past U+10FFFF have no character to show; keep them as written.
            if (code in 0..0xD7FF || code in 0xE000..0x10FFFF) {
                out.appendCodePoint(code.toInt())
                return end - 1
            }
        }
        when (kind) {
            'a' -> out.append('\u0007')
            'b' -> out.append('\b')
            'e', 'E' -> out.append('\u001B')
            'f' -> out.append('\u000C')
            'n' -> out.append('\n')
            'r' -> out.append('\r')
            't' -> out.append('\t')
            'v' -> out.append('\u000B')
            '\\', '\'', '"', '?' -> out.append(kind)
            else -> out.append('\\').append(kind)
        }
        return index + 1
    }

    private fun digitsEnd(input: String, start: Int, limit: Int, digits: String): Int {
        var at = start
        while (at < start + limit && input.commandChar(at) in digits) at++
        return at
    }

    /** True for `C:`, `.` or `..`, alone or followed by a backslash and no space. */
    private fun opensWindowsPath(word: CharSequence): Boolean {
        val prefix = when {
            word.length >= 2 && word[0].isCommandLetter() && word[1] == ':' -> 2
            word.startsWith("..") -> 2
            word.startsWith('.') -> 1
            else -> return false
        }
        if (word.length == prefix) return true
        return word[prefix] == '\\' && (prefix until word.length).none { word[it].isCommandSpace() }
    }

    /** True when [word] can still grow into a redirection operator, such as `2` or `2>` before `>`. */
    private fun opensRedirection(word: CharSequence): Boolean {
        if (word.isEmpty()) return true
        var at = 0
        when {
            word[0].isCommandDigit() -> while (at < word.length && word[at].isCommandDigit()) at++
            word[0] == '*' -> at = 1
            word[0] == '&' -> return word.length == 1 || (word.length == 2 && word[1] == '>')
            word[0] == '{' -> {
                at = 1
                while (at < word.length && word[at].isCommandNamePart()) at++
                if (at == 1 || word[1].isCommandDigit() || at == word.length || word[at] != '}') return false
                at++
            }
        }
        while (at < word.length && (word[at] == '<' || word[at] == '>')) at++
        return at == word.length
    }

    private fun readHeredocDelimiter(command: String, start: Int, stripTabs: Boolean): CommandHeredocStart? {
        var index = start
        while (command.commandChar(index) == ' ' || command.commandChar(index) == '\t') index++

        val wordStart = index
        val delimiter = StringBuilder()
        var quote: Char? = null
        var escaping = false
        var quoted = false
        while (index < command.length) {
            val ch = command[index]
            val next = command.commandChar(index + 1)
            if (escaping) {
                if (quote == '"' && ch !in "\$`\"\\\n") delimiter.append('\\')
                delimiter.append(ch)
                escaping = false
            } else if (ch == '\\' && quote != '\'') {
                escaping = true
                quoted = true
            } else if (quote != null) {
                if (ch == quote) quote = null else delimiter.append(ch)
            } else if (ch == '"' || ch == '\'') {
                quote = ch
                quoted = true
            } else if (ch == '$' && next == '$') {
                delimiter.append("$$")
                index++
            } else if (ch == '$' && next == '\'') {
                var close = index + 2
                while (close < command.length && command[close] != '\'') close += if (command[close] == '\\') 2 else 1
                if (close >= command.length) return null
                delimiter.append(words(command.substring(index, close + 1))?.firstOrNull().orEmpty())
                quoted = true
                index = close
            } else if (ch.isCommandSpace() || ch in ";&|<>()") {
                break
            } else {
                delimiter.append(ch)
            }
            index++
        }

        if (index == wordStart || quote != null || escaping) return null
        return CommandHeredocStart(CommandHeredoc(delimiter.toString(), stripTabs, quoted), index)
    }

    /** The index after the bodies of [heredocs], or -1 when one does not end. */
    private fun heredocBodyEnd(command: String, start: Int, heredocs: List<CommandHeredoc>): Int {
        var cursor = start
        val line = StringBuilder()
        for (heredoc in heredocs) {
            line.setLength(0)
            while (true) {
                val newline = command.indexOf('\n', cursor)
                val lineEnd = if (newline < 0) command.length else newline
                // Shells drop a backslash-newline in an unquoted body, so a physical line alone does not
                // end it. bash and zsh match the joined line and dash does not, so a delimiter formed
                // across a continuation leaves the body end unknown.
                val continued = line.isNotEmpty()
                val textEnd = if (lineEnd > cursor && command[lineEnd - 1] == '\r') lineEnd - 1 else lineEnd
                line.append(command, cursor, textEnd)
                var backslashes = 0
                while (lineEnd - backslashes > cursor && command[lineEnd - backslashes - 1] == '\\') backslashes++
                cursor = if (newline < 0) command.length else newline + 1

                var from = 0
                if (heredoc.stripTabs) while (from < line.length && line[from] == '\t') from++
                if (line.length - from == heredoc.delimiter.length && line.endsWith(heredoc.delimiter)) {
                    if (continued) return -1
                    break
                }
                if (!heredoc.quoted && backslashes % 2 == 1) line.setLength(line.length - 1) else line.setLength(0)
                if (newline < 0) return -1
            }
        }
        return cursor
    }

    /** Cuts [command] after its first command, whose comments are dropped. */
    fun splitFirst(command: String): CommandSplit {
        var quote: CommandQuote? = null
        var hereStringQuote: Char? = null
        var escaping = false
        var inBackticks = false
        var substitutionDepth = 0
        val parameterDepths = ArrayList<Int>()
        val heredocs = ArrayList<CommandHeredoc>()
        val uncommented = StringBuilder()
        var copied = 0
        var commentStart = -1
        var separatorIndex = -1
        var separatorLength = 0
        var firstBeforeHeredocs: String? = null
        fun textUntil(end: Int) = uncommented.toString() + command.substring(minOf(copied, end), end)

        var index = -1
        while (++index < command.length) {
            val ch = command[index]
            val next = command.commandChar(index + 1)
            if (hereStringQuote != null) {
                if (ch == hereStringQuote && next == '@' && (index == 0 || command[index - 1] == '\n')) {
                    hereStringQuote = null
                    index++
                }
                continue
            }
            if (commentStart >= 0) {
                if (ch != '\n') continue
                uncommented.append(command, copied, commentStart)
                copied = index
                commentStart = -1
            }
            if (escaping) {
                escaping = false
                continue
            }
            if (ch == '\\' && quote != CommandQuote.Single) {
                escaping = true
                continue
            }
            if (inBackticks) {
                if (ch == '`') inBackticks = false
                continue
            }
            if (quote != null) {
                index = expansionEnd(command, index, quote, null)
                if (ch == quote.close) quote = null
                continue
            }
            if (ch == '$' && (next == '$' || next == '\'')) {
                if (next == '\'') quote = CommandQuote.Ansi
                index++
                continue
            }
            if (ch == '@' && (next == '"' || next == '\'')) {
                val after = command.commandChar(index + 2)
                if (after == '\n' || (after == '\r' && command.commandChar(index + 3) == '\n')) {
                    hereStringQuote = next
                    index++
                    continue
                }
            }
            if (ch == '"' || ch == '\'') {
                quote = if (ch == '"') CommandQuote.Double else CommandQuote.Single
                continue
            }
            if (ch == '`') {
                inBackticks = true
                continue
            }
            val inParameter = parameterDepths.isNotEmpty() && parameterDepths.last() == substitutionDepth
            if (ch == '#' && !inParameter &&
                (index == 0 || isSeparator(command[index - 1]) || command[index - 1] in ";&|(")
            ) {
                commentStart = index
                continue
            }
            if (ch == '$' && next == '{') {
                parameterDepths += substitutionDepth
                index++
                continue
            }
            if (ch == '{' && inParameter) {
                parameterDepths += substitutionDepth
                continue
            }
            if (ch == '}' && inParameter) {
                parameterDepths.removeAt(parameterDepths.lastIndex)
                continue
            }
            if ((ch == '$' || ch == '<' || ch == '>') && next == '(') {
                substitutionDepth++
                index++
                continue
            }
            if (!inParameter && (ch == '(' || (ch == ')' && substitutionDepth > 0))) {
                substitutionDepth += if (ch == '(') 1 else -1
                continue
            }
            if (substitutionDepth > 0 || parameterDepths.isNotEmpty()) continue

            if (ch == '<' && next == '<') {
                if (command.commandChar(index + 2) == '<') {
                    index += 2
                    continue
                }
                val stripTabs = command.commandChar(index + 2) == '-'
                val delimiter = readHeredocDelimiter(command, index + if (stripTabs) 3 else 2, stripTabs)
                    ?: return CommandSplit(command.commandTrim(), null, null)
                heredocs += delimiter.heredoc
                index = delimiter.end - 1
                continue
            }
            if (ch == '>' && next == '|') {
                index++
                continue
            }

            val double = (ch == '&' && next == '&') || (ch == '|' && (next == '|' || next == '&'))
            val previous = command.commandChar(index - 1)
            val redirects = ch == '&' && (previous == '>' || previous == '<' || next == '>')
            if ((!double && ch !in ";&|\n") || redirects) continue
            val length = if (double) 2 else 1

            if (ch == '\n' && heredocs.isNotEmpty()) {
                val first = (firstBeforeHeredocs ?: textUntil(index)).commandTrimStart()
                val before = if (separatorIndex < 0) "" else {
                    command.substring(separatorIndex + separatorLength, index).commandTrim()
                }
                val bodyEnd = heredocBodyEnd(command, index + 1, heredocs)
                val following = if (bodyEnd < 0) "" else command.substring(bodyEnd).commandTrim()
                val remaining = if (before.isEmpty() || following.isEmpty()) before + following else "$before\n$following"
                val separator = if (separatorIndex < 0) "\n" else {
                    command.substring(separatorIndex, separatorIndex + separatorLength)
                }
                return CommandSplit(first, remaining.ifEmpty { null }, separator)
            }
            if (heredocs.isNotEmpty()) {
                if (separatorIndex < 0) {
                    separatorIndex = index
                    separatorLength = length
                    firstBeforeHeredocs = textUntil(index)
                }
                index += length - 1
                continue
            }
            return CommandSplit(
                first = textUntil(index).commandTrimStart(),
                remaining = command.substring(index + length).commandTrim().ifEmpty { null },
                separator = command.substring(index, index + length),
            )
        }

        if (commentStart >= 0) {
            uncommented.append(command, copied, commentStart)
            copied = command.length
        }
        return CommandSplit(textUntil(command.length).commandTrim(), null, null)
    }
}

/** Drops whole-line comments before the first command. Null when nothing else is left. */
internal fun commandWithoutLeadingComments(command: String): String? {
    var at = command.skipCommandSpace(0)
    while (command.commandChar(at) == '#') {
        val newline = command.indexOf('\n', at)
        if (newline < 0) return null
        at = command.skipCommandSpace(newline + 1)
    }
    return if (at >= command.length) null else command.substring(at)
}

/**
 * Joins lines that end in a backslash. Bash keeps a backslash before CR, so only labels, not the
 * displayed script, treat backslash-CRLF as a continuation.
 */
internal fun commandWithoutLineContinuations(command: String, joinCrlf: Boolean = true): String {
    if (!command.contains("\\\n") && !command.contains("\\\r\n")) return command
    val joined = StringBuilder(command.length)
    var quote: CommandQuote? = null
    var index = -1
    while (++index < command.length) {
        val ch = command[index]
        val next = command.commandChar(index + 1)
        if (ch == '\\' && quote != CommandQuote.Single) {
            if (quote != CommandQuote.Ansi) {
                if (next == '\n') {
                    index++
                    continue
                }
                if (joinCrlf && next == '\r' && command.commandChar(index + 2) == '\n') {
                    index += 2
                    continue
                }
            }
            joined.append(ch)
            if (++index < command.length) joined.append(command[index])
            continue
        }
        if (quote != null) {
            if (ch == quote.close) quote = null
        } else if (ch == '$' && (next == '$' || next == '\'')) {
            if (next == '\'') quote = CommandQuote.Ansi
            joined.append(ch).append(next)
            index++
            continue
        } else if (ch == '"') {
            quote = CommandQuote.Double
        } else if (ch == '\'') {
            quote = CommandQuote.Single
        }
        joined.append(ch)
    }
    return joined.toString()
}
