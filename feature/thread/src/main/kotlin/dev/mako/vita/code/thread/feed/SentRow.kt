package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.MdMarkKind
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.LocalLift
import dev.mako.vita.code.ui.dock.catchesWords
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ComposerClip
import dev.mako.vita.protocol.FileQuote
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdSpan
import dev.mako.vita.protocol.MessageAttribution
import dev.mako.vita.protocol.MessageDelivery
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.clipHtml
import dev.mako.vita.protocol.contextReferences
import dev.mako.vita.protocol.encodeClip
import dev.mako.vita.protocol.fileQuotePreview
import dev.mako.vita.protocol.letterEnd
import dev.mako.vita.protocol.messageDelivery
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.pathName
import dev.mako.vita.protocol.promptLink
import dev.mako.vita.protocol.replaceReferences
import dev.mako.vita.protocol.rewindBefore
import dev.mako.vita.protocol.str
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Around the last line of a sent message, which one that the next joins does not have. */
internal val SentEnd = 14.dp
internal val SentGap = 7.dp

/** The corner that points at the one who said it is the small one. */
internal val BubbleShape = RoundedCornerShape(24.dp, 24.dp, 8.dp, 24.dp)

/** Past this a message shows its beginning, so the answer to it stays near. */
private const val FoldedBlocks = 6
private const val FoldedChars = 700
private const val CharsToSpare = 300

/** Short lines, as of a log, fill the page long before their letters are that many. */
private const val FoldedLines = 18
private const val FoldedLinesToSpare = 6

private val MdBlock.lineCount: Int get() = plainText.count { it == '\n' } + 1

/** What shows of a long message until it is opened. Null for one that is short enough, or that would hide nothing. */
internal fun shortened(words: List<MdBlock>): List<MdBlock>? {
    val long = words.size > FoldedBlocks + 2 || words.sumOf { it.plainText.length } > FoldedChars + CharsToSpare || words.sumOf { it.lineCount } > FoldedLines + FoldedLinesToSpare
    return if (long) beginning(words).takeIf { it != words } else null
}

private fun beginning(words: List<MdBlock>): List<MdBlock> {
    var chars = 0
    var lines = 0
    return buildList {
        for (block in words.take(FoldedBlocks)) {
            if (chars >= FoldedChars || lines >= FoldedLines) break
            add(block.begun(FoldedChars - chars, FoldedLines - lines))
            chars += block.plainText.length
            lines += block.lineCount
        }
    }
}

/** Its first [chars] and [lines], unless little more than that is all of it. */
private fun MdBlock.begun(chars: Int, lines: Int): MdBlock {
    val text = plainText
    var end = if (text.length > chars + CharsToSpare) letterEnd(text, chars) else text.length
    if (text.count { it == '\n' } >= lines + FoldedLinesToSpare) {
        var at = -1
        repeat(lines) { at = text.indexOf('\n', at + 1) }
        end = minOf(end, at)
    }
    return if (end == text.length) this else when (this) {
        is MdBlock.Paragraph -> copy(text = this.text.begun(end))
        is MdBlock.Heading -> copy(text = this.text.begun(end))
        is MdBlock.Code -> copy(code = text.substring(0, end), last = false)
        // Its header is a line too.
        is MdBlock.Table -> copy(rows = rows.take((text.substring(0, end).count { it == '\n' } + if (header.isEmpty()) 1 else 0).coerceAtLeast(1)))
        else -> this
    }
}

private fun List<MdSpan>.begun(end: Int): List<MdSpan> {
    var at = 0
    return mapNotNull { span ->
        val from = at
        at += span.text.length
        if (from >= end) null else if (at <= end || span.math || span.image != null || span.link != null) span else span.copy(text = span.text.substring(0, end - from))
    }
}

/** Whether the sign [at] of its words is out of sight until it is opened. The last block of a beginning goes dark. */
internal fun Line.Sent.hides(at: Int): Boolean = when (attribution) {
    MessageAttribution.Agent, MessageAttribution.Automation -> true
    else -> shortened(words)?.let { shown -> at >= shown.dropLast(1).sumOf { it.plainText.length + 1 } } == true
}

