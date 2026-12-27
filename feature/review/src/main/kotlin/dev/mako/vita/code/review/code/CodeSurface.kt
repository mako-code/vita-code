package dev.mako.vita.code.review.code

import android.content.Context
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Trouble
import dev.mako.vita.code.review.has
import dev.mako.vita.code.review.of
import dev.mako.vita.code.review.pull.place
import dev.mako.vita.code.review.say
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.review.FileContents
import dev.mako.vita.protocol.review.FoundHit
import dev.mako.vita.protocol.review.FoundInFile
import dev.mako.vita.protocol.review.FoundLines
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.add

/** A stretch of lines in one file, counted in that file's lines. */
data class Picked(val path: String, val from: Int, val to: Int, val change: FileChange? = null) {
    fun matches(file: DiffFile) = path == file.path && (change == null || change == file.change)
    operator fun contains(line: Int) = line in from..to
    fun until(line: Int) = Picked(path, minOf(from, line), maxOf(to, line), change)
}

/** Where the reader is, what is picked, and the colors worked out so far. */
@Stable
class CodeState(val list: LazyListState = LazyListState()) {
    /** How far all code is moved sideways, together. */
    internal var pan by mutableFloatStateOf(0f)
    internal var panLimit = 0f
    internal val sideways = ScrollableState { delta ->
        val next = (pan - delta).coerceIn(0f, panLimit)
        val used = pan - next
        pan = next
        used
    }
    var picked by mutableStateOf<Picked?>(null)

    /** The first line of a range whose end has not been chosen. */
    var anchor by mutableStateOf<Picked?>(null)

    /** Lines a link pointed at. */
    var marked by mutableStateOf<Picked?>(null)
    internal var pressed by mutableStateOf<Picked?>(null)

    /** Words that were looked for, and the hit that is shown. */
    internal var found by mutableStateOf<FoundLines?>(null)
    internal var hit by mutableStateOf<FoundHit?>(null)

    /** How pieces are drawn now, to know where in one a line is. */
    internal var look: PieceLook? = null
    internal val paints = mutableStateMapOf<DiffFile, FilePaint>()
    var sections: List<CodeSection> by mutableStateOf(emptyList())
        internal set

    /** Whether what is laid out belongs to the files that were asked for. */
    internal var laidOut: List<DiffFile>? by mutableStateOf(null)
    internal var before = 0

    /** Whether every file starts with a row of its own for its name. */
    internal var headed = true

    /** The code could not be laid out or measured. */
    internal var broken by mutableStateOf(false)
    internal var round by mutableStateOf(0)

    internal fun retry() {
        paints.clear()
        broken = false
        round++
    }

    /**
     * Puts [next] on screen. The list finds its place again by what lies on top. Where that is gone the reader goes
     * on at the same line, or at the name of the file when it was folded, and never in the middle of another file.
     */
    internal fun show(next: List<CodeSection>, files: List<DiffFile>, lineHeight: Int) {
        val at = list.firstVisibleItemIndex - before
        val here = if (at < 0) null else sections.lastOrNull { it.at <= at }
        val old = sections
        sections = next
        laidOut = files
        if (here == null) return
        val now = next.find { it.id == here.id }
        if (now == null) {
            val left = next.associateBy { it.id }
            old.drop(here.index + 1).firstNotNullOfOrNull { left[it.id] }?.let { list.requestScrollToItem(before + it.at) }
            return
        }
        val head = if (headed) 1 else 0
        val top = here.items.getOrNull(at - here.at - head) ?: return
        if (now.items.any { it.key == top.key }) return
        if (now.items.isEmpty()) return list.requestScrollToItem(before + now.at)
        val line = (top as? CodeItem.Lines)?.let { maxOf(it.left[0], it.right?.get(0) ?: -1) } ?: return
        val index = now.items.indexOfFirst { it is CodeItem.Lines && it.has(line) }
        val piece = now.items.getOrNull(index) as? CodeItem.Lines ?: return
        val row = piece.left.indexOf(line).takeIf { it >= 0 } ?: piece.right!!.indexOf(line)
        list.requestScrollToItem(before + now.at + head + index, row * lineHeight + list.firstVisibleItemScrollOffset)
    }

