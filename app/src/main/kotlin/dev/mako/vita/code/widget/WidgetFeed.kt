package dev.mako.vita.code.widget

import android.content.Context
import android.os.Build
import android.util.AtomicFile
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import androidx.glance.appwidget.updateAll
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.connect.phaseOf
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.keep
import dev.mako.vita.code.data.keptBytes
import dev.mako.vita.code.settings.UsageBrief
import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.settings.limitSources
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.watch.Overview
import dev.mako.vita.code.watch.Watch
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.replyEnd
import dev.mako.vita.protocol.withoutFolders
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Feeds the home-screen widgets, and does next to nothing while none is placed. */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class WidgetFeed(private val app: Context, private val graph: Graph, private val watch: Watch, private val scope: CoroutineScope) {
    private val prefs = graph.prefs
    private val file = AtomicFile(File(app.filesDir, "usage-widget.json"))
    private val keeping = Mutex()
    internal val stills = Stills()

    /** Which widgets are placed. Asked at the start, and told by them since. */
    private val agentsThere = MutableStateFlow(false)
    private val usageThere = MutableStateFlow(false)

    fun seen(agents: Boolean? = null, usage: Boolean? = null) {
        agents?.let { agentsThere.value = it }
        usage?.let { usageThere.value = it }
    }

    // The agents

    /** Says that an agent has said something new. Its words alone are looked at once a minute at most. */
    private val spoken = MutableStateFlow(0)

    private val tiles: Flow<Unit> = combine(prefs.flow(TilePrefs.show), prefs.flow(TilePrefs.pictures), prefs.flow(TilePrefs.choices)) { _, _, _ -> }

    /** What the agents widget shows, and how it looks. */
    internal val agents: Flow<Pair<AgentsNow, WidgetLook>> = combine(watch.overview, graph.environments.connections.filterNotNull(), WidgetLook.settings(prefs), spoken, tiles) { overview, computers, _, _, _ ->
        val look = WidgetLook.of(app, prefs)
        (if (computers.isEmpty()) AgentsNow.Nobody else overview.now(look)) to look
    }.flowOn(Dispatchers.Default)

    private suspend fun Overview.now(look: WidgetLook): AgentsNow {
        val card = card
        return if (!heard) AgentsNow.Away else if (card != null) AgentsNow.Busy(card, card.rows.map { it.line(look) }, lately().map { it.line(look) }) else AgentsNow.Quiet(lately().map { it.line(look) })
    }

    private suspend fun ActivityRow.line(look: WidgetLook) = AgentLine(this, thread()?.said(), graph.widgetSign(app, environmentId, threadId, look))

    private fun ActivityRow.thread(): ThreadShell? = graph.environments.find(environmentId)?.shell?.value?.threads?.get(threadId)

    /** The end of what the agent said last, if that belongs to what it does now. */
    private fun ThreadShell.said(): String? = latestVisibleMessage?.takeIf { it.role == "assistant" && it.updatedAt >= (activityRunStartedAt ?: 0) }?.let { withoutFolders(replyEnd(it.text)).ifBlank { null } }

    /** What was done within a day, the latest first, for where those who work leave room. */
    private fun lately(): List<ActivityRow> {
        val since = System.currentTimeMillis() - 86_400_000L
        return graph.environments.connections.value.orEmpty().flatMap { connection ->
            val shell = connection.shell.value
            shell.threads.values.mapNotNull { thread ->
                val at = thread.latestRunCompletedAt?.takeIf { it > since && thread.lineage.listed && thread.archivedAt == null && thread.deletedAt == null } ?: return@mapNotNull null
                val phase = phaseOf(thread)?.takeIf { it == Phase.Completed || it == Phase.Failed } ?: return@mapNotNull null
                ActivityRow(connection.id, thread.id, thread.title, shell.projects[thread.projectId]?.title.orEmpty(), phase, at)
            }
        }.sortedByDescending { it.since }.take(MostLately)
    }

    /** What everybody on the card has said, to see whether there is something new. */
    private fun words(): List<String?> = watch.overview.value.card?.rows.orEmpty().map { it.thread()?.latestVisibleMessage?.id }

    // The usage

    private val brief = MutableStateFlow<UsageBrief?>(null)
    private val judged = MutableStateFlow(System.currentTimeMillis())

    /** What the usage widget shows. */
    internal val usage: Flow<UsageShown> = combine(brief, judged, WidgetLook.settings(prefs)) { brief, now, _ -> UsageShown(brief, now, WidgetLook.of(app, prefs)) }

    private suspend fun load() {
        if (brief.value != null) return
        val saved = withContext(Dispatchers.IO) { runCatching { WireJson.decodeFromString(UsageBrief.serializer(), String(file.keptBytes())) }.getOrNull() }?.takeIf { it.accounts.isNotEmpty() || it.silent.isNotEmpty() } ?: return
        brief.compareAndSet(null, saved)
    }

    /** Before the widget is drawn. One that was just placed may find computers that have long said what they know. */
    internal suspend fun prepare() {
        load()
        judged.value = System.currentTimeMillis()
        withTimeoutOrNull(1_000) { graph.environments.limitSources().first() }?.let { keep(it) }
        // A restart of the phone forgets the alarm, and has every widget drawn again.
        schedule()
    }

    suspend fun expire() {
        load()
        judged.value = System.currentTimeMillis()
        UsageWidget().updateAll(app)
        schedule()
    }

    /** Remembers what [sources] say. False when nobody has said anything, or only what was known. */
    private suspend fun keep(sources: List<LimitSource>): Boolean = keeping.withLock {
        // Before a computer has answered there is nothing new to say, and the last numbers may still be good.
        if (sources.none { it.facts != null }) return false
        load()
        val now = System.currentTimeMillis()
        val next = withContext(Dispatchers.Default) { UsageBrief.of(graph, sources, now).with(brief.value, sources.filter { it.facts == null }.mapTo(HashSet()) { it.environmentId }) }
        if (next == brief.value) return false
        judged.value = now
        brief.value = next
        withContext(Dispatchers.IO) { file.keep(WireJson.encodeToString(UsageBrief.serializer(), next).toByteArray()) }
        schedule()
        true
    }

    /** The next time that something in the widget stops being true: a limit is given back, or the numbers get old. */
    private fun schedule() {
        val known = brief.value ?: return
        val now = System.currentTimeMillis()
        listOfNotNull(known.nextChange(now), (known.readAt + StaleMs).takeIf { it > now }).minOrNull()?.let { WidgetExpiry.at(app, it) }
    }

    fun start() {
        scope.launch(Dispatchers.IO) {
            seen(agents = app.placed<AgentsWidgetReceiver>(), usage = app.placed<UsageWidgetReceiver>())
        }
        scope.launch {
            agentsThere.collectLatest { placed ->
                if (placed) watch.overview.drop(1).debounce(1_000).collect { AgentsWidget().updateAll(app) }
            }
        }
        scope.launch {
            agentsThere.collectLatest { placed ->
                if (placed) shells().map { words() }.distinctUntilChanged().drop(1).conflate().collect {
                    spoken.value++
                    AgentsWidget().updateAll(app)
                    delay(WordsMs)
                }
            }
        }
        scope.launch {
            // Another language, theme, wave or tile.
            combine(agentsThere, usageThere) { agents, usage -> agents || usage }.distinctUntilChanged().collectLatest { placed ->
                if (placed) merge(Language.locales.drop(1), WidgetLook.settings(prefs).drop(1), tiles.drop(1)).debounce(700).collect {
                    if (agentsThere.value) AgentsWidget().updateAll(app)
                    if (usageThere.value) UsageWidget().updateAll(app)
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 35) scope.launch {
            // Where a finger still looks for the right color, nobody looks at the examples of the launcher.
            combine(Language.locales, WidgetLook.settings(prefs)) { _, settings -> settings }.debounce(ExamplesMs).collect { runCatching { showExamples(app, prefs, it) } }
        }
        scope.launch {
            // The page of the app learns more about the pace of a limit, and the widget says the same as the page.
            usageThere.collectLatest { placed ->
                if (placed) graph.environments.limitSources().debounce(2_000).collectLatest sources@{ sources ->
                    if (sources.none { it.facts != null }) return@sources
                    combine(UsageStore.of(graph).answers, graph.limits.all) { _, _ -> }.conflate().collect {
                        if (keep(sources)) UsageWidget().updateAll(app)
                        delay(2_000)
                    }
                }
            }
        }
    }

    /** Emits whenever a list of threads changes. */
    private fun shells(): Flow<Unit> = graph.environments.connections.filterNotNull().flatMapLatest { all -> if (all.isEmpty()) flowOf(Unit) else combine(all.map { it.shell }) { } }

    /** Asks for new numbers while the app is in front. Together with the usage page every computer is asked every five minutes at most. */
    suspend fun refreshWhileInFront() {
        usageThere.collectLatest { placed ->
            if (!placed) return@collectLatest
            while (true) {
                val online = graph.environments.connections.value.orEmpty().filter { it.link.value == Link.Online }
                if (online.isNotEmpty()) UsageStore.of(graph).checkLimits(online, byHand = false)
                delay(60_000)
            }
        }
    }

    private companion object {
        const val WordsMs = 60_000L
        const val ExamplesMs = 15_000L
        const val MostLately = 20
    }
}

private inline fun <reified T> Context.placed(): Boolean =
    AppWidgetManager.getInstance(this).getAppWidgetIds(ComponentName(this, T::class.java)).isNotEmpty()
