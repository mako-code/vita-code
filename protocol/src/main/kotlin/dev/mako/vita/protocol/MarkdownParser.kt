package dev.mako.vita.protocol

/** A line, or what is left of it inside its containers. [column] is where [text] starts, for tabs. */
internal class MarkdownLine(val text: String, val start: Int, private val column: Int = 0) {
    /** The index of the first character that is no space. */
    val first: Int

    /** The width of the white space before [first]. */
    val indent: Int

    init {
        var at = 0
        var width = 0
        while (at < text.length) {
            when (text[at]) {
                ' ' -> width++
                '\t' -> width += 4 - (column + width) % 4
                else -> break
            }
            at++
        }
        first = at
        indent = width
    }

    val blank get() = first == text.length
    val end get() = start + text.length
    val content: String get() = text.substring(first)

    /** Without [width] columns of the white space at its start. A tab that reaches further leaves spaces. */
    fun skip(width: Int): MarkdownLine {
        var at = 0
        var gone = 0
        while (at < first && gone < width) {
            gone += if (text[at] == '\t') 4 - (column + gone) % 4 else 1
            at++
        }
        val rest = text.substring(at)
        return MarkdownLine(if (gone > width) " ".repeat(gone - width) + rest else rest, start + at, column + minOf(gone, width))
    }

    /** Without the first [count] characters. */
    fun from(count: Int): MarkdownLine {
        var width = column
        for (at in 0 until count) width += if (text[at] == '\t') 4 - width % 4 else 1
        return MarkdownLine(text.substring(count), start + count, width)
    }
}

internal data class MarkdownTarget(val url: String)

/** Link targets and footnotes by name. A name can be used before it is defined. */
internal class MarkdownDefinitions(private val targets: HashMap<String, MarkdownTarget> = HashMap(), private val notes: HashSet<String> = HashSet(), var late: Boolean = false) {
    fun target(label: String): MarkdownTarget? = targets[key(label)]
    fun note(label: String): Boolean = key(label) in notes

    /** False when the name was taken already. The first definition counts. */
    fun define(label: String, target: MarkdownTarget): Boolean = targets.putIfAbsent(key(label), target) == null
    fun defineNote(label: String): Boolean = notes.add(key(label))
    fun fork() = if (targets.isEmpty() && notes.isEmpty()) MarkdownDefinitions(late = late) else MarkdownDefinitions(HashMap(targets), HashSet(notes), late)
    fun known() = MarkdownDefinitions(targets, notes)

    companion object {
        private val space = Regex("\\s+")
        fun key(label: String) = label.trim().replace(space, " ").lowercase()
    }
}

/**
 * Reads lines into blocks. The way containers and paragraphs open, continue and close follows the
 * CommonMark specification.
 *
 * Its state after each line is small, so [fork] can finish the text as if it ended here while the
 * parser itself goes on.
 */