    /** The file at the top of the screen. */
    fun current(): DiffFile? {
        val index = list.firstVisibleItemIndex - before
        return sections.lastOrNull { it.at <= index }?.file ?: sections.firstOrNull()?.file
    }

    /** Goes to a file, or to one of its lines, once the list that holds it is laid out. */
    suspend fun jump(path: String, line: Int? = null, ink: CodeInk, animate: Boolean = false) {
        val section = snapshotFlow { sections.find { it.file.path == path } }.first { it != null }!!
        if (line == null) {
            if (animate) list.animateScrollToItem(before + section.at) else list.scrollToItem(before + section.at)
            return
        }
        if (!goTo(section, line, 0, ink)) jump(path, null, ink)
    }

    /** Puts a line, and the [character] of it that is meant, a third down the screen, so what leads up to it is visible too. */
    private suspend fun goTo(section: CodeSection, line: Int, character: Int, ink: CodeInk): Boolean {
        val index = section.items.indexOfFirst { it is CodeItem.Lines && it.has(line) }
        if (index == -1) return false
        val top = topOf(section, index, line, character, look, ink)
        val lead = list.layoutInfo.viewportSize.height / 3
        list.scrollToItem(before + section.at + (if (headed) 1 else 0) + index, top - lead)
        return true
    }

    /** How far down in the piece at [index] a [line] stands. */
    private fun topOf(section: CodeSection, index: Int, line: Int, character: Int, look: PieceLook?, ink: CodeInk): Int {
        val piece = section.items[index] as CodeItem.Lines
        val row = piece.left.indexOfFirst { it == line }.takeIf { it >= 0 } ?: piece.right!!.indexOf(line)
        return look?.takeIf { it.wrap }?.let { wrappedTop(piece, section.file, row, line, character, it) } ?: (row * ink.lineHeight)
    }

    /** A line somebody chose, and how far down the screen it stands. */
    internal class Chosen(val section: CodeSection, val index: Int, val line: Int, val y: Int)

    /** The chosen line while it is in sight, drawn as [look] says. */
    internal fun chosen(look: PieceLook): Chosen? {
        val lines = picked ?: anchor ?: marked ?: return null
        val section = sections.find { lines.matches(it.file) } ?: return null
        return listOf(lines.from, lines.to).distinct().firstNotNullOfOrNull { line ->
            val index = section.items.indexOfFirst { it is CodeItem.Lines && it.has(line) }
            val piece = list.layoutInfo.visibleItemsInfo.find { index >= 0 && it.index == itemOf(section, index) } ?: return@firstNotNullOfOrNull null
            val y = piece.offset + topOf(section, index, line, 0, look, look.ink)
            Chosen(section, index, line, y).takeIf { y in 0 until list.layoutInfo.viewportSize.height }
        }
    }

    private fun itemOf(section: CodeSection, index: Int) = before + section.at + (if (headed) 1 else 0) + index

    /** Puts it back to where it stood, now that lines are drawn as [look] says. */
    internal suspend fun keep(chosen: Chosen, look: PieceLook) = list.scrollToItem(itemOf(chosen.section, chosen.index), topOf(chosen.section, chosen.index, chosen.line, 0, look, look.ink) - chosen.y)

    /** Goes to [hit] once its file is laid out and open, and moves the code aside as far as the hit needs it. */
    internal suspend fun show(hit: FoundHit, ink: CodeInk) {
        val file = hit.found.file
        val section = snapshotFlow { sections.find { it.file === file && it.items.any { item -> item is CodeItem.Lines } } }.first { it != null }!!
        goTo(section, hit.line, hit.found.start(hit.hit), ink)
        val look = look?.takeIf { !it.wrap } ?: return
        val line = ShownLine.of(file.lines[hit.line].text, null, null)
        val from = line.x(0, line.drawnAt(hit.found.start(hit.hit)), ink)
        val to = line.x(0, line.drawnAt(hit.found.end(hit.hit)), ink)
        if (from < pan || to > pan + look.room) pan = (from - look.room / 3).coerceIn(0f, maxOf(panLimit, 0f))
    }

