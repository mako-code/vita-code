package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.composer.DockAgents
import dev.mako.vita.code.composer.DockSteps
import dev.mako.vita.code.composer.NowLine
import dev.mako.vita.code.composer.NowState
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Ticking
import dev.mako.vita.code.ui.WithRowLines
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.rememberThreadLive
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.SetupMode
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.backgroundWorkTitle
import dev.mako.vita.protocol.formatWorkDuration
import dev.mako.vita.protocol.isCompactionActive
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.replyStart
import dev.mako.vita.protocol.running
import dev.mako.vita.protocol.spokenProgress

/**
 * Keeps what happens now current. The conversation shows it at its end, so the dock has a line for it only while
 * somebody reads further up, and always for what stands nowhere else.
 */
@Composable
internal fun TellNow(host: ThreadHost, now: NowState, view: State<FeedView>, scroll: FeedScroll, trouble: String?, onShow: () -> Unit) {
    val smart = host.graph.smart
    val onTop = LocalOnTop.current && LocalTabShown.current
    val doing by remember(host) { derivedStateOf { view.value.doing } }
    val summary by remember(view) { view.activeSummary() }
    val since by remember(host) { derivedStateOf { view.value.since } }
    val waits by remember(host) { derivedStateOf { view.value.waitsForUser } }
    val late by remember(host) { derivedStateOf { view.value.late } }
    // What was going on when this was saved or left may have ended long ago. Only the computer's word that it goes on counts.
    val current by remember(host) { derivedStateOf { view.value.live } }
    // A cached or finished chat can show its checklist without keeping a progress writer awake.
    if (onTop && current && since != null) DisposableEffect(host) {
        val leave = smart.follow(host.key, state = host.states)
        onDispose { leave() }
    }
    val shell by host.parts.shell.collectAsStateWithLifecycle()
    val agents by host.parts.list.collectAsStateWithLifecycle()
    val plan by remember(view) { derivedStateOf { view.value.activeSteps } }
    val runId by remember(view) { derivedStateOf { view.value.latest?.runId } }
    val steps = plan?.takeUnless { waits }?.let {
        DockSteps(it, say(if (it.current?.running == true) R.string.thread_detail_current_step else R.string.thread_detail_next_step),
            say(R.string.thread_steps), it.countLabel())
    }
    val tasks = shell?.pendingBackgroundTasks.orEmpty()
    val asked = remember(tasks, LocalConfiguration.current.locales) { backgroundWorkTitle(tasks.filter { it.needsUserAction }) }
    val background = remember(tasks, LocalConfiguration.current.locales) { tasks.singleOrNull()?.label ?: backgroundWorkTitle(tasks) }
    val running = agents?.running ?: 0
    val asks by host.parts.asks.collectAsStateWithLifecycle()
    // Those below the steps of a workflow work too, and have no card of their own.
    val showPast by host.graph.prefs.state(DevicePrefs.pastAgents)
    val waiting = asks.count { !it.thread.lineage.sideChat }
    val parked = agents?.parked ?: 0
    val crew = agents?.people?.size?.takeIf { it > 0 && (showPast || running > 0 || waiting > 0 || parked > 0) }
        ?.let { known -> DockAgents(known, running, waiting, parked) }
    SideEffect {
        now.steps = steps
        now.openSteps = { host.openTasks(it, steps?.plan?.runId) }
        now.agents = crew
        now.openAgents = { host.openAgents() }
    }
    val started = since
    val line = when {
        trouble != null -> NowLine(NowLine.Kind.Trouble, trouble)
        started != null && waits -> NowLine(NowLine.Kind.Waiting, ThreadWords.current.waitingForYou(), started, running)
        asked != null -> NowLine(NowLine.Kind.Waiting, asked, started, running)
        started != null -> {
            val text = summary ?: brief(smart.progress(host.key, runId)?.at(plan?.position), steps?.plan?.current?.text ?: doing)
                ?: ThreadWords.current.thinking()
            NowLine(NowLine.Kind.Working, text, started, running)
        }
        background != null -> NowLine(NowLine.Kind.Working, background, null, running)
        running > 0 -> NowLine(NowLine.Kind.Working, many(R.plurals.thread_active_agents, running), null, running)
        else -> null
    }
    val told = line.takeIf { trouble != null || asked != null || now.reading }
    SideEffect {
        if (host.doing != line) host.doing = line
        if (now.line != told) now.line = told
    }
    DisposableEffect(now, scroll) {
        now.led = { scroll.led }
        onDispose { now.led = { false } }
    }
    // Well over what the box gives up when it gets low.
    val much = with(LocalDensity.current) { 170.dp.roundToPx() }
    LaunchedEffect(now, scroll, much) { snapshotFlow { scroll.readsAbove(now.reading, much) }.collect { now.reading = it } }

    // An answer that is complete can be felt once, by someone who sees its end. One that was stopped or broke off is not.
    val phone = LocalView.current
    val here = inFront()
    // What the lines say for the first time since the page is seen again has not just happened.
    val missed = late
    val feels by host.graph.prefs.state(DevicePrefs.streamingHaptics)
    val worked = remember(host) { booleanArrayOf(false) }
    LaunchedEffect(started != null, here, feels, missed, current) {
        val justFinished = started == null && worked[0]
        worked[0] = started != null && here && current
        if (justFinished && feels && here && !missed && !scroll.offersEnd &&
            host.states.value.runs.lastOrNull()?.status == "completed") {
            // A simultaneous completion pulse wins over every word in the final batch.
            // Let the last word land first. A new turn or leaving the page cancels this.
            kotlinx.coroutines.delay(560)
            if (!scroll.offersEnd) Haptics.arrive(phone)
        }
    }
    // An agent that needs the user says so, once for each time.
    val needs = started != null && waits || asked != null
    val needed = remember(host) { booleanArrayOf(needs) }
    LaunchedEffect(needs) {
        if (needs && !needed[0] && here && (asked != null || !missed)) Haptics.needed(phone)
        needed[0] = needs
    }

    // Whoever knew the old place of a connected device is told once where it is now.
    val live = rememberThreadLive(host.connection, host.threadId)
    val connected = live.device ?: live.browser
    SideEffect { (connected != null || now.queued > 0).let { if (host.holds != it) host.holds = it } }
    LaunchedEffect(connected != null, onTop) {
        if (connected == null || !onTop || host.graph.prefs[DevicePrefs.nowIntroduced]) return@LaunchedEffect
        host.graph.prefs[DevicePrefs.nowIntroduced] = true
        host.navigator.toast(say(R.string.thread_find_it_in_now, connected), say(R.string.thread_show), onShow)
    }
}

