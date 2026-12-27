package dev.mako.vita.protocol

internal const val COMMAND_MAX_SEGMENTS = 64

/**
 * The program a shell command runs, such as `git` for `cd app && git status`. Shell wrappers, launchers and
 * setup are looked through. Null when no single program describes the command. [windowsHost] reads bare
 * backslashes as path separators.
 */
fun commandProgramName(command: String, windowsHost: Boolean = false): String? {
    val labeler = CommandLabeler(if (windowsHost) CommandShellKind.Windows else null)
    return labeler.program(command, 0, execOnly = false)?.name
}

/** A found program. A null [name] is a definite "no single program", which outer wrappers must keep. */
private class CommandProgram(val name: String?)

private val genericCommand = CommandProgram(null)

private val precommandModifiers = setOf("nocorrect", "noglob", "time")
private val powerShellSetupPrograms = setOf("pop-location", "push-location", "set-location")
private val skippableSudoProbes = setOf("[", "[[", "test", "true")
private val declarationPrograms = setOf("declare", "export", "local", "readonly", "typeset")
private const val NON_PROGRAM_PREFIXES = "<>(){}[];|&\$`#!%@:"
private const val NON_PROGRAM_SUFFIXES = "){]}`"

// Small first steps. The next command says more about the work, when there is one to name.
private val leadInPrograms = setOf("date", "echo", "mkdir", "printf", "pwd", "write-host", "write-output")

private val terminalShellPrograms = setOf(
    "and", "begin", "break", "case", "catch", "continue", "coproc", "do", "done", "elif", "else", "end", "esac",
    "exec", "exit", "false", "fi", "finally", "for", "foreach", "function", "if", "in", "not", "or", "repeat",
    "return", "select", "switch", "then", "try", "until", "while",
)

private val nonDescriptiveShellPrograms = terminalShellPrograms + setOf(
    "!", "#", ".", ":", "[", "[[", "alias", "autoload", "bg", "bind", "bindkey", "builtin", "caller", "cd",
    "command", "compgen", "complete", "compopt", "declare", "dirs", "disown", "enable", "eval", "export", "fc",
    "fg", "getopts", "history", "jobs", "let", "local", "logout", "mapfile", "nocorrect", "noglob", "popd",
    "pushd", "read", "readarray", "readonly", "set", "setopt", "shift", "shopt", "source", "suspend", "test",
    "time", "times", "trap", "true", "type", "typeset", "ulimit", "umask", "unalias", "unset", "unsetopt", "wait",
)

private val controlFlowOpeners = setOf("if", "for", "while", "until", "select", "case")
private val controlFlowClosers = setOf("fi", "done", "esac")

/** The program named by a literal path or word, or null when it cannot be one. */
internal fun commandStaticProgram(value: String): String? {
    val word = value.commandTrim()
    if (word.isEmpty()) return null
    // A URL or drive-relative name such as `http:x`, but not `C:\x`.
    if (word[0].isCommandLetter()) {
        var at = 1
        while (at < word.length && (word[at].isCommandLetter() || word[at].isCommandDigit() || word[at] in "+.-")) at++
        if (word.commandChar(at) == ':' && word.commandChar(at + 1) != '\\' && word.commandChar(at + 1) != '/') return null
    }
    val program = word.commandBaseName()
    if (program.isEmpty() || (program.hasCommandSpace() && !word.hasCommandPathSeparator())) return null
    if (program.first() in NON_PROGRAM_PREFIXES || program.last() in NON_PROGRAM_SUFFIXES) return null
    return program
}

/** True for `name=…` and `name+=…`. */
internal fun isAssignmentWord(token: String): Boolean {
    val end = token.skipCommandName(0)
    if (end == 0) return false
    return token.commandChar(end) == '=' || (token.commandChar(end) == '+' && token.commandChar(end + 1) == '=')
}

internal fun definesFunction(command: String): Boolean {
    val nameEnd = command.skipCommandName(0)
    if (nameEnd == 0) return false
    var at = command.skipCommandSpace(nameEnd)
    if (command.commandChar(at) != '(') return false
    at = command.skipCommandSpace(at + 1)
    if (command.commandChar(at) != ')') return false
    return command.commandChar(command.skipCommandSpace(at + 1)) == '{'
}

/** The pipeline after a leading `!`, or null when there is none. */
private fun negatedPipeline(command: String): String? {
    val bang = command.skipCommandSpace(0)
    if (command.commandChar(bang) != '!') return null
    val start = command.skipCommandSpace(bang + 1)
    return if (start == bang + 1 || start == command.length) null else command.substring(start)
}

