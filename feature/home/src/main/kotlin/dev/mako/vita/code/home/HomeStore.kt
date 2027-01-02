package dev.mako.vita.code.home

import android.os.LocaleList
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.LocalIssue
import dev.mako.vita.code.data.PairedDraft
import dev.mako.vita.code.data.ScheduledDraft
import dev.mako.vita.code.data.WorkflowDraft
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.ProjectGrouping
import dev.mako.vita.code.data.SavedDraft
import dev.mako.vita.code.data.SwipeActions
import dev.mako.vita.code.data.AlertChoice
import dev.mako.vita.code.data.asksForUser
import dev.mako.vita.code.data.busy
import dev.mako.vita.code.data.pairing
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.strainedAgents
import dev.mako.vita.protocol.ActiveOrder
import dev.mako.vita.protocol.ArrangedOrder
import dev.mako.vita.protocol.BoardEntry
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.HiddenPressure
import dev.mako.vita.protocol.HomeEntry
import dev.mako.vita.protocol.HomeListInput
import dev.mako.vita.protocol.HomeMachine
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.HomeThreads
import dev.mako.vita.protocol.HostPressure
import dev.mako.vita.protocol.InboxReturns
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.OlderPages
import dev.mako.vita.protocol.PressureKind
import dev.mako.vita.protocol.ProjectGroupMode
import dev.mako.vita.protocol.ProjectScope
import dev.mako.vita.protocol.ScopeMemory
import dev.mako.vita.protocol.SearchNames
import dev.mako.vita.protocol.SectionCount
import dev.mako.vita.protocol.sectionCount
import dev.mako.vita.protocol.SettledFirstCount
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.SteadyRows
import dev.mako.vita.protocol.ThreadChange
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.chosenScope
import dev.mako.vita.protocol.endedAt
import dev.mako.vita.protocol.findThreads
import dev.mako.vita.protocol.homeBoard
import dev.mako.vita.protocol.homeList
import dev.mako.vita.protocol.homeParts
import dev.mako.vita.protocol.homeThreads
import dev.mako.vita.protocol.isOlderSettled
import dev.mako.vita.protocol.keepPlaces
import dev.mako.vita.protocol.leadingMessage
import dev.mako.vita.protocol.matchesText
import dev.mako.vita.protocol.pickable
import dev.mako.vita.protocol.rankMessages
import dev.mako.vita.protocol.reached
import dev.mako.vita.protocol.section
import dev.mako.vita.protocol.settledFrontier
import dev.mako.vita.protocol.shownPressure
import dev.mako.vita.protocol.sortScopes
import dev.mako.vita.protocol.showsWoke
import dev.mako.vita.protocol.status
import dev.mako.vita.protocol.threadKey
import dev.mako.vita.protocol.unloadedSettled
import dev.mako.vita.protocol.wakeLabel
import dev.mako.vita.protocol.withoutMovedCopies
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/** The line under the headline while something is wrong with a connection. */
@Immutable
internal data class LinkNotice(val text: String, val kind: Kind, /** The one machine it is about. */ val environmentId: String? = null) {
    enum class Kind { NeedsYou, Offline, Trying, Limit }
}

/** What the page says where its threads would stand, and the one thing to do about it. */
@Immutable
internal data class EmptyHome(
    val title: String, val message: String, val action: Action? = null, val loading: Boolean = false,
    /** Where a thread begins when there is just one project for it. */ val place: StartPlace? = null,
    /** The one computer it is about. */ val environmentId: String? = null,
    /** It stands above what is still on this phone. */ val leads: Boolean = false,
) {
    enum class Action(@param:StringRes val words: Int) {
        Computer(R.string.home_add_computer), Project(R.string.home_command_project), Thread(R.string.home_board_start), Reconnect(R.string.home_reconnect), Computers(R.string.home_open_computers)
    }
}

@Immutable
internal data class MachineChoice(val id: String, val label: String, val kind: String = "")

@Immutable
internal data class ProjectChoice(val key: String, val label: String)

@Immutable
internal data class PressureNote(
    val environmentId: String,
    val machine: String,
    val pressure: HostPressure,
    val kinds: List<PressureKind>,
    val agents: List<Agent>,
) {
    /** [runId] is the run that was going when this was read. A force stop is bound to it. */
    @Immutable
    data class Agent(val name: String, val usage: String, val threadId: String?, val runId: String?, val movable: Boolean, val stoppable: Boolean)
}

/** Everything on Home. */
@Immutable
internal data class HomeState(
    val loaded: Boolean = false,
    val needsYou: Int = 0,
    /** What the single pending request needs, including its thread title when a filter hides the card. */
    val waiting: String? = null,
    val working: Int = 0,
    /** What goes on now, and with [cards] all that is said about it. */
    val live: List<BoardEntry> = emptyList(),
    val cards: Map<String, HomeCard> = emptyMap(),
    /** The pinned threads at the top of the page and all others below, with everything between them. None of [live] is among them. */
    val items: List<HomeItem> = emptyList(),
    val notice: LinkNotice? = null,
    /** The limit that was nearly used up when a computer last said so, until it answers again. */
    val kept: LinkNotice? = null,
    /** The headline when nothing is known about the threads, because no computer can be reached. */
    val trouble: String? = null,
    val empty: EmptyHome? = null,
    /** What the user could go on with or begin with, when nothing is open. */
    val next: HomeCard? = null,
    val places: List<StartPlace> = emptyList(),
    val machines: List<MachineChoice> = emptyList(),
    val projects: List<ProjectChoice> = emptyList(),
    val machine: String? = null,
    val project: String? = null,
    val status: StatusFilter? = null,
    /** Threads that need the user and that the filter hides. */
    val hidden: Int = 0,
    /** The project new threads start in while the list is filtered. */
    val newIn: Pair<String, String>? = null,
    val pressure: List<PressureNote> = emptyList(),
    /** Another one with everything the user did to the list, and not with what their agents do. */
    val turn: Int = 0,
    /** Those who work and wait, in the order the user has last put them in. */
    val placed: List<String> = emptyList(),
    val sections: HomeSections = HomeSections(),
    val members: Map<String, List<String>> = emptyMap(),
    val openThread: String? = null,
) {
    val filtered: Boolean get() = machine != null || project != null || status != null

    /** There is something to show, if only that nothing is there. */
    val stands: Boolean get() = loaded || trouble != null || empty?.loading == false

    /** The name of what the list is narrowed to. */
    val within: String? get() = listOfNotNull(status?.let { say(it.words) }, projects.find { it.key == project }?.label, machines.find { it.id == machine }?.label).joinToString(Between).ifEmpty { null }
}

@Immutable
internal data class SearchState(
    val query: String = "",
    val items: List<HomeItem> = emptyList(),
    val searching: Boolean = false,
    val searched: Int = 0,
    val missing: List<String> = emptyList(),
    /** What the search is narrowed to. */
    val within: String? = null,
)

