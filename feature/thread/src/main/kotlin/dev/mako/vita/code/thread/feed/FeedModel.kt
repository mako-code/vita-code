package dev.mako.vita.code.thread

import android.content.Context
import android.os.LocaleList
import androidx.compose.runtime.Stable
import androidx.compose.runtime.snapshotFlow
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.ui.MarkdownFolds
import dev.mako.vita.code.ui.prepareMarkdown
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.DirectiveStream
import dev.mako.vita.protocol.DirectiveText
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedCache
import dev.mako.vita.protocol.FeedChild
import dev.mako.vita.protocol.FeedDisplay
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedRun
import dev.mako.vita.protocol.FeedStatus
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.LiveActivityRowId
import dev.mako.vita.protocol.MarkdownStream
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.MdWhole
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadPlans
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.TurnFolder
import dev.mako.vita.protocol.Twice
import dev.mako.vita.protocol.UserMessageSource
import dev.mako.vita.protocol.WorkStatus
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.buildThreadFeed
import dev.mako.vita.protocol.canForkFrom
import dev.mako.vita.protocol.childRequests
import dev.mako.vita.protocol.compactionReasons
import dev.mako.vita.protocol.failedRuns
import dev.mako.vita.protocol.feedRun
import dev.mako.vita.protocol.foldHiding
import dev.mako.vita.protocol.foldTurns
import dev.mako.vita.protocol.goingWords
import dev.mako.vita.protocol.handoffTo
import dev.mako.vita.protocol.mergeWaits
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.presentThreadFeed
import dev.mako.vita.protocol.programLabel
import dev.mako.vita.protocol.readDirectives
import dev.mako.vita.protocol.resolveUserMessageGrouping
import dev.mako.vita.protocol.resolveUserMessagePresentation
import dev.mako.vita.protocol.rowLabel
import dev.mako.vita.protocol.isProviderSubagent
import dev.mako.vita.protocol.runlessWorkSince
import dev.mako.vita.protocol.saysNothing
import dev.mako.vita.protocol.splitReviewComments
import dev.mako.vita.protocol.splitUserMessageFileQuotes
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.turnsOf
import dev.mako.vita.protocol.withoutFolders
import dev.mako.vita.protocol.withoutVoiceReferences
import dev.mako.vita.protocol.runlessRoot
import dev.mako.vita.protocol.workingSince
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What the reader opened and what they looked for. */
internal data class Opened(
    val runs: Set<String> = emptySet(),
    val groups: Set<String> = emptySet(),
    val steps: Set<String> = emptySet(),
    /** Older answers whose actions show. */
    val answers: Set<String> = emptySet(),
    val revealed: String? = null,
    /** Turns that were unfolded by hand, and those that were folded by hand. */
    val unfolded: Set<String> = emptySet(),
    val folded: Set<String> = emptySet(),
    /** All turns were unfolded at once, also those that load later. */
    val allUnfolded: Boolean = false,
)

private data class NextAgent(val model: ModelSelection, val providers: List<ServerProvider>)

/** Only these shell changes affect the rows. A new preview, title, visit or snooze
 * must not rebuild a long feed or bypass the pacing of streamed text. */
internal data class FeedAgents(val providerSubagent: Boolean, val waiting: Set<FeedChild>)

internal fun feedAgents(threads: Map<String, ThreadShell>, environmentId: String, threadId: String): FeedAgents {
    // A chat without children never needs to walk the request tree.
    var asks: Set<String>? = null
    val waiting = buildSet {
        for (child in threads.values) {
            if (child.lineage.parentThreadId != threadId || child.deletedAt != null || child.archivedAt != null) continue
            if (child.pendingRuntimeRequest == null) {
                val nested = asks ?: childRequests(threads).keys.also { asks = it }
                if (child.id !in nested) continue
            }
            add(FeedChild(environmentId, child.id))
        }
    }
    return FeedAgents(threads[threadId]?.isProviderSubagent == true, waiting)
}

/** What the lines depend on besides the conversation itself. */
private data class Around(
    val visibility: ToolCallVisibility,
    val math: Boolean,
    val names: Map<String, Pair<String, String?>>,
    val windowsHost: Boolean,
    val windowsPaths: Boolean?,
    val agents: FeedAgents,
    val hasAgents: Boolean,
    val workflows: Map<String, FeedEntry.AgentCount>,
    val online: Boolean,
    val unsent: List<Outgoing>,
    val sending: Set<String>,
    /** Set while the composer is on another agent than the one that knows the conversation. */
    val next: NextAgent?,
    val foldAfter: FoldTurns,
    val locales: LocaleList? = null,
)

/** From this many blocks on an answer opens with larger words, unless they are a wall of text themselves. */
private const val LongAnswer = 4
private const val LongestLead = 320
/** So long the lines wait at most for the rows to know that they are about to fold. Nobody may be there to draw them. */
private const val FoldNotice = 1_000L

/** So long it is said that what came was missed. The rows have long taken note of it by then. */
private const val LateMs = 1_000L

/** The words of so many folded turns at the end are ready before anybody sees them. */
private const val ReadyTurns = 24

/** Whether a message goes to the queue, which the message box shows. It would stand here only until the computer has it. */
internal fun waitsItsTurn(message: OutgoingMessage, online: Boolean): Boolean = online && message.mode == SendMode.Queue

/** Match only messages that can add a pending row. Most receipts are at the end of the chat. */
internal fun ThreadState.knownReplies(unsent: List<Outgoing>, online: Boolean): Set<String> {
    if (unsent.isEmpty() || messages.isEmpty()) return emptySet()
    val waiting = unsent.mapNotNullTo(HashSet()) { entry ->
        entry.message?.takeUnless { waitsItsTurn(it, online) }?.messageId
    }
    if (waiting.isEmpty()) return emptySet()
    val found = HashSet<String>()
    val history = messages.listIterator(messages.size)
    while (history.hasPrevious()) {
        val id = history.previous().id
        if (waiting.remove(id)) {
            found.add(id)
            if (waiting.isEmpty()) break
        }
    }
    return found
}

/** Turns the conversation into lines, away from the main thread, touching only what changed. */
@Stable
internal class FeedModel(private val host: ThreadHost, private val returns: ReturnPlace? = null) {
    private val next = nextAgent()
    val opened: MutableStateFlow<Opened> = open[host.session] ?: MutableStateFlow(Opened())

    /**
     * Turns that stay open until the chat is left: those that something led into, that are read aloud, or that somebody
     * comes back to. True for one that was a row before, which has the way to fold it again at its beginning.
     */
    private val held = MutableStateFlow(returns?.open.orEmpty())
    private val folder = TurnFolder()

    /** The keys of the lines on the screen. */
    var inSight: () -> List<Any> = { emptyList() }
    private val _view = MutableStateFlow(lately[host.session]?.let { previous ->
        val folds = foldedOf(previous.turns, host.graph.prefs[DevicePrefs.foldTurns], opened.value, held.value.keys + unread(previous.turns))
        // Reuse the rows immediately. The new session still has to sync before
        // live actions and animations can be enabled again.
        previous.folding(folds).copy(live = false, late = true)
    } ?: FeedView())
    val view: StateFlow<FeedView> = _view.asStateFlow()