private fun opensHereString(command: String): Boolean {
    val at = command.skipCommandSpace(0)
    if (command.commandChar(at) != '@') return false
    val quote = command.commandChar(at + 1)
    if (quote != '"' && quote != '\'') return false
    val next = command.commandChar(at + 2)
    return next == '\n' || (next == '\r' && command.commandChar(at + 3) == '\n')
}

private fun opensWithQuote(command: String): Boolean {
    var at = command.skipCommandSpace(0)
    if (command.commandChar(at) == '$') at++
    return command.commandChar(at) == '"' || command.commandChar(at) == '\''
}

/** The variable that a word such as `$tool` or `${tool[@]}` stands for. */
private fun referencedAlias(token: String): String? {
    if (token.commandChar(0) != '$') return null
    val braced = token.commandChar(1) == '{'
    val start = if (braced) 2 else 1
    val end = token.skipCommandName(start)
    if (end == start) return null
    val rest = token.substring(end)
    val complete = if (braced) rest == "}" || rest == "[@]}" else rest.isEmpty()
    return if (complete) token.substring(start, end) else null
}

// cmd reads the text after /c or /k itself. When that text opens with a doubled quote, cmd drops the
// first and the last quote and runs the rest, so the inner quotes still hold a spaced path together.
private fun cmdDoubleQuotedCommandLine(payload: String): String? {
    val last = payload.lastIndexOf('"')
    return if (payload.startsWith("\"\"") && last > 1) payload.substring(1, last) + payload.substring(last + 1) else null
}

private fun redirectionEndAt(tokens: List<String>, index: Int, redirections: Map<Int, Boolean>): Int {
    val token = tokens.getOrNull(index)
    if (token.isNullOrEmpty() || index !in redirections || token.startsWith("<(") || token.startsWith(">(")) return -1
    return commandRedirectionEnd(token)
}

/**
 * The index after the redirection at [index], or null when there is none. One past the end of [tokens]
 * means the operand is missing.
 */
private fun indexAfterRedirection(tokens: List<String>, index: Int, redirections: Map<Int, Boolean>): Int? {
    val end = redirectionEndAt(tokens, index, redirections)
    if (end < 0) return null
    if (end < tokens[index].length || redirections[index] == true) return index + 1
    return if (index + 1 >= tokens.size) tokens.size + 1 else index + 2
}

private fun StringBuilder.appendQuoted(word: String) {
    append('\'').append(word.replace("'", "'\\''")).append('\'')
}

// Redirection operators stay unquoted so splitting the result again keeps them distinct from literal
// words such as a quoted '>out'.
private fun serializeTokens(tokens: List<String>, start: Int, redirections: Map<Int, Boolean>): String = buildString {
    for (index in start until tokens.size) {
        if (index > start) append(' ')
        val token = tokens[index]
        val end = redirectionEndAt(tokens, index, redirections)
        if (end < 0) {
            appendQuoted(token)
        } else {
            append(token, 0, end)
            if (end < token.length || redirections[index] == true) appendQuoted(token.substring(end))
        }
    }
}

private fun isOrGuardExit(program: String, separator: String?, afterOrGuard: Boolean): Boolean =
    afterOrGuard && (program == "exit" || program == "return") && separator?.startsWith('|') != true

/** Waiting is not what a command is about when more follows. */
private fun forSegment(program: CommandProgram?, remaining: String?): CommandProgram? {
    val waits = program?.name == "sleep" && remaining != null && commandWithoutLeadingComments(remaining) != null
    return if (waits) genericCommand else program
}

private class CommandLabeler(private val shell: CommandShellKind?) {
    private val tokenizer = CommandTokenizer(shell)

    fun program(
        command: String,
        depth: Int,
        execOnly: Boolean,
        segments: Int = COMMAND_MAX_SEGMENTS,
        afterOrGuard: Boolean = false,
    ): CommandProgram? {
        if (segments <= 0) return null
        commandPowerShellCall(command)?.let { call -> return call.program?.let(::CommandProgram) }
        return parse(command, depth, execOnly, segments, afterOrGuard)
            ?: if (execOnly) null else aliasedProgram(command)
    }

    private fun payloadProgram(kind: CommandShellKind, script: String, depth: Int, segments: Int): CommandProgram? {
        val labeler = if (kind == shell) this else CommandLabeler(kind)
        return labeler.program(script, depth + 1, execOnly = false, segments)
    }

