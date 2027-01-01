package dev.mako.vita.code.data

private val address = Regex("(?i)\\b(?:https?|wss?|vitacode)://\\S+")
private val secret = Regex("(?i)\\b(bearer|dpop|token|ticket|credential|code)([=: ]+)[A-Za-z0-9._~+/-]{8,}")
private val signed = Regex("\\beyJ[A-Za-z0-9._-]{16,}")
private val host = Regex("(?i)(?:[\\w-]+(?:\\.[\\w-]+)*/)?(?:\\d{1,3}(?:\\.\\d{1,3}){3}|\\[[\\da-f:.%]*:[\\da-f:.%\\w]*])(?::\\d+)?|(?<=host \")[^\"]+|\\b(?![\\w.-]+\\.(?:kt|java):)[\\w-]+(?:\\.[\\w-]+)+:\\d{2,5}\\b")
private val email = Regex("[\\w.+-]+@[\\w-]+\\.[\\w.]+")

/** Messages of network errors can hold addresses and tokens. Neither helps to find a bug, so both go before one is kept. */
fun withoutSecrets(text: String): String = text.replace(address, "<address>").replace(secret, "$1$2<hidden>").replace(signed, "<hidden>").replace(email, "<email>").replace(host, "<address>")

// Drop an entire suspect line, including quoted values, shell assignments and opaque credentials.
private val privateLine = Regex(
    """(?i)password|passwd|passphrase|secret|token|credential|authorization|cookie|bearer|private[ _-]?key|api[ _-]?key|""" +
        """\b(?:gh[pousr]_|github_pat_|sk-|xox[bp]-|AKIA|ssh-|dpop|ticket)|[\w+./-]{32,}|\b[A-Z_][A-Z_0-9]*\s*=|^\s*[\[{]""",
)
private val controls = Regex("""\x1b\[[0-9;]*m|[\p{Cc}\p{Cf}\p{Zl}\p{Zp}]""")

/** Keep the start of errors, where the reason precedes the stack, and the end of command output. */
fun diagnosticLines(text: String?, count: Int, tail: Boolean = false): List<String> {
    if (text.isNullOrEmpty() || count <= 0) return emptyList()
    // Drop a partial line before inspecting it, so a cut cannot separate a key from its value.
    val skip = if (text.length > 4096) 1 else 0
    val lines = if (tail) text.takeLast(4096).lines().drop(skip).asReversed() else text.take(4096).lines().dropLast(skip)
    val safe = lines.asSequence()
        .filter { it.length <= 384 }
        .map { it.replace(controls, "").trim() }
        .filter { it.isNotEmpty() && !privateLine.containsMatchIn(it) }
        .map(::withoutSecrets)
        .take(count).toList()
    return if (tail) safe.asReversed() else safe
}