    // A previous visit can still contain the exact paragraph above the disk cache's cutoff.
    // This bookmark holds line keys and offsets, without keeping the old conversation alive.
    private val restoredPlace = returns?.reads?.takeIf { place ->
        _view.value.loaded && place.lines.any { _view.value.indexOf(it.key) != null }
    }
    val restoredFromMemory = restoredPlace != null

    /** Counts the turns that ended, each a moment before their work folds. */
    val folds = MutableStateFlow(0)

    /** Up to which of [folds] the rows know that they are about to move. */
    val ready = MutableStateFlow(0)

    private var cache = FeedCache()
    private var resultsCache = TurnResultsCache()

    /** What the words in [cache] and the steps in [resultsCache] are written in. */
    private var language: LocaleList? = null
    private val listens = host.graph.context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
    private var texts: Map<String, Reply> = emptyMap()
    private var before = _view.value.lines as? IndexedLines ?: IndexedLines()
    private var plans: ThreadPlans? = null
    @Volatile private var feed: List<FeedEntry> = emptyList()
    /** [feed] is there. What a chat showed the last time stands before it. */
    private val read = CompletableDeferred<Unit>()

    /** The same with the folded turns as they are shown. */
    @Volatile private var shownFeed: List<FeedEntry> = emptyList()

    /** Keep parsed blocks and their ready-to-display lines together while a reply is visible. */
    private class Reply(val options: MdOptions) {
        private var stream: MarkdownStream? = null
        private var directives: DirectiveStream? = null
        private var text: String? = null
        private var done = false
        private var blocks: List<MdBlock> = emptyList()
        private var lines: List<Line> = emptyList()
        private var leading = false
        private var offering = false
        private var media: Map<String, MediaSize>? = null
        var shown = DirectiveText("", emptyMap())
            private set

        /** A return parses the live page again. Match an unchanged file once, before
         * its slices are used for either layout or Copy. The previous whole owns the
         * expansion and horizontal scroll, even when the answer's actions change. */
        private fun retainFiles(id: String, previous: IndexedLines, parsed: List<MdBlock>): List<MdBlock> {
            if (previous.isEmpty() || parsed.none { it is MdBlock.Code }) return parsed
            var retained: MdWhole? = null
            return parsed.mapIndexed { index, block ->
                if (block !is MdBlock.Code) return@mapIndexed block
                if (block.first) {
                    val old = (previous["$id#$index"] as? Line.Block)?.block as? MdBlock.Code
                    retained = old?.takeIf { it.first && it.language == block.language && it.whole == block.whole }?.whole
                }
                retained?.let { block.copy(whole = it) } ?: block
            }
        }

        fun lines(previous: IndexedLines, id: String, next: String, finished: Boolean, sizes: Map<String, MediaSize>?, leads: Boolean, offers: Boolean): List<Line> {
            if (next != text || finished != done) {
                val reader = stream ?: MarkdownStream(options).also { stream = it }
                shown = (directives ?: DirectiveStream().also { directives = it }).update(next, finished)
                val parsed = reader.update(shown.text, finished)
                blocks = if (finished && text == null) retainFiles(id, previous, parsed) else parsed
                text = next
                done = finished
                if (finished) {
                    stream = null
                    directives = null
                }
            } else if (leads == leading && offers == offering && sizes == media) return lines

            leading = leads
            offering = offers
            media = sizes
            val lead = leads && blocks.size >= LongAnswer && (blocks[0] as? MdBlock.Paragraph)?.let { it.place.containers.isEmpty() && it.plainText.length <= LongestLead } == true
            lines = blocks.mapIndexed { at, block ->
                val template = shown.templates[block.source.start]
                if (template != null) Line.Template("$id#$at", id, template)
                else Line.Block("$id#$at", id, block, at == 0, at == blocks.lastIndex, !finished && at == blocks.lastIndex, sizes, lead && at == 0, offers)
            }
            return lines
        }
    }

    /** Context the user's messages carry, by the id their text refers to it with. */
    val records = java.util.concurrent.ConcurrentHashMap<String, JsonObject>()

    private fun around(): Flow<Around> {
        val prefs = host.graph.prefs
        val look = combine(prefs.flow(DevicePrefs.toolCalls), prefs.flow(DevicePrefs.renderMath), prefs.flow(DevicePrefs.foldTurns)) { calls, math, fold -> Triple(ToolCallVisibility.from(wireOf(calls)), math, fold) }
        val machine = combine(host.connection.config, host.connection.descriptor, host.connection.link.map { it == Link.Online }.distinctUntilChanged()) { config, descriptor, online ->
            Triple(config.providers().associate { it.instanceId to (it.driver to it.displayName) }, descriptor, online)
        }.distinctUntilChanged()
        val threads = host.connection.shell.map { shell ->
            feedAgents(shell.threads, host.environmentId, host.threadId)
        }.distinctUntilChanged()
        // Sending another chat's message does not change any pending row here.
        val outbox = host.graph.outbox
        val unsent = combine(outbox.unseen(host.environmentId, host.threadId), outbox.sending) { list, sending ->
            val active = if (list.isEmpty() || sending.isEmpty()) emptySet() else
                list.mapNotNullTo(HashSet()) { entry -> entry.id.takeIf(sending::contains) }
            list to active
        }.distinctUntilChanged()
        val agents = host.parts.agents.map {
            val tree = it?.tree
            (tree?.lines?.isNotEmpty() == true) to tree?.workflowCounts.orEmpty()
        }.distinctUntilChanged()
        return combine(look, machine, threads, unsent, agents) { (visibility, math, fold), (names, descriptor, online), children, (list, sending), (hasAgents, workflows) ->
            Around(
                visibility, math, names, descriptor?.platform?.os == "windows", descriptor?.capability("windowsDrivePaths")?.let { it.toString() == "true" },
                children, hasAgents, workflows, online, list, sending, null, fold,
            )
        }.combine(next) { around, next -> around.copy(next = next) }.combine(Language.locales) { around, locales -> around.copy(locales = locales) }
    }

    private fun nextAgent(): Flow<NextAgent?> {
        val draft = host.graph.drafts.open(Drafts.thread(host.environmentId, host.threadId))
        val chosen = snapshotFlow { draft.model to draft.freshSession }
        val current = host.connection.shell.map { it.threads[host.threadId]?.modelSelection }.distinctUntilChanged()
        return combine(chosen, current, host.connection.config.map { it.providers() }.distinctUntilChanged()) { (model, fresh), usual, providers ->
            (model ?: usual)?.takeIf { !fresh }?.let { NextAgent(it, providers) }
        }.distinctUntilChanged()
    }