    private fun parse(
        command: String,
        depth: Int,
        execOnly: Boolean,
        segments: Int,
        afterOrGuard: Boolean,
    ): CommandProgram? {
        if (depth >= 8) return null
        val uncommented = commandWithoutLeadingComments(command) ?: return null
        if (commandOpensBlock(uncommented) || definesFunction(uncommented)) return null
        // `&&` and `||` inside a `[[ ... ]]` expression are not top-level command separators. Keep the
        // label conservative instead of scanning the test body.
        if (uncommented.startsWith("[[")) return null
        val split = tokenizer.splitFirst(uncommented)
        val first = split.first
        val remaining = split.remaining
        fun next(execOnly: Boolean = false, afterOrGuard: Boolean = false): CommandProgram? =
            remaining?.let { program(it, depth, execOnly, segments - 1, afterOrGuard) }

        // An unquoted leading `!` negates the pipeline, flipping which `&&`/`||` branch runs next, so
        // label only the negated command and never a later one.
        val negated = if (execOnly) null else negatedPipeline(first)
        if (negated != null) return program(negated, depth + 1, execOnly = false, segments = 1)
        if (opensHereString(first)) return next()
        commandPowerShellAssignment(first)?.let { assignment ->
            if (assignment.setsEnvironment) return next()
            if (commandOpensPowerShellCollection(assignment.value)) return null
            commandPowerShellCall(assignment.value)?.let { call -> return call.program?.let(::CommandProgram) }
            val direct = commandDirectPowerShellCommand(assignment.value)
            if (direct != null && direct.lowercase() !in nonDescriptiveShellPrograms) {
                return program(assignment.value, depth + 1, execOnly = false, segments) ?: CommandProgram(direct)
            }
            return next()
        }
        commandWindowsPath(first, shell == CommandShellKind.Windows)?.let { path ->
            return commandStaticProgram(path)?.let(::CommandProgram)
        }

        val notes = CommandWordNotes()
        val redirections = notes.redirections
        val text = commandWithoutLineContinuations(first).commandTrim()
        val tokens = tokenizer.words(text, notes) ?: return null
        if (tokens.size == 1 && opensWithQuote(first)) {
            val word = tokens[0]
            val isData = word.any { it == '(' || it == ')' || it == '=' } || tokenizer.hasSeparator(word)
            if (isData && !word.hasCommandPathSeparator()) return next(execOnly)
        }

        var index = 0
        var wrapper: String? = null
        var inShell = !execOnly
        var sawAssignment = false
        var sawRedirection = false
        while (index < tokens.size) {
            val token = tokens[index]
            if (token.isEmpty()) return null
            val afterRedirection = indexAfterRedirection(tokens, index, redirections)
            if (afterRedirection != null) {
                if (afterRedirection > tokens.size) return null
                sawRedirection = true
                index = afterRedirection
                continue
            }
            if (isAssignmentWord(token)) {
                sawAssignment = true
                index++
                continue
            }
            if (inShell && token == ":") return if (split.separator == "||") null else next()
            if (token[0] in NON_PROGRAM_PREFIXES && !(token[0] == '$' && '/' in token)) {
                val isProbe = (inShell && token[0] == '[') ||
                    (wrapper == "sudo" && token in skippableSudoProbes &&
                        (token != "[[" || tokens.subList(index + 1, tokens.size).contains("]]")))
                return if (isProbe) next(afterOrGuard = split.separator == "||") else null
            }
            val name = token.commandBaseName()
            val unqualified = name.length == token.length
            if (name == "env" || name == "sudo") {
                wrapper = name
                inShell = false
                index++
                continue
            }
            if (wrapper != null && token == "--") {
                wrapper = null
                index++
                continue
            }
            if (wrapper != null && token.startsWith('-')) {
                when (val option = commandWrapperOption(wrapper, token, tokens.getOrNull(index + 1))) {
                    is CommandTarget.Words -> index += option.value
                    is CommandTarget.Script -> return program(option.text, depth + 1, !inShell, segments)
                    else -> return null
                }
                continue
            }
            val lowerName = name.lowercase()
            val shellName = if (name.endsWith(".exe", ignoreCase = true)) lowerName.dropLast(4) else lowerName
            if (shellName in commandShells) {
                val invocation = commandShellInvocation(shellName, tokens, index + 1)
                if (invocation.index != null) {
                    val script = tokens.getOrNull(invocation.index)?.commandSlice(invocation.offset)
                    if (script.isNullOrEmpty()) return null
                    val kind = if (shellName == "fish") CommandShellKind.Fish else CommandShellKind.Posix
                    return forSegment(payloadProgram(kind, script, depth, segments), remaining)
                }
            }
            if (lowerName in commandWindowsShells) {
                val payload = windowsPayload(lowerName, tokens, notes, text, index + 1, depth, split, segments)
                if (payload != null) return payload.program
            }
            if (lowerName == "start-process") {
                commandStartProcessProgram(tokens, index + 1)?.let { return CommandProgram(it) }
            }
            if (inShell && unqualified && name in precommandModifiers) {
                index++
                if (name == "time" && tokens.getOrNull(index) == "-p") index++
                if (name == "time" && tokens.getOrNull(index) == "--") index++
                if (tokens.getOrNull(index)?.startsWith('-') == true) return null
                continue
            }
            val wrapped = when (val target = commandWrappedBy(name, tokens, index)) {
                is CommandTarget.Script -> payloadProgram(CommandShellKind.Posix, target.text, depth, segments)
                is CommandTarget.Words ->
                    program(serializeTokens(tokens, target.value, redirections), depth + 1, execOnly = true, segments)
                else -> null
            }
            if (wrapped != null) return forSegment(wrapped, remaining)
            if (unqualified && name in commandShellBuiltinWrappers) {
                return builtinWrapped(name, tokens, redirections, index + 1, depth, split, segments, afterOrGuard)
            }
            if ((inShell || (wrapper == "sudo" && name in skippableSudoProbes)) && unqualified && remaining != null &&
                name in nonDescriptiveShellPrograms &&
                (name !in terminalShellPrograms || (name == "false" && split.separator != "&&") ||
                    isOrGuardExit(name, split.separator, afterOrGuard)) &&
                !(inShell && name == "true" && split.separator == "||")
            ) {
                if (notes.hasCommandSubstitution && name in declarationPrograms) return genericCommand
                return next(afterOrGuard = name != "false" && split.separator == "||")
            }
            if (inShell && unqualified && lowerName in powerShellSetupPrograms && remaining != null) return next()
            if (name.isEmpty() || (unqualified && name in nonDescriptiveShellPrograms) ||
                name.first() in NON_PROGRAM_PREFIXES || name.last() in NON_PROGRAM_SUFFIXES
            ) {
                return null
            }
            // `echo … > file` writes something, so it keeps its own label.
            if (lowerName in leadInPrograms && (name == "mkdir" || redirections.isEmpty()) &&
                split.separator?.startsWith('|') != true
            ) {
                val following = next()
                val followingName = following?.name
                if (followingName != null && followingName.lowercase() !in leadInPrograms) return following
            }
            return forSegment(CommandProgram(name), remaining)
        }

        if ((sawAssignment || sawRedirection) && wrapper == null && remaining != null) {
            if (sawAssignment && notes.hasCommandSubstitution) return genericCommand
            return next(!inShell, inShell && split.separator == "||")
        }
        return null
    }