    /** The file at the top of the screen, and its first line in sight. */
    internal fun reads(): Pair<DiffFile?, Int> {
        val top = list.firstVisibleItemIndex - before
        val section = sections.lastOrNull { it.at <= top } ?: sections.firstOrNull() ?: return null to 0
        val items = section.items.drop((top - section.at - if (headed) 1 else 0).coerceAtLeast(0))
        val piece = items.firstOrNull { it is CodeItem.Lines } as? CodeItem.Lines
        // Past all of its lines, as when it is folded, the next file is what is read.
        return section.file to (piece?.let { maxOf(it.left[0], it.right?.get(0) ?: -1) } ?: if (section.items.isEmpty()) 0 else section.file.lines.size)
    }

    fun clear() {
        picked = null
        anchor = null
    }
}

/** What touching code does. Without [onLine] the lines are only for reading. */
@Stable
class CodeActions(
    val onLine: ((DiffFile, Int) -> Unit)? = null,
    val onHold: ((DiffFile, Int) -> Unit)? = null,
    val onNotice: (DiffFile) -> Unit = {},
    val lineLabel: String = say(R.string.review_comment_action),
)

/**
 * Code for reading: diffs and whole files. It is a list of drawn pieces of about a screen half each.
 * A piece is recorded once and then only moved, by the list up and down and by its layer sideways,
 * so scrolling costs the same for a hundred lines and for a hundred thousand.
 */
@Composable
fun CodeSurface(
    files: List<DiffFile>,
    state: CodeState,
    actions: CodeActions,
    modifier: Modifier = Modifier,
    folded: Set<String> = emptySet(),
    notes: List<CodeNote> = emptyList(),
    /** Every line in color, for a file that is not a change. */
    plain: Boolean = false,
    padding: PaddingValues = PaddingValues(),
    contents: (suspend (DiffFile) -> FileContents?)? = null,
    onVisible: ((IntRange) -> Unit)? = null,
    top: (LazyListScope.() -> Unit)? = null,
    topCount: Int = 0,
    bottom: (LazyListScope.() -> Unit)? = null,
    header: (@Composable (CodeSection) -> Unit)? = null,
) {
    val ink = rememberCodeInk()
    val wrap = Vita.appearance.codeWordBreak
    val context = LocalContext.current
    val spoken = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    SideEffect { state.before = topCount; state.headed = header != null }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.fillMaxSize()) {
            val split = !plain && maxWidth >= SplitFrom
            val width = constraints.maxWidth
            if (state.broken) {
                Trouble(say(R.string.review_code_failed), onAction = state::retry)
                return@BoxWithConstraints
            }
            LaunchedEffect(files, folded, notes, split, spoken, state.round) {
                val sections = try {
                    withContext(Dispatchers.Default) { layoutCode(files, folded, notes, split, if (spoken) 1 else 24, header != null) }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    state.broken = true
                    return@LaunchedEffect
                }
                state.show(sections, files, ink.lineHeight)
            }
            val gutter = remember(files, ink) { ink.gutter((files.maxOfOrNull { file -> file.lines.lastOrNull()?.let { maxOf(it.oldPosition, it.newPosition) } ?: 0 } ?: 0).toString().length) }
            LaunchedEffect(files, ink, width, split) {
                val widest = withContext(Dispatchers.Default) { ink.widest(files.asSequence().flatMap { it.lines }) }
                val room = (if (split) width / 2 else width) - gutter
                state.panLimit = (widest + 24 * ink.density - room).coerceAtLeast(0f)
                state.pan = state.pan.coerceAtMost(state.panLimit)
            }
            Colors(files, state, contents)
            if (onVisible != null) {
                LaunchedEffect(state, files, onVisible) {
                    snapshotFlow {
                        val items = state.list.layoutInfo.visibleItemsInfo
                        val first = (items.firstOrNull()?.index ?: 0) - state.before
                        val last = (items.lastOrNull()?.index ?: 0) - state.before
                        val sections = state.sections
                        // Counted in files, so not before those that are asked for are the ones laid out.
                        if (sections.isEmpty() || state.laidOut != files) IntRange.EMPTY else sections.sectionAt(first)..sections.sectionAt(last)
                    }.distinctUntilChanged().collect { if (!it.isEmpty()) onVisible(it) }
                }
            }
            val look = remember(ink, gutter, width, split, wrap, plain) { PieceLook(ink, gutter, if (split) width / 2f else width.toFloat(), wrap, plain) }
            SideEffect { state.look = look }
            KeepPlace(state, look)
            // Moved sideways by a box of its own. On the list itself that would take the place of its scrolling for TalkBack.
            Box(Modifier.fillMaxSize().then(if (wrap) Modifier else Modifier.scrollable(state.sideways, Orientation.Horizontal))) {
                LazyColumn(Modifier.fillMaxSize(), state = state.list, contentPadding = padding) {
                    top?.invoke(this)
                    for (section in state.sections) {
                        if (header != null) stickyHeader(key = "file:${section.id}", contentType = "file") { header(section) }
                        items(section.items, key = { it.key }, contentType = { it::class }) { item ->
                            when (item) {
                                is CodeItem.Hunk -> HunkRow(item.text, look)
                                is CodeItem.Lines -> LinesPiece(item, section.file, state, actions, look, spoken)
                                is CodeItem.Notice -> NoticeRow(item) { actions.onNotice(section.file) }
                                is CodeItem.Note -> item.note.content()
                            }
                        }
                    }
                    bottom?.invoke(this)
                }
            }
        }
    }
}