    /** Keeps [view] current for as long as it runs, but not while the page is [covered]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun run(context: Context, colors: VitaColors, covered: () -> Boolean = { false }) = withContext(Dispatchers.Default) {
        // Reads the summaries that were kept, so that the first rows have them and no words change under somebody's eyes.
        host.graph.smart.recap(host.key, "")
        // A conversation in which nothing was opened has nothing to come back to.
        launch { opened.collect { open[host.session] = if (it == Opened()) null else opened } }
        var prepared = false
        // Counts how often the page was covered or seen again.
        var times = 0
        var last = 0
        // Lines from before are here already, so the reader comes back, to this page or to the app.
        var returning = _view.value.loaded
        var waitingForHistory = restoredPlace
        var bookmark = returns?.reads
        // One that begins beneath a page, as after the process was ended, is read once, or nothing would stand there on the way back.
        combine(snapshotFlow(covered), _view.map { it.loaded }) { lies, loaded -> lies && loaded }.distinctUntilChanged().flatMapLatest { hidden ->
            val time = times++
            if (hidden) emptyFlow() else combine(host.paced, combine(opened, held, ::Pair), around(), host.session.history, host.session.phase) { _, (opened, held), around, history, phase ->
                // The newest there is: the outbox lets go of a message as soon as the conversation has it, which can be told here first.
                val state = host.states.value
                val page = build(state, opened, held, around, history, phase)
                // A shorter disk copy or an intermediate history page must not displace
                // the paragraph we just restored. Use this exact snapshot, even if the
                // session advanced while formatting it. Live data always takes precedence.
                val place = waitingForHistory
                if (state.live || phase == ThreadPhase.Missing) waitingForHistory = null
                else if (place != null && state.partial && place.lines.none { page.indexOf(it.key) != null }) return@combine null
                time to page
            }
        }
            .filterNotNull().conflate().collect { (time, made) ->
                val again = time != last
                last = time
                if (again) returning = true
                val next = if (returning) made.copy(late = true) else made
                // Until the computer says that this is how things are, more of what was missed can come.
                if (made.live) returning = false
                // Each parse has its own expansion state. Restore a saved continuation
                // before publishing the rows, including when a live page replaces disk.
                bookmark?.let { place ->
                    val anchor = place.lines.firstNotNullOfOrNull { next.indexOf(it.key) }
                    val block = anchor?.let { next.lines[it] as? Line.Block }?.block
                    if (block is MdBlock.Code && !block.first) MarkdownFolds.reveal(block)
                    if (next.live && anchor != null) bookmark = null
                }
                if (!prepared && next.loaded) {
                    // Colors and formulas of what is seen first are ready before it is.
                    val visible = next.lines.takeLast(60).mapNotNull { (it as? Line.Block)?.block }
                    withTimeoutOrNull(250) { prepareMarkdown(context, visible, colors) }
                    prepared = true
                }
                // What it showed the last time stands until the conversation has been read again.
                if (next.lines.isEmpty() && !next.loaded && _view.value.lines.isNotEmpty()) return@collect
                // Seen again it has folded already.
                if (_view.value.working && !next.working && !again) {
                    // The rows have to know that they are about to fold, or they jump.
                    val fold = folds.updateAndGet { it + 1 }
                    withTimeoutOrNull(FoldNotice) { ready.first { it >= fold } }
                }
                _view.value = next
                if (next.loaded) lately[host.session] = next
                // Work can go on in silence for long, and what it says in the end has then not been missed.
                if (next.late && !returning) launch {
                    delay(LateMs)
                    val told = next.copy(late = false)
                    if (_view.compareAndSet(next, told) && told.loaded) lately[host.session] = told
                }
            }
    }

    private companion object {
        /** The last views of a few conversations, so that opening one again shows it at once. */
        val lately = Spare.Chats<FeedView>(6) { it.cacheSlots }

