package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.PlaylistTypes
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import kotlinx.serialization.Serializable

@Serializable
data class FolderEntry(val path: String, val kind: String, val ignored: Boolean? = null) {
    val folder: Boolean get() = kind == "directory"
    val name: String get() = path.trimEnd('/').substringAfterLast('/')
}

@Serializable
data class FolderListing(@Serializable(FoldersOnce::class) val entries: List<FolderEntry> = emptyList(), val truncated: Boolean = false)

@Serializable
data class FileText(val relativePath: String, val contents: String, val byteLength: Long = 0, val truncated: Boolean = false, val exists: Boolean? = null)

@Serializable
data class PathInfo(val kind: String, val byteLength: Long? = null, val mimeType: String? = null)

@Serializable
data class PathInfos(val entries: List<PathInfo?> = emptyList())

/** Names in the order people expect: folders first, and `file2` before `file10`. */
object EntryOrder : Comparator<FolderEntry> {
    override fun compare(a: FolderEntry, b: FolderEntry): Int = if (a.folder != b.folder) (if (a.folder) -1 else 1) else natural(a.name, b.name)

    fun natural(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val left = a.substring(i).takeWhile { it.isDigit() }
                val right = b.substring(j).takeWhile { it.isDigit() }
                val x = left.trimStart('0')
                val y = right.trimStart('0')
                val order = if (x.length != y.length) x.length - y.length else x.compareTo(y)
                if (order != 0) return order
                i += left.length
                j += right.length
            } else {
                val order = a[i].lowercaseChar().compareTo(b[j].lowercaseChar())
                if (order != 0) return order
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}

class TreeRow(val entry: FolderEntry, val depth: Int, val open: Boolean)

/** The rows of a tree whose folders were read one by one. The top folder is named by an empty path. */
fun treeRows(listings: Map<String, List<FolderEntry>>, open: Set<String>): List<TreeRow> {
    val out = ArrayList<TreeRow>()
    fun add(folder: String, depth: Int) {
        for (entry in listings[folder].orEmpty().sortedWith(EntryOrder)) {
            val isOpen = entry.folder && entry.path in open
            out += TreeRow(entry, depth, isOpen)
            if (isOpen && depth < 64) add(entry.path, depth + 1)
        }
    }
    add("", 0)
    return out
}

/** Search results inside the folders that hold them. */
fun foundRows(found: List<FolderEntry>): List<TreeRow> {
    val all = LinkedHashMap<String, FolderEntry>()
    for (entry in found) {
        val parts = entry.path.split('/').filter { it.isNotEmpty() }
        for (count in 1 until parts.size) parts.take(count).joinToString("/").let { all.putIfAbsent(it, FolderEntry(it, "directory")) }
        all[entry.path] = entry
    }
    val listings = all.values.groupBy { it.path.substringBeforeLast('/', "") }
    return treeRows(listings, all.keys)
}

fun joinPath(folder: String, path: String): String = when {
    path.startsWith("/") || Regex("^[A-Za-z]:[\\\\/]").containsMatchIn(path) -> path
    else -> folder.trimEnd('/') + "/" + path.removePrefix("./")
}

/** Where a link inside a document leads, seen from the document's folder. Null when it leaves the machine. */
fun linkedPath(documentPath: String, link: String): String? {
    if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(link) || link.startsWith("//") || link.startsWith("#")) return null
    val written = link.substringBefore('#').substringBefore('?')
    // A name may hold a percent sign that stands for itself.
    val clean = try { java.net.URLDecoder.decode(written.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { written }
    if (clean.isEmpty()) return null
    if (clean.startsWith("/")) return clean
    val parts = documentPath.split('/').dropLast(1).toMutableList()
    for (part in clean.split('/')) when (part) {
        "", "." -> Unit
        ".." -> if (parts.isEmpty()) return null else parts.removeAt(parts.lastIndex)
        else -> parts += part
    }
    return parts.joinToString("/")
}

enum class Preview { Text, Markdown, Table, Image, Svg, Video, Audio, Html, Pdf, Epub, Zip, Other }

private val previews: Map<String, Preview> = buildMap {
    fun use(names: String, kind: Preview) = names.split(' ').forEach { put(it, kind) }
    use("md mdx markdown mdown mkd", Preview.Markdown); use("csv tsv", Preview.Table); use("svg", Preview.Svg)
    use("png jpg jpeg gif webp avif bmp heic heif ico icns tif tiff jfif", Preview.Image)
    use("mp4 m4v mov webm mkv ogv 3gp avi", Preview.Video); use("mp3 m4a aac wav flac ogg oga opus weba aiff aif", Preview.Audio)
    use("html htm", Preview.Html); use("pdf", Preview.Pdf); use("epub", Preview.Epub); use("zip", Preview.Zip)
    use("jar tar gz tgz bz2 xz 7z rar dmg sqlite sqlite3 db docx xlsx pptx odt ods odp woff woff2 ttf otf eot exe dll so dylib wasm bin class o a pyc", Preview.Other)
}

/** How a file is best looked at. A type that says nothing leaves it to the name. */
fun previewOf(name: String, mimeType: String? = null): Preview {
    val mime = mimeType?.substringBefore(';')?.trim()?.lowercase().orEmpty()
    val byName = previews[name.substringAfterLast('/').substringAfterLast('.', "").lowercase()]
    return when {
        mime.isEmpty() || mime == "text/plain" || mime == "application/octet-stream" || mime == "binary/octet-stream" -> byName ?: Preview.Text
        mime == "image/svg+xml" -> Preview.Svg
        mime == "text/csv" || mime == "text/tab-separated-values" || mime == "application/csv" -> Preview.Table
        mime == "application/vnd.ms-excel" && byName == Preview.Table -> Preview.Table
        mime == "text/markdown" || mime == "text/x-markdown" -> Preview.Markdown
        mime == "text/html" -> Preview.Html
        mime == "application/pdf" -> Preview.Pdf
        mime == "application/epub+zip" -> Preview.Epub
        mime == "application/zip" || mime == "application/x-zip-compressed" -> Preview.Zip
        mime.startsWith("image/") -> Preview.Image
        mime.startsWith("video/") && byName != Preview.Text && !name.endsWith(".ts") && !name.endsWith(".mts") -> Preview.Video
        mime.startsWith("audio/") && mime !in PlaylistTypes && !name.endsWith("go.mod") -> Preview.Audio
        else -> byName ?: Preview.Text
    }
}

class Table(val rows: List<List<String>>, val truncated: Boolean)

/** The beginning of a comma, semicolon or tab separated file. */
fun parseTable(text: String, tabs: Boolean = false, maxRows: Int = 100, maxColumns: Int = 30, maxCell: Int = 2_000): Table {
    var at = if (text.startsWith('\ufeff')) 1 else 0
    while (at < text.length && (text[at] == '\r' || text[at] == '\n')) at++
    var separator = if (tabs) '\t' else ','
    if (!tabs) {
        val named = Regex("^\"?sep=(.)\"?\\r?\\n", RegexOption.IGNORE_CASE).find(text.substring(at, minOf(text.length, at + 16)))
        if (named != null) {
            separator = named.groupValues[1][0]
            at += named.value.length
        } else {
            separator = separatorOf(text, at)
        }
    }
    val rows = ArrayList<List<String>>()
    var row = ArrayList<String>()
    val cell = StringBuilder()
    var quoted = false
    var started = false
    var truncated = false
    fun endCell() {
        if (cell.length > maxCell) {
            cell.setLength(if (cell[maxCell - 1].isHighSurrogate()) maxCell - 1 else maxCell)
            truncated = true
        }
        if (row.size < maxColumns) row += cell.toString() else truncated = true
        cell.setLength(0)
        started = false
    }
    while (at < text.length) {
        val char = text[at]
        when {
            char == '"' && quoted && text.getOrNull(at + 1) == '"' -> { cell.append('"'); at++ }
            char == '"' && (quoted || !started) -> { quoted = !quoted; started = true }
            !quoted && char == separator -> endCell()
            !quoted && (char == '\n' || char == '\r') -> {
                endCell()
                rows += row
                row = ArrayList()
                if (char == '\r' && text.getOrNull(at + 1) == '\n') at++
                if (rows.size == maxRows) return Table(rows, truncated || at < text.length - 1)
            }
            else -> { started = true; if (cell.length <= maxCell) cell.append(char) }
        }
        at++
    }
    if (cell.isNotEmpty() || row.isNotEmpty() || started) {
        endCell()
        rows += row
    }
    return Table(rows, truncated || quoted)
}

/** A semicolon wins when the first lines agree on it and not on the comma. */
private fun separatorOf(text: String, from: Int): Char {
    val counts = ArrayList<Pair<Int, Int>>()
    var commas = 0
    var semicolons = 0
    var quoted = false
    var content = false
    var at = from
    while (at < text.length && counts.size < 20) {
        when (val char = text[at]) {
            '"' -> { quoted = !quoted; content = true }
            '\n' -> if (!quoted) { if (content) counts += commas to semicolons; commas = 0; semicolons = 0; content = false }
            '\r' -> Unit
            else -> { content = true; if (!quoted) { if (char == ',') commas++; if (char == ';') semicolons++ } }
        }
        at++
    }
    if (content) counts += commas to semicolons
    val (firstCommas, firstSemicolons) = counts.firstOrNull() ?: return ','
    if (firstSemicolons == 0) return ','
    val semicolonsAgree = counts.all { it.second == firstSemicolons }
    val commasAgree = firstCommas > 0 && counts.all { it.first == firstCommas }
    return if (semicolonsAgree && !commasAgree) ';' else if (!semicolonsAgree && firstCommas == 0) ';' else ','
}

private val commonHangul = "가각간갈감갑값강갖같개객거건걷걸검것게겠겨격견결경계고곧골곳공과관광교구국군굴권귀규균그극근글금급기긴길김까깨께꼭꾸끝나낙난날남납낮내너널넘네년념노녹논놀높누눈뉴느는늘능니다단달담답당대더덕던데도독돈돌동되된될두둘뒤드득든들듣듯등디따딸땅때떠또뜻라락란람랑래량러런럴럼레력련렬령로록론료루류률르른를름리린림립마막만많말맛망맞매맨머먹멀메면명몇모목몸못무문물므미민밀및바박밖반받발밤밥방배백버번벌범법변별병보복본볼봄부북분불비빈빌빛빠사산살삼상새색생서석선설섬성세센셀소속손송수술숨쉬스습승시식신실심십싶쓰쓴씨아악안앉않알았앞애액야약양어억언얼엄업없었에여역연열영옆예오온올와완왕외왼요용우운울움웃원월위유육은을음응의이익인일임입있자작잔잘장재저적전절점접정제조족존종좋좌주죽준중즈즉즐증지직진질집짓짜쪽차착찬찾채책처천철첫청체초총최추축출충취치친칠침카커코크큰클키타탁태터테토통투트특파판팔패퍼펴편평포표품프피필하학한할함합항해했행향허험현형호혼홍화확환활황회획횟효후훈휴흐흥희히힘".toHashSet()

/** Reads text that is not UTF-8. Old Chinese and Korean files use the same bytes for different words. */
fun decodeText(bytes: ByteArray): String? {
    fun strict(name: String): String? = runCatching {
        Charset.forName(name).newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
    }.getOrNull()
    if (bytes.size >= 2) {
        val first = bytes[0].toInt() and 0xff
        val second = bytes[1].toInt() and 0xff
        if (first == 0xff && second == 0xfe) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16LE)
        if (first == 0xfe && second == 0xff) return String(bytes, 2, bytes.size - 2, Charsets.UTF_16BE)
    }
    if (bytes.any { it.toInt() == 0 }) return null
    strict("UTF-8")?.let { return it.removePrefix("\ufeff") }
    strict("EUC-KR")?.let { text ->
        val hangul = text.count { it in commonHangul }
        if (hangul > 1 && hangul > text.count { it in '\u4e00'..'\u9fff' }) return text
    }
    return strict("GB18030") ?: String(bytes, Charset.forName("windows-1252"))
}

/** A whole file, in the shape the code surface shows. */
fun sourceFile(path: String, text: String): DiffFile {
    val lines = text.removeSuffix("\n").split('\n').mapIndexed { index, line -> DiffLine(Change.Context, index + 1, index + 1, index + 1, index + 1, line.removeSuffix("\r")) }
    return DiffFile(path, null, FileChange.Modified, lines, listOf(DiffHunk("", null, 0, lines.size)), IntArray(lines.size) { -1 }, 0, 0)
}
