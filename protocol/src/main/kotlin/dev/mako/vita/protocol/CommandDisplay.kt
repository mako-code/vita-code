package dev.mako.vita.protocol

/** The command as shown to people: without the shell launch around it and with control characters visible. */
fun commandDisplayText(command: String): String = withVisibleControlCharacters(withoutShellLaunch(command))

/**
 * Shows escape bytes and other control characters, which render as invisible gaps, as Unicode control
 * pictures. Tab, newline and carriage return lay out as whitespace, so they stay.
 */
fun withVisibleControlCharacters(text: String): String {
    if (text.none(::isHiddenControl)) return text
    return buildString(text.length) {
        for (ch in text) append(if (!isHiddenControl(ch)) ch else if (ch == '\u007F') '\u2421' else '\u2400' + ch.code)
    }
}

private fun isHiddenControl(ch: Char): Boolean =
    ch == '\u007F' || (ch < ' ' && ch != '\t' && ch != '\n' && ch != '\r')

private val displayTokenizer = CommandTokenizer(null)

// A launch whose quoting does not balance is kept: the script's end cannot be known, which happens when
// Codex's secret redaction removes the backslash of an escaped quote inside `-lc "…"`.
internal fun withoutShellLaunch(command: String): String {
    val trimmed = command.commandTrim()
    val split = displayTokenizer.splitFirst(trimmed)
    if (split.remaining != null || split.separator != null) return trimmed
    val joined = commandWithoutLineContinuations(trimmed, joinCrlf = false)
    var tokens = displayTokenizer.words(joined) ?: return trimmed
    val executable = tokens.firstOrNull()?.commandBaseName()?.lowercase().orEmpty()
    val program = executable.removeSuffix(".exe")
    if (program.isEmpty()) return trimmed
    val windowsShell = executable in commandWindowsShells
    if (windowsShell && joined != trimmed) {
        tokens = displayTokenizer.words(trimmed) ?: return trimmed
        if (tokens.firstOrNull()?.commandBaseName()?.lowercase() != executable) return trimmed
    }
    if (program == "cmd") {
        val at = (1 until tokens.size).firstOrNull { opensCmdPayload(tokens[it]) || !tokens[it].startsWith('/') }
        if (at != null) {
            val option = tokens[at]
            if (option.length > 2 && opensCmdPayload(option) && !option[2].isCommandLineBreak()) {
                tokens = tokens.subList(0, at) + "/c" + option.substring(2) + tokens.subList(at + 1, tokens.size)
            }
        }
    }
    val invocation = if (program in commandShells) commandShellInvocation(program, tokens, 1) else null
    val index = invocation?.index ?: if (windowsShell) windowsScriptIndex(program, tokens) else null
    // Positional arguments can affect the script; keep those invocations intact.
    if (index == null || index != tokens.size - 1) return trimmed
    return tokens[index].commandSlice(invocation?.offset ?: 0).commandTrim().ifEmpty { trimmed }
}

private fun opensCmdPayload(token: String): Boolean = token.startsWith("/c", ignoreCase = true)

private fun windowsScriptIndex(shell: String, tokens: List<String>): Int? {
    var index = 0
    while (++index < tokens.size) {
        val option = tokens[index].lowercase()
        if (shell == "cmd") {
            if (option == "/c") return index + 1
            if (!option.startsWith('/')) return null
            continue
        }
        val parameter = commandPowerShellParameter(option)
        when {
            parameter == "command" -> return if (tokens.getOrNull(index + 1) == "-") null else index + 1
            commandIsPwshVersion(shell, parameter) -> return null
            commandPowerShellTakesValue(parameter) -> index++
            !commandPowerShellIsFlag(parameter) -> return null
        }
    }
    return null
}

/** The grammar to highlight a command with: `powershell` or `shellscript`. */
fun commandHighlightLanguage(command: String): String {
    val program = leadingProgram(command.commandTrim()).commandBaseName().lowercase().removeSuffix(".exe")
    val isPowerShell = program == "powershell" || program == "pwsh" || commandIsPowerShell(command)
    return if (isPowerShell) "powershell" else "shellscript"
}

/** The first word, or the quoted text that opens the command, after an optional `&`. */
private fun leadingProgram(command: String): String {
    val start = if (command.startsWith('&')) command.skipCommandSpace(1) else 0
    val quote = command.commandChar(start)
    if (quote == '"' || quote == '\'') {
        val close = command.indexOf(quote, start + 1)
        if (close >= 0) return command.substring(start + 1, close)
    }
    var end = start
    while (end < command.length && !command[end].isCommandSpace()) end++
    return command.substring(start, end)
}