        /** What was open in them. Somebody who comes back finds it as it was. */
        val open = Spare.Chats<MutableStateFlow<Opened>>(40)
    }

    /** The open turns on the screen, and whether each had been a row. Whoever comes back finds open what they had in sight, and a row is still a row. */
    fun openInSight(): Map<String, Boolean> {
        val view = _view.value
        return buildMap {
            for (key in inSight()) {
                val at = view.indexOf(key.toString()) ?: continue
                val id = view.turnOf(view.lines[at])?.id ?: continue
                if (id in this) continue
                val row = view.turnRow(id)
                if (row?.open != false) put(id, row != null)
            }
        }
    }

    private fun unread(turns: List<FeedTurn>): Set<String> = returns?.unread(turns).orEmpty()

    private fun turnAt(line: String): FeedTurn? = _view.value.let { view -> view.indexOf(line)?.let { view.turnOf(view.lines[it]) } }

    private fun FeedTurn.isIn(runs: Set<String>) = runs.isNotEmpty() && this.runs.any { it in runs }

    /** The turns that are one row now, by their ids. */
    private fun foldedOf(turns: List<FeedTurn>, after: FoldTurns, opened: Opened, held: Set<String>): Set<String> {
        val due = folder.decide(turns, after, host.connection.serverNow()) { inSight().mapNotNullTo(HashSet()) { turnAt(it.toString())?.id } }
        if (after == FoldTurns.Never) return emptySet()
        return turns.filter { it.folds && !it.isIn(held) && (it.isIn(opened.folded) || !opened.allUnfolded && it.id in due && !it.isIn(opened.unfolded)) }.mapTo(HashSet()) { it.id }
    }

    /** The turn that went on when the lines were made last. */
    private var going: String? = null

    /**
     * What to keep open now that [run] is over: whatever hides something the reader has open in it. Their work folds
     * when a turn ends, and it must not take away what is being read.
     */
    private fun readIn(run: String, whole: List<FeedEntry>, latest: FeedRun?, opened: Opened, display: FeedDisplay): Set<String> =
        whole.filter { it is FeedEntry.Group && it.runId == run && ("work-group:${it.id}" in opened.groups || it.activities.any { step -> step.id in opened.steps }) }
            .mapTo(HashSet()) { foldHiding(whole, it.id, latest, display) ?: run }

    private fun build(state: ThreadState, opened: Opened, held: Map<String, Boolean>, around: Around, history: dev.mako.vita.code.data.HistoryLoad, phase: ThreadPhase): FeedView {
        if (state.sequence < 0 && around.unsent.isEmpty()) return FeedView()
        val progress = ThreadPlans.read(state, plans).also { plans = it }
        val latest = state.feedRun(around.names, progress)
        val providerRoot = if (latest == null && around.agents.providerSubagent) state.runlessRoot() else null
        val since = if (around.online) state.workingSince() else null
        if (around.locales != language) { language = around.locales; cache = FeedCache(); resultsCache = TurnResultsCache() }
        val whole = buildThreadFeed(state, cache)
        feed = whole
        read.complete(Unit)
        val hasAgents = around.hasAgents
        // Work that goes on is never folded away. Its agents are branches of it.
        val runs = latest?.takeIf { since != null && it.unsettled }?.let { opened.runs + it.runId } ?: opened.runs
        var display = FeedDisplay(
            around.visibility, runs, opened.groups, opened.steps, opened.revealed, around.windowsHost, hasAgents, host.environmentId, around.agents.waiting,
            workflowCounts = around.workflows,
            waitsForUser = state.requests.any { it.status == "pending" && it.kind != "auth_refresh" },
        )
        val ended = going.takeIf { it != state.activeRun?.id }
        going = state.activeRun?.id
        if (ended != null) readIn(ended, whole, latest, opened, display).takeIf { it.isNotEmpty() }?.let { read ->
            display = display.copy(openRuns = display.openRuns + read)
            this.opened.update { it.copy(runs = it.runs + read) }
        }
        val runless = state.runlessWorkSince() != null
        val turns = turnsOf(whole, state, latest)
        val folded = foldedOf(turns, around.foldAfter, opened, held.keys + unread(turns))
        // What is folded away is neither presented nor read.
        val shows = foldTurns(whole, turns, folded)
        shownFeed = shows
        // The beginning of each turn that somebody unfolded, by its runs.
        val led = held.filterValues { it }.keys
        val unfolded = HashMap<String, FeedTurn>()
        if (around.foldAfter != FoldTurns.Never) for (turn in turns) if (turn.folds && turn.id !in folded && (opened.allUnfolded || turn.isIn(opened.unfolded) || turn.isIn(led))) turn.runs.forEach { unfolded[it] = turn }
        val begun = HashSet<String>()
        // T3 ends such a thread with a row that only says "Agents". Here Now and the menu lead to them.
        val rows = presentThreadFeed(shows, latest, since, runless, display, cache).filterNot { it is FeedEntry.Fold && it.agentsOnly }
        val agentEvents = HashSet<AgentEvent>()
        val lines = ArrayList<Line>(rows.size * 3)
        val replies = HashMap<String, Reply>()
        val options = MdOptions(math = around.math, windowsDrivePaths = around.windowsPaths)
        val reasons = compactionReasons(shows)
        val failed = failedRuns(whole, latest)
        val active = latest?.takeIf { since != null && it.unsettled }?.runId
        val results = turnResults(state, shows, around.visibility, resultsCache)
        val tallies = tallies(state, results)
        val answers = HashMap<String, String>()
        for (entry in shows) if (entry is FeedEntry.Message && !entry.fromUser && entry.item?.delivery != "async") entry.runId?.let { answers[it] = entry.id }
        val waitingWords = ThreadWords.current.waitingForYou()
        val newest = rows.lastOrNull { it is FeedEntry.Message && !it.fromUser && !it.streaming && it.runId != active && (it.runId == null || answers[it.runId] == it.id) }?.id
        // Somebody who can't see the page would not know that touching an answer does anything.
        val arrived = rows.flatMap { entry -> if (entry is FeedEntry.Turn) entry.turn.arrived else listOfNotNull(entry.id.takeIf { entry is FeedEntry.Sent || entry is FeedEntry.Message && (entry.fromUser || !entry.streaming && entry.runId != active && answers[entry.runId] == entry.id) }) }
        val everyAction = listens?.isTouchExplorationEnabled == true
        val opening = workflowOpeningOf(state)
        // A workspace is prepared for one turn, and its card belongs under that turn's message.
        val preparing = state.runs.lastOrNull { it.workspacePreparation != null }?.id
        // Keep a previous checklist reachable without presenting it as part of a follow-up.
        // A provider can still update that same checklist during the newer request.
        val earlierSteps = progress.latest?.let { plan ->
            latest != null && latest.runId != plan.runId && progress.active == null &&
                state.runs.lastOrNull { it.id == latest.runId }?.let(plan::belongsTo) == false
        } == true
        fun checklist(key: String, plan: TaskList) = Line.Steps(key, plan,
            state.live && since != null && !display.waitsForUser && plan === progress.active)
        // Provider-managed children have one root node and no run IDs. Some also omit the opening prompt.
        val childSteps = progress.latest?.takeIf {
            it.runId == null && state.runs.isEmpty() && around.agents.providerSubagent
        }?.let { checklist("child:steps", it) }
        val withSteps = HashSet<String>()
        val prepared = rows.firstOrNull { it is FeedEntry.Message && it.fromUser && it.runId == preparing && preparing != null }?.id ?: rows.firstOrNull { it is FeedEntry.Turn || it is FeedEntry.Message && it.fromUser }?.id

        if (state.historyCursor != null) lines += Line.Earlier("earlier", null)
        val childRequest = childSteps?.let { rows.firstOrNull { it is FeedEntry.Message && it.fromUser } }
        if (childSteps != null && childRequest == null) lines += childSteps
        val gaps = ArrayDeque(state.gaps.sortedBy { it.ordinal })
        val lastSaid = rows.lastOrNull { it is FeedEntry.Message && it.fromUser && resolveUserMessagePresentation(it).attribution == null }
        var messageChars = 0L
        rows.forEachIndexed { index, entry ->
            when (entry) {
                is FeedEntry.Message -> messageChars += entry.text.length
                is FeedEntry.Sent -> messageChars += entry.text.length
                is FeedEntry.Turn -> messageChars += (entry.turn.reply?.length ?: 0) + (entry.turn.prompt?.text?.length ?: 0)
                else -> Unit
            }
            while (gaps.isNotEmpty() && (entry.endOrdinal ?: -1) >= gaps.first().ordinal) {
                val gap = gaps.removeFirst()
                val hidden = gap.runId != null && (entry is FeedEntry.Fold && !entry.expanded && entry.runId == gap.runId || entry is FeedEntry.Turn && gap.runId in entry.turn.runs)
                if (!hidden) lines += Line.Earlier("gap:${gap.seamItemId}", gap.seamItemId)
            }
            if (unfolded.isNotEmpty()) unfolded[entry.runId]?.let { if (begun.add(it.id)) lines += Line.Turn("turn:${it.id}", it, open = true) }
            when {
                entry is FeedEntry.Turn -> lines += Line.Turn(entry.id, entry.turn, title = if (opening != null && entry.turn.prompt?.id == opening) workflowTitle(state) else null, tally = tallies[entry.turn.id])
                entry is FeedEntry.Message && entry.fromUser -> {
                    lines += sent(entry, rows.getOrNull(index - 1), rows.getOrNull(index + 1), entry.id == opening, entry === lastSaid)
                    if (entry.id == prepared) lines += Line.Setup("setup")
                    // A follow-up sent while the agent works does not start a second list.
                    val run = entry.runId
                    val plan = progress[run]
                    if (entry === childRequest) lines += childSteps
                    else if (run != null && plan != null && withSteps.add(run)) lines += checklist("steps:$run", plan)
                }
                entry is FeedEntry.Message -> {
                    val item = entry.item
                    val answer = item != null && !entry.streaming && entry.runId != active && (entry.runId == null || answers[entry.runId] == entry.id)
                    val offered = entry.id == newest || everyAction || entry.id in opened.answers || entry.runId in failed
                    val content = reply(replies, entry.id, entry.text, !entry.streaming, options, item?.mediaSizes, leads = answer, offers = answer && entry.id != newest && !everyAction)
                    lines += content
                    if (entry.attachments.isNotEmpty()) lines += Line.Files("${entry.id}:files", entry.attachments)
                    val key = "${entry.id}:actions"
                    // A stream's updatedAt changes with every chunk. Keep its time when the buttons appear.
                    val at = entry.createdAt.takeIf { it > 0 } ?: entry.updatedAt
                    if (item != null && answer && offered) {
                        val failedAnswer = entry.runId in failed
                        lines += Line.ReplyFooter(key, entry.id, item.id, entry.runId,
                            if (failedAnswer) entry.updatedAt else at, Line.ReplyFooter.Buttons.All,
                            state.canForkFrom(item), failedAnswer, results[entry.runId]?.takeIf { it.visible })
                    } else if (at > 0 && (content.isNotEmpty() || entry.attachments.isNotEmpty())) {
                        lines += Line.ReplyFooter(key, entry.id, item?.id ?: entry.id, entry.runId, at)
                    }
                }
                entry is FeedEntry.Sent -> {
                    lines += reply(replies, entry.id, entry.text, true, options, null)
                    lines += Line.ReplyFooter("${entry.id}:actions", entry.id, entry.itemId, entry.runId, entry.createdAt, Line.ReplyFooter.Buttons.Copy)
                }
                entry is FeedEntry.Fold -> {
                    // The dock tells the time of what runs, and how many agents there are.
                    if (entry.workingSince == null) lines += Line.Entry(entry.id, entry, tally = tallies[entry.runId], recap = around.foldAfter == FoldTurns.Never)
                    if (entry.expanded) entry.deferred.forEach { anchor ->
                        if (anchor in history.work || anchor in history.workErrors) lines += Line.Waiting("wait:$anchor", anchor, anchor in history.workErrors)
                    }
                }
                entry is FeedEntry.Group && entry.first.grouped -> entry.activities.forEach { lines += Line.Step("step:${it.id}", it) }
                entry is FeedEntry.Toggle && entry.live && entry.tail.isNotEmpty() && entry.summary != waitingWords -> {
                    if (entry.count > entry.tail.size) lines += Line.Entry("earlier:${entry.groupId}", entry)
                    entry.tail.forEachIndexed { at, step -> lines += Line.Step("step:${step.id}", step, peeks = entry.id == LiveActivityRowId && at == entry.tail.lastIndex) }
                }
                entry is FeedEntry.Group && entry.single?.item?.type == "proposed_plan" -> {
                    val item = entry.first.item
                    val content = reply(replies, item.id, item.markdown.orEmpty(), !item.streaming, options, null)
                    lines += content
                    if (content.isNotEmpty() || !item.streaming) lines += Line.PlanActions("${item.id}:plan", item.id, entry.createdAt, item.streaming)
                }
                entry is FeedEntry.Group && entry.isAgents -> {
                    entry.activities.forEach { step ->
                        step.agentEvent()?.let(agentEvents::add)
                        lines += Line.Step("agent:${step.id}", step)
                    }
                    if (entry.agentToggle != null) lines += Line.Entry("${entry.id}:agents", entry.copy(activities = entry.activities.take(1)))
                }
                // While the work goes on, its newest step shows the picture it looks at.
                entry is FeedEntry.Images && since != null && entry.runId == active -> Unit
                entry is FeedEntry.Group && entry.single?.item?.saysNothing == true -> Unit
                entry is FeedEntry.Group && entry.single?.duplicateOf(agentEvents) == true -> Unit
                else -> lines += Line.Entry(entry.id, entry, reasons[entry.id])
            }
        }
        // Folding or removing a turn releases its Markdown and any partial stream.
        texts = replies
        gaps.forEach { lines += Line.Earlier("gap:${it.seamItemId}", it.seamItemId) }
        // One that goes out again takes its place.
        if (since == null && around.unsent.isEmpty()) {
            val turn = lastAsked(turns)
            if (turn?.outcome == FeedTurn.Outcome.Failed && turn.messagesToRetry(lines) != null) lines += Line.Again("again", turn.id)
        }
        // A message on its way takes it along already.
        if (state.mergeWaits && around.unsent.isEmpty()) lines += Line.Merged("merged")

        val known = state.knownReplies(around.unsent, around.online)
        for (entry in around.unsent) {
            val message = entry.message ?: continue
            if (waitsItsTurn(message, around.online)) continue
            if (message.messageId in known && !awaitsPlace(state, message.messageId) || lines.any { it.key == message.messageId }) continue
            lines += unsent(entry, message, Pending.of(entry, entry.id in around.sending, !around.online))
        }
        // The outbox has let go of this one already.
        state.messages.lastOrNull { it.role == "user" }?.id?.let { before[it] as? Line.Sent }?.let { if (it.pending != null && lines.none { line -> line.key == it.key } && awaitsPlace(state, it.key)) lines += it }
        state.thread["guestShare"].obj()?.get("messages").arr()?.mapNotNull { it.obj() }?.filter { it["status"].str() == "pending" }
            ?.forEach { lines += Line.Guest("guest:${it["id"].str()}", it) }
        around.next?.let { next ->
            state.handoffTo(next.model, next.providers)?.let { lines += Line.Handover("handover", it) }
        }

        // Lazy lists require unique keys. Use the same index to detect duplicates and carry
        // unchanged rows into the next update. Deduplicate before looking for adjacent tools.
        val arranged = placed(groupInspections(joinAgents(joinWakes(joinPictures(lines)), opened.steps), opened))
        val sameOrder = before.sameOrder(arranged)
        val shown = ArrayList<Line>(arranged.size)
        val positions = if (sameOrder) {
            shown.addAll(arranged)
            before.positions
        } else {
            val indices = HashMap<String, Int>(arranged.size * 2)
            for (line in arranged) if (indices.putIfAbsent(line.key, shown.size) == null) shown += line
            if (shown.size != arranged.size) Twice.heard?.invoke("lines of a chat")
            indices
        }
        // What the agent said or was told since then ends the work before it, whatever the wire still says.
        val from = shown.indexOfLast { it is Line.Block || it is Line.Sent } + 1
        val lastAt = if (since == null) -1 else shown.indexOfLast { it.goesOn(active) || (it as? Line.Entry)?.entry is FeedEntry.Thinking }
        // In opened work a step can wait behind the one that runs.
        val newestAt = if ((shown.getOrNull(lastAt) as? Line.Step)?.activity?.live != false) lastAt else shown.indexOfLast { it is Line.Step && it.activity.live && it.goesOn(active) }.takeIf { it >= 0 } ?: lastAt
        for (index in shown.indices) {
            if (shown[index] is Line.Block) continue
            fun onRail(at: Int) = at in shown.indices && (shown[at].onRail || shown[at].besideRail && at < shown.lastIndex && shown[at + 1].onRail)
            if (!onRail(index)) continue
            val rail = StepRail(onRail(index - 1), onRail(index + 1), if (index < from || since == null) Going.Over else if (index == newestAt) Going.Now else if (shown[index].goesOn(active)) Going.Beside else Going.Over)
            shown[index] = when (val line = shown[index]) {
                is Line.Step -> line.copy(rail = rail)
                is Line.Entry -> line.copy(rail = rail)
                is Line.Woken -> line.copy(rail = rail)
                is Line.Inspections -> line.copy(rail = rail)
                else -> line
            }
        }
        // Disk and live snapshots often contain identical rows. Preserve the list
        // itself so UI observers can skip comparing the entire history again.
        var unchanged = sameOrder
        for (index in shown.indices) {
            val line = shown[index]
            val known = if (sameOrder) before[index] else before[line.key]
            if (known != null && known == line) shown[index] = known else unchanged = false
        }
        val indexed = if (unchanged) before else IndexedLines(shown, positions)
        before = indexed
        for (line in shown.takeLast(ReadyTurns)) if (line is Line.Turn && !line.open) line.turn.run { asked; said }
        // The server can finish a reply between two UI samples. Keep the final text in
        // the same snapshot as its blocks, including the case with no streaming sample.
        // A message sent into the turn stands below an answer that still comes in. Folding a
        // turn and opening it again must not change which answer is the newest.
        val newestText = whole.lastOrNull { it is FeedEntry.Sent || it is FeedEntry.Message && !it.fromUser }
        val streaming = (newestText as? FeedEntry.Message)?.takeIf { it.streaming }?.id
        val childStartedAt = providerRoot?.startedAt
        val reply = newestText?.takeIf {
            if (childStartedAt != null) it.runId == null && it.createdAt >= childStartedAt
            else streaming != null || latest == null || it.runId == null || it.runId == latest.runId
        }?.let { entry ->
            val said = texts[entry.id]?.shown?.text ?: if (entry is FeedEntry.Sent) entry.text else (entry as FeedEntry.Message).text
            IncomingReply(entry.id, said, streaming == null)
        }
        coming = streaming?.let { id -> texts[id]?.let { id to it.shown.text } }
        return FeedView(
            indexed, loaded = state.sequence >= 0 || phase == ThreadPhase.Missing, live = state.live, working = since != null, latest = latest, providerRoot = providerRoot, plans = progress,
            earlierSteps = earlierSteps, messageChars = messageChars,
            visibility = around.visibility, hasFolds = shown.any { it is Line.Block && MarkdownFolds.canHide(it.block) },
            lastSentKey = shown.lastOrNull { it is Line.Sent && it.attribution == null || it.isAsked }?.key, streamingId = streaming, reply = reply,
            doing = if (since == null) null else doing(rows, progress.active?.current?.text), since = since, waitsForUser = display.waitsForUser, arrived = arrived, turns = turns,
        )
    }

    /** The computer tells of a message first, and a moment later where it stands. Until then it stays where it was. One in the queue has no place here. */
    private fun awaitsPlace(state: ThreadState, message: String): Boolean =
        state.messages.lastOrNull { it.role == "user" }?.id == message && state.items.none { it.messageId == message } && state.rows.none { it.item.messageId == message } && state.runs.none { it.userMessageId == message && it.status == "queued" }

    /** The words of the newest step that goes on. */
    private fun doing(rows: List<FeedEntry>, current: String?): String? = rows.asReversed().firstNotNullOfOrNull { entry ->
        when (entry) {
            is FeedEntry.Toggle -> if (entry.live) {
                val last = entry.tail.lastOrNull { it.live } ?: entry.tail.lastOrNull()
                last?.let { doing(it, current) } ?: entry.summary
            } else null
            is FeedEntry.Group -> entry.activities.lastOrNull { it.live }?.let { doing(it, current) }
            is FeedEntry.Thinking -> if (current != null && !entry.waitsForUser && entry.starting == null && entry.label == null) current else thinkingWords(entry)
            else -> null
        }
    }

    /** One step for a narrow line: files by their name, and a command by its program where its own words are long. */
    private fun doing(step: FeedActivity, current: String?): String {
        // The last finished tool can still be marked live while the next event is in flight.
        if (current != null && (step.lifecycle == WorkStatus.Completed || step.lifecycle == WorkStatus.Idle)) return current
        val going = step.lifecycle == WorkStatus.InProgress
        val said = withoutFolders(goingWords(step, step.standIn?.label ?: rowLabel(step, false), going))
        return if (said.length <= LineFits || !going) said else programLabel(step)?.takeIf { it.length < said.length } ?: said
    }

    /** What each finished turn changed and how it went. */
    private fun tallies(state: ThreadState, results: Map<String, TurnResults>): Map<String, WorkTally> {
        return state.runs.associate { run ->
            val result = results[run.id]
            val files = result?.checkpoint
            val totals = files?.filesTotal
            run.id to WorkTally(
                totals?.count ?: files?.files.orEmpty().size, totals?.additions ?: files?.files.orEmpty().sumOf { it.additions }, totals?.deletions ?: files?.files.orEmpty().sumOf { it.deletions },
                result?.failures ?: 0,
                when (run.status) {
                    "failed" -> WorkTally.Outcome.Failed
                    "interrupted", "cancelled" -> WorkTally.Outcome.Stopped
                    else -> WorkTally.Outcome.Done
                },
                result?.recovered == true, result?.unresolved?.lastOrNull(),
            )
        }
    }

    private fun reply(replies: MutableMap<String, Reply>, id: String, text: String, finished: Boolean, options: MdOptions, sizes: Map<String, MediaSize>?, leads: Boolean = false, offers: Boolean = false): List<Line> {
        val own = options.copy(document = id)
        val reply = texts[id]?.takeIf { it.options == own } ?: Reply(own)
        replies[id] = reply
        return reply.lines(before, id, text, finished, sizes, leads, offers)
    }

    private fun sent(entry: FeedEntry.Message, previous: FeedEntry?, next: FeedEntry?, opening: Boolean, newest: Boolean): Line.Sent {
        val grouping = resolveUserMessageGrouping(entry, previous as? UserMessageSource, next as? UserMessageSource)
        // Attribution and voice attachments can arrive after the text. Reuse only the same message.
        val base = (before[entry.id] as? Line.Sent)?.takeIf { it.pending == null && it.message == entry } ?: words(entry)
        return base.copy(message = entry, joinsPrevious = grouping.groupedWithPrevious, joinsNext = grouping.groupedWithNext, continuesSteer = grouping.continuesSteer, opening = opening, newest = newest)
    }

    private fun words(entry: FeedEntry.Message, pending: Pending? = null): Line.Sent {
        val shown = resolveUserMessagePresentation(entry)
        entry.context?.get("records").arr()?.forEach { record -> record.obj()?.let { one -> one["contextId"].str()?.let { records[it] = one } } }
        val split = splitUserMessageFileQuotes(shown.text, entry.context)
        val reviewed = splitReviewComments(split.text, entry.context)
        val text = withoutVoiceReferences(reviewed.text, entry.context, entry.attachments).trim()
        return Line.Sent(
            entry.id, entry, if (text.isEmpty()) emptyList() else MarkdownStream(MdOptions.Typed.copy(document = entry.id)).update(text, true), split.quotes, reviewed.comments,
            shown.attribution, shown.scheduledTaskId, shown.guestName, joinsPrevious = false, joinsNext = false, continuesSteer = false, pending = pending,
        )
    }

    private fun unsent(entry: Outgoing, message: dev.mako.vita.code.data.OutgoingMessage, pending: Pending): Line.Sent {
        val attachments = message.files.map { dev.mako.vita.protocol.Attachment(if (it.image) "image" else "file", it.uploadedId ?: it.id, it.name, it.mimeType, it.sizeBytes) }
        val context = if (message.records.isEmpty()) null else JsonObject(mapOf("version" to JsonPrimitive(1), "records" to kotlinx.serialization.json.JsonArray(message.records)))
        return words(UnsentMessage.entry(message.messageId, message.text, attachments, entry.createdAt, context), pending)
    }

    /** The turn of a run, for whoever may fold it now. */
    fun foldable(run: String?): FeedTurn? = if (run == null || host.graph.prefs[DevicePrefs.foldTurns] == FoldTurns.Never) null else _view.value.turns.find { it.folds && run in it.runs }

    fun unfold(turn: FeedTurn) = opened.update { it.copy(unfolded = it.unfolded + turn.id, folded = it.folded - turn.runs.toSet()) }
    fun fold(turn: FeedTurn) {
        held.update { it - turn.runs.toSet() }
        opened.update { it.copy(unfolded = it.unfolded - turn.runs.toSet(), folded = it.folded + turn.id) }
    }
    fun unfoldAll() = opened.update { it.copy(allUnfolded = true, unfolded = emptySet(), folded = emptySet()) }
    fun foldAll() {
        held.value = emptyMap()
        opened.update { all -> all.copy(allUnfolded = false, unfolded = emptySet(), folded = _view.value.turns.filter { it.folds }.mapTo(HashSet()) { it.id }) }
    }

    /** Opens the turn a message is in, and keeps it open until the chat is left. */
    fun hold(messageId: String) {
        val view = _view.value
        view.turns.find { messageId in it.messages }?.let { turn -> held.update { all -> all + (turn.id to (all[turn.id] == true || view.lines.any { it is Line.Turn && it.turn.id == turn.id })) } }
    }

    fun toggleRun(key: String, failure: String? = null) = opened.update { before ->
        val steps = when {
            failure == null -> before.steps
            key in before.runs -> before.steps - failure
            else -> before.steps + failure
        }
        before.copy(runs = before.runs.toggled(key), steps = steps)
    }
    fun toggleAnswer(id: String) = opened.update { it.copy(answers = it.answers.toggled(id)) }
    /** Closing it also closes the steps in it, since one that is open holds its group open. */
    fun openGroup(id: String, open: Boolean) = opened.update { before ->
        if (open) return@update before.copy(groups = before.groups + id)
        val group = feed.firstOrNull { entry -> entry is FeedEntry.Group && entry.activities.any { "work-group:${it.id}" == id } } as? FeedEntry.Group
        before.copy(groups = before.groups - id, steps = before.steps - group?.activities.orEmpty().mapTo(HashSet()) { it.id })
    }

    /** The answer that comes in and what it says so far. That is asked for many times a second. */
    @Volatile private var coming: Pair<String, String>? = null

    /** What was written, as the agent wrote it. */
    fun markdownOf(id: String): String? = coming?.takeIf { it.first == id }?.second ?: writtenIn(id)?.let { readDirectives(it).text }

    fun isReply(id: String) = coming?.first == id || feed.any { it is FeedEntry.Message && it.id == id && !it.fromUser }

    private fun writtenIn(id: String): String? {
        for (entry in feed) when {
            entry is FeedEntry.Message && entry.id == id -> return entry.text
            entry is FeedEntry.Sent && entry.id == id -> return entry.text
            entry is FeedEntry.Group -> entry.activities.firstOrNull { it.item.id == id && it.item.type == "proposed_plan" }?.let { return it.item.markdown }
        }
        return null
    }

    /** Loads and opens whatever hides an entry. Returns the key of the line to scroll to. */
    suspend fun reveal(entryId: String, runId: String? = null): String? {
        view.first { it.loaded }
        withTimeoutOrNull(8_000) { host.session.phase.first { it == ThreadPhase.Live || it == ThreadPhase.Missing } }
        if (!host.session.reveal(entryId, runId)) return null
        return opens(entryId)
    }

    /** Opens whatever hides an entry that is on this phone. Returns the key of its line. */
    suspend fun opens(entryId: String): String? = withTimeoutOrNull(4_000) {
        // Gallery and older links keep the timeline item's id. The fold, the lines and
        // the search highlight all use its message id, which can be different.
        val item = host.states.value.rows.firstOrNull { it.sourceItemId == entryId || it.item.id == entryId }?.item
        val owner = when (item?.type) {
            "user_message", "assistant_message" -> item.messageId ?: item.id
            else -> entryId
        }
        opened.update { it.copy(revealed = owner) }
        view.map { view -> lineOf(view, owner) ?: run { unfold(owner, view); null } }.first { it != null }
    }

    /** What would be read in a folded turn, each text with the id of its message. */
    suspend fun textsOf(turn: FeedTurn): List<Pair<String, String>> = withContext(Dispatchers.Default) {
        withTimeoutOrNull(2_000) { read.await() }
        val rows = presentThreadFeed(feed.filter { it.runId in turn.runs }, view.value.latest, null, false, FeedDisplay(view.value.visibility))
        rows.flatMap { entry ->
            when {
                entry !is FeedEntry.Message -> emptyList()
                entry.fromUser -> words(entry).words
                else -> MarkdownStream(MdOptions(document = entry.id)).update(readDirectives(entry.text).text, true)
            }.map { (entry as FeedEntry.Message).id to it.plainText }
        }
    }

    private fun lineOf(view: FeedView, entryId: String): String? = view.lines.firstOrNull { line ->
        when (line) {
            is Line.Block -> line.messageId == entryId
            is Line.Pictures -> line.messageId == entryId
            is Line.Template -> line.messageId == entryId
            is Line.Sent -> line.message.id == entryId || line.message.item?.id == entryId
            is Line.ReplyFooter -> line.itemId == entryId || line.messageId == entryId
            is Line.Step -> line.activity.item.id == entryId
            is Line.Entry -> (line.entry as? FeedEntry.Group)?.activities?.any { it.item.id == entryId || it.item.requestId == entryId } == true
            else -> false
        }
    }?.key

    private fun unfold(entryId: String, view: FeedView) {
        val hidden = view.lines.filterIsInstance<Line.Inspections>().find { !it.open && it.members.any { step -> step.item.id == entryId } }
        if (hidden != null) return opened.update { it.copy(steps = it.steps + hidden.key) }
        val run = feed.firstOrNull { it.holds(entryId) }?.runId
        val folded = view.turns.find { run in it.runs }?.takeIf { turn -> shownFeed.any { it is FeedEntry.Turn && it.turn.id == turn.id } }
        // What hides it inside of its turn can be told once that is there.
        if (folded != null) return held.update { it + (folded.id to true) }
        val display = FeedDisplay(view.visibility, hasAgents = host.parts.agents.value?.tree?.lines?.isNotEmpty() == true, environmentId = host.environmentId)
        foldHiding(shownFeed, entryId, view.latest, display)?.let { fold -> opened.update { it.copy(runs = it.runs + fold) } }
        // Then the group inside the fold, if that is where it is.
        val group = feed.firstOrNull { entry -> entry is FeedEntry.Group && entry.activities.any { it.item.id == entryId } } as? FeedEntry.Group ?: return
        opened.update { it.copy(groups = it.groups + "work-group:${group.id}") }
    }
}