private val SplitFrom: Dp = 840.dp

internal fun List<CodeSection>.sectionAt(item: Int): Int {
    var low = 0
    var high = lastIndex
    while (low < high) {
        val middle = (low + high + 1) / 2
        if (this[middle].at <= item) low = middle else high = middle - 1
    }
    return low
}

/** Works out colors on another thread, for the files on screen first and then for their neighbors. */
@Composable
private fun Colors(files: List<DiffFile>, state: CodeState, contents: (suspend (DiffFile) -> FileContents?)?) {
    LaunchedEffect(files, contents) {
        state.paints.keys.retainAll(files.toSet())
        val whole = HashSet<DiffFile>()
        snapshotFlow {
            val sections = state.sections
            val items = state.list.layoutInfo.visibleItemsInfo
            if (sections.isEmpty() || items.isEmpty()) IntRange.EMPTY else sections.sectionAt(items.first().index - state.before)..sections.sectionAt(items.last().index - state.before)
        }.distinctUntilChanged().collect { range ->
            if (range.isEmpty()) return@collect
            val sections = state.sections
            val near = range.toList() + listOf(range.last + 1, range.first - 1, range.last + 2)
            for (index in near) {
                val file = sections.getOrNull(index)?.file ?: continue
                if (file.lines.isEmpty()) continue
                if (file !in state.paints) state.paints[file] = colored { paintFile(file) } ?: FilePaint.None
                if (contents != null && index in range && whole.add(file)) {
                    launch {
                        val source = try { contents(file) } catch (error: CancellationException) { throw error } catch (_: Exception) { null }
                        if (source != null) colored { paintFile(file, source) }?.let { state.paints[file] = it }
                    }
                }
            }
            // Far files give their colors back, so a huge change does not fill the memory.
            var held = state.paints.keys.sumOf { it.lines.size }
            if (held > MaxPainted) {
                for (file in state.paints.keys.toList()) {
                    if (held <= MaxPainted / 2) break
                    if (near.any { sections.getOrNull(it)?.file === file }) continue
                    state.paints.remove(file)
                    whole.remove(file)
                    held -= file.lines.size
                }
            }
        }
    }
}

/** Code without colors is still code, so a failure here is not worth a word. */
private suspend fun colored(paint: () -> FilePaint): FilePaint? = withContext(Dispatchers.Default) { runCatching(paint).getOrNull() }

