package dev.mako.vita.protocol

// Paths as links write them, on hosts that run Windows and on hosts that do not.

private val drivePrefix = Regex("^[a-zA-Z]:(?:[/\\\\]|$)")
private val slashedDrive = Regex("^/[A-Za-z]:[\\\\/]")
private val anySeparator = Regex("[\\\\/]")

fun isWindowsDrivePath(path: String): Boolean = drivePrefix.containsMatchIn(path)

/** `C:\work` or `\\server\share`. */
fun isWindowsAbsolutePath(path: String): Boolean = path.startsWith("\\\\") || isWindowsDrivePath(path)

/** Opening one makes Windows sign in to that host, so a text must not lead there unasked. */
fun isNetworkHostPath(path: String): Boolean = path.length >= 2 && path[0].let { it == '/' || it == '\\' } && path[1].let { it == '/' || it == '\\' }

fun isAbsoluteHostPath(path: String): Boolean = path.startsWith("/") || isWindowsAbsolutePath(path) || path.startsWith("~/") || path.startsWith("~\\")

internal fun withoutDriveSlash(path: String): String = if (slashedDrive.containsMatchIn(path)) path.substring(1) else path

private fun isPosixAbsolute(path: String) = path.startsWith("/") && !isNetworkHostPath(path) && !slashedDrive.containsMatchIn(path)

/** The last part of [path], composed the way it is meant to be read. */
fun pathName(path: String): String {
    val posix = isPosixAbsolute(path)
    val trimmed = if (posix) path.trimEnd('/') else path.trimEnd('/', '\\')
    if (trimmed.isEmpty()) return path
    val at = if (posix) trimmed.lastIndexOf('/') else maxOf(trimmed.lastIndexOf('/'), trimmed.lastIndexOf('\\'))
    return trimmed.substring(at + 1)
}

/** [path] seen from [root], "." for the root itself, or null when it lies outside. */
fun pathInside(path: String, root: String?): String? {
    if (root.isNullOrEmpty()) return null
    val windows = isWindowsAbsolutePath(withoutDriveSlash(root)) || isNetworkHostPath(root) && path.startsWith("\\\\")
    fun plain(value: String) = if (windows) withoutDriveSlash(value.replace('\\', '/')) else value
    val whole = plain(path)
    val base = plain(root).trimEnd('/')
    if (whole.trimEnd('/').equals(base, ignoreCase = windows)) return "."
    if (!whole.startsWith("$base/", ignoreCase = windows)) return null
    val inside = whole.substring(base.length + 1).trimStart('/')
    var depth = 0
    for (part in inside.split('/')) {
        if (part == "..") depth-- else if (part.isNotEmpty() && part != ".") depth++
        if (depth < 0) return null
    }
    return inside
}

/** [text] with its percent escapes read, or as it is when they are no text. */
fun percentDecoded(text: String): String {
    if ('%' !in text) return text
    val bytes = java.io.ByteArrayOutputStream(text.length)
    var at = 0
    while (at < text.length) {
        if (text[at] == '%') {
            val code = text.substring(minOf(at + 1, text.length), minOf(at + 3, text.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return text
            bytes.write(code)
            at += 3
        } else {
            val end = text.indexOf('%', at).let { if (it == -1) text.length else it }
            bytes.write(text.substring(at, end).toByteArray())
            at = end
        }
    }
    return runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes.toByteArray())).toString() }.getOrDefault(text)
}

/** A place in a file. Editors open at [line]; [endLine] ends a range such as `:42-64`. */
data class FileSpot(val path: String, val line: Int? = null, val column: Int? = null, val endLine: Int? = null) {
    override fun toString() = if (line == null) path else "$path:$line" + if (column != null) ":$column" else ""

    /** What a chip says: the name, the folder when [parent] is needed to tell files apart, and the line. */
    fun label(parent: String? = null): String = java.text.Normalizer.normalize(
        listOfNotNull(
            pathName(path), parent?.ifEmpty { null },
            line?.let { "L$it" + if (endLine != null) "–$endLine" else if (column != null) ":C$column" else "" },
        ).joinToString(" · "),
        java.text.Normalizer.Form.NFC,
    )
}

private val spotSuffix = Regex(":(\\d+)(?::(\\d+)|-(\\d+))?$")
private val spotHash = Regex("^#L(\\d+)(?:C(\\d+))?(?:-L?(\\d+)(?:C\\d+)?)?$", RegexOption.IGNORE_CASE)