private fun FeedEntry.holds(entryId: String): Boolean = when (this) {
    is FeedEntry.Message -> id == entryId || item?.id == entryId
    is FeedEntry.Sent -> itemId == entryId
    is FeedEntry.Group -> activities.any { it.item.id == entryId || it.item.requestId == entryId || it.row.sourceItemId == entryId }
    is FeedEntry.App -> row.item.id == entryId
    else -> false
}

/** Steps keep their state here, so a line that scrolls away and back is still open. */
internal fun FeedModel.toggleStep(step: FeedActivity) = opened.update { it.copy(steps = it.steps.toggled(step.id)) }

private fun Set<String>.toggled(key: String) = if (key in this) this - key else this + key

private fun wireOf(calls: dev.mako.vita.code.data.ToolCalls) = when (calls) {
    dev.mako.vita.code.data.ToolCalls.ShowAll -> "showAll"
    dev.mako.vita.code.data.ToolCalls.HideSuccessful -> "hideSuccessful"
    dev.mako.vita.code.data.ToolCalls.HideAll -> "hideAll"
    dev.mako.vita.code.data.ToolCalls.Zen -> "zen"
}

/** Whether a line is a step of the work, with a dot on the line at its left. */
internal val Line.onRail: Boolean
    get() = this is Line.Step || this is Line.Woken || this is Line.Inspections || this is Line.Entry && when (val entry = entry) {
        is FeedEntry.Toggle, is FeedEntry.Thinking -> true
        is FeedEntry.Group -> entry.agentToggle == null && entry.single?.let { it.standIn != null || it.isPlainStep } == true
        else -> false
    }

