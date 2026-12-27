package dev.mako.vita.code.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.data.ThreadAlerts
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.onward
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.motion.Solid
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.uncovered
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.formatDuration
import dev.mako.vita.protocol.markedRanges
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay

/** Between two facts on one line. It never starts the next one. */
internal const val Between = "\u00A0· "

/** From this text size on a time stands under its title. */
internal const val LargeText = 1.45f

/**
 * The one rhythm of everything on these pages: a tile, a name, one line below it, and a time across from
 * the name. Without a [line] the name stands in the middle of the tile.
 */
@Composable
internal fun Beat(
    modifier: Modifier = Modifier,
    tile: (@Composable () -> Unit)? = null,
    aside: (@Composable (Modifier) -> Unit)? = null,
    line: (@Composable () -> Unit)? = null,
    name: @Composable (Modifier) -> Unit,
) {
    val large = LocalDensity.current.fontScale >= LargeText
    val lines = Vita.type.row.lineHeight
    val below = Vita.type.small.lineHeight
    // The tile is centered on the name and its line at any text size, also when the name goes on.
    val down = if (line == null) 0.dp else with(LocalDensity.current) { ((lines.toDp() + below.toDp() + 2.dp - MarkSize) / 2).coerceAtLeast(0.dp) }
    Row(
        modifier.fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = CardText, vertical = 12.dp),
        verticalAlignment = if (line == null) Alignment.CenterVertically else Alignment.Top,
    ) {
        if (tile != null) Box(Modifier.padding(top = down).size(TextInset, MarkSize), contentAlignment = Alignment.CenterStart) { tile() }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                name(Modifier.weight(1f))
                if (aside != null && !large) aside(Modifier.firstLine().padding(start = 12.dp))
            }
            if (aside != null && large) aside(Modifier)
            line?.invoke()
        }
    }
}

/** What a thread says below its name. A [kind] gives it a color. */
internal data class Word(val text: String, val kind: ThreadStatus? = null, /** Where it is, and so nothing new. */ val place: Boolean = false, /** Said more quietly behind it. */ val after: String? = null)

/** Where a thread is. Its computer only if the project lies on several. Inside a group or a folder only what its heading does not say. */
internal fun ThreadRow.place(/** Somebody has to decide about it, so its computer is named wherever there are several. */ decides: Boolean = false): String? = listOfNotNull(
    project.takeIf { it.isNotEmpty() && (group?.project ?: !(inFolder || narrowed)) }, machine.takeIf { group?.machine ?: (decides || twofold) }, branch.takeIf { group == null },
).joinToString(Between).ifEmpty { null }

/**
 * The one thing about a thread that is worth its line now: what it asks, what it does, why it stopped, what came
 * out. One with no news says where it is. [doing] is known only while somebody looks. [tells] is a page about results.
 */
internal fun ThreadRow.word(doing: String? = null, tells: Boolean = false): Word? {
    val place = place()
    if (messageId != null && note != null) return Word(note)
    if (pending) return Word(say(R.string.home_status_pending), after = place)
    return when (status?.kind) {
        ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> Word(status.text, status.kind, after = this.place(decides = true))
        ThreadStatus.Failed, ThreadStatus.Limited -> Word(note ?: status.text, status.kind)
        ThreadStatus.Working -> doing?.let { Word(it) } ?: status.text.takeIf { status.running == R.string.home_status_goal_for }?.let { Word(it, after = place) } ?: Word(place ?: status.text, place = place != null)
        ThreadStatus.Preparing, ThreadStatus.Waiting, ThreadStatus.Connecting, ThreadStatus.Offline -> Word(status.text, after = place)
        ThreadStatus.Done, ThreadStatus.Ready, null -> when {
            status?.woke == true -> Word(status.text, status.kind, after = place)
            said != null && (tells || unread || place == null) -> Word(said)
            else -> place?.let { Word(it, place = true) }
        }
    }
}

