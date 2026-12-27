package dev.mako.vita.protocol

/** A paragraph cut where an image or a formula has a line to itself. */
internal sealed interface MarkdownPiece {
    class Words(val spans: List<MdSpan>) : MarkdownPiece
    class Image(val url: String, val alt: String, val link: String?) : MarkdownPiece
    class Formula(val tex: String) : MarkdownPiece
}

private val lineBreaks = Regex("[\r\n]")

/**
 * The words of one paragraph, heading or cell. Emphasis and links pair up as CommonMark specifies.
 *
 * While the text is [live], marks at its end that wait for their partner count as if it had come.
 */
internal class MarkdownInline(
    private val text: String,
    private val options: MdOptions,
    private val definitions: MarkdownDefinitions,
    private val live: Boolean = false,
) {
    private enum class Kind { Text, Code, Soft, Hard, Image, Math, Note, Mark }

    private class Node(val kind: Kind, var text: String, val from: Int = 0, val to: Int = 0) {
        var bold = false
        var italic = false
        var strike = false
        var link: String? = null
        var url: String? = null
        var display = false

        // Only for marks.
        var count = 0
        var opens = false
        var closes = false
    }

    private class Bracket(val node: Int, val at: Int, val image: Boolean) {
        var active = true
    }

    private val nodes = ArrayList<Node>()
    private val plain = StringBuilder()
    private var plainFrom = 0
    private val marks = ArrayList<Int>()
    private val brackets = ArrayList<Bracket>()
    private val anchors = ArrayList<Pair<Int, String?>>()
    private val ownTags = ArrayList<String>()
    private val lastHalf = HashMap<String, Int>()

    /** Tags on their own lay out what stands around them, so none of them is a word. */
    private val onlyTags by lazy(LazyThreadSafetyMode.NONE) { htmlTag.replace(text, "").isBlank() }

    /** Names used here that nobody has defined. */
    val unknown = LinkedHashSet<String>()
    private var summary = -1
    private var reading = false
    private var rubyFallback = false
    private var cut = false

    init {
        scan()
        flush()
        if (live) {
            completeBrackets()
            waitForEnd()
        }
        pair(0)
        if (live) completeMarks()
    }

    val spans: List<MdSpan> by lazy(LazyThreadSafetyMode.NONE) { spans(nodes) }

    private fun flush() {
        if (plain.isEmpty()) return
        nodes += Node(Kind.Text, plain.toString(), plainFrom)
        plain.setLength(0)
    }

    private fun put(node: Node) {
        flush()
        nodes += node
    }

    private fun scan() {
        var at = 0
        while (at < text.length && !cut) {
            if (plain.isEmpty()) plainFrom = at
            val c = text[at]
            at = when (c) {
                '\\' -> escape(at)
                '`' -> code(at)
                '*', '_', '~' -> mark(at)
                '[' -> open(at, image = false)
                '!' -> if (text.getOrNull(at + 1) == '[') open(at, image = true) else literal(at, 1)
                ']' -> close(at)
                '<' -> angle(at)
                '&' -> entity(at)
                '$' -> if (options.math) dollar(at) else literal(at, 1)
                '\n' -> lineEnd(at)
                'h', 'H', 'w', 'W' -> address(at)
                '@' -> mail(at)
                else -> {
                    var end = at + 1
                    while (end < text.length && text[end] !in Special) end++
                    literal(at, end - at)
                }
            }
        }
        while (plain.endsWith(' ')) plain.setLength(plain.length - 1)
    }

    private fun literal(at: Int, count: Int): Int {
        plain.append(text, at, at + count)
        return at + count
    }

    /** Leaves out the rest of an unfinished text. */
    private fun hold(): Int {
        cut = true
        return text.length
    }

    private fun escape(at: Int): Int {
        val next = text.getOrNull(at + 1) ?: return if (live) hold() else literal(at, 1)
        if (next == '\n') {
            put(Node(Kind.Hard, "\n"))
            return skipIndent(at + 2)
        }
        if (options.math && (next == '(' || next == '[')) {
            val end = texEnd(at, if (next == '(') ')' else ']')
            if (end != -1) {
                put(Node(Kind.Math, text.substring(at + 2, end).trim(), at, end + 2).also { it.display = next == '[' })
                return end + 2
            }
            if (live && next == '(' && '`' !in text.substring(at)) return hold()
        }
        if (!isPunctuation(next)) return literal(at, 1)
        // Every backslash in `C:\me\.config` parts folders.
        val word = plain.substring(plain.indexOfLast { it.isWhitespace() } + 1)
        if (unfinishedDrivePath.containsMatchIn(word)) return literal(at, 2)
        plain.append(next)
        return at + 2
    }

    private fun texEnd(at: Int, close: Char): Int {
        var from = at + 2
        while (from < text.length - 1) {
            if (text[from] == '`') return -1
            if (text[from] == '\\') {
                if (text[from + 1] == close) {
                    // `\[1\]` cites a source.
                    val cites = close == ']' && text.substring(at + 2, from).all { it.isDigit() || it == ' ' || it == ',' || it == '\n' }
                    return if (cites || from == at + 2) -1 else from
                }
                from++
            }
            from++
        }
        return -1
    }

    /** Whether `$` opens a formula here follows the reference: prices, variables and skill names stay words. */
    private fun dollar(at: Int): Int {
        var size = 1
        while (text.getOrNull(at + size) == '$') size++
        val next = text.getOrNull(at + size)
        val end = if (next == null || next == '\n' || size > 2) -1 else dollarEnd(at, size)
        if (end == -1) {
            if (live && size == 2 && next != null && next != '\n' && text.indexOf("$$", at + 2) == -1 && '`' !in text.substring(at)) return hold()
            return literal(at, size)
        }
        put(Node(Kind.Math, text.substring(at + size, end).trim(), at, end + size).also { it.display = size == 2 })
        return end + size
    }

    private fun dollarEnd(at: Int, size: Int): Int {
        val first = text[at + size]
        val spaced = first == ' ' || first == '\t' || first == ','
        if (size == 1 && spaced) return -1
        var depth = 0
        var target = 0
        var labelEnd = false
        var here = at + size
        while (here < text.length) {
            val c = text[here]
            if (c == '`' || c == '\n' && size == 1) return -1
            if (c == '\\' && here + 1 < text.length) {
                labelEnd = false
                here += 2
                continue
            }
            if (c == '/' && text[here - 1] == '/' && text[here - 2] == ':') return -1
            if (c == '$') {
                var run = 1
                while (text.getOrNull(here + run) == '$') run++
                if (run != size) {
                    here += run
                    continue
                }
                val last = text[here - 1]
                val after = text.getOrNull(here + size)
                if (last == '\n' || after != null && after in '0'..'9') return -1
                if (last == ',' && !spaced && after != null && !after.isWhitespace() && after !in ".,;:)]}") return -1
                val spacedEnd = last == ' ' || last == '\t' || last == ',' && spaced
                if (spaced != spacedEnd || target > 0) return -1
                if (depth > 0 && brackets.none { it.active } && opensLabel(here + size, depth)) return -1
                return here
            }
            if (size == 1) {
                if (c == '(' && labelEnd) {
                    if (depth == 0) return -1
                    depth--
                    target++
                } else {
                    if (labelEnd && depth > 0) depth--
                    if (c == '[') depth++
                    if (target > 0 && c == '(') target++
                    if (target > 0 && c == ')') target--
                }
                labelEnd = c == ']'
            }
            here++
        }
        return -1
    }

    /** Whether a bracket that opened between two dollars is the start of a link after them. */
    private fun opensLabel(from: Int, open: Int): Boolean {
        var depth = open
        var inFormula = 0
        var at = from
        while (at < text.length) {
            when (text[at]) {
                '\\' -> at++
                '$' -> if (depth > open) inFormula = depth - open
                '[' -> depth++
                ']' -> {
                    depth--
                    if (depth == 0 || depth == inFormula) {
                        if (text.getOrNull(at + 1) == '(') return true
                        if (depth == 0) return false
                    }
                }
            }
            at++
        }
        return false
    }

    private fun code(at: Int): Int {
        var run = 1
        while (text.getOrNull(at + run) == '`') run++
        var end = at + run
        while (end < text.length) {
            if (text[end] != '`') {
                end++
                continue
            }
            val start = end
            while (end < text.length && text[end] == '`') end++
            if (end - start == run) {
                putCode(text.substring(at + run, start), finished = true)
                return end
            }
        }
        if (!live) return literal(at, run)
        val rest = text.substring(at + run).trimEnd('`')
        if (rest.isNotBlank()) putCode(rest, finished = false)
        return hold()
    }

    private fun putCode(raw: String, finished: Boolean) {
        var code = raw.replace('\n', ' ')
        if (code.length > 2 && code.startsWith(' ') && code.endsWith(' ') && code.isNotBlank()) code = code.substring(1, code.length - 1)
        val node = Node(Kind.Code, code)
        if (finished && options.files && isInlineCodeFileLink(code, options.windowsDrivePaths)) node.link = code.trim()
        put(node)
    }

    private fun mark(at: Int): Int {
        val c = text[at]
        var run = 1
        while (text.getOrNull(at + run) == c) run++
        if (c == '~' && (run > 2 || run == 1 && !options.singleTilde)) return literal(at, run)
        val before = if (at == 0) ' ' else text[at - 1]
        val after = text.getOrNull(at + run) ?: ' '
        val beforeCode = if (at == 0) ' '.code else text.codePointBefore(at)
        val afterCode = if (at + run < text.length) text.codePointAt(at + run) else ' '.code
        // Chinese, Japanese and Korean put no spaces around marks, so their letters part words too.
        val left = !after.isWhitespace() && (!isPunctuation(afterCode) || before.isWhitespace() || isPunctuation(beforeCode) || isCjk(beforeCode))
        val right = !before.isWhitespace() && (!isPunctuation(beforeCode) || after.isWhitespace() || isPunctuation(afterCode) || isCjk(afterCode))
        val node = Node(Kind.Mark, text.substring(at, at + run), at, at + run)
        node.count = run
        node.opens = if (c == '_') left && (!right || isPunctuation(beforeCode)) else left
        node.closes = if (c == '_') right && (!left || isPunctuation(afterCode)) else right
        put(node)
        marks += nodes.size - 1
        return at + run
    }

    private fun lineEnd(at: Int): Int {
        val hard = options.keepBreaks || plain.endsWith("  ")
        while (plain.endsWith(' ') || plain.endsWith('\t')) plain.setLength(plain.length - 1)
        put(Node(if (hard) Kind.Hard else Kind.Soft, if (hard) "\n" else " "))
        return if (options.keepBreaks) at + 1 else skipIndent(at + 1)
    }

    private fun skipIndent(from: Int): Int {
        var at = from
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        return at
    }

    // Links

    private fun open(at: Int, image: Boolean): Int {
        if (!image && text.getOrNull(at + 1) == '^') {
            val end = text.indexOf(']', at)
            if (end > at + 2 && text.substring(at + 2, end).none { it.isWhitespace() || it == '[' }) {
                val label = text.substring(at + 2, end)
                if (definitions.note(label)) {
                    put(Node(Kind.Note, label))
                    return end + 1
                }
                unknown += "^" + MarkdownDefinitions.key(label)
            }
        }
        val length = if (image) 2 else 1
        put(Node(Kind.Text, text.substring(at, at + length), at, at + length))
        brackets += Bracket(nodes.size - 1, at + length, image)
        return at + length
    }

    private fun close(at: Int): Int {
        val bracket = brackets.removeLastOrNull() ?: return literal(at, 1)
        if (!bracket.active) return literal(at, 1)
        val label = text.substring(bracket.at, at)
        var end = -1
        var url: String? = null
        if (text.getOrNull(at + 1) == '(') {
            val target = target(text, at + 2)
            if (target != null) {
                url = target.url
                end = target.end
            } else if (live && unfinishedTarget(at + 2)) {
                // The words of a link are there before its target.
                if (bracket.image) {
                    flush()
                    while (nodes.size > bracket.node) nodes.removeAt(nodes.size - 1)
                    marks.removeAll { it >= nodes.size }
                } else {
                    link(bracket, "", at)
                }
                return hold()
            }
        }
        if (url == null) {
            var name = label
            end = at + 1
            if (text.getOrNull(at + 1) == '[') {
                val close = text.indexOf(']', at + 2)
                if (close != -1 && '[' !in text.substring(at + 2, close)) {
                    if (close > at + 2) name = text.substring(at + 2, close)
                    end = close + 1
                }
            }
            if (name.isNotBlank() && name.length < 1000) {
                url = definitions.target(name)?.url
                if (url == null) unknown += MarkdownDefinitions.key(name)
            }
            if (url == null) {
                if (live && at == text.length - 1 && !bracket.image && nodes[bracket.node].text == "[" && label.isNotBlank() && !label.startsWith("^")) {
                    nodes[bracket.node].text = ""
                    return hold()
                }
                return literal(at, 1)
            }
        }
        if (bracket.image) image(bracket, url, at) else link(bracket, url, at)
        return end
    }

    /** Whether the target that starts at [from] could still become whole. */
    private fun unfinishedTarget(from: Int): Boolean {
        val rest = text.substring(from)
        if (rest.length > 2000 || "\n\n" in rest) return false
        val bare = rest.trimStart()
        if (bare.startsWith("<")) return '>' !in bare || target(text + ")", from) != null || target("$text\")", from) != null
        val url = bare.takeWhile { !it.isWhitespace() }
        if (url.length == bare.length) return true
        val title = bare.substring(url.length).trimStart()
        return title.isEmpty() || title[0] == '"' || title[0] == '\'' || title[0] == '('
    }

    private fun link(bracket: Bracket, url: String, at: Int) {
        flush()
        pair(marks.indexOfFirst { it > bracket.node }.let { if (it == -1) marks.size else it })
        nodes[bracket.node].text = ""
        val inside = nodes.subList(bracket.node + 1, nodes.size)
        if ('$' in url || "%24" in url) literalLabel(inside, url)
        for (node in inside) node.link = url
        if (inside.none { it.text.isNotEmpty() }) nodes += Node(Kind.Text, url, bracket.at, at).also { it.link = url }
        // A link holds no other link.
        for (other in brackets) if (!other.image) other.active = false
    }

    /** `$org-$repo.ts` names the file it links to and is no formula. */
    private fun literalLabel(inside: MutableList<Node>, url: String) {
        if (inside.none { it.kind == Kind.Math } || inside.any { it.kind == Kind.Math && text[it.from] != '$' || it.kind != Kind.Math && it.kind != Kind.Text }) return
        val label = inside.joinToString("") { if (it.kind == Kind.Math) decodeMarkdown(text.substring(it.from, it.to)) else it.text }
        if (!isFileLinkLabel(label, url)) return
        val from = inside[0].from
        inside.clear()
        inside += Node(Kind.Text, label, from)
    }

    private fun image(bracket: Bracket, url: String, at: Int) {
        flush()
        val alt = nodes.subList(bracket.node + 1, nodes.size).joinToString("") { if (it.kind == Kind.Mark) "" else if (it.kind == Kind.Note) "[^${it.text}]" else it.text }
        while (nodes.size > bracket.node) nodes.removeAt(nodes.size - 1)
        marks.removeAll { it >= nodes.size }
        addImage(url, alt, bracket.at, at)
    }

    private fun addImage(url: String, alt: String, from: Int, to: Int) {
        val file = fileEmbedLabel(url)
        put(if (file != null) Node(Kind.Text, file, from, to).also { it.link = url } else Node(Kind.Image, alt, from, to).also { it.url = url })
    }

    // Addresses

    private fun address(at: Int): Int {
        if (at > 0 && (text[at - 1].isLetterOrDigit() || text[at - 1] == '/')) return literal(at, 1)
        val www = text.startsWith("www.", at, ignoreCase = true)
        if (!www && !text.startsWith("http://", at, ignoreCase = true) && !text.startsWith("https://", at, ignoreCase = true)) return literal(at, 1)
        var end = at
        while (end < text.length && !text[end].isWhitespace() && text[end] != '<' && text[end] != '`') end++
        val cut = scriptPunctuationAfterAscii(text.substring(at, end))
        if (cut > 0) end = at + cut
        end = trimAddress(at, end)
        val host = text.indexOf("//", at).let { if (www || it == -1 || it >= end) at else it + 2 }
        if (end <= host || www && text.indexOf('.', at + 4).let { it == -1 || it >= end }) return literal(at, 1)
        val url = text.substring(at, end)
        put(Node(Kind.Text, url, at, end).also { it.link = if (www) "http://$url" else url })
        return end
    }

    private fun trimAddress(from: Int, to: Int): Int {
        var end = to
        while (end > from) {
            val c = text[end - 1]
            when {
                c in "?!.,:*_~'\"" -> end--
                c == ')' && count(')', from, end) > count('(', from, end) -> end--
                c == ']' && count(']', from, end) > count('[', from, end) -> end--
                c == ';' -> {
                    val start = text.lastIndexOf('&', end - 1)
                    if (start < from || !text.substring(start + 1, end - 1).all { it.isLetterOrDigit() }) return end
                    end = start
                }
                else -> return end
            }
        }
        return end
    }

    private fun count(c: Char, from: Int, to: Int): Int = (from until to).count { text[it] == c }

    private fun mail(at: Int): Int {
        val name = mailName.find(plain)?.value
        val domain = mailDomain.matchAt(text, at + 1)?.value?.trimEnd('.', '-', '_')
        if (name == null || domain == null || '.' !in domain) return literal(at, 1)
        plain.setLength(plain.length - name.length)
        val address = "$name@$domain"
        put(Node(Kind.Text, address, at - name.length).also { it.link = "mailto:$address" })
        return at + 1 + domain.length
    }

    // HTML

    private fun angle(at: Int): Int {
        autolink.matchAt(text, at)?.let {
            val url = it.groupValues[1]
            put(Node(Kind.Text, url, at, it.range.last + 1).also { node -> node.link = url })
            return it.range.last + 1
        }
        mailLink.matchAt(text, at)?.let {
            put(Node(Kind.Text, it.groupValues[1], at, it.range.last + 1).also { node -> node.link = "mailto:" + it.groupValues[1] })
            return it.range.last + 1
        }
        if (!options.html) return literal(at, 1)
        if (text.startsWith("<!--", at)) {
            val end = text.indexOf("-->", at + 4)
            return if (end != -1) end + 3 else if (live) hold() else literal(at, 1)
        }
        val tag = htmlTag.matchAt(text, at)
        if (tag == null) {
            val rest = text.length - at
            val next = text.getOrNull(at + 1)
            val unfinished = live && rest < 600 && text.indexOf('>', at) == -1 && (next == null || next.isLetter() || next == '/' || next == '!')
            return if (unfinished && isHtmlName(text.substring(at + 1).trimStart('/').takeWhile { it.isLetterOrDigit() }, prefix = true)) hold() else literal(at, 1)
        }
        val name = tag.groupValues[2]
        val closes = tag.groupValues[1] == "/"
        val end = tag.range.last + 1
        // `List<String>` is code someone forgot to mark.
        val lower = name.lowercase()
        val isTag = when {
            '-' in name -> isPaired(lower, closes, end)
            !isHtmlName(name, prefix = false) -> false
            isFillIn(name, tag.value) -> isPaired(lower, closes, end) || onlyTags
            else -> ownTags.add(lower)
        }
        if (!isTag) return literal(at, 1)
        html(lower, closes, tag.value, end)
        return end
    }

    /** A name with a hyphen can be anybody's own tag. Without its other half it is a placeholder such as `<branch-name>` or `<source>`. */
    private fun isPaired(name: String, closes: Boolean, after: Int): Boolean =
        if (closes) ownTags.remove(name) else lastHalf.getOrPut(name) { text.lastIndexOf("</$name>", ignoreCase = true) } >= after && ownTags.add(name)

    private fun html(name: String, closes: Boolean, tag: String, after: Int) {
        when (name) {
            "br" -> {
                while (plain.endsWith(' ')) plain.setLength(plain.length - 1)
                put(Node(Kind.Hard, "\n"))
            }
            "img" -> htmlAttribute(tag, "src")?.takeIf { it.isNotEmpty() }?.let { addImage(it.replace(lineBreaks, ""), htmlAttribute(tag, "alt").orEmpty(), after - tag.length, after) }
            "a" -> if (!closes) {
                flush()
                val href = htmlAttribute(tag, "href")?.trim()
                anchors += nodes.size to href?.takeIf { it.startsWith("http:", true) || it.startsWith("https:", true) || it.startsWith("mailto:", true) }
            } else {
                flush()
                val (from, href) = anchors.removeLastOrNull() ?: return
                if (href != null) for (index in from until nodes.size) nodes[index].link = href.replace(lineBreaks, "")
            }
            "summary" -> {
                flush()
                if (!closes) summary = nodes.size else if (summary != -1) {
                    for (index in summary until nodes.size) nodes[index].bold = true
                    summary = -1
                }
                separate()
            }
            "p", "div", "details" -> separate()
            "ruby" -> {
                if (!closes) rubyFallback = text.substring(after).substringBefore("</ruby", "").contains("<rp", ignoreCase = true) else endReading(after)
            }
            "rt" -> if (!rubyFallback) {
                if (closes) endReading(after) else {
                    plain.append(" (")
                    reading = true
                }
            }
        }
    }

    private fun endReading(after: Int) {
        if (!reading) return
        reading = false
        val next = text.substring(after).replace(rubyTag, "").firstOrNull()
        plain.append(if (next == null || next.isWhitespace() || next in "*_~") ")" else ") ")
    }

    private fun separate() {
        flush()
        if (nodes.isNotEmpty() && nodes.last().kind != Kind.Hard) nodes += Node(Kind.Hard, "\n")
    }

    private fun entity(at: Int): Int {
        val found = entity.matchAt(text, at)
        if (found == null) {
            val rest = text.substring(at + 1)
            return if (live && rest.length < 10 && rest.all { it.isLetterOrDigit() || it == '#' }) hold() else literal(at, 1)
        }
        plain.append(decodeEntities(found.value))
        return found.range.last + 1
    }

    // Emphasis

    /** Pairs the marks from the [bottom]th on and takes them off the list. */
    private fun pair(bottom: Int) {
        var closer = bottom
        while (closer < marks.size) {
            val close = nodes[marks[closer]]
            if (!close.closes || close.count == 0) {
                closer++
                continue
            }
            val c = close.text[0]
            var opener = closer - 1
            while (opener >= bottom) {
                val open = nodes[marks[opener]]
                if (open.opens && open.count > 0 && open.text[0] == c) {
                    val odd = (open.closes || close.opens) && (open.length + close.length) % 3 == 0 && !(open.length % 3 == 0 && close.length % 3 == 0)
                    if (if (c == '~') open.count == close.count else !odd) break
                }
                opener--
            }
            if (opener < bottom) {
                closer++
                continue
            }
            val open = nodes[marks[opener]]
            val used = if (c == '~') open.count else if (open.count >= 2 && close.count >= 2) 2 else 1
            for (index in marks[opener] + 1 until marks[closer]) style(nodes[index], c, used)
            open.count -= used
            close.count -= used
            for (index in closer - 1 downTo opener + 1) marks.removeAt(index)
            closer = opener + 1
            if (open.count == 0) {
                marks.removeAt(opener)
                closer--
            }
        }
        if (!live || bottom > 0) while (marks.size > bottom) marks.removeAt(marks.size - 1)
    }

    /** The length a mark had before any of it was used. */
    private val Node.length get() = to - from

    private fun style(node: Node, mark: Char, count: Int) {
        if (mark == '~') node.strike = true else if (count == 2) node.bold = true else node.italic = true
    }

    /** Leaves out the first star of a `**` that is only half there. */
    private fun waitForEnd() {
        val node = marks.lastOrNull()?.let { nodes[it] } ?: return
        if (node.to != text.length || !node.closes) return
        val open = marks.dropLast(1).lastOrNull { nodes[it].opens && nodes[it].text[0] == node.text[0] }?.let { nodes[it] } ?: return
        if (open.count > node.count) node.count = 0
    }

    /** Lets emphasis that nobody closed yet reach to the end. */
    private fun completeMarks() {
        for (at in marks) {
            val node = nodes[at]
            if (node.count == 0) continue
            val after = nodes.subList(at + 1, nodes.size)
            if (after.all { it.text.isEmpty() || it.kind == Kind.Mark }) {
                // Nothing follows, so it is not known yet what this will be.
                node.count = 0
                continue
            }
            val c = node.text[0]
            if (!node.opens || c == '~' && node.count == 1) continue
            val next = text.getOrNull(node.to)
            if (node.count == 1 && (next == null || !next.isLetterOrDigit() && next != '`' && next != '[' && next != '"')) continue
            for (count in if (node.count >= 3) listOf(2, 1) else listOf(node.count)) after.forEach { style(it, c, count) }
            node.count = 0
        }
    }

    /** Hides the bracket of a link whose words are still coming. */
    private fun completeBrackets() {
        val bracket = brackets.lastOrNull { it.active } ?: return
        val rest = text.substring(bracket.at)
        if (bracket.image) {
            if (rest.length < 300) {
                while (nodes.size > bracket.node) nodes.removeAt(nodes.size - 1)
                marks.removeAll { it >= nodes.size }
            }
        } else if (rest.length < 200 && '\n' !in rest && nodes[bracket.node].text == "[") {
            nodes[bracket.node].text = ""
        }
    }

    // Results

    private fun shown(node: Node): String = if (node.kind == Kind.Mark) node.text.substring(0, node.count) else node.text

    private fun spans(nodes: List<Node>): List<MdSpan> {
        val spans = ArrayList<MdSpan>()
        for (node in nodes) {
            val words = shown(node)
            if (words.isEmpty() && node.kind != Kind.Image) continue
            val span = MdSpan(
                words, node.bold, node.italic, node.strike, node.kind == Kind.Code, node.link,
                math = node.kind == Kind.Math, display = node.display, image = if (node.kind == Kind.Image) node.url else null, note = node.kind == Kind.Note,
            )
            val last = spans.lastOrNull()
            val joins = last != null && !span.code && !span.math && !span.note && span.image == null && last.copy(text = "") == span.copy(text = "")
            if (joins) spans[spans.size - 1] = last!!.copy(text = last.text + words) else spans += span
        }
        // Line ends and spaces around the words show nothing.
        while (spans.isNotEmpty() && spans.last().let { !it.code && it.image == null && it.text.isBlank() }) spans.removeAt(spans.size - 1)
        while (spans.isNotEmpty() && spans.first().let { !it.code && it.image == null && it.text.isBlank() }) spans.removeAt(0)
        spans.firstOrNull()?.let { if (!it.code && !it.math && it.text.isNotEmpty() && it.text[0].let { c -> c == '\n' || c == ' ' && !options.keepBreaks }) spans[0] = it.copy(text = it.text.trimStart()) }
        spans.lastOrNull()?.let { if (!it.code && !it.math && it.text.isNotEmpty() && it.text.last().isWhitespace()) spans[spans.size - 1] = it.copy(text = it.text.trimEnd()) }
        return if (options.files) spans.flatMap(::linkFiles) else spans
    }

    /** Makes links of the file paths in plain words. */
    private fun linkFiles(span: MdSpan): List<MdSpan> {
        if (span.link != null || span.code || span.math || span.note || span.image != null) return listOf(span)
        var paths = absoluteFilePaths(span.text, options.windowsDrivePaths)
        if (live) paths = paths.filter { it.last < span.text.length - 1 }
        if (paths.isEmpty()) return listOf(span)
        val parts = ArrayList<MdSpan>()
        var at = 0
        for (range in paths) {
            if (range.first > at) parts += span.copy(text = span.text.substring(at, range.first))
            val path = span.text.substring(range)
            parts += span.copy(text = path, link = path.replace("%", "%25"))
            at = range.last + 1
        }
        if (at < span.text.length) parts += span.copy(text = span.text.substring(at))
        return parts
    }

    fun pieces(): List<MarkdownPiece> {
        if (nodes.none { it.kind == Kind.Image || it.kind == Kind.Math && it.display }) return listOf(MarkdownPiece.Words(spans))
        val visible = nodes.filter { it.kind == Kind.Image || shown(it).isNotEmpty() }
        fun Node.blank() = kind == Kind.Soft || kind == Kind.Hard || kind == Kind.Text && text.isBlank()
        val single = visible.singleOrNull { !it.blank() }
        if (single?.kind == Kind.Image) return listOf(MarkdownPiece.Image(single.url!!, single.text, single.link))
        fun breaks(node: Node?) = node == null || node.kind == Kind.Soft || node.kind == Kind.Hard
        fun Node.stands() = kind == Kind.Image && link == null || kind == Kind.Math && display && link == null
        var trailing = visible.size
        for (at in visible.indices.reversed()) if (visible[at].kind == Kind.Image && visible[at].link == null) trailing = at else if (!visible[at].blank()) break
        val pieces = ArrayList<MarkdownPiece>()
        val words = ArrayList<Node>()
        fun end() {
            val spans = spans(words)
            if (spans.isNotEmpty()) pieces += MarkdownPiece.Words(spans)
            words.clear()
        }
        for ((at, node) in visible.withIndex()) {
            var left = at - 1
            while (left >= 0 && visible[left].let { it.kind == Kind.Text && it.text.isBlank() }) left--
            var right = at + 1
            while (right < visible.size && visible[right].let { it.kind == Kind.Text && it.text.isBlank() }) right++
            if (node.stands() && (at >= trailing || breaks(visible.getOrNull(left)) && breaks(visible.getOrNull(right)))) {
                end()
                pieces += if (node.kind == Kind.Image) MarkdownPiece.Image(node.url!!, node.text, null) else MarkdownPiece.Formula(node.text)
            } else {
                words += node
            }
        }
        end()
        return pieces.ifEmpty { listOf(MarkdownPiece.Words(emptyList())) }
    }

    private companion object {
        const val Special = "\\`*_~[]!<&$\nhHwW@"
        val autolink = Regex("""<([A-Za-z][A-Za-z0-9+.-]{1,31}:[^\s<>]*)>""")
        val mailLink = Regex("""<([A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)*)>""")
        val mailName = Regex("""[A-Za-z0-9._+-]+$""")
        val mailDomain = Regex("""[A-Za-z0-9._-]+""")
        val htmlTag = Regex("""<(/?)([A-Za-z][A-Za-z0-9-]*)(?:\s+[A-Za-z_:][\w.:-]*(?:\s*=\s*(?:[^\s"'=<>`]+|'[^']*'|"[^"]*"))?)*\s*/?>""")
        val rubyTag = Regex("""^(?:</?(?:ruby|rt|rp)(?:[\s/][^>]*)?>)+""", RegexOption.IGNORE_CASE)
        val entity = Regex("""&(?:#\d{1,7}|#[xX][0-9a-fA-F]{1,6}|[A-Za-z][A-Za-z0-9]{1,31});""")
    }
}

