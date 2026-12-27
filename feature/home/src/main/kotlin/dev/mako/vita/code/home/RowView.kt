package dev.mako.vita.code.home

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.RowItem
import dev.mako.vita.code.data.RowLine
import dev.mako.vita.code.data.RowToken
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.FactLine
import dev.mako.vita.code.ui.GlyphTile
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.PullBadge
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadStatus

/** Taps on the parts of a row that lead somewhere else. */
internal class RowTaps(val onPull: () -> Unit, val onIssue: () -> Unit, val onWoke: () -> Unit, val onPressure: () -> Unit)

@Composable
internal fun ProjectIcon(mark: ProjectMark, modifier: Modifier = Modifier, size: Dp = MarkSize, dimmed: Boolean = false, on: Color? = null) {
    // It reaches beyond its room, where a layer of its own would end. A stream at rest is dim already, so little is taken from it.
    val place = if (dimmed) Modifier.graphicsLayer { compositingStrategy = CompositingStrategy.ModulateAlpha; alpha = 0.8f }.then(modifier) else modifier
    if (mark.project == null && !mark.none) GlyphTile(mark.letter, size, place) else ThreadTile(mark.project, mark.thread, size, place, on = on.takeIf { !dimmed })
}

/** Whether threads have no tile, so that their words begin where it would stand. */
@Composable
internal fun bare(): Boolean = LocalGraph.current.tiles.look.show == TileShow.Nothing

/** A thread in the rhythm of all of them, or in the lines the user has put together. */
@Composable
internal fun RowView(row: ThreadRow, parts: HomeParts, modifier: Modifier = Modifier, selecting: Boolean = false, selected: Boolean = false, taps: RowTaps? = null) {
    val color = Vita.colors.line
    if (row.ownLayout && row.group == null) return OwnRow(row, parts.layout, modifier, selecting, selected, taps)
    val doing = doing(row, parts)
    // Who has put the count of agents into the lines of a row wants it in a group as well.
    val agents = row.group != null && row.ownLayout && row.subagents > 0 && parts.layout[RowLine.Hidden].none { it.item == RowItem.Subagents }
    val said = row.word(doing?.now)
    val word = said ?: if (agents) Word(pluralStringResource(R.plurals.home_subagents, row.subagents, row.subagents)) else null
    val first = with(LocalDensity.current) { 12.dp.toPx() + Vita.type.row.lineHeight.toPx() / 2 }
    // A name without a line below it stands in the middle of its row.
    val joined = if (row.group != null && !selecting) modifier.connector(color, row.lastOfGroup, first.takeIf { word != null }) else modifier
    ThreadBeat(
        row, word, joined, changes = row.status?.kind == ThreadStatus.Working, selecting = selecting, selected = selected, taps = taps,
        facts = if (!agents || said == null) null else ({
            if (row.pull != null && row.group?.pull != false) Pull(row.pull, Modifier, taps?.onPull)
            Subagents(row, Modifier)
        }),
    )
}

@Composable
private fun Subagents(row: ThreadRow, modifier: Modifier) =
    Text(pluralStringResource(R.plurals.home_subagents, row.subagents, row.subagents), Vita.type.small, modifier, color = Vita.colors.muted, maxLines = 1)

/**
 * Makes a row as high as one whose name takes two lines, when it [wraps] and all are to have the same height. What a
 * shorter name leaves over lies above and below the row, so its lines stay together.
 */
private class EvenRow(private val wraps: Boolean) {
    private var nameHeight = 0
    private var firstHeight = 0
    private var linesHeight = 0

    /** On the name, on the line it stands in with the time, and on all lines together. Each is measured within the row. */
    val name = noting { nameHeight = it }
    val first = noting { firstHeight = it }
    val lines = noting { linesHeight = it }

    private fun noting(note: (Int) -> Unit): Modifier = if (!wraps) Modifier else Modifier.layout { measurable, constraints ->
        val placed = measurable.measure(constraints)
        note(placed.height)
        layout(placed.width, placed.height) { placed.place(0, 0) }
    }