/** A thread of the board. [row] is the same thread as the list draws it, so menus and swipes are the same too. */
@Immutable
internal data class HomeCard(
    val entry: BoardEntry,
    val row: ThreadRow,
    val runId: String?,
    /** Its computer does not answer. Since when, or 0 when nobody knows. */
    val silentSince: Long? = null,
) {
    val key: String get() = entry.key
}

@Immutable
internal data class StartPlace(val environmentId: String, val projectId: String, val title: String, val mark: ProjectMark)

private class Built(val home: HomeState = HomeState(), val search: SearchState = SearchState())

/** The list as last built, for actions to read. */
internal class HomeSnapshot(
    val machines: Map<String, Machine> = emptyMap(),
    /** Every thread a list may show, filtered or not, with changes that wait for the server. */
    val threads: Map<String, HomeThread> = emptyMap(),
    /** Each computer's rows as it has them. */
    private val confirmed: Map<String, Map<String, ThreadShell>> = emptyMap(),
    val sections: Map<ThreadSection, List<HomeThread>> = emptyMap(),
    val scopes: List<ProjectScope> = emptyList(),
    val queued: Set<String> = emptySet(),
    val listedSettled: Int = 0,
    val parts: Map<HomePart, List<HomeThread>> = emptyMap(),
    /** How the threads nobody has pinned are placed, or null where they stand by project. */
    val order: ActiveOrder? = null,
) {
    fun partOf(key: String): HomePart? = parts.entries.firstOrNull { (_, threads) -> threads.any { it.key == key } }?.key

    /** [thread] without the changes that wait for its server. */
    fun confirmed(thread: HomeThread): ThreadShell? = confirmed[thread.environmentId]?.get(thread.id)
}

/** Rows with others laid over them. Most of the time there are none, and thousands of rows need no copy. */
private class Layers(var rows: Map<String, ThreadShell>) {
    private var copy: LinkedHashMap<String, ThreadShell>? = null

    fun put(row: ThreadShell) {
        (copy ?: LinkedHashMap(rows).also { copy = it; rows = it })[row.id] = row
    }

    /** What lies here now and stays so, whatever is put over it. */
    fun settle(): Map<String, ThreadShell> = rows.also { copy = null }
}

/** A change shown before the server has confirmed it. */
internal class Optimistic(val id: String, val environmentId: String, val threadId: String, val change: ThreadChange, val at: Long, val accepted: Boolean = false, val sequence: Long? = null, /** The log of the computer that [sequence] counts in. */ val log: String? = null)

private fun listOf5(a: Any, b: Any, c: Any, d: Any, e: Any): List<Any> = listOf(a, b, c, d, e)

private class LocalDrafts(
    val tasks: List<Pair<String, SavedDraft>>,
    val replies: Map<String, String>,
    val edits: List<PairedDraft>,
)

private class World(
    val machines: List<Machine>,
    val outbox: List<Outgoing>,
    val sending: Set<String>,
    val delivered: List<Outgoing>,
    val drafts: LocalDrafts,
    val alerts: AlertChoice,
    val optimistic: List<Optimistic>,
    val older: Map<String, OlderShelf.Shown>,
    val online: Boolean,
    val known: Boolean,
)

/** A thread beside the list or reached from outside it. A deep search can be the only source of an older row. */
private data class Destination(val key: String?, val returning: Boolean, val older: HomeThread? = null)

private data class Choices(
    val filter: HomeFilter,
    val sections: HomeSections,
    val arranging: Boolean,
    val fullFolders: Set<String>,
    val limit: Int,
    val newestFirst: Boolean,
    val byProject: Boolean,
    val grouping: ProjectGrouping,
    val swipes: SwipeActions,
    val ownLayout: Boolean,
    val hiddenPressure: List<HiddenPressure>,
    val destination: Destination,
    val placed: List<String>,
) {
    val openThread get() = destination.key
}

