package dev.mako.vita.protocol

import java.util.concurrent.CancellationException

/**
 * A script inside a shell command, such as the code given to `python -c`. The original spelling of `text[i]`,
 * escapes included, spans `starts[i]` until `ends[i]` in the command.
 */
data class EmbeddedScript(
    val language: String,
    val text: String,
    val starts: List<Int>,
    val ends: List<Int>,
)

private const val MAX_SCRIPT_DEPTH = 4

/** Finds the scripts in a shell command, in source order. Empty when the command does not parse cleanly. */
fun embeddedScripts(command: String): List<EmbeddedScript> {
    val found = ArrayList<EmbeddedScript>()
    if (!command.contains("\r\n")) {
        EmbeddedScriptFinder(command, null, 0, found).find()
        return found
    }
    // The shell reads CR as part of a word, so parse CRLF as LF; each LF spans its CRLF.
    val text = StringBuilder(command.length)
    val starts = EmbeddedScriptOffsets(command.length)
    val ends = EmbeddedScriptOffsets(command.length)
    for (at in command.indices) {
        if (command[at] == '\r' && command.commandChar(at + 1) == '\n') continue
        text.append(command[at])
        starts.add(if (command[at] == '\n' && command.commandChar(at - 1) == '\r') at - 1 else at)
        ends.add(at + 1)
    }
    EmbeddedScriptFinder(text.toString(), EmbeddedScriptText("", starts.toList(), ends.toList()), 0, found).find()
    return found
}

private class EmbeddedScriptOffsets(capacity: Int) {
    private var values = IntArray(capacity)
    private var size = 0

    fun add(value: Int) {
        if (size == values.size) values = values.copyOf(maxOf(16, size * 2))
        values[size++] = value
    }

    fun toList(): List<Int> = values.copyOf(size).asList()
}

private class EmbeddedScriptText(val text: String, val starts: List<Int>, val ends: List<Int>) {
    fun from(start: Int): EmbeddedScriptText {
        if (start == 0) return this
        val at = minOf(start, text.length)
        return EmbeddedScriptText(text.substring(at), starts.subList(at, starts.size), ends.subList(at, ends.size))
    }
}

/** Builds text whose characters remember where they came from. */
private class EmbeddedScriptBuilder {
    private val text = StringBuilder()
    private val starts = EmbeddedScriptOffsets(16)
    private val ends = EmbeddedScriptOffsets(16)

    private fun add(ch: Char, start: Int, length: Int) {
        text.append(ch)
        starts.add(start)
        ends.add(start + length)
    }

    fun addRaw(raw: CharSequence, start: Int) {
        for (at in raw.indices) add(raw[at], start + at, 1)
    }

    /** Adds `[start, end)` of [source] without its escapes. False when that does not spell [value]. */
    fun addEscaped(source: String, start: Int, end: Int, value: String, doubleQuoted: Boolean): Boolean {
        val before = text.length
        var at = start
        while (at < end) {
            val next = if (at + 1 < end) source[at + 1] else COMMAND_END
            if (source[at] == '\\' && at + 1 < end && (!doubleQuoted || next in "\$`\"\\\n")) {
                // A backslash-newline joins lines and spells nothing.
                if (next != '\n') add(next, at, 2)
                at += 2
            } else {
                add(source[at], at, 1)
                at++
            }
        }
        return text.length - before == value.length && text.endsWith(value)
    }

    fun build() = EmbeddedScriptText(text.toString(), starts.toList(), ends.toList())
}

