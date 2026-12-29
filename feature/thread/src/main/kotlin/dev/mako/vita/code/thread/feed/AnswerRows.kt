package dev.mako.vita.code.thread

import android.content.Intent
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.composer.templateInComposer
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalMarkdown
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.isPress
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.BubblePaint
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.changedLines
import dev.mako.vita.protocol.ArtifactTemplate
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdPlace
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** Above the first line of an answer. */
internal val AnswerTop = 12.dp

internal data class ReplyStyle(val paint: BubblePaint? = null, val close: Boolean = false, val large: Boolean = false)
internal val LocalReplyStyle = compositionLocalOf { ReplyStyle() }
internal val LocalChatBubbles = compositionLocalOf { true }

internal enum class AnswerEdges(val top: Boolean, val bottom: Boolean) {
    Single(true, true), Start(true, false), Middle(false, false), End(false, true),
}

// Look at the visible neighbours. A folded heading or an embedded interactive card
// can separate blocks that are contiguous in the original Markdown.
internal fun List<Line>.answerEdges(index: Int, line: Line.Block): AnswerEdges {
    val above = (getOrNull(index - 1) as? Line.Block)?.messageId == line.messageId
    val below = (getOrNull(index + 1) as? Line.Block)?.messageId == line.messageId
    return when {
        above -> if (below) AnswerEdges.Middle else AnswerEdges.End
        below -> AnswerEdges.Start
        else -> AnswerEdges.Single
    }
}

/** Markdown blocks remain separate lazy rows, joined by flush sides within a reply. */
@Composable
internal fun BlockRow(host: ThreadHost, links: ThreadLinks, line: Line.Block, found: List<MdMark>, modifier: Modifier,
    edges: AnswerEdges, reveal: Boolean, onTouch: () -> Unit) {
    val aloud = host.graph.aloud
    val reading = aloud.isReading(line.messageId)
    val marks = if (reading) found + aloud.marksFor(line.messageId, line.block) else found
    val tap: ((Int) -> Unit)? = if (reading) ({ offset -> aloud.tapped(line.messageId, line.block, offset) }) else if (line.offers) ({ onTouch() }) else null
    val place = modifier.then(if (line.first && line.offers) Modifier.brings(onTouch) else Modifier).fillMaxWidth()
    val style = LocalReplyStyle.current
    val topSpace = if (style.close) 6.dp else AnswerTop
    val bubble = LocalChatBubbles.current
    val fit = bubble && edges == AnswerEdges.Single && line.block is MdBlock.Paragraph && line.block.place == MdPlace()
    var words by remember(line.key) { mutableStateOf<TextLayoutResult?>(null) }
    val colors = Vita.colors
    val ground = if (bubble) style.paint?.reply ?: colors.raised else colors.ground
    val last = LocalLastWords.current?.takeIf { line.block is MdBlock.Paragraph && line.block.place == MdPlace() }
    val surface = if (!bubble) place.padding(horizontal = 24.dp).padding(top = if (line.first) topSpace else 0.dp)
    else place.padding(start = 10.dp, end = 22.dp, top = if (edges.top) 6.dp else 0.dp)
        .drawWithCache {
            val layout = if (fit) words else null
            val rtl = layoutDirection == LayoutDirection.Rtl
            val inset = 14.dp.toPx()
            val extent = if (layout == null || layout.lineCount > 5) size.width else {
                val used = (0 until layout.lineCount).maxOf {
                    if (rtl) layout.size.width - layout.getLineLeft(it) else layout.getLineRight(it)
                }
                (used + 2 * inset).coerceIn(minOf(size.width, 48.dp.toPx()), size.width)
            }
            val big = CornerRadius(22.dp.toPx())
            val top = if (edges.top) big else CornerRadius.Zero
            val bottom = if (edges.bottom) big else CornerRadius.Zero
            val tail = if (edges.bottom) CornerRadius(7.dp.toPx()) else CornerRadius.Zero
            val path = Path().apply {
                addRoundRect(RoundRect(if (rtl) size.width - extent else 0f, 0f, if (rtl) size.width else extent,
                    size.height, top, top, if (rtl) tail else bottom, if (rtl) bottom else tail))
            }
            onDrawBehind { drawPath(path, ground) }
        }.padding(start = 14.dp, end = 14.dp, top = if (edges.top) topSpace else 0.dp,
            bottom = if (edges.bottom) topSpace else 0.dp)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val readingDensity = remember(density, style.large) {
        if (style.large) androidx.compose.ui.unit.Density(density.density, density.fontScale * 1.12f) else density
    }
    Box(surface) { CompositionLocalProvider(androidx.compose.ui.platform.LocalDensity provides readingDensity) {
        val content = Modifier.fillMaxWidth().within(last)
        if (line.block is MdBlock.Media) {
            CompositionLocalProvider(LocalMarkdown provides remember(links, line.sizes) { links.with(line.sizes) }) {
                MarkdownBlock(line.block, content, marks, line.live, ground)
            }
        } else MarkdownBlock(line.block, content, marks, reveal, ground, onTap = tap, lead = line.lead,
            onTextLayout = if (fit) ({ words = it; last?.read(it); Unit }) else last?.let { it::read })
    }
    }
}

