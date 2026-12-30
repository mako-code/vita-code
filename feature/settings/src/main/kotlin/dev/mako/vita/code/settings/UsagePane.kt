package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import dev.mako.vita.code.data.MachineTurns
import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.data.dollars
import dev.mako.vita.code.data.tokens
import dev.mako.vita.code.data.asks
import dev.mako.vita.code.data.ask
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import android.content.res.Resources
import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.HeadRoom
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WithoutHero
import dev.mako.vita.code.ui.aboveDock
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.motion.prepareFirstRows
import dev.mako.vita.code.ui.name
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.UsageAccount
import dev.mako.vita.protocol.UsageSpan
import dev.mako.vita.protocol.UsageStretch
import dev.mako.vita.protocol.changeOf
import dev.mako.vita.protocol.usageBook
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the page is opened for. */
enum class UsageView { Limits, Cost, Tokens }

internal val ChosenSpan = pref("usageSpan", UsageSpan.Week)
internal val ChosenMeasure = pref("usageMeasure", UsageMeasure.Tokens)

/** What the page of usage and the one with more numbers both read. */
internal class UsageRead(
    val state: ScopeState, val machines: List<Machine>, val sources: List<LimitSource>, val limits: LimitScene?, val account: UsageAccount?, val use: UseScene?,
    val answers: Map<Pair<String, UsageAsk>, MachineUsage>, val turns: Map<String, MachineTurns>, val names: Map<String, String>, val failed: Set<String>,
    val now: Long, val span: UsageSpan, val measure: UsageMeasure, val showUsed: Boolean, val refreshing: Boolean, val refresh: () -> Unit,
    val retrying: Set<String>, val retry: (Machine) -> Unit,
) {
    val ready = machines.filter { it.ready }
    val readable = ready.filter { it.may(Scope.DiagnosticsRead) }

    /** No computer could say what was used. */
    val unread = readable.isNotEmpty() && readable.all { answers[it.id to UsageAsk.Recent]?.failed == true }

    /** Whether any computer has ever said what was used. */
    val anything = answers.any { (key, answer) -> answer.summary != null && machines.any { it.id == key.first } }
    private val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()

    /** Computers that were asked about today and have told of another day or of none. */
    private val behind = if (span == UsageSpan.Today) machines.filter { machine -> answers[machine.id to UsageAsk.Today]?.let { it.day != today } == true } else emptyList()

    /** Of these, those that will not tell of today for now either. One that has just connected has yet to say what this phone may read. */
    val missed = behind.filter { if (it in readable) answers[it.id to UsageAsk.Today]?.failed == true else if (it.ready) it.granted != null else !it.pending }
    val waits = waits(readable, answers, span) || behind.size > missed.size

    /** Connected computers whose last read failed while older numbers of theirs are still shown. */
    val outdated = ready.filter { machine ->
        val limitsShown = limits?.limits.orEmpty().any { one -> one.account.limits?.environments.orEmpty().any { it.environmentId == machine.id } }
        machine.id in failed && limitsShown || setOf(UsageAsk.Recent, span.ask).any { ask -> answers[machine.id to ask]?.let { it.failed && it.summary != null } == true }
    }

    /** Computers the page does without. A single one needs no list: then the sentence itself is about it. */
    val missing: List<Unheard> = if (machines.size < 2) emptyList()
        else unheard(machines, failed + readable.filter { machine -> setOf(UsageAsk.Recent, span.ask).any { answers[machine.id to it]?.failed == true } }.map { it.id } + outdated.map { it.id })
}

