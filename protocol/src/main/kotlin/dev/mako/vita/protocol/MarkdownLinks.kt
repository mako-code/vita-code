package dev.mako.vita.protocol

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// What a link or a piece of inline code leads to. The rules follow the reference, so that a path is
// a file here exactly when it is one there.

/** Where a link leads. */
sealed interface MdLink {
    /** A web page. [url] and [host] are what the loader makes of the words, which can read differently. */
    data class Web(val url: String, val host: String) : MdLink {
        val pdf: Boolean get() = url.substringBefore('#').substringBefore('?').endsWith(".pdf", ignoreCase = true)
    }

    /** A file on the host. [icon] is a name from [fileIcon]. */
    data class File(val spot: FileSpot, val icon: String, val label: String) : MdLink

    /** A thread. Without an environment it is one of the text's own. A [hosted] link opens it from anywhere. */
    data class Thread(val environmentId: String?, val threadId: String, val hosted: Boolean) : MdLink
    data class WorkflowRun(val environmentId: String, val runId: String) : MdLink

    /** A mail address or phone number. */
    data class Contact(val url: String) : MdLink

    /** Nothing this app can open. */
    data class Other(val href: String) : MdLink
}

/** Only a direct tap on a public HTTPS document is offered to the native viewer. Parsing and
 * validation use the same address rules as OkHttp. Other links keep their usual browser handling. */
fun webPdfAddress(url: String): HttpUrl? {
    val page = webPage(url) ?: return null
    if (!page.isHttps || page.port != 443 || page.username.isNotEmpty() || page.password.isNotEmpty()) return null
    val host = page.host.trimEnd('.')
    if ('.' !in host || ':' in host || host.substringAfterLast('.').all { it.isDigit() } ||
        host.endsWith(".localhost") || host.endsWith(".local")) return null
    return page.takeIf { it.pathSegments.last().endsWith(".pdf", ignoreCase = true) }
}

/** [appOrigins] are addresses that serve the web app, whose thread pages are links to threads too. */
fun classifyLink(href: String, appOrigins: Collection<String> = emptyList()): MdLink {
    val target = trimmedTarget(href)
    parseThreadLink(target, appOrigins)?.let { return it }
    parseWorkflowRun(target)?.let { return it }
    val url = if (target.startsWith("//")) "https:$target" else target
    webPage(url)?.let { return MdLink.Web(it.toString(), it.host) }
    parseFileLink(target)?.let { return MdLink.File(it, fileIcon(it.path), it.label()) }
    if (target.startsWith("mailto:", true) || target.startsWith("tel:", true)) return MdLink.Contact(target)
    return MdLink.Other(target)
}

/** The page a web address loads, read by the parser that loads it. A pattern of our own can see another host than the loader does. */
private fun webPage(url: String): HttpUrl? = if (url.startsWith("http://", true) || url.startsWith("https://", true)) url.toHttpUrlOrNull() else null

private const val HostedPart = "[A-Za-z0-9_%-]+(?:\\.+[A-Za-z0-9_%-]+)*"
private val hostedPath = Regex("^($HostedPart)/($HostedPart)$")
private val otherPages = setOf("api", "assets", "attachments", "draft", "mcp", "oauth", "projects", "settings")

private val appThread = Regex("^(?:t3code|t3nitro|vitacode)(?:-[a-z]+)?://threads/")

/** A name for where one line has room for it. A long one keeps its end, which is the part that says whose a host or a mailbox is. */
fun endOfName(name: String, most: Int = 32): String = if (name.length <= most) name else "…" + name.takeLast(most - 1)

/** An address for where a few lines have room for it. A long one keeps its beginning, which says where it leads, and its end. */
fun middleOfAddress(address: String, most: Int = 120): String = if (address.length <= most) address else address.take(most - most / 3 - 1) + "…" + address.takeLast(most / 3)