// Targets

internal class MarkdownFoundTarget(val url: String, val end: Int)

/** Reads `target "title")` from just after the opening parenthesis. */
internal fun target(text: String, from: Int): MarkdownFoundTarget? {
    val start = pastSpace(text, from)
    if (text.getOrNull(start) == ')') return MarkdownFoundTarget("", start + 1)
    val (raw, end) = destination(text, start) ?: return null
    var at = pastSpace(text, end)
    if (text.getOrNull(at) != ')') {
        if (at == end) return null
        at = pastSpace(text, pastTitle(text, at) ?: return null)
        if (text.getOrNull(at) != ')') return null
    }
    return MarkdownFoundTarget(decodeDestination(raw), at + 1)
}

/** Past white space, but not past a blank line, where a paragraph ends. */
private fun pastSpace(text: String, from: Int): Int {
    var at = from
    var ends = 0
    while (at < text.length && text[at].let { it == ' ' || it == '\t' || it == '\n' || it == '\r' }) {
        if (text[at] == '\n' && ++ends == 2) return at
        at++
    }
    return at
}

private fun destination(text: String, start: Int): Pair<String, Int>? {
    if (text.getOrNull(start) == '<') {
        var at = start + 1
        while (at < text.length && text[at] != '>' && text[at] != '\n' && text[at] != '<') at += if (text[at] == '\\' && at + 1 < text.length && text[at + 1] in "\\<>") 2 else 1
        return if (text.getOrNull(at) == '>') text.substring(start + 1, at) to at + 1 else null
    }
    var depth = 0
    var at = start
    while (at < text.length) {
        val c = text[at]
        when {
            c == '\\' && text.getOrNull(at + 1)?.let { it in "()\\" } == true -> at++
            c == '(' -> if (++depth > 32) return null
            c == ')' -> if (depth-- == 0) break
            c <= ' ' || c == '\u007f' -> break
        }
        at++
    }
    return if (at > start && depth <= 0) text.substring(start, at) to at else null
}

