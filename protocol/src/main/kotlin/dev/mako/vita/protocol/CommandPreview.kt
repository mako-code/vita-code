package dev.mako.vita.protocol

/** A label is cut long before this, so nothing behind it is read. */
private const val PREVIEW_ENOUGH = 800

private val previewTokenizer = CommandTokenizer(null)

private val declarations = setOf("declare", "export", "local", "readonly", "setenv", "typeset")
private val setupPrograms = declarations + setOf(
    ".", ":", "cd", "popd", "pushd", "set", "setopt", "shopt", "source", "trap", "ulimit", "umask", "unset", "unsetopt",
    "pop-location", "push-location", "set-location",
)
private val blockOpeners = setOf("{", "do", "else", "then")
private val conditionOpeners = setOf("!", "elif", "if", "until", "while")
private val containerPrograms = setOf("docker", "docker-compose", "nerdctl", "podman")

// For text whose quotes do not balance, and for scripts inside a word: the names stay, the values go.
private val writtenAssignment = Regex(
    "((?:^|[\\s;&|({\"'`])(?:(?:export|declare|local|readonly|typeset)\\s+(?:-\\w+\\s+)*)?[A-Za-z_][A-Za-z0-9_]*\\+?=)" +
        "(?:\\\\?\"[^\"]*\"?|\\\\?'[^']*'?|[^\\s;&|\"')]+)+",
)

private fun withoutWrittenValues(text: String): String = writtenAssignment.replace(text) { it.groupValues[1] + "…" }

/**
 * What a command does, for one line: without the setup around it, such as `cd app; export BASE=…`, and without
 * the values it gives to its environment. Only for labels. Where a command is inspected, copied or approved,
 * all of it has to show, which is what [commandDisplayText] is for.
 */
fun commandPreviewText(command: String): String = withVisibleControlCharacters(scriptPreview(withoutShellLaunch(command), 0))

private fun scriptPreview(script: String, depth: Int): String {
    if (depth >= 8) return withoutWrittenValues(script)
    val pieces = CommandPieces()
    val setup = CommandPieces()
    var changed = false
    var rest: String? = script
    var segments = 0
    var afterOr = false
    var skipsGroup = false
    while (rest != null) {
        val uncommented = commandWithoutLeadingComments(rest) ?: break
        if (segments++ >= COMMAND_MAX_SEGMENTS || pieces.length >= PREVIEW_ENOUGH) {
            pieces.cut()
            changed = true
            break
        }
        val split = previewTokenizer.splitFirst(uncommented)
        rest = split.remaining
        val first = split.first.commandTrim()
        // `cd app || { echo gone; exit 1; }` is setup as a whole.
        if (skipsGroup) {
            skipsGroup = !first.startsWith("}")
            continue
        }
        val guards = afterOr && (first.startsWith("exit") || first.startsWith("return") || first.startsWith("{"))
        if (guards) {
            skipsGroup = first.startsWith("{") && !first.endsWith("}")
            afterOr = false
            continue
        }
        val piped = pieces.endsInPipe || split.separator?.let { it == "|" || it == "|&" } == true
        val segment = segmentOf(first, depth, droppable = !piped)
        if (segment.text != first) changed = true
        afterOr = segment.isSetup && split.separator == "||"
        if (segment.isSetup) {
            changed = true
            setup.add(segment.text, split.separator)
            if (segment.opener != null) pieces.add(segment.opener, null) else pieces.skip(split.separator)
        } else {
            pieces.add(segment.text, split.separator)
        }
    }
    return if (!changed) script else pieces.text().ifEmpty { setup.text() }.ifEmpty { withoutWrittenValues(script) }
}

/** Puts the kept commands back together with what stood between them. */
private class CommandPieces {
    private val out = StringBuilder()
    private var separator: String? = null
    private var opened = false
    val length get() = out.length
    val endsInPipe get() = separator == "|" || separator == "|&"

    fun add(text: String, next: String?) {
        if (out.isNotEmpty()) {
            when {
                opened || separator == null -> out.append(' ')
                separator == ";" || separator == "\n" -> out.append(if (text.isEmpty()) ";" else "; ")
                else -> out.append(' ').append(separator).append(' ')
            }
        }
        out.append(text)
        opened = next == null || text in blockOpeners
        separator = next
    }

    /** What follows a dropped `&& cd app;` does not depend on what came before it. */
    fun skip(next: String?) {
        if (separator == "&&" || separator == "||") separator = next
    }

    fun cut() {
        if (out.isNotEmpty()) out.append(" …")
    }

    fun text(): String = if (separator == "&") "$out &" else out.toString()
}

private class PreviewSegment(val text: String, val isSetup: Boolean = false, val opener: String? = null)