@Composable
internal fun rememberUsage(): UsageRead {
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val scope = remember(graph) { SettingsScope.of(graph) }
    val state by scope.observe()
    val store = remember(graph) { UsageStore.of(graph) }
    val answers by store.answers.collectAsStateWithLifecycle()
    val turns by store.turns.collectAsStateWithLifecycle()
    val failed by store.limitsFailed.collectAsStateWithLifecycle()
    val computers by store.computers.collectAsStateWithLifecycle()
    val seen by graph.limits.all.collectAsStateWithLifecycle()
    val showUsed by prefs.state(DevicePrefs.showUsageConsumed)
    val span by prefs.state(ChosenSpan)
    val measure by prefs.state(ChosenMeasure)
    val work = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var refreshing by remember { mutableStateOf(false) }
    var retrying by remember { mutableStateOf(emptySet<String>()) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val machines = remember(state.machines, computers) { state.machines.filter { computers == null || it.id in computers.orEmpty() } }
    val ready = machines.filter { it.ready }
    val readable = ready.filter { it.may(Scope.DiagnosticsRead) }
    val shown = LocalTabShown.current

    // A place that was left stays built for a while, and then nobody looks at the time.
    LaunchedEffect(lifecycle, shown) {
        if (shown) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000 - now % 60_000)
            }
        }
    }
    LaunchedEffect(ready.map { it.id }, lifecycle, shown) {
        if (shown) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                store.checkLimits(ready.map { it.connection }, byHand = false)
                delay(60_000)
            }
        }
    }
    // Every few minutes, and at once in a new day.
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    LaunchedEffect(readable.map { it.id }, span, now / 300_000, today, zone, shown) {
        if (shown) readable.forEach { machine -> launch { for (ask in span.asks) store.load(machine.connection, ask) } }
    }
    LaunchedEffect(ready.map { it.id }, span, now / 300_000, today, shown) {
        if (shown) ready.forEach { machine -> launch { store.loadTurns(machine.connection, since(span, today, zone)) } }
    }

    val sources = remember(machines) { machines.map { LimitSource(it.id, it.label, it.config?.limits) } }
    val names = remember(machines) { modelNames(machines) }
    val limits by produceState<LimitScene?>(null, sources, answers, seen, now / 60_000, zone) {
        value = withContext(Dispatchers.Default) {
            limitScene(sources, usageBook(reports(machines, answers, UsageAsk.Recent, UsageAsk.Ever)), hoursOf(machines.associate { it.id to it.label }, answers), zone, System.currentTimeMillis(), graph.limits::of)
        }
    }
    // Every thread that is read counts on, and only the threads themselves change what is drawn.
    val threads = remember(turns) { turns.mapValues { it.value.threads } }
    val use by produceState<UseScene?>(null, limits, answers, threads, span, measure, state.groups, now / 60_000) {
        val known = limits ?: return@produceState
        value = withContext(Dispatchers.Default) {
            fun book(vararg asks: UsageAsk) = usageBook(reports(machines, answers, *asks))
            useScene(
                span, known.accounts.singleOrNull(), measure, known.accounts, if (span.far) book(UsageAsk.Ever, UsageAsk.Recent) else known.book, book(UsageAsk.Today), book(UsageAsk.Yesterday),
                turns.filterKeys { id -> machines.any { it.id == id } }, state.groups, Instant.ofEpochMilli(System.currentTimeMillis()), zone, sessionBook(machines, answers, span),
            )
        }
    }

    fun refresh() {
        if (refreshing) return
        refreshing = true
        work.launch {
            try {
                machines.filterNot { it.ready || it.pending }.forEach { it.connection.wake() }
                val limitsAgain = launch { store.checkLimits(ready.map { it.connection }, byHand = true) }
                readable.map { machine -> launch { for (ask in span.asks - UsageAsk.Yesterday) store.load(machine.connection, ask, force = true) } }.forEach { it.join() }
                ready.map { machine -> launch { store.loadTurns(machine.connection, since(span, today, zone), force = true) } }.forEach { it.join() }
                limitsAgain.join()
            } finally {
                refreshing = false
            }
        }
    }
    /** The same for one computer. The others keep what they have said. */
    fun retry(machine: Machine) {
        if (refreshing || machine.id in retrying) return
        if (!machine.ready) return machine.connection.wake()
        retrying = retrying + machine.id
        work.launch {
            try {
                val limitsAgain = launch { store.checkLimits(listOf(machine.connection), byHand = true) }
                if (machine.may(Scope.DiagnosticsRead)) for (ask in span.asks - UsageAsk.Yesterday) store.load(machine.connection, ask, force = true)
                store.loadTurns(machine.connection, since(span, today, zone), force = true)
                limitsAgain.join()
            } finally {
                retrying = retrying - machine.id
            }
        }
    }
    return UsageRead(
        state, machines, sources, limits, limits?.accounts?.singleOrNull(), use, answers, turns.filterKeys { id -> machines.any { it.id == id } }, names, failed, now, span, measure, showUsed, refreshing, { refresh() }, retrying, { retry(it) },
    )
}