/** Whose page a web address leads to, as its loader reads it, short enough for one line. Null when it is no web address. */
fun shortHost(url: String): String? = webPage(url)?.let { endOfName(hostOf(it.toString())) }

fun parseThreadLink(href: String, appOrigins: Collection<String> = emptyList()): MdLink.Thread? {
    appThread.find(href)?.let { return hostedThread(href.substring(it.value.length)) }
    if (href.startsWith("$HostedApp/threads/")) return hostedThread(href.substring(HostedApp.length + "/threads/".length))
    if (href.startsWith("t3-thread://v1/")) return href.substring("t3-thread://v1/".length).takeIf { it.isNotBlank() }?.let { MdLink.Thread(null, it, false) }
    if (href.startsWith("t3-thread://v2/")) {
        val path = href.substring("t3-thread://v2/".length)
        val slash = path.indexOf('/')
        if (slash < 1 || slash == path.length - 1) return null
        return MdLink.Thread(path.substring(0, slash), path.substring(slash + 1), false)
    }
    val origin = appOrigins.map { it.trimEnd('/') }.firstOrNull { href.startsWith("$it/", ignoreCase = true) } ?: return null
    val path = href.substring(origin.length + 1)
    if (path.startsWith("threads/")) return hostedThread(path.substring("threads/".length))
    return if (path.substringBefore('/') in otherPages) null else hostedThread(path)
}

private fun hostedThread(path: String): MdLink.Thread? =
    hostedPath.matchEntire(path)?.let { MdLink.Thread(percentDecoded(it.groupValues[1]), percentDecoded(it.groupValues[2]), true) }

fun parseWorkflowRun(href: String): MdLink.WorkflowRun? {
    if (!href.startsWith("/workflows?")) return null
    val query = href.substringAfter('?').substringBefore('#').split('&')
        .associate { percentDecoded(it.substringBefore('=').replace('+', ' ')) to percentDecoded(it.substringAfter('=', "").replace('+', ' ')) }
    val environment = query["env"]?.takeIf { it.isNotBlank() } ?: return null
    val run = query["run"]?.takeIf { it.isNotBlank() } ?: return null
    return MdLink.WorkflowRun(environment, run)
}

// File links

private const val Atom = "\\p{L}\\p{M}\\p{N}._$+@()\\[\\]&',!#%?\\-"

/** `[id=integer]` and `{-${'$'}locale}` are the only places where `=` and braces belong to a name. */
private const val Param = "(?:\\[[\\p{L}\\p{M}\\p{N}._\\-]+=[\\p{L}\\p{N}_]+\\]|(?<!\\$)\\{-?\\$[\\p{L}\\p{M}\\p{N}_]*\\})"
private const val Position = "(?::\\d+(?::\\d+|-\\d+)?)"
private const val HashPosition = "#[Ll]\\d+(?:[Cc]\\d+)?(?:-[Ll]?\\d+(?:[Cc]\\d+)?)?"
private const val Name = "(?:[$Atom]|$Param)+(?: +(?:[$Atom]|$Param)+)*"
private const val Dotfile = "\\.[\\p{L}\\p{N}][\\p{L}\\p{M}\\p{N}_\\-]*"
private const val NameWord = "(?:[\\p{L}\\p{M}\\p{N}._$+()\\[\\]&',!#%?\\-]|$Param)+"
private const val DriveRoot = "[A-Za-z]:[\\\\/]"