    private class Payload(val program: CommandProgram?)

    /** What a cmd or PowerShell launch runs, or null when its arguments name nothing to run. */
    private fun windowsPayload(
        shell: String,
        tokens: List<String>,
        notes: CommandWordNotes,
        text: String,
        start: Int,
        depth: Int,
        split: CommandSplit,
        segments: Int,
    ): Payload? {
        fun textAfter(index: Int) = text.commandSlice(notes.tokenEnds[index]).commandTrim()
        fun script(script: String): CommandProgram? {
            val whole = if (split.remaining == null) script else "$script ${split.separator} ${split.remaining}"
            return payloadProgram(CommandShellKind.Windows, whole, depth, segments)
        }
        fun words(index: Int, first: String? = tokens.getOrNull(index)): CommandProgram? {
            if (first.isNullOrEmpty()) return null
            val joins = index + 1 < tokens.size && !tokenizer.hasSeparator(first)
            return script(if (joins) "$first ${serializeTokens(tokens, index + 1, notes.redirections)}" else first)
        }

        var index = start - 1
        if (shell == "cmd" || shell == "cmd.exe") {
            while (++index < tokens.size) {
                val option = tokens[index].lowercase()
                if (!option.startsWith("/c") && !option.startsWith("/k")) continue
                if (option.length > 2) {
                    val line = cmdDoubleQuotedCommandLine(textAfter(index - 1).commandSlice(2))
                    return Payload(line?.let(::script) ?: words(index, tokens[index].substring(2)))
                }
                return Payload(cmdDoubleQuotedCommandLine(textAfter(index))?.let(::script) ?: words(index + 1))
            }
            return null
        }

        while (++index < tokens.size) {
            val option = tokens[index]
            val parameter = commandPowerShellParameter(option)
            when {
                parameter == "command" -> return Payload(if (tokens.getOrNull(index + 1) == "-") null else words(index + 1))
                parameter == "file" -> {
                    val file = tokens.getOrNull(index + 1).orEmpty()
                    return Payload(if (file == "-") null else commandStaticProgram(file)?.let(::CommandProgram))
                }
                parameter == "encodedcommand" || commandIsPwshVersion(shell, parameter) -> return Payload(null)
                commandPowerShellTakesValue(parameter) -> index++
                commandPowerShellIsFlag(parameter) -> Unit
                !option.startsWith('-') -> return Payload(commandStaticProgram(option)?.let(::CommandProgram))
            }
        }
        return null
    }