internal class MarkdownParser(
    private val options: MdOptions,
    val store: MarkdownStore,
    val definitions: MarkdownDefinitions = MarkdownDefinitions(),
    private val live: Boolean = false,
) {
    private enum class Kind { Root, Quote, Item, Footnote, Fold }

    private class Frame(
        val kind: Kind,
        val start: Int,
        val width: Int = 0,
        var marker: MdMarker? = null,
        var chars: Int = 0,
        val label: String? = null,
        val fold: MdFold? = null,
        /** An item that goes on with the list of the item before. */
        val continues: Boolean = false,
    ) {
        var alert: MdAlert? = null

        /** Whether a block inside was given out already. */
        var used = false

        /** The list whose items stand directly inside. */
        var list: Series? = null

        fun copy() = Frame(kind, start, width, marker, chars, label, fold, continues).also {
            it.alert = alert
            it.used = used
            it.list = list?.copy()
        }

        fun describe(): MdContainer? = when (kind) {
            Kind.Root -> null
            Kind.Quote -> MdContainer.Quote(alert)
            Kind.Item -> MdContainer.Item(if (used) null else marker, chars)
            Kind.Footnote -> MdContainer.Footnote(if (used) null else label)
            Kind.Fold -> MdContainer.Fold(fold!!)
        }
    }

    private data class Series(val mark: Char, var written: Int, var shown: Int, var level: Int)

    private sealed class Leaf {
        /** Whether a blank line stood above. */
        var apart = false

        class Paragraph : Leaf() {
            val lines = ArrayList<MarkdownLine>()
        }

        class Indented : Leaf() {
            val lines = ArrayList<String>()
            var start = 0
            var end = 0
            var blanks = 0
        }

        class Fence(val mark: Char, val size: Int, val indent: Int, val info: String, val start: Int, val whole: MdWhole) : Leaf() {
            /** The lines of the slice being filled. */
            val lines = ArrayList<String>()
            var firstLine = 0
            var end = start

            /** How many of [lines] the shared text already has. */
            var added = 0
        }

        class Table(val aligns: List<MdAlign?>, val start: Int, val whole: MdWhole) : Leaf() {
            var header: List<String> = emptyList()
            var columns: List<MdColumn> = emptyList()
            val rows = ArrayList<List<String>>()
            val sources = ArrayList<String>()
            var firstRow = 0
            var end = start
            var added = 0

            /** Where its finished slices are in the store. */
            val slices = ArrayList<Int>()
        }

        /** Lines that belong to a construct with an end mark, kept as they came in case the mark never comes. */
        class Until(val what: What, val lines: ArrayList<MarkdownLine> = ArrayList()) : Leaf()

        /** The text between `<summary>` and its end. */
        class Summary(val text: StringBuilder, val start: Int, var end: Int) : Leaf()
    }

    private enum class What { Header, Math, TexMath, Comment }

    private var frames = arrayListOf(Frame(Kind.Root, 0))
    private var leaf: Leaf? = null
    private var blank = false
    private var previous: MdBlock? = null

    /** What the block before stood in, to tell which bars run on. */
    private var heldBy: List<Frame> = emptyList()
    private var began = false

    /** A construct whose end mark never came is read again as text. */
    private var literal: What? = null

    /** A block tag stood on the line above, so an indent is layout and not code. */
    private var afterTag = false

    /** `<details>` tags inside a line, which do not fold. */
    private var plainFolds = 0

    /** A section whose summary has not come yet. */
    private var untitled: Frame? = null

    /** How many texts of the open list or quote read to the right and to the left, and how the last one was set. */
    private var directions = IntArray(3)

    /** Blocks that hold a name nobody has defined yet, by name. */
    private var open: HashMap<String, ArrayList<Pair<Int, () -> MdBlock?>>> = HashMap()
    private var isFork = false

    /** Names a fork uses before their definition. */
    private val forkOpen = HashSet<String>()
    private var ending = false
    var work = 0L
        private set

    fun fork(live: Boolean): MarkdownParser = MarkdownParser(options, store.fork(), definitions.fork(), live).also { next ->
        val copies = frames.associateWith { it.copy() }
        next.frames = frames.mapTo(ArrayList()) { copies.getValue(it) }
        next.heldBy = heldBy.map { copies[it] ?: it }
        next.untitled = untitled?.let { copies[it] }
        next.blank = blank
        next.previous = previous
        next.began = began
        next.literal = literal
        next.afterTag = afterTag
        next.plainFolds = plainFolds
        next.directions = directions.copyOf()
        next.open = open
        next.leaf = when (val now = leaf) {
            null -> null
            is Leaf.Paragraph -> Leaf.Paragraph().also { it.lines += now.lines }
            is Leaf.Indented -> Leaf.Indented().also { it.lines += now.lines; it.start = now.start; it.end = now.end; it.blanks = now.blanks }
            is Leaf.Fence -> Leaf.Fence(now.mark, now.size, now.indent, now.info, now.start, now.whole).also {
                it.lines += now.lines
                it.firstLine = now.firstLine
                it.end = now.end
                it.added = now.added
            }
            is Leaf.Table -> Leaf.Table(now.aligns, now.start, now.whole).also {
                it.header = now.header
                it.columns = now.columns
                it.rows += now.rows
                it.sources += now.sources
                it.firstRow = now.firstRow
                it.end = now.end
                it.added = now.added
                it.slices += now.slices
            }
            is Leaf.Until -> Leaf.Until(now.what, ArrayList(now.lines))
            is Leaf.Summary -> Leaf.Summary(StringBuilder(now.text), now.start, now.end)
        }?.also { it.apart = leaf!!.apart }
        next.isFork = true
    }

    fun line(line: MarkdownLine) {
        if (!began) {
            began = true
            if (options.frontmatter && line.text.trimEnd() == "---") {
                leaf = Leaf.Until(What.Header).also { it.lines += line }
                return
            }
        }
        var rest = line
        var held = 1
        while (held < frames.size) {
            rest = goOn(frames[held], rest) ?: break
            held++
        }
        if (held == frames.size && verbatim(rest)) return
        read(rest, held)
    }

    /** [line] without the prefix that keeps it in [frame], or null when it is outside. */
    private fun goOn(frame: Frame, line: MarkdownLine): MarkdownLine? = when (frame.kind) {
        Kind.Root, Kind.Fold -> line
        Kind.Quote -> if (line.indent <= 3 && !line.blank && line.text[line.first] == '>') afterQuote(line) else null
        Kind.Item -> when {
            line.blank -> if (frame.used || leaf != null) line else null
            line.indent >= frame.width -> line.skip(frame.width)
            else -> null
        }
        Kind.Footnote -> if (line.blank) line else if (line.indent >= 4) line.skip(4) else null
    }

    private fun afterQuote(line: MarkdownLine): MarkdownLine {
        val rest = line.from(line.first + 1)
        return if (rest.indent > 0) rest.skip(1) else rest
    }

    /** Lines inside code and other constructs that end at a mark of their own. */
    private fun verbatim(line: MarkdownLine): Boolean {
        when (val now = leaf) {
            is Leaf.Fence -> {
                val text = line.content.trimEnd()
                val ends = line.indent <= 3 && text.length >= now.size && text.all { it == now.mark }
                // The first marks of the end fence are not code.
                if (live && !ends && text.isNotEmpty() && line.indent <= 3 && text.all { it == now.mark }) return true
                if (ends) {
                    now.end = line.end
                    closeFence(now, closed = true)
                } else {
                    addCode(now, line.skip(minOf(now.indent, line.indent)).text)
                    now.end = line.end
                }
                return true
            }
            is Leaf.Until -> {
                now.lines += line
                val text = line.text.trimEnd()
                when (now.what) {
                    What.Header -> when {
                        text == "---" || text == "..." -> leaf = null
                        now.lines.size == 2 && !headerLine.containsMatchIn(text) && !(live && !text.contains(':')) -> readAgain(now)
                    }
                    What.Math -> if (text.endsWith("$$") && !text.endsWith("\\$$")) closeMath(now, text.dropLast(2))
                    What.TexMath -> if (text.endsWith("\\]")) closeMath(now, text.dropLast(2))
                    What.Comment -> line.text.indexOf("-->").let { end ->
                        if (end != -1) {
                            leaf = null
                            afterTag = true
                            val after = line.from(end + 3)
                            if (!after.blank) read(after, frames.size)
                        }
                    }
                }
                return true
            }
            is Leaf.Summary -> {
                summary(now, line)
                return true
            }
            else -> return false
        }
    }

    private fun readAgain(now: Leaf.Until) {
        leaf = null
        val before = literal
        literal = now.what
        for (line in now.lines) if (!verbatim(line)) read(line, frames.size)
        literal = before
    }

    /** Reads what is left of a line after its first [held] containers. */
    private fun read(line: MarkdownLine, held: Int) {
        var rest = line
        var keep = held
        fun paragraph() = leaf as? Leaf.Paragraph
        fun inside() = keep == frames.size
        fun begin() {
            closeLeaf()
            popTo(keep)
        }
        while (true) {
            if (rest.blank) {
                if (!inside()) begin()
                val code = leaf as? Leaf.Indented
                if (code != null) code.blanks++ else closeLeaf()
                blank = true
                afterTag = false
                return
            }
            val text = rest.content
            if (rest.indent >= 4 && !afterTag) {
                val code = leaf as? Leaf.Indented
                if (code != null && inside()) {
                    repeat(code.blanks) { code.lines += "" }
                    code.blanks = 0
                    code.lines += rest.skip(4).text
                    code.end = rest.end
                    return
                }
                if (paragraph() == null) {
                    begin()
                    leaf = Leaf.Indented().also {
                        it.start = startOf(rest)
                        it.end = rest.end
                        it.lines += rest.skip(4).text
                        standsApart(it)
                    }
                    return
                }
                words(rest, keep)
                return
            }
            if (leaf is Leaf.Indented) begin()
            if (live && notYet(text, inside())) return
            val mark = text[0]
            if (mark == '>') {
                begin()
                frames[keep - 1].list = null
                frames += Frame(Kind.Quote, rest.start + rest.first)
                keep = frames.size
                rest = afterQuote(rest)
                continue
            }
            if (mark == '#') {
                val found = heading.matchEntire(text)
                if (found != null) {
                    begin()
                    val (marks, words) = found.destructured
                    val start = startOf(rest)
                    val apart = takeBlank()
                    styled(words, MdRange(start, rest.end), apart) { spans, place, source -> MdBlock.Heading(marks.length, spans, place, source) }
                    return
                }
            }
            if (mark == '`' || mark == '~') {
                val found = fence.matchEntire(text)
                if (found != null) {
                    begin()
                    val marks = found.groupValues[1]
                    leaf = Leaf.Fence(mark, marks.length, rest.indent, decodeMarkdown(found.groupValues[2].trim()), startOf(rest), MdWhole()).also {
                        it.whole.code(it.info)
                        it.end = rest.end
                        standsApart(it)
                    }
                    return
                }
            }
            if (options.math && (mark == '$' && literal != What.Math || mark == '\\' && literal != What.TexMath)) {
                val what = when (text.trimEnd()) {
                    "$$" -> What.Math
                    "\\[" -> What.TexMath
                    else -> null
                }
                if (what != null) {
                    begin()
                    leaf = Leaf.Until(what).also {
                        it.lines += rest
                        standsApart(it)
                    }
                    return
                }
            }
            if (options.html && mark == '<' && text.startsWith("<!--") && literal != What.Comment) {
                begin()
                val end = text.indexOf("-->", 4)
                if (end == -1) {
                    leaf = Leaf.Until(What.Comment).also { it.lines += rest }
                    return
                }
                rest = rest.from(rest.first + end + 3)
                afterTag = true
                if (rest.blank) return
                continue
            }
            if ((mark == '=' || mark == '-') && paragraph() != null && inside() && underline.matches(text)) {
                val now = paragraph()!!
                if (takeDefinitions(now)) {
                    leaf = null
                    val source = MdRange(startOf(now.lines[0]), rest.end)
                    styled(now.joined().trim(), source, now.apart) { spans, place, range -> MdBlock.Heading(if (mark == '=') 1 else 2, spans, place, range) }
                    return
                }
                leaf = null
            }
            if ((mark == '-' || mark == '*' || mark == '_') && rule.matches(text)) {
                begin()
                val apart = takeBlank()
                val source = MdRange(startOf(rest), rest.end)
                emit(Shape.Block, apart) { MdBlock.Rule(it, source) }
                return
            }
            val item = if (mark == '-' || mark == '*' || mark == '+' || mark in '0'..'9') listItem.find(text) else null
            if (item != null) {
                val number = item.groupValues[2]
                val empty = item.value.length == text.trimEnd().length
                val interrupts = paragraph() != null && inside()
                if (!interrupts || !empty && (number.isEmpty() || number.toInt() == 1)) {
                    begin()
                    val after = rest.from(rest.first + item.groupValues[1].length)
                    val padding = if (after.blank || after.indent > 4) 1 else after.indent
                    val parent = frames[keep - 1]
                    val sign = item.groupValues[1].last()
                    val old = parent.list?.takeIf { it.mark == sign }
                    val marker = if (number.isEmpty()) {
                        val level = old?.level ?: frames.count { it.kind == Kind.Item && it.marker !is MdMarker.Number }
                        parent.list = Series(sign, 0, 0, level)
                        MdMarker.Bullet(level)
                    } else {
                        // Written numbers count, except when a list numbers every item the same.
                        val written = number.toInt()
                        val shown = if (old != null && old.written == written) old.shown + 1 else written
                        parent.list = Series(sign, written, shown, 0)
                        MdMarker.Number("$shown.")
                    }
                    val chars = if (marker is MdMarker.Number) marker.text.length else 1
                    frames += Frame(Kind.Item, rest.start + rest.first, rest.indent + item.groupValues[1].length + padding, marker, chars, continues = old != null)
                    keep = frames.size
                    rest = after.skip(padding)
                    if (rest.blank) return
                    continue
                }
            }
            val note = if (mark == '[' && text.startsWith("[^")) footnote.find(text) else null
            if (note != null) {
                begin()
                val label = note.groupValues[1]
                if (definitions.defineNote(label)) resolve("^$label")
                frames[keep - 1].list = null
                frames += Frame(Kind.Footnote, rest.start + rest.first, 4, label = label)
                keep = frames.size
                rest = rest.from(rest.first + note.value.length)
                if (rest.blank) return
                continue
            }
            if (options.html && '<' in text && tags(rest, keep)) return
            words(rest, keep)
            return
        }
    }

    /** Marks at the end of an unfinished text that say too little to show anything for them. */
    private fun notYet(text: String, inside: Boolean): Boolean {
        val shown = text.trimEnd()
        val paragraph = leaf as? Leaf.Paragraph
        if (undecided.matches(shown) && !(text.length > shown.length && listItem.find(text) != null && paragraph == null)) return true
        if (shown.startsWith("```") || shown.startsWith("~~~")) return !shown.drop(3).contains('`')
        if (shown.startsWith("<") && !shown.contains('>') && shown.length < 400 && openTag.containsMatchIn(shown)) return true
        if (paragraph != null && inside && partialDivider.matches(shown) && '|' in paragraph.lines.last().text) return true
        val top = frames.last()
        if (paragraph == null && inside && top.kind == Kind.Quote && !top.used && partialAlert.matches(shown)) return true
        return paragraph == null && inside && top.kind == Kind.Item && !top.used && partialTask.matches(shown)
    }

    // Text

    /** Adds a line of words to the paragraph or table it belongs to. */
    private fun words(line: MarkdownLine, held: Int) {
        val inside = held == frames.size
        afterTag = false
        val table = leaf as? Leaf.Table
        if (table != null && inside) {
            addRow(table, line)
            return
        }
        val paragraph = leaf as? Leaf.Paragraph
        if (paragraph == null) {
            closeLeaf()
            popTo(held)
            leaf = Leaf.Paragraph().also {
                it.lines += line
                standsApart(it)
            }
            return
        }
        if (inside) {
            val aligns = divider(line.content)
            val above = paragraph.lines.last()
            if (aligns != null && cells(above.content).size == aligns.size) {
                paragraph.lines.removeAt(paragraph.lines.size - 1)
                val apart = paragraph.apart
                val alone = paragraph.lines.isEmpty()
                if (alone) leaf = null else closeLeaf()
                leaf = Leaf.Table(aligns, startOf(above), MdWhole()).also {
                    it.apart = apart || !alone
                    it.header = cells(above.content)
                    it.end = line.end
                    it.columns = aligns.mapIndexed { at, align -> widen(MdColumn(align, emptyList(), ""), inline(it.header[at]).spans) }
                    it.whole.add(it.header.joinToString("\t") { cell -> inline(cell).spans.plain() }, above.content.trimEnd() + "\n" + line.content.trimEnd())
                }
                return
            }
        }
        paragraph.lines += line
    }

    private fun Leaf.Paragraph.joined(): String = lines.indices.joinToString("\n") { at ->
        val line = lines[at]
        if (options.keepBreaks && at > 0) line.text else line.content
    }

    /** Takes link definitions off the start of a paragraph. False when nothing is left. */
    private fun takeDefinitions(paragraph: Leaf.Paragraph): Boolean {
        while (paragraph.lines.isNotEmpty() && paragraph.lines[0].content.startsWith("[")) {
            val text = paragraph.joined()
            val found = markdownDefinition(text) ?: break
            if (definitions.define(found.label, MarkdownTarget(found.url))) resolve(MarkdownDefinitions.key(found.label))
            val lines = text.substring(0, found.end).count { it == '\n' }
            val whole = found.end == text.length
            repeat(if (whole) paragraph.lines.size else lines) { paragraph.lines.removeAt(0) }
        }
        return paragraph.lines.isNotEmpty()
    }

    private fun closeParagraph(paragraph: Leaf.Paragraph) {
        leaf = null
        // A definition shows nothing, so neither does one that is still being written.
        if (live && ending && definitionStart.containsMatchIn(paragraph.lines.last().content)) paragraph.lines.removeAt(paragraph.lines.size - 1)
        if (!takeDefinitions(paragraph)) return
        val lines = paragraph.lines
        val frame = frames.last()
        val fresh = !frame.used
        if (frame.kind == Kind.Quote && fresh) {
            val alert = alertMark.matchEntire(lines[0].content.trimEnd())
            if (alert != null) {
                frame.alert = MdAlert.entries.first { it.name.equals(alert.groupValues[1], ignoreCase = true) }
                val source = MdRange(startOf(lines[0]), lines[0].end)
                emit(Shape.Block, paragraph.apart) { MdBlock.AlertTitle(frame.alert!!, it, source) }
                lines.removeAt(0)
                if (lines.isEmpty()) return
            }
        }
        if (live && ending && lines.last().content.startsWith("|")) {
            // The first row of a table is only known as one when the row below has come.
            lines.removeAt(lines.size - 1)
            if (lines.isEmpty()) return
        }
        var text = paragraph.joined()
        val start = startOf(lines[0])
        if (frame.kind == Kind.Item && fresh) {
            val task = taskMark.find(text)
            if (task != null) {
                frame.chars = 3
                frame.marker = MdMarker.Task(task.groupValues[1] != " ", lines[0].start + lines[0].first)
                text = text.substring(task.value.length)
            }
        }
        val source = MdRange(start, lines.last().end)
        val result = inline(text)
        val pieces = result.pieces()
        val single = pieces.singleOrNull()
        if (result.unknown.isNotEmpty() || single is MarkdownPiece.Words) {
            styled(text, source, paragraph.apart, result) { spans, place, range -> MdBlock.Paragraph(spans, place, range) }
            return
        }
        var apart = paragraph.apart
        for (piece in pieces) {
            when (piece) {
                is MarkdownPiece.Words -> emit(Shape.Text, apart, piece.spans.plain()) { MdBlock.Paragraph(piece.spans, it, source) }
                is MarkdownPiece.Image -> emit(Shape.Block, apart) { MdBlock.Media(piece.url, piece.alt, mediaKind(piece.url), piece.link, it, source) }
                is MarkdownPiece.Formula -> emit(Shape.Block, apart) { MdBlock.Math(piece.tex, true, it, source) }
            }
            apart = true
        }
    }

    private fun inline(text: String): MarkdownInline {
        work += text.length
        return MarkdownInline(text, options, definitions, live)
    }

    /** Gives out a block of words, and again once a name in it is defined. */
    private fun styled(text: String, source: MdRange, apart: Boolean, read: MarkdownInline = inline(text), make: (List<MdSpan>, MdPlace, MdRange) -> MdBlock) {
        val shape = if (make(emptyList(), MdPlace(), source) is MdBlock.Heading) Shape.Heading else Shape.Text
        val spans = read.spans
        val at = emit(shape, apart, spans.plain(), (make(emptyList(), MdPlace(), source) as? MdBlock.Heading)?.level ?: 0) { make(spans, it, source) }
        if (read.unknown.isEmpty()) return
        val redo: () -> MdBlock? = { if (at < store.size) make(inline(text).spans, store[at].place, source) else null }
        for (name in read.unknown) waiting(name, at, redo)
    }

    private fun waiting(name: String, at: Int, redo: () -> MdBlock?) {
        if (isFork) forkOpen += name else open.getOrPut(name) { ArrayList(1) } += at to redo
    }

    private fun resolve(name: String) {
        if (name in forkOpen) definitions.late = true
        val waiting = open[name] ?: return
        definitions.late = true
        if (isFork) return
        open.remove(name)
        for ((at, redo) in waiting) redo()?.let { store[at] = it }
    }

    // Tables

    private fun addRow(table: Leaf.Table, line: MarkdownLine) {
        if (table.rows.size == TableSlice) {
            emitTable(table, last = false)
            table.firstRow += TableSlice
            table.rows.clear()
            table.sources.clear()
            table.added = 0
        }
        val found = cells(line.content)
        val row = List(table.aligns.size) { found.getOrElse(it) { "" } }
        table.rows += row
        table.sources += line.content.trimEnd()
        table.end = line.end
        val spans = row.map { inline(it).spans }
        // A row that is only half there must not move the columns of the slices above it.
        if (!live || table.slices.isEmpty()) {
            val columns = table.columns.mapIndexed { at, column -> widen(column, spans[at]) }
            if (columns != table.columns) {
                table.columns = columns
                for (at in table.slices) store[at] = (store[at] as MdBlock.Table).copy(columns = columns)
            }
        }
        if (!isFork) {
            table.whole.add(spans.joinToString("\t") { it.plain() }, table.sources.last())
            table.added = table.rows.size
        }
    }

    /** Roughly how wide a line is set. Words of equal length are not, and a column that is a hair too narrow breaks one. */
    private fun breadth(line: String): Int = line.sumOf { char ->
        when (char) {
            'i', 'j', 'l', 'I', '.', ',', ':', ';', '\'', '|', '!' -> 5
            'f', 't', 'r', ' ', '(', ')', '[', ']', '-', '/', '"' -> 7
            'm', 'w', 'M', 'W', '@', '%' -> 16
            else -> if (char.isUpperCase()) 13 else 11
        }.toInt()
    }

    private fun widen(column: MdColumn, cell: List<MdSpan>): MdColumn {
        val text = cell.plain()
        val word = text.splitToSequence(' ', '\n').maxBy(::breadth)
        val wider = text.lineSequence().maxOf(::breadth) > column.widest.plain().lineSequence().maxOf(::breadth)
        val longer = breadth(word) > breadth(column.longestWord)
        val code = column.hasCode || cell.any { it.code }
        val links = column.hasLinks || cell.any { it.link != null }
        if (!wider && !longer && code == column.hasCode && links == column.hasLinks) return column
        return MdColumn(column.align, if (wider) cell else column.widest, if (longer) word else column.longestWord, code, links)
    }

    private fun emitTable(table: Leaf.Table, last: Boolean) {
        val firstRow = table.firstRow
        val header = if (firstRow == 0) table.header.map { inline(it) } else emptyList()
        val rows = table.rows.map { row -> row.map { inline(it) } }
        val source = MdRange(table.start, table.end)
        fun make(header: List<List<MdSpan>>, rows: List<List<List<MdSpan>>>, place: MdPlace) =
            MdBlock.Table(table.columns, header, rows, firstRow, last, table.whole, place, source)
        val at = if (firstRow == 0) emit(Shape.Block, table.apart, header.joinToString(" ") { it.spans.plain() }) { make(header.map { it.spans }, rows.map { row -> row.map { it.spans } }, it) }
        else emit(Shape.Joined, false) { make(emptyList(), rows.map { row -> row.map { it.spans } }, it) }
        if (!last && !isFork) table.slices += at
        val unknown = (header + rows.flatten()).flatMapTo(HashSet()) { it.unknown }
        if (unknown.isEmpty()) return
        val heads = table.header.toList()
        val texts = table.rows.toList()
        val redo: () -> MdBlock? = {
            (store[at] as? MdBlock.Table)?.let { old ->
                old.copy(header = if (old.header.isEmpty()) old.header else heads.map { inline(it).spans }, rows = texts.map { row -> row.map { inline(it).spans } })
            }
        }
        for (name in unknown) waiting(name, at, redo)
    }

    // Code

    private fun addCode(fence: Leaf.Fence, line: String) {
        if (fence.lines.size == CodeSlice && fence.info != "mermaid" && !(options.math && fence.info == "math")) {
            emitCode(fence, last = false, closed = false)
            fence.firstLine += CodeSlice
            fence.lines.clear()
            fence.added = 0
        }
        fence.lines += line
        if (isFork) return
        fence.whole.add(line)
        fence.added = fence.lines.size
    }

    private fun closeFence(fence: Leaf.Fence, closed: Boolean) {
        leaf = null
        val source = MdRange(fence.start, fence.end)
        val code by lazy(LazyThreadSafetyMode.NONE) { fence.lines.joinToString("\n") }
        when {
            fence.info == "mermaid" -> emit(Shape.Block, fence.apart) { MdBlock.Diagram(code, closed || !live, it, source) }
            fence.info == "math" && options.math -> emit(Shape.Block, fence.apart) { MdBlock.Math(code.trim(), closed || !live, it, source) }
            else -> {
                if (isFork) fence.whole.preview(fence.lines.subList(fence.added, fence.lines.size)) else fence.whole.settle()
                emitCode(fence, last = true, closed)
            }
        }
    }

    private fun emitCode(fence: Leaf.Fence, last: Boolean, closed: Boolean) {
        val code = fence.lines.joinToString("\n")
        val language = fence.info.takeWhile { !it.isWhitespace() && it != '{' && it != ',' && it != ':' }.ifEmpty { null }
        val source = MdRange(fence.start, fence.end)
        emit(if (fence.firstLine == 0) Shape.Block else Shape.Joined, fence.apart) {
            MdBlock.Code(language, code, fence.firstLine, last, closed, fence.whole, it, source)
        }
    }

    private fun closeIndented(code: Leaf.Indented) {
        leaf = null
        val whole = MdWhole()
        whole.code("")
        code.lines.forEach { whole.add(it) }
        val slices = code.lines.chunked(CodeSlice)
        slices.forEachIndexed { index, lines ->
            emit(if (index == 0) Shape.Block else Shape.Joined, code.apart) {
                MdBlock.Code(null, lines.joinToString("\n"), index * CodeSlice, index == slices.lastIndex, true, whole, it, MdRange(code.start, code.end))
            }
        }
    }

    private fun closeMath(math: Leaf.Until, end: String) {
        leaf = null
        val lines = math.lines.drop(1).map { it.text }.let { if (it.isEmpty()) it else it.dropLast(1) + end }
        val source = MdRange(math.lines[0].start + math.lines[0].first, math.lines.last().end)
        emit(Shape.Block, math.apart) { MdBlock.Math(lines.joinToString("\n").trim(), true, it, source) }
    }

    // HTML

    /** Handles tags that make blocks. False when the line has none outside code. */
    private fun tags(line: MarkdownLine, held: Int): Boolean {
        val text = line.text
        val found = blockTag.findAll(text).filter { !inCode(text, it.range.first) }.toList()
        if (found.isEmpty()) return false
        if (text.substring(0, found[0].range.first).isBlank()) {
            closeLeaf()
            popTo(held)
        }
        var at = 0
        for ((index, tag) in found.withIndex()) {
            if (tag.range.first < at) continue
            val before = text.substring(at, tag.range.first)
            if (before.isNotBlank()) words(MarkdownLine(before.trimStart(), line.start + at), if (index == 0) held else frames.size)
            at = tag.range.last + 1
            val closes = tag.groupValues[1] == "/"
            when (tag.groupValues[2].lowercase()) {
                "details" -> if (!closes) {
                    val starts = before.isBlank() && (index == 0 || text.substring(0, tag.range.first).replace(anyTag, "").isBlank())
                    if (starts) {
                        closeLeaf()
                        title()
                        frames.last().list = null
                        val start = line.start + tag.range.first
                        frames += Frame(Kind.Fold, start, fold = MdFold(options.document.orEmpty(), start, openWord.containsMatchIn(tag.value)))
                        untitled = frames.last()
                    } else {
                        closeLeaf()
                        plainFolds++
                    }
                } else {
                    closeLeaf()
                    title()
                    val fold = frames.indexOfLast { it.kind == Kind.Fold }
                    if (plainFolds > 0) plainFolds-- else if (fold != -1) popTo(fold)
                }
                "summary" -> if (!closes && untitled != null) {
                    val summary = Leaf.Summary(StringBuilder(), untitled!!.start, line.end)
                    leaf = summary
                    summary(summary, line.from(at))
                    return true
                } else {
                    val end = text.indexOf("</summary", at, ignoreCase = true)
                    if (!closes && end != -1) {
                        closeLeaf()
                        words(MarkdownLine("**" + text.substring(at, end).trim() + "**", line.start + at), frames.size)
                        at = end
                    }
                    closeLeaf()
                }
                else -> closeLeaf()
            }
            afterTag = true
        }
        if (at < text.length && text.substring(at).isNotBlank()) {
            val rest = line.from(at)
            read(MarkdownLine(rest.content, rest.start + rest.first), frames.size)
        }
        return true
    }

    private fun summary(now: Leaf.Summary, line: MarkdownLine) {
        val end = line.text.indexOf("</summary", ignoreCase = true)
        now.end = line.end
        if (end == -1) {
            now.text.append(line.text).append(' ')
            return
        }
        now.text.append(line.text, 0, end)
        leaf = null
        title(decodeEntities(withoutTags(now.text.toString(), anyTag)).trim(), now.end)
        val close = line.text.indexOf('>', end)
        afterTag = true
        if (close != -1 && close + 1 < line.text.length) read(line.from(close + 1), frames.size)
        afterTag = true
    }

    /** Gives out the head of a section whose name has come, or never will. */
    private fun title(name: String = "", end: Int = -1) {
        val frame = untitled ?: return
        untitled = null
        val at = frames.indexOf(frame)
        if (at == -1) return
        // The head stands outside the section it opens.
        val inner = frames.subList(at, frames.size).toList()
        while (frames.size > at) frames.removeAt(frames.size - 1)
        val source = MdRange(frame.start, maxOf(end, frame.start))
        emit(Shape.Block, takeBlank(), name) { MdBlock.Fold(frame.fold!!, name.ifEmpty { threadWords.details() }, it, source) }
        frames += inner
    }

    // Closing

    private fun standsApart(leaf: Leaf) {
        leaf.apart = takeBlank()
        frames.last().list = null
    }

    private fun takeBlank(): Boolean = blank.also { blank = false }

    private fun closeLeaf() {
        when (val now = leaf) {
            null -> {}
            is Leaf.Paragraph -> closeParagraph(now)
            is Leaf.Indented -> closeIndented(now)
            is Leaf.Fence -> closeFence(now, closed = false)
            is Leaf.Table -> {
                leaf = null
                if (isFork) now.whole.preview(now.rows.drop(now.added).map { row -> row.joinToString("\t") { inline(it).spans.plain() } }, now.sources.drop(now.added)) else now.whole.settle()
                emitTable(now, last = true)
            }
            is Leaf.Until -> closeUntil(now)
            is Leaf.Summary -> {
                leaf = null
                title(decodeEntities(withoutTags(now.text.toString(), anyTag)).trim(), now.end)
            }
        }
    }

    private fun closeUntil(now: Leaf.Until) {
        leaf = null
        if (!live) {
            readAgain(now)
            closeLeaf()
            return
        }
        if (now.what != What.Math && now.what != What.TexMath) return
        val source = MdRange(now.lines[0].start + now.lines[0].first, now.lines.last().end)
        val tex = now.lines.drop(1).joinToString("\n") { it.text }.trim().trimEnd('$', '\\')
        if (tex.isNotEmpty()) emit(Shape.Block, now.apart) { MdBlock.Math(tex, false, it, source) }
    }

    private fun popTo(count: Int) {
        while (frames.size > count) {
            val frame = frames.last()
            if (frame === untitled) title()
            if (!frame.used && (frame.kind == Kind.Item || frame.kind == Kind.Footnote)) {
                emit(Shape.Text, false) { MdBlock.Paragraph(emptyList(), it, MdRange(frame.start, frame.start)) }
            }
            frames.removeAt(frames.size - 1)
        }
    }

    /** Ends the text here. */
    fun finish() {
        ending = true
        closeLeaf()
        popTo(1)
    }

    // Placing

    private enum class Shape { Text, Heading, Block, Joined }

    /** Returns where the block is in the store. */
    private fun emit(shape: Shape, apart: Boolean, words: String = "", level: Int = 0, make: (MdPlace) -> MdBlock): Int {
        if (untitled != null) title()
        val inner = frames.subList(1, frames.size)
        val top = inner.firstOrNull { it.kind != Kind.Fold }
        if (top == null || !top.used && !top.continues) directions = IntArray(3)
        val joined = inner.indices.takeWhile { it < heldBy.size && heldBy[it] === inner[it] }.size
        val before = previous
        val gap = when {
            shape == Shape.Joined -> MdGap.Joined
            before == null -> MdGap.None
            shape == Shape.Heading -> if (before is MdBlock.Heading) MdGap.AfterHeading else if (level <= 2) MdGap.Section else MdGap.Subsection
            before is MdBlock.Heading -> MdGap.AfterHeading
            before is MdBlock.AlertTitle || before is MdBlock.Fold -> MdGap.Tight
            shape == Shape.Block || before !is MdBlock.Paragraph -> MdGap.Block
            !apart && inner.any { it.kind == Kind.Item && !it.used } && before.place.containers.any { it is MdContainer.Item } -> MdGap.Tight
            else -> MdGap.Paragraph
        }
        val place = MdPlace(inner.mapNotNull { it.describe() }, gap, joined, rtl(words))
        val block = make(place)
        inner.forEach { it.used = true }
        heldBy = inner.toList()
        previous = block
        store.add(block)
        return store.size - 1
    }

    /** A paragraph follows its own words. Inside a list or quote, all the words so far decide together. */
    private fun rtl(words: String): Boolean {
        val own = textDirection(words)
        if (own != null) directions[if (own == TextDirection.Rtl) 1 else 0]++
        if (directions[1] == 0) return false
        val before = directions[2] == 1
        return (if (directions[0] == directions[1]) before else directions[1] > directions[0]).also { directions[2] = if (it) 1 else 0 }
    }

    /** Where the Markdown of a block starts: at the marker when it is the first in its container. */
    private fun startOf(line: MarkdownLine): Int {
        val fresh = frames.firstOrNull { it.kind != Kind.Root && it.kind != Kind.Fold && !it.used }
        return minOf(fresh?.start ?: Int.MAX_VALUE, line.start + line.first)
    }

    private companion object {
        const val CodeSlice = 40
        const val TableSlice = 30

        val headerLine = Regex("""^[A-Za-z_"'][^:]*:|^#|^\s*$""")
        val heading = Regex("""^(#{1,6})(?:[ \t]+(.*?))??(?:[ \t]+#+)?[ \t]*$""")
        val fence = Regex("""^(`{3,}(?=[^`]*$)|~{3,})(.*)$""")
        val underline = Regex("""^(?:=+|-+)[ \t]*$""")
        val rule = Regex("""^(?:(?:-[ \t]*){3,}|(?:\*[ \t]*){3,}|(?:_[ \t]*){3,})$""")
        val listItem = Regex("""^([-+*]|(\d{1,9})[.)])(?=[ \t]|$)""")
        val footnote = Regex("""^\[\^([^\]\s\[]{1,200})]:[ \t]*""")
        val alertMark = Regex("""^\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]$""", RegexOption.IGNORE_CASE)
        val definitionStart = Regex("""^\[[^\]\n]{1,200}]:""")
        val taskMark = Regex("""^\[([ xX])][ \t\n]+(?=\S)""")
        val undecided = Regex("""^(?:[-*+_=]{1,}|(?:[-*_] ?){2,}|\d{1,9}[.)]?|#{1,6}|`{1,}|~{1,}|\|[\s|:-]*|\$\$?|\\\[?|\[|!|<)$""")
        val openTag = Regex("""^<(?:[A-Za-z/!])""")
        val partialDivider = Regex("""^[ \t|:-]+$""")
        val partialAlert = Regex("""^\[(?:![A-Za-z]*]?)?$""")
        val partialTask = Regex("""^\[[ xX]?]?$""")
        val anyTag = Regex("""<(?:[^>"']|"[^"]*"|'[^']*')*>""")
        val blockTag = Regex("""<(/?)(details|summary|p|div)(?=[\s/>])(?:[^>"']|"[^"]*"|'[^']*')*>""", RegexOption.IGNORE_CASE)
        val openWord = Regex("""\sopen(?=[\s=/>])""", RegexOption.IGNORE_CASE)

        fun inCode(text: String, at: Int): Boolean {
            var ticks = 0
            var index = 0
            while (index < at) {
                if (text[index] != '`') {
                    index++
                    continue
                }
                val start = index
                while (index < text.length && text[index] == '`') index++
                val run = index - start
                val end = closingTicks(text, index, run)
                if (end == -1) continue
                if (at < end) return true
                index = end + run
                ticks++
            }
            return false
        }

        fun closingTicks(text: String, from: Int, run: Int): Int {
            var at = from
            while (at < text.length) {
                if (text[at] != '`') {
                    at++
                    continue
                }
                val start = at
                while (at < text.length && text[at] == '`') at++
                if (at - start == run) return start
            }
            return -1
        }

        /** The alignments of a table's second row, or null when it is not one. */
        fun divider(text: String): List<MdAlign?>? {
            val row = text.trim()
            if ('-' !in row || '|' !in row && ':' !in row || row.any { it != '|' && it != '-' && it != ':' && it != ' ' && it != '\t' }) return null
            return row.removePrefix("|").removeSuffix("|").split('|').map { cell ->
                val mark = cell.trim()
                if (mark.isEmpty() || mark.trim(':').let { it.isEmpty() || it.any { dash -> dash != '-' } }) return null
                val left = mark.startsWith(':')
                val right = mark.endsWith(':')
                if (left && right) MdAlign.Center else if (right) MdAlign.End else if (left) MdAlign.Start else null
            }
        }
    }

    /** The cells of a row. A bar in a formula or after a backslash does not part cells. */
    private fun cells(line: String): List<String> {
        val row = line.trim()
        val cells = ArrayList<String>()
        val cell = StringBuilder()
        var at = if (row.startsWith("|")) 1 else 0
        while (at < row.length) {
            val next = row.getOrNull(at + 1)
            when {
                row[at] == '\\' && next == '|' -> {
                    cell.append('|')
                    at++
                }
                row[at] == '\\' && next == '(' && options.math && row.indexOf("\\)", at) != -1 -> {
                    val end = row.indexOf("\\)", at) + 2
                    cell.append(row, at, end)
                    at = end - 1
                }
                row[at] == '\\' && next != null -> {
                    cell.append(row[at]).append(next)
                    at++
                }
                row[at] == '|' -> {
                    cells += cell.toString().trim()
                    cell.setLength(0)
                    if (at == row.length - 1) return cells
                }
                else -> cell.append(row[at])
            }
            at++
        }
        cells += cell.toString().trim()
        return cells
    }
}

private fun mediaKind(url: String): MdMediaKind = markdownMediaKind(url) ?: MdMediaKind.Image