private val relativeStart = Regex("^(?:~/|\\.{1,2}/)")
private val escapedPrice = Regex("^~?\\\\\\$\\d")
private val rootOnly = Regex("^(?:~/|\\.{1,2}/|/|$DriveRoot|\\\\\\\\)$")
private val relativePath = Regex("^(?:$Name/)+(?:$Name$Position?)?$")
private val dotfile = Regex("^$Dotfile$")
private val relativeName = Regex("^$NameWord(?: +$NameWord)*\\.[\\p{L}\\p{M}\\p{N}_\\-]+$Position?$")
private val scheme = Regex("^([A-Za-z][A-Za-z0-9+.\\-]*):(.*)$", RegexOption.DOT_MATCHES_ALL)
private val positionSuffix = Regex("$Position$")
private val hashSuffix = Regex("$HashPosition$")
private val codePosition = Regex("(?:$Position|$HashPosition)$")
private val positionOnly = Regex("^\\d+(?::\\d+|-\\d+)?$")
private val elided = Regex("(?:^|[\\\\/])(?:\\.{3,}|…)(?:[\\\\/]|$)")
private val extension = Regex("\\.[A-Za-z0-9_\\-]+$")
private val anyExtension = Regex("\\.[^./\\\\]+$")
private val version = Regex("\\d\\.\\d[^.]*$")
private val dottedNumber = Regex("^\\d+(?:\\.\\d+)+$")
private val shellVariable = Regex("^\\$[A-Z_][A-Z0-9_]*[\\\\/]")
private val spacedRoot = Regex("^(?:/|~/|$DriveRoot|\\\\\\\\)")
private val spacedBody = Regex("^(?:[\\p{L}\\p{M}\\p{N}._$+@()\\[\\]\\-]+(?: +(?!-+\\p{L})[\\p{L}\\p{M}\\p{N}._$+@()\\[\\]\\-]+)*(?:[\\\\/]|$))+$")
private val invisibleStart = Regex("^[\\u200B-\\u200D\\u2060\\uFEFF]+(?=/(?![\\\\/])|$DriveRoot)")

private val rootFolders = "Users home tmp var etc opt mnt Volumes private root usr bin sbin lib lib64 srv dev proc sys run boot media workspace workspaces".split(' ')
private val rootPrefixes = rootFolders.map { "/$it/" }

/** Files known by a name without an extension. */
private val plainNames = (
    "Makefile makefile GNUmakefile Dockerfile Containerfile Justfile justfile Rakefile Gemfile Procfile Brewfile Caddyfile Vagrantfile Jenkinsfile Podfile Fastfile Appfile Pipfile Tiltfile " +
        "Earthfile Snakefile Dangerfile Guardfile Capfile Cartfile Berksfile BUILD WORKSPACE LICENSE LICENCE COPYING NOTICE AUTHORS CONTRIBUTORS CHANGELOG README CODEOWNERS"
    ).split(' ').toSet()
private val siteEndings = "com net org io dev app ai co edu gov mil info biz xyz me tv gg chat cloud site online tech store link".split(' ').toSet()
private val countryEndings = "uk de fr nl se no fi dk pl ch at be es it pt eu us ca au nz jp kr cn br ru mx ie cz tr sg hk cc".split(' ').toSet()

private const val CodeAtom = "(?:[\\p{L}\\p{M}\\p{N}._$+@()\\[\\]\\-]|$Param)"
private val hostWithPort = "(?!\\d+(?:\\.\\d+)+[:#]|[^.\\s:#][^\\s:#]*\\.(?:" + siteEndings.joinToString("|") { end -> end.map { "[$it${it.uppercase()}]" }.joinToString("") } + ")[:#])"

private fun codeFile(drives: String): Regex {
    val names = plainNames.joinToString("|")
    return Regex(
        "^(?!\\S*://|\\$[A-Z_][A-Z0-9_]*[\\\\/])(?:" +
            "(?:\\.{1,2}[\\\\/]|~(?:/|\\\\(?!\\$\\d))|/(?:${rootFolders.joinToString("|")})/$drives)[^\\s`#?]+(?:$HashPosition)?|" +
            "(?:$CodeAtom+[\\\\/])+(?:$CodeAtom+\\.[A-Za-z0-9_\\-]+|$Dotfile|$names)(?:$Position|$HashPosition)?|" +
            "$hostWithPort(?:(?:[\\p{L}\\p{M}\\p{N}._$+()\\[\\]\\-]|$Param)+\\.[A-Za-z0-9_\\-]+|$Dotfile|$names)(?:$Position|$HashPosition))$",
    )
}

