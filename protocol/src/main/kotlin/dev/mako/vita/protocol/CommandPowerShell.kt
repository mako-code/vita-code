package dev.mako.vita.protocol

private class CommandPowerShellParameter(val name: String, val shortest: Int, vararg val aliases: String)

// powershell.exe and pwsh accept any prefix of a parameter name that is at least as long as its
// shortest unambiguous form, plus a few extra aliases.
private val powerShellParameters = listOf(
    CommandPowerShellParameter("command", 1),
    CommandPowerShellParameter("configurationname", 6),
    CommandPowerShellParameter("configurationfile", 17),
    CommandPowerShellParameter("custompipename", 14),
    CommandPowerShellParameter("encodedcommand", 1, "ec"),
    CommandPowerShellParameter("executionpolicy", 2, "ep"),
    CommandPowerShellParameter("file", 1),
    CommandPowerShellParameter("inputformat", 3, "if"),
    CommandPowerShellParameter("mta", 3),
    CommandPowerShellParameter("nologo", 3),
    CommandPowerShellParameter("noninteractive", 4),
    CommandPowerShellParameter("noprofile", 3),
    CommandPowerShellParameter("outputformat", 1, "of"),
    CommandPowerShellParameter("settingsfile", 12, "settings"),
    CommandPowerShellParameter("sta", 3),
    CommandPowerShellParameter("version", 1),
    CommandPowerShellParameter("windowstyle", 1),
    CommandPowerShellParameter("workingdirectory", 2, "wd"),
)

private val powerShellFlags = setOf("mta", "nologo", "noninteractive", "noprofile", "sta")
private val powerShellOptionsWithValue = setOf(
    "configurationfile", "configurationname", "custompipename", "executionpolicy", "inputformat",
    "outputformat", "settingsfile", "version", "windowstyle", "workingdirectory",
)

/** The full name of the PowerShell launch parameter that [token] abbreviates. */
internal fun commandPowerShellParameter(token: String): String? {
    if (!token.startsWith('-')) return null
    val key = token.substring(1).lowercase()
    return powerShellParameters.firstOrNull {
        key in it.aliases || (key.length >= it.shortest && it.name.startsWith(key))
    }?.name
}

internal fun commandPowerShellTakesValue(parameter: String?): Boolean = parameter in powerShellOptionsWithValue

internal fun commandPowerShellIsFlag(parameter: String?): Boolean = parameter in powerShellFlags

// pwsh prints its version and exits at -Version; Windows PowerShell reads a version value and runs.
internal fun commandIsPwshVersion(shell: String, parameter: String?): Boolean =
    parameter == "version" && shell.startsWith("pwsh")

private val startProcessFlags = setOf(
    "-confirm", "-debug", "-loaduserprofile", "-nonewwindow", "-passthru", "-usenewenvironment",
    "-verbose", "-wait", "-whatif",
)
private val startProcessOptionsWithValue = setOf(
    "-argumentlist", "-credential", "-environment", "-erroraction", "-errorvariable", "-informationaction",
    "-informationvariable", "-outbuffer", "-outvariable", "-pipelinevariable", "-progressaction",
    "-redirectstandarderror", "-redirectstandardinput", "-redirectstandardoutput", "-verb", "-warningaction",
    "-warningvariable", "-windowstyle", "-workingdirectory",
)

/** The program that `Start-Process` launches with the words from [start]. */
internal fun commandStartProcessProgram(tokens: List<String>, start: Int): String? {
    var at = start - 1
    while (++at < tokens.size) {
        val option = tokens[at].lowercase()
        when {
            option == "-filepath" -> return commandStaticProgram(tokens.getOrElse(at + 1) { "" })
            option in startProcessFlags -> Unit
            option in startProcessOptionsWithValue -> if (++at >= tokens.size) return null
            option.startsWith('-') -> return null
            else -> return commandStaticProgram(tokens[at])
        }
    }
    return null
}

// Quotes (including PowerShell's typographic ones), escapes and subexpressions can hide a delimiter.
private const val POWERSHELL_STOPS = ";|&'\"`\$({\u2018\u2019\u201A\u201B\u201C\u201D\u201E"