/** A summary has its own row. Look back past notifications and steers only as far as the current request. */
private fun State<FeedView>.activeSummary(): State<String?> {
    val label = say(R.string.thread_summary_active)
    return derivedStateOf {
        val feed = value
        val run = feed.latest?.takeIf { feed.live && feed.working && it.unsettled }?.runId ?: return@derivedStateOf null
        for (index in feed.lines.indices.reversed()) {
            when (val line = feed.lines[index]) {
                is Line.Turn -> break
                is Line.Sent -> if (line.pending == null && line.message.startsTurn) break
                is Line.Entry -> {
                    val entry = line.entry
                    if (entry is FeedEntry.Thinking) break
                    if (entry is FeedEntry.Group && entry.runId == run && entry.single?.item?.isCompactionActive() == true) return@derivedStateOf label
                }
                else -> Unit
            }
        }
        null
    }
}

/** Words that fit the dock's one line: the short form, or whichever of the others is short enough. */
internal fun brief(progress: ProgressLine?, doing: String?): String? {
    val said = progress?.short ?: progress?.current?.takeIf { it.length <= LineFits }
    return said ?: listOfNotNull(doing, progress?.current).minByOrNull { it.length }
}

/** How many characters fit the dock's one line on a narrow phone. */
internal const val LineFits = 32