private val codeFileWithDrives by lazy { codeFile("|$DriveRoot") }
private val codeFileWithoutDrives by lazy { codeFile("") }

/** Whether inline code is the path of a file. [windowsDrivePaths] is what the host says it can open. */
fun isInlineCodeFileLink(code: String, windowsDrivePaths: Boolean? = null): Boolean {
    if (code.length > 1000 || '<' in code || '>' in code || code.none { it == '/' || it == '\\' || it == ':' || it == '#' }) return false
    val pattern = if (windowsDrivePaths == false) codeFileWithoutDrives else codeFileWithDrives
    val file = pattern.containsMatchIn(code) ||
        code.any { it.isWhitespace() } && codeFilePath(code) != null && (windowsDrivePaths != false || !isWindowsDrivePath(code))
    return file && parseFileLink(code) != null
}

private fun namesFile(name: String) = extension.containsMatchIn(name) || dotfile.matches(name)

private val homeFolder = Regex("^(?:Users|home)[\\\\/]")

private fun isSpacedFilePath(text: String): Boolean {
    val root = spacedRoot.find(text)?.value ?: return false
    val body = text.substring(root.length).replace(codePosition, "")
    if (!spacedBody.matches(body)) return false
    val space = body.indexOf(' ')
    if (space == -1) return false
    val folders = body.substring(0, space).split('/', '\\').dropLast(1)
    if (folders.any { it == "bin" || it == "sbin" }) return false
    val inFolder = body.substring(space).any { it == '/' || it == '\\' }
    if (root == "\\\\" && folders.size < (if (inFolder) 1 else 2)) return false
    // `/usr/local/bin/node server.js` is a command.
    if (!inFolder && root == "/" && !homeFolder.containsMatchIn(body)) return false
    if (body.last() == '/' || body.last() == '\\') return true
    val name = body.split('/', '\\').last()
    return namesFile(name) || name in plainNames
}

private fun isHostName(part: String, positioned: Boolean): Boolean {
    if (part.startsWith(".")) return false
    val name = part.lowercase()
    if (name == "localhost" || dottedNumber.matches(part)) return true
    val labels = name.split('.')
    return labels.size > 1 && (labels.last() in siteEndings || !positioned && labels.last() in countryEndings)
}

/** The path inline code names, or null when it is a command, a host or any other code. */
fun codeFilePath(code: String): String? {
    val text = code.trim()
    if (text.isEmpty() || text.any { it == '`' || it == '<' || it == '>' }) return null
    if (text.any { it.isWhitespace() } && !isSpacedFilePath(text)) return null
    if (escapedPrice.containsMatchIn(text)) return null
    val path = if (isWindowsAbsolutePath(text)) text else text.replace('\\', '/')
    val bare = path.replace(codePosition, "")
    val positioned = bare.length != path.length
    if (bare.any { it == '#' || it == '?' } || shellVariable.containsMatchIn(path)) return null
    if (!positioned && path.none { it == '/' || it == '\\' }) return null
    if (elided.containsMatchIn(bare) || rootOnly.matches(bare)) return null
    if (relativeStart.containsMatchIn(path) || path.startsWith("/") || isWindowsAbsolutePath(path)) return path
    if (bare.endsWith("/")) return null
    if (percentDecoded(bare).any { it in "&',!#%?" }) return null
    if (isHostName(bare.substringBefore('/'), positioned)) return null
    val name = bare.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
    if (version.containsMatchIn(name)) return null
    if (namesFile(name)) return path
    if (!positioned) return path.takeIf { name in plainNames }
    return path.takeIf { '/' !in bare || anyExtension.containsMatchIn(name) || name in plainNames }
}

private fun trimmedTarget(value: String): String {
    val text = value.trim(' ', '\t', '\r', '\n')
    return if (text.startsWith("<") && text.endsWith(">") && text.length > 1) text.substring(1, text.length - 1) else text
}