@Composable
internal fun ReplyDraft(draft: String) {
    Text(stringResource(R.string.home_unsent_draft) + Between + draft, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
}

/** A thread in the rhythm of all of them. */
@Composable
internal fun ThreadBeat(
    row: ThreadRow,
    word: Word?,
    modifier: Modifier = Modifier,
    /** How many lines the [word] may take. */
    lines: Int = 1,
    /** The word changes while somebody reads, so the new one comes in over the old one. */
    changes: Boolean = false,
    selecting: Boolean = false,
    selected: Boolean = false,
    taps: RowTaps? = null,
    /** It has just ended. */
    done: Boolean = false,
    /** On the board: it counts the seconds of a running turn, and says who waits for the user. */
    fine: Boolean = false,
    /** How far the agent is with its own list, as a bar of its own. */
    steps: PlanProgress? = null,
    facts: (@Composable RowScope.() -> Unit)? = null,
) {
    val colors = Vita.colors
    val large = LocalDensity.current.fontScale >= LargeText
    Beat(
        modifier.then(if (row.stale) Modifier.alpha(0.76f) else Modifier),
        tile = if (row.group == null && !row.inFolder && !selecting && bare()) null else ({
            if (selecting) SelectMark(selected)
            else if (row.group == null && !row.inFolder) ProjectIcon(row.mark, Modifier.menuPart(OriginPart.Tile), dimmed = row.slim, on = colors.raised.takeIf { !row.stale })
        }),
        aside = { Solid({ !row.stale }) { Aside(row, it.menuPart(OriginPart.Aside), taps, done, fine) } },
        line = if (word == null && row.draft == null) null else (@Composable line@{
            if (word == null) {
                row.draft?.let { ReplyDraft(it) }
                return@line
            }
            val said = @Composable { now: Word ->
                // On the board the tile and the word across from the name have the color already.
                val own = now.kind?.let { if (fine && row.status?.asks == true) colors.ink else Vita.of(it) }
                BasicText(
                    remember(now, row.sought, colors, own) { now.shown(row.sought, colors.muted, colors.ink, own) },
                    (if (row.status?.woke == true && taps != null) Modifier.press(onClick = taps.onWoke) else Modifier).then(if (now.place) Modifier.menuPart(OriginPart.Detail) else Modifier),
                    Vita.type.small, maxLines = if (large) lines + 1 else lines, overflow = TextOverflow.Ellipsis,
                )
            }
            val words = @Composable { if (changes) Changing(word, { listOf(it.text, it.kind, it.after) }) { said(it) } else said(word) }
            val links = @Composable { place: RowScope -> if (facts != null) place.facts() else RowFacts(row, word, taps) }
            if (large) {
                words()
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { links(this) }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { words() }
                    links(this)
                }
            }
            row.draft?.let { ReplyDraft(it) }
            if (steps != null) StepsBar(steps, row.status?.kind == ThreadStatus.Working, Modifier.padding(top = 7.dp, bottom = 2.dp))
        }),
    ) { place ->
        Text(row.title, Vita.type.row, place.menuPart(OriginPart.Title, colors.ink).alpha(if (row.retitling) 0.45f else 1f), maxLines = if (large) 3 else 2)
    }
}

/** [text] with the words of a search in [ink]. */
private fun found(text: String, sought: String, ink: Color): AnnotatedString = buildAnnotatedString {
    append(text)
    markedRanges(sought, text).forEach { addStyle(SpanStyle(color = ink), it.first, (it.last + 1).coerceAtMost(text.length)) }
}

private fun Word.shown(sought: String?, quiet: Color, ink: Color, own: Color?): AnnotatedString = buildAnnotatedString {
    withStyle(SpanStyle(color = own ?: quiet)) { append(if (sought == null) AnnotatedString(text) else found(text, sought, ink)) }
    if (after != null) withStyle(SpanStyle(color = quiet)) { append(Between); append(after) }
}

/**
 * One fact at the end of the line, or it gets crowded there: the pull request, else the issue, else which agent
 * it is. The last two only where the line has nothing else to say.
 */
