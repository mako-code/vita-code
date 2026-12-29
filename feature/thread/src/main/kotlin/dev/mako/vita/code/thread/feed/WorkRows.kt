package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.ui.AssetImage
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.OriginPart
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.menuPart
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Handover
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.formatWorkDuration
import dev.mako.vita.protocol.goingWords
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.rowLabel
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.withoutFolders
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private val Margin = 24.dp

/** Words that change in place. The old ones are gone before the next ones come. */
internal val WordsChange get() = ContentTransform(Calmly.come, Calmly.leave, sizeTransform = null)
private val Calmly = Handover()

/** Words that give way to the next ones, in place. */
@Composable
internal fun Sentence(text: String, modifier: Modifier = Modifier, color: Color = Vita.colors.ink, live: Boolean = false, maxLines: Int = 1, style: TextStyle = Vita.type.small) {
    AnimatedContent(
        text, modifier, transitionSpec = { WordsChange },
        contentAlignment = Alignment.CenterStart, label = "sentence",
    ) { Text(it, style, Modifier.shimmer(live), color = color, maxLines = maxLines) }
}

/** Points down once open. Small and faint, since the words already say that there is more. */
@Composable
private fun Turning(open: Boolean) {
    val turn by animateFloatAsState(if (open) 0f else -90f, Springs.spatial(), label = "chevron")
    Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turn }, 16.dp, Vita.colors.faint)
}

/** What a finished turn left behind, for the line its work folds into. */
@Immutable
internal data class WorkTally(val files: Int, val added: Int, val removed: Int, val failedCommands: Int, val outcome: Outcome, val recovered: Boolean = false, val failure: String? = null) {
    enum class Outcome { Done, Stopped, Failed }
}

/** The line a turn's work folds into, between two hairlines: how long it took, what it changed and what went wrong. */
@Composable
internal fun FoldRow(entry: FeedEntry.Fold, tally: WorkTally?, cause: String?, recap: Boolean, modifier: Modifier, onAgents: () -> Unit, onToggle: () -> Unit) {
    if (entry.agentsOnly || entry.workingSince != null) return AgentsLine(entry, modifier, onAgents, onToggle)
    val colors = Vita.colors
    val agents = entry.agents
    Column(modifier.fillMaxWidth().padding(top = if (cause != null) 28.dp else 12.dp, bottom = if (entry.expanded) 6.dp else 14.dp)) {
        Column(
            Modifier.fillMaxWidth().touchRow(label = if (entry.expanded) say(R.string.thread_hide_the_work) else say(R.string.thread_show_the_work), onClick = onToggle)
                .padding(horizontal = Margin).drawBehind {
                    val hair = 0.75.dp.toPx().coerceAtLeast(1f)
                    drawLine(colors.line, Offset(0f, hair / 2), Offset(size.width, hair / 2), hair)
                    drawLine(colors.line, Offset(0f, size.height - hair / 2), Offset(size.width, size.height - hair / 2), hair)
                }.semantics(mergeDescendants = true) { stateDescription = if (entry.expanded) say(R.string.thread_open_state) else say(R.string.thread_closed_state) },
        ) {
            Row(Modifier.heightIn(min = 46.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (tally?.outcome) {
                    WorkTally.Outcome.Failed -> Icon(Icons.Close, size = 16.dp, color = colors.rose)
                    WorkTally.Outcome.Stopped -> Icon(Icons.Stop, size = 16.dp, color = colors.faint)
                    else -> {
                        if ((tally?.failedCommands ?: 0) > 0) Icon(Icons.Warning, size = 16.dp, color = colors.rose)
                        else Icon(Icons.Check, size = 16.dp, color = colors.teal)
                    }
                }
                val type = Vita.type.small.copy(fontWeight = FontWeight(500), fontFeatureSettings = "tnum")
                // In large text or a long language the facts move below the time.
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(entry.label, type, color = colors.muted, maxLines = 1)
                    if (tally != null && tally.files > 0) Text(many(R.plurals.thread_changed_files, tally.files), type, color = colors.faint, maxLines = 1)
                    if (tally != null && tally.added > 0) Text("+${tally.added}", type, color = colors.mint, maxLines = 1)
                    if (tally != null && tally.removed > 0) Text("−${tally.removed}", type, color = colors.rose, maxLines = 1)
                    if (tally != null && tally.failedCommands > 0) Text(many(R.plurals.thread_failed_commands, tally.failedCommands), type, color = colors.rose, maxLines = 1)
                    if (tally?.recovered == true && tally.failedCommands == 0) Text(say(R.string.thread_checks_retry), type, color = colors.teal)
                    if (agents != null) Text(many(R.plurals.thread_agents, agents.total), type, color = colors.faint, maxLines = 1)
                    if (!entry.expanded) ChatTime(entry.createdAt, clockOnly = true)
                }
                Turning(entry.expanded)
            }
            if (cause != null) Text(cause, Vita.type.small, Modifier.padding(start = 26.dp, bottom = 11.dp), color = colors.faint, maxLines = 2)
            if (recap && !entry.expanded) RecapWords(LocalThread.current, entry)
        }
        if (entry.expanded && agents != null) Box(Modifier.touchRow(label = say(R.string.thread_show_agents), onClick = onAgents).fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = Margin), contentAlignment = Alignment.CenterStart) {
            Text(say(R.string.thread_show_agents), Vita.type.label, color = colors.muted)
        }
    }
}