private const val MaxPainted = 200_000

/** Turning wrapping on or off changes every height above. A line that is chosen stays where it is, and else the one that was on top. */
@Composable
private fun KeepPlace(state: CodeState, look: PieceLook) {
    val wrap = look.wrap
    val last = remember { mutableStateOf(wrap) }
    LaunchedEffect(wrap) {
        if (last.value == wrap) return@LaunchedEffect
        last.value = wrap
        state.pan = 0f
        val chosen = state.chosen(PieceLook(look.ink, look.gutter, look.width, !wrap, look.plain))
        if (chosen != null) {
            androidx.compose.runtime.withFrameNanos { }
            return@LaunchedEffect state.keep(chosen, look)
        }
        val index = state.list.firstVisibleItemIndex
        val info = state.list.layoutInfo.visibleItemsInfo.find { it.index == index } ?: return@LaunchedEffect
        val part = state.list.firstVisibleItemScrollOffset.toFloat() / info.size.coerceAtLeast(1)
        androidx.compose.runtime.withFrameNanos { }
        val now = state.list.layoutInfo.visibleItemsInfo.find { it.index == index } ?: return@LaunchedEffect
        state.list.scrollToItem(index, (part * now.size).toInt())
    }
}

@Composable
private fun HunkRow(text: String?, look: PieceLook) {
    val ink = look.ink
    Spacer(
        Modifier.fillMaxWidth().height(ink.lineHeight + (20 * ink.density).toInt()).semantics { contentDescription = text ?: say(R.string.review_lines_left_out) }.drawBehind {
            drawIntoCanvas { canvas ->
                ink.text.color = ink.faint
                val y = 10 * ink.density + ink.baseline
                canvas.nativeCanvas.drawText("⋯", look.gutter - 12 * ink.density - ink.charWidth, y, ink.text)
                if (text != null) canvas.nativeCanvas.drawText(text, 0, minOf(text.length, 200), look.gutter, y, ink.text)
            }
        },
    )
}

@Composable
private fun NoticeRow(item: CodeItem.Notice, onTouch: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().then(if (item.actionable) Modifier.touchRow(onClick = onTouch) else Modifier).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { Text(say(item.text), Vita.type.small, color = if (item.actionable) Vita.colors.ink else Vita.colors.muted) }
}

@Stable
internal class PieceLook(val ink: CodeInk, val gutter: Float, /** Of one side. */ val width: Float, val wrap: Boolean, val plain: Boolean) {
    val room: Float get() = width - gutter - 8 * ink.density
}

/** Compose can measure nothing that is taller. */
private const val Tallest = 262_142

/**
 * Where the lines of a piece wrap, for each of its [sides], so that it stays within [Tallest]. Each line may take what those
 * before it have left, down to its beginning and the word that there is more. Only one of some hundred thousand signs is ever cut.
 */
private fun wrapped(sides: List<Array<ShownLine?>>, look: PieceLook): List<Array<IntArray?>> {
    val breaks = sides.map { arrayOfNulls<IntArray>(it.size) }
    var spare = Tallest / look.ink.lineHeight - 2 * sides[0].size
    for (row in sides[0].indices) {
        val most = 2 + spare.coerceAtLeast(0)
        sides.forEachIndexed { side, lines ->
            val line = lines[row] ?: return@forEachIndexed
            val starts = line.breaks(look.room, look.ink, most + 1) ?: return@forEachIndexed
            breaks[side][row] = if (starts.size <= most) starts else starts.copyOf(most).also { lines[row] = line.cutAt(it.last(), say(R.string.review_line_goes_on)) }
        }
        spare -= breaks.maxOf { it[row]?.size ?: 1 } - 2
    }
    return breaks
}

/** The rows of a piece, measured. A row is as tall as the taller of its two sides. */
private class Rows(val lines: Array<ShownLine?>, val right: Array<ShownLine?>?, val breaks: Array<IntArray?>, val rightBreaks: Array<IntArray?>?, look: PieceLook) {
    val tops = IntArray(lines.size + 1)

