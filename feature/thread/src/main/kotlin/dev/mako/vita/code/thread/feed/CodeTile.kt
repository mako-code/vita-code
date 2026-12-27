package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.LineHeightStyle
import dev.mako.vita.code.ui.DiffCard
import dev.mako.vita.code.ui.LinesToSpare
import dev.mako.vita.code.ui.MoreLines
import dev.mako.vita.code.ui.ShownLines
import dev.mako.vita.protocol.review.peekFiles
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.highlight
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Keeps the full height of a line above the first and below the last one too, so that texts below each other go on in one rhythm. */
internal val EvenLines = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None)

/** Lines of one piece. Small enough to be laid out within a frame. */
private const val PieceLines = 40

@Immutable
private class Pieces(val list: List<AnnotatedString>)

/** Text of any length in a box of limited height: shown plain at once, and colored when that is ready. */
@Composable
internal fun CodeTile(text: String, language: String?, modifier: Modifier = Modifier, color: Color = Vita.colors.ink, maxHeight: Dp = 320.dp) {
    if (language == "diff") {
        val files = remember(text) { peekFiles(text, "") }
        if (files.isNotEmpty()) return Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { files.forEach { DiffCard(it, head = files.size > 1) } }
    }
    val colors = Vita.colors
    var open by rememberSaveable { mutableStateOf(false) }
    val total = remember(text) { text.trimEnd().count { it == '\n' } + 1 }
    val long = total > ShownLines + LinesToSpare
    val all = text
    val text = remember(all, open, long) { if (long && !open) all.lineSequence().take(ShownLines).joinToString("\n") else all }
    val plain = remember(text) {
        val lines = text.trimEnd().split('\n')
        Pieces(lines.chunked(PieceLines) { part -> AnnotatedString(part.joinToString("\n") { if (it.length > 4_000) it.take(4_000) + "…" else it }) })
    }
    val pieces by produceState(plain, plain, language, colors) {
        value = plain
        if (language != null) value = withContext(Dispatchers.Default) { Pieces(plain.list.map { highlight(it.text, language, colors) }) }
    }
    val shown = if (pieces.list.size == plain.list.size && pieces.list.firstOrNull()?.text == plain.list.firstOrNull()?.text) pieces else plain
    Tile(modifier) { Column {
        if (shown.list.size == 1 && plain.list[0].text.length < 1_200) {
            BasicText(shown.list[0], Modifier.padding(horizontal = 14.dp, vertical = 10.dp), style = Vita.type.code.copy(color = color, lineHeightStyle = EvenLines))
        } else {
            LazyColumn(Modifier.heightIn(max = maxHeight), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                itemsIndexed(shown.list, key = { index, _ -> index }) { _, piece -> BasicText(piece, style = Vita.type.code.copy(color = color, lineHeightStyle = EvenLines)) }
            }
        }
        if (long) MoreLines(open, total) { open = !open }
    } }
}

@Composable
internal fun Tile(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Box(modifier.fillMaxWidth().background(Vita.colors.raised, Shapes.tile)) { content() }