/**
 * Puts the thread list together from every machine, off the main thread. One per process, so
 * places, pages and pending changes survive leaving the list.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class HomeStore private constructor(val graph: Graph) {
    val scope: CoroutineScope = graph.scope + Dispatchers.Default
    val optimistic = MutableStateFlow<List<Optimistic>>(emptyList())
    val query = MutableStateFlow("")
    val settledLimit = MutableStateFlow(SettledFirstCount)
    val fullFolders = MutableStateFlow(emptySet<String>())
    val covered = MutableStateFlow(false)
    private val destination = MutableStateFlow(Destination(null, false))

    fun follow(beside: String?, returning: String?) {
        val key = beside ?: returning
        val older = key?.let { snapshot.threads[it] }?.takeIf { thread ->
            snapshot.machines[thread.environmentId]?.shell?.threads?.containsKey(thread.id) != true &&
                messages.results.value.rows[thread.environmentId]?.any { it.id == thread.id } == true
        }
        destination.value = Destination(key, key != null && key == returning, older)
    }

    /** A search result must leave along with the same row on an older page. */
    fun drop(thread: HomeThread) {
        destination.update { if (it.older?.key == thread.key) it.copy(older = null) else it }
        older.drop(thread.environmentId, thread.id)
    }

    val arranging = MutableStateFlow(false)
    val locales = MutableStateFlow(LocaleList.getEmptyLocaleList())
    val older = OlderShelf(this)
    val messages = MessageSearch(this)
    val changes = HomeChanges(this)
    val pullStates = PullStates(this)
    val facts = BoardFacts(this)

    /** The pictures of the first rows are at hand, as far as this phone has them. */
    var warm by mutableStateOf(false)

    private val snapshots = MutableStateFlow(HomeSnapshot())
    val snapshot: HomeSnapshot get() = snapshots.value

    /** Only an open arrangement sheet follows manual changes from another device. A run
     * starting or ending must not move the card currently under the finger. */
    val placements = snapshots.distinctUntilChanged { old, fresh ->
        old.threads.all { (key, before) ->
            val after = fresh.threads[key]?.shell ?: return@all false
            val row = before.shell
            row === after || row.pinnedAt == after.pinnedAt && row.pinOrderKey == after.pinOrderKey &&
                row.activeOrderKey == after.activeOrderKey && row.snoozedUntil == after.snoozedUntil &&
                row.settledOverride == after.settledOverride && row.group?.id == after.group?.id
        } && fresh.threads.none { (key, thread) -> thread.shell.pinnedAt != null && key !in old.threads }
    }.flowOn(Dispatchers.Default)
    private val inbox = InboxReturns()
    private val steady = SteadyRows()
    private val outOfReach = OutOfReach()
    private val listScopes = ScopeMemory()
    private val lastListed = HomeThreads()
    @Volatile private var lastOnline = graph.prefs[HomePrefs.lastOnline]
    private var steadyForced = 0L
    private var limit = graph.prefs[HomePrefs.tightLimit]
    private var known = graph.prefs[HomePrefs.machines]

    /** Since when somebody looks, and which computers have been there since then. */
    @Volatile private var lookedAt = 0L
    private val met = HashSet<String>()
    private var done: List<Any> = emptyList()
    private var turn = 0

    /** Those who work and wait, in the order they stand on the page. There nobody moves only because of what they do. */
    @Volatile var shownAtWork = emptyList<String>()
    private var placesFor = ""
    private var places = emptyList<String>()

    /** The thread whose message stands above those that only their project's name found. */
    private var lead: String? = null
    private val nextLook = MutableStateFlow<Long?>(null)

    val machines: Flow<List<Machine>> = graph.environments.connections.filterNotNull().flatMapLatest { all ->
        if (all.isEmpty()) flowOf(emptyList()) else combine(all.map(EnvironmentConnection::machine)) { it.toList() }
    }

    private val outbox = combine(graph.outbox.entries, graph.outbox.sending, graph.outbox.delivered, ::Triple)

    private val drafts = combine(
        graph.drafts.tasks, graph.drafts.replies, graph.issueDrafts.all, graph.scheduledDrafts.all, graph.workflowDrafts.all,
    ) { tasks, replies, issues, schedules, workflows ->
        LocalDrafts(tasks, replies, issues.orEmpty() + schedules.orEmpty() + workflows.orEmpty())
    }
    private val alerts = combine(graph.prefs.flow(DevicePrefs.threadAlerts), graph.prefs.flow(DevicePrefs.projectAlerts), ::AlertChoice)

    private val world: Flow<World> = combine(
        combine(machines, graph.environments.connections.map { it != null }, ::Pair), outbox, combine(drafts, alerts, ::Pair),
        combine(optimistic, older.shown, ::Pair), graph.environments.online,
    ) { (machines, known), (entries, sending, delivered), (drafts, alerts), (optimistic, older), online ->
        World(machines, entries, sending, delivered, drafts, alerts, optimistic, older, online, known)
    }

    private val choices: Flow<Choices> = with(graph.prefs) {
        combine(
            combine(flow(HomePrefs.filter), sections(), arranging, ::Triple),
            combine(fullFolders, settledLimit, destination, ::Triple),
            combine(flow(DevicePrefs.workingSection), flow(DevicePrefs.groupByProject), flow(DevicePrefs.projectGrouping), flow(DevicePrefs.swipeActions), flow(DevicePrefs.threadRowLayout).map { it.isNotEmpty() }, ::listOf5),
            combine(flow(HomePrefs.hiddenPressure), flow(HomePrefs.workingOrder), ::Pair),
        ) { list, view, device, (hidden, placed) ->
            @Suppress("UNCHECKED_CAST")
            Choices(
                list.first, list.second, list.third,
                view.first, view.second, device[0] as Boolean, device[1] as Boolean, device[2] as ProjectGrouping, device[3] as SwipeActions, device[4] as Boolean,
                hidden, view.third, placed,
            )
        }
    }

    /** Snoozes end, "2m" becomes "3m" and a stopped run leaves Working without any news from a server. */
    private val clock: Flow<Long> = merge(
        flow {
            while (true) {
                emit(System.currentTimeMillis())
                delay(30_000)
            }
        },
        nextLook.filterNotNull().transformLatest { at ->
            delay((at - System.currentTimeMillis()).coerceAtLeast(20))
            emit(System.currentTimeMillis())
        },
    )

    private val built = combine(world, choices, combine(query, messages.results, ::Pair), combine(clock, pullStates.known, ::Pair), locales) { world, choices, search, _, _ -> Triple(world, choices, search) }
        .conflate()
        .onStart { lookedAt = System.currentTimeMillis(); met.clear() }
        // Nobody sees the list under another screen, so it catches up when it is back.
        .transformLatest { input ->
            covered.first { !it }
            emit(input)
        }
        .map { (world, choices, search) -> build(world, choices, search.first, search.second) }
        .conflate()
        .flowOn(Dispatchers.Default)
        // The two below wait already before they let go. Waiting here too would build unseen lists for twice as long.
        .stateIn(scope, SharingStarted.WhileSubscribed(), Built())

    val state: StateFlow<HomeState> = built.map { it.home }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), built.value.home)
    val search: StateFlow<SearchState> = built.map { it.search }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), built.value.search)

    init {
        // A computer paired again can have the same thread and run IDs.
        scope.launch {
            val environments = graph.environments
            combine(environments.connections, environments.whole) { all, whole ->
                all?.takeIf { whole }?.mapTo(HashSet()) { it.saved.pairing }
            }.filterNotNull().distinctUntilChanged().collect(facts.progress::retain)
        }
        // Noted where a connection ends, since the list is not built while nobody sees it.
        scope.launch {
            graph.environments.connections.filterNotNull().collectLatest { all ->
                coroutineScope {
                    for (one in all) launch {
                        var was = false
                        one.link.collect { link ->
                            val online = link == Link.Online
                            if (was && !online) noteEnd(one.id)
                            was = online
                        }
                    }
                }
            }
        }
        // A server that refuses a settle or snooze from offline has the last word, so there is nothing to keep.
        scope.launch {
            graph.outbox.entries.collect { list ->
                list.filter { it.refusal != null && it.message == null && ThreadChange.queued(it.payload) != null }.forEach { graph.outbox.remove(it.id) }
            }
        }
    }

    /** Keeps what a computer says of a limit, and tells it as long as that computer has not answered and the limit has not begun anew. */
    private fun keepLimit(machines: List<Machine>, known: Boolean, now: Long): LinkNotice? {
        // Its computer tells of one account after the other, so another one of them says nothing about this one yet.
        val old = limit?.takeIf { one -> one.resetsAt > now && machines.any { it.id == one.environmentId && !it.off && !it.tells(one.account) } }
        val said = machines.filter { it.online }.mapNotNull { one -> one.tightLimit?.let { limit -> limit.resetsAt?.let { KeptLimit(one.id, limit.account, limit.used, it) } } }.filter { it.resetsAt > now }
        val next = (said + listOfNotNull(old)).maxByOrNull { it.used }
        if (next != limit && known) {
            limit = next
            graph.prefs[HomePrefs.tightLimit] = next
        }
        return next?.takeIf { it === old }?.let { limitNotice(it.account, it.used) }
    }

    /**
     * A computer that has not answered since somebody looks is only on its way. For [Patience] everything stands as it was
     * seen last, and nothing is said of the connection. One that was there and goes is another matter.
     */
    private fun awaits(machine: Machine, now: Long): Boolean {
        if (machine.online) met += machine.id
        return !machine.online && !machine.off && machine.link !is Link.Blocked && machine.shell.sequence >= 0 && machine.id !in met && now - lookedAt < Patience
    }

    private fun keepKnown(machines: List<Machine>, all: Boolean) {
        machines.forEach { if (it.online && it.shell.live) graph.asked.retain(it.id, it.shell.threads.keys) }
        val next = (if (all) known.filterKeys { id -> machines.any { it.id == id } } else known) + machines.filter { it.online && it.loaded }.associate { it.id to it.known() }
        if (next == known) return
        known = next
        graph.prefs[HomePrefs.machines] = next
    }

    fun filter(change: HomeFilter.() -> HomeFilter) {
        graph.prefs[HomePrefs.filter] = graph.prefs[HomePrefs.filter].change()
    }

    /** The user moved something, so rows held for a reconnect show at once. */
    fun showLatest() {
        steadyForced = System.currentTimeMillis()
    }

    private fun build(world: World, choices: Choices, query: String, found: MessageSearch.Results): Built {
        val now = System.currentTimeMillis()
        val steadied = steady.step(
            world.machines.associate { it.id to SteadyRows.Machine(it.shell, answering = it.online || it.connecting) }, now,
            force = now - steadyForced < 1_000,
        )
        keepKnown(world.machines, world.known)
        val machines = world.machines.map { it.shown(steadied.shells[it.id] ?: it.shell, known[it.id], awaits(it, now)) }
        val byId = machines.associateBy { it.id }
        val reach = outOfReach.observe(machines.associate { it.id to it.link }, now)

        val launching = HashSet<String>()
        val pending = HashSet<String>()
        val confirmed = HashMap<String, Map<String, ThreadShell>>()
        val rows = machines.map { machine ->
            val threads = Layers(machine.shell.threads)
            val removed = machine.shell.olderSettled?.removed.orEmpty()
            fun supplement(row: ThreadShell) {
                if (row.id !in threads.rows && row.id !in removed) threads.put(row)
            }
            world.older[machine.id]?.rows?.forEach(::supplement)
            found.rows[machine.id]?.forEach(::supplement)
            choices.destination.older?.takeIf { it.environmentId == machine.id }?.let { supplement(it.shell) }
            confirmed[machine.id] = threads.settle()
            for (entry in world.outbox + world.delivered) {
                if (entry.environmentId != machine.id || !entry.startsThread || entry.threadId in threads.rows) continue
                if (entry.id !in world.sending && entry !in world.delivered) continue
                threads.put(launchingShell(entry))
                launching += threadKey(machine.id, entry.threadId)
            }
            for (entry in world.outbox) {
                if (entry.environmentId != machine.id || entry.refusal != null) continue
                val change = ThreadChange.queued(entry.payload) ?: continue
                threads.put(change.apply(threads.rows[entry.threadId] ?: continue, entry.createdAt))
                if (entry.id !in world.sending) pending += threadKey(machine.id, entry.threadId)
            }
            for (one in world.optimistic) {
                if (one.environmentId != machine.id || (one.sequence != null && machine.shell.reached(one.sequence, one.log) && one.threadId in machine.shell.threads)) continue
                threads.put(one.change.apply(threads.rows[one.threadId] ?: continue, one.at, one.accepted))
            }
            HomeMachine(machine.id, threads.rows, machine.hiddenTags)
        }
        val all = homeThreads(rows, lastListed)
        val queued = world.outbox.filter { it.returning == null && it.message != null && !it.startsThread }.mapTo(HashSet()) { threadKey(it.environmentId, it.threadId) }

        val mode = when (choices.grouping) {
            ProjectGrouping.Repository -> ProjectGroupMode.Repository
            ProjectGrouping.RepositoryPath -> ProjectGroupMode.RepositoryPath
            ProjectGrouping.Separate -> ProjectGroupMode.Separate
        }
        // Lift an incompatible filter only for the way back. The next deliberate choice restores the saved view.
        val reached = if (choices.destination.returning) all.find { it.key == choices.openThread } else null
        val machineFilter = choices.filter.environmentId?.takeIf { it in byId && (reached == null || reached.environmentId == it) }
        val unsentAt = world.drafts.tasks.mapNotNull { (_, draft) -> draft.place?.let { "${it.environmentId}:${it.projectId}" to draft.updatedAt } }.toMap()
        val scopes = sortScopes(listScopes.of(machines.filter { machineFilter == null || it.id == machineFilter }.map { it.id to it.shell.projects }, mode), all, unsentAt)
        val projectFilter = chosenScope(scopes, choices.filter.projectKey)?.takeIf { reached == null || reached.projectKey in it.projectKeys }
        fun inScope(environmentId: String, projectId: String) =
            (machineFilter == null || environmentId == machineFilter) && (projectFilter == null || "$environmentId:$projectId" in projectFilter.projectKeys)

        fun statusOf(thread: HomeThread) = byId.getValue(thread.environmentId).let { thread.shell.status(it.here, it.connecting, thread.child, thread.remoteWorking) }
        noteOnline(machines, now)
        fun StatusFilter.accepts(thread: HomeThread) = includes(statusOf(thread), thread.shell.showsWoke(now, thread.child))
        val statusFilter = choices.filter.status?.takeIf { reached == null || it.accepts(reached) }
        fun matches(thread: HomeThread) = inScope(thread.environmentId, thread.shell.projectId) && statusFilter?.accepts(thread) != false
        val listed = withoutMovedCopies(all.filter(::matches))
        val narrowed = projectFilter != null || machineFilter != null || statusFilter != null
        val seen = inbox.observe(all, now)
        val order = if (choices.byProject) null else if (choices.newestFirst) seen else ArrangedOrder
        val board = homeBoard(listed, now, queued, order, ::statusOf)
        val live = board.entries.mapTo(HashSet()) { it.key }
        val pages = world.older.filterKeys { machineFilter == null || it == machineFilter }.mapValues { it.value.pages }
        val newest = choices.newestFirst && !choices.byProject
        val list = homeList(
            HomeListInput(
                threads = listed, now = now, queued = queued, live = live,
                inbox = seen.takeIf { newest }, zone = ZoneId.systemDefault().takeIf { newest },
                folders = if (choices.byProject) (projectFilter?.let(::listOf) ?: (pickable(scopes) + scopes.filter { it.archived })) else null,
                folderFilter = projectFilter != null,
                closedSections = choices.sections.closed, closedFolders = choices.sections.folders, fullFolders = choices.fullFolders,
                openShelves = choices.sections.shelves, toggledGroups = choices.sections.groups, openThread = choices.openThread,
                settledLimit = choices.limit, settledFrontier = settledFrontier(pages.values),
                unloadedSettled = if (statusFilter != null) 0 else unloadedSettled(world.older.mapValues { it.value.cut }, listed, ::inScope),
            ),
        )
        snapshots.value = HomeSnapshot(byId, all.associateBy { it.key }, confirmed, list.sections, scopes, queued, list.listedSettled, homeParts(board, list.sections), order)
        nextLook.value = listOfNotNull(list.nextWakeAt, seen.nextAt, steadied.nextAt, reach.nextAt, (lookedAt + Patience).takeIf { machines.any { it.awaited } }).minOrNull()
        older.want(
            open = statusFilter == null && (choices.arranging || ThreadSection.Settled in choices.sections.shelves) && query.isBlank(),
            machines = machines, listedFrom = world.older, listed = list.listedSettled, wanted = choices.limit,
            projects = projectFilter?.members?.groupBy({ it.environmentId }, { it.project.id }), only = machineFilter,
        )

        val variety = varietyOf(listed, choices.ownLayout)
        val twofold = machines.flatMap { machine -> machine.shell.projects.values.filter { !it.isScratch && it.archivedAt == null }.map { it.shownTitle }.distinct() }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        // What the page is narrowed to stands above it, so its rows do not say it.
        val oneProject = projectFilter != null && projectFilter.members.distinctBy { it.project.shownTitle }.size == 1
        val contexts = byId.mapValues { (_, machine) ->
            RowContext(
                machine, showMachine = machines.size > 1, variety, choices.swipes, now, queued, pending, stale = !machine.shell.live && machine.connecting && !machine.awaited && machine.shell.sequence >= 0,
                launching, pullStates.known.value, if (machineFilter == null) twofold else emptySet(),
                if (machine.mayReadChats) world.drafts.replies else emptyMap(), world.alerts, oneProject,
            )
        }
        val unsent = if (statusFilter?.failures == false) emptyList() else unsentRows(world, byId, listed, launching) { environmentId, projectId -> inScope(environmentId, projectId) }
            .filter { statusFilter == null || it.failed }
        val (pins, others) = list.entries.map { it.item(contexts, byId, pages, choices.byProject) }.partition { it.isPinned }
        val items = ArrayList(pins)
        if (unsent.isNotEmpty()) {
            val open = "label:unsent" !in choices.sections.closed
            items += HomeItem.Label("label:unsent", say(R.string.home_section_unsent), SectionCount(unsent.size, failed = unsent.count { it.failed }), open)
            if (open) unsent.mapTo(items) { HomeItem.Unsent(it) }
        }
        items += others

        var needsYou = 0
        var request: HomeThread? = null
        var working = 0
        var hidden = 0
        for (thread in all) {
            val status = statusOf(thread)
            if (status.asksForUser) {
                needsYou++
                request = if (needsYou == 1) thread else null
                if (narrowed && !matches(thread)) hidden++
            } else if (status.busy) working++
        }
        val waiting = request?.let { thread ->
            val prompt = say(requestHeadline(statusOf(thread), thread))
            val title = thread.shell.title
            if (hidden == 0 || title.isBlank()) prompt
            else "$prompt\n${shortName(title)}"
        }
        val loaded = machines.any { it.shell.sequence >= 0 }
        val does = listOf(choices, world.optimistic.map { it.id }, world.outbox.map { it.id }, unsent.map { it.id }, world.older.mapValues { it.value.rows.size }, loaded)
        if (does != done) turn++
        done = does
        // What is saved says nothing about now. With no computer at hand nobody knows whether all is quiet.
        val trouble = if (!world.known || loaded && machines.any { !it.off && it.here }) null else trouble(world, machines, reach)
        // Under the heading of a group a thread is a row among the others.
        val cards = (board.entries + board.pinned.filter { it.thread.shell.group == null }).associate { it.key to card(it, contexts, now) }
        // Somebody with nothing open is told what they could go on with.
        val idle = statusFilter == null && loaded && live.isEmpty() && unsent.isEmpty() && list.sections.none { (section, threads) -> (section == ThreadSection.Pinned || section == ThreadSection.Active) && threads.isNotEmpty() }
        val kept = keepLimit(machines, world.known, now)
        val onlyUnsent = trouble != null && live.isEmpty() && items.isNotEmpty() && items.all { it is HomeItem.Unsent || it.key == "label:unsent" }
        val empty = when {
            onlyUnsent -> emptyHome(world, machines, null, null, unreachable = true).copy(leads = true)
            items.isNotEmpty() || live.isNotEmpty() -> null
            statusFilter != null && loaded -> EmptyHome(say(R.string.home_filter_none), say(R.string.home_filter_change))
            else -> emptyHome(world, machines, projectFilter, byId[machineFilter], trouble != null)
        }
        val next = board.next?.takeIf { idle && it.key != choices.openThread && ThreadSection.Settled !in choices.sections.shelves }
        val places = if (idle) startPlaces(projectFilter?.let(::listOf) ?: scopes, byId) else emptyList()
        val state = HomeState(
            loaded = loaded, trouble = trouble, sections = choices.sections, openThread = choices.openThread,
            members = if (launching.isEmpty()) list.members else list.members.mapValues { (_, keys) -> keys.filterNot { it in launching } },
            needsYou = needsYou, waiting = waiting, working = working,
            live = board.entries, cards = cards, items = items,
            notice = notice(world, machines, oftenAway(machines), reach, loaded, trouble != null) ?: limitNotice(machines, now) ?: kept, kept = kept,
            // The only project there is needs no second way to begin in it.
            empty = if (empty?.action == EmptyHome.Action.Thread) empty.copy(place = places.singleOrNull()) else empty,
            next = next?.let { card(BoardEntry(it, BoardSection.Finished, ThreadStatus.Ready), contexts, now) },
            places = if (empty?.action == EmptyHome.Action.Thread && places.size == 1) emptyList() else places,
            // One that is switched off keeps its name here for as long as the page is narrowed to it.
            machines = machines.filter { !it.off || it.id == machineFilter }.sortedWith(compareByDescending<Machine> { it.saved.pinned }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label }).map { MachineChoice(it.id, it.label, it.kind) },
            projects = pickable(scopes).map { ProjectChoice(it.key, it.title) },
            machine = machineFilter, project = projectFilter?.key, status = statusFilter, hidden = hidden,
            newIn = projectFilter?.lead?.takeIf { !it.project.isScratch }?.let { it.environmentId to it.project.id },
            pressure = pressure(machines, choices.hiddenPressure, now), turn = turn, placed = choices.placed,
        )
        return Built(state, searchState(query, found, listed, contexts, unsent, scopes, machines, choices.openThread, now).copy(within = state.within))
    }

    /** Those who work and wait, as they stand on Home. */
    fun atWork(): List<String> {
        val places = shownAtWork.withIndex().associate { (place, key) -> key to place }
        return snapshot.parts[HomePart.Now].orEmpty().map { it.key }.sortedBy { places[it] ?: Int.MAX_VALUE }
    }

    /** Puts those who work in order. It is this phone's own, and holds for as long as they work. */
    fun putAtWork(keys: List<String>) {
        shownAtWork = keys
        graph.prefs[HomePrefs.workingOrder] = keys
    }

    private fun card(entry: BoardEntry, contexts: Map<String, RowContext>, now: Long): HomeCard {
        val thread = entry.thread
        val shell = thread.shell
        val context = contexts.getValue(thread.environmentId)
        val row = threadRow(thread, shell.section(now, thread.child, thread.key in context.queued), context.copy(RowVariety(providers = false, own = false)))
            // Without its project a card would have to say what its heading says, until its agent tells more.
            .copy(narrowed = false)
        return HomeCard(
            // A result is as old as the turn that made it, whatever happened to the thread since.
            entry, if (entry.section == BoardSection.Finished) row.copy(time = ago(shell.endedAt ?: shell.updatedAt, now)) else row,
            runId = shell.activeRunId ?: shell.latestRunId,
            silentSince = context.machine.takeIf { !it.here }?.let { lastOnline[it.id] ?: 0 }?.takeIf { it == 0L || now - it > 10_000 },
        )
    }

    /** Written now and then while connected, in case the app ends before the connection does. */
    @Synchronized
    private fun noteOnline(machines: Collection<Machine>, now: Long) {
        val saved = graph.prefs[HomePrefs.lastOnline]
        lastOnline = lastOnline.filterKeys { id -> machines.any { it.id == id } } + machines.filter { it.online }.associate { it.id to now }
        if (lastOnline.any { (id, at) -> at - (saved[id] ?: 0) > 60_000 }) graph.prefs[HomePrefs.lastOnline] = lastOnline
    }

    @Synchronized
    private fun noteEnd(environmentId: String) {
        lastOnline = lastOnline + (environmentId to System.currentTimeMillis())
        graph.prefs[HomePrefs.lastOnline] = lastOnline
    }

    private fun oftenAway(machines: List<Machine>): Set<String> {
        val before = graph.prefs[HomePrefs.oftenAway]
        val now = machines.fold(before) { known, machine -> machine.oftenAway?.let { if (it) known + machine.id else known - machine.id } ?: known }
        if (now != before) graph.prefs[HomePrefs.oftenAway] = now
        return now
    }

    private fun searchState(
        query: String, found: MessageSearch.Results, listed: List<HomeThread>, contexts: Map<String, RowContext>, unsent: List<UnsentRow>,
        scopes: List<ProjectScope>, machines: List<Machine>, open: String?, now: Long,
    ): SearchState {
        if (query.isBlank()) {
            placesFor = ""
            return SearchState(query)
        }
        val searchable = listed.filter { it.shell.delegatedFrom == null && it.shell.handoff?.state != "departed" }
        // A shared folder can have a custom name even when one checkout still has its original title.
        val folders = buildMap {
            for (scope in scopes) if (!scope.lead.project.isScratch) {
                for (key in scope.projectKeys) put(key, scope.title)
            }
        }
        val names = SearchNames(
            project = { contexts[it.environmentId]?.machine?.shell?.projects?.get(it.shell.projectId)?.takeIf { p -> !p.isScratch || p.hasCustomTitle }?.title },
            machine = { if (machines.size > 1) contexts[it.environmentId]?.machine?.label else null },
            folder = { folders[it.projectKey] },
        )
        val byTitle = findThreads(searchable, query, names, now)
        val titled = byTitle.mapTo(HashSet()) { it.thread.key }
        val byKey = searchable.associateBy { it.key }
        val matches = rankMessages(found.matches, byKey, now)
        val ranked = matches.map { it.key }.distinct()
        // Once results have been readable for a moment, a slower machine only adds below them.
        val settled = placesFor == query && found.settled
        places = if (settled) keepPlaces(places, ranked) else ranked
        lead = if (found.query == query) leadingMessage(byTitle, matches, open, settled, lead) else null
        placesFor = query
        val matchOf = matches.associateBy { it.key }
        val sections = snapshot.sections.flatMap { (section, threads) -> threads.map { it.key to section } }.toMap()
        fun row(key: String, message: Boolean): HomeItem? {
            val thread = byKey[key] ?: return null
            val context = contexts[thread.environmentId] ?: return null
            return HomeItem.Row(threadRow(thread, sections[key] ?: ThreadSection.Settled, context, match = matchOf[key].takeIf { message }, sought = query))
        }
        val above = lead?.let { row(it, message = true) }
        val first = byTitle.indexOfFirst { it.byName }
        val named = unsent.filter { matchesText(query, it.title) }.map { HomeItem.Unsent(it) } + byTitle.flatMapIndexed { at, one -> listOfNotNull(above.takeIf { at == first }, row(one.thread.key, message = false)) }
        val said = places.filter { it !in titled && it != lead }.mapNotNull { row(it, message = true) }
        val items = buildList {
            if (named.isNotEmpty()) add(HomeItem.Label("found:threads", say(R.string.home_threads)))
            addAll(named)
            if (said.isNotEmpty()) add(HomeItem.Label("found:messages", say(R.string.home_search_messages)))
            addAll(said)
        }
        return SearchState(query, items, searching = found.query != query || found.loading, searched = found.rows.size, missing = found.missing.mapNotNull { contexts[it]?.machine?.label })
    }

    private fun HomeEntry.item(contexts: Map<String, RowContext>, machines: Map<String, Machine>, pages: Map<String, OlderPages>, byProject: Boolean): HomeItem = when (this) {
        is HomeEntry.Label -> HomeItem.Label("label:$section", say(section.words), count, open)
        is HomeEntry.Day -> HomeItem.Label("day:$day", say(day.words), count, open)
        is HomeEntry.Shelf -> HomeItem.Shelf(section, count, open, news)
        is HomeEntry.Row -> HomeItem.Row(threadRow(thread, section, contexts.getValue(thread.environmentId), differences, lastOfGroup, wakesWithGroup).let { if (byProject && section == ThreadSection.Active) it.copy(inFolder = true) else it })
        is HomeEntry.MoreSettled -> HomeItem.MoreSettled(
            hidden,
            when {
                pages.values.any { it.state == OlderPages.State.Failed } -> HomeItem.MoreSettled.State.Failed
                pages.values.any { it.state == OlderPages.State.Loading } -> HomeItem.MoreSettled.State.Loading
                else -> HomeItem.MoreSettled.State.Ready
            },
        )
        is HomeEntry.FolderMore -> HomeItem.FolderMore(scope.key, hidden)
        is HomeEntry.Folder -> {
            val target = (listOf(scope.lead) + scope.members).find { !it.project.isScratch && it.project.archivedAt == null && machines[it.environmentId]?.mayOperate == true }
            HomeItem.Folder(FolderRow(scope.key, scope.title, ProjectMark.of(scope.lead.environmentId, scope.lead.project), open, hidden, signal, target?.let { it.environmentId to it.project.id }, count))
        }
        is HomeEntry.Heading -> {
            val owners = heading.members.mapNotNull { machines[it.environmentId] }.distinct()
            fun every(allowed: (Machine) -> Boolean) = owners.all(allowed)
            HomeItem.Heading(
                HeadingRow(
                    key = heading.key, group = heading.group, section = heading.section, threads = heading.members.map { it.key }, news = heading.members.sectionCount(),
                    count = if (heading.partial) say(R.string.home_count_partly, heading.members.size) else sayNumber(heading.members.size), open = heading.open, signal = heading.signal, pulls = heading.pulls,
                    wake = heading.wakeAt?.let { wakeLabel(it, System.currentTimeMillis()) },
                    mayEdit = every { it.mayOperate }, mayPin = every { it.mayOperate && it.can("threadPinning") },
                    maySettle = every { it.mayTriage && it.can("threadSettlement") }, maySnooze = every { it.mayTriage && it.can("threadSnooze") },
                ),
            )
        }
    }

    companion object {
        /** Milliseconds. As long as a headline waits before it says that a computer cannot be reached. */
        private const val Patience = 5_000L

        fun of(graph: Graph): HomeStore = graph.kept(HomeStore::class.java) { HomeStore(graph) }
    }
}