    init {
        for (row in lines.indices) {
            val rows = maxOf(breaks[row]?.size ?: 1, rightBreaks?.get(row)?.size ?: 1)
            tops[row + 1] = tops[row] + rows * look.ink.lineHeight
        }
    }

    val height: Int get() = tops.last()
    fun rowAt(y: Float): Int = (0 until lines.size).firstOrNull { y < tops[it + 1] } ?: lines.lastIndex
}

/** How far down in a piece whose lines wrap the [character] of a [line] is drawn. */
private fun wrappedTop(piece: CodeItem.Lines, file: DiffFile, row: Int, line: Int, character: Int, look: PieceLook): Int {
    fun shown(side: IntArray) = Array(row + 1) { at -> side[at].takeIf { it >= 0 }?.let { ShownLine.of(file.lines[it].text, null, null) } }
    val sides = listOfNotNull(piece.left, piece.right)
    val lines = sides.map(::shown)
    val breaks = wrapped(lines, look)
    val tops = Rows(lines[0], lines.getOrNull(1), breaks[0], breaks.getOrNull(1), look).tops
    val side = sides.indexOfFirst { it[row] == line }.coerceAtLeast(0)
    val at = lines[side][row]?.drawnAt(character) ?: 0
    return tops[row] + (breaks[side][row]?.count { it <= at }?.minus(1)?.coerceAtLeast(0) ?: 0) * look.ink.lineHeight
}

@Composable
internal fun LinesPiece(item: CodeItem.Lines, file: DiffFile, state: CodeState, actions: CodeActions, look: PieceLook, spoken: Boolean) {
    val paint = state.paints[file]
    val measured = remember(item, paint, look) {
        runCatching {
        fun shown(line: Int) = if (line < 0) null else paint?.get(line) ?: ShownLine.of(file.lines[line].text, null, null)
        val left = Array(item.size) { shown(item.left[it]) }
        val right = item.right?.let { side -> Array(item.size) { shown(side[it]) } }
        val sides = listOfNotNull(left, right)
        val breaks = if (look.wrap) wrapped(sides, look) else sides.map { arrayOfNulls(it.size) }
        Rows(left, right, breaks[0], breaks.getOrNull(1), look)
        }
    }
    val rows = measured.getOrNull()
    if (rows == null) {
        LaunchedEffect(Unit) { state.broken = true }
        return Spacer(Modifier.fillMaxWidth().heightIn(min = 48.dp))
    }
    val view = LocalView.current
    fun lineAt(offset: Offset): Int {
        val row = rows.rowAt(offset.y)
        val side = if (item.right != null && offset.x > look.width) item.right[row] else item.left[row]
        return if (side >= 0) side else maxOf(item.left[row], item.right?.get(row) ?: -1)
    }
    val touch = if (actions.onLine == null && actions.onHold == null) Modifier else Modifier.pointerInput(item, file, actions, rows) {
        awaitEachGesture {
            val down = awaitFirstDown()
            val line = lineAt(down.position)
            if (line < 0) return@awaitEachGesture
            state.pressed = Picked(file.path, line, line, file.change)
            try {
                val up = withTimeout(viewConfiguration.longPressTimeoutMillis) { waitForUpOrCancellation() }
                if (up != null) {
                    up.consume()
                    actions.onLine?.invoke(file, line)
                }
            } catch (_: PointerEventTimeoutCancellationException) {
                if (actions.onHold != null) {
                    Haptics.lift(view)
                    actions.onHold.invoke(file, line)
                    // Eat the rest of this touch, so letting go does not count as a tap.
                    do { val event = awaitPointerEvent(); event.changes.forEach { it.consume() } } while (event.changes.any { it.pressed })
                }
            } finally {
                state.pressed = null
            }
        }
    }
    val words = if (spoken) Modifier.semantics {
        val line = file.lines[maxOf(item.left[0], item.right?.get(0) ?: -1)]
        contentDescription = spokenLine(line)
        if (actions.onLine != null) onClick(actions.lineLabel) { actions.onLine.invoke(file, maxOf(item.left[0], item.right?.get(0) ?: -1)); true }
        if (actions.onHold != null) onLongClick(say(R.string.review_start_range)) { actions.onHold.invoke(file, maxOf(item.left[0], item.right?.get(0) ?: -1)); true }
    } else Modifier.semantics { contentDescription = item.left.filter { it >= 0 }.joinToString("\n") { file.lines[it].text } }
    Row(Modifier.fillMaxWidth().height(rows.height).then(touch).then(words)) {
        Side(item.left, rows.lines, rows.breaks, rows, file, state, look, Modifier.weight(1f), old = item.right != null)
        if (item.right != null) Side(item.right, rows.right!!, rows.rightBreaks!!, rows, file, state, look, Modifier.weight(1f))
    }
}