@Composable
fun UsagePane() {
    val list = rememberLazyListState()
    WithoutHero(list)
    UsageContent(dockPadding(4.dp), UsageView.Limits, list, covered = LocalHomeFrame.current.covered)
}

/**
 * First whether a limit is near: the account that ends first as a curve, and in one sentence what that means. Then how
 * much was used, when, and on what.
 */
@Composable
internal fun UsageContent(padding: PaddingValues, first: UsageView, list: LazyListState = rememberLazyListState(), covered: Boolean = !LocalOnTop.current) {
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val read = rememberUsage()
    val navigator = LocalNavigator.current
    val aim = LocalAim.current?.takeIf { it.spot == Spot.ShowUsed }
    // The search of the settings leads to a row that stands in the filter. A sheet lies outside of the page, so it is told.
    fun filter() = navigator.sheet { CompositionLocalProvider(LocalAim provides aim) { UsageFilter() } }
    LaunchedEffect(aim) {
        if (aim == null || aim.found) return@LaunchedEffect
        // Once is enough, also when the page is built anew.
        aim.found = true
        filter()
    }

    val accounts = read.limits?.limits.orEmpty()
    val front = read.account?.let { mine -> accounts.find { it.account.key == mine.key } } ?: if (read.account == null) accounts.firstOrNull() else null
    val limit = front?.tightest

    LaunchedEffect(first) { if (first != UsageView.Limits) prefs[ChosenMeasure] = if (first == UsageView.Cost) UsageMeasure.Worth else UsageMeasure.Tokens }
    PullRefresh(read.refreshing, stringResource(R.string.settings_refresh), read.refresh, Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= 700.dp && (accounts.isNotEmpty() || read.anything)
            val asked = remember(front?.account?.key, limit?.key) { Asked() }
            // Where the number and its period end within their part of the page.
            val headEnd = remember { mutableFloatStateOf(Float.MAX_VALUE) }
            val pinned by remember(list) {
                derivedStateOf { list.layoutInfo.visibleItemsInfo.find { it.key == "used" || it.key == "columns" }?.let { it.offset + headEnd.floatValue < 0 && it.offset + it.size > headEnd.floatValue } == true }
            }
            // An old link asks for what was used. The page goes there once it has something to show. In two columns that is beside the limits.
            if (first != UsageView.Limits && read.use != null) LaunchedEffect(Unit) {
                val used = if (wide) 1 else 2
                framesUntil { list.layoutInfo.totalItemsCount.takeIf { it > used } }
                list.requestScrollToItem(used)
            }
            LazyColumn(Modifier.fillMaxSize().aboveDock(list, padding).prepareFirstRows(), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
                item(key = "head", contentType = "head") {
                    Head(read, accounts, front, limit, asked, { filter() })
                }
                if (wide) item(key = "columns", contentType = "columns") {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Limits(read, accounts, limit)
                            if (read.anything) MoreRow(read)
                        }
                        Column(Modifier.weight(1f)) { Used(read) { headEnd.floatValue = it } }
                    }
                } else {
                    item(key = "limits", contentType = "limits") { Column { Limits(read, accounts, limit) } }
                    item(key = "used", contentType = "used") {
                        Column {
                            Used(read) { headEnd.floatValue = it }
                            if (read.anything) MoreRow(read)
                        }
                    }
                }
                if (read.machines.isNotEmpty()) item(key = "recap", contentType = "section") {
                    // The preceding usage charts and cards can end in either column.
                    Section(modifier = Modifier.animateItem().padding(top = 12.dp)) {
                        LinkRow(stringResource(dev.mako.vita.code.core.R.string.core_year_review)) {
                            navigator.open(Route.Settings(SettingsPages.Year))
                        }
                    }
                }
            }
            AnimatedVisibility(pinned && read.use != null, Modifier.align(Alignment.TopCenter).padding(top = padding.calculateTopPadding()), fadeIn(Springs.settle()), fadeOut(Springs.settle())) {
                // Large type may need two lines for the two words.
                FlowRow(Modifier.fillMaxWidth().background(Vita.colors.ground).padding(horizontal = 24.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    UsageUnit(read.measure) { prefs[ChosenMeasure] = it }
                    UsagePeriod(read.span)
                }
            }
        }
    }
}

