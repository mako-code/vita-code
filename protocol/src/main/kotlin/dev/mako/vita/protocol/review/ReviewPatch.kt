package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.once
import java.io.ByteArrayOutputStream

enum class Change(val marker: Char) { Context(' '), Add('+'), Delete('-') }

enum class FileChange(val wire: String) {
    Modified("change"), Added("new"), Deleted("deleted"), Renamed("rename-pure"), RenamedAndChanged("rename-changed");

    companion object {
        fun of(wire: String?): FileChange = entries.find { it.wire == wire } ?: Modified
    }
}

/** One line of a unified diff. */
class DiffLine(
    val change: Change,
    val old: Int?,
    val new: Int?,
    /** Where the line sits on each side, also on the side it is missing from. */
    val oldPosition: Int,
    val newPosition: Int,
    val text: String,
) {
    /** The number a reader knows the line by. */
    val number: Int? get() = new ?: old
}

class DiffHunk(
    val header: String,
    val context: String?,
    /** Index of the first line in [DiffFile.lines]. */
    val from: Int,
    val until: Int,
)

class DiffFile(
    val path: String,
    val previousPath: String?,
    val change: FileChange,
    val lines: List<DiffLine>,
    val hunks: List<DiffHunk>,
    /** For each line, the line across the change it is compared with, or -1. */
    val pairs: IntArray,
    val additions: Int,
    val deletions: Int,
    val noNewlineOld: Boolean = false,
    val noNewlineNew: Boolean = false,
    val binary: Boolean = false,
    /** Said in place of the lines while there are none to show. */
    val notice: FileNotice? = null,
    /** Touching the notice does something, such as loading the file. */
    val actionable: Boolean = false,
    /** The host left the lines out because there are too many. */
    val withheld: Boolean = false,
) {
    fun with(
        additions: Int = this.additions,
        deletions: Int = this.deletions,
        notice: FileNotice? = this.notice,
        actionable: Boolean = this.actionable,
        withheld: Boolean = this.withheld,
        path: String = this.path,
        previousPath: String? = this.previousPath,
    ) = DiffFile(path, previousPath, change, lines, hunks, pairs, additions, deletions, noNewlineOld, noNewlineNew, binary, notice, actionable, withheld)

    companion object {
        fun placeholder(path: String, previousPath: String?, change: FileChange, additions: Int, deletions: Int, notice: FileNotice?, actionable: Boolean = false) =
            DiffFile(path, previousPath, change, emptyList(), emptyList(), IntArray(0), additions, deletions, notice = notice, actionable = actionable)
    }
}

/** Why a file's lines are missing. No sentence, as a change that is open outlives the language it was read in. */
enum class FileNotice { Loading, Large, TooLarge, Cut, NoText, Failed }

enum class PatchProblem { Cut, Unreadable }

/** A whole patch. [raw] holds the text when it could not be understood, and [notice] says what is missing. */
class ParsedPatch(val files: List<DiffFile>, val raw: String? = null, val problem: PatchProblem? = null) {
    /** Said when it is shown, so that it is in the language of that moment. */
    val notice: String? get() = when (problem) { PatchProblem.Cut -> ReviewWords.current.patchCut(); PatchProblem.Unreadable -> ReviewWords.current.patchUnreadable(); null -> null }

    /** The same patch with other files. */
    fun with(files: List<DiffFile>) = ParsedPatch(files, raw, problem)

    val additions: Int = files.sumOf { it.additions }
    val deletions: Int = files.sumOf { it.deletions }
    val empty: Boolean get() = files.isEmpty() && raw == null

    companion object {
        val Empty = ParsedPatch(emptyList())
    }
}

private val truncation = Regex("""(?:(?:\r?\n){1,2}|^)\[truncated]\s*$""")
private val hunkHeader = Regex("""^@@ -(\d+)(?:,(\d+))? \+(\d+)(?:,(\d+))? @@(?: (.*))?""")
private val gitHeader = Regex("""^diff --git ("a/(?:[^"\\]|\\.)*"|a/.+?) ("b/(?:[^"\\]|\\.)*"|b/.+?)$""")
private val nameHeader = Regex("""^(---|\+\+\+)\s+([^\t\r\n]+)""")

