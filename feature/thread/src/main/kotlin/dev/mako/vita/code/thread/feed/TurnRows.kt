package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardPart
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedTurn

/** The cards of folded turns look like those on Home. */
internal val TurnRound = 26.dp
private val CardSide = 12.dp
private val CardText = 32.dp

/** Between a card and the words before and after it. */
internal val CardGap = 16.dp

/** Folds and unfolds turns, and keeps what is being read in its place meanwhile. */
@Stable
internal class TurnActs(private val host: ThreadHost, private val model: FeedModel, private val scroll: FeedScroll, private val change: (() -> Unit) -> Unit) {
    private val rows get() = scroll.list.layoutInfo.visibleItemsInfo
    private fun key(turn: FeedTurn) = "turn:${turn.id}"

    fun unfold(turn: FeedTurn) = change {
        // A row that is mostly out of sight would show its turn from somewhere in the middle.
        if (rows.any { it.key == key(turn) && it.offset < -it.size / 3 }) scroll.land(key(turn), 0, key(turn), open = true)
        model.unfold(turn)
    }

    /** The row comes where the turn began. Where that is out of sight it comes right above what follows the turn, so that this stays where it is. */
    fun fold(turn: FeedTurn) = change {
        val view = model.view.value
        fun isIn(at: Int) = view.lines.getOrNull(at)?.let(view::turnOf)?.id == turn.id
        val own = rows.filter { row -> view.indexOf(row.key.toString())?.let(::isIn) == true }
        val start = own.firstOrNull()?.takeIf { it.offset >= 0 && !isIn(it.index - 1) }
        // The list holds its place by the first row in sight. Only where that one goes it has to be told, and then nothing glides.
        // With the turn goes the room between it and the cards beside it.
        fun stays(row: LazyListItemInfo) = row.key == key(turn) || !isIn(row.index) && !(view.lines.getOrNull(row.index) is Line.Room && (isIn(row.index - 1) || isIn(row.index + 1)))
        val holds = start != null && stays(rows.first())
        val next = own.lastOrNull()?.let { last -> rows.firstOrNull { it.index > last.index && view.indexOf(it.key.toString()) != null && stays(it) } }
        when {
            holds -> Unit
            start != null -> scroll.land(key(turn), start.offset, key(turn), open = false)
            next != null -> scroll.land(next.key.toString(), next.offset, key(turn), open = false)
            own.isNotEmpty() -> scroll.land(key(turn), 0, key(turn), open = false)
        }
        model.fold(turn)
    }

    /** A long message that closes far down in it would leave the reader somewhere in what follows, so its beginning comes back. */
    fun toggle(line: Line.Sent, open: Boolean) = change {
        if (open && rows.any { it.key == line.key && it.offset < 0 }) scroll.land(line.key, 0, line.key, open = false)
        model.toggleLine(line.key)
    }

    /** Shows or hides how the answer begins, without opening the turn. */
    fun preview(line: Line.Turn) = change { model.toggleLine(line.key) }

    private fun all(turn: FeedTurn, open: Boolean) = change {
        rows.find { it.key == key(turn) }?.let { scroll.land(key(turn), it.offset, key(turn), open) }
        if (open) model.unfoldAll() else model.foldAll()
    }

    /** For the menus of what is in a turn. Null where it can't fold. */
    fun foldAct(run: String?): Act? = model.foldable(run)?.let { turn -> Act(say(R.string.thread_turn_fold), icon = Icons.Fold) { fold(turn) } }