@Composable
private fun RowFacts(row: ThreadRow, word: Word, taps: RowTaps?) {
    val agent = row.providers.lastOrNull().orEmpty()
    when {
        row.pull != null && row.group?.pull != false -> Pull(row.pull, Modifier, taps?.onPull)
        !word.place -> Unit
        row.issues.isNotEmpty() -> Issues(row, Modifier, taps)
        agent.isNotEmpty() && row.group?.model != false -> Text(agent, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
    }
}

/** Across from the name: how long it runs or since when it rests, and what else is true about it. */
@Composable
internal fun Aside(row: ThreadRow, modifier: Modifier = Modifier, taps: RowTaps? = null, done: Boolean = false, fine: Boolean = false) {
    val colors = Vita.colors
    val status = row.status
    Row(modifier.numbered(row), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Signs(row, taps)
        when {
            done -> JustDone()
            fine && status?.asks == true && !row.pending -> Text(stringResource(R.string.home_for_you), Vita.type.value.copy(fontWeight = FontWeight(500)), color = Vita.of(status.kind), maxLines = 1)
            status?.since != null && !row.pending -> Running(status.since, Vita.of(status.kind), rowClock(row), fine)
            else -> {
                if (row.unread && !row.slim) {
                    val words = stringResource(R.string.home_board_unread)
                    Box(Modifier.size(7.dp).background(colors.ink, CircleShape).semantics { contentDescription = words })
                }
                Text(row.time, Vita.type.value, color = colors.muted, maxLines = 1)
            }
        }
    }
}

@Composable
internal fun Signs(row: ThreadRow, taps: RowTaps?) {
    val colors = Vita.colors
    if (row.pressure != null) Box(if (taps != null) Modifier.press(onClick = taps.onPressure) else Modifier) { Icon(HomeIcons.Warning, size = 15.dp, color = colors.amber, stroke = 2.1f) }
    if (row.alerts != ThreadAlerts.All) {
        val off = row.alerts == ThreadAlerts.None
        val label = stringResource(if (off) dev.mako.vita.code.core.R.string.core_thread_muted else dev.mako.vita.code.core.R.string.core_thread_alerts_needed)
        Box(Modifier.semantics { contentDescription = label }) {
            Icon(if (off) Icons.Bell + "M4 4L20 20" else Icons.Bell, size = 15.dp, color = colors.faint)
        }
    }
    if (row.queued) Icon(HomeIcons.Queue, size = 15.dp, color = colors.faint)
    if (row.pinned) Icon(Icons.Pin, size = 14.dp, color = colors.faint)
}

/** A running clock, whose figures roll. With [fine] it counts seconds for an hour, else only for a minute, so that a long list stays calm. */
@Composable
private fun Running(since: Long, color: Color, clock: () -> Long, fine: Boolean) {
    val seconds = elapsed(since, clock, fine)
    // The longest it says before and after the first hour. The name beside it keeps its lines while it counts. With large text none is beside it.
    val beside = fine && LocalDensity.current.fontScale < LargeText
    val room = remember(beside, LocalConfiguration.current) { if (beside) listOf(3_599_000L, 86_340_000L).map(::formatDuration) else emptyList() }
    Figures(if (fine) formatDuration(seconds * 1000) else sayElapsed(seconds), Vita.type.value.copy(fontWeight = FontWeight(500)), up = true, color = color, clock = true, room = room, on = Vita.colors.raised)
}

/** So many steps are told apart. More would be splinters, so they become one line with a share. */
internal const val MostSteps = 8

/** The agent's own list: what is done, the step it is at, and what is still to come. */
@Composable
internal fun StepsBar(plan: PlanProgress, works: Boolean, modifier: Modifier = Modifier) {
    val words = stringResource(R.string.home_spoken_steps, plan.done, plan.total)
    val color = if (works) Vita.of(ThreadStatus.Working) else Vita.colors.faint
    val quiet = Vita.colors.ink.copy(alpha = 0.12f)
    val done = animateFloatAsState(plan.done / plan.total.toFloat(), Springs.settle(), label = "steps")
    Spacer(
        modifier.fillMaxWidth().height(3.dp).semantics { contentDescription = words }.drawBehind {
            val pieces = if (plan.total > MostSteps) 1 else plan.total
            val gap = 4.dp.toPx()
            val wide = (size.width - gap * (pieces - 1)) / pieces
            val round = CornerRadius(size.height / 2)
            fun piece(from: Float, share: Float, ink: Color, alpha: Float = 1f) {
                val long = wide * share
                drawRoundRect(ink, Offset(if (layoutDirection == LayoutDirection.Ltr) from else size.width - from - long, 0f), Size(long, size.height), round, alpha = alpha)
            }
            for (index in 0..<pieces) {
                val from = index * (wide + gap)
                val here = (done.value * pieces - index).coerceIn(0f, 1f)
                piece(from, 1f, quiet)
                if (pieces == plan.total && index == plan.done) piece(from, 1f, color, 0.36f)
                if (here > 0f) piece(from, here, color)
            }
        },
    )
}

/** Seconds since then, looked at again whenever the words for them would change. */
@Composable
internal fun elapsed(since: Long, clock: () -> Long, fine: Boolean = false): Long {
    // Under another page nobody reads it.
    val seen = LocalTabShown.current && uncovered()
    var now by remember(seen) { mutableLongStateOf(clock()) }
    if (seen) WhileSeen(since, clock, fine) {
        while (true) {
            now = onward(now, clock())
            val step = if (now - since < if (fine) 3_600_000 else 60_000) 1_000L else 60_000L
            // All of them change in the same moment, so the screen draws once for all.
            delay(step - System.currentTimeMillis().mod(step))
        }
    }
    return ((now - since) / 1000).coerceAtLeast(0)
}

/** The check writes itself, in place of the clock that was running there. */
@Composable
private fun JustDone() {
    val drawn = remember { Animatable(0f) }
    LaunchedEffect(Unit) { drawn.animateTo(1f, Springs.spatial()) }
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Check, Modifier.drawWithContent { clipRect(right = size.width * drawn.value.coerceIn(0f, 1f)) { this@drawWithContent.drawContent() } }, size = 16.dp, stroke = 2.4f)
        Text(stringResource(R.string.home_status_done), Vita.type.value, maxLines = 1)
    }
}