/** Everything that goes on in the thread at this moment, right above the message box, which stays in use below it. */
@Composable
internal fun NowCard(host: ThreadHost, view: State<FeedView>, now: NowState) {
    DisposableEffect(host) { onDispose { host.nowCard.close() } }
    if (!host.nowCard.there) return
    // Only show a result for the run this card was following. Opening Now
    // later for a device, picture or agent should not replay an old answer.
    val workId by remember(view) { derivedStateOf { view.value.latest?.runId ?: view.value.providerRoot?.id } }
    val since by remember(view) { derivedStateOf { view.value.since } }
    val live by remember(view) { derivedStateOf { view.value.live } }
    var began by remember(view, workId) { mutableStateOf<Long?>(null) }
    if (live) since?.let { active -> SideEffect { began = active } }
    val ended by remember(view, workId) {
        derivedStateOf {
            val current = view.value
            if (current.live && current.since == null) began?.let { current.finishedWork(it) } else null
        }
    }
    val title = say(R.string.thread_now)
    val steps by remember(view) { view.stepsTitle(null) }
    OverCardHost(host.nowCard, if (host.nowCard.level == 1) steps else title, enough = 184.dp, second = {
        StepsPanel(view, title = steps, back = host.nowCard::back, close = host.nowCard::close)
    }) {
        val scroll = rememberScrollState()
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(title, Vita.type.title, Modifier.padding(end = 8.dp).semantics { heading() })
                    since?.let { Ticking(it, Vita.colors.faint, host.connection::serverNow) }
                    ended?.tookMs?.takeIf { it > 0 }?.let {
                        Text(formatWorkDuration(it), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = Vita.colors.faint, maxLines = 1)
                    }
                }
                IconButton(Icons.Close, say(R.string.thread_close), tint = Vita.colors.muted, onClick = host.nowCard::close)
            }
            Box(Modifier.weight(1f, fill = false).softEnds(Vita.colors.sheet, scroll).verticalScroll(scroll).padding(horizontal = 4.dp)) { NowRows(host, view, now, ended, host.nowCard::close) }
        }
    }
}

