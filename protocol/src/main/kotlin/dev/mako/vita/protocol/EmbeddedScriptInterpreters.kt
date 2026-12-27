package dev.mako.vita.protocol

/** How a program takes the script it runs. */
internal class EmbeddedScriptInterpreter(
    val language: String,
    val stdin: Stdin,
    val inline: (String) -> Boolean = { false },
    /** Options whose script may be left out. */
    val optionalInline: Set<String> = emptySet(),
    /** The length of the leading `-` and of the flags bundled after it that take no value. */
    val bundledFlags: (String) -> Int = { 0 },
    val takesValue: (String) -> Boolean = { false },
    val takesScriptFile: (String) -> Boolean = { false },
    /** A script file named `-` is read from standard input. */
    val stdinScriptFile: Boolean = false,
    /** The number of positional arguments before the first script. */
    val positionalScript: Int? = null,
    val repeatable: Boolean = false,
    val subcommand: String? = null,
    /** PowerShell matches parameters without regard to case. */
    val ignoreCase: Boolean = false,
) {
    enum class Stdin { Always, WithoutScriptFile, Never }
}

private fun isBundle(flag: String) = flag.startsWith('-') && !flag.startsWith("--")

private fun bundled(flags: String): (String) -> Int = { flag ->
    if (!isBundle(flag)) 0 else {
        var at = 1
        while (at < flag.length && flag[at] in flags) at++
        at
    }
}

private fun String.octalEnd(start: Int, limit: Int): Int {
    var at = start
    while (at < length && at < start + limit && this[at] in '0'..'7') at++
    return at
}

// Bundles like -ne and -lane; -i, -I, -r, -C and -E take a value, so an e after them is that value.
private fun rubyFlags(flag: String): Int {
    if (!isBundle(flag)) return 0
    var at = 1
    while (at < flag.length) {
        at = when (flag[at]) {
            in "acdlnpsSUvwy" -> at + 1
            '0' -> flag.octalEnd(at + 1, 3)
            'W' -> flag.octalEnd(at + 1, 1)
            'K' -> if (flag.commandChar(at + 1) in ' '..'~') at + 2 else at + 1
            else -> return at
        }
    }
    return at
}

// Bundles like -pe and -0777ne; in -pie or -Me the e is the value of -i or -M.
private fun perlFlags(flag: String): Int {
    if (!isBundle(flag)) return 0
    var at = 1
    while (at < flag.length) {
        at = when (flag[at]) {
            in "acdfgnpsStTuUwWX" -> at + 1
            '0' -> flag.octalEnd(at + 1, 3)
            'l' -> flag.octalEnd(if (flag.commandChar(at + 1) == '0') at + 2 else at + 1, 3)
            else -> return at
        }
    }
    return at
}

private val python = EmbeddedScriptInterpreter(
    language = "python",
    stdin = EmbeddedScriptInterpreter.Stdin.WithoutScriptFile,
    inline = setOf("-c")::contains,
    // Bundles like -uc and -IBc; -W and -X take a value, so a c after them is that value.
    bundledFlags = bundled("bBdEiIOPqRsStuvx"),
    takesValue = setOf("-W", "-X", "--check-hash-based-pycs")::contains,
    takesScriptFile = setOf("-m")::contains,
)

private val node = EmbeddedScriptInterpreter(
    language = "javascript",
    stdin = EmbeddedScriptInterpreter.Stdin.WithoutScriptFile,
    inline = setOf("-e", "--eval", "-pe")::contains,
    optionalInline = setOf("-p", "--print"),
    takesValue = setOf(
        "-r", "--require", "--import", "--loader", "-C", "--conditions", "--input-type", "--env-file",
        "--env-file-if-exists", "--experimental-loader", "--title", "--inspect-port", "--dns-result-order",
        "--heapsnapshot-signal", "--icu-data-dir", "--test-name-pattern", "--test-reporter",
        "--trace-event-file-pattern", "--v8-pool-size", "--disable-warning", "--unhandled-rejections",
        "--redirect-warnings",
    )::contains,
)

private val bun = EmbeddedScriptInterpreter(
    language = "typescript",
    stdin = EmbeddedScriptInterpreter.Stdin.Never,
    inline = setOf("-e", "--eval", "-p", "--print")::contains,
    // `--inspect` and its variants take their optional URL only as `--inspect=url`.
    takesValue = setOf(
        "-r", "--preload", "--require", "--import", "-c", "--config", "--cwd", "--env-file", "--conditions",
        "--port", "--install", "--shell", "--title", "--fetch-preconnect", "--max-http-header-size",
        "--dns-result-order", "--unhandled-rejections", "--console-depth", "--user-agent", "--elide-lines",
        "--cpu-prof-name", "--cpu-prof-dir", "--cpu-prof-interval", "--heap-prof-name", "--heap-prof-dir",
        "--cron-title", "--cron-period", "-d", "--define", "-l", "--loader", "--tsconfig-override",
        "--main-fields", "--extension-order", "--drop", "--feature", "--jsx-factory", "--jsx-fragment",
        "--jsx-import-source", "--jsx-runtime",
    )::contains,
)