/** The curve of the account the sentence is about, the sentence, and the filter. */
@Composable
private fun Head(read: UsageRead, accounts: List<AccountLimits>, front: AccountLimits?, limit: UsageLimit?, asked: Asked, onFilter: () -> Unit) {
    val resources = LocalResources.current
    val now = read.now
    val story = limit?.story?.takeIf { it.drawn }
    if (front != null && story != null) UsageCurve(
        story, now, read.showUsed, asked, stringResource(R.string.settings_limit_chart, "${front.account.name}, ${limit.window.name(resources)}"),
        listOfNotNull(leftOf(limit.left, read.showUsed, resources), limit.then(now, resources)).joinToString(". "), { value -> headOf(value, read.showUsed, resources).let { "${it.title}, ${it.line}" } },
    ) else Spacer(Modifier.height(if (front == null) 24.dp else HeadRoom / 2))
    val away = front?.account?.limits?.environments.orEmpty().let { on -> on.isNotEmpty() && on.all { at -> read.machines.find { it.id == at.environmentId }?.link != Link.Online } }
    val value = asked.at?.let { story?.at(it) }
    val said = when {
        value != null -> headOf(value, read.showUsed, resources)
        front == null || limit == null -> headOfNothing(read, resources)
        else -> headOfAll(accounts, read.showUsed, now, resources)
    }.let { head -> if (value == null && away) head.copy(line = read.oldness(resources) ?: head.line) else head }
        .let { head -> if (value == null && limit != null) head.coveredBy(read.machines.size - read.missing.size, read.machines.size, resources) else head }
    // While a finger asks, the page below stays where it is, also when the answer is shorter.
    var high by remember { mutableIntStateOf(0) }
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 10.dp)) {
        Column(Modifier.weight(1f).padding(top = 4.dp).animateContentSize(Springs.spatial()).layout { measurable, constraints ->
            val placed = measurable.measure(constraints)
            if (value == null) high = placed.height
            layout(placed.width, maxOf(placed.height, if (value == null) 0 else high)) { placed.place(0, 0) }
        }) {
            Text(said.title, Vita.type.headline, Modifier.fillMaxWidth().placeHeadline().semantics { heading(); liveRegion = LiveRegionMode.Polite })
            if (said.line.isNotEmpty()) Text(said.line, Vita.type.value, Modifier.padding(top = 8.dp), color = Vita.colors.muted)
        }
        val filtered = read.machines.size < read.state.machines.size
        IconButton(Icons.Filter, stringResource(if (filtered) R.string.settings_usage_filter_on else R.string.settings_usage_filter), tint = if (filtered) Vita.colors.iris else Vita.colors.muted, onClick = onFilter)
    }
    // With several computers each of them has a row of its own below, with a new try beside it.
    if (read.outdated.isNotEmpty()) Note(stringResource(R.string.settings_limits_stale, listed(read.outdated.map { it.label })), Modifier.semantics { liveRegion = LiveRegionMode.Polite })
}

/** From when the numbers of computers are that are away, or null when none is. */
internal fun UsageRead.oldness(resources: Resources): String? = machines.filter { it.link != Link.Online && !it.pending }.firstNotNullOfOrNull { away ->
    val answer = answers[away.id to UsageAsk.Recent]
    (answer?.summary?.at ?: answer?.readAt?.takeIf { it > 0 })?.let { resources.getString(R.string.usage_away_since, away.label, since(it, now)) }
}

/** The sentence when no limit is known. */
private fun headOfNothing(read: UsageRead, resources: Resources): UsageHead {
    val ready = read.ready
    val denied = ready.isNotEmpty() && ready.all { it.granted != null && !it.may(Scope.DiagnosticsRead) }
    val account = read.account
    fun say(title: Int, line: Int? = null) = UsageHead(resources.getString(title), line?.let(resources::getString).orEmpty())
    return when {
        read.limits == null || ready.isEmpty() && read.machines.any { it.pending } -> say(R.string.settings_link_connecting)
        read.machines.isEmpty() && read.state.machines.isNotEmpty() -> say(R.string.settings_scope_no_machine_title)
        ready.isEmpty() -> UsageHead(resources.getString(R.string.settings_usage_offline), read.oldness(resources).orEmpty())
        denied && !read.anything -> say(R.string.settings_usage_denied_title, R.string.settings_usage_denied)
        account != null && read.anything -> UsageHead(account.name, resources.getString(R.string.settings_limits_silent, account.name))
        // Not having read them is another thing than none.
        !read.anything && read.unread && ready.all { it.id in read.failed } -> say(R.string.settings_usage_failed)
        else -> say(R.string.settings_limits_none_title, R.string.settings_limits_none)
    }
}