/** The way to a turn's agents while it runs, or where only agents are left to look at. */
@Composable
private fun AgentsLine(entry: FeedEntry.Fold, modifier: Modifier, onAgents: () -> Unit, onToggle: () -> Unit) {
    val colors = Vita.colors
    val agents = entry.agents
    val words = when {
        agents == null -> entry.label
        agents.active > 0 -> many(R.plurals.thread_active_agents, agents.active)
        else -> many(R.plurals.thread_agents, agents.total)
    }
    val opens = agents != null && !entry.agentsOnly
    Row(
        modifier.fillMaxWidth().touchRow(label = if (!opens) say(R.string.thread_show_agents) else if (entry.expanded) say(R.string.thread_hide_the_work) else say(R.string.thread_show_the_work), onClick = if (opens) onToggle else onAgents)
            .heightIn(min = 44.dp).padding(horizontal = Margin).semantics(mergeDescendants = true) { if (opens) stateDescription = if (entry.expanded) say(R.string.thread_open_state) else say(R.string.thread_closed_state) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(words, Vita.type.step, Modifier.weight(1f, fill = false), color = colors.muted, maxLines = 1)
        if (opens) Turning(entry.expanded)
        if (!entry.expanded) ChatTime(entry.createdAt, clockOnly = true)
    }
}

/** Steps in one line. While they go on it stands for the ones before the last three. */
@Composable
internal fun ToggleRow(entry: FeedEntry.Toggle, rail: StepRail, modifier: Modifier, onToggle: () -> Unit) {
    val colors = Vita.colors
    val waits = entry.live && entry.summary == ThreadWords.current.waitingForYou()
    val earlier = entry.live && entry.tail.isNotEmpty() && !waits
    val words = if (earlier) (entry.count - entry.tail.size).let { many(R.plurals.thread_earlier_steps, it) } else entry.summary
    ToolHeading(
        modifier.fillMaxWidth().touchRow(label = if (entry.expanded) say(R.string.thread_hide_the_steps) else say(R.string.thread_show_the_steps), onClick = onToggle)
            .rail(rail, if (waits) Dot.Waiting else if (entry.failed && !earlier) Dot.Failed else Dot.Done)
            .padding(start = StepStart, end = Margin).padding(vertical = stepTop())
            .semantics(mergeDescendants = true) { stateDescription = if (entry.expanded) say(R.string.thread_open_state) else say(R.string.thread_closed_state) },
        facts = {
            Took(entry.tookMs)
            if (!entry.expanded) ChatTime(entry.createdAt, clockOnly = true)
        },
    ) {
        val color = if (waits) Vita.asks else if (earlier) colors.faint else if (entry.failed) colors.rose else colors.muted
        Text(words, Vita.type.step, Modifier.weight(1f, fill = false), color, maxLines = 2)
        ToolMark(entry.toolIcon, entry.toolSurface, entry.toolSourceKey, entry.failed && !earlier)
        Turning(entry.expanded)
    }
}

/** Reserve the measured width of the clock and duration. If that leaves less than
 * ten em for the command, put the facts on their own line. No second measure or
 * subcomposition when a running timer changes width. */
@Composable
private fun ToolHeading(
    modifier: Modifier,
    facts: @Composable () -> Unit,
    title: @Composable RowScope.() -> Unit,
) {
    val type = Vita.type.step
    Layout(
        modifier = modifier,
        content = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically, content = title)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) { facts() }
        },
    ) { children, constraints ->
        val width = constraints.maxWidth
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val detail = children[1].measure(loose)
        val room = if (detail.width > 0) width - detail.width - 8.dp.roundToPx() else width
        val stacked = detail.width > 0 && room < type.fontSize.toPx() * 10
        val label = children[0].measure(loose.copy(maxWidth = if (stacked) width else room))
        val y = if (stacked) label.height + 2.dp.roundToPx() else ((type.lineHeight.roundToPx() - detail.height) / 2).coerceAtLeast(0)
        layout(width, maxOf(label.height, y + detail.height)) {
            label.placeRelative(0, 0)
            detail.placeRelative(if (stacked) 0 else width - detail.width, y)
        }
    }
}

