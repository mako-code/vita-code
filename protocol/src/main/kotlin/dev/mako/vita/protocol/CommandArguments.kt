package dev.mako.vita.protocol

internal val commandShells: Set<String> = setOf("sh", "bash", "zsh", "dash", "ash", "ksh", "fish")

internal val commandShellBuiltinWrappers: Set<String> = setOf("builtin", "command", "exec")

private val fishLongOptionsWithValue = setOf(
    "--init-command", "--debug", "--debug-stack-frames", "--debug-output",
    "--profile", "--profile-startup", "--features",
)

/** Where a shell's script is: the word that holds it and where it starts in that word, or standard input. */
internal class CommandShellInvocation(val index: Int?, val offset: Int, val stdin: Boolean)

internal fun commandShellInvocation(shell: String, tokens: List<String>, start: Int): CommandShellInvocation {
    var inline = false
    var stdin = false
    fun script(index: Int, offset: Int = 0) = CommandShellInvocation(index, offset, false)
    fun operand(index: Int): CommandShellInvocation {
        if (inline) return script(index)
        val word = tokens.getOrNull(index)
        return CommandShellInvocation(null, 0, stdin || word == null || word == "-")
    }

    val attaches = shell == "zsh" || shell == "ksh"
    var at = start - 1
    while (++at < tokens.size) {
        val option = tokens[at]
        if (option == "--" || option == "-") return operand(at + 1)
        if (!option.startsWith('-') && !option.startsWith('+')) return operand(at)
        if (shell == "fish") {
            if (option == "--command") return script(at + 1)
            if (option.startsWith("--command=")) return script(at, "--command=".length)
            var letterAt = 1
            while (option.commandChar(letterAt) in "hilnNPv") letterAt++
            val letter = option.commandChar(letterAt).takeIf { option[0] == '-' && it in "cCdDopf" }
            val attached = letterAt + 1 < option.length
            if (letter == 'c') return if (attached) script(at, letterAt + 1) else script(at + 1)
            if ((letter != null && !attached) || option in fishLongOptionsWithValue) at++
            continue
        }
        if (option.startsWith("--")) {
            if (option == "--command") return script(at + if (tokens.getOrNull(at + 1) == "--") 2 else 1)
            if ((inline || stdin) && (shell == "bash" || shell == "sh" || shell == "dash")) {
                return CommandShellInvocation(null, 0, false)
            }
            if (option == "--rcfile" || option == "--init-file" || (shell == "zsh" && option == "--emulate")) at++
            continue
        }
        // zsh and ksh can attach an option name to -o. Letters in the name are not flags.
        val flags = if (attaches) option.substringBefore('o') else option
        if ((1 until flags.length).any { !flags[it].isCommandLetter() }) continue
        if ('c' in flags && (shell == "zsh" || flags[0] == '-')) inline = true
        if ('s' in flags) stdin = flags[0] == '-'
        at += if (attaches) (if (option == flags + "o") 1 else 0) else flags.count { it == 'o' || it == 'O' }
        if (shell == "zsh" && 'b' in flags) return operand(at + 1)
    }
    return operand(tokens.size)
}

/** What a wrapper such as `env`, `timeout` or `command` leads to. */
internal sealed interface CommandTarget {
    /** The wrapped command starts at word [value]; for an option, the number of words it takes. */
    data class Words(val value: Int) : CommandTarget

    /** The wrapped command is written inside one word. */
    data class Script(val text: String) : CommandTarget

    /** `command -v name` only asks whether a program exists. */
    data object Lookup : CommandTarget
}

private class WrapperOptions(val withValue: Set<String>, val flags: Set<String>)

private val envOptions = WrapperOptions(
    withValue = setOf("-a", "--argv0", "-C", "--chdir", "-u", "--unset"),
    flags = setOf("-", "-0", "--null", "-i", "--ignore-environment", "--debug", "-v"),
)