private fun segmentOf(source: String, depth: Int, droppable: Boolean): PreviewSegment {
    if (source.isEmpty()) return PreviewSegment(source)
    if (depth >= 8) return PreviewSegment(withoutWrittenValues(source))
    // A subshell keeps its parentheses. `((…))` is arithmetic.
    if (source[0] == '(' && source.commandChar(1) != '(') {
        val close = source.lastIndexOf(')')
        if (close > 0) return PreviewSegment("(" + scriptPreview(source.substring(1, close).commandTrim(), depth + 1) + ")" + source.substring(close + 1))
    }
    commandPowerShellAssignment(source)?.let { assignment ->
        val literal = assignment.value.firstOrNull() == '"' || assignment.value.firstOrNull() == '\''
        if (!assignment.setsEnvironment && !literal) return PreviewSegment(source)
        return PreviewSegment(source.substringBefore('=').commandTrim() + "=…", isSetup = droppable)
    }
    val bodyAt = functionBodyAt(source)
    if (bodyAt > 0) return PreviewSegment(source.substring(0, bodyAt) + " " + segmentOf(source.substring(bodyAt).commandTrim(), depth + 1, false).text)

    val text = commandWithoutLineContinuations(source).commandTrim()
    val notes = CommandWordNotes()
    val words = previewTokenizer.words(text, notes) ?: return PreviewSegment(withoutWrittenValues(source))
    if (words.isEmpty()) return PreviewSegment(source)
    fun from(index: Int) = text.commandSlice(if (index == 0) 0 else notes.tokenEnds[index - 1]).commandTrim()
    fun written(index: Int) = text.commandSlice(if (index == 0) 0 else notes.tokenEnds[index - 1], notes.tokenEnds[index]).commandTrim()

    val opening = words[0]
    if (words.size > 1 && (opening in blockOpeners || opening in conditionOpeners)) {
        val inner = segmentOf(from(1), depth + 1, droppable && opening in blockOpeners)
        return if (inner.isSetup) PreviewSegment("$opening ${inner.text}", isSetup = true, opener = opening) else PreviewSegment("$opening ${inner.text}")
    }

    val launched = withoutShellLaunch(text)
    if (launched != text) return PreviewSegment(scriptPreview(launched, depth + 1))

    // Drop `NAME=value` before the program, also behind launchers such as `env`, `sudo` or `timeout 60`.
    val kept = ArrayList<String>()
    var index = 0
    var dropped = false
    while (index < words.size) {
        val word = words[index]
        if (isAssignmentWord(word)) {
            dropped = true
            index++
            continue
        }
        val redirection = if (index in notes.redirections) commandRedirectionEnd(word) else -1
        if (redirection >= 0) {
            val next = index + if (redirection < word.length || notes.redirections[index] == true) 1 else 2
            for (part in index until minOf(next, words.size)) kept += written(part)
            index = next
            continue
        }
        val name = word.commandBaseName()
        if (name == "env" || name == "sudo") {
            var at = index + 1
            while (words.getOrNull(at)?.startsWith('-') == true && words[at] != "--") {
                at += (commandWrapperOption(name, words[at], words.getOrNull(at + 1)) as? CommandTarget.Words)?.value ?: break
            }
            if (words.getOrNull(at)?.startsWith('-') == true && words[at] != "--") {
                return PreviewSegment((kept + withoutWrittenValues(from(index))).joinToString(" "))
            }
            if (words.getOrNull(at) == "--") at++
            // A plain `env` only carries the values.
            val onlyCarries = name == "env" && at == index + 1 && words.getOrNull(at)?.let(::isAssignmentWord) == true
            if (!onlyCarries) for (part in index until minOf(at, words.size)) kept += written(part)
            index = at
            continue
        }
        val target = if (word == "exec" || word == "command" || word == "builtin") commandShellWrapperTarget(word, words, index + 1)
        else commandWrappedBy(name, words, index)
        val next = (target as? CommandTarget.Words)?.value ?: break
        if (next <= index || next >= words.size) break
        for (part in index until next) kept += written(part)
        index = next
    }

    if (index >= words.size) {
        if (!dropped) return PreviewSegment(source)
        // `OUT=$(npm test)` runs something, so it says more than a name.
        val value = words[0].substringAfter('=')
        val runs = words.size == 1 && (value.startsWith("$(") || value.startsWith('`'))
        if (runs) return PreviewSegment(words[0].substringBefore('=') + "=" + withoutWrittenValues(value))
        return PreviewSegment((kept + words.filter(::isAssignmentWord).map(::nameOnly)).joinToString(" "), isSetup = droppable && kept.isEmpty())
    }
    val program = words[index]
    if (program.lowercase() in setupPrograms) {
        return PreviewSegment((kept + setupText(words.drop(index))).joinToString(" "), isSetup = droppable)
    }
    if (program == "eval") return PreviewSegment((kept + withoutWrittenValues(from(index))).joinToString(" "))
    if (program in containerPrograms) {
        val shown = (index until words.size).map { at ->
            val word = words[at]
            when {
                words.getOrNull(at - 1).let { it == "-e" || it == "--env" } && isAssignmentWord(word) -> nameOnly(word)
                word.startsWith("--env=") && '=' in word.substring(6) -> "--env=" + nameOnly(word.substring(6))
                else -> written(at)
            }
        }
        return PreviewSegment((kept + shown).joinToString(" "))
    }
    return if (dropped) PreviewSegment((kept + from(index)).joinToString(" ")) else PreviewSegment(source)
}

private fun nameOnly(assignment: String): String = assignment.substringBefore('=') + "=…"

/** Setup that is all there is still gets a line, though never the values in it. */
private fun setupText(words: List<String>): String {
    val program = words[0]
    val shown = if (program == "set" || program == "setenv") {
        // `set -gx NAME value` in fish, `set NAME=value` in cmd.
        val name = words.drop(1).firstOrNull { !it.startsWith('-') && !it.startsWith('+') }
        val at = if (name == null) words.size else words.indexOf(name)
        words.subList(0, at) + listOfNotNull(name?.let { if ('=' in it) nameOnly(it) else if (at < words.lastIndex) "$it …" else it })
    } else {
        words.map { if (isAssignmentWord(it)) nameOnly(it) else it }
    }
    return shown.joinToString(" ")
}

/** Where the `{` of `name() {` stands, or -1. */
private fun functionBodyAt(source: String): Int {
    if (!definesFunction(source)) return -1
    return source.indexOf('{')
}