private fun pastTitle(text: String, at: Int): Int? {
    val close = when (text.getOrNull(at)) {
        '"' -> '"'
        '\'' -> '\''
        '(' -> ')'
        else -> return null
    }
    var end = at + 1
    while (end < text.length && text[end] != close) {
        if (text[end] == '\n' && text.getOrNull(end + 1) == '\n') return null
        end += if (text[end] == '\\') 2 else 1
    }
    return if (end < text.length) end + 1 else null
}

private fun decodeDestination(raw: String): String = if (isWindowsAbsolutePath(raw)) decodeEntities(raw) else decodeMarkdown(raw)

internal class MarkdownFoundDefinition(val label: String, val url: String, val end: Int)

/** A link definition at the start of [text]. It ends after its line end. */
internal fun markdownDefinition(text: String): MarkdownFoundDefinition? {
    var close = 1
    while (close < text.length && text[close] != ']') {
        if (text[close] == '[') return null
        close += if (text[close] == '\\') 2 else 1
    }
    if (close >= text.length || text.getOrNull(close + 1) != ':' || close > 1000) return null
    val label = text.substring(1, close)
    if (label.isBlank()) return null
    val start = pastSpace(text, close + 2)
    val (raw, end) = destination(text, start) ?: return null
    fun lineEnd(from: Int): Int {
        var at = from
        while (at < text.length && (text[at] == ' ' || text[at] == '\t')) at++
        return if (at == text.length) at else if (text[at] == '\n') at + 1 else -1
    }
    val titled = pastSpace(text, end).takeIf { it > end }?.let { pastTitle(text, it) }?.let(::lineEnd) ?: -1
    val done = if (titled != -1) titled else lineEnd(end)
    return if (done == -1) null else MarkdownFoundDefinition(label, decodeDestination(raw), done)
}