/** Whether this is a step of [run] that has not ended. */
private fun Line.goesOn(run: String?): Boolean {
    fun FeedActivity.goesOn() = runId == run && lifecycle == WorkStatus.InProgress && item.type != "subagent"
    return when (this) {
        is Line.Step -> activity.goesOn()
        is Line.Entry -> onRail && when (val entry = entry) {
            is FeedEntry.Thinking -> !entry.waitsForUser
            is FeedEntry.Group -> entry.single?.goesOn() == true
            else -> false
        }
        else -> false
    }
}

private val Line.besideRail: Boolean get() = this is Line.Entry && (entry is FeedEntry.Images || (entry as? FeedEntry.Group)?.agentToggle != null)

/** Work shorter than this is not worth a line. */
private const val WorthALine = 1_000L

private val Line.wake: FeedActivity?
    get() = ((this as? Line.Entry)?.entry as? FeedEntry.Group)?.single?.takeIf { it.item.type == "notification" && (it.item.source.obj()?.get("kind").str() == "subagent" || it.item.threads.isNotEmpty()) }

/** An agent that came back and the turn it started are one thing, so they get one line. Turns that did nothing get none. */
private fun joinWakes(lines: List<Line>): List<Line> {
    val out = ArrayList<Line>(lines.size)
    for (line in lines) {
        val fold = (line as? Line.Entry)?.entry as? FeedEntry.Fold
        if (fold == null || fold.workingSince != null || fold.agentsOnly) {
            out += line
            continue
        }
        if (!fold.expanded && (fold.tookMs ?: WorthALine) < WorthALine && line.tally?.outcome != WorkTally.Outcome.Failed && (line.tally?.failedCommands ?: 0) == 0) continue
        val from = out.indexOfLast { it.wake == null } + 1
        val woken = out.subList(from, out.size)
        if (woken.isEmpty()) {
            out += line
            continue
        }
        val joined = line.copy(cause = if (woken.size == 1) woken.first().wake!!.summary else many(R.plurals.thread_agents_finished, woken.size))
        // Opened, the line stands before everything that belongs to it.
        if (fold.expanded) out.add(from, joined) else {
            woken.clear()
            out += joined
        }
    }
    return out
}

