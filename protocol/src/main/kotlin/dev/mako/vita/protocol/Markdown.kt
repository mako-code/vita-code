package dev.mako.vita.protocol

/** Characters of the Markdown text a block was read from: [start] until [end]. */
data class MdRange(val start: Int, val end: Int)

/** GitHub's callouts. */
enum class MdAlert {
    Note, Tip, Important, Warning, Caution;

    val title: String get() = when (this) {
        Note -> threadWords.alertNote()
        Tip -> threadWords.alertTip()
        Important -> threadWords.alertImportant()
        Warning -> threadWords.alertWarning()
        Caution -> threadWords.alertCaution()
    }
}

/** A `<details>` section. Equal values are the same section, so a screen can remember which ones are open. */
data class MdFold(val document: String, val start: Int, val openAtFirst: Boolean)

/** What stands before the first line of a list item. */
sealed interface MdMarker {
    data class Bullet(val level: Int) : MdMarker
    data class Number(val text: String) : MdMarker

    /** [at] is where the `[ ]` stands in the source. */
    data class Task(val checked: Boolean, val at: Int) : MdMarker
}

/** Something a block sits inside. */
sealed interface MdContainer {
    data class Quote(val alert: MdAlert? = null) : MdContainer

    /** [marker] is set only on the first block of the item. [chars] is the marker's length, 3 for a task, and sets the indent. */
    data class Item(val marker: MdMarker?, val chars: Int) : MdContainer

    /** The text of a footnote. [label] is set only on its first block. */
    data class Footnote(val label: String?) : MdContainer

    /** The body of a folded section. Hidden while the section is closed. */
    data class Fold(val fold: MdFold) : MdContainer
}

/** The space above a block, as a kind. The screen decides how much that is. */
enum class MdGap {
    /** The first block of the text. */
    None,

    /** Continues the block above without a seam. */
    Joined,

    /** The next item of a list without blank lines. */
    Tight,
    Paragraph,

    /** Around code, tables, images and rules. */
    Block,
    AfterHeading,
    Section,
    Subsection,
}

/** Where a block sits. */
data class MdPlace(
    /** From the outermost to the innermost. */
    val containers: List<MdContainer> = emptyList(),
    val gap: MdGap = MdGap.None,
    /** How many of the outer [containers] also hold the block above, so their bars run on through the gap. */
    val joined: Int = 0,
    val rtl: Boolean = false,
)

/** Words with one look. The texts of a block's spans, put together, are its plain text. */
data class MdSpan(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val strike: Boolean = false,
    val code: Boolean = false,
    /** Where the words lead. Empty while a link that is still arriving has no target yet. */
    val link: String? = null,
    /** [text] is TeX. */
    val math: Boolean = false,
    /** A formula set large, though it stands inside a line. */
    val display: Boolean = false,
    /** An image inside a line. [text] is its description. */
    val image: String? = null,
    /** [text] is the label of a footnote. */
    val note: Boolean = false,
)

enum class MdMediaKind { Image, Video, Audio }

enum class MdAlign { Start, Center, End }

/** A column of a table: its alignment, its widest cell and longest word in any slice, and whether any cell holds code or a link. */
data class MdColumn(val align: MdAlign?, val widest: List<MdSpan>, val longestWord: String, val hasCode: Boolean = false, val hasLinks: Boolean = false)

/**
 * All of a code block or table that was cut into slices. The slices of one block share this object,
 * also while the block is still growing.
 */
class MdWhole internal constructor() {
    private val plain = StringBuilder()
    private val source = StringBuilder()
    private var tail = ""
    private var sourceTail = ""
    private var info: String? = null
    private var made: String? = null

    private var finishedLines = 0
    private var previewLines = 0

    /** Logical lines including the current preview. Even an empty code block has one line. */
    val lineCount: Int
        @Synchronized get() = (finishedLines + previewLines).coerceAtLeast(1)

    /** The longest line, in characters. */
    @Volatile var longestLine = 0
        private set

    /** Room for what a screen shares between the slices, such as how far they are scrolled. */
    @Volatile var shared: Any? = null

    /** What Copy copies. */
    val text: String
        @Synchronized get() = made ?: (plain.toString() + tail).also { made = it }

    val markdown: String
        @Synchronized get() = info?.let { fencedCode(text, it) } ?: (source.toString() + sourceTail)

    @Synchronized internal fun code(info: String) {
        this.info = info
    }

    @Synchronized internal fun add(line: String, markdown: String? = null) {
        settle()
        if (longestLine > 0 || plain.isNotEmpty()) plain.append('\n')
        plain.append(line)
        finishedLines++
        if (markdown != null) {
            if (source.isNotEmpty()) source.append('\n')
            source.append(markdown)
        }
        // An empty first line still counts as a line.
        longestLine = maxOf(longestLine, line.length, 1)
    }

    /** What has arrived of the lines after the last finished one. */
    @Synchronized internal fun preview(lines: List<String>, markdown: List<String>? = null) {
        settle()
        if (lines.isEmpty()) return
        previewLines = lines.size
        tail = lines.joinToString("\n", if (longestLine > 0) "\n" else "")
        if (markdown != null) sourceTail = markdown.joinToString("\n", if (source.isNotEmpty()) "\n" else "")
    }

    @Synchronized internal fun settle() {
        made = null
        previewLines = 0
        tail = ""
        sourceTail = ""
    }

    override fun equals(other: Any?) = this === other || other is MdWhole && other.text == text && other.markdown == markdown

    override fun hashCode() = 0
}

private val ticks = Regex("`+")