/** Something that was sent: the user's own words at the right, everybody else's as one line that opens. */
@Composable
internal fun SentRow(host: ThreadHost, line: Line.Sent, open: Boolean, found: List<MdMark>, onToggle: () -> Unit, turns: TurnActs, modifier: Modifier) {
    when {
        line.opening -> WorkflowOpening(host, line.message.item!!, modifier.padding(horizontal = 24.dp))
        line.message.asksToCompact -> if (line.pending != null) Aside(say(R.string.thread_compacting), modifier)
            else TimedAside(say(R.string.thread_asked_to_compact_the_context), line.message.createdAt, modifier)
        line.attribution == MessageAttribution.Agent -> FromElsewhere(host, line, open, found, onToggle, turns, modifier)
        line.attribution == MessageAttribution.Automation -> FromElsewhere(host, line, open, found, onToggle, turns, modifier)
        else -> Bubble(host, line, open, found, onToggle, turns, modifier)
    }
}

@Composable
private fun Bubble(host: ThreadHost, line: Line.Sent, open: Boolean, found: List<MdMark>, onToggle: () -> Unit, turns: TurnActs, modifier: Modifier) {
    val colors = Vita.colors
    val item = line.message.item
    val guest = line.attribution == MessageAttribution.Guest
    val paint = LocalReplyStyle.current.paint.takeUnless { guest }
    val fill = if (guest) colors.violet.copy(alpha = 0.16f) else paint?.sent ?: colors.lifted
    val ground = paint?.sentBrush ?: remember(fill) { SolidColor(fill) }
    val begins = remember(line.words) { shortened(line.words) }
    // While the hit that is looked at stands further down in the first block, there is no beginning to go back to.
    val long = begins != null && (open || found.none { it.kind == MdMarkKind.FoundActive && it.end > begins.first().plainText.length })
    val shown = if (long && !open) begins!! else line.words
    val origin = rememberOrigin(24.dp, 0.dp)
    val last = LocalLastWords.current
    BoxWithConstraints(modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(top = if (line.joinsPrevious) 4.dp else 26.dp, bottom = if (line.joinsNext) 0.dp else SentEnd)) {
        val room = minOf(maxWidth * 0.86f, 540.dp)
        Column(Modifier.fillMaxWidth().catchesWords(line.message.id), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(SentGap)) {
            if (item?.freshContext == true) Text(say(R.string.thread_new_session), Vita.type.small, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), color = colors.faint)
            if (item?.linkedSender != null && line.attribution == null) Text(item.linkedSender!!.title.ifEmpty { null }?.let { say(R.string.thread_thread_moved_from, it) } ?: say(R.string.thread_thread_moved_from_another_computer), Vita.type.small, Modifier.fillMaxWidth().padding(horizontal = 12.dp), color = colors.faint)
            line.comments.forEach { ReviewComment(host, it, Modifier.widthIn(max = room)) }
            line.quotes.forEach { QuotedFile(host, it, Modifier.widthIn(max = room)) }
            SentMedia(host, line.message.attachments, line.message.context, Modifier.widthIn(max = room), line.message.id)
            if (shown.isNotEmpty()) {
                // Plain words take only the width they need. Code and tables measure themselves, so they get all of it.
                val snug = remember(shown) { shown.all { it is MdBlock.Paragraph && it.text.none { span -> span.math || span.image != null } } }
                Column(
                    Modifier.widthIn(max = room).then(if (snug) Modifier.width(IntrinsicSize.Max) else Modifier)
                        .startsLast(last, 0).menuOrigin(origin).background(ground, BubbleShape)
                        .touchRow(label = if (long) (if (open) say(R.string.thread_show_less) else say(R.string.thread_show_full_message)) else null, inset = 0.dp, onLongPress = { host.messageMenu(line, origin, turns) }) { if (long) onToggle() }
                        .padding(horizontal = 18.dp, vertical = 13.dp),
                ) {
                    Column(
                        if (long && !open) Modifier.drawWithContent {
                            drawContent()
                            val height = 44.dp.toPx().coerceAtMost(size.height)
                            val end = if (guest) fill else lerp(fill, colors.raised, 0.2f)
                            drawRect(Brush.verticalGradient(listOf(end.copy(alpha = 0f), end), size.height - height, size.height))
                        } else Modifier,
                    ) { shown.forEachIndexed { at, block -> MarkdownBlock(block, Modifier, found.inBlock(line.words, at)) } }
                    if (long) Text(if (open) say(R.string.thread_show_less) else say(R.string.thread_show_full_message), Vita.type.label, Modifier.padding(top = 8.dp), color = colors.muted)
                }
            }
            Below(host, line, origin, turns)
        }
    }
}