/**
 * New words come once the old ones are gone, so that words never lie on words. They take their room at once, and both
 * keep to the edge [at] which they stand, however wide each of them is.
 */
@Composable
internal fun <T> Changing(value: T, same: (T) -> Any? = { it }, at: Alignment = Alignment.TopStart, content: @Composable (T) -> Unit) = AnimatedContent(
    value, contentAlignment = at, transitionSpec = { fadeIn(After(96, Springs.settle())).togetherWith(fadeOut(Leave)).using(SizeTransform(clip = false) { _, _ -> snap() }) }, contentKey = same, label = "words",
) { content(it) }

/** What an agent does now and how far it is with its own list. */
internal class Doing(val now: String?, val plan: PlanProgress?)

/** Follows the agent of a row for as long as the row is on screen. One that [ends] keeps its last words. */
@Composable
internal fun doing(row: ThreadRow, parts: HomeParts, ends: Boolean = false): Doing? {
    if (row.status?.kind != ThreadStatus.Working && !ends) return null
    val smart = parts.store.graph.smart
    val facts = parts.store.facts
    val thread = remember(row.key) { ThreadKey(row.environmentId, row.threadId) }
    val owner = LocalLifecycleOwner.current
    val since = row.status?.since
    val last = remember { arrayOf<String?>(null) }
    if (parts.ui.awake && !ends) LaunchedEffect(thread, since, owner) {
        // Every word of every agent comes through here, so nobody listens while the app is out of sight.
        owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Rows that only pass by while the list is scrolled ask nothing.
            delay(250)
            val stop = smart.follow(thread)
            val job = facts.follow(thread.environmentId, thread.threadId, row.key, row.status?.since)
            try {
                awaitCancellation()
            } finally {
                last[0]?.let { facts.keep(row.key, since, it) }
                stop()
                job.cancel()
            }
        }
    }
    val plan = facts.plan(row.key)
    // The step of its list says it best. Without one the agent's own words do.
    val now = smart.progress(thread)?.current ?: plan?.current ?: facts.says(row.key, since.takeIf { !ends })
    if (now != null) SideEffect { last[0] = now }
    val kept = if (now == null || plan == null) facts.kept(row.key, since) else null
    return Doing(now ?: kept?.said, plan ?: kept?.takeIf { it.total > 0 }?.let { PlanProgress(it.done, it.total, null) })
}