/** Lets switches and keys bring out what an answer offers, as a finger on its words does. */
@Composable
private fun Modifier.brings(onTouch: () -> Unit): Modifier {
    val keys = LocalInputModeManager.current
    return semantics(mergeDescendants = true) { onClick(say(R.string.thread_more_about_this_answer)) { onTouch(); true } }
        .onKeyEvent { event -> event.isPress().also { if (it) onTouch() } }
        .focusProperties { canFocus = keys.inputMode == InputMode.Keyboard }.focusable()
}

/** Keep the timestamp when the answer is still arriving or its controls are folded away. */
@Composable
internal fun ActionsRow(host: ThreadHost, model: FeedModel, line: Line.ReplyFooter, turns: TurnActs, modifier: Modifier) {
    val colors = Vita.colors
    val last = LocalLastWords.current
    val time = rememberChatTime(line.at)
    val stamp = Vita.type.small.copy(color = if (line.failed) colors.rose else colors.faint, fontFeatureSettings = "tnum")
    if (line.buttons == Line.ReplyFooter.Buttons.None) {
        if (time != null) BasicText(time, modifier.lastRow(last).padding(horizontal = 24.dp).padding(top = 6.dp, bottom = 4.dp)
            .within(last), stamp, onTextLayout = last?.let { it::read })
        return
    }
    fun text() = model.markdownOf(line.messageId).orEmpty()
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_200)
            copied = false
        }
    }
    val origin = rememberOrigin(18.dp, 12.dp)
    Row(modifier.fillMaxWidth().menuOrigin(origin).lastRow(last).padding(start = 9.dp, end = 24.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(if (copied) Icons.Check else Icons.Copy, if (copied) say(R.string.thread_copied) else say(R.string.thread_copy_answer), tint = colors.muted) { host.copy(text()); copied = true }
        if (line.buttons == Line.ReplyFooter.Buttons.All) {
            ReadAloudButton(host, line.messageId, { text() })
            IconButton(Icons.More, say(R.string.thread_more_about_this_answer), tint = colors.muted) {
                val changed = host.states.value.checkpoints.filter { it.runId == line.runId && it.files.isNotEmpty() }.maxByOrNull { it.capturedAt }?.files
                host.menus.open(
                    Menu(
                        chatMenuHead(model.opening(line.messageId), line.at),
                        groups = listOfNotNull(listOfNotNull(
                            if (line.canFork && line.runId != null && host.may(Scope.OrchestrationOperate)) Act(say(R.string.thread_new_from_here), icon = Icons.FromHere, note = say(R.string.thread_new_from_here_about)) { host.fork(line.runId) } else null,
                            changed?.let { files -> Act(say(dev.mako.vita.code.core.R.string.core_menu_show_changes), changedLines(files.sumOf { it.additions }, files.sumOf { it.deletions }, colors), Icons.Changes) { host.navigator.open(Route.Review(host.environmentId, host.threadId, runId = line.runId)) } },
                            host.bookmarkAct(line.messageId),
                            Act(say(R.string.thread_share), icon = Icons.Share) { host.shareText(text()) },
                        ), host.triesAgain(model.view.value, line.runId)?.let(host::againActs), turns.foldAct(line.runId)?.let(::listOf)),
                    ),
                    origin,
                )
            }
        }
        val label = when {
            !line.failed -> time
            time == null -> say(R.string.thread_failed)
            else -> say(R.string.thread_failed_at, time)
        }
        if (label != null) BasicText(label, Modifier.weight(1f).padding(start = 6.dp).within(last), stamp, onTextLayout = last?.let { it::read })
    }
}