/** A task on its way to its machine looks like the thread it is about to be. */
private fun launchingShell(entry: Outgoing): ThreadShell {
    val message = checkNotNull(entry.message)
    return ThreadShell(
        id = entry.threadId, projectId = message.place?.projectId.orEmpty(), title = messageTitle(message.text, message.files.map { it.name }),
        modelSelection = message.model ?: ModelSelection("", ""), branch = message.place?.let { it.switchTo ?: it.branch },
        latestRunId = entry.id, status = "preparing", activityRunStatus = "preparing", activityRunStartedAt = entry.createdAt,
        latestUserMessageAt = entry.createdAt, createdAt = entry.createdAt,
    )
}

private fun firstLine(text: String) = text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(120)

private fun messageTitle(text: String, files: List<String>) = firstLine(text) ?: files.firstOrNull() ?: say(R.string.home_new_thread)

private fun unsentRows(world: World, machines: Map<String, Machine>, listed: List<HomeThread>, launching: Set<String>, inScope: (String, String) -> Boolean): List<UnsentRow> {
    fun place(environmentId: String?, projectId: String?): Pair<String, String> {
        val machine = machines[environmentId]
        val project = machine?.shell?.projects?.get(projectId)
        return project?.shownTitle.orEmpty() to machine?.label.orEmpty()
    }
    val drafts = world.drafts.tasks.filter { (_, draft) -> draft.place?.let { inScope(it.environmentId, it.projectId) } ?: true }.map { (key, draft) ->
        val (project, machine) = place(draft.place?.environmentId, draft.place?.projectId)
        // A note can also be mere advice, such as on a prompt that came with a link. What was meant for a deleted thread did not go out.
        val failed = draft.notes.any { it.failure || it.kind == DraftNote.Kind.ThreadDeleted }
        UnsentRow(key, draft = true, messageTitle(draft.text, draft.files.map { it.name }), project, machine, say(if (failed) R.string.home_unsent_failed else R.string.home_unsent_draft),
            failed = failed, taskPairing = machines[draft.place?.environmentId]?.saved?.pairing)
    }
    val waiting = world.outbox.filter { it.returning == null && it.startsThread && threadKey(it.environmentId, it.threadId) !in launching }
        .filter { inScope(it.environmentId, it.message?.place?.projectId.orEmpty()) }.sortedByDescending { it.createdAt }.map { entry ->
            val message = checkNotNull(entry.message)
            val (project, machine) = place(entry.environmentId, message.place?.projectId)
            UnsentRow(entry.id, draft = false, messageTitle(message.text, message.files.map { it.name }), project, machine, entry.refusal ?: say(R.string.home_unsent_waiting), failed = entry.refusal != null)
        }
    // Use the same visible conversations as Home, including hidden tags and moved copies.
    val replies = if (world.drafts.replies.isEmpty()) emptyList() else listed.mapNotNull { thread ->
        val key = Drafts.thread(thread.environmentId, thread.id)
        val text = world.drafts.replies[key] ?: return@mapNotNull null
        val machine = machines[thread.environmentId]?.takeIf { it.mayReadChats && it.connection.mayKeep(thread.id) } ?: return@mapNotNull null
        UnsentRow("reply:${thread.key}", true, text, thread.shell.title, machine.label, say(R.string.home_unsent_reply),
            resume = ResumeDraft.Reply(machine.saved.pairing, thread.id))
    }
    val edits = world.drafts.edits.mapNotNull { edit ->
        val machine = machines.values.find { it.saved.pairing == edit.pairing } ?: return@mapNotNull null
        val projectId = (edit as? LocalIssue)?.address?.scope?.projectId.orEmpty()
        if (!inScope(machine.id, projectId)) return@mapNotNull null
        // Pairing keys and workflow source stay out of list keys, saved state and search text.
        val id = "${machine.id.length}:${machine.id}:${edit.draftId}"
        when (edit) {
            is LocalIssue -> {
                val issue = edit.draft
                val repository = edit.address.scope.scope
                val title = firstLine(issue.title) ?: firstLine(issue.body) ?: repository
                UnsentRow("issue:$id", true, title, repository, machine.label,
                    say(if (issue.unconfirmed) R.string.home_unsent_check else R.string.home_unsent_issue),
                    failed = issue.unconfirmed, resume = ResumeDraft.Issue(edit.address))
            }
            is ScheduledDraft -> UnsentRow("schedule:$id", true, firstLine(edit.title) ?: firstLine(edit.prompt) ?: say(R.string.home_unsent_draft),
                "", machine.label, say(R.string.home_unsent_schedule), resume = ResumeDraft.Schedule(edit.pairing, edit.commandId))
            is WorkflowDraft -> UnsentRow("workflow:$id", true, firstLine(edit.edit.name) ?: edit.edit.original?.name ?: say(R.string.home_unsent_draft),
                "", machine.label, say(R.string.home_unsent_workflow), resume = ResumeDraft.Workflow(edit.pairing, edit.draftId))
        }
    }
    return drafts + waiting + replies + edits
}