/** How long a step took, once that is worth saying. */
@Composable
private fun Took(ms: Long?, modifier: Modifier = Modifier) {
    if (ms == null || ms < 1_000) return
    Text(formatWorkDuration(ms), Vita.type.step.copy(fontFeatureSettings = "tnum"), modifier, color = Vita.colors.faint, maxLines = 1)
}

@Composable
internal fun InspectionsRow(line: Line.Inspections, modifier: Modifier, onToggle: () -> Unit) {
    val host = LocalThread.current
    ToolHeading(
        modifier.fillMaxWidth().touchRow(label = say(if (line.open) R.string.thread_hide_the_steps else R.string.thread_show_the_steps), onClick = onToggle)
            .rail(line.rail, Dot.Done, symbol = if (line.times == null) Icons.Search else Icons.Terminal)
            .padding(start = StepStart, end = Margin).padding(vertical = stepTop())
            .semantics(mergeDescendants = true) { stateDescription = say(if (line.open) R.string.thread_open_state else R.string.thread_closed_state) },
        facts = { if (!line.open) ChatTime(line.members.first().createdAt, clockOnly = true) },
    ) {
        val label = remember(line.label) { host.shortened(line.label) }
        Text(label, Vita.type.step, Modifier.weight(1f, fill = false), Vita.colors.muted, maxLines = 2)
        line.times?.let { Text("×$it", Vita.type.step.copy(fontFeatureSettings = "tnum"), color = Vita.colors.faint, maxLines = 1) }
        Turning(line.open)
    }
}

/** Agents that came back one after the other, in one line. */
@Composable
internal fun WokenRow(line: Line.Woken, modifier: Modifier, onToggle: () -> Unit) {
    Row(
        modifier.fillMaxWidth().touchRow(label = if (line.open) say(R.string.thread_show_less) else say(R.string.thread_show_all_of_it), onClick = onToggle).rail(line.rail, Dot.Done)
            .padding(start = StepStart, end = Margin).padding(vertical = stepTop())
            .semantics(mergeDescendants = true) { stateDescription = if (line.open) say(R.string.thread_open_state) else say(R.string.thread_closed_state) },
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(many(R.plurals.thread_agents_finished, line.count), Vita.type.step, Modifier.weight(1f, fill = false), Vita.colors.muted, maxLines = 2)
        Turning(line.open)
    }
}

/** What the agent does while it has nothing to show for it. */
@Composable
internal fun ThinkingRow(entry: FeedEntry.Thinking, rail: StepRail, modifier: Modifier) {
    val host = LocalThread.current
    val color = if (entry.waitsForUser) Vita.asks else Vita.colors.ink
    val last = LocalLastWords.current
    val stacks = !entry.waitsForUser && LocalDensity.current.fontScale > 1.3f
    Column(
        modifier.fillMaxWidth().menuOrigin(host.nowOrigin).lastRow(last).touchRow(label = say(R.string.thread_show_now)) { host.openNow() }
            .rail(rail, if (entry.waitsForUser) Dot.Waiting else Dot.Running).padding(start = StepStart, end = Margin).padding(vertical = stepTop()).semantics(mergeDescendants = true) {},
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AnimatedContent(thinkingWords(entry), Modifier.weight(1f).within(last), transitionSpec = { WordsChange }, contentAlignment = Alignment.TopStart, label = "thinking") {
                BasicText(it, Modifier.shimmer(!entry.waitsForUser, Vita.colors.ground), Vita.type.stepNow.copy(color = color), maxLines = 2, overflow = TextOverflow.Ellipsis, onTextLayout = last?.let { it::read })
            }
            // Time that counts looks like work, and the agent stands still until there is an answer.
            if (!entry.waitsForUser && !stacks) SinceBegan(host)
        }
        if (stacks) {
            if (last != null) DisposableEffect(last) { last.below(true); onDispose { last.below(false) } }
            SinceBegan(host)
        }
    }
}