@Composable
private fun NowRows(host: ThreadHost, view: State<FeedView>, now: NowState, ended: FinishedWork?, close: () -> Unit) {
    val colors = Vita.colors
    val doing by remember { derivedStateOf { view.value.doing } }
    val since by remember { derivedStateOf { view.value.since } }
    val runId by remember(view) { derivedStateOf { view.value.latest?.runId } }
    val summary by remember(view) { view.activeSummary() }
    val progress = if (since != null && summary == null) host.graph.smart.progress(host.key, runId) else null
    val earlier = runId?.takeIf { progress != null }?.let { host.graph.smart.earlierProgress(host.key, it) }.orEmpty()
    val shell by host.parts.shell.collectAsStateWithLifecycle()
    val agents by host.parts.list.collectAsStateWithLifecycle()
    val chats by host.parts.chats.collectAsStateWithLifecycle()
    val asks by host.parts.asks.collectAsStateWithLifecycle()
    val setup = rememberSetup(host)
    val live = rememberThreadLive(host.connection, host.threadId, withTerminals = true)
    val plan by remember(view) { derivedStateOf { view.value.currentSteps } }
    val activeSteps by remember(view) { derivedStateOf { view.value.activeSteps != null && !view.value.waitsForUser } }
    val tasks = shell?.pendingBackgroundTasks.orEmpty().filter { it.kind != "subagent" }
    val asking = remember(asks, LocalConfiguration.current.locales) {
        asks.associate { it.key to if (it.approval) say(R.string.thread_needs_your_approval) else say(R.string.thread_has_a_question_for_you) }
    }
    val people = agents?.people.orEmpty()
    val active = remember(people, asking) { activeAgents(people, asking.keys) }
    val history = people.size - active.size
    val blockers = tasks.count { it.needsUserAction }
    fun go(act: () -> Unit) {
        close()
        act()
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        // The box has one line for it. A saved conversation can be read while its live stream is down.
        val trouble = now.line?.takeIf { it.kind == NowLine.Kind.Trouble }
        trouble?.let {
            Sentence(it.text, Modifier.padding(horizontal = Edge, vertical = 8.dp), color = colors.rose, maxLines = 12, style = Vita.type.body)
            val error by host.session.error.collectAsStateWithLifecycle()
            val link by host.connection.link.collectAsStateWithLifecycle()
            if (link == Link.Online && error != null) ValueRow(say(R.string.thread_try_again), onClick = { go(host.session::retry) })
        }
        val main = host.doing
        val waits = main?.kind == NowLine.Kind.Waiting
        val list = plan
        val activePlan = list?.takeIf { activeSteps }
        val step = activePlan?.current?.text
        val latest = progress?.at(activePlan?.position)
        val current = when {
            since == null || trouble != null -> null
            waits -> main.text
            else -> summary ?: latest?.current ?: step ?: doing ?: main?.text ?: ThreadWords.current.thinking()
        }
        if (current != null) {
            val history = when {
                progress == null -> activePlan?.steps.orEmpty().asReversed().asSequence()
                    .filter { it.status == "completed" }.map { it.text }.filterNot { it == current }.distinct().take(5).toList()
                latest == null || waits -> (listOf(progress.current) + earlier).filterNot { it == current }.take(5)
                else -> earlier
            }
            ProgressStory(current, history, waits)
        }
        if (ended != null && trouble == null) TurnResult(host, view, ended, close)
        val nothing = ended == null && since == null && list == null && people.isEmpty() && tasks.isEmpty() && chats.isEmpty() && live.empty && setup?.mode != SetupMode.Chip && now.queued == 0
        if (nothing && trouble == null) Text(say(R.string.thread_nothing_goes_on), Vita.type.body, Modifier.padding(horizontal = Edge, vertical = 8.dp), color = colors.muted)
        if (list != null) PlanSummary(list, activeSteps, Modifier.padding(4.dp), detail = step?.takeUnless { it == current }) {
            host.nowCard.deeper()
        }
        if (people.isNotEmpty()) Kind(say(R.string.thread_agents_2), active.size.takeIf { it > 0 }?.toString()) {
            active.take(3).forEach { card ->
                NowAgent(host, card, asking[card.place?.key]) {
                    go { card.place?.let { host.openPlace(it, card.title) } ?: host.showAgents(AgentFilter.Active) }
                }
            }
            if (active.size > 3) ValueRow(say(R.string.thread_agents_active), active.size.toString(), onClick = { go { host.showAgents(AgentFilter.Active) } })
            if (history > 0) ValueRow(say(R.string.thread_agents_history), history.toString(), onClick = { go { host.showAgents(AgentFilter.History) } })
        }
        NowPictures(host, Edge, { act -> go(act) }) { Kind(say(R.string.thread_gallery_title), rows = it) }
        val others = @Composable {
            if (now.queued > 0) ValueRow(say(R.string.thread_queued), many(R.plurals.thread_waiting_messages, now.queued), onClick = { go(now.openQueue) })
            if (blockers > 0) ValueRow(say(R.string.thread_background_work), "${say(R.string.thread_needs_you)} · $blockers", onClick = { go { host.openBackgroundWork() } })
            tasks.filterNot { it.needsUserAction }.forEach { task ->
                val label = task.label
                ValueRow(if (label == task.command) spokenProgress(label) else label, say(R.string.thread_in_background), onClick = { go { host.openBackgroundWork() } })
            }
            live.device?.let { ValueRow(say(R.string.thread_device), it, onClick = { go { host.navigator.open(Route.Device(host.environmentId, host.threadId)) } }) }
            live.browser?.let { ValueRow(say(R.string.thread_browser), it, onClick = { go { host.navigator.open(Route.Browser(host.environmentId, host.threadId)) } }) }
            live.terminals.forEach { ValueRow(say(R.string.thread_terminal), it.title, onClick = { go { host.navigator.open(Route.Terminal(host.environmentId, host.threadId, it.terminalId)) } }) }
            if (setup?.mode == SetupMode.Chip) ValueRow(say(R.string.thread_background_setup), onClick = { go { host.openSetup() } })
        }
        if (now.queued > 0 || tasks.isNotEmpty() || !live.empty || setup?.mode == SetupMode.Chip) Kind(say(R.string.thread_also_running), rows = others)
        if (chats.isNotEmpty()) Kind(say(R.string.thread_side_chats_2)) {
            chats.take(4).forEach { chat -> ValueRow(chat.title, chat.need?.replaceFirstChar { it.uppercase() }, onClick = { go { host.openChat(chat) } }) }
            ValueRow(say(R.string.thread_manage_side_chats), onClick = { go { host.openSideChats() } })
        }
    }
}