private val deno = EmbeddedScriptInterpreter(
    language = "typescript",
    stdin = EmbeddedScriptInterpreter.Stdin.Never,
    // `--env-file` takes its optional path only as `--env-file=path`.
    takesValue = setOf("-c", "--config", "--import-map", "--ext")::contains,
    subcommand = "eval",
)

private val ruby = EmbeddedScriptInterpreter(
    language = "ruby",
    stdin = EmbeddedScriptInterpreter.Stdin.WithoutScriptFile,
    inline = setOf("-e")::contains,
    bundledFlags = ::rubyFlags,
    takesValue = setOf(
        "-r", "-I", "-C", "-E", "--encoding", "--external-encoding", "--internal-encoding", "--enable", "--disable",
    )::contains,
    repeatable = true,
)

private val perl = EmbeddedScriptInterpreter(
    language = "perl",
    stdin = EmbeddedScriptInterpreter.Stdin.WithoutScriptFile,
    inline = setOf("-e", "-E")::contains,
    bundledFlags = ::perlFlags,
    // -M and -m take their module only attached (`-Mstrict`).
    takesValue = setOf("-I")::contains,
    repeatable = true,
)

private fun osascript(language: String) = EmbeddedScriptInterpreter(
    language = language,
    stdin = EmbeddedScriptInterpreter.Stdin.WithoutScriptFile,
    inline = setOf("-e")::contains,
    takesValue = setOf("-l", "-s")::contains,
    repeatable = true,
)

private val appleScript = osascript("applescript")
private val appleJavaScript = osascript("javascript")

private val powerShell = EmbeddedScriptInterpreter(
    language = "powershell",
    stdin = EmbeddedScriptInterpreter.Stdin.Never,
    inline = { commandPowerShellParameter(it) == "command" },
    takesValue = { commandPowerShellTakesValue(commandPowerShellParameter(it)) },
    takesScriptFile = { flag -> commandPowerShellParameter(flag).let { it == "file" || it == "encodedcommand" } },
    ignoreCase = true,
)

private fun sqlShell(
    vararg inline: String,
    bundledFlags: (String) -> Int = { 0 },
    scriptFileOptions: Set<String> = emptySet(),
    stdinScriptFile: Boolean = false,
    positionalScript: Int? = null,
) = EmbeddedScriptInterpreter(
    language = "sql",
    stdin = EmbeddedScriptInterpreter.Stdin.Always,
    inline = inline.toSet()::contains,
    bundledFlags = bundledFlags,
    takesValue = setOf(
        "-d", "-h", "-u", "-U", "--dbname", "--host", "--user", "--username", "-separator", "-newline",
        "-nullvalue", "-init",
    )::contains,
    takesScriptFile = scriptFileOptions::contains,
    stdinScriptFile = stdinScriptFile,
    positionalScript = positionalScript,
    repeatable = true,
)

// Bundles like -Atc and -Xtf; a c or f after -d, -h, -U and the like is that option's value.
private val psql = sqlShell(
    "-c", "--command",
    bundledFlags = bundled("aAbeEHlnqsStwWxXz01"),
    scriptFileOptions = setOf("-f", "--file"),
    stdinScriptFile = true,
)

// Bundles like -Ne and -sNe; an e after -D, -h, -u and the like is that option's value.
private val mysql = sqlShell("-e", "--execute", bundledFlags = bundled("AbBcCEfGHinNoqrstUvVwWX"))

private val interpreters = mapOf(
    "node" to node,
    "bun" to bun,
    "deno" to deno,
    "ruby" to ruby,
    "perl" to perl,
    "pwsh" to powerShell,
    "powershell" to powerShell,
    "psql" to psql,
    "mysql" to mysql,
    "mariadb" to mysql,
    "sqlite3" to sqlShell("-cmd", positionalScript = 1),
    "duckdb" to sqlShell("-c", "-cmd", "-s", scriptFileOptions = setOf("-f"), positionalScript = 1),
)

private val pythonName = Regex("python(?:[0-9]+(?:\\.[0-9]+)?)?|pypy3?|py")

internal fun embeddedScriptInterpreter(name: String, args: List<CommandShellWord>): EmbeddedScriptInterpreter? = when {
    name == "osascript" -> if (runsJavaScript(args)) appleJavaScript else appleScript
    pythonName.matches(name) -> python
    else -> interpreters[name]
}

/** `osascript -l JavaScript` runs JXA; the last `-l` option wins, and the name is case-sensitive. */
private fun runsJavaScript(args: List<CommandShellWord>): Boolean {
    var language = "AppleScript"
    var index = -1
    while (++index < args.size) {
        val value = args[index].value
        when {
            value == "-l" -> language = args.getOrNull(++index)?.value ?: language
            value.startsWith("-l") -> language = value.substring(2)
            value == "-e" || value == "-s" -> index++
            !value.startsWith('-') || value == "-" || value == "--" -> break
        }
    }
    return language == "JavaScript"
}