private fun spokenLine(line: DiffLine): String {
    val code = line.text.ifBlank { say(R.string.review_spoken_empty) }
    return when (line.change) {
        Change.Add -> say(R.string.review_spoken_added, line.new.toString(), code)
        Change.Delete -> say(R.string.review_spoken_deleted, line.old.toString(), code)
        Change.Context -> say(R.string.review_spoken_line, line.new.toString(), code)
    }
}

@Composable
private fun Side(numbers: IntArray, lines: Array<ShownLine?>, breaks: Array<IntArray?>, rows: Rows, file: DiffFile, state: CodeState, look: PieceLook, modifier: Modifier, /** The side that shows the file as it was. */ old: Boolean = false) {
    val ink = look.ink
    // Drawing only what is in view matters for lines of many thousand characters.
    val long = remember(lines) { lines.any { it != null && it.text.length > LongLine } }
    val found = state.found?.of(file)
    val hits = remember(found, numbers, lines) { if (found == null || found.size == 0) null else Array(numbers.size) { row -> foundThere(found, numbers[row], lines[row]) } }
    Box(
        modifier.fillMaxSize().clipToBounds().graphicsLayer { }.drawBehind {
            for (row in numbers.indices) {
                val index = numbers[row]
                if (index < 0) continue
                val line = file.lines[index]
                val top = rows.tops[row].toFloat()
                val size = Size(size.width, rows.tops[row + 1] - top)
                if (!look.plain) changeMark(line.change, top, size, ink)
                if (state.marked?.let { it.matches(file) && index in it } == true) drawRect(ink.marked, Offset(0f, top), size)
                val picked = state.picked?.let { it.matches(file) && index in it } == true || state.anchor?.let { it.matches(file) && index in it } == true
                if (picked || state.pressed?.let { it.matches(file) && index in it } == true) drawRect(ink.picked, Offset(0f, top), size, alpha = if (picked) 1f else 0.6f)
                (if (old) line.old else line.number)?.let { number ->
                    drawIntoCanvas { it.nativeCanvas.drawText(number.toString(), look.gutter - 12 * ink.density, top + ink.baseline, ink.numbers) }
                }
            }
        },
    ) {
        Box(Modifier.fillMaxSize().padding(start = with(androidx.compose.ui.platform.LocalDensity.current) { look.gutter.toDp() }).clipToBounds()) {
            Spacer(
                Modifier.fillMaxSize().graphicsLayer { translationX = if (look.wrap) 0f else -state.pan }.drawBehind {
                    // Only what has hits is drawn again when another one is shown.
                    val here = if (hits == null) -1 else state.hit?.takeIf { it.found === found }?.hit ?: -1
                    drawIntoCanvas { canvas ->
                        for (row in numbers.indices) {
                            val line = lines[row] ?: continue
                            val there = hits?.get(row)
                            val change = file.lines[numbers[row]].change
                            val colorful = look.plain || change != Change.Context
                            val starts = breaks[row]
                            val top = rows.tops[row].toFloat()
                            if (starts == null) {
                                if (long && line.text.length > LongLine && line.simple) {
                                    val first = (state.pan / ink.charWidth).toInt().coerceIn(0, line.text.length)
                                    val until = minOf(line.text.length, first + (look.width / ink.charWidth).toInt() + 2)
                                    ink.draw(canvas.nativeCanvas, line, first, until, first * ink.charWidth, top, change, colorful, there, here)
                                } else {
                                    ink.draw(canvas.nativeCanvas, line, 0, line.text.length, 0f, top, change, colorful, there, here)
                                }
                            } else {
                                starts.forEachIndexed { at, from ->
                                    ink.draw(canvas.nativeCanvas, line, from, starts.getOrElse(at + 1) { line.text.length }, 0f, top + at * ink.lineHeight, change, colorful, there, here)
                                }
                            }
                        }
                    }
                },
            )
        }
    }
}

