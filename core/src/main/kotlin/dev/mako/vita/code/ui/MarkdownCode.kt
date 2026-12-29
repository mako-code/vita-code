package dev.mako.vita.code.ui

import android.content.Context
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.icon.MovingIcon
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.CodeLexer
import dev.mako.vita.protocol.CodeLine
import dev.mako.vita.protocol.CodeToken
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdSpan
import dev.mako.vita.protocol.MdWhole
import dev.mako.vita.protocol.codeLexer
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The size of a slice of code that is colored on its own. The parser cuts at the same place. */
private const val QuickLines = 6

/** Longer code shows its beginning and a way to all of it, so that it does not push the answer away. */
const val ShownLines = 14

/** Fewer hidden lines than this are not worth a tap. */
const val LinesToSpare = 4

/** What the slices of one code block share: how far they are scrolled, whether lines wrap, and what the lexer found. */
internal class CodeShared(private val whole: MdWhole, private val lexer: CodeLexer?) {
    private class Slice(val state: Int, val lines: List<String>, val found: List<CodeLine>)

    val scroll = ScrollState(0)

    /** Whether all of a long block is shown. It belongs to the block, so it stays when the reader scrolls away. */
    var open by mutableStateOf(false)

    /** How many lines there are, as far as they have arrived. */
    // Keep Copy lazy. Opening a folded file should never materialize its entire contents.
    var total by mutableIntStateOf(whole.lineCount)
    val long: Boolean get() = total > ShownLines + LinesToSpare

    /** Null follows the setting for all code. */
    var wrap by mutableStateOf<Boolean?>(null)

    private val slices = HashMap<Int, Slice>()

    val plain get() = lexer == null
    val isChange: Boolean = lexer != null && lexer === codeLexer("diff")

    /**
     * The colors of a slice if they are known, or if only a few lines are new since last time, as
     * while code is being written. Null when finding them takes long enough to do elsewhere.
     */
    @Synchronized
    fun quick(block: MdBlock.Code): List<CodeLine>? {
        if (lexer == null) return emptyList()
        val state = stateBefore(block.firstLine) ?: return null
        val lines = block.code.split('\n')
        val before = slices[block.firstLine]
        var same = 0
        if (before != null && before.state == state) {
            val end = minOf(lines.size, before.lines.size)
            while (same < end && before.lines[same] == lines[same]) same++
            if (same == end && before.lines.size == lines.size) return before.found
        }
        if (lines.size - same > QuickLines || lines.drop(same).sumOf { it.length } > 600) return null
        return read(block.firstLine, state, lines, same)
    }

    @Synchronized
    fun find(block: MdBlock.Code): List<CodeLine> {
        if (lexer == null) return emptyList()
        val state = stateBefore(block.firstLine) ?: readAbove(block)
        return read(block.firstLine, state, block.code.split('\n'), 0)
    }

    private fun stateBefore(line: Int): Int? {
        if (line == 0) return 0
        val above = slices[line - SliceLines] ?: return null
        return above.found.last().next.takeIf { above.lines.size == SliceLines }
    }

    /** The slices above were never on screen. */
    private fun readAbove(block: MdBlock.Code): Int {
        val lines = whole.text.split('\n')
        for (first in 0 until block.firstLine step SliceLines) {
            if (slices[first]?.lines?.size == SliceLines) continue
            read(first, stateBefore(first) ?: 0, lines.subList(first, minOf(first + SliceLines, lines.size)).toList(), 0)
        }
        return stateBefore(block.firstLine) ?: 0
    }

    private fun read(first: Int, state: Int, lines: List<String>, same: Int): List<CodeLine> {
        val found = ArrayList<CodeLine>(lines.size)
        if (same > 0) found += slices.getValue(first).found.subList(0, same)
        var now = if (same > 0) found.last().next else state
        for (index in same until lines.size) {
            // A line of minified code would take longer to color than anyone reads it.
            val line = if (lines[index].length > 2_000) CodeLine(IntArray(0), now) else lexer!!.line(lines[index], now)
            now = line.next
            found += line
        }
        slices[first] = Slice(state, lines, found)
        return found
    }

    companion object {
        const val SliceLines = 40

        fun of(block: MdBlock.Code): CodeShared = synchronized(block.whole) {
            block.whole.shared as? CodeShared ?: CodeShared(block.whole, codeLexer(block.language)).also { block.whole.shared = it }
        }
    }
}