/** When it was sent, or what it is waiting for. */
@Composable
private fun Below(host: ThreadHost, line: Line.Sent, origin: Origin, turns: TurnActs) {
    val colors = Vita.colors
    val pending = line.pending
    val steer = line.message.steers && !line.continuesSteer
    val delivery = messageDelivery(line.message)
    val unread = delivery == MessageDelivery.Unread
    val lost = delivery == MessageDelivery.Failed || delivery == MessageDelivery.Cancelled
    Row(Modifier.startsLast(LocalLastWords.current, 1), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        val status = when {
            pending != null -> if (pending.waiting) say(R.string.thread_waiting_for, host.machine) else if (pending.sending) say(R.string.thread_sending) else say(R.string.thread_pending)
            unread -> say(R.string.thread_steer_waiting_to_be_read)
            else -> listOfNotNull(line.guest, say(R.string.thread_sent_by_t3_code).takeIf { line.attribution == MessageAttribution.Server }, say(R.string.thread_steer).takeIf { steer }).joinToString(" · ").ifEmpty { null }
        }
        // A pending draft has a local queue time but no sent time yet.
        val time = if (pending == null) rememberChatTime(line.message.createdAt) else null
        val words = listOfNotNull(status, time).joinToString(" · ")
        Text(words, Vita.type.small.copy(fontFeatureSettings = "tnum", textAlign = TextAlign.End), Modifier.weight(1f, fill = false)
            .padding(start = 12.dp, end = if (lost) 0.dp else 4.dp), color = colors.faint, maxLines = 2)
        if (lost) Lost(delivery, Modifier.padding(start = 6.dp, end = 4.dp))
        // On its way up what stands beside the message passes Send, right under a second tap.
        val landed = LocalLift.current.flying != line.message.id
        val chat = host.shell
        val parent = chat?.forkParent
        if (parent != null && pending == null && line.message.runId != null &&
            line.message.runId == chat.forkedFrom?.get("runId").str() && line.message.startsTurn
        ) {
            IconButton(Icons.Compare, say(R.string.thread_compare_answers), Modifier.besideWords(), tint = colors.teal, enabled = landed) {
                host.compareForks(listOf(Fork(parent, chat.id, line.message.runId)))
            }
        }
        // Nothing else says that a message can be held.
        if (line.newest && pending == null) IconButton(Icons.More, say(R.string.thread_more_about_message), Modifier.besideWords(), tint = colors.muted, enabled = landed) { host.messageMenu(line, origin, turns) }
        // The guard of the second tap runs by the clock, and a slow phone can still be on the way then.
        if (pending != null && !pending.sending) {
            val ready = rememberRecallReady(pending)
            IconButton(Icons.Pencil, say(R.string.thread_edit_this_message), Modifier.besideWords(), tint = colors.muted, enabled = landed && ready) { host.recall(pending) }
        }
    }
    line.message.item?.modelSwitch?.let { change ->
        val config by host.connection.config.collectAsStateWithLifecycle()
        remember(change, config, LocalConfiguration.current.locales) { switchLabel(config, change) }?.let { label ->
            Text(label, Vita.type.small, Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), color = colors.faint)
        }
    }
}

/**
 * As large to a finger as any other, and no taller than the words beside it. It goes from one message to the next while
 * that one is on its way up, and a row that gets lower then would let it land beside its place.
 */
private fun Modifier.besideWords(): Modifier = layout { measurable, constraints ->
    val placed = measurable.measure(constraints.copy(minHeight = 0))
    layout(placed.width, 0) { placed.place(0, -placed.height / 2) }
}

/** A message that never went out, or was stopped before the agent read it. */
@Composable
private fun Lost(delivery: MessageDelivery, modifier: Modifier) {
    val cancelled = delivery == MessageDelivery.Cancelled
    val spoken = if (cancelled) say(R.string.thread_steer_not_read) else say(R.string.thread_not_sent)
    Text(if (cancelled) say(R.string.thread_cancelled) else say(R.string.thread_not_sent), Vita.type.small, modifier.semantics { contentDescription = spoken }, color = Vita.colors.rose, maxLines = 1)
}