private val sudoOptions = WrapperOptions(
    withValue = setOf(
        "-C", "--close-from", "-D", "--chdir", "-g", "--group", "-h", "--host", "-p", "--prompt", "-R", "--chroot",
        "-r", "--role", "-T", "--command-timeout", "-t", "--type", "-u", "--user",
    ),
    flags = setOf(
        "-A", "--askpass", "-B", "--bell", "-b", "--background", "-E", "-H", "--set-home", "-i", "--login",
        "-k", "--reset-timestamp", "-N", "--no-update", "-n", "--non-interactive", "-P", "--preserve-groups",
        "-S", "--stdin", "-s", "--shell", "--preserve-env",
    ),
)

/** True when [text] holds shell assignments and nothing else. */
private fun holdsOnlyAssignments(text: String): Boolean {
    var at = text.skipCommandSpace(0)
    do {
        val nameEnd = text.skipCommandName(at)
        if (nameEnd == at || text.commandChar(nameEnd) != '=') return false
        at = nameEnd + 1
        while (at < text.length && !text[at].isCommandSpace()) {
            val quote = text[at]
            if (quote == '\\') return false
            if (quote == '"' || quote == '\'') {
                at++
                while (at < text.length && text[at] != quote && text[at] != '\\') at++
                if (text.commandChar(at) != quote) return false
            }
            at++
        }
        at = text.skipCommandSpace(at)
    } while (at < text.length)
    return true
}

// An assignment-only split string leaves the executable in the following words.
private fun splitStringOption(value: String?, width: Int): CommandTarget? = when {
    value.isNullOrEmpty() -> null
    holdsOnlyAssignments(value) -> CommandTarget.Words(width)
    else -> CommandTarget.Script(value)
}

/** The number of words an `env` or `sudo` option takes, or the command string carried by `env -S`. */
internal fun commandWrapperOption(wrapper: String, token: String, next: String?): CommandTarget? {
    val isEnv = wrapper == "env"
    val options = if (isEnv) envOptions else sudoOptions
    if (isEnv) {
        if (token == "--split-string") return splitStringOption(next, 2)
        if (token.startsWith("--split-string=")) return splitStringOption(token.substringAfter('='), 1)
    }
    if (token in options.flags) return CommandTarget.Words(1)
    if (token.startsWith("--")) {
        if ('=' in token) return CommandTarget.Words(1)
        return if (token in options.withValue && next != null) CommandTarget.Words(2) else null
    }
    if (token.length < 2) return null
    for (at in 1 until token.length) {
        val flag = "-${token[at]}"
        val last = at + 1 == token.length
        if (isEnv && flag == "-S") {
            return if (last) splitStringOption(next, 2) else splitStringOption(token.substring(at + 1), 1)
        }
        if (flag in options.withValue) {
            return if (!last) CommandTarget.Words(1) else if (next == null) null else CommandTarget.Words(2)
        }
        if (flag !in options.flags) return null
    }
    return CommandTarget.Words(1)
}

/**
 * Finds the command behind `builtin`, `command` or `exec`. Labels keep redirections among the words and
 * pass [skipRedirections]; the script finder stores them apart.
 */
internal fun commandShellWrapperTarget(
    wrapper: String,
    tokens: List<String>,
    start: Int,
    skipRedirections: (Int) -> Int? = { it },
): CommandTarget? {
    var lookup = false
    var at = start - 1
    while (++at < tokens.size) {
        at = skipRedirections(at) ?: return null
        val option = tokens.getOrNull(at)
        if (option == null || !option.startsWith('-') || option == "-") {
            return if (lookup) CommandTarget.Lookup else CommandTarget.Words(at)
        }
        if (option == "--") {
            return if (lookup) CommandTarget.Lookup else skipRedirections(at + 1)?.let { CommandTarget.Words(it) }
        }
        when (wrapper) {
            "command" -> {
                if ((1 until option.length).any { option[it] !in "pvV" }) return null
                if ('v' in option || 'V' in option) lookup = true
            }
            "exec" -> {
                var end = 1
                while (option.commandChar(end) == 'c' || option.commandChar(end) == 'l') end++
                if (option.commandChar(end) == 'a') {
                    if (end + 1 == option.length) at = skipRedirections(at + 1) ?: return null
                    else if (option[end + 1].isCommandLineBreak()) return null
                } else if (end < option.length) {
                    return null
                }
            }
            else -> return null
        }
    }
    return if (lookup) CommandTarget.Lookup else null
}