private fun splitHash(target: String): Pair<String, String> {
    val hash = target.indexOf('#')
    val path = (if (hash == -1) target else target.substring(0, hash)).substringBefore('?')
    return path to if (hash == -1) "" else target.substring(hash)
}

private val driveAlone = Regex("^[A-Za-z]:$")
private val barePercent = Regex("%(?![0-9A-Fa-f]{2})")

/** The path and hash of a `file:` address, still escaped. Another machine's name makes it a share. */
private fun fileUrl(href: String): Pair<String, String>? {
    if (!href.trim().startsWith("file:", ignoreCase = true)) return null
    val (address, hash) = splitHash(href.trim().substring(5))
    var host = ""
    var path = address
    if (address.startsWith("//")) {
        host = address.substring(2).substringBefore('/')
        path = address.substring(2 + host.length)
        if (driveAlone.matches(host)) {
            path = "/$host$path"
            host = ""
        }
    }
    if (!path.startsWith("/")) path = "/$path"
    if (host.isNotEmpty() && !host.equals("localhost", ignoreCase = true)) path = "\\\\$host" + path.replace('/', '\\')
    val quoted = path.replace(barePercent, "%25")
    return withoutDriveSlash(quoted) to hash
}

private val driveStart = Regex("^$DriveRoot")

private fun sandboxFile(href: String): FileSpot? {
    if (!href.startsWith("sandbox:", ignoreCase = true)) return null
    val (raw, hash) = splitHash(href.substring(8))
    val path = percentDecoded(raw)
    val fine = (path.startsWith("/") || driveStart.containsMatchIn(path)) && path.length > 1 && !isNetworkHostPath(path) && path.none { it == '\u0000' || it == '\t' || it == '\r' || it == '\n' }
    if (!fine) return null
    return fileSpot(withoutDriveSlash(path), percentDecoded(hash)).takeIf { !elided.containsMatchIn(it.path) }
}

private fun hasScheme(path: String): Boolean {
    if (isWindowsAbsolutePath(path)) return false
    val rest = scheme.find(path)?.groupValues?.get(2) ?: return false
    return rest.startsWith("//") || !positionOnly.matches(rest)
}

/** The file a link names, or null when it leads elsewhere. */
fun parseFileLink(href: String): FileSpot? {
    val target = trimmedTarget(href)
    if (target.isEmpty() || target.length > 4096 || target.startsWith("#") || target.startsWith("//")) return null
    sandboxFile(target)?.let { return it }
    val address = fileUrl(target)
    val (rawPath, rawHash) = address ?: splitHash(target)
    val path = withoutDriveSlash(percentDecoded(rawPath.trim(' ', '\t', '\r', '\n')).replace(invisibleStart, ""))
    val hash = percentDecoded(rawHash.trim(' ', '\t', '\r', '\n'))
    if (path.isEmpty() || hasScheme(path)) return null
    val spot = fileAt(path, hash, address != null)
    if (spot != null || path[0] == '/' || path[0] == '\\' || isWindowsAbsolutePath(path) || escapedPrice.containsMatchIn(path)) return spot
    return if ('\\' in path) fileAt(path.replace('\\', '/'), hash, false) else null
}

private fun fileAt(path: String, hash: String, known: Boolean): FileSpot? {
    val spot = fileSpot(path, hash)
    return spot.takeIf { !elided.containsMatchIn(spot.path) && (known || looksLikeFile(spot.path, path, spot.line != null)) }
}

private fun looksLikeFile(path: String, authored: String, positioned: Boolean): Boolean {
    if (isWindowsAbsolutePath(path) || relativeStart.containsMatchIn(path)) return true
    if (path.startsWith("/")) {
        if (rootPrefixes.any { authored.startsWith(it) } || positionSuffix.containsMatchIn(authored)) return true
        val name = authored.substringAfterLast('/')
        return positioned && name.isNotEmpty() || name in plainNames || namesFile(name.trimEnd())
    }
    return path in plainNames || dotfile.matches(path) || relativePath.matches(authored) || relativeName.matches(path)
}

