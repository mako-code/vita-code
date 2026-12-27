package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val MaxMediaPath = 4096

private val ImageMimeTypes = mapOf(
    ".apng" to "image/apng", ".avif" to "image/avif", ".bmp" to "image/bmp", ".heic" to "image/heic",
    ".heif" to "image/heif", ".gif" to "image/gif", ".ico" to "image/x-icon", ".jfif" to "image/jpeg",
    ".jpeg" to "image/jpeg", ".jpg" to "image/jpeg", ".png" to "image/png", ".svg" to "image/svg+xml",
    ".tif" to "image/tiff", ".tiff" to "image/tiff", ".webp" to "image/webp",
)

private val VideoMimeTypes = mapOf(
    ".avi" to "video/x-msvideo", ".m2t" to "video/mp2t", ".m2ts" to "video/mp2t", ".m4v" to "video/mp4",
    ".mkv" to "video/x-matroska", ".mov" to "video/quicktime", ".mp4" to "video/mp4", ".ogv" to "video/ogg",
    ".webm" to "video/webm",
)

/** The image or video type a file extension such as `.png` stands for. */
fun mediaMimeTypeFromExtension(extension: String): String? =
    extension.lowercase().let { ImageMimeTypes[it] ?: VideoMimeTypes[it] }

private val OtherScheme = Regex("(?!file:)[a-z][a-z0-9+.-]+://", RegexOption.IGNORE_CASE)

/** The trimmed path a tool's viewed image previews from, when this app can load it. */
fun viewedImagePreviewPath(path: String?): String? {
    val trimmed = path.toolText() ?: return null
    if (trimmed.length > MaxMediaPath || '\n' in trimmed || '\r' in trimmed) return null
    val dot = trimmed.lastIndexOf('.')
    if (dot < 0 || trimmed.substring(dot).lowercase() !in ImageMimeTypes) return null
    return trimmed.takeIf { OtherScheme.matchAt(it, 0) == null }
}

/** A file on the thread's machine, to be loaded through a signed address. */
data class ViewedImageAsset(val threadId: String, val path: String, val alt: String, val srcFragment: String)

private val EscapedInMarkdown = Regex("[%#?]")

/**
 * A tool reports the literal path it read, not a Markdown destination. This escapes what Markdown
 * would decode or split off, so a name such as `sessions/%2FUsers...` survives.
 */
fun viewedImageMarkdownSource(path: String): String =
    if (path.startsWith("file:", ignoreCase = true)) path else path.replace(EscapedInMarkdown) { encodeUriComponent(it.value) }

private val DirectSource = Regex("https?:|data:|blob:|//", RegexOption.IGNORE_CASE)
private val AnyScheme = Regex("[A-Za-z][A-Za-z0-9+.-]*:")
private val PathPosition = Regex(":[0-9]+(?::[0-9]+|-[0-9]+)?\\z")
private val SlashedDrive = Regex("/[A-Za-z]:(?:[/\\\\]|\\z)")
private val WindowsDrive = Regex("[A-Za-z]:(?:[/\\\\]|\\z)")

private fun isWindowsPath(path: String) = path.startsWith("\\\\") || WindowsDrive.matchAt(path, 0) != null
private fun isNetworkPath(path: String) = path.length > 1 && (path[0] == '/' || path[0] == '\\') && (path[1] == '/' || path[1] == '\\')
private fun withoutSlashBeforeDrive(path: String) = if (SlashedDrive.matchAt(path, 0) != null) path.substring(1) else path

/** Null when the path names no picture or clip this app may load. */
fun resolveViewedImageAsset(path: String, threadId: String, workspaceRoot: String?): ViewedImageAsset? {
    var source = path.trim(' ', '\t', '\r', '\n')
    if (source.startsWith('<') && source.endsWith('>') && source.length > 1) source = source.substring(1, source.length - 1)
    if (source.isEmpty() || DirectSource.matchAt(source, 0) != null) return null
    val root = workspaceRoot?.ifEmpty { null }
    val fromUrl = source.startsWith("file:", ignoreCase = true)
    val hostPath = if (fromUrl) fileUrlPath(source) ?: return null else withoutSlashBeforeDrive(source)
    val resolved = when {
        fromUrl || hostPath.startsWith('/') || isWindowsPath(hostPath) ->
            hostPath.takeUnless { isNetworkPath(it) && !isInside(it, workspaceRoot ?: ".") } ?: return null
        AnyScheme.matchAt(hostPath, 0) != null || hostPath.startsWith("~/") || hostPath.startsWith("~\\") -> return null
        workspaceRoot == null -> hostPath.trimStart('/')
        root == null -> return null
        else -> joinWorkspacePath(root, hostPath)
    }.replace(PathPosition, "")
    val separators = if (isWindowsPath(resolved) || resolved.startsWith("//")) charArrayOf('/', '\\') else charArrayOf('/')
    val name = resolved.substring(resolved.lastIndexOfAny(separators) + 1)
    val dot = name.lastIndexOf('.')
    val mimeType = if (dot < 0) null else mediaMimeTypeFromExtension(name.substring(dot))
    if (mimeType == null) return null
    return ViewedImageAsset(threadId, resolved, name, if (fromUrl && '#' in source) source.substring(source.indexOf('#')) else "")
}

private fun joinWorkspacePath(root: String, relative: String): String =
    if (isWindowsPath(root)) root.trimEnd('/', '\\') + "\\" + relative.replace('/', '\\').trimStart('\\')
    else root.trimEnd('/') + "/" + relative.trimStart('/')

private val loosePercent = Regex("%(?![0-9A-Fa-f]{2})")

private fun fileUrlPath(url: String): String? {
    val rest = url.substring("file:".length).substringBefore('#').substringBefore('?').replace('\\', '/')
    val host = if (rest.startsWith("//")) rest.substring(2).substringBefore('/') else ""
    val raw = if (rest.startsWith("//")) rest.substring(2 + host.length) else rest
    // The parser resolves dot segments as a browser would.
    val path = "http://localhost/${raw.trimStart('/').replace(loosePercent, "%25")}".toHttpUrlOrNull()?.encodedPath ?: return null
    val local = host.isEmpty() || host.equals("localhost", ignoreCase = true)
    val shown = if (local) path else "\\\\$host${path.replace('/', '\\')}"
    return withoutSlashBeforeDrive(decodeUriComponent(shown) ?: shown)
}

/** Rendering is not a click, so a network path loads only from the project's own share. */
private fun isInside(path: String, root: String): Boolean {
    fun normal(value: String) = withoutSlashBeforeDrive(value.replace('\\', '/')).lowercase()
    val base = normal(root).trimEnd('/')
    val full = normal(path)
    if (full.trimEnd('/') == base) return true
    if (!full.startsWith("$base/")) return false
    var depth = 0
    for (segment in full.substring(base.length + 1).split('/')) {
        if (segment == "..") depth-- else if (segment.isNotEmpty() && segment != ".") depth++
        if (depth < 0) return false
    }
    return true
}
