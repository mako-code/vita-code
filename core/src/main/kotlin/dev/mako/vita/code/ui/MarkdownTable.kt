package dev.mako.vita.code.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MdAlign
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdSpan
import kotlin.math.ceil

private class TableShared {
    val scroll = ScrollState(0)
    val links = Claim()
}

/** The space between columns. The first and last stand on the text's own edges. */
private val Between = 20.dp

/**
 * Columns are as wide as what they hold. When that is too wide for the screen they give way down to
 * their longest word, and only then does the table scroll.
 */
@Composable
internal fun TableBlock(block: MdBlock.Table, access: WordsAccess) {
    val colors = Vita.colors
    val body = Vita.type.body.let { it.copy(color = colors.ink, lineHeight = it.fontSize * 1.4f) }
    val head = body.copy(fontWeight = FontWeight(600))
    val shared = remember(block.whole) { synchronized(block.whole) { block.whole.shared as? TableShared ?: TableShared().also { block.whole.shared = it } } }
    val measurer = rememberTextMeasurer(0)
    val density = LocalDensity.current
    val mono = Vita.type.code.fontFamily
    val natural = remember(block.columns, body, density) {
        block.columns.map { column ->
            val style = head
            val text = styled(column.widest.map { it.copy(link = null) }, colors)
            // Chips and marks around code need a little more than their letters.
            val more = with(density) { (if (column.hasLinks) 32.dp else if (column.hasCode) 6.dp else 3.dp).toPx() }
            var word = measurer.measure(column.longestWord, style, softWrap = false).size.width + more
            if (column.hasCode) word = maxOf(word, measurer.measure(column.longestWord, style.copy(fontFamily = mono, fontSize = style.fontSize * 0.88f), softWrap = false).size.width + more)
            val whole = maxOf(word, measurer.measure(text, style, softWrap = false).size.width + more)
            whole to word
        }
    }
    val guess = remember(natural, body) { TableSize(natural, block.rows.size + if (block.header.isEmpty()) 0 else 1, body.lineHeight) }
    val title = say(R.string.core_text_table)
    val menu = rememberCopyMenu(title, { block.whole.text }, { block.whole.markdown }, selectAct(title) { block.whole.text }, copy = say(R.string.core_text_copy_table))
    BoxWithConstraints(Modifier.sized(guess).fillMaxWidth().menuOrigin(menu.origin).holdFor(shared.links, menu.open)) {
        val widths = remember(natural, constraints.maxWidth, density) { share(natural, constraints.maxWidth.toFloat(), density) }
        val total = widths.sum() + with(density) { Between.toPx() } * (widths.size - 1)
        val scrolls = total > constraints.maxWidth + 1
        Column((if (scrolls) Modifier.horizontalScroll(shared.scroll) else Modifier).padding(vertical = 2.dp)) {
            var offset = 0
            @Composable
            fun row(cells: List<List<MdSpan>>, style: TextStyle, line: Boolean, modifier: Modifier = Modifier) {
                Row(
                    modifier.width(with(density) { total.toDp() }).drawBehind {
                        if (line) drawLine(colors.line, Offset(0f, size.height), Offset(size.width, size.height), 1.dp.toPx())
                    }.padding(vertical = 9.dp),
                    horizontalArrangement = Arrangement.spacedBy(Between),
                ) {
                    cells.forEachIndexed { at, cell ->
                        val align = when (block.columns[at].align) {
                            MdAlign.Center -> TextAlign.Center
                            MdAlign.End -> TextAlign.End
                            else -> TextAlign.Start
                        }
                        val length = cell.sumOf { it.text.length }
                        val from = offset
                        MarkdownWords(cell, style.copy(textAlign = align), Modifier.width(with(density) { widths[at].toDp() }), inCell(access, from, length, shared.links), from)
                        offset += length + 1
                    }
                }
            }
            if (block.header.isNotEmpty()) row(block.header, head, line = block.rows.isNotEmpty(), Modifier.semantics { heading() })
            block.rows.forEachIndexed { index, cells -> row(cells, body, line = !block.last || index < block.rows.lastIndex) }
        }
    }
}

/** How large a table is before its cells are laid out. The height is a guess from the fullest cell of each column. */
private class TableSize(private val columns: List<Pair<Float, Float>>, private val rows: Int, private val line: TextUnit) : NaturalSize {
    private fun Density.gaps() = Between.toPx() * (columns.size - 1)
    override fun Density.narrowest() = ceil(columns.maxOfOrNull { it.second } ?: 0f).toInt()
    override fun Density.widest() = ceil(columns.sumOf { it.first.toDouble() } + gaps()).toInt()
    override fun Density.height(width: Int): Int {
        val room = if (width == Constraints.Infinity) widest() else width
        val lines = share(columns, room.toFloat(), this).zip(columns) { wide, (whole, _) -> ceil(whole / wide.coerceAtLeast(1f)).toInt().coerceAtLeast(1) }.maxOrNull() ?: 1
        return ceil(rows * (lines * line.toPx() + 18.dp.toPx())).toInt()
    }
}

/** The part of [access] that concerns one cell. */
private fun inCell(access: WordsAccess, from: Int, length: Int, links: Claim) =
    WordsAccess(access.marks.filter { it.start < from + length && it.end > from }, access.live, access.ground, access.onTap, claim = links)

private fun share(columns: List<Pair<Float, Float>>, room: Float, density: Density): List<Float> = with(density) {
    val space = room - Between.toPx() * (columns.size - 1)
    val whole = columns.map { it.first }
    if (whole.sum() <= space) return whole
    // A column narrower than this turns sentences into ladders.
    val readable = 132.dp.toPx() * fontScale.coerceAtMost(1.5f)
    val least = columns.map { (whole, word) -> minOf(whole, maxOf(word, readable)) }
    val narrow = columns.map { (whole, word) -> minOf(whole, maxOf(word, readable * 0.6f)) }
    val low = if (least.sum() <= space) least else narrow
    val spare = space - low.sum()
    if (spare < 0) return columns.map { (whole, word) -> minOf(whole, maxOf(word, 260.dp.toPx())) }
    val wish = whole.indices.map { whole[it] - low[it] }
    val wishes = wish.sum().coerceAtLeast(1f)
    return low.indices.map { low[it] + spare * wish[it] / wishes }
}