    /** The row has [around] above and below its lines, and a tile that can be higher than they are. */
    fun row(line: Int, around: Dp): Modifier = if (!wraps) Modifier else Modifier.layout { measurable, constraints ->
        val placed = measurable.measure(constraints)
        // The time beside a name of one line can be higher than that line.
        val missing = if (nameHeight < line * 3 / 2) nameHeight + line - firstHeight else 0
        val over = (linesHeight + missing + around.roundToPx() - placed.height).coerceAtLeast(0)
        layout(placed.width, placed.height + over) { placed.place(0, over / 2) }
    }
}

/** The lines somebody has put together in the settings. */
@Composable
private fun OwnRow(row: ThreadRow, layout: ThreadRowLayout, modifier: Modifier, selecting: Boolean, selected: Boolean, taps: RowTaps?) {
    val large = LocalDensity.current.fontScale >= LargeText
    val bare = bare()
    val lines = remember(row, layout, large, bare) {
        val normal = rowLines(row, layout).let { all -> if (bare) all.map { line -> line.filter { it.item != RowItem.ProjectIcon } }.filter { it.isNotEmpty() } else all }
        // A question needs a line of its own, also when the layout has none.
        val asked = if (row.status?.asks == true && normal.indexOfFirst { line -> line.any { it.item == RowItem.Title } } == normal.lastIndex) normal + listOf(emptyList()) else normal
        if (large) asked.withTimeBelow() else asked
    }
    val tiled = lines[0].firstOrNull()?.item == RowItem.ProjectIcon
    val wraps = layout.sameHeight && !row.slim && lines.any { line -> line.any { it.item == RowItem.Title && it.form == "wrap" } }
    val even = remember(wraps) { EvenRow(wraps) }
    val nameLine = with(LocalDensity.current) { Vita.type.row.lineHeight.roundToPx() }
    Row(modifier.then(if (row.stale) Modifier.alpha(0.76f) else Modifier).then(even.row(nameLine, 24.dp)).fillMaxWidth().heightIn(min = 60.dp).padding(horizontal = CardText, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (selecting || tiled) Box(Modifier.align(Alignment.Top).size(TextInset, MarkSize), contentAlignment = Alignment.CenterStart) { if (selecting) SelectMark(selected) else if (!row.inFolder) ProjectIcon(row.mark, Modifier.menuPart(OriginPart.Tile), dimmed = row.slim) }
        Column(Modifier.weight(1f).then(even.lines), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            lines.forEachIndexed { index, line ->
                val rest = if (index == 0 && tiled) line.drop(1) else line
                val ask = row.status?.takeIf { it.asks && index == lines.indexOfFirst { one -> one.any { it.item == RowItem.Title } } + 1 }
                if (ask != null) {
                    // What it wants matters more than where it runs. Links to look at stay.
                    val kept = rest.filter { it.item == RowItem.PullRequest || it.item == RowItem.Issues || it.item == RowItem.Time }
                    FactLine(listOf(RowItem.ProjectName, RowItem.Spacer) + kept.map { it.item }, Modifier) {
                        Text(ask.text, Vita.type.small, color = Vita.of(ask.kind), maxLines = 2)
                        Spacer(Modifier)
                        kept.forEach { Fact(row, it, taps, Modifier) }
                    }
                } else if (rest.any { it.item == RowItem.Title }) {
                    Row(Modifier.fillMaxWidth().then(even.first), verticalAlignment = Alignment.Top) {
                        rest.forEachIndexed { at, token ->
                            if (at > 0) Spacer(Modifier.width(if (token.item == RowItem.Time) 12.dp else 8.dp))
                            Fact(row, token, taps, if (token.item == RowItem.Title) Modifier.weight(1f).then(even.name) else Modifier.firstLine())
                        }
                    }
                } else {
                    FactLine(rest.map { it.item }, Modifier) { rest.forEach { Fact(row, it, taps, Modifier) } }
                }
                if (line.any { it.item == RowItem.Title }) {
                    if (row.note != null) Text(row.note, Vita.type.small, color = Vita.colors.muted, maxLines = 1)
                    row.draft?.let { ReplyDraft(it) }
                }
            }
        }
    }
}

/** Whether a tile stands before the title. The lines between rows start where titles do. */
internal fun ThreadRow.tiled(layout: ThreadRowLayout, selecting: Boolean, bare: Boolean): Boolean =
    selecting || group != null || if (ownLayout) !bare && rowLines(this, layout)[0].firstOrNull()?.item == RowItem.ProjectIcon else !bare || inFolder

/** As tall as the first line of a title, so what stands beside it is centered on that line at any text size. */
@Composable
internal fun Modifier.firstLine(): Modifier = with(LocalDensity.current) { heightIn(min = Vita.type.row.lineHeight.toDp()) }

/** With large text a title needs its whole line, so its state goes to the line below. */
internal fun List<List<RowToken>>.withTimeBelow(): List<List<RowToken>> {
    val time = flatten().find { it.item == RowItem.Time } ?: return this
    val rest = map { line -> line - time }.filter { it.isNotEmpty() }
    val title = rest.indexOfFirst { line -> line.any { it.item == RowItem.Title } }
    if (title < 0) return this
    val below = rest.getOrNull(title + 1).orEmpty()
    return rest.take(title + 1) + listOf(listOf(time) + below) + rest.drop(title + 2)
}

/** Joins the rows of a group with a line on the margin, and ends in a bend at the last one. */
private fun Modifier.connector(color: Color, last: Boolean, first: Float?): Modifier = drawBehind {
    val middle = first ?: (size.height / 2)
    val ltr = layoutDirection == LayoutDirection.Ltr
    val x = (CardText.toPx() + MarkSize.toPx() / 2).let { if (ltr) it else size.width - it }
    val bend = 10.dp.toPx()
    val width = 1.5.dp.toPx()
    drawLine(color, Offset(x, 0f), Offset(x, if (last) middle - bend else size.height), width)
    val path = androidx.compose.ui.graphics.Path().apply {
        moveTo(x, middle - bend)
        quadraticTo(x, middle, if (ltr) x + bend else x - bend, middle)
    }
    drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(width, cap = StrokeCap.Round))
}