/** Where text starts in a row of the card. */
private val Edge = 20.dp

private data class FinishedWork(val outcome: FeedTurn.Outcome, val tookMs: Long, val answer: String?, val said: String?)

/** The provider's read-only chats carry the outcome on a root node instead of a turn. */
private fun FeedView.finishedWork(began: Long): FinishedWork? {
    val run = latest
    if (run != null) {
        val end = run.completedAt ?: return null
        if (run.unsettled) return null
        val turn = turns.lastOrNull { it.id == run.runId && it.over } ?: return null
        // A provider can report a later work start. Match the completed interval used by the conversation.
        return FinishedWork(turn.outcome, end - (run.startedAt ?: began), turn.answer, turn.said)
    }
    val node = providerRoot ?: return null
    val at = node.completedAt ?: return null
    val outcome = when (node.status) {
        "completed" -> FeedTurn.Outcome.Done
        "failed" -> FeedTurn.Outcome.Failed
        "interrupted", "cancelled", "rolled_back" -> FeedTurn.Outcome.Stopped
        else -> return null
    }
    val message = reply?.takeIf { it.done && outcome == FeedTurn.Outcome.Done }
    return FinishedWork(outcome, at - (node.startedAt ?: began), message?.id, message?.text?.let(::replyStart))
}

/** A completed answer opens at its first line, with the same way back as a request. */
@Composable
private fun TurnResult(host: ThreadHost, view: State<FeedView>, turn: FinishedWork, close: () -> Unit) {
    val colors = Vita.colors
    val answer = turn.answer?.takeIf { turn.outcome == FeedTurn.Outcome.Done }
    val first by remember(view, answer) {
        derivedStateOf { if (answer == null) null else view.value.lines.firstOrNull { keyOwner(it) == answer } }
    }
    val line = first
    val map = host.requestMap
    val row = Modifier.fillMaxWidth()
    val click = if (map != null && line != null) {
        row.touchRow(label = say(R.string.thread_show_the_message), inset = 8.dp) {
            val visible = map.scroll.fullyVisible(line.key)
            close()
            if (!visible) map.visit(line)
        }
    } else row
    Row(
        click.semantics(mergeDescendants = true) {}.heightIn(min = 48.dp)
            .padding(horizontal = Edge, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                when (turn.outcome) {
                    FeedTurn.Outcome.Done -> {
                        Icon(Icons.Check, size = 18.dp, color = colors.teal)
                        Text(say(R.string.thread_completed_2), Vita.type.row)
                    }
                    FeedTurn.Outcome.Failed -> {
                        Icon(Icons.Warning, size = 18.dp, color = colors.rose)
                        Text(say(R.string.thread_failed), Vita.type.row)
                    }
                    FeedTurn.Outcome.Stopped -> {
                        Icon(Icons.Stop, size = 18.dp, color = colors.muted)
                        Text(say(R.string.thread_stopped), Vita.type.row)
                    }
                }
            }
            if (answer != null) turn.said?.takeIf { it.isNotBlank() }?.let {
                Text(it, Vita.type.body, Modifier.padding(start = 28.dp), color = colors.muted, maxLines = 3)
            }
        }
        if (map != null && line != null) Icon(Icons.Next, size = 14.dp, color = colors.faint)
    }
}