/** The end of the redirection operator that opens [token], or -1. */
internal fun commandRedirectionEnd(token: String): Int {
    var at = 0
    when {
        token.commandChar(0).isCommandDigit() -> while (token.commandChar(at).isCommandDigit()) at++
        token.commandChar(0) == '*' -> at = 1
        token.commandChar(0) == '{' -> {
            at = token.skipCommandName(1)
            if (at == 1 || token.commandChar(at) != '}') return -1
            at++
        }
        token.startsWith("&>>") -> return 3
        token.startsWith("&>") -> return 2
    }
    val next = token.commandChar(at + 1)
    return when (token.commandChar(at)) {
        '<' -> when (next) {
            '<' -> at + if (token.commandChar(at + 2) == '<' || token.commandChar(at + 2) == '-') 3 else 2
            '>', '&' -> at + 2
            else -> at + 1
        }
        '>' -> at + if (next == '>' || next == '|' || next == '&') 2 else 1
        else -> -1
    }
}

private val scriptCommandOption = Regex("-[adefkpqr]*c|--command")
private val scriptAttachedCommand = Regex("-[adefkpqr]*c")
private val scriptFlag = Regex("-[adefkpqr]+|--(?:append|flush|force|quiet|return)")

// util-linux `script [file] -c CMD` (options may follow the file) runs CMD in the shell. BSD
// `script -q file command` runs the words after the file; requiring an option before the file
// avoids guessing at `script file`.
private fun scriptWrappedCommand(tokens: List<String>, index: Int): CommandTarget? {
    var fileIndex = 0
    for (at in index + 1 until tokens.size) {
        val token = tokens[at]
        if (token.startsWith("--command=")) return CommandTarget.Script(token.substringAfter('='))
        if (scriptCommandOption.matches(token)) return tokens.getOrNull(at + 1)?.let { CommandTarget.Script(it) }
        scriptAttachedCommand.matchAt(token, 0)?.let { return CommandTarget.Script(token.substring(it.value.length)) }
        if (scriptFlag.matches(token)) continue
        if (token.startsWith('-') || commandRedirectionEnd(token) >= 0) return null
        if (fileIndex > 0) return if (fileIndex > index + 1) CommandTarget.Words(at) else null
        fileIndex = at
    }
    return null
}

// macOS has no `timeout`, so agents write `perl -e 'alarm shift; exec @ARGV' 30 CMD`.
private val perlTimeout = COMMAND_SPACE_CLASS.let { s ->
    Regex("[$s]*alarm[$s(]+(shift|[0-9]+)\\)?[$s]*;[$s]*exec[$s]+@ARGV[$s;]*")
}
private val niceValue = Regex("[+-]?[0-9]+")
private val niceAttachedValue = Regex("(?:(?:-n|--adjustment=)[+-]?|--?)[0-9]+")
private val archFlags = setOf("-arm64", "-arm64e", "-i386", "-x86_64", "-c")
private val timeoutOptionWithValue = Regex("-[fpv]*[ks]|--(?:kill-after|signal)")
private val timeoutOption = "[^\\n\\r\\u2028\\u2029]+".let { any ->
    Regex("-(?:[fpv]+|[fpv]*[ks]$any)|--(?:foreground|preserve-status|verbose)|--(?:kill-after|signal)=$any")
}
private val timeoutDuration = Regex("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)[smhd]?")

// The program `time`, which takes more than the shell's own word for it. That one knows only `-p`.
private val timeOptionWithValue = Regex("-[ahlpqv]*[fo]|--(?:format|output)")
private val timeOption = Regex("-(?:[ahlpqv]+|[ahlpqv]*[fo][\\s\\S]+)|--(?:append|portability|quiet|verbose)|--(?:format|output)=[\\s\\S]+")

