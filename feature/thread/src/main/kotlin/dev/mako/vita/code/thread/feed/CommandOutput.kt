package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.AnsiLine
import dev.mako.vita.protocol.AnsiStyle
import dev.mako.vita.protocol.AnsiText
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.SavedOutput
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.ansiCubeColor
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.commandItemOutput
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transform
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a command has printed, as far as it is known here. */
@Immutable
internal data class Printed(
    val lines: List<AnsiLine> = emptyList(),
    val running: Boolean = false,
    /** Earlier lines were dropped, by the machine or here. */
    val cut: Boolean = false,
    /** How many of them were dropped here, so that a line can be told from the one that comes to its place. */
    val dropped: Int = 0,
    /** What to say in place of lines. */
    val note: String? = null,
    val failed: Boolean = false,
    /** Set when the agent itself got only a part of it. */
    val saved: SavedOutput? = null,
)

private val Running = setOf("pending", "running", "waiting")

private fun printed(item: TurnItem): Printed {
    val text = commandItemOutput(item)
    // Cut down to nothing is not the same as nothing printed.
    if (text.isNullOrBlank()) return Printed(note = say(R.string.thread_no_output).takeIf { item.savedOutput == null }, saved = item.savedOutput)
    val screen = AnsiText()
    screen.append(text)
    return Printed(screen.lines(), cut = screen.dropped > 0, dropped = screen.dropped, saved = item.savedOutput)
}

/** Frames name the place only when something was cut, and then it can be null. */
private fun savedIn(frame: JsonObject): SavedOutput? = if ("savedOutputPath" in frame) SavedOutput(frame["savedOutputPath"].str()) else null

/** What was printed until it could not be read any further, and why not. */
private fun refused(error: Exception, lines: List<AnsiLine> = emptyList()) =
    Printed(lines, note = error.message?.let { say(R.string.thread_couldnt_load_output, it) } ?: say(R.string.thread_couldnt_load_output_there_is_no), failed = true)

/** The output as it is printed, or all of it once the command is done. */
internal fun ThreadHost.output(item: TurnItem, ownerThreadId: String): Flow<Printed> = flow {
    val running = item.status in Running
    if (running && connection.descriptor.value?.has("commandOutputStreaming") == true) {
        emit(Printed(running = true, note = say(R.string.thread_loading_output)))
        val screen = AnsiText()
        var cut = false
        var seen = false
        try {
            connection.follow("orchestration.subscribeCommandOutput", buildJsonObject { put("threadId", ownerThreadId); put("itemId", item.id) }).transform { raw ->
                val frame = raw.obj() ?: return@transform
                if (frame["kind"].str() == "replace") {
                    screen.clear()
                    cut = false
                }
                seen = true
                cut = cut || frame["truncated"].bool() == true
                screen.append(frame["text"].str().orEmpty())
                val lines = screen.lines()
                val going = frame["running"].bool() != false
                val saved = savedIn(frame)
                emit(Printed(lines, going, cut || screen.dropped > 0, screen.dropped, saved = saved, note = if (lines.isEmpty() && saved == null) (if (going) say(R.string.thread_nothing_printed_yet) else say(R.string.thread_no_output)) else null))
            }.conflate().collect { emit(it) }
        } catch (error: RpcException) {
            // One the computer has nothing of yet is asked for below, as any other step.
            if (seen) emit(refused(error, screen.lines()))
        }
        if (seen) return@flow
    }
    if (!item.outputOmitted && (!running || commandItemOutput(item) != null)) return@flow emit(printed(item))
    emit(Printed(running = running, note = say(R.string.thread_loading_output)))
    try {
        val full = session.detail(ownerThreadId, item)
        emit(if (full == null) Printed(note = say(R.string.thread_output_is_no_longer_available)) else printed(full))
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        emit(refused(error))
    }
}.flowOn(Dispatchers.Default)