/** The program named by the first word of a PowerShell command, when it is written out literally. */
private fun leadingPowerShellLiteral(command: String): String? {
    val input = command.commandTrimStart()
    val quote = input.commandChar(0)
    if (quote != '"' && quote != '\'') {
        val token = input.substring(0, input.indexOfFirst { it.isCommandSpace() }.let { if (it < 0) input.length else it })
        val stop = token.indexOfFirst { it in POWERSHELL_STOPS }
        return commandStaticProgram(if (stop >= 0 && token[stop] in ";|&") token.substring(0, stop) else token)
    }
    val value = StringBuilder()
    var at = 0
    while (++at < input.length) {
        val ch = input[at]
        if (quote == '"' && ch == '`' && at + 1 < input.length) {
            value.append(input[++at])
        } else if (ch == quote) {
            if (quote != '\'' || input.commandChar(at + 1) != '\'') return commandStaticProgram(value.toString())
            value.append('\'')
            at++
        } else {
            value.append(ch)
        }
    }
    return null
}

/** What `& program` runs. [program] is null when it is not written out. */
internal class CommandPowerShellCall(val program: String?)

/** Reads a command that opens with PowerShell's call operator, or returns null when it does not. */
internal fun commandPowerShellCall(command: String): CommandPowerShellCall? {
    val at = command.skipCommandSpace(0)
    if (command.commandChar(at) != '&') return null
    val next = command.commandChar(at + 1)
    if (!next.isCommandSpace() && next != '"' && next != '\'') return null
    return CommandPowerShellCall(leadingPowerShellLiteral(command.substring(at + 1)))
}

/** `$name = value` or `$scope:name = value`. */
internal class CommandPowerShellAssignment(val setsEnvironment: Boolean, val value: String)

private fun String.skipFoldedName(start: Int): Int {
    if (!commandChar(start).commandFold().isCommandNameStart()) return start
    var at = start + 1
    while (at < length && this[at].commandFold().isCommandNamePart()) at++
    return at
}

private fun String.foldedCommandSlice(start: Int, end: Int): String =
    buildString(end - start) { for (at in start until end) append(this@foldedCommandSlice[at].commandFold()) }

private val powerShellScopes = setOf("env", "global", "local", "script")

internal fun commandPowerShellAssignment(command: String): CommandPowerShellAssignment? {
    val dollar = command.skipCommandSpace(0)
    if (command.commandChar(dollar) != '$') return null
    var nameEnd = command.skipFoldedName(dollar + 1)
    if (nameEnd == dollar + 1) return null
    var scope: String? = null
    if (command.commandChar(nameEnd) == ':') {
        scope = command.foldedCommandSlice(dollar + 1, nameEnd)
        if (scope !in powerShellScopes) return null
        val nameStart = nameEnd + 1
        nameEnd = command.skipFoldedName(nameStart)
        if (nameEnd == nameStart) return null
    }
    val equal = command.skipCommandSpace(nameEnd)
    if (command.commandChar(equal) != '=') return null
    return CommandPowerShellAssignment(scope == "env", command.substring(equal + 1).commandTrim())
}

/** True for a PowerShell array or hashtable, whose separators the shell splitter does not balance. */
internal fun commandOpensPowerShellCollection(value: String): Boolean {
    var at = 0
    if (value.commandChar(0) == '[') {
        if (value.length < 9 || value.foldedCommandSlice(0, 9) != "[ordered]") return false
        at = value.skipCommandSpace(9)
    }
    if (value.commandChar(at) != '@') return false
    at = value.skipCommandSpace(at + 1)
    return value.commandChar(at) == '{' || value.commandChar(at) == '('
}

/** The first word of an assigned value, when the value looks like a direct command. */
internal fun commandDirectPowerShellCommand(value: String): String? {
    var at = 0
    if (value.commandChar(0) == '(') at = value.skipCommandSpace(1)
    if (!value.commandChar(at).isCommandLetter()) return null
    var end = at
    while (end < value.length && (value[end].isCommandNamePart() || value[end] == '.' || value[end] == '-')) end++
    return value.substring(at, end).trimEnd('.', '-')
}

private val powerShellBlockKeywords =
    setOf("catch", "finally", "for", "foreach", "function", "if", "param", "switch", "try", "while")

/** True for a PowerShell or C-like block such as `if (…)`. */
internal fun commandOpensBlock(command: String): Boolean {
    var end = 0
    while (end < command.length && end <= 8 && command[end].commandFold().isCommandLetter()) end++
    if (end == 0 || command.foldedCommandSlice(0, end) !in powerShellBlockKeywords) return false
    val open = command.commandChar(command.skipCommandSpace(end))
    return open == '{' || open == '('
}