    fun menu(line: Line.Turn, words: String, from: Origin) {
        val turn = line.turn
        val reply = turn.reply
        val several = model.view.value.turns.count { it.folds } > 1
        val answer = if (reply == null) emptyList() else listOf(
            Act(say(R.string.thread_copy_answer), icon = Icons.Copy, done = say(R.string.thread_copied)) { host.copy(reply) },
            Act(say(R.string.thread_share), icon = Icons.Share) { host.shareText(reply) },
        )
        val all = if (!several) null else if (line.open) Act(say(R.string.thread_turns_fold_all), icon = Icons.Fold) { all(turn, open = false) }
        else Act(say(R.string.thread_turns_unfold_all), icon = Icons.Unfold) { all(turn, open = true) }
        val groups = listOfNotNull(answer.ifEmpty { null }, all?.let(::listOf))
        if (groups.isEmpty()) return
        host.menus.open(Menu(MenuHead(words, aside = { Text(shortTimeLabel(turn.endedAt), Vita.type.small, color = Vita.colors.faint) }), groups = groups), from)
    }
}

/** What stands for a turn: the message, what woke the agent, or what else is known. */
private fun headingOf(line: Line.Turn): String {
    val turn = line.turn
    line.title?.let { return it }
    if (turn.compacts) return say(R.string.thread_asked_to_compact_the_context)
    return turn.asked ?: turn.prompt?.attachments?.joinToString(", ") { it.name }?.ifEmpty { null } ?: turn.woke ?: say(R.string.thread_turn_by_itself)
}

/** A finished turn as one row of a card, and the way to fold it again once it is open. With [preview] the row also says how its answer begins. */
@Composable
internal fun TurnRow(host: ThreadHost, line: Line.Turn, preview: Boolean, cards: ListCards, turns: TurnActs, modifier: Modifier) {
    val words = remember(line.turn, line.title, LocalConfiguration.current.locales) { headingOf(line) }
    val color = Vita.colors.raised
    val ground = animateFloatAsState(if (line.open) 0f else 1f, Springs.settle(), label = "ground")
    fun DrawScope.part(much: Float) = drawRect(color, Offset(CardSide.toPx(), 0f), Size(size.width - 2 * CardSide.toPx(), size.height), alpha = much)
    // The row gives way to the line before its turn, and back. The list knows at once how high it will be, so everything below goes one way.
    Box(modifier) {
        AnimatedVisibility(line.open, if (line.open) Modifier else Modifier.noHeight(), Quickly.come, Quickly.leave) { Unfolded(host, line, words, turns) }
        AnimatedVisibility(!line.open, if (line.open) Modifier.noHeight() else Modifier.drawBehind { if (ground.value < 1f) part(ground.value) }, Quickly.come, Quickly.leave) {
            // Its card has let go of it already, so on the way out it has the ground under it itself.
            Folded(host, line, words, preview, cards, turns, if (line.open) Modifier.drawBehind { part(1f) } else Modifier)
        }
    }
}

/** The question comes where the row was, so its words are gone first. */
private val Quickly = Handover(quick = true)

/** What is on its way out takes no more room. */
private fun Modifier.noHeight(): Modifier = layout { measurable, constraints ->
    val leaving = measurable.measure(constraints)
    layout(leaving.width, 0) { leaving.place(0, 0) }
}