/** The current tool's elapsed time, or the turn timer on the Thinking line. */
@Composable
private fun SinceBegan(host: ThreadHost, start: Long? = host.doing?.since) =
    Elapsed(host, start, null, running = true, Modifier.menuPart(host.nowOrigin, OriginPart.Aside))

internal fun thinkingWords(entry: FeedEntry.Thinking): String = when {
    entry.waitsForUser -> ThreadWords.current.waitingForYou()
    else -> entry.starting ?: entry.label ?: ThreadWords.current.thinking()
}

/** Paths inside the thread's folder read better without it. */
internal fun ThreadHost.shortened(label: String): String = cwd?.trimEnd('/')?.takeIf { it.length > 1 }?.let { label.replace("$it/", "") } ?: label

/** One step of the work, with its dot on the line. */
@Composable
internal fun StepRow(host: ThreadHost, step: FeedActivity, rail: StepRail, open: Boolean, modifier: Modifier, onToggle: () -> Unit, peeks: Boolean = false) {
    val colors = Vita.colors
    val now = rail.going == Going.Now
    val waits = now && step.standIn?.waits == true
    // The newest step leads to all that goes on. Its own details can be opened once it is over.
    val leads = now && !open
    val label = remember(step, open, rail.going) { 
        val asked = step.standIn?.label?.takeIf { waits }
        val said = asked ?: host.shortened(goingWords(step, step.standIn?.label ?: rowLabel(step, open), rail.going != Going.Over))
        // Closed, a file goes by its name. The words of a command stay as they were given.
        if (open || step.item.type == "command_execution" || step.item.type == "reasoning") said else withoutFolders(said)
    }
    val failed = step.unsuccessful
    val item = step.item
    // An open command shows itself in full right below.
    val whole = open && item.type != "command_execution"
    val named = item.type != "reasoning" && '/' in label
    val own = rememberOrigin(16.dp, 12.dp)
    val origin = if (leads) host.nowOrigin else own
    val onHold = { host.stepMenu(step, label, origin) }
    // The change itself stands below while it is made, and the line needs its room for the words.
    val added = item.additions?.takeIf { !leads && it > 0 }
    val removed = item.deletions?.takeIf { !leads && it > 0 }
    val took = item.completedAt?.let { end -> item.startedAt?.let { end - it } }?.takeIf { rail.going == Going.Over && it >= 1_000 }
    // The clock occupies the end of the row even for quick calls. The same list key
    // can previously have held a short Thinking line with empty space beside it.
    LocalLastWords.current?.let { last ->
        DisposableEffect(last) { last.below(true); onDispose { last.below(false) } }
    }
    Column(modifier.fillMaxWidth().menuOrigin(origin).rail(rail, if (waits) Dot.Waiting else dotOf(rail.going, failed), symbol = step.symbol())) {
        // Holding a step opens its menu, so it must not start a selection too.
        DisableSelection {
            ToolHeading(
                Modifier.fillMaxWidth()
                    .then(if (leads) Modifier.touchRow(label = say(R.string.thread_show_now), onLongPress = onHold) { host.openNow() } else if (step.canExpand) Modifier.touchRow(label = if (open) say(R.string.thread_hide_details) else say(R.string.thread_show_details), onLongPress = onHold, onClick = onToggle) else Modifier)
                    .padding(start = StepStart, end = Margin).padding(vertical = stepTop())
                    .semantics(mergeDescendants = true) {
                        if (step.canExpand && !leads) stateDescription = if (open) say(R.string.thread_open_state) else say(R.string.thread_closed_state)
                        if (failed) contentDescription = say(R.string.thread_failed_2, label)
                    },
                facts = {
                    added?.let { Text("+$it", Vita.type.step, color = colors.mint, maxLines = 1) }
                    removed?.let { Text("−$it", Vita.type.step, color = colors.rose, maxLines = 1) }
                    Took(took)
                    if (now && !waits) SinceBegan(host, item.startedAt?.takeIf { it > 0 })
                    ChatTime(step.createdAt, clockOnly = true)
                },
            ) {
                val color = if (failed) colors.rose else if (waits) Vita.asks else if (now) colors.ink else colors.muted
                BasicText(
                    label, Modifier.weight(1f).shimmer(now && !waits, colors.ground), (if (now) Vita.type.stepNow else Vita.type.step).copy(color = color), maxLines = if (whole) 4 else if (leads) 2 else 1,
                    // The end of a path is its name, so what does not fit is left out before it.
                    overflow = if (whole || !named) TextOverflow.Ellipsis else TextOverflow.MiddleEllipsis,
                )
                ToolMark(step.entry.toolIcon, step.entry.toolSurface, step.entry.toolSource?.get("key").str(), failed)
            }
        }
        // It folds away once a newer step takes over.
        AnimatedVisibility(peeks && !open, enter = EnterTransition.None, exit = shrinkVertically(Springs.settle(), Alignment.Top) + fadeOut(Springs.quick())) {
            Peek(host, step, Modifier.fillMaxWidth().padding(start = StepStart, end = Margin, bottom = 10.dp))
        }
        if (open && step.canExpand) StepDetail(host, step, Modifier.padding(start = StepStart - 12.dp, end = 12.dp, bottom = 10.dp))
    }
}