/** Whether [label] is just the name or path of the file [href] leads to. */
fun isFileLinkLabel(label: String, href: String): Boolean {
    val file = parseFileLink(href) ?: return false
    val windows = isWindowsAbsolutePath(file.path)
    fun plain(path: String) = path.replace('\\', '/').removePrefix("./").trimEnd('/').let { if (windows) it.lowercase() else it }
    val whole = plain(file.path)
    fun fits(spot: FileSpot): Boolean {
        if (spot.line != null && spot.line != file.line || spot.column != null && spot.column != file.column || spot.endLine != null && spot.endLine != file.endLine) return false
        val path = plain(spot.path)
        return path.isEmpty() || whole == path || whole.endsWith("/$path")
    }
    val text = label.trim()
    val hash = text.lastIndexOf('#')
    if (hash != -1) {
        val spot = fileSpot(text.substring(0, hash), text.substring(hash))
        if (spot.line != null && spot.path.length == hash && fits(spot)) return true
    }
    return fits(fileSpot(text)) || text.isNotEmpty() && fits(fileSpot(label))
}

// Paths in prose

private const val ScriptMark = "(?=[\u3000-\u303F\uFF00-\uFFEF،؛؟۔])[\\p{P}\\p{S}]"
private val scriptMark = Regex(ScriptMark)
private const val CurlyQuotes = "“”‘’‚‛«»„‟‹›"
private const val PathPart = "[,;]|$ScriptMark"
internal val unfinishedDrivePath = Regex("(?:^|\\W)[A-Za-z]:(?:[\\\\/]\\S*)?$")

private fun pathFrom(root: String, next: String) = "$root(?:(?!(?:$PathPart)(?:$next))[^\\s<>\"'$CurlyQuotes`])+"
private fun barePath(path: String) = Regex("(^|[\\s(\\[\"'$CurlyQuotes]|$PathPart)($path)")
private val posixPath = pathFrom("/", "/")
private val barePosix by lazy { barePath(posixPath) }
private val barePosixOrDrive by lazy { barePath("$posixPath|" + pathFrom(DriveRoot, "/|$DriveRoot")) }

/** Where ASCII text runs into a mark of a script that uses its own, or -1. */
internal fun scriptPunctuationAfterAscii(text: String): Int {
    val at = text.indexOfFirst { it !in '!'..'~' }
    return if (at > 0 && scriptMark.matches(text[at].toString())) at else -1
}

/** The absolute paths of files in prose. */
fun absoluteFilePaths(text: String, windowsDrivePaths: Boolean? = null): List<IntRange> {
    if ('/' !in text && (windowsDrivePaths == false || '\\' !in text)) return emptyList()
    val pattern = if (windowsDrivePaths == false) barePosix else barePosixOrDrive
    return pattern.findAll(text).mapNotNull { found ->
        val candidate = found.groupValues[2]
        val cut = scriptPunctuationAfterAscii(candidate)
        val source = if (cut > 0) throughWideGroups(candidate, cut) else candidate
        val path = pathBeforeDash(source) ?: if (cut > 0 && source.length > cut) pathBeforeDash(candidate.substring(0, cut)) else null
        val start = found.range.first + found.groupValues[1].length
        path?.let { start until start + it.length }
    }.toList()
}

private val endingNext = Regex("^\\.[A-Za-z0-9_\\-]")