/** The opening word of [command] when it is a relative or variable-based Windows path, such as `.\run`. */
internal fun commandWindowsPath(command: String, windowsShell: Boolean): String? {
    val start = command.skipCommandSpace(0)
    val first = command.commandChar(start)
    var at = start
    when {
        first == '.' -> at += if (command.commandChar(start + 1) == '.') 2 else 1
        first == '%' -> {
            at = command.skipFoldedName(start + 1)
            at = if (at > start + 1 && command.commandChar(at) == '%') at + 1 else start
        }
        first == '$' && command.commandChar(start + 4) == ':' && command.foldedCommandSlice(start + 1, start + 4) == "env" -> {
            at = command.skipFoldedName(start + 5)
            if (at == start + 5) at = start
        }
    }
    if (at > start && command.commandChar(at) == '\\') {
        var end = at + 1
        while (end < command.length && !command[end].isCommandSpace()) end++
        if (end > at + 1) return command.substring(start, end)
    }
    if (!windowsShell) return null
    var end = start
    var separators = 0
    while (end < command.length) {
        val ch = command[end]
        if (ch == '\\' && end > start && command[end - 1] != '\\') separators++
        else if (!ch.isCommandNamePart() && ch != '.' && ch != '-') break
        end++
    }
    if (separators == 0 || command[end - 1] == '\\') return null
    val next = command.commandChar(end)
    val ends = end == command.length || next.isCommandSpace() || next in ";|&<>"
    return if (ends) command.substring(start, end) else null
}

private val powerShellVerbs = (
    "Add Approve Assert Backup Block Build Checkpoint Clear Close Compare Complete Compress Confirm Connect Convert " +
        "ConvertFrom ConvertTo Copy Debug Deny Deploy Disable Disconnect Dismount Edit Enable Enter Exit Expand Export " +
        "Find ForEach Format Get Grant Group Hide Import Initialize Install Invoke Join Limit Lock Measure Merge Mount " +
        "Move New Open Optimize Out Ping Pop Protect Publish Push Read Receive Redo Register Remove Rename Repair " +
        "Request Reset Resize Resolve Restart Restore Resume Revoke Save Search Select Send Set Show Skip Sort Split " +
        "Start Step Stop Submit Suspend Switch Sync Tee Test Trace Unblock Undo Uninstall Unlock Unprotect Unpublish " +
        "Unregister Update Use Wait Watch Where Write"
    ).split(' ').toSet()

private fun opensWithCmdlet(statement: String): Boolean {
    val dash = statement.indexOf('-')
    if (dash < 0 || dash > 12 || statement.substring(0, dash) !in powerShellVerbs) return false
    if (statement.commandChar(dash + 1) !in 'A'..'Z') return false
    var end = dash + 1
    while (statement.commandChar(end).isCommandLetter()) end++
    return end == statement.length || statement[end].isCommandSpace()
}

private fun assignsPowerShellVariable(statement: String): Boolean {
    if (statement.commandChar(0) != '$') return false
    val nameEnd = statement.skipFoldedName(1)
    if (statement.commandChar(nameEnd) == ':') return statement.foldedCommandSlice(1, nameEnd) in powerShellScopes
    val end = statement.skipCommandName(1)
    return end > 1 && statement.commandChar(end).isCommandSpace() &&
        statement.commandChar(statement.skipCommandSpace(end)) == '='
}

private fun opensWithCallOperator(command: String): Boolean =
    command.commandChar(0) == '&' && command.commandChar(1) != '>' && command.skipCommandSpace(1) < command.length

internal fun commandIsPowerShell(command: String): Boolean {
    var rest = command.commandTrim()
    if (opensWithCallOperator(rest)) return true
    val tokenizer = CommandTokenizer(null)
    repeat(COMMAND_MAX_SEGMENTS) {
        if (rest.isEmpty()) return false
        val split = tokenizer.splitFirst(rest)
        val statement = split.first.commandTrim()
        if (assignsPowerShellVariable(statement) || opensWithCmdlet(statement)) return true
        val remaining = split.remaining ?: return false
        // Bash case fallthrough `;&` / `;;&` leaves `&` directly after `;`.
        if (opensWithCallOperator(remaining) && !rest.endsWith(";$remaining")) return true
        rest = remaining
    }
    return false
}