/** Agents that came back one after the other say it together. One that failed speaks for itself. */
internal fun joinAgents(lines: List<Line>, opened: Set<String>): List<Line> {
    if (lines.none { it.wake != null }) return lines
    val out = ArrayList<Line>(lines.size)
    var at = 0
    while (at < lines.size) {
        var end = at
        while (end < lines.size && lines[end].wake?.let { it.status != FeedStatus.Failure } == true) end++
        if (end - at < 2) {
            out += lines[at++]
            continue
        }
        val key = "woken:${lines[at].key}"
        out += Line.Woken(key, end - at, key in opened)
        if (key in opened) out += lines.subList(at, end)
        at = end
    }
    return out
}

/** A message the server has not seen, in the form the others have. */
private object UnsentMessage {
    fun entry(id: String, text: String, attachments: List<dev.mako.vita.protocol.Attachment>, at: Long, context: JsonObject?): FeedEntry.Message {
        val item = dev.mako.vita.protocol.TurnItem(
            id = "unsent:$id", type = "user_message", threadId = "", ordinal = Long.MAX_VALUE, status = "completed", updatedAt = at, messageId = id, text = text,
            createdBy = "user", attachments = attachments, context = context,
        )
        return FeedEntry.Message(id, at, null, "user", text, attachments, false, at, dev.mako.vita.protocol.TimelineRow(visibility = "local", sourceThreadId = "", sourceItemId = item.id, item = item))
    }
}

/** A launch row already describes its outcome. Suppress only the matching receipt, never a later attempt. */
private data class AgentEvent(val child: String, val run: String?, val attempt: String?, val outcome: String)

private fun FeedActivity.agentEvent(): AgentEvent? {
    if (item.type != "subagent") return null
    return AgentEvent(item.childThreadId ?: return null, runId, attemptId, item.status)
}

private fun FeedActivity.duplicateOf(events: Set<AgentEvent>): Boolean {
    if (events.isEmpty() || item.type != "notification" || item.threads.size > 1) return false
    val source = item.source.obj() ?: return false
    val kind = source["kind"].str()
    if (kind != "delegated_task" && kind != "subagent") return false
    val child = source["childThreadId"].str() ?: source["launchedThreadId"].str() ?: return false
    return AgentEvent(child, runId, attemptId, item.outcome ?: return false) in events
}