fun fileSpot(path: String, hash: String = ""): FileSpot {
    val suffix = spotSuffix.find(path)
    val found = suffix ?: spotHash.find(hash) ?: return FileSpot(path)
    val (line, column, end) = found.groupValues.drop(1).map { it.toIntOrNull() ?: 0 }
    return FileSpot(
        if (suffix != null) path.dropLast(suffix.value.length) else path,
        line.takeIf { it > 0 }, column.takeIf { it > 0 }, end.takeIf { line > 0 && it > line },
    )
}

private fun joined(base: String, next: String, windows: Boolean) =
    if (windows) base.trimEnd('/', '\\') + "\\" + next.replace('/', '\\') else base.trimEnd('/') + "/" + next.trimStart('/')

private val homes = listOf(Regex("^/Users/[^/]+"), Regex("^/home/[^/]+"), Regex("^/root(?=/|$)"), Regex("^[A-Za-z]:[\\\\/]Users[\\\\/][^\\\\/]+", RegexOption.IGNORE_CASE))
private val fixedRoot = Regex("^(?:[\\\\/]{2}(?:[?.][\\\\/](?:UNC[\\\\/])?)?[^\\\\/]+[\\\\/][^\\\\/]+(?:[\\\\/]+|$)|[A-Za-z]:[\\\\/]+|/)", RegexOption.IGNORE_CASE)
private val dotStart = Regex("^(?:\\./)+")
private val windowsSeparators = Regex("[\\\\/]+")
private val slashes = Regex("/+")

/** Resolves a relative link like a URL: `.` and `..` collapse without asking the file system. */
private fun resolveFrom(folder: String, path: String): String {
    val windows = isWindowsAbsolutePath(folder)
    val joined = joined(folder, path.replace(dotStart, ""), windows)
    val root = fixedRoot.find(folder)?.value ?: return joined
    val separators = if (windows) windowsSeparators else slashes
    val steps = path.split(separators)
    if (steps.none { it == "." || it == ".." }) return joined
    val parts = folder.substring(root.length).split(separators).filterTo(ArrayList()) { it.isNotEmpty() && it != "." }
    for (step in steps) {
        if (step.isEmpty() || step == ".") continue
        if (step != "..") parts += step else if (parts.isEmpty() || parts.last() == "..") return joined else parts.removeAt(parts.size - 1)
    }
    val separator = if (windows) "\\" else "/"
    val resolved = root.trimEnd('/', '\\') + separator + parts.joinToString(separator) + if (parts.isNotEmpty() && steps.last().isEmpty()) separator else ""
    return if (isNetworkHostPath(resolved) == isNetworkHostPath(folder)) resolved else joined
}

/**
 * The file on the host that [href] leads to, for a text read in [folder] of the project at [cwd].
 * Null when it is no file link or leads to another machine's share.
 */
fun resolveFileLink(href: String, cwd: String?, folder: String? = cwd, home: String? = null): FileSpot? {
    val spot = parseFileLink(href) ?: return null
    val path = spot.path
    if (path.startsWith("/") || isWindowsAbsolutePath(path)) {
        return if (isNetworkHostPath(path) && pathInside(path, cwd) == null) null else spot
    }
    if (folder == null) return null
    if (path.startsWith("~/") || path.startsWith("~\\")) {
        if (path[1] == '\\' && !isWindowsAbsolutePath(folder)) return spot.copy(path = joined(folder, path, false))
        val base = home ?: homes.firstNotNullOfOrNull { it.find(folder)?.value } ?: return spot
        return spot.copy(path = joined(base, path.substring(2), isWindowsAbsolutePath(base)))
    }
    return spot.copy(path = resolveFrom(folder, path))
}

/** For files with the same name in one text: the shortest folder, at least two deep, that tells each apart. */
fun fileParents(paths: Collection<String>): Map<String, String> {
    val result = HashMap<String, String>()
    val groups = paths.toSet().groupBy { java.text.Normalizer.normalize(pathName(it), java.text.Normalizer.Form.NFC) }
    for (group in groups.values) {
        if (group.size < 2) continue
        val folders = group.associateWith { path -> (if (isPosixAbsolute(path)) path else path.replace('\\', '/')).split('/').filter { it.isNotEmpty() }.dropLast(1) }
        val uses = HashMap<String, Int>()
        for (parts in folders.values) for (depth in 1..parts.size) uses.merge(parts.takeLast(depth).joinToString("/"), 1, Int::plus)
        for ((path, parts) in folders) {
            if (parts.isEmpty()) continue
            val depth = (1..parts.size).firstOrNull { uses[parts.takeLast(it).joinToString("/")] == 1 } ?: parts.size
            result[path] = parts.takeLast(minOf(parts.size, maxOf(depth, 2))).joinToString("/")
        }
    }
    return result
}