private fun colored(code: String, found: List<CodeLine>, colors: VitaColors): AnnotatedString {
    if (found.isEmpty()) return AnnotatedString(code)
    val inks = CodeColors.onCard(colors)
    return buildAnnotatedString {
        append(code)
        var start = 0
        for (line in found) {
            repeat(line.size) { at ->
                val token = line.token(at)
                if (token != CodeToken.Function) addStyle(SpanStyle(color = inks.of(token)), start + line.start(at), (start + line.end(at)).coerceAtMost(code.length))
            }
            start = code.indexOf('\n', start).let { if (it == -1) code.length else it + 1 }
        }
    }
}

/** Colors code of any length at once. Longer code should go through [MarkdownBlock], which does it away from the main thread. */
fun highlight(code: String, language: String?, colors: VitaColors): AnnotatedString {
    val lexer = codeLexer(language)
    if (lexer == null || code.length > 20_000) return AnnotatedString(code)
    var state = 0
    return colored(code, code.split('\n').map { line -> lexer.line(line, state).also { state = it.next } }, colors)
}

/**
 * Colors code and lays out formulas ahead of time, so that blocks have them when they first show.
 * Meant for the blocks a screen is about to list. Without it they appear a moment later.
 */
suspend fun prepareMarkdown(context: Context, blocks: List<MdBlock>, colors: VitaColors) = withContext(Dispatchers.Default) {
    val ink = colors.ink.toArgb()
    suspend fun prepare(spans: List<MdSpan>) = spans.forEach { if (it.math) Formulas.load(context, it.text, it.display, ink) }
    for (block in blocks) when (block) {
        is MdBlock.Code -> CodeShared.of(block).run {
            // Later slices are hidden until expanded. Asking for the last one would
            // make the lexer walk the entire file just to establish its start state.
            if ((block.first || open) && quick(block) == null) find(block)
        }
        is MdBlock.Math -> if (block.closed) Formulas.load(context, block.tex, true, ink)
        is MdBlock.Paragraph -> prepare(block.text)
        is MdBlock.Heading -> prepare(block.text)
        is MdBlock.Table -> (listOf(block.header) + block.rows).forEach { row -> row.forEach { prepare(it) } }
        else -> {}
    }
}

@Composable
internal fun CodeBlock(block: MdBlock.Code, access: WordsAccess) {
    val colors = Vita.colors
    val shared = remember(block.whole) { CodeShared.of(block) }
    val style = Vita.type.code.copy(color = colors.ink, textDirection = androidx.compose.ui.text.style.TextDirection.Ltr)
    SideEffect { if (block.last) shared.total = block.firstLine + block.code.count { it == '\n' } + 1 }
    // Something that was looked for, or is being read, must not be hidden.
    if (access.marks.isNotEmpty() && !shared.open) SideEffect { shared.open = true }
    val cut = shared.long && !shared.open
    if (cut && !block.first) return
    val quick = remember(block.code, block.firstLine, shared) { shared.quick(block) }
    var found by remember(shared, block.firstLine) { mutableStateOf<Pair<String, List<CodeLine>>?>(null) }
    if (quick == null) LaunchedEffect(block.code, shared) { found = block.code to withContext(Dispatchers.Default) { shared.find(block) } }
    val lines = quick ?: found?.takeIf { it.first == block.code }?.second ?: emptyList()
    val words = remember(block.code, lines, colors, cut) {
        // Preserve the full lexer state for expansion, but build spans only for visible lines.
        val code = if (cut) block.code.substring(0, block.code.lineEnd(ShownLines)) else block.code
        Words.of(colored(code, if (cut) lines.take(ShownLines) else lines, colors))
    }
    val inks = remember(colors) { CodeColors.onCard(colors) }
    val isChange = shared.isChange
    var layout by remember { mutableStateOf<TextLayoutResult?>(null, neverEqualPolicy()) }

    val wrap = shared.wrap ?: Vita.appearance.codeWordBreak
    val menu = rememberCopyMenu(
        block.language ?: say(R.string.core_text_code), { block.whole.text }, { block.whole.markdown },
        Act(say(R.string.core_menu_wrap), say(if (wrap) R.string.core_on else R.string.core_off), Icons.Wrap, done = say(if (wrap) R.string.core_off else R.string.core_on)) { shared.wrap = !wrap },
        selectAct(block.language ?: say(R.string.core_text_code)) { block.whole.text },
    )
    val top = if (block.first) 16.dp else 0.dp
    val ends = block.last || cut
    val bottom = if (ends) 16.dp else 0.dp
    // Code reads from the left in any text.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(Modifier.fillMaxWidth().menuOrigin(menu.origin).background(colors.raised, RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom))) {
            if (block.first) CodeHead(block.language ?: say(R.string.core_text_code), wrap, { shared.wrap = !wrap }, { block.whole.text }, menu.open)
            // Slices are as wide as the longest line of the whole, so that they scroll as one.
            val widest = if (wrap) 0.dp else codeWidth(block.whole.longestLine)
            Box(
                Modifier.fillMaxWidth().holdFor(menu.open).then(if (isChange) Modifier.drawBehind { layout?.let { changes(it, inks) } } else Modifier).then(if (wrap) Modifier else Modifier.horizontalScroll(shared.scroll))
                    .padding(start = 16.dp, end = 16.dp, bottom = if (ends && !shared.long) 14.dp else 0.dp),
            ) {
                val inCode = WordsAccess(access.marks, access.live, colors.raised, null) { layout = it; access.onTextLayout?.invoke(it) }
                TextSurface(words, style, Modifier.widthIn(min = widest), inCode, 0, null, softWrap = wrap)
            }
            if (shared.long && ends) MoreLines(shared.open, shared.total) { shared.open = !shared.open }
        }
    }
}