/** Finds the scripts in [source]. [origin] maps its characters onto the whole command. */
private class EmbeddedScriptFinder(
    private val source: String,
    private val origin: EmbeddedScriptText?,
    private val depth: Int,
    private val found: MutableList<EmbeddedScript>,
) {
    fun find() {
        visit(parseCommandShell(source) ?: return)
    }

    private fun visit(nodes: List<CommandShellNode>) {
        for (node in nodes) {
            if (node is CommandShellCommand) {
                visitCommand(node)
                if (node.name != null) visitNested(node.name)
                visit(node.prefix)
                visit(node.suffix)
            } else {
                visitNested(node)
            }
        }
    }

    private fun visitNested(node: CommandShellNode) {
        for (region in commandShellRegions(source, node)) {
            visit(parseCommandShell(source, region.start, region.end, region.closed, region.depth) ?: continue)
        }
    }

    private fun add(language: String, script: EmbeddedScriptText?) {
        if (script == null || script.text.all { it.isCommandSpace() }) return
        val embedded = EmbeddedScript(
            language,
            script.text,
            starts = if (origin == null) script.starts else script.starts.map { origin.starts[it] },
            ends = if (origin == null) script.ends else script.ends.map { origin.ends[it - 1] },
        )
        found += embedded
        if (language == "shellscript" && depth + 1 < MAX_SCRIPT_DEPTH) {
            val nestedOrigin = EmbeddedScriptText("", embedded.starts, embedded.ends)
            EmbeddedScriptFinder(embedded.text, nestedOrigin, depth + 1, found).find()
        }
    }

    private fun visitCommand(command: CommandShellCommand) {
        val words = listOfNotNull(command.name) + command.suffix.filterIsInstance<CommandShellWord>()
        if (command.name == null) return
        val tokens = words.map { it.value }
        val index = programIndex(words, tokens)
        if (index >= words.size) return
        val name = programName(words[index])
        val args = words.subList(index + 1, words.size)
        var stdinLanguage: String? = null
        if (name in commandShells) {
            val language = if (name == "fish") "fish" else "shellscript"
            val invocation = commandShellInvocation(name, tokens, index + 1)
            val word = invocation.index?.let(words::getOrNull)
            if (word != null) add(language, textOf(word)?.from(invocation.offset))
            if (invocation.stdin) stdinLanguage = language
        } else {
            val interpreter = embeddedScriptInterpreter(name, args)
            if (interpreter != null) {
                val scripts = readArguments(interpreter, args)
                for (script in scripts.scripts) add(interpreter.language, textOf(script.word)?.from(script.start))
                val readsStdin = scripts.usesStdin || (scripts.scripts.isEmpty() && !scripts.fromFile)
                if (interpreter.stdin != EmbeddedScriptInterpreter.Stdin.Never && readsStdin) {
                    stdinLanguage = interpreter.language
                }
            }
        }

        val writtenLanguage by lazy(LazyThreadSafetyMode.NONE) { writtenFileLanguage(name, command, args) }
        for (redirect in command.redirects) {
            val toStdin = redirect.isFor(0)
            val heredoc = redirect.heredoc
            if (heredoc != null) {
                val language = (if (toStdin) stdinLanguage ?: writtenLanguage else null)
                    ?: embeddedScriptDelimiterLanguage(heredoc.delimiter)
                if (language != null) add(language, textBetween(heredoc.bodyStart, heredoc.bodyEnd))
            } else if (redirect.operator == "<<<" && toStdin && stdinLanguage != null && redirect.target != null) {
                add(stdinLanguage, textOf(redirect.target))
            }
        }
    }

    private fun textBetween(start: Int, end: Int) =
        EmbeddedScriptText(source.substring(start, end), (start until end).toList(), (start + 1..end).toList())

    /** The text of [word] once the shell has read it, or null when it cannot be mapped onto the source. */
    private fun textOf(word: CommandShellWord): EmbeddedScriptText? {
        val builder = EmbeddedScriptBuilder()
        val parts = word.parts
        if (parts == null) {
            return if (builder.addEscaped(source, word.start, word.end, word.value, false)) builder.build() else null
        }
        for (part in parts) {
            when (part.kind) {
                CommandShellPart.Kind.Literal ->
                    if (!builder.addEscaped(source, part.start, part.end, part.value, false)) return null
                CommandShellPart.Kind.SingleQuoted -> builder.addRaw(part.value, part.start + 1)
                CommandShellPart.Kind.AnsiQuoted -> {
                    // Escapes such as \x41 do not map character for character.
                    if (part.value != source.commandSlice(part.start + 2, part.end - 1)) return null
                    builder.addRaw(part.value, part.start + 2)
                }
                CommandShellPart.Kind.DoubleQuoted -> for (child in part.children) {
                    if (child.kind != CommandShellPart.Kind.Literal) builder.addRaw(child.value, child.start)
                    else if (!builder.addEscaped(source, child.start, child.end, child.value, true)) return null
                }
                CommandShellPart.Kind.Expansion -> builder.addRaw(source.substring(part.start, part.end), part.start)
            }
        }
        return builder.build()
    }
}