    /** What `builtin`, `command` or `exec` runs. */
    private fun builtinWrapped(
        wrapper: String,
        tokens: List<String>,
        redirections: Map<Int, Boolean>,
        start: Int,
        depth: Int,
        split: CommandSplit,
        segments: Int,
        afterOrGuard: Boolean,
    ): CommandProgram? {
        fun next(): CommandProgram? =
            split.remaining?.let { program(it, depth, execOnly = false, segments - 1, split.separator == "||") }

        val target = commandShellWrapperTarget(wrapper, tokens, start) { from ->
            var at = from
            while (at < tokens.size) at = indexAfterRedirection(tokens, at, redirections) ?: break
            if (at > tokens.size && at > from) null else at
        }
        if (target == CommandTarget.Lookup) return next()
        val targetIndex = (target as? CommandTarget.Words)?.value ?: return null
        val name = tokens.getOrNull(targetIndex) ?: return null
        if (isAssignmentWord(name)) return null

        val execOnly = wrapper == "exec"
        val wrapped = program(serializeTokens(tokens, targetIndex, redirections), depth + 1, execOnly, segments)
        if (wrapped != null) return forSegment(wrapped, split.remaining)
        val skippable = !execOnly && name in nonDescriptiveShellPrograms &&
            (name !in terminalShellPrograms || isOrGuardExit(name, split.separator, afterOrGuard)) &&
            !((name == "true" || name == ":") && split.separator == "||")
        return if (skippable) next() else null
    }

    /** Follows a program kept in a variable, as in `tool=/usr/bin/git; $tool status`. */
    private fun aliasedProgram(command: String): CommandProgram? {
        val aliases = HashMap<String, String>()
        var remaining = command
        var controlFlowDepth = 0
        repeat(COMMAND_MAX_SEGMENTS) {
            val uncommented = commandWithoutLeadingComments(remaining) ?: return null
            val split = tokenizer.splitFirst(uncommented)
            val notes = CommandWordNotes()
            val tokens = tokenizer.words(commandWithoutLineContinuations(split.first), notes) ?: return null
            val leading = tokens.firstOrNull()

            var index = if (leading == "do" || leading == "then") 1 else 0
            while (index < tokens.size) {
                val after = indexAfterRedirection(tokens, index, notes.redirections)
                index = when {
                    after != null && after <= tokens.size -> after
                    isAssignmentWord(tokens[index]) -> index + 1
                    else -> break
                }
            }
            val aliased = tokens.getOrNull(index)?.let(::referencedAlias)?.let(aliases::get)
            if (aliased != null) return forSegment(CommandProgram(aliased), split.remaining)
            if (notes.hasCommandSubstitution) return null

            if (leading in controlFlowClosers) controlFlowDepth = maxOf(0, controlFlowDepth - 1)
            if (leading in controlFlowOpeners) controlFlowDepth++
            if (controlFlowDepth == 0) {
                if (leading == "unset") tokens.drop(1).forEach(aliases::remove)
                val assignments = if (leading == "export") tokens.drop(1) else tokens
                val names = assignments.map { word -> word.skipCommandName(0).takeIf { it > 0 && word.commandChar(it) == '=' } }
                if (names.none { it == null }) {
                    assignments.forEachIndexed { at, word ->
                        val nameEnd = names[at]!!
                        val program = assignedProgram(word.substring(nameEnd + 1).commandTrim())
                        val name = word.substring(0, nameEnd)
                        if (program == null) aliases.remove(name) else aliases[name] = program
                    }
                }
            }
            remaining = split.remaining ?: return null
        }
        return null
    }

    private fun assignedProgram(value: String): String? {
        if (value.isEmpty() || '$' in value || '`' in value) return null
        if (value.startsWith('(') && value.endsWith(')')) {
            return commandStaticProgram(tokenizer.words(value.commandSlice(1, value.length - 1))?.firstOrNull().orEmpty())
        }
        if (value.hasCommandSpace() && !value.hasCommandPathSeparator()) return null
        return commandStaticProgram(value)
    }
}
