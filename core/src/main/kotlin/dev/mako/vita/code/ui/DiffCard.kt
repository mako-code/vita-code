package dev.mako.vita.code.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.CodeToken
import dev.mako.vita.protocol.codeLexer
import dev.mako.vita.protocol.review.PeekFile
import dev.mako.vita.protocol.review.PeekKind
import dev.mako.vita.protocol.review.PeekLine
import java.text.NumberFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Lines of one piece. Small enough to be laid out within a frame. */
private const val PieceLines = 40

/** Colors every line as code of its language, behind a sign that says what happened to it. */
private fun written(lines: List<PeekLine>, path: String, inks: CodeColors): AnnotatedString {
    val lexer = codeLexer(path.substringAfterLast('/').substringAfterLast('.', "").lowercase().ifEmpty { null })
    // What was removed and what was added are two texts, and each goes on where its last line ended.
    var old = 0
    var new = 0
    return buildAnnotatedString {
        lines.forEachIndexed { index, line ->
            if (index > 0) append('\n')
            val (sign, color) = when (line.kind) {
                PeekKind.Added -> "+ " to inks.mint
                PeekKind.Removed -> "- " to inks.rose
                PeekKind.Same -> "  " to inks.quiet
                PeekKind.Gap -> "⋯" to inks.number
            }
            withStyle(SpanStyle(color)) { append(sign) }
            val from = length
            val text = if (line.text.length > 2_000) line.text.take(2_000) + "…" else line.text
            // Lines that stayed are there to find one's way, so they step back.
            if (line.kind == PeekKind.Same) withStyle(SpanStyle(inks.quiet)) { append(text) } else append(text)
            if (lexer == null || line.text.length > 2_000 || line.kind == PeekKind.Gap) return@forEachIndexed
            val found = lexer.line(line.text, if (line.kind == PeekKind.Removed) old else new)
            if (line.kind != PeekKind.Added) old = found.next
            if (line.kind != PeekKind.Removed) new = found.next
            if (line.kind != PeekKind.Same) repeat(found.size) { at ->
                // Green and red already mean something here.
                val token = found.token(at).let { if (it == CodeToken.Text) CodeToken.Number else it }
                if (token != CodeToken.Function) addStyle(SpanStyle(inks.of(token)), from + found.start(at), from + found.end(at))
            }
        }
    }
}

/** A few changed lines. The tint goes from edge to edge and stands still while the words are scrolled. */
@Composable
private fun DiffLines(lines: List<PeekLine>, path: String, scroll: ScrollState?, modifier: Modifier = Modifier, widest: Dp = 0.dp) {
    val colors = Vita.colors
    val inks = remember(colors) { CodeColors.onCard(colors) }
    val plain = remember(lines, inks) { written(lines, "", inks) }
    val text by produceState(plain, lines, path, inks) {
        value = if (lines.size <= PieceLines) written(lines, path, inks) else { value = plain; withContext(Dispatchers.Default) { written(lines, path, inks) } }
    }
    val shown = if (text.length == plain.length && text.text == plain.text) text else plain
    var layout by remember { mutableStateOf<TextLayoutResult?>(null, neverEqualPolicy()) }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier.fillMaxWidth().drawBehind {
                val now = layout ?: return@drawBehind
                for (line in 0 until minOf(now.lineCount, lines.size)) {
                    val tint = when (lines[line].kind) { PeekKind.Added -> inks.addedLine; PeekKind.Removed -> inks.removedLine; else -> continue }
                    drawRect(tint, Offset(0f, now.getLineTop(line)), Size(size.width, now.getLineBottom(line) - now.getLineTop(line)))
                }
            }.then(if (scroll != null) Modifier.horizontalScroll(scroll) else Modifier).padding(horizontal = 16.dp),
        ) { BasicText(shown, Modifier.widthIn(min = widest), style = Vita.type.code.copy(color = colors.ink), onTextLayout = { layout = it }, softWrap = false, overflow = if (scroll == null) TextOverflow.Clip else TextOverflow.Visible) }
    }
}

/**
 * What changed in one file: its name with the counts, the lines, and all of them on a tap.
 *
 * @param head false where the name already stands above it.
 */
@Composable
fun DiffCard(file: PeekFile, modifier: Modifier = Modifier, head: Boolean = true, onOpen: (() -> Unit)? = null) {
    val colors = Vita.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val long = file.lines.size > ShownLines + LinesToSpare
    val lines = remember(file, open, long) { if (long && !open) file.lines.take(ShownLines) else file.lines }
    val scroll = rememberScrollState()
    Column(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(colors.raised)) {
        if (head) CardHead(file.path.substringAfterLast('/'), onOpen, { file.lines.filter { it.kind != PeekKind.Gap && it.kind != PeekKind.Removed }.joinToString("\n") { it.text } }) {
            val count = remember(LocalConfiguration.current.locales) { NumberFormat.getIntegerInstance() }
            val inks = remember(colors) { CodeColors.onCard(colors) }
            if (file.additions > 0) Text("+${count.format(file.additions)}", Vita.type.small, color = inks.mint, maxLines = 1)
            if (file.deletions > 0) Text("−${count.format(file.deletions)}", Vita.type.small, color = inks.rose, maxLines = 1)
        }
        if (lines.size <= PieceLines * 3) DiffLines(lines, file.path, scroll, Modifier.padding(top = if (head) 0.dp else 12.dp, bottom = if (long) 0.dp else 12.dp))
        else {
            val pieces = remember(lines) { lines.chunked(PieceLines) }
            // Every piece sets the limit of the same scroll, including pieces with only short lines.
            val widest = codeWidth(remember(lines) { lines.maxOf { it.text.length } + 2 })
            LazyColumn(Modifier.heightIn(max = 520.dp)) { itemsIndexed(pieces, key = { index, _ -> index }) { _, piece -> DiffLines(piece, file.path, scroll, widest = widest) } }
        }
        if (long) MoreLines(open, file.lines.size) { open = !open }
    }
}

/** The line above code or a change: what it is, and copying it. */
@Composable
internal fun CardHead(name: String, onOpen: (() -> Unit)?, copy: () -> String, facts: @Composable () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 2.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).then(if (onOpen != null) Modifier.press(onClick = onOpen) else Modifier).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(name, Vita.type.small, Modifier.weight(1f, fill = false), color = Vita.colors.muted, maxLines = 1)
            facts()
        }
        CopyButton(say(R.string.core_text_copy_code), copy)
    }
}

/** The first [count] lines of a change, for a glance at what is being written right now. Its height is that of [count] lines, whatever is in them. */
@Composable
fun DiffGlance(file: PeekFile, modifier: Modifier = Modifier, count: Int = 3) {
    val lines = remember(file, count) {
        // Without the indentation they share, the words begin where the eye is.
        val first = file.first(count).map { it.copy(text = it.text.replace("\t", "    ")) }
        val shared = first.filter { it.text.isNotBlank() }.minOfOrNull { line -> line.text.indexOfFirst { it != ' ' } } ?: 0
        first.map { it.copy(text = it.text.drop(shared)) } + List(count - first.size) { PeekLine(PeekKind.Same, "") }
    }
    Box(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Vita.colors.raised).padding(vertical = 9.dp)) { DiffLines(lines, file.path, null) }
}