/**
 * So soon after Send nobody means the pencil. It comes to where Send was, with its page or on the way up, right under a
 * second tap, and that would take back what has just been sent.
 */
private const val JustSentMs = 800L

/** Keep the pencil visibly disabled for the same interval that prevents a second tap on Send. */
@Composable
private fun rememberRecallReady(pending: Pending): Boolean {
    val wait = remember(pending.entryId, pending.createdAt) {
        val age = System.currentTimeMillis() - pending.createdAt
        if (age in 0 until JustSentMs) JustSentMs - age else 0L
    }
    var ready by remember(pending.entryId, wait) { mutableStateOf(wait == 0L) }
    if (!ready) LaunchedEffect(pending.entryId, wait) {
        delay(wait)
        ready = true
    }
    return ready
}

/** Takes an unsent message back into the composer. */
private fun ThreadHost.recall(pending: Pending) = act {
    if (graph.outbox.recall(pending.entryId) == null) navigator.toast(say(R.string.thread_that_message_is_already_on_its))
}

/** The words of a message without the marks its chips are made of. */
private fun plain(text: String) = replaceReferences(text) { it.label }

private fun ThreadHost.messageMenu(line: Line.Sent, from: Origin, turns: TurnActs) {
    val message = line.message
    val text = message.text
    val said = plain(text)
    val records = message.context?.get("records").arr().orEmpty().mapNotNull { it.obj() }
    val point = if (line.pending == null && may(Scope.OrchestrationOperate)) states.value.rewindBefore(message.id) else null
    val head = chatMenuHead(said.trim().lineSequence().first(), message.createdAt.takeIf { line.pending == null })
    val use = listOfNotNull(
        line.pending?.takeIf { !it.sending }?.let { Act(say(R.string.thread_edit), icon = Icons.Rename) { recall(it) } },
        Act(say(R.string.thread_copy), icon = Icons.Copy, done = say(R.string.thread_copied)) {
            // The chips travel along, so pasting into a composer brings them back.
            val clip = if (records.isEmpty() || contextReferences(text).isEmpty()) null else encodeClip(ComposerClip(environmentId, threadId, records))
            copy(if (clip == null) said else text, clip?.let { clipHtml(said, it) })
        },
        if (line.pending == null) bookmarkAct(message.id) else null,
        Act(say(R.string.thread_share), icon = Icons.Share) { shareText(said) },
        if (said.isNotBlank() && line.attribution == null) Act(say(CoreR.string.core_prompt_save), icon = Icons.SaveView) {
            navigator.toast(say(if (SavedPrompts.save(graph.prefs, text)) CoreR.string.core_prompt_saved else CoreR.string.core_prompt_there))
        } else null,
        Act(say(R.string.thread_copy_prompt_link), icon = Icons.Link, note = say(R.string.thread_copy_prompt_link_about)) { copy(promptLink(said)) }.takeIf { said.isNotBlank() && promptLink(said).length <= 8_000 },
    )
    // What goes away is said on the next page, which also asks about the files.
    val back = point?.let { Act(say(R.string.thread_go_back_to_before_this), icon = Icons.GoBack, danger = true, note = say(R.string.thread_go_back_about)) { rewind(it, message) } }
    menus.open(Menu(head, groups = listOfNotNull(use, turns.foldAct(message.runId)?.let(::listOf), back?.let(::listOf))), from)
}