private val nightAnsi = listOf(0xFF6A6A70, 0xFFFF7B72, 0xFF6BCB98, 0xFFF2B457, 0xFF7DB4FF, 0xFFBFA2FF, 0xFF76D0D6, 0xFFD6D6DA, 0xFF8E8E94, 0xFFFF9C95, 0xFF8ADDB0, 0xFFF7C983, 0xFFA2CAFF, 0xFFD2BDFF, 0xFF9BE1E5, 0xFFF1F1F2).map(::Color)
private val dayAnsi = listOf(0xFF3A3A40, 0xFFCB3329, 0xFF16804F, 0xFF9A5A00, 0xFF1F6FDB, 0xFF7446D8, 0xFF0F7A82, 0xFF6E6E74, 0xFF6E6E74, 0xFFB3261D, 0xFF0F6E43, 0xFF8A5000, 0xFF195DB9, 0xFF6338BE, 0xFF0C6970, 0xFF0D0D0E).map(::Color)

private fun ansiColor(code: Int, colors: VitaColors): Color = when {
    code < 16 -> (if (colors.dark) nightAnsi else dayAnsi)[code]
    code < 256 -> Color(0xFF000000 or (ansiCubeColor(code) ?: 0).toLong())
    else -> Color(0xFF000000 or (code and 0xFFFFFF).toLong())
}

private fun look(style: AnsiStyle, colors: VitaColors): SpanStyle {
    val front = style.color?.let { ansiColor(it, colors) }
    val back = style.background?.let { ansiColor(it, colors) }
    val ink = if (style.inverse) back ?: colors.raised else front
    return SpanStyle(
        color = (ink ?: Color.Unspecified).let { if (style.dim) (if (it == Color.Unspecified) colors.muted else it).copy(alpha = 0.7f) else it },
        background = (if (style.inverse) front ?: colors.muted else back) ?: Color.Unspecified,
        fontWeight = if (style.bold) FontWeight(600) else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = when {
            style.underline && style.strike -> TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough))
            style.underline -> TextDecoration.Underline
            style.strike -> TextDecoration.LineThrough
            else -> null
        },
    )
}

private fun AnsiLine.styled(colors: VitaColors): AnnotatedString {
    // One endless line, such as minified code, would take longer to lay out than a frame lasts.
    val shown = if (text.length > 4_000) text.take(4_000) + "…" else text
    if (spans.isEmpty()) return AnnotatedString(shown)
    return buildAnnotatedString {
        append(shown)
        for (span in spans) if (span.start < shown.length) addStyle(look(span.style, colors), span.start, minOf(span.end, shown.length))
    }
}