private const val LongLine = 1_500

private fun foundThere(found: FoundInFile, number: Int, line: ShownLine?): FoundThere? {
    val on = if (number < 0 || line == null) return null else found.on(number)
    if (on.isEmpty()) return null
    val many = on.last - on.first + 1
    return FoundThere(on.first, IntArray(many) { line.drawnAt(found.start(on.first + it)) }, IntArray(many) { line.drawnAt(found.end(on.first + it)) })
}

/** Added lines have a solid edge and deleted ones a broken edge, so the two differ without color too. */
private fun DrawScope.changeMark(change: Change, top: Float, size: Size, ink: CodeInk) {
    if (change == Change.Context) return
    drawRect(if (change == Change.Add) ink.addedLine else ink.deletedLine, Offset(0f, top), size)
    val bar = 3 * ink.density
    if (change == Change.Add) {
        drawRect(ink.added, Offset(0f, top), Size(bar, size.height))
    } else {
        val dash = 3 * ink.density
        // Counted from the top of the piece, so that the dashes run on from line to line.
        var y = top - top % (dash * 2)
        while (y < top + size.height) {
            val from = maxOf(y, top)
            val to = minOf(y + dash, top + size.height)
            if (to > from) drawRect(ink.deleted, Offset(0f, from), Size(bar, to - from))
            y += dash * 2
        }
    }
}

private fun Modifier.height(pixels: Int): Modifier = layout { measurable, constraints ->
    val placed = measurable.measure(constraints.copy(minHeight = pixels, maxHeight = pixels))
    layout(placed.width, pixels) { placed.place(0, 0) }
}

/** A few lines on their own, for a sheet or a guide. They pan sideways but do not scroll down. */
@Composable
fun CodeExcerpt(file: DiffFile, modifier: Modifier = Modifier, lines: IntRange = file.lines.indices, onClick: (() -> Unit)? = null) {
    val ink = rememberCodeInk()
    val wrap = Vita.appearance.codeWordBreak
    val state = remember(file) { CodeState() }
    val colors by produceState<FilePaint?>(null, file) { value = withContext(Dispatchers.Default) { paintFile(file) } }
    LaunchedEffect(colors) { colors?.let { state.paints[file] = it } }
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        BoxWithConstraints(modifier.fillMaxWidth().clip(Shapes.tile).background(Vita.colors.ground)) {
            val gutter = remember(file, ink) { ink.gutter((file.lines.lastOrNull()?.let { maxOf(it.oldPosition, it.newPosition) } ?: 0).toString().length) }
            val look = remember(ink, gutter, constraints.maxWidth, wrap) { PieceLook(ink, gutter, constraints.maxWidth.toFloat(), wrap, false) }
            val item = remember(file, lines) { CodeItem.Lines("excerpt", 0, lines.toList().toIntArray(), null) }
            val limit = remember(item, ink, gutter, constraints.maxWidth) { ink.widest(lines.asSequence().map { file.lines[it] }) + 24 * ink.density + gutter - constraints.maxWidth }
            LaunchedEffect(limit) { state.panLimit = limit.coerceAtLeast(0f) }
            Box(
                Modifier.then(if (wrap) Modifier else Modifier.scrollable(state.sideways, Orientation.Horizontal))
                    .then(if (onClick != null) Modifier.touchRow(inset = 0.dp, onClick = onClick) else Modifier),
            ) { LinesPiece(item, file, state, remember { CodeActions() }, look, false) }
        }
    }
}