internal fun ThreadHost.shareText(text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { graph.context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Starts a thread from a finished turn and opens it. */
internal fun ThreadHost.fork(runId: String) {
    val target = UUID.randomUUID().toString()
    val title = say(R.string.thread_fork, shell?.title ?: say(R.string.thread_thread))
    act {
        connection.dispatch("thread.fork") {
            put("createdBy", "user")
            put("creationSource", "mobile")
            put("sourceThreadId", threadId)
            put("targetThreadId", target)
            putJsonObject("sourcePoint") { put("type", "run"); put("runId", runId) }
            put("title", title)
        }
        navigator.open(Route.Thread(environmentId, target, title))
    }
}

/** A template made from this work, and the words that use it. */
@Composable
internal fun TemplateRow(host: ThreadHost, template: ArtifactTemplate, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(template.name, Vita.type.row, maxLines = 2)
            Text(template.kind.label, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
        }
        if (host.may(Scope.OrchestrationOperate)) Word(say(R.string.thread_use_template)) {
            if (!templateInComposer(host.graph, host.environmentId, host.threadId, template.prompt)) host.navigator.toast(say(R.string.thread_your_message_has_no_room_left))
        }
    }
}

@Composable
internal fun PlanActionsRow(host: ThreadHost, model: FeedModel, line: Line.PlanActions, modifier: Modifier) {
    fun text() = model.markdownOf(line.itemId).orEmpty().trimEnd() + "\n"
    FlowRow(modifier.fillMaxWidth().padding(start = 12.dp, end = 24.dp, top = 4.dp, bottom = 6.dp)) {
        if (!line.streaming) {
            Word(say(R.string.thread_copy_plan), color = Vita.colors.muted) { host.copy(text()) }
            if (host.cwd != null && host.may(Scope.FilesystemWrite)) Word(say(R.string.thread_save_to_workspace), color = Vita.colors.muted) { host.savePlan(text()) }
        }
        ChatTime(line.at, Modifier.align(Alignment.CenterVertically).padding(start = 12.dp))
    }
}

private fun ThreadHost.savePlan(text: String) = navigator.sheet { close ->
    var path by remember { mutableStateOf("plan.md") }
    SheetBody(say(R.string.thread_save_plan)) {
        Text(say(R.string.thread_the_path_starts_at_this_threads), Vita.type.small, Modifier.padding(bottom = 12.dp), color = Vita.colors.muted)
        TextBox(path, { path = it }, say(R.string.thread_path_in_the_workspace))
        Button(say(R.string.thread_save), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = path.isNotBlank()) {
            close()
            act {
                val saved = connection.call("projects.writeFile", buildJsonObject { put("cwd", cwd); put("relativePath", path.trim()); put("contents", text) }).obj()
                navigator.toast(say(R.string.thread_saved_as, saved?.get("relativePath").str() ?: path.trim()))
            }
        }
    }
}
