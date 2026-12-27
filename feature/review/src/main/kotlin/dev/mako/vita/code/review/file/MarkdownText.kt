package dev.mako.vita.code.review.file

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.SelectionState
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.rememberWordsClipboard
import dev.mako.vita.protocol.MdBlock
import java.net.URLDecoder

/** Where each heading stands among [blocks], by the name that hosts give it for links. The same name a second time gets a number. */
internal fun headingAnchors(blocks: List<MdBlock>): Map<String, Int> {
    val found = HashMap<String, Int>()
    blocks.forEachIndexed { at, block ->
        if (block !is MdBlock.Heading) return@forEachIndexed
        val name = block.plainText.trim().lowercase().filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }.replace(' ', '-')
        var anchor = name
        var again = 0
        while (anchor in found) anchor = "$name-${++again}"
        found[anchor] = at
    }
    return found
}

/** The heading that a link such as `#setup` names, as [headingAnchors] knows it. */
internal fun anchorOf(link: String): String {
    val written = link.removePrefix("#")
    val name = try { URLDecoder.decode(written.replace("+", "%2B"), "UTF-8") } catch (_: IllegalArgumentException) { written }
    return name.lowercase()
}

/** A Markdown file as what it says. Its words can be selected, and links in it still answer. [cut] stands above it when it is only the beginning. */
@Composable
internal fun MarkdownText(
    blocks: List<MdBlock>, modifier: Modifier = Modifier, list: LazyListState = rememberLazyListState(), selection: SelectionState = rememberSelectionState(),
    cut: (@Composable () -> Unit)? = null, marks: (Int) -> List<MdMark> = { emptyList() },
) = CompositionLocalProvider(LocalClipboard provides rememberWordsClipboard()) {
    SelectionContainer(selection, modifier) {
        LazyColumn(Modifier.fillMaxSize(), list, contentPadding = PaddingValues(start = 24.dp, end = 24.dp, bottom = 48.dp)) {
            if (cut != null) item { cut() }
            itemsIndexed(blocks) { at, block -> MarkdownBlock(block, Modifier, marks(at)) }
        }
    }
}