/** An empty ring that fills into a check. */
@Composable
internal fun SelectMark(selected: Boolean, modifier: Modifier = Modifier, partial: Boolean = false) {
    val fill by animateFloatAsState(if (selected || partial) 1f else 0f, Springs.bouncy(), label = "select")
    val colors = Vita.colors
    Box(
        modifier.padding(start = 4.dp).size(24.dp).drawBehind {
            drawCircle(colors.faint, size.minDimension / 2 - 0.8.dp.toPx(), style = androidx.compose.ui.graphics.drawscope.Stroke(1.6.dp.toPx()))
            if (fill > 0f) drawCircle(colors.accent, size.minDimension / 2 * fill.coerceAtMost(1.1f))
        },
        contentAlignment = Alignment.Center,
    ) { Icon(if (partial) Icons.Dash else Icons.Check, Modifier.graphicsLayer { scaleX = fill; scaleY = fill }, 16.dp, colors.onAccent, stroke = 2.6f) }
}

private fun has(row: ThreadRow, item: RowItem): Boolean = when (item) {
    RowItem.Title, RowItem.Time, RowItem.ProjectIcon -> true
    // Its folder's name stands right above.
    RowItem.ProjectName -> row.project.isNotEmpty() && (!row.inFolder || row.ownLayout)
    RowItem.Environment -> row.machine != null
    RowItem.Branch -> row.branch != null || row.worktree
    RowItem.PullRequest -> row.pull != null
    RowItem.Issues -> row.issues.isNotEmpty()
    RowItem.Provider -> row.providers.any { it.isNotEmpty() }
    RowItem.Subagents -> row.subagents > 0
    RowItem.Terminals, RowItem.Spacer -> false
}

