package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val anyLink = Regex("<a[\\s>]", RegexOption.IGNORE_CASE)
private val mail = Regex("mailto:[^\\s<>]+", RegexOption.IGNORE_CASE)
private val attributes = Regex("([\\w:-]+)(?:\\s*=\\s*(?:\"[^\"]*\"|'[^']*'|[^\\s>]+))?")
private val listMark = Regex("(?:\\d{1,9}[.)]|[•◦▪‣·*+-])(?=\\s)")
private val linkMarks = Regex("[\\\\\\[\\]*`<]|(?<![\\p{L}\\p{N}])_|_(?![\\p{L}\\p{N}])")
private val lineOfLabel = Regex("\\S(?:[^\\n]*\\S)?")
private val alone = setOf("area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta", "source", "track", "wbr")

/** Usually not on the page, though its markup alone does not say so. */
private val seldomSeen = setOf("title", "noscript", "desc", "metadata")

/** Browsers nest no deeper either. */
private const val MostNested = 512

private class Element(val name: String, val gone: Boolean, val unseen: Boolean, val code: Boolean, val item: Int, val link: Int)

private class Seen(val char: Char, val item: Int, val link: Int)

private class Page(val shown: List<Seen>, val targets: List<String>)

/** Where the tag that begins at [from] is over, or -1 when it never is. A `>` in quotes does not end it. */
private fun endOfTag(html: String, from: Int): Int {
    var quote = '\u0000'
    for (at in from until html.length) {
        val char = html[at]
        if (quote != '\u0000') { if (char == quote) quote = '\u0000' } else if (char == '>') return at + 1 else if (char == '"' || char == '\'') quote = char
    }
    return -1
}

private fun blank(char: Char) = char.isWhitespace() || char == '\ufeff'

/** What a page's markup shows, character by character without the spaces, and which link each belongs to. */
private fun read(html: String, withSeldomSeen: Boolean): Page {
    val shown = ArrayList<Seen>()
    val targets = ArrayList<String>()
    val open = ArrayList<Element>()
    var items = 0
    fun text(from: Int, to: Int) {
        val inside = open.lastOrNull()
        if (to <= from || inside != null && (inside.gone || inside.unseen)) return
        for (char in decodeEntities(html.substring(from, to))) if (!blank(char)) shown += Seen(char, inside?.item ?: 0, inside?.link ?: 0)
    }
    fun close(name: String, within: Set<String> = emptySet()) {
        val at = open.indexOfLast { it.name == name || it.name in within }
        if (at >= 0 && open[at].name == name) while (open.size > at) open.removeAt(open.lastIndex)
    }
    var at = 0
    while (at < html.length) {
        val start = html.indexOf('<', at).let { if (it < 0) html.length else it }
        text(at, start)
        val next = html.getOrNull(start + 1) ?: break
        if (next == '!' || next == '?') {
            val comment = html.startsWith("<!--", start)
            at = html.indexOf(if (comment) "-->" else ">", start + 2).let { if (it < 0) html.length else it + if (comment) 3 else 1 }
            continue
        }
        val closes = next == '/'
        val named = if (closes) start + 2 else start + 1
        if (html.getOrNull(named)?.let { it in 'a'..'z' || it in 'A'..'Z' } != true) {
            text(start, start + 1)
            at = start + 1
            continue
        }
        at = endOfTag(html, named)
        if (at < 0) break
        val tag = html.substring(start, at)
        val name = html.substring(named, at - 1).takeWhile { !blank(it) && it != '/' }.lowercase()
        if (closes) { close(name); continue }
        if (name == "script" || name == "style") {
            // When nothing ends the first closing tag, nothing ends a later one either, so none of those is tried.
            val end = html.indexOf("</$name", at, ignoreCase = true).let { if (it < 0) it else html.indexOf('>', it) }
            at = if (end < 0) html.length else end + 1
            continue
        }
        if (name in alone || open.size >= MostNested) continue
        if (name == "li") close("li", setOf("ul", "ol"))
        if (name == "a") close("a")
        val above = open.lastOrNull()
        val style = htmlAttribute(tag, "style").orEmpty().lowercase().filterNot(::blank)
        val sight = Regex("(?:^|;)visibility:(\\w+)").find(style)?.groupValues?.get(1)
        val code = above?.code == true || name == "pre" || name == "code"
        val target = if (name == "a" && !code) linkTarget(htmlAttribute(tag, "href").orEmpty().trim()) else null
        if (target != null) targets += target
        open += Element(
            name,
            gone = above?.gone == true || Regex("(?:^|;)display:none").containsMatchIn(style) || attributes.findAll(tag, name.length + 1).any { it.groupValues[1].equals("hidden", true) } ||
                !withSeldomSeen && name in seldomSeen && "display:" !in style,
            unseen = when (sight) {
                "hidden", "collapse" -> true
                "visible", "initial" -> false
                else -> above?.unseen == true
            },
            code = code,
            item = if (name == "li") ++items else above?.item ?: 0,
            link = if (target != null) targets.size else above?.link ?: 0,
        )
    }
    return Page(shown, targets)
}

private fun linkTarget(href: String): String? =
    if (href.startsWith("http://", true) || href.startsWith("https://", true)) href.toHttpUrlOrNull()?.toString() else href.takeIf(mail::matches)

/** Whether the words already say where they lead. */
private fun saysItself(label: String, target: String) =
    if (target.startsWith("mailto:", true)) label.equals(target, true) || label.equals(target.substring(7), true)
    else listOf(label, "https://$label", "http://$label").any { it.none(::blank) && it.toHttpUrlOrNull()?.toString() == target }

/**
 * [plain] with the links that [html], the other half of the same clipboard, has for its words, written as
 * Markdown. Unless both halves say the same, [plain] stays as it is.
 */
fun withLinks(plain: String, html: String?): String {
    if (html == null || plain.isBlank() || !anyLink.containsMatchIn(html)) return plain
    return linked(plain, read(html, withSeldomSeen = true)) ?: linked(plain, read(html, withSeldomSeen = false)) ?: plain
}

private fun linked(plain: String, page: Page): String? {
    val from = IntArray(page.targets.size + 1) { -1 }
    val to = IntArray(page.targets.size + 1)
    var at = 0
    var item = 0
    fun next(): Int { while (at < plain.length && blank(plain[at])) at++; return at }
    for (seen in page.shown) {
        if (next() == plain.length) return null
        // Marks of a list are no text of the page, but some apps write them down.
        if (plain[at] != seen.char && seen.item != item) listMark.matchAt(plain, at)?.let { at = it.range.last + 1; next() }
        if (at == plain.length || plain[at] != seen.char) return null
        item = seen.item
        if (from[seen.link] < 0) from[seen.link] = at
        to[seen.link] = ++at
    }
    if (next() < plain.length) return null
    return buildString {
        var done = 0
        for ((index, target) in page.targets.withIndex()) {
            val start = from[index + 1]
            if (start < 0) continue
            val label = plain.substring(start, to[index + 1])
            if (saysItself(label, target)) continue
            append(plain, done, start)
            // Either would change what the bracket means.
            if (endsWith('!') || endsWith('\\')) insert(length - 1, '\\')
            val address = target.replace("(", "%28").replace(")", "%29")
            append(lineOfLabel.replace(label) { line -> "[" + line.value.replace(linkMarks) { "\\" + it.value } + "]($address)" })
            done = to[index + 1]
        }
        append(plain, done, plain.length)
    }
}