fun parsePatch(source: String?): ParsedPatch {
    if (source.isNullOrBlank()) return ParsedPatch.Empty
    val cut = truncation.find(source.takeLast(64))
    val text = if (cut == null) source else source.dropLast(64.coerceAtMost(source.length) - cut.range.first)
    if (text.isBlank()) return ParsedPatch.Empty
    val files = runCatching { PatchReader(text).read() }.getOrDefault(emptyList()).once("files of a change") { it.path to it.change }
    val notice = if (cut != null) PatchProblem.Cut else null
    return if (files.isEmpty()) ParsedPatch(emptyList(), text, notice ?: PatchProblem.Unreadable) else ParsedPatch(files, problem = notice)
}

private class PatchReader(private val text: String) {
    private var at = 0
    private val git = text.startsWith("diff --git") || "\ndiff --git" in text

    private fun peek(): String? {
        if (at >= text.length) return null
        val end = text.indexOf('\n', at).let { if (it == -1) text.length else it }
        return text.substring(at, end)
    }

    private fun next(): String? = peek()?.also { at += it.length + 1 }

    private fun startsFile(line: String): Boolean {
        if (git) return line.startsWith("diff --git")
        if (!line.startsWith("--- ")) return false
        return text.startsWith("+++ ", at + line.length + 1)
    }

    fun read(): List<DiffFile> {
        val files = ArrayList<DiffFile>()
        while (true) {
            val line = peek() ?: break
            if (startsFile(line)) files += file() else next()
        }
        return files
    }

    private fun file(): DiffFile {
        var name = ""
        var previous: String? = null
        var change = FileChange.Modified
        var binary = false
        var first = true
        while (true) {
            val raw = peek() ?: break
            if (raw.startsWith("@@ ") || (!first && startsFile(raw) && !(!git && raw.startsWith("--- ") && name.isEmpty()))) break
            next()
            first = false
            val line = raw.trimEnd('\r')
            when {
                line.startsWith("diff --git") -> {
                    // Without quoting, a path with spaces is only certain when both halves are equal.
                    val half = if (line.length / 2 + 5 > 13) line.substring(13, line.length / 2 + 5) else ""
                    if (line == "diff --git a/$half b/$half") {
                        name = half
                    } else {
                        gitHeader.matchEntire(line)?.let { match ->
                            val old = fileName(match.groupValues[1], true)
                            name = fileName(match.groupValues[2], true)
                            if (old != name) previous = old
                        }
                    }
                }
                line.startsWith("---") || line.startsWith("+++") -> nameHeader.find(line)?.let { match ->
                    val found = fileName(match.groupValues[2], git)
                    if (found != "/dev/null") {
                        if (match.groupValues[1] == "---") previous = found
                        name = found
                    } else if (!git) {
                        change = if (match.groupValues[1] == "---") FileChange.Added else FileChange.Deleted
                    }
                }
                line.startsWith("new file mode") -> change = FileChange.Added
                line.startsWith("deleted file mode") -> change = FileChange.Deleted
                line.startsWith("similarity index 100%") -> change = FileChange.Renamed
                line.startsWith("similarity index") -> change = FileChange.RenamedAndChanged
                line.startsWith("rename from ") -> previous = fileName(line.substring(12))
                line.startsWith("rename to ") -> name = fileName(line.substring(10))
                line.startsWith("copy from ") -> previous = fileName(line.substring(10))
                line.startsWith("copy to ") -> name = fileName(line.substring(8))
                line.startsWith("Binary files ") || line.startsWith("GIT binary patch") -> binary = true
            }
        }
        if (change != FileChange.Renamed && change != FileChange.RenamedAndChanged) previous = null
        return body(name, previous, change, binary)
    }