/** The lines a row really has: facts it lacks are gone, and a line with nothing but the agent's name joins the title's. */
internal fun rowLines(row: ThreadRow, layout: ThreadRowLayout): List<List<RowToken>> {
    val lines = listOf(RowLine.Top, RowLine.Middle, RowLine.Bottom).map { layout[it] }
    if (row.slim) {
        val all = lines.flatten()
        return listOf(all.filter { it.item == RowItem.ProjectIcon || it.item == RowItem.Time || it.item == RowItem.Title }.sortedBy { listOf(RowItem.ProjectIcon, RowItem.Title, RowItem.Time).indexOf(it.item) })
    }
    val titleLine = lines.indexOfFirst { line -> line.any { it.item == RowItem.Title } }
    val shown = lines.mapIndexed { index, line ->
        val content = line.filter { it.item == RowItem.Spacer || has(row, it.item) }
        val folds = index != titleLine && content.none { it.item != RowItem.Spacer && it.item != RowItem.Provider } && !(layout.sameHeight && content.any { it.item == RowItem.Provider })
        content.takeIf { !folds }
    }
    val homeless = lines.filterIndexed { index, _ -> shown[index] == null }.flatten().filter { it.item == RowItem.Provider && has(row, it.item) }
    return shown.mapIndexedNotNull { index, line ->
        if (index == titleLine) line?.let { all -> all.filter { it.item != RowItem.Time } + homeless + all.filter { it.item == RowItem.Time } } else line?.takeIf { it.isNotEmpty() }
    }
}

@Composable
private fun Fact(row: ThreadRow, token: RowToken, taps: RowTaps?, modifier: Modifier) {
    val colors = Vita.colors
    val small = Vita.type.small
    when (token.item) {
        RowItem.Title -> {
            Text(row.title, Vita.type.row, modifier.menuPart(OriginPart.Title, colors.ink).alpha(if (row.retitling) 0.45f else 1f), maxLines = if (row.slim || token.form == "truncate") 1 else 2)
        }
        RowItem.Spacer, RowItem.Terminals -> Spacer(modifier)
        RowItem.ProjectIcon -> ProjectIcon(row.mark, modifier, size = 18.dp, dimmed = row.slim)
        RowItem.ProjectName -> Text(row.project, small, modifier, color = colors.muted, maxLines = 1)
        RowItem.Environment -> row.machine?.let { Text(it, small, modifier, color = colors.muted, maxLines = 1) }
        RowItem.Branch -> Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Icon(if (row.worktree) Icons.Folder else Icons.Branch, size = 13.dp, color = colors.faint)
            if (token.form != "compact" && row.branch != null) Text(row.branch, small, color = colors.muted, maxLines = 1)
        }
        RowItem.PullRequest -> row.pull?.let { Pull(it, modifier, taps?.onPull) }
        RowItem.Issues -> Issues(row, modifier, taps)
        RowItem.Provider -> Providers(row, modifier)
        RowItem.Subagents -> Subagents(row, modifier)
        RowItem.Time -> TimeOrStatus(row, modifier.menuPart(OriginPart.Aside), taps)
    }
}

@Composable
internal fun Issues(row: ThreadRow, modifier: Modifier, taps: RowTaps?) = Text(
    row.issues.singleOrNull()?.displayKey ?: "${row.issues.firstOrNull()?.displayKey} +${row.issues.size - 1}", Vita.type.small,
    if (taps != null) modifier.press(onClick = taps.onIssue) else modifier, color = Vita.colors.muted, maxLines = 1,
)