private fun throughWideGroups(candidate: String, cut: Int): String {
    var end = cut
    while (candidate.getOrNull(end) == '（') {
        var depth = 0
        var close = -1
        var at = end
        while (close == -1 && at < candidate.length) {
            when (candidate[at]) {
                '/', '\\' -> break
                '（' -> depth++
                '）' -> if (--depth == 0) close = at
            }
            at++
        }
        if (close == -1 || !endingNext.containsMatchIn(candidate.substring(close + 1))) break
        end = scriptMark.find(candidate, close + 1)?.range?.first ?: candidate.length
    }
    return candidate.substring(0, end)
}

private fun nameStart(path: String) = maxOf(path.lastIndexOf('/'), if (isWindowsDrivePath(path)) path.lastIndexOf('\\') else -1) + 1

private fun pathBeforeDash(source: String): String? {
    barePathIn(source)?.let { return it }
    val start = nameStart(source)
    val dashes = (start until source.length).filter { source[it] == '–' || source[it] == '—' }
    val tries = if (dashes.size > 8) listOf(dashes[0]) + dashes.takeLast(8) else dashes
    return tries.asReversed().firstNotNullOfOrNull { barePathIn(source.substring(0, it)) }
}

private fun barePathIn(source: String): String? {
    var round = source.count { it == '(' } - source.count { it == ')' }
    var square = source.count { it == '[' } - source.count { it == ']' }
    var end = source.length
    while (end > 0) {
        val c = source[end - 1]
        if (c == ')' && round < 0) round++ else if (c == ']' && square < 0) square++ else if (c !in ".,;!?:…" && !scriptMark.matches(c.toString())) break
        end--
    }
    val path = source.substring(0, end)
    if (path.endsWith("/") && source.startsWith("...", end)) return null
    val hash = hashSuffix.find(path)?.value
    val position = hash ?: positionSuffix.find(path)?.value
    if (!isWindowsDrivePath(path) && position == null && rootPrefixes.none { path.startsWith(it) }) return null
    val file = path.dropLast(position?.length ?: 0)
    val name = file.substring(nameStart(file))
    if (name.isEmpty() || position == null && !namesFile(name) && name !in plainNames || file.any { it == '?' || it == '#' }) return null
    val spot = parseFileLink(path)
    return if (spot == null || hash != null && spot.line == null) null else path
}

// Images

private val images = "apng avif bmp heic heif gif ico jfif jpeg jpg png svg tif tiff webp".split(' ').toSet()
private val videos = "avi m2t m2ts m4v mkv mov mp4 ogv webm".split(' ').toSet()
private val sounds = "mp3 wav ogg oga flac aac m4a opus aiff weba".split(' ').toSet()
private val documents = "pdf csv tsv doc docx xls xlsx ppt pptx".split(' ').toSet()

private fun nameIn(url: String) = pathName(percentDecoded(splitHash(url).first))

/** What an address shows by its extension, or null when that says nothing. */
fun markdownMediaKind(url: String): MdMediaKind? = when {
    url.startsWith("data:image/", true) -> MdMediaKind.Image
    url.startsWith("data:video/", true) -> MdMediaKind.Video
    else -> when (nameIn(url).substringAfterLast('.', "").lowercase()) {
        in images -> MdMediaKind.Image
        in videos -> MdMediaKind.Video
        in sounds -> MdMediaKind.Audio
        else -> null
    }
}

/** The name to link to when `![…](…)` embeds a file that is no picture, video or sound. */
internal fun fileEmbedLabel(url: String): String? {
    if (markdownMediaKind(url) != null || url.startsWith("data:", true) || url.startsWith("blob:", true)) return null
    if (url.startsWith("//") || webPage(url) != null) return nameIn(url).takeIf { it.substringAfterLast('.', "").lowercase() in documents }
    return parseFileLink(url)?.label()
}

/** Where an image comes from. Paths belong to the host and need a signed address first. */
sealed interface MdImageSource {
    data class Direct(val url: String) : MdImageSource
    data class HostFile(val path: String, val relative: Boolean) : MdImageSource
    data object Blocked : MdImageSource
}

private val webTarget = Regex("^https?:", RegexOption.IGNORE_CASE)
private val ownData = Regex("^(?:data|blob):", RegexOption.IGNORE_CASE)