/** A message another agent or an automation sent, as one line. */
@Composable
private fun FromElsewhere(host: ThreadHost, line: Line.Sent, open: Boolean, found: List<MdMark>, onToggle: () -> Unit, turns: TurnActs, modifier: Modifier) {
    val colors = Vita.colors
    val item = line.message.item
    val automation = line.attribution == MessageAttribution.Automation
    val links = LocalThreadLinks.current
    val linked = item?.linkedSender
    val sender = item?.senderThreadId
    val name = when {
        automation -> taskTitle(host, line.taskId)?.let { say(R.string.thread_automation, it) } ?: say(R.string.thread_automation_2)
        linked != null -> linked.title.ifEmpty { say(R.string.thread_another_agent_2) }
        sender != null -> links.titleOf(sender) ?: say(R.string.thread_another_agent_2)
        else -> say(R.string.thread_another_agent_2)
    }
    val origin = rememberOrigin(22.dp, 12.dp)
    val first = remember(line.words) { line.words.firstOrNull { it.plainText.isNotBlank() }?.plainText?.lineSequence()?.first().orEmpty() }
    Column(modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(
            Modifier.fillMaxWidth().menuOrigin(origin).touchRow(label = if (open) say(R.string.thread_hide_the_message) else say(R.string.thread_show_the_message), onLongPress = { host.messageMenu(line, origin, turns) }, onClick = onToggle)
                .heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, Vita.type.label, Modifier.weight(1f), maxLines = 1)
                ChatTime(line.message.createdAt, clockOnly = true)
            }
            messageDelivery(line.message).takeIf { it == MessageDelivery.Failed || it == MessageDelivery.Cancelled }?.let { Lost(it, Modifier) }
            if (!open) Text(first, Vita.type.small, color = colors.muted, maxLines = 1)
        }
        if (open) {
            line.words.forEachIndexed { at, block -> MarkdownBlock(block, Modifier.fillMaxWidth().padding(horizontal = 24.dp), found.inBlock(line.words, at)) }
            SentMedia(host, line.message.attachments, line.message.context, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), line.message.id)
            if (linked != null) Word(say(R.string.thread_open_thread), Modifier.padding(start = 12.dp)) { links.openThread(linked.environmentId, linked.threadId, linked.title) }
            else if (sender != null) Word(say(R.string.thread_open_thread), Modifier.padding(start = 12.dp)) { host.navigator.open(Route.Thread(host.environmentId, sender, links.titleOf(sender).orEmpty())) }
        }
    }
}

/** What the automation that sent a prompt is called. */
@Composable
private fun taskTitle(host: ThreadHost, taskId: String?): String? {
    if (taskId == null) return null
    val title by produceState<String?>(null, host, taskId) {
        value = withTimeoutOrNull(5_000) {
            runCatching {
                host.connection.stream("scheduledTasks.subscribe").first().obj()?.get("tasks").arr().orEmpty().mapNotNull { it.obj() }.find { it["id"].str() == taskId }?.let { it["title"].str() ?: it["name"].str() }
            }.getOrNull()
        }
    }
    return title
}

/** A comment on changed lines, with the lines it is about. */
@Composable
private fun ReviewComment(host: ThreadHost, record: kotlinx.serialization.json.JsonObject, modifier: Modifier) {
    val colors = Vita.colors
    val path = record["filePath"].str().orEmpty()
    val words = record["text"].str() ?: record["comment"].str()
    val diff = record["diff"].str().orEmpty()
    val short = remember(diff) { diff.trimEnd().lines().let { if (it.size > 9) it.take(8) + "…" else it }.joinToString("\n") }
    Column(
        modifier.background(colors.raised, Shapes.action).touchRow(label = say(R.string.thread_show_the_comment), inset = 0.dp) { host.openContext(record) }.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(listOfNotNull(pathName(path), record["rangeLabel"].str(), record["sectionTitle"].str()).joinToString(" · "), Vita.type.small, Modifier.padding(horizontal = 14.dp), color = colors.muted, maxLines = 1)
        if (!words.isNullOrBlank()) Text(words, Vita.type.body, Modifier.padding(horizontal = 14.dp))
        if (short.isNotBlank()) CodeTile(short, record["fenceLanguage"].str() ?: "diff")
    }
}

/** Lines of a file the user quoted. */
@Composable
private fun QuotedFile(host: ThreadHost, quote: FileQuote, modifier: Modifier) {
    val colors = Vita.colors
    val preview = remember(quote) { fileQuotePreview(quote.record) }
    val path = quote.record["filePath"].str().orEmpty()
    Column(
        modifier.background(colors.raised, Shapes.tile).touchRow(label = say(R.string.thread_show_the_quoted_lines), inset = 0.dp) { host.openContext(quote.record) }.padding(horizontal = 14.dp, vertical = 10.dp)
            .semantics(mergeDescendants = true) { contentDescription = say(R.string.thread_quote_from, path) },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(listOfNotNull(pathName(path), quote.record["rangeLabel"].str()).joinToString(" · "), Vita.type.small, color = colors.muted, maxLines = 1)
        preview.lines.forEach { line ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("${line.number}", Vita.type.code, color = colors.faint, maxLines = 1)
                BasicText(line.text, style = Vita.type.code.copy(color = colors.ink), maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}
