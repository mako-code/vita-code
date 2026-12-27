package dev.mako.vita.code.review.code

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.grouped
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.MdMarkKind
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.FindBar
import dev.mako.vita.code.ui.kit.FindWords
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.WordsToFind
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileNotice
import dev.mako.vita.protocol.review.findLines
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Typing goes on for a moment before anything is searched. */
private const val Pause = 220L

/** Looking for words on a page of code. The page says where they are, and this which of them is shown. */
@Stable
class PageFind {
    var open by mutableStateOf(false)
        private set
    var query by mutableStateOf("")

    /** How many hits there are. Null while nobody knows. */
    var total by mutableStateOf<Int?>(null)
        internal set
    var index by mutableIntStateOf(0)
        internal set

    /** Counts how often a hit was asked for, so that the same one can be shown again. */
    internal var steps by mutableIntStateOf(0)
        private set

    /** Counts how often the field was asked for. */
    internal var asked by mutableIntStateOf(0)
        private set

    /** Opens the bar, or goes back to its field. */
    fun start() {
        open = true
        asked++
    }

    fun stop() {
        open = false
        query = ""
        total = null
        index = 0
    }

    fun step(by: Int) {
        val all = total?.takeIf { it > 0 } ?: return
        index = (index + by).mod(all)
        steps++
    }

    /** What was found, with the hit at [first] in front. It is [shown] only for new words: whoever reads on is not moved by a file that arrives. */
    internal fun found(all: Int, first: Int, shown: Boolean) {
        total = all
        index = first
        if (shown && all > 0) steps++
    }
}

/** The bar in the place of a header, and below it what is [left] out of the search. */
@Composable
internal fun PageFindBar(find: PageFind, label: String, left: String?) = Column {
    BackHandler { find.stop() }
    val total = find.total
    FindBar(
        find.query, { find.query = it }, FindWords(label, say(R.string.review_close_search), say(R.string.review_previous), say(R.string.review_next)),
        if (total == null) "" else if (total == 0) say(R.string.review_nothing_matches) else say(R.string.review_position, grouped(find.index + 1), grouped(total)), (total ?: 0) > 0, find::step, find.asked,
    ) { find.stop() }
    if (left != null) Text(left, Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp), color = Vita.colors.muted)
}

/** What a search in [files] leaves out: lines that are not on this phone, and files that are [hidden]. */
internal fun leftOut(files: List<DiffFile>, more: Boolean, hidden: Int): String? = listOfNotNull(
    if (more || files.any { it.notice != null && it.notice != FileNotice.NoText }) say(R.string.review_find_loaded_only) else null,
    if (hidden > 0) say(R.string.review_find_not_hidden) else null,
).joinToString(" ").ifEmpty { null }

/** Looks through the lines of [files] and shows the hits in [state]. [onOpen] unfolds a file before its hit is shown. */
@Composable
internal fun FindInCode(find: PageFind, files: List<DiffFile>, state: CodeState, ink: CodeInk, onOpen: (DiffFile) -> Unit = {}) {
    val open by rememberUpdatedState(onOpen)
    val query = if (find.open) find.query.trim() else ""
    LaunchedEffect(find, state, files, query) {
        val before = state.found?.takeIf { it.query == query }
        if (before == null) {
            // Marks of other words would tell something wrong.
            state.found = null
            state.hit = null
            find.total = null
            if (query.isEmpty()) return@LaunchedEffect
            delay(Pause)
        }
        val next = withContext(Dispatchers.Default) { findLines(files, query, before) { ensureActive() } }
        val hit = state.hit
        val first = if (before != null && hit != null) next.follow(hit) else state.reads().let { (file, line) -> next.next(files.indexOfFirst { it === file }, line) }
        state.found = next
        state.hit = next.at(first)
        find.found(next.total, first, shown = before == null || hit == null)
    }
    LaunchedEffect(find, state, find.steps) {
        if (find.steps == 0) return@LaunchedEffect
        val hit = state.found?.at(find.index) ?: return@LaunchedEffect
        state.hit = hit
        open(hit.found.file)
        state.show(hit, ink)
    }
}

/** The same in a text made of blocks. Answers with what to mark in the block at a place. */
@Composable
internal fun rememberFoundInText(find: PageFind, blocks: List<MdBlock>?, list: LazyListState, before: Int): (Int) -> List<MdMark> {
    var hits by remember(find) { mutableStateOf<List<Pair<Int, IntRange>>>(emptyList()) }
    val query = if (find.open) find.query.trim() else ""
    LaunchedEffect(find, blocks, query) {
        hits = emptyList()
        find.total = null
        if (query.isEmpty() || blocks == null) return@LaunchedEffect
        delay(Pause)
        val next = withContext(Dispatchers.Default) {
            val words = WordsToFind(query)
            buildList { blocks.forEachIndexed { at, block -> ensureActive(); words.each(block.plainText) { start, end -> add(at to (start until end)) } } }
        }
        val top = list.firstVisibleItemIndex - before
        hits = next
        find.found(next.size, next.indexOfFirst { it.first >= top }.coerceAtLeast(0), shown = true)
    }
    LaunchedEffect(find, find.steps) {
        val (at, range) = hits.getOrNull(find.index) ?: return@LaunchedEffect
        val block = blocks?.getOrNull(at) ?: return@LaunchedEffect
        MarkdownFolds.reveal(block)
        // The fold and its list may still be applying changes. Measure the revealed text next frame.
        withFrameNanos { }
        list.scrollToItem(before + at)
        // A long block is gone into as far as the hit stands in it, and what leads up to it stays in sight.
        val info = list.layoutInfo
        val tall = info.visibleItemsInfo.find { it.index == before + at }?.size ?: return@LaunchedEffect
        list.scrollToItem(before + at, (tall * (range.first.toFloat() / block.plainText.length.coerceAtLeast(1)) - info.viewportSize.height / 3f).toInt())
    }
    val byBlock = remember(hits) { hits.withIndex().groupBy { it.value.first } }
    return { at ->
        byBlock[at].orEmpty().map { (index, hit) -> MdMark(hit.second.first, hit.second.last + 1, if (index == find.index) MdMarkKind.FoundActive else MdMarkKind.Found) }
    }
}