/** [code] as a fenced block, with a fence longer than any run of backticks inside it. */
fun fencedCode(code: String, info: String): String {
    val longest = ticks.findAll(code).maxOfOrNull { it.value.length } ?: 0
    val fence = "`".repeat(maxOf(3, longest + 1))
    return "$fence$info\n$code\n$fence"
}

/**
 * One piece of a rendered text, small enough to be a list item of its own. A paragraph inside a
 * list inside a quote is one block that names what it sits in.
 */
sealed interface MdBlock {
    val place: MdPlace

    /** The lines of the text this came from. Blocks cut from one table or fence share the range up to their own end. */
    val source: MdRange

    /** What marks, taps and reading aloud count in. */
    val plainText: String

    data class Heading(val level: Int, val text: List<MdSpan>, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText = text.plain()
    }

    data class Paragraph(val text: List<MdSpan>, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText = text.plain()
    }

    /** The name above a callout. */
    data class AlertTitle(val alert: MdAlert, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText get() = alert.title
    }

    /** The line that opens and closes a section. The blocks inside carry the same [fold] in their containers. */
    data class Fold(val fold: MdFold, val summary: String, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText get() = summary
    }

    /** A few dozen lines of a code block. */
    data class Code(
        val language: String?,
        val code: String,
        /** The number of the slice's first line, from 0. */
        val firstLine: Int,
        val last: Boolean,
        /** Only the last slice can say that the end fence has arrived. */
        val closed: Boolean,
        val whole: MdWhole,
        override val place: MdPlace = MdPlace(),
        override val source: MdRange = NoRange,
    ) : MdBlock {
        val first get() = firstLine == 0
        override val plainText get() = code
    }

    /** A Mermaid diagram. It is drawn once [closed]. */
    data class Diagram(val code: String, val closed: Boolean, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText get() = code
    }

    /** A formula on its own lines. It is set once [closed]. */
    data class Math(val tex: String, val closed: Boolean, override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText get() = tex
    }

    /** A few dozen rows of a table. [header] is empty in every slice but the first. */
    data class Table(
        val columns: List<MdColumn>,
        val header: List<List<MdSpan>>,
        val rows: List<List<List<MdSpan>>>,
        /** The number of the slice's first row, from 0. */
        val firstRow: Int,
        val last: Boolean,
        val whole: MdWhole,
        override val place: MdPlace = MdPlace(),
        override val source: MdRange = NoRange,
    ) : MdBlock {
        val first get() = firstRow == 0

        /** Cells are parted by tabs and rows by line ends. */
        override val plainText: String = buildString {
            val all = if (header.isEmpty()) rows else listOf(header) + rows
            all.forEachIndexed { index, row ->
                if (index > 0) append('\n')
                row.forEachIndexed { at, cell -> if (at > 0) append('\t'); cell.forEach { append(it.text) } }
            }
        }
    }

    /** An image, video or sound on a line of its own. */
    data class Media(
        val url: String,
        val alt: String,
        val kind: MdMediaKind,
        val link: String? = null,
        override val place: MdPlace = MdPlace(),
        override val source: MdRange = NoRange,
    ) : MdBlock {
        override val plainText get() = alt
    }

    data class Rule(override val place: MdPlace = MdPlace(), override val source: MdRange = NoRange) : MdBlock {
        override val plainText get() = ""
    }
}

private val NoRange = MdRange(0, 0)

internal fun List<MdSpan>.plain(): String = if (size == 1) this[0].text else buildString { this@plain.forEach { append(it.text) } }

/** The sections this block is hidden in unless all of them are open. */
val MdBlock.folds: List<MdFold> get() = if (place.containers.isEmpty()) emptyList() else place.containers.mapNotNull { (it as? MdContainer.Fold)?.fold }

/** The authored Markdown of the blocks from [first] to [last]. */
fun markdownOf(source: String, first: MdBlock, last: MdBlock = first): String =
    source.substring(first.source.start.coerceIn(0, source.length), last.source.end.coerceIn(first.source.start.coerceIn(0, source.length), source.length))

data class MdOptions(
    /** Reads `$…$`, `\(…\)`, `$$…$$`, `\[…\]` and math fences as formulas. */
    val math: Boolean = true,
    /** Every line end of the text is one on screen, and indents stay, as people type them in a message. */
    val keepBreaks: Boolean = false,
    /** `~one~` strikes out like `~~two~~`. Off for text people typed, where `~/a and ~/b` are paths. */
    val singleTilde: Boolean = true,
    /** Turns file paths in inline code and in prose into links. */
    val files: Boolean = true,
    /** What the host says about paths like `C:\work`. Only false leaves them as text. */
    val windowsDrivePaths: Boolean? = null,
    /** Reads tags, and leaves out those that show nothing. Off for text people typed, where `<button>` is a word. */
    val html: Boolean = true,
    /** Skips a YAML header at the very start, which files have. An answer that begins with `---` begins with a rule. */
    val frontmatter: Boolean = false,
    /** Tells the folded sections of different texts apart. Taken from the text when null. */
    val document: String? = null,
) {
    companion object {
        /** For messages people typed. */
        val Typed = MdOptions(math = false, keepBreaks = true, singleTilde = false, html = false)
    }
}

/** Parses GitHub-flavoured Markdown that is complete. */
fun parseMarkdown(source: String): List<MdBlock> = parseMarkdown(source, MdOptions())

fun parseMarkdown(source: String, options: MdOptions): List<MdBlock> =
    MarkdownStream(if (options.document == null) options.copy(document = "${source.length}:${source.hashCode()}") else options).update(source, finished = true)