/** A little of what the newest step does, where that says something. */
@Composable
private fun Peek(host: ThreadHost, step: FeedActivity, modifier: Modifier) = DisableSelection {
    when (step.item.type) {
        "file_change" -> DiffPeek(step.item, modifier)
        "command_execution" -> CommandPeek(host, step.item, step.row.sourceThreadId, modifier)
        else -> LookPeek(host, step.item, modifier)
    }
}

/**
 * Whether a tool's mark comes from the computer at [baseUrl] or lies in its own address. A mark anywhere else would be
 * fetched without a tap from a site the agent named, which then knows who reads and when.
 */
internal fun ownIcon(url: String, baseUrl: String): Boolean {
    if (url.startsWith("data:image/", ignoreCase = true)) return true
    val source = url.toHttpUrlOrNull() ?: return false
    val own = baseUrl.toHttpUrlOrNull() ?: return false
    return source.scheme == own.scheme && source.port == own.port && source.host == own.host &&
        source.username.isEmpty() && source.password.isEmpty()
}

/** A local symbol keeps the row legible without fetching icons from a site named by an agent. */
@Composable
private fun ToolMark(icon: JsonObject?, surface: String?, source: String?, failed: Boolean) {
    val server = source?.takeIf { icon == null && it.startsWith("mcp:") }?.substring(4)
    if (icon == null && surface == null && server == null) return
    val host = LocalThread.current
    val logo = if (server != null && LocalTabShown.current && LocalOnTop.current) {
        val icons by host.serverIcons.collectAsStateWithLifecycle()
        icons[server.lowercase()]
    } else null
    val colors = Vita.colors
    val app = icon?.get("app").obj()
    val light = icon?.get("faviconUrl").str() ?: icon?.get("logoUrl").str() ?: logo
    val url = if (colors.dark) icon?.get("faviconUrlDark").str() ?: icon?.get("logoUrlDark").str() ?: light else light
    val symbol = when {
        app != null || surface == "computer" -> Icons.Machine
        icon?.get("_tag").str() == "website" || surface == "browser" -> Icons.Globe
        else -> Icons.Command
    }
    val frame = Modifier.size(15.dp).clip(Shapes.icon)
    val context = LocalContext.current
    val base = host.connection.baseUrl
    var shown by remember(host.connection, icon, url, base) { mutableStateOf(false) }
    Box(Modifier.size(15.dp)) {
        if (!shown) Icon(symbol, size = 15.dp, color = colors.muted)
        if (app != null) {
            val ref = remember(host.environmentId, app) {
                AssetRef(host.environmentId, JsonObject(mapOf("_tag" to JsonPrimitive("native-app-icon"), "app" to app)))
            }
            AssetImage(ref, null, frame, onShown = { shown = it })
        } else if (url != null && remember(url, base) { ownIcon(url, base) }) {
            val request = remember(context, url) { ImageRequest.Builder(context).data(url).crossfade(120).build() }
            AsyncImage(request, null, frame, onSuccess = { shown = true }, onError = { shown = false })
        }
        if (failed) {
            val badge = Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 2.dp).drawBehind {
                drawCircle(colors.ground, size.width * 0.62f)
                drawCircle(colors.rose)
            }
            Icon(Icons.Close, badge, size = 10.dp, color = colors.ground, stroke = 3f)
        }
    }
}