@Composable
private fun Limits(read: UsageRead, accounts: List<AccountLimits>, limit: UsageLimit?) {
    if (accounts.isNotEmpty()) AccountsCard(accounts, limit, read.showUsed, read.now)
    // When nothing at all could be read one button asks all of them again.
    if (!read.unread && read.ready.isNotEmpty()) MissingComputers(read.missing, read.retrying, read.retry)
    UsageLinks(read.sources)
}

/** Recovery is a separate action. The figures themselves never respond to a tap. */
@Composable
internal fun UsageRecovery(read: UsageRead) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val edge = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 18.dp)
    when {
        read.limits == null -> return
        read.state.machines.isEmpty() -> Button(stringResource(R.string.settings_add_machine), edge, Tone.Quiet) { navigator.open(Route.Pair()) }
        read.machines.isEmpty() -> Button(stringResource(R.string.settings_usage_all_machines), edge, Tone.Quiet) { UsageStore.of(graph).computers.value = null }
        read.unread || read.ready.isEmpty() && read.machines.none { it.pending } -> Button(
            stringResource(if (read.refreshing) R.string.settings_usage_reading else R.string.settings_pair_retry),
            edge, Tone.Quiet, enabled = !read.refreshing, onClick = read.refresh,
        )
    }
}

/** How much was used, when, and on what. */
@Composable
private fun Used(read: UsageRead, onHead: (Float) -> Unit) {
    val requests = read.readable.flatMap { machine -> machine.openUsageRequests(read.answers[machine.id to UsageAsk.Recent]?.summary).map { machine to it } }
    if (requests.isNotEmpty()) Column(Modifier.padding(top = 18.dp)) { UsageAccessCard(requests, read.refresh) }
    val scene = read.use
    // Not having read it is another thing than nothing.
    if (!read.anything) {
        if (read.unread) Note(stringResource(R.string.settings_note_failed, listed(read.readable.map { it.label })), Modifier.padding(top = 18.dp))
        else if (read.readable.isNotEmpty()) Note(stringResource(R.string.settings_usage_reading), Modifier.padding(top = 18.dp))
        else if (read.ready.isNotEmpty() && read.limits?.limits?.isNotEmpty() == true) Note(stringResource(R.string.settings_usage_denied), Modifier.padding(top = 18.dp))
        UsageRecovery(read)
        return
    }
    if (scene == null) return
    val resources = LocalResources.current
    val stretch = scene.stretch
    val measure = read.measure
    var picked by remember(stretch.span, stretch.slots.size) { mutableStateOf<Int?>(null) }
    val at = picked?.takeIf { it in stretch.slots.indices }
    val spent = if (at == null) scene.totals.spent else scene.bars[at]
    val columns = remember(scene, measure, resources) {
        Columns(FloatArray(scene.bars.size) { scene.bars[it].of(measure).toFloat() }, stretch.names(), { amount(scene.bars[it].of(measure), measure) }) { "${stretch.name(it, resources)}, ${amountWords(scene.bars[it].of(measure), measure, resources)}" }
    }
    val line = when {
        at != null -> stretch.name(at, resources)
        scene.totals.records == 0L -> read.emptyPeriod(resources)
        else -> scene.sentence(measure, resources)
    }
    // The period goes below the number where the two have no room beside each other.
    FlowRow(Modifier.onPlaced { onHead(it.positionInParent().y + it.size.height) }.fillMaxWidth().padding(start = 24.dp, end = 24.dp, top = 24.dp), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
        val title = Vita.amount
        // Only the number rolls. Words that stand letter by letter fall apart.
        val number = amount(spent.of(measure), measure)
        val (before, after) = amountWords(spent.of(measure), measure, resources).let { said -> said.substringBefore(number).trim() to said.substringAfter(number).trim() }
        Row(Modifier.semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (before.isNotEmpty()) Text(before, title, Modifier.alignByBaseline(), maxLines = 1)
            Figures(number, title, Modifier.alignByBaseline(), align = Alignment.Start)
            if (after.isNotEmpty()) Text(after, title, Modifier.alignByBaseline(), maxLines = 1)
        }
        UsagePeriod(read.span)
    }
    Text(line, Vita.type.value, Modifier.padding(horizontal = 24.dp).padding(top = 4.dp).heightIn(min = 20.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted)
    if (scene.totals.records > 0) SlimColumns(columns, at, stringResource(if (measure == UsageMeasure.Worth) R.string.usage_chart_worth else R.string.usage_chart_tokens), Modifier.padding(horizontal = 24.dp).padding(top = 14.dp)) { picked = it }
    if (scene.totals.records > 0) UsedOn(read, scene, Modifier.padding(top = 16.dp))
}

/** A machine that is still reading or missed this period cannot confirm zero usage. */
internal fun UsageRead.emptyPeriod(resources: Resources): String = when {
    waits -> resources.getString(R.string.settings_usage_reading)
    missed.isNotEmpty() -> resources.getString(R.string.settings_note_failed, listed(missed.map { it.label }))
    else -> resources.getString(R.string.settings_usage_empty)
}

/** The period as a word. All of them are in the menu that grows out of it. */
@Composable
internal fun UsagePeriod(span: UsageSpan) {
    val prefs = LocalGraph.current.prefs
    val menus = LocalMenus.current
    val origin = rememberOrigin(14.dp, 0.dp)
    val words = UsageSpan.entries.map { it.words() }
    val head = stringResource(R.string.usage_period)
    UsageWord(words[span.ordinal], head, Modifier.menuOrigin(origin)) {
        menus.open(Menu(MenuHead(head), groups = listOf(UsageSpan.entries.map { one -> Act(words[one.ordinal], chosen = one == span) { prefs[ChosenSpan] = one } })), origin)
    }
}

/** A chosen word whose menu grows out of it. */
@Composable
internal fun UsageWord(word: String, head: String, modifier: Modifier, onOpen: () -> Unit) = Row(
    modifier.touchRow(inset = 0.dp, label = head, onClick = onOpen).heightIn(min = 48.dp).padding(start = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    Text(word, Vita.type.value.copy(fontWeight = FontWeight(500)), maxLines = 1)
    Icon(Icons.Chevron, size = 16.dp)
}

@Composable
internal fun UsageSpan.words(): String = when (this) {
    UsageSpan.Today -> stringResource(R.string.usage_today)
    UsageSpan.All -> stringResource(R.string.usage_ever)
    else -> measured(MeasureFormat.FormatWidth.WIDE, listOf(MeasureUnit.DAY to days!!.toLong()))
}

/** The account the page is about, or null for all of them. The only one there is needs no choosing. */
/** From when on turns are needed. Further back no computer keeps what they are compared with. */
private fun since(span: UsageSpan, today: LocalDate, zone: ZoneId): Long = today.minusDays((span.days ?: UsageStore.TurnDays) - 1L).atStartOfDay(zone).toInstant().toEpochMilli()

private fun waits(machines: List<Machine>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, span: UsageSpan): Boolean {
    return machines.any { answers[it.id to span.ask].let { answer -> answer == null || answer.loading && answer.summary?.settled != true } }
}

internal fun amount(value: Double, measure: UsageMeasure): String = if (measure == UsageMeasure.Worth) dollars(value) else tokens(value)

/** The same within a sentence: "7.7B tokens". */
internal fun amountWords(value: Double, measure: UsageMeasure, resources: Resources): String = if (measure == UsageMeasure.Worth) dollars(value) else resources.getString(R.string.usage_tokens_count, tokens(value))

/** What it is worth, or how many tokens that is, and how it compares with the time before. */
private fun UseScene.sentence(measure: UsageMeasure, resources: Resources): String {
    val spent = totals.spent
    val other = when {
        measure == UsageMeasure.Worth -> resources.getString(R.string.usage_worth_of, resources.getString(R.string.usage_tokens_count, tokens(spent.tokens.toDouble())))
        spent.cost <= 0.0 -> resources.getString(R.string.settings_unpriced)
        else -> resources.getString(R.string.usage_worth_line, dollars(spent.cost))
    }
    val change = comparison(measure, resources)
    return if (change.isEmpty()) other else resources.getString(R.string.usage_join, other, change)
}

/** More or less than before, or since when all of it is. Within a sentence. */
private fun UseScene.comparison(measure: UsageMeasure, resources: Resources): String {
    fun inside(words: String) = words.replaceFirstChar { it.lowercase(Locale.getDefault()) }
    if (stretch.span == UsageSpan.All) return inside(resources.getString(R.string.usage_since, stretch.name(0, resources, plain = true)))
    val before = before ?: return ""
    val change = changeOf(totals.spent.of(measure), if (measure == UsageMeasure.Worth) before.cost else before.tokens) ?: return ""
    val (more, less, same) = when (stretch.span) {
        UsageSpan.Today -> Triple(R.string.usage_more_today, R.string.usage_less_today, R.string.usage_same_today)
        UsageSpan.Week -> Triple(R.string.usage_more_week, R.string.usage_less_week, R.string.usage_same_week)
        UsageSpan.Quarter -> Triple(R.string.usage_more_quarter, R.string.usage_less_quarter, R.string.usage_same_quarter)
        else -> Triple(R.string.usage_more_month, R.string.usage_less_month, R.string.usage_same_month)
    }
    return inside(if (abs(change) < 0.05) resources.getString(same) else resources.getString(if (change > 0) more else less, percent(abs(change))))
}

/** What a bar stands for. */
internal fun UsageStretch.name(slot: Int, resources: Resources, plain: Boolean = false): String {
    val keys = slots[slot].keys
    val name = slotName(keys.first(), zone, long = true)
    return if (keys.size > 1 && !plain) resources.getString(R.string.usage_week_of, name) else name
}

/** The words below the columns: every day of a week, and of a longer time so many that they have room. */
private fun UsageStretch.names(): List<String?> {
    val locale = Locale.getDefault()
    if (span == UsageSpan.Week) return slots.map { slot -> LocalDate.parse(slot.keys.single()).format(DateTimeFormatter.ofPattern("EEE", locale)) }
    val every = if (hourly) 6 else (slots.size / 4).coerceAtLeast(1)
    // Counted from now back, so that today has its name.
    return slots.indices.map { at -> if (if (hourly) at % every == 0 else (slots.lastIndex - at) % every == 0) slotName(slots[at].keys.first(), zone, long = false) else null }
}

@Composable
private fun UsageAccessCard(requests: List<Pair<Machine, UsageConsent>>, onDone: () -> Unit) {
    val scope = SettingsScope.of(LocalGraph.current)
    val work = rememberCoroutineScope()
    var declined by remember { mutableStateOf(setOf<String>()) }
    var saving by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val failed = stringResource(R.string.settings_access_failed)
    fun key(machine: Machine, id: String) = "${machine.id}/$id"
    fun answer(allow: Boolean) {
        saving = true
        problem = null
        work.launch {
            val results = requests.map { (machine, request) ->
                attempt { scope.setUsageAccess(machine, request, allow && key(machine, request.id) !in declined) }
            }
            problem = failed.takeIf { results.any { it.getOrNull() != true } }
            saving = false
            if (problem == null && allow) onDone()
        }
    }
    val several = requests.map { it.first.id }.distinct().size > 1
    Rows(Modifier.padding(bottom = 12.dp)) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
            Text(stringResource(R.string.settings_access_title), Vita.type.title)
            Text(stringResource(R.string.settings_access_detail), Vita.type.small, Modifier.padding(top = 4.dp), color = Vita.colors.muted)
        }
        requests.forEach { (machine, request) ->
            val id = key(machine, request.id)
            val reads = stringResource(request.reads)
            SwitchRow(request.name, id !in declined, if (several) "${machine.label}  ·  $reads" else reads, !saving) { declined = if (it) declined - id else declined + id }
        }
        Problem(problem)
        ButtonPair(Modifier.padding(12.dp), back = {
            Button(stringResource(R.string.settings_deny), it, Tone.Quiet, !saving) { answer(false) }
        }, ahead = {
            Button(stringResource(R.string.settings_allow), it, enabled = !saving && requests.any { (machine, request) -> key(machine, request.id) !in declined }) { answer(true) }
        })
    }
}