private fun programName(word: CommandShellWord): String {
    // Bash reads `C:\Python312\python.exe` unquoted as escapes; Windows meant a path.
    var path = if ('\\' in word.text) word.text else word.value
    if ('\\' in word.text) {
        if (path.startsWith('"') || path.startsWith('\'')) path = path.substring(1)
        if (path.endsWith('"') || path.endsWith('\'')) path = path.dropLast(1)
    }
    return path.commandBaseName().lowercase().removeSuffix(".exe")
}

private fun isEnvironmentAssignment(token: String): Boolean =
    token.skipCommandName(0).let { it > 0 && token.commandChar(it) == '=' }

/** The index of the program a command runs once launchers such as `env` and `timeout` are skipped. */
private fun programIndex(words: List<CommandShellWord>, tokens: List<String>): Int {
    var index = 0
    while (index < words.size) {
        val name = programName(words[index])
        if (name == "env" || name == "sudo") {
            index++
            var options = true
            while (index < words.size) {
                val token = tokens[index]
                if (isEnvironmentAssignment(token)) {
                    index++
                } else if (options && token == "--") {
                    options = false
                    index++
                } else if (options && token.startsWith('-')) {
                    val option = commandWrapperOption(name, token, tokens.getOrNull(index + 1))
                    index += (option as? CommandTarget.Words)?.value ?: return words.size
                } else {
                    break
                }
            }
        } else {
            val target = if (name in commandShellBuiltinWrappers) commandShellWrapperTarget(name, tokens, index + 1)
            else commandWrappedBy(name, tokens, index)
            index = (target as? CommandTarget.Words)?.value ?: break
        }
    }
    return index
}

private class EmbeddedScriptArgument(val word: CommandShellWord, val start: Int)

private class EmbeddedScriptArguments(
    val scripts: List<EmbeddedScriptArgument>,
    val fromFile: Boolean,
    val usesStdin: Boolean = false,
)

private fun readArguments(interpreter: EmbeddedScriptInterpreter, args: List<CommandShellWord>): EmbeddedScriptArguments {
    val alwaysReadsStdin = interpreter.stdin == EmbeddedScriptInterpreter.Stdin.Always
    val positionals = ArrayList<CommandShellWord>()
    val scripts = ArrayList<EmbeddedScriptArgument>()
    var optionsEnded = false
    var fromFile = false
    var usesStdin = false
    var index = -1
    while (++index < args.size) {
        val arg = args[index]
        val flag = if (interpreter.ignoreCase) arg.value.lowercase() else arg.value
        if (!optionsEnded && flag == "--") {
            optionsEnded = true
            continue
        }
        if (optionsEnded || !flag.startsWith('-') || flag == "-") {
            positionals += arg
            if (!alwaysReadsStdin && interpreter.subcommand == null) break
            continue
        }
        var name = flag
        var value: String? = null
        if (flag.startsWith("--") && '=' in flag) {
            name = flag.substringBefore('=')
            value = flag.substringAfter('=')
        }
        val bundle = interpreter.bundledFlags(flag)
        if (bundle in 1 until flag.length) {
            name = "-${flag[bundle]}"
            value = flag.substring(bundle + 1).ifEmpty { null }
        }
        val next = args.getOrNull(index + 1)
        if (interpreter.takesScriptFile(name)) {
            if (!interpreter.repeatable) return EmbeddedScriptArguments(scripts, fromFile = true)
            val file = value ?: next?.value ?: return EmbeddedScriptArguments(scripts, fromFile = true)
            if (interpreter.stdinScriptFile && file == "-") usesStdin = true
            // SQL shells run `-f` files and `-c` statements alike, in order.
            fromFile = true
            if (value == null) index++
            continue
        }
        val optional = name in interpreter.optionalInline
        if (optional || interpreter.inline(name)) {
            if (optional && value == null && (next == null || next.value.startsWith('-'))) continue
            if (value != null) scripts += EmbeddedScriptArgument(arg, flag.length - value.length)
            else if (next != null) scripts += EmbeddedScriptArgument(next, 0)
            else return EmbeddedScriptArguments(scripts, fromFile = true)
            if (!interpreter.repeatable) return EmbeddedScriptArguments(scripts, fromFile)
            if (value == null) index++
            continue
        }
        if (value == null && interpreter.takesValue(name)) index++
    }

    if (interpreter.subcommand != null) {
        if (positionals.firstOrNull()?.value != interpreter.subcommand) return EmbeddedScriptArguments(scripts, fromFile = true)
        return EmbeddedScriptArguments(positionals.drop(1).take(1).map { EmbeddedScriptArgument(it, 0) }, fromFile = false)
    }
    if (interpreter.positionalScript != null) {
        positionals.drop(interpreter.positionalScript).mapTo(scripts) { EmbeddedScriptArgument(it, 0) }
    }
    // SQL shells take databases as positional arguments, not script files.
    if (alwaysReadsStdin || usesStdin) return EmbeddedScriptArguments(scripts, fromFile, usesStdin)
    val first = positionals.firstOrNull()
    return EmbeddedScriptArguments(scripts, fromFile = first != null && first.value != "-")
}