/** Machines that are often off do not count as trouble while another one is there. */
private fun reported(machines: List<Machine>, oftenAway: Set<String>): List<Machine> {
    val on = machines.filter { !it.off }
    fun expected(machine: Machine) = machine.id in oftenAway && (machine.connecting || machine.retrying)
    val others = on.any { !expected(it) && (it.online || it.connecting || it.retrying) }
    return if (others) on.filter { !expected(it) } else on
}

private val Link.problem: LinkProblem? get() = (this as? Link.Blocked)?.problem ?: (this as? Link.Retrying)?.problem

/** What is true while no computer has told its threads. Null while it is still too early to tell. */
private fun trouble(world: World, machines: List<Machine>, reach: OutOfReach.View): String? {
    val on = machines.filter { !it.off }
    if (on.isEmpty()) return say(if (machines.isEmpty()) R.string.home_headline_no_computer else R.string.home_headline_not_connected)
    if (!world.online) return say(R.string.home_headline_offline)
    val one = on.singleOrNull()
    return when {
        one?.link?.problem?.approvalCode != null -> say(R.string.home_headline_waiting, one.label)
        on.any { it.id !in reach.found && it.link !is Link.Blocked } -> null
        one != null -> say(R.string.home_headline_unreachable, one.label)
        else -> say(R.string.home_headline_unreachable_all)
    }
}