private fun String.lineEnd(lines: Int): Int {
    var at = -1
    repeat(lines) { at = indexOf('\n', at + 1).also { if (it < 0) return length } }
    return at
}

/** Tints whole lines of a change, across the block and not only behind their words. */
private fun DrawScope.changes(layout: TextLayoutResult, inks: CodeColors) {
    val text = layout.layoutInput.text.text
    for (line in 0 until layout.lineCount) {
        // A wrapped line belongs to the one it began in.
        val start = text.lastIndexOf('\n', (layout.getLineStart(line) - 1).coerceAtLeast(0)).let { if (layout.getLineStart(line) == 0) 0 else it + 1 }
        val color = when {
            text.startsWith("+++", start) || text.startsWith("---", start) -> continue
            text.startsWith("+", start) -> inks.addedLine
            text.startsWith("-", start) -> inks.removedLine
            else -> continue
        }
        drawRect(color, Offset(0f, layout.getLineTop(line)), Size(size.width, layout.getLineBottom(line) - layout.getLineTop(line)))
    }
}

/** The end of code that is longer than it is worth showing at once. */
@Composable
fun MoreLines(open: Boolean, total: Int, onToggle: () -> Unit) {
    Text(
        if (open) say(R.string.core_text_show_less) else say(R.string.core_text_show_all, NumberFormat.getIntegerInstance().format(total)), Vita.type.label,
        Modifier.press(onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 14.dp), color = Vita.colors.muted, maxLines = 1,
    )
}

@Composable
internal fun codeWidth(characters: Int): Dp {
    val measurer = rememberTextMeasurer(1)
    val style = Vita.type.code
    val density = LocalDensity.current
    val one = remember(style, density) { measurer.measure("0".repeat(20), style).size.width / 20f }
    return with(density) { (one * characters.coerceAtMost(2_000)).toDp() }
}

internal const val WrapIcon = Icons.Wrap

/** The name of the language, and quiet buttons that only show what they do when needed. */
@Composable
private fun CodeHead(name: String, wrap: Boolean, onWrap: () -> Unit, code: () -> String, menu: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(name, Vita.type.small, Modifier.weight(1f).holdFor(menu).padding(vertical = 12.dp), color = Vita.colors.muted, maxLines = 1)
        QuietButton(WrapIcon, say(R.string.core_text_wrap_lines), tint = if (wrap) Vita.colors.ink else Vita.colors.faint, state = if (wrap) say(R.string.core_text_on) else say(R.string.core_text_off), onClick = onWrap)
        CopyButton(say(R.string.core_text_copy_code), code)
    }
}

@Composable
internal fun QuietButton(icon: String, label: String, tint: androidx.compose.ui.graphics.Color = Vita.colors.faint, state: String? = null, onClick: () -> Unit) {
    Box(
        Modifier.semantics {
            contentDescriptionOf(label)
            if (state != null) stateDescription = state
        }.press(onClick = onClick).padding(14.dp),
    ) { MovingIcon(icon, size = 20.dp) { tint } }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.contentDescriptionOf(label: String) = set(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription, listOf(label))

/** Turns into a check for a moment after copying. */
@Composable
internal fun CopyButton(label: String, text: () -> String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(0) }
    if (copied > 0) LaunchedEffect(copied) {
        delay(1_400)
        copied = 0
    }
    QuietButton(if (copied > 0) Icons.Check else Icons.Copy, label, tint = if (copied > 0) Vita.colors.ink else Vita.colors.faint) {
        copyText(context, text())
        copied++
    }
}