    private fun body(path: String, previous: String?, change: FileChange, binary: Boolean): DiffFile {
        val lines = ArrayList<DiffLine>()
        val hunks = ArrayList<DiffHunk>()
        val pairs = IntList()
        var noOld = false
        var noNew = false
        var added = 0
        var removed = 0
        val gone = ArrayList<String>()
        val fresh = ArrayList<String>()
        while (true) {
            val header = peek()?.takeIf { it.startsWith("@@ ") } ?: break
            next()
            val match = hunkHeader.find(header.trimEnd('\r')) ?: continue
            val oldCount = match.groupValues[2].toIntOrNull() ?: 1
            val newCount = match.groupValues[4].toIntOrNull() ?: 1
            // A side without lines names the line before the hunk.
            var old = match.groupValues[1].toInt() + if (oldCount == 0) 1 else 0
            var new = match.groupValues[3].toInt() + if (newCount == 0) 1 else 0
            var oldLeft = oldCount
            var newLeft = newCount
            val from = lines.size
            fun flush() {
                if (gone.isEmpty() && fresh.isEmpty()) return
                for ((deletions, additions) in align(gone, fresh)) {
                    val paired = minOf(deletions.size, additions.size)
                    val start = lines.size
                    deletions.forEachIndexed { index, text ->
                        lines += DiffLine(Change.Delete, old, null, old, new, text)
                        pairs += if (index < paired) start + deletions.size + index else -1
                        old++
                    }
                    additions.forEachIndexed { index, text ->
                        lines += DiffLine(Change.Add, null, new, old, new, text)
                        pairs += if (index < paired) start + index else -1
                        new++
                    }
                }
                gone.clear()
                fresh.clear()
            }
            var last = ' '
            while (true) {
                val raw = peek() ?: break
                val mark = raw.firstOrNull()
                if (mark == '\\') {
                    if (last != '+') noOld = true
                    if (last != '-') noNew = true
                    next()
                    continue
                }
                if (oldLeft <= 0 && newLeft <= 0) break
                if (mark != '+' && mark != '-' && mark != ' ') {
                    // Some tools drop the space of an empty context line.
                    if (raw.isEmpty() && at < text.length - 1 && oldLeft > 0 && newLeft > 0) {
                        flush()
                        lines += DiffLine(Change.Context, old, new, old++, new++, "")
                        pairs += -1
                        oldLeft--
                        newLeft--
                        last = ' '
                        next()
                        continue
                    }
                    break
                }
                next()
                val content = raw.substring(1)
                last = mark
                when (mark) {
                    '+' -> { fresh += content; newLeft--; added++ }
                    '-' -> { gone += content; oldLeft--; removed++ }
                    else -> {
                        flush()
                        lines += DiffLine(Change.Context, old, new, old++, new++, content)
                        pairs += -1
                        oldLeft--
                        newLeft--
                    }
                }
            }
            flush()
            hunks += DiffHunk(header.substring(0, header.indexOf("@@", 3) + 2), match.groupValues[5].ifBlank { null }, from, lines.size)
        }
        return DiffFile(path, previous, change, lines, hunks, pairs.toArray(), added, removed, noOld, noNew, binary)
    }
}

private class IntList {
    private var values = IntArray(64)
    private var size = 0
    operator fun plusAssign(value: Int) {
        if (size == values.size) values = values.copyOf(size * 2)
        values[size++] = value
    }
    fun toArray(): IntArray = values.copyOf(size)
}

private const val MaxAlignments = 4096
private const val WorthMoving = 0.5f

/**
 * When a change has more lines on one side, the other side is slid along it to where the lines look
 * most alike, so that edits are compared with what they came from.
 */