/** The last two lines a command has printed. Nothing until there is one, and from then on always equally tall. */
@Composable
internal fun CommandPeek(host: ThreadHost, item: TurnItem, ownerThreadId: String, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    // Output the computer left out is not fetched for a glance.
    if (item.status !in Running && item.outputOmitted) return
    val lines by remember(host, item.id, ownerThreadId, item.status in Running) {
        host.output(item, ownerThreadId).map { printed -> printed.lines.filter { it.text.isNotBlank() }.takeLast(2) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(emptyList())
    if (lines.isEmpty()) return
    val style = Vita.type.code.copy(color = colors.muted, lineHeightStyle = EvenLines)
    // The indentation both share says nothing here.
    val indent = lines.minOf { line -> line.text.length - line.text.trimStart().length }
    Column(modifier.background(colors.raised, Shapes.tile).padding(horizontal = 14.dp, vertical = 9.dp).clearAndSetSemantics { }) {
        repeat(2) { at -> BasicText(remember(lines, at, colors) { lines.getOrNull(at)?.styled(colors)?.let { it.subSequence(minOf(indent, it.length), it.length) } ?: AnnotatedString("") }, style = style, softWrap = false, maxLines = 1) }
    }
}

/** What a command prints, live while it runs. The newest line stays in view until the reader scrolls up. */
@Composable
fun CommandOutput(host: ThreadHost, item: TurnItem, ownerThreadId: String, modifier: Modifier = Modifier) = CommandOutput(host, item, ownerThreadId, modifier, 260.dp)

/** The same with a handle below that makes it taller. */
@Composable
fun ResizableOutput(host: ThreadHost, item: TurnItem, ownerThreadId: String, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    var height by remember(item.id) { mutableStateOf(220.dp) }
    Column(modifier) {
        CommandOutput(host, item, ownerThreadId, Modifier, height)
        Box(
            Modifier.fillMaxWidth().height(48.dp).semantics {
                contentDescription = say(R.string.thread_height_of_the_output)
                fun step(by: Dp) = true.also { height = (height + by).coerceIn(96.dp, 560.dp) }
                customActions = listOf(CustomAccessibilityAction(say(R.string.thread_taller)) { step(120.dp) }, CustomAccessibilityAction(say(R.string.thread_shorter)) { step((-120).dp) })
            }
                .pointerInput(Unit) { detectVerticalDragGestures { change, by -> change.consume(); height = (height + by.toDp()).coerceIn(96.dp, 560.dp) } }
                .drawBehind { drawRoundRect(colors.line, Offset(size.width / 2 - 18.dp.toPx(), size.height / 2 - 2.dp.toPx()), Size(36.dp.toPx(), 4.dp.toPx()), CornerRadius(2.dp.toPx())) },
        )
    }
}

/** So far up a list finds its first line again by its key. */
private const val KeyFinds = 90

@Composable
private fun CommandOutput(host: ThreadHost, item: TurnItem, ownerThreadId: String, modifier: Modifier, maxHeight: Dp) {
    val colors = Vita.colors
    var round by remember { mutableStateOf(0) }
    val printed by remember(host, item.id, ownerThreadId, item.status in Running, item.outputOmitted, round) { host.output(item, ownerThreadId) }.collectAsStateWithLifecycle(Printed(note = ""))
    val list = rememberLazyListState()
    var following by remember { mutableStateOf(true) }
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress to list.canScrollForward }.collect { (moving, more) -> if (moving) following = !more }
    }
    val lines = printed.lines
    val dropped = remember(list) { intArrayOf(0) }
    SideEffect {
        // What is said in place of lines knows nothing of them, and they can come back after it.
        val gone = if (printed.note == null) printed.dropped - dropped[0] else 0
        dropped[0] += gone
        if (following) {
            if (lines.isNotEmpty() && !list.isScrollInProgress) list.requestScrollToItem(lines.size, 1_000_000)
        } else if (gone > KeyFinds) list.requestScrollToItem((list.firstVisibleItemIndex - gone).coerceAtLeast(0), list.firstVisibleItemScrollOffset)
    }
    Column(modifier) {
        val note = printed.note
        if (note != null) Tile(Modifier) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                Text(note, Vita.type.small, color = if (printed.failed) colors.rose else colors.muted)
                if (printed.failed) Word(say(R.string.thread_try_again), Modifier.align(Alignment.Start).offset(x = (-12).dp)) { round++ }
            }
        } else if (lines.isNotEmpty()) Tile(Modifier) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = maxHeight), state = list, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                item(key = "cut") { if (printed.cut) Text(say(R.string.thread_earlier_output_not_shown), Vita.type.small, Modifier.padding(bottom = 8.dp), color = colors.faint) }
                itemsIndexed(lines, key = { index, _ -> printed.dropped + index }) { _, line ->
                    BasicText(remember(line, colors) { line.styled(colors) }, style = Vita.type.code.copy(color = colors.ink, lineHeightStyle = EvenLines))
                }
            }
        }
        printed.saved?.let { CutOutput(it) { path -> host.copy(path) } }
    }
}

/** Says that the agent, and so this phone, has only a part of what a command printed. All of it can lie in a file on the computer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CutOutput(saved: SavedOutput, modifier: Modifier = Modifier, onCopy: (String) -> Unit) {
    // In large text the way to the file stands below, and begins where the words do.
    FlowRow(modifier.fillMaxWidth(), verticalArrangement = Arrangement.Center, itemVerticalAlignment = Alignment.CenterVertically) {
        Text(say(R.string.thread_output_cut), Vita.type.small, Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), color = Vita.colors.muted)
        val path = saved.path ?: return@FlowRow
        Word(say(R.string.thread_copy_log_path)) { onCopy(path) }
    }
}