/** [told] says that the headline already tells of the trouble, so this only adds to it. */
private fun notice(world: World, machines: List<Machine>, oftenAway: Set<String>, reach: OutOfReach.View, loaded: Boolean, told: Boolean): LinkNotice? {
    if (machines.all { it.off }) return null
    if (!world.online) return if (told) null else LinkNotice(say(R.string.home_notice_offline), LinkNotice.Kind.Offline)
    val watched = reported(machines, oftenAway)
    // Someone has to compare this code on the computer, so it shows even while others are connected.
    watched.find { it.link.problem?.approvalCode != null }?.let { machine ->
        return LinkNotice(say(R.string.home_notice_approve, machine.label, machine.link.problem?.approvalCode.orEmpty()), LinkNotice.Kind.NeedsYou, machine.id)
    }
    // A line that comes and goes with every reconnect pushes the list twice. Rows of a computer that catches up are dimmed.
    if (machines.any { it.here }) return null
    val trying = watched.filter { it.connecting || it.retrying }
    // "Connecting" stands above and says it all.
    if (!loaded && !told) return null
    trying.singleOrNull()?.let { machine ->
        val problem = reach.found[machine.id]
        val plain = problem == null || problem.trouble == LinkTrouble.Network || problem.trouble == LinkTrouble.Timeout
        val text = if (told && plain) say(R.string.home_notice_trying) else problem?.message ?: say(R.string.home_notice_reconnecting, machine.label)
        return LinkNotice(text, LinkNotice.Kind.Trying, machine.id)
    }
    if (trying.size > 1) return LinkNotice(if (told) say(R.string.home_notice_trying) else sayCount(R.plurals.home_notice_reconnecting_many, trying.size), LinkNotice.Kind.Trying)
    val blocked = watched.find { it.link is Link.Blocked } ?: return LinkNotice(say(R.string.home_notice_not_connected), LinkNotice.Kind.Offline)
    return LinkNotice((blocked.link as Link.Blocked).reason, LinkNotice.Kind.Offline, blocked.id)
}