private fun align(gone: List<String>, fresh: List<String>): List<Pair<List<String>, List<String>>> {
    val paired = minOf(gone.size, fresh.size)
    val surplus = kotlin.math.abs(gone.size - fresh.size)
    val whole = listOf(gone.toList() to fresh.toList())
    if (paired == 0 || surplus == 0 || paired.toLong() * (surplus + 1) > MaxAlignments) return whole
    val left = gone.map(::squeezed)
    val right = fresh.map(::squeezed)
    val longerRight = fresh.size > gone.size
    var best = 0
    var bestScore = -1f
    for (offset in 0..surplus) {
        var score = 0f
        for (index in 0 until paired) {
            score += likeness(left[index + if (longerRight) 0 else offset], right[index + if (longerRight) offset else 0])
        }
        if (offset == 0) {
            bestScore = score + paired * WorthMoving
        } else if (score > bestScore) {
            bestScore = score
            best = offset
        }
    }
    if (best == 0) return whole
    val none = emptyList<String>()
    val parts = if (longerRight) {
        listOf(none to fresh.subList(0, best).toList(), gone.toList() to fresh.subList(best, best + paired).toList(), none to fresh.subList(best + paired, fresh.size).toList())
    } else {
        listOf(gone.subList(0, best).toList() to none, gone.subList(best, best + paired).toList() to fresh.toList(), gone.subList(best + paired, gone.size).toList() to none)
    }
    return parts.filter { it.first.isNotEmpty() || it.second.isNotEmpty() }
}

private fun squeezed(line: String) = buildString(line.length) { line.forEach { if (!it.isWhitespace()) append(it) } }

private fun likeness(a: String, b: String): Float {
    if (a == b) return 1f
    val shorter = minOf(a.length, b.length)
    if (shorter == 0) return 0f
    var head = 0
    while (head < shorter && a[head] == b[head]) head++
    var tail = 0
    while (tail < shorter - head && a[a.length - 1 - tail] == b[b.length - 1 - tail]) tail++
    return (head + tail).toFloat() / maxOf(a.length, b.length)
}

private fun fileName(raw: String, prefixed: Boolean = false): String {
    val name = unquotePath(raw.trimEnd('\t', '\r', '\n'))
    return if (prefixed && (name.startsWith("a/") || name.startsWith("b/"))) name.substring(2) else name
}

/** Git writes unusual file names as a C string whose octal escapes are UTF-8 bytes. */
fun unquotePath(token: String): String {
    if (token.length < 2 || token.first() != '"' || token.last() != '"') return token
    val body = token.substring(1, token.length - 1)
    if ('\\' !in body) return body
    val bytes = ByteArrayOutputStream()
    var at = 0
    while (at < body.length) {
        val char = body[at]
        if (char != '\\' || at + 1 >= body.length) {
            val end = body.indexOf('\\', at + 1).let { if (it == -1) body.length else it }
            bytes.write(body.substring(at, end).toByteArray())
            at = end
            continue
        }
        val octal = body.substring(at + 1, minOf(at + 4, body.length))
        if (octal.length == 3 && octal.all { it in '0'..'7' }) {
            bytes.write(octal.toInt(8))
            at += 4
            continue
        }
        bytes.write(
            when (val code = body[at + 1]) {
                'a' -> 7; 'b' -> 8; 't' -> 9; 'n' -> 10; 'v' -> 11; 'f' -> 12; 'r' -> 13
                else -> code.code
            },
        )
        at += 2
    }
    return bytes.toByteArray().toString(Charsets.UTF_8)
}

private val cutNote = Regex(""" …\[[\d,]+ more characters]$""")

/** Where the note begins that a server puts at the end of a line it cut short, or -1. */
fun cutNoteStart(line: String): Int {
    val content = line.removeSuffix("\r")
    if (!content.endsWith("more characters]")) return -1
    return cutNote.find(content)?.let { it.range.first + 1 } ?: -1
}

/** Paths of a patch that belongs to a repository inside the thread's folder, moved under that folder. */
fun ParsedPatch.inFolder(folder: String): ParsedPatch {
    if (folder.isEmpty() || folder == ".") return this
    return ParsedPatch(files.map { it.with(path = "$folder/${it.path}", previousPath = it.previousPath?.let { old -> "$folder/$old" }) }, raw, problem)
}

private val nonText = (
    "png jpg jpeg gif webp bmp ico icns avif heic tif tiff mp3 wav flac ogg m4a aac mp4 mov avi mkv webm pdf zip gz tgz bz2 7z rar " +
        "woff woff2 ttf otf eot wasm exe dll so dylib"
    ).split(' ').toHashSet()

fun isNonText(path: String): Boolean = path.substringAfterLast('/').substringAfterLast('.', "").lowercase() in nonText