/** What was asked, what came of it, and when. Many of them read like the contents of the conversation. How the answer begins comes on demand. */
@Composable
private fun Folded(host: ThreadHost, line: Line.Turn, words: String, preview: Boolean, cards: ListCards, turns: TurnActs, modifier: Modifier) {
    val turn = line.turn
    val origin = rememberOrigin(TurnRound, CardSide)
    val state = say(R.string.thread_turn_folded)
    val large = LocalDensity.current.fontScale > 1.3f
    val reply = turn.said
    Row(
        modifier.fillMaxWidth()
            .cardPart(cards, line.key, CardText, CardText).menuOrigin(origin)
            .touchRow(label = say(R.string.thread_turn_unfold), onLongPress = { turns.menu(line, words, origin) }) { turns.unfold(turn) }
            .padding(start = CardText, end = CardText - PreviewInset)
            .semantics(mergeDescendants = true) { stateDescription = state },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Column(Modifier.weight(1f).padding(top = 14.dp, bottom = if (reply == null) 16.dp else 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(words, Vita.type.row, Modifier.menuPart(origin, OriginPart.Title), maxLines = 3)
            Outcome(line, reply != null)
            rememberRecap(host, turn.id)?.let { Text(it, Vita.type.small, color = Vita.colors.muted, maxLines = 2) }
            if (large) Time(turn, Modifier.menuPart(origin, OriginPart.Aside))
            if (reply != null) AnimatedVisibility(preview, if (preview) Modifier else Modifier.noHeight(), Quickly.come, Quickly.leave) {
                Text(reply, Vita.type.small, Modifier.padding(top = 4.dp), color = Vita.colors.ink.copy(alpha = 0.86f), maxLines = 6)
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            if (!large) Time(turn, Modifier.padding(top = 17.dp, end = PreviewInset).menuPart(origin, OriginPart.Aside))
            if (reply != null) PreviewButton(preview) { turns.preview(line) }
        }
    }
}

/** The button reaches past the text margin, so that its sign ends where the time does. */
private val PreviewInset = 15.dp

@Composable
private fun PreviewButton(open: Boolean, onClick: () -> Unit) {
    val label = say(if (open) R.string.thread_detail_hide_preview else R.string.thread_detail_show_preview)
    val turned by animateFloatAsState(if (open) 180f else 0f, Springs.spatial(), label = "preview")
    Box(Modifier.size(48.dp).semantics { contentDescription = label }.press(label = label, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turned }, 18.dp, Vita.colors.faint)
    }
}

@Composable
private fun Time(turn: FeedTurn, modifier: Modifier) =
    Text(remember(turn.endedAt, LocalConfiguration.current.locales) { shortTimeLabel(turn.endedAt) }, Vita.type.small.copy(fontFeatureSettings = "tnum"), modifier, color = Vita.colors.faint, maxLines = 1)

/** How it ended and what it changed, which tells turns apart that were asked for in the same words. */
@Composable
private fun Outcome(line: Line.Turn, answered: Boolean) {
    val colors = Vita.colors
    val turn = line.turn
    val type = Vita.type.small.copy(fontWeight = FontWeight(500), fontFeatureSettings = "tnum")
    val (words, color) = when (turn.outcome) {
        FeedTurn.Outcome.Done -> say(R.string.thread_done) to colors.muted
        FeedTurn.Outcome.Failed -> say(if (answered) R.string.thread_failed else R.string.thread_turn_failed) to colors.rose
        FeedTurn.Outcome.Stopped -> say(if (answered) R.string.thread_stopped else R.string.thread_turn_stopped) to if (answered) colors.ink else colors.muted
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(words, type, color = color)
        val tally = line.tally ?: return@FlowRow
        if (tally.files > 0) Text(many(R.plurals.thread_changed_files, tally.files), type, color = colors.faint, maxLines = 1)
        if (tally.added > 0) Text("+${tally.added}", type, color = colors.mint, maxLines = 1)
        if (tally.removed > 0) Text("−${tally.removed}", type, color = colors.rose, maxLines = 1)
        if (tally.failedCommands > 0) Text(many(R.plurals.thread_failed_commands, tally.failedCommands), type, color = colors.rose, maxLines = 1)
    }
}

/** Stands before all of an unfolded turn. After a jump into it, the way back to what was being read stands beside it. */
@Composable
private fun Unfolded(host: ThreadHost, line: Line.Turn, words: String, turns: TurnActs) {
    val origin = rememberOrigin(18.dp, 12.dp)
    val map = host.requestMap
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).menuOrigin(origin).touchRow(onLongPress = { turns.menu(line, words, origin) }) { turns.fold(line.turn) }
                .heightIn(min = 48.dp).padding(horizontal = 24.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { Text(say(R.string.thread_turn_fold), Vita.type.small, color = Vita.colors.faint) }
        if (map?.canReturn == true) Box(Modifier.weight(1f, fill = false).padding(end = 12.dp)) {
            Word(say(R.string.thread_return_reading), color = Vita.colors.teal) { map.restore() }
        }
    }
}