fun classifyImage(source: String, workspace: String? = null): MdImageSource {
    val target = trimmedTarget(source)
    if (target.isEmpty() || target[0] == '#' || target[0] == '?') return MdImageSource.Blocked
    val web = if (target.startsWith("//")) "https:$target" else target.takeIf { webTarget.containsMatchIn(it) }
    // An address the loader cannot read has no host to ask about.
    if (web != null) return if (web.toHttpUrlOrNull() != null) MdImageSource.Direct(web) else MdImageSource.Blocked
    if (ownData.containsMatchIn(target)) return MdImageSource.Direct(target)
    fun hostFile(path: String) = if (isNetworkHostPath(path) && pathInside(path, workspace) == null) MdImageSource.Blocked else MdImageSource.HostFile(path, false)
    val path = imageHostPath(target)
    return when {
        path.isEmpty() -> MdImageSource.Blocked
        target.startsWith("file:", true) || path.startsWith("/") || isWindowsAbsolutePath(path) -> hostFile(path)
        scheme.containsMatchIn(path) || path.startsWith("~/") || path.startsWith("~\\") || workspace.isNullOrEmpty() -> MdImageSource.Blocked
        else -> MdImageSource.HostFile(joinWorkspace(workspace, path), true)
    }
}

/**
 * The web host [url] would be fetched from, when fetching it tells a stranger where this phone is, when
 * it read the text, and whatever the address carries. Null for what is inside its own address, on one of
 * [own] or on the phone itself, and for the stores where a code host keeps the pictures of its pull
 * requests and issues.
 */
fun strangerHost(url: String, own: Collection<String> = emptyList()): String? {
    val page = url.toHttpUrlOrNull() ?: return null
    val host = page.host
    return when {
        own.any { it.equals(host, ignoreCase = true) } || loopbackAddress(url) != null -> null
        host == "githubusercontent.com" || host.endsWith(".githubusercontent.com") -> null
        host == "github.com" && page.encodedPath.startsWith("/user-attachments/") -> null
        else -> host
    }
}

private fun joinWorkspace(workspace: String, path: String) =
    if (isWindowsAbsolutePath(workspace)) workspace.trimEnd('/', '\\') + "\\" + path.replace('/', '\\').trimStart('\\') else workspace.trimEnd('/') + "/" + path.trimStart('/')

private fun imageHostPath(target: String): String = withoutDriveSlash(percentDecoded(fileUrl(target)?.first ?: splitHash(target).first))

/** The name under which a message's `mediaSizes` keep the size of an image. */
fun imageSizeKey(source: String): String = trimmedTarget(source).let { if (it.startsWith("data:", true)) it else imageHostPath(it) }

// Names in prose

/** Finds `$name` for the given skills. */
fun skillMentions(names: Collection<String>): Regex? {
    val known = names.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
    if (known.isEmpty()) return null
    return Regex("(?<![A-Za-z0-9_\\-])(?<!\\p{Sc})\\p{Sc}(?:${known.joinToString("|", transform = Regex::escape)})(?![A-Za-z0-9_\\-])")
}

/** Finds the given model references. */
fun modelMentions(sources: Collection<String>): Regex? {
    val known = sources.filter { it.isNotEmpty() }.distinct().sortedByDescending { it.length }
    if (known.isEmpty()) return null
    return Regex("(?<![^\\s,(\\[\"'\\u200E\\u200F])(?:${known.joinToString("|", transform = Regex::escape)})(?=$|[\\s,\"']|[.;:!?)\\]]+(?=$|[\\s,\"']))")
}

fun mentions(skills: Collection<String>, models: Collection<String>): Regex? {
    val patterns = listOfNotNull(skillMentions(skills), modelMentions(models))
    return if (patterns.isEmpty()) null else Regex(patterns.joinToString("|") { "(?:${it.pattern})" })
}