/** The computer whose account has the least left, while nothing is wrong with a connection. */
private fun limitNotice(machines: List<Machine>, now: Long): LinkNotice? =
    machines.filter { it.online }.mapNotNull { it.tightLimit }.filter { it.resetsAt == null || it.resetsAt > now }.maxByOrNull { it.used }
        ?.let { limitNotice(it.account, it.used) }

private fun limitNotice(account: String, used: Int) = LinkNotice(say(R.string.home_limit_near, account, sayPercent(used)), LinkNotice.Kind.Limit)

/** The projects used last in which a thread can be started now. */
private fun startPlaces(scopes: List<ProjectScope>, machines: Map<String, Machine>): List<StartPlace> = scopes
    .mapNotNull { scope -> (listOf(scope.lead) + scope.members).find { !it.project.isScratch && it.project.archivedAt == null && machines[it.environmentId]?.let { one -> one.online && one.mayOperate } == true } }
    .take(3).map { StartPlace(it.environmentId, it.project.id, it.project.title, ProjectMark.of(it.environmentId, it.project)) }

private fun emptyHome(world: World, machines: List<Machine>, project: ProjectScope?, machine: Machine?, unreachable: Boolean): EmptyHome {
    val loaded = machines.any { it.shell.sequence >= 0 }
    val one = machines.filter { !it.off }.singleOrNull()
    // Only offered where one can be started now.
    val start = EmptyHome.Action.Thread.takeIf { machines.any { it.online && it.mayOperate && (machine == null || it.id == machine.id) } }
    return when {
        !world.known -> EmptyHome("", "", loading = true)
        // The headline has said already that nothing is connected.
        machines.isEmpty() -> EmptyHome("", say(R.string.home_empty_no_computer), EmptyHome.Action.Computer)
        machines.all { it.off } && (!loaded || unreachable) -> EmptyHome(say(R.string.home_empty_off_title), say(R.string.home_empty_off), EmptyHome.Action.Computers)
        unreachable && one != null -> EmptyHome(
            one.label, say(R.string.home_empty_unreachable, one.label),
            // Until somebody lets the phone in over there, another attempt changes nothing.
            if (one.link.problem?.approvalCode != null) EmptyHome.Action.Computers else EmptyHome.Action.Reconnect, environmentId = one.id,
        )
        unreachable -> EmptyHome(say(R.string.home_empty_unreachable_title), say(R.string.home_empty_unreachable_all), EmptyHome.Action.Reconnect)
        !loaded -> EmptyHome("", "", loading = true)
        project != null -> EmptyHome(say(R.string.home_empty_project_title, project.title), say(R.string.home_empty_project), start)
        machine != null -> EmptyHome(say(R.string.home_empty_computer_title, machine.label), say(R.string.home_empty_computer), start)
        machines.none { it.shell.projects.isNotEmpty() } -> EmptyHome(say(R.string.home_empty_no_project_title), say(R.string.home_empty_no_project), EmptyHome.Action.Project)
        else -> EmptyHome(say(R.string.home_empty_title), say(R.string.home_empty), start)
    }
}

private fun pressure(machines: List<Machine>, hidden: List<HiddenPressure>, now: Long): List<PressureNote> = machines.filter { it.online }.mapNotNull { machine ->
    val pressure = machine.pressure ?: return@mapNotNull null
    val kinds = shownPressure(hidden, machine.id, pressure, now).ifEmpty { return@mapNotNull null }
    val agents = pressure.strainedAgents(machine.shell).map { agent ->
        val thread = agent.threadId?.let { machine.shell.threads[it] }
        PressureNote.Agent(
            agent.name, agent.usage, agent.threadId,
            runId = thread?.latestRunId?.takeIf { thread.status != "queued" },
            movable = thread != null && machine.mayMove && thread.status !in setOf("preparing", "starting", "running", "queued"),
            stoppable = agent.threadId != null && machine.mayOperate && machine.can("threadForceStop", assumed = false),
        )
    }
    PressureNote(machine.id, machine.label, pressure, kinds, agents)
}

internal fun Shell.olderKey(before: Long): String = threads.values.filter { it.isOlderSettled(before) }.map { it.id }.sorted().joinToString()