/** The options of a launcher: which stand alone, and which take the next word too. */
private class LauncherOptions(val alone: Regex, val withValue: Regex? = null)

private val launcherOptions = mapOf(
    "stdbuf" to LauncherOptions(Regex("-[ioe].+|--(?:input|output|error)=.+"), Regex("-[ioe]|--(?:input|output|error)")),
    "setsid" to LauncherOptions(Regex("-[cfw]+|--(?:ctty|fork|wait)")),
    "caffeinate" to LauncherOptions(Regex("-(?:[dimsu]+|[dimsu]*[tw][0-9]+)"), Regex("-[dimsu]*[tw]")),
    "ionice" to LauncherOptions(Regex("-t|-t?[cn].+|--ignore|--class(?:data)?=.+"), Regex("-t?[cn]|--class(?:data)?")),
)

/** Finds the command that a launcher such as `timeout`, `nice` or `script` at [index] runs. */
internal fun commandWrappedBy(wrapper: String, tokens: List<String>, index: Int): CommandTarget? {
    fun word(at: Int) = tokens.getOrNull(at)
    fun isOption(at: Int) = word(at)?.startsWith('-') == true
    fun nonEmpty(at: Int) = if (word(at).isNullOrEmpty()) null else CommandTarget.Words(at)
    fun present(at: Int) = if (word(at) == null) null else CommandTarget.Words(at)

    var at = index + 1
    return when (wrapper) {
        "bundle" -> if (word(at) == "exec") present(at + 1) else null
        "nohup" -> {
            if (word(at) == "--") at++
            if (isOption(at)) null else nonEmpty(at)
        }
        "nice" -> {
            while (isOption(at)) {
                val option = tokens[at]
                at += when {
                    option == "--" -> return nonEmpty(at + 1)
                    option == "-n" || option == "--adjustment" ->
                        if (niceValue.matches(word(at + 1).orEmpty())) 2 else return null
                    niceAttachedValue.matches(option) -> 1
                    else -> return null
                }
            }
            nonEmpty(at)
        }
        "script" -> scriptWrappedCommand(tokens, index)
        "perl" -> {
            if (word(at) != "-e") return null
            val seconds = perlTimeout.matchEntire(word(at + 1).orEmpty()) ?: return null
            present(index + if (seconds.groupValues[1] == "shift") 4 else 3)
        }
        "arch" -> {
            while (isOption(at)) {
                val option = tokens[at++]
                if (option == "--") break
                if (option == "-arch" || option == "-d" || option == "-e") at++
                else if (option !in archFlags) return null
            }
            nonEmpty(at)
        }
        "time", "gtime" -> {
            // What it measured often goes to a file, and that stands among its options.
            while (isOption(at) || commandRedirectionEnd(word(at).orEmpty()) >= 0) {
                val option = tokens[at]
                val redirection = commandRedirectionEnd(option)
                at += when {
                    redirection >= 0 -> if (redirection < option.length) 1 else 2
                    option == "--" -> return nonEmpty(at + 1)
                    timeOptionWithValue.matches(option) -> 2
                    timeOption.matches(option) -> 1
                    else -> return null
                }
            }
            nonEmpty(at)
        }
        in launcherOptions -> {
            val options = launcherOptions.getValue(wrapper)
            while (isOption(at)) {
                val option = tokens[at]
                at += when {
                    option == "--" -> return nonEmpty(at + 1)
                    options.withValue?.matches(option) == true -> 2
                    options.alone.matches(option) -> 1
                    else -> return null
                }
            }
            nonEmpty(at)
        }
        "timeout", "gtimeout" -> {
            while (isOption(at)) {
                val option = tokens[at]
                if (option == "--") {
                    at++
                    break
                }
                at += when {
                    timeoutOptionWithValue.matches(option) -> 2
                    timeoutOption.matches(option) -> 1
                    else -> return null
                }
            }
            if (timeoutDuration.matches(word(at).orEmpty())) present(at + 1) else null
        }
        else -> null
    }
}