private val fileWritingOperators = setOf(">", ">>", ">|", "&>", "&>>")

private fun writtenFileLanguage(name: String, command: CommandShellCommand, args: List<CommandShellWord>): String? {
    val path = when (name) {
        "cat" -> command.redirects.lastOrNull { it.operator in fileWritingOperators && it.isFor(1) }?.target?.value
        "tee" -> args.firstOrNull { !it.value.startsWith('-') }?.value
        else -> null
    }
    return if (path.isNullOrEmpty()) null else embeddedScriptFileLanguage(path)
}

/**
 * Restyles highlighted shell [lines] of [code] so that each embedded script has its own grammar's colors.
 * A script that [tokenize] throws for keeps the colors around it.
 */
fun withEmbeddedScripts(
    code: String,
    lines: List<List<SyntaxToken>>,
    embedded: List<EmbeddedScript>,
    tokenize: (text: String, language: String) -> List<List<SyntaxToken>>,
): List<List<SyntaxToken>> {
    if (embedded.isEmpty()) return lines
    val styles = arrayOfNulls<SyntaxToken>(code.length)
    fun paint(token: SyntaxToken, start: Int, end: Int) {
        for (at in maxOf(0, start) until minOf(end, styles.size)) styles[at] = token
    }
    for (line in lines) for (token in line) paint(token, token.offset, token.offset + token.content.length)
    for (script in embedded) {
        val scriptLines = try {
            tokenize(script.text, script.language)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            continue
        }
        for (line in scriptLines) for (token in line) {
            if (token.content.isEmpty()) continue
            val start = script.starts.getOrNull(token.offset) ?: continue
            val end = script.ends.getOrNull(token.offset + token.content.length - 1) ?: continue
            paint(token, start, end)
        }
    }
    return restyledLines(code, styles)
}

private fun restyledLines(code: String, styles: Array<SyntaxToken?>): List<List<SyntaxToken>> {
    val lines = ArrayList<List<SyntaxToken>>()
    var start = 0
    while (true) {
        val newline = code.indexOf('\n', start)
        val end = if (newline < 0) code.length else if (newline > start && code[newline - 1] == '\r') newline - 1 else newline
        val tokens = ArrayList<SyntaxToken>()
        var index = start
        while (index < end) {
            val style = styles[index]
            var next = index + 1
            while (next < end && styles[next]?.color == style?.color && styles[next]?.fontStyle == style?.fontStyle) next++
            tokens += SyntaxToken(
                content = code.substring(index, next),
                offset = index,
                color = style?.color?.ifEmpty { null },
                fontStyle = style?.fontStyle?.takeIf { it != 0 },
            )
            index = next
        }
        lines += tokens
        if (newline < 0) return lines
        start = newline + 1
    }
}
