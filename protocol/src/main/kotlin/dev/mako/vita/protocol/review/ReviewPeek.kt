package dev.mako.vita.protocol.review

enum class PeekKind { Same, Added, Removed, Gap }

data class PeekLine(val kind: PeekKind, val text: String)

/** One file of a change as the chat shows it: only its lines, without numbers. */
data class PeekFile(val path: String, val additions: Int, val deletions: Int, val lines: List<PeekLine>) {
    /** The first [count] lines that say something: from the first change on, or from the start when there is none. */
    fun first(count: Int): List<PeekLine> {
        val from = lines.indexOfFirst { it.kind == PeekKind.Added || it.kind == PeekKind.Removed }.coerceAtLeast(0)
        return lines.drop(from).filter { it.kind != PeekKind.Gap }.take(count)
    }
}

private val hunk = Regex("""^@@+ -(?:\d+)(?:,(\d+))? \+(?:\d+)(?:,(\d+))? @@+""")
private val heads = listOf("index ", "new file mode", "deleted file mode", "old mode", "new mode", "similarity index", "dissimilarity index", "rename from", "copy from", "copy to", "Binary files", "GIT binary patch")

/**
 * Reads the change an agent reports with a step. Agents write them with and without file heads, and with
 * or without counts, so unlike [parsePatch] this takes whatever looks like changed lines. [path] names
 * the file when the text does not. Empty when nothing in it is a changed line.
 */
fun peekFiles(diff: String, path: String): List<PeekFile> {
    val files = ArrayList<PeekFile>()
    var name = path
    var lines = ArrayList<PeekLine>()
    var old = 0
    var new = 0
    fun close() {
        if (lines.any { it.kind != PeekKind.Gap }) files += PeekFile(name, lines.count { it.kind == PeekKind.Added }, lines.count { it.kind == PeekKind.Removed }, lines)
        lines = ArrayList()
    }
    fun bare(value: String) = value.substringBefore('\t').trim().removeSurrounding("\"").let { if (it.startsWith("a/") || it.startsWith("b/")) it.drop(2) else it }
    val all = diff.trimEnd('\n').split('\n').map { it.removeSuffix("\r") }
    var at = 0
    while (at < all.size) {
        val line = all[at]
        val inside = old > 0 || new > 0
        val counts = if (inside) null else hunk.find(line)
        when {
            line.startsWith("\\ No newline") -> {}
            inside && line.startsWith("+") -> { new--; lines += PeekLine(PeekKind.Added, line.drop(1)) }
            inside && line.startsWith("-") -> { old--; lines += PeekLine(PeekKind.Removed, line.drop(1)) }
            inside -> { old--; new--; lines += PeekLine(PeekKind.Same, line.removePrefix(" ")) }
            line.startsWith("diff --git ") -> { close(); name = line.substringAfterLast(" b/", path) }
            line.startsWith("--- ") && all.getOrNull(at + 1)?.startsWith("+++ ") == true -> {
                if (lines.isNotEmpty()) close()
                val after = bare(all[at + 1].drop(4))
                name = if (after == "/dev/null") bare(line.drop(4)) else after
                at++
            }
            line.startsWith("rename to ") -> name = line.removePrefix("rename to ")
            heads.any(line::startsWith) && lines.isEmpty() -> {}
            counts != null -> {
                old = counts.groupValues[1].ifEmpty { "1" }.toIntOrNull() ?: 0
                new = counts.groupValues[2].ifEmpty { "1" }.toIntOrNull() ?: 0
                if (lines.isNotEmpty()) lines += PeekLine(PeekKind.Gap, "")
            }
            line.startsWith("@@") -> if (lines.isNotEmpty()) lines += PeekLine(PeekKind.Gap, "")
            line.startsWith("+") -> lines += PeekLine(PeekKind.Added, line.drop(1))
            line.startsWith("-") -> lines += PeekLine(PeekKind.Removed, line.drop(1))
            else -> lines += PeekLine(PeekKind.Same, line.removePrefix(" "))
        }
        at++
    }
    close()
    return if (files.any { it.additions + it.deletions > 0 }) files else emptyList()
}