/** The agent, and those before it. */
@Composable
internal fun Providers(row: ThreadRow, modifier: Modifier) {
    val colors = Vita.colors
    val names = remember(row.providers, colors) {
        buildAnnotatedString {
            row.providers.forEachIndexed { index, name ->
                withStyle(SpanStyle(color = colors.muted)) { append(name) }
                if (index != row.providers.lastIndex) withStyle(SpanStyle(color = colors.faint)) { append("  ›  ") }
            }
        }
    }
    BasicText(names, modifier, Vita.type.small, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** Its number, or how many there are, and in the color of the sign how they stand. */
@Composable
internal fun Pull(badge: PullBadge, modifier: Modifier, onOpen: (() -> Unit)?) {
    Row(if (onOpen != null) modifier.press(onClick = onOpen) else modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.PullRequest, size = 14.dp, color = Vita.colors.ofPull(badge.state), stroke = 2.1f)
        Text(if (badge.stack) pluralStringResource(R.plurals.home_pull_stack, badge.count, badge.count) else if (badge.count > 1) sayNumber(badge.count) else "#${badge.link.number}", Vita.type.small, color = Vita.colors.muted, maxLines = 1)
    }
}

/** A draft is not open yet. Merged work has arrived, and a closed one is not coming. */
internal fun VitaColors.ofPull(state: String): Color = when (state) {
    "merged" -> violet
    "closed" -> rose
    "draft" -> faint
    else -> mint
}

/** In lines of the user's own the state stands where the time would, since no line is there to say it. */
@Composable
private fun TimeOrStatus(row: ThreadRow, modifier: Modifier, taps: RowTaps?) {
    val colors = Vita.colors
    val small = Vita.type.small.copy(fontFeatureSettings = "tnum")
    Row(modifier.numbered(row), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Signs(row, taps)
        val status = row.status
        when {
            row.pending -> Text(stringResource(R.string.home_status_pending), small, color = colors.muted, maxLines = 1)
            status == null || status.asks -> Text(row.time, small, color = colors.muted, maxLines = 1)
            status.woke -> Text(status.text, small, if (taps != null) Modifier.press(onClick = taps.onWoke) else Modifier, color = colors.ink, maxLines = 1)
            else -> {
                val color by animateColorAsState(Vita.of(status.kind), label = "status")
                if (status.since != null) Clock(status.running, status.since, color, rowClock(row)) else Text(status.text, small, color = color, maxLines = 1)
            }
        }
    }
}

/** "Working 42s". Whole minutes after the first one, so a long list does not flicker with numbers. */
@Composable
private fun Clock(@StringRes sentence: Int, since: Long, color: Color, clock: () -> Long) =
    Text(stringResource(sentence, sayElapsed(elapsed(since, clock))), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = color, maxLines = 1)

/** A run started by its computer's clock, which can differ from this phone's. A thread still on its way out started by ours. */
@Composable
internal fun rowClock(row: ThreadRow): () -> Long {
    val environments = LocalGraph.current.environments
    return remember(environments, row.environmentId, row.launching) {
        val connection = if (row.launching) null else environments.find(row.environmentId)
        val clock: () -> Long = { connection?.serverNow() ?: System.currentTimeMillis() }
        clock
    }
}

/** What TalkBack says for a whole row. The [plan] is what the line around its tile shows. */
internal fun ThreadRow.spoken(plan: PlanProgress? = null): String = listOfNotNull(
    title,
    if (pending) say(R.string.home_spoken_syncing) else status?.text ?: time.takeIf { it.isNotEmpty() }?.let { if (section == ThreadSection.Snoozed) say(R.string.home_spoken_wakes, it) else it },
    plan?.takeIf { status?.kind == ThreadStatus.Working }?.let { say(R.string.home_spoken_steps, it.done, it.total) },
    note ?: said.takeIf { unread }, project.takeIf { it.isNotEmpty() }, machine, providers.lastOrNull()?.takeIf { it.isNotEmpty() },
    draft?.let { say(R.string.home_unsent_draft) + Between + it },
    pull?.let {
        val sentence = when (it.state) {
            "draft" -> R.string.home_spoken_pull_draft
            "merged" -> R.string.home_spoken_pull_merged
            "closed" -> R.string.home_spoken_pull_closed
            else -> R.string.home_spoken_pull_open
        }
        say(sentence, it.link.number)
    },
    say(R.string.home_spoken_queued).takeIf { queued }, say(R.string.home_spoken_pinned).takeIf { pinned },
).joinToString(", ")

@Composable
internal fun SignalDot(signal: dev.mako.vita.protocol.HiddenSignal, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    val (color, name) = when (signal) {
        dev.mako.vita.protocol.HiddenSignal.NeedsYou -> Vita.asks to R.string.home_board_waiting
        dev.mako.vita.protocol.HiddenSignal.Failed -> colors.rose to R.string.home_status_failed
        dev.mako.vita.protocol.HiddenSignal.Working -> colors.iris to R.string.home_status_working
        dev.mako.vita.protocol.HiddenSignal.Done -> colors.ink to R.string.home_status_done
    }
    val words = stringResource(name)
    Box(modifier.size(7.dp).background(color, CircleShape).semantics { contentDescription = words })
}