/** The latest line is readable in full. Earlier descriptions are context, not completed tasks. */
@Composable
private fun ProgressStory(current: String, earlier: List<String>, waits: Boolean) {
    val colors = Vita.colors
    val accent = if (waits) Vita.asks else Vita.of(ThreadStatus.Working)
    val rail = colors.muted.copy(alpha = 0.26f)
    val line = with(LocalDensity.current) { Vita.type.body.lineHeight.toDp() }
    Column(Modifier.fillMaxWidth().padding(horizontal = Edge, vertical = 6.dp)) {
        fun Modifier.mark(first: Boolean, last: Boolean) = drawBehind {
            val x = if (layoutDirection == androidx.compose.ui.unit.LayoutDirection.Ltr) 7.dp.toPx() else size.width - 7.dp.toPx()
            val y = 6.dp.toPx() + line.toPx() / 2
            val space = 9.dp.toPx()
            if (!first) drawLine(rail, Offset(x, 0f), Offset(x, y - space), 1.25.dp.toPx())
            if (!last) drawLine(rail, Offset(x, y + space), Offset(x, size.height), 1.25.dp.toPx())
            if (first) {
                drawCircle(accent.copy(alpha = 0.16f), 7.dp.toPx(), Offset(x, y))
                drawCircle(accent, 3.5.dp.toPx(), Offset(x, y))
            } else drawCircle(colors.faint, 3.dp.toPx(), Offset(x, y), style = Stroke(1.5.dp.toPx()))
        }
        Text(current, Vita.type.body, Modifier.fillMaxWidth().mark(true, earlier.isEmpty()).padding(start = 26.dp, top = 6.dp, bottom = 8.dp))
        earlier.forEachIndexed { index, text ->
            Text(text, Vita.type.row, Modifier.fillMaxWidth().mark(false, index == earlier.lastIndex)
                .padding(start = 26.dp, top = 6.dp, bottom = 8.dp), color = colors.muted, maxLines = 2)
        }
    }
}

/** Things of one kind under their name, parted by hairlines. */
@Composable
private fun Kind(title: String, detail: String? = null, rows: @Composable () -> Unit) {
    val colors = Vita.colors
    Row(Modifier.fillMaxWidth().padding(start = Edge, end = Edge, top = 16.dp, bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Vita.type.label, Modifier.weight(1f).semantics { heading() }, color = colors.muted)
        if (detail != null) Text(detail, Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.faint)
    }
    WithRowLines(Edge) { place -> Column(place.fillMaxWidth()) { rows() } }
}

/** What an agent does at this moment, or how it ended. That it works needs no words, because the clock beside it runs. */
internal inline fun agentDoes(card: AgentCard, progress: () -> ProgressLine?): String? =
    card.detail ?: if (card.status == ThreadStatus.Working) progress()?.let { it.short ?: it.current } else card.word

@Composable
private fun NowAgent(host: ThreadHost, card: AgentCard, ask: String?, onOpen: () -> Unit) {
    val colors = Vita.colors
    val timeBelow = LocalDensity.current.fontScale > 1.3f || LocalConfiguration.current.screenWidthDp < 360
    val doing = ask ?: agentDoes(card) {
        card.place?.let { host.graph.smart.progress(ThreadKey(it.environmentId, it.threadId)) }
    }
    val open = if (card.place != null) R.string.thread_open_this_agents_thread else R.string.thread_show_agents
    Row(
        Modifier.cardRow(Edge).fillMaxWidth().touchRow(label = say(open), inset = 8.dp, onClick = onOpen)
            .semantics(mergeDescendants = true) {
                // The title, current activity and time are already in the row.
                val status = when {
                    doing == null && card.facts.isNotEmpty() -> "${card.word}, ${card.facts}"
                    doing == null -> card.word
                    else -> card.facts
                }
                if (status.isNotEmpty()) stateDescription = status
            }.heightIn(min = 56.dp).padding(horizontal = Edge, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            ask != null -> Icon(Icons.Warning, size = 18.dp, color = Vita.asks)
            card.parked -> Icon(Icons.Pause, size = 18.dp, color = colors.amber)
            else -> Icon(Icons.Agent, size = 18.dp, color = colors.teal)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(agentHeading(card.title), Vita.type.row, maxLines = 2)
            doing?.let { Sentence(it, color = if (ask != null) Vita.asks else colors.muted, maxLines = 2) }
            if (timeBelow) Elapsed(host, card.startedAt, card.completedAt, card.running)
        }
        if (!timeBelow) Elapsed(host, card.startedAt, card.completedAt, card.running)
        Icon(Icons.Next, size = 14.dp, color = colors.faint)
    }
}
