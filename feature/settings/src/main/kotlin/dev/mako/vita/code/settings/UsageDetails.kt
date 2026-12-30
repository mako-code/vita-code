package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import dev.mako.vita.code.data.MachineTurns
import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.data.dollars
import dev.mako.vita.code.data.tokens
import dev.mako.vita.code.data.ask
import dev.mako.vita.code.data.pref
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WhileSeen
import dev.mako.vita.code.ui.CardRows
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.kit.Fact
import dev.mako.vita.code.ui.kit.Facts
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.Known
import dev.mako.vita.protocol.LimitAccount
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.ModelUsage
import dev.mako.vita.protocol.ProjectGroup
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.Spent
import dev.mako.vita.protocol.ThreadUse
import dev.mako.vita.protocol.UsageSpan
import dev.mako.vita.protocol.UsageTotals
import dev.mako.vita.protocol.collectLimitAccounts
import dev.mako.vita.protocol.collectLimitPools
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.usageProblems
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A row that also says its share. The small square ties it to the drawing above. */
@Composable
fun KeyRow(name: String, share: String?, amount: String, color: Color?, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
    Box(
        Modifier.cardRow(if (color == null) 20.dp else 42.dp).then(modifier).then(if (onClick == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.touchRow(inset = 8.dp, onClick = onClick))
            .fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 10.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        // With large text the figures go below the name, or it would break within a word.
        NameAndValue({
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (color != null) Box(Modifier.size(10.dp).clip(Shapes.icon).background(color))
                Text(name, Vita.type.row, maxLines = 2)
            }
        }, {
            Row(Modifier.padding(start = if (color != null && LocalDensity.current.fontScale > 1.45f) 22.dp else 0.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                if (share != null) Text(share, Vita.type.value, color = Vita.colors.muted)
                Text(amount, Vita.type.value, color = if (share == null) Vita.colors.muted else Vita.colors.ink)
            }
        })
    }
}

/** What the card below the columns lists. */
internal enum class UsedFor(val title: Int) { Models(R.string.usage_models), Projects(R.string.usage_projects), Threads(R.string.usage_threads), Accounts(R.string.usage_accounts) }

internal val ChosenBreakdown = pref("usageBreakdown", UsedFor.Models)

private class UsedRow(val name: String, val spent: Spent, val about: String? = null, val open: ((before: () -> Unit) -> Unit)? = null)

private const val FewRows = 3
private const val MostRows = 5

/** What it was used on, one kind at a time: the largest few, and all of them behind the last row. */
@Composable
internal fun UsedOn(read: UsageRead, scene: UseScene, modifier: Modifier) {
    // Kept with the period and the unit, so whoever comes back from a thread finds the list they left.
    val prefs = LocalGraph.current.prefs
    val on by prefs.state(ChosenBreakdown)
    val open = openSettings()
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val groups = read.state.groups
    val titles = remember(groups) { groups.associate { it.key to it.label } }
    val none = stringResource(R.string.usage_no_project)
    val offered = UsedFor.entries.filter { it != UsedFor.Accounts || read.account == null && scene.owners.size > 1 }
    val here = on.takeIf { it in offered } ?: UsedFor.Models

    fun thread(thread: ThreadUse): UsedRow {
        val title = read.turns[thread.environmentId]?.threads?.get(thread.threadId)?.title.orEmpty().ifEmpty { resources.getString(R.string.usage_threads) }
        return UsedRow(title, thread.spent, titles[thread.projectOf(groups)]) { before -> before(); navigator.open(Route.Thread(thread.environmentId, thread.threadId, title)) }
    }
    // A few hundredths are only rounding: within a turn nobody knows what was used when.
    val outside = scene.elsewhere.takeIf { rest -> read.turns.values.none { it.loading && it.all > 0 } && rest.of(read.measure) > scene.totals.spent.of(read.measure) / 50 }
        ?.let { UsedRow(resources.getString(R.string.usage_elsewhere), it, resources.getString(R.string.usage_elsewhere_note)) }
    val rows = when (here) {
        UsedFor.Models -> scene.models.map { model -> read.names.model(model.model).let { name -> UsedRow(name, model.spent) { navigator.sheet { ModelSheet(model, scene, name) } } } }
        UsedFor.Projects -> scene.projects.map { project ->
            val name = titles[project.key] ?: none
            UsedRow(name, project.spent) { navigator.sheet { close -> RowList(name, scene, scene.threads.filter { it.projectOf(groups) == project.key }.map(::thread), read.measure, close) } }
        } + listOfNotNull(outside)
        UsedFor.Threads -> scene.threads.map(::thread) + listOfNotNull(outside)
        UsedFor.Accounts -> scene.owners.map { (owner, spent) ->
            val first = owner.accounts.first()
            // Only what the computers still report has a page. Several accounts of one agent that share what was used have one together.
            val driver = first.limits?.driver?.ifEmpty { null }
            val page = driver?.let { if (owner.accounts.size > 1 && read.limits?.pools.orEmpty().any { it.driver == driver }) PoolKey + driver else first.key }
            UsedRow(owner.title, spent, open = page?.let { key -> { before -> before(); open("${SettingsPages.UsageAccount}/$key", null, null) } })
        }
    }
    Column(modifier) {
        Segments(offered.map { stringResource(it.title) }, offered.indexOf(here), Modifier.padding(horizontal = 12.dp)) { prefs[ChosenBreakdown] = offered[it] }
        val title = stringResource(here.title)
        if (rows.isNotEmpty()) Rows(Modifier.padding(top = 10.dp)) {
            rows.take(if (rows.size > MostRows) FewRows else MostRows).forEach { UsedLine(it, scene, read.measure) }
            if (rows.size > MostRows) ValueRow(stringResource(R.string.settings_show_all, rows.size)) { navigator.sheet { close -> RowList(title, scene, rows, read.measure, close) } }
        }
        if (here == UsedFor.Threads || here == UsedFor.Projects) {
            val reading = read.turns.values.filter { it.loading && it.all > 0 }
            val left = read.turns.values.sumOf { it.left }
            when {
                reading.isNotEmpty() -> Note(stringResource(R.string.usage_threads_reading, reading.sumOf { it.done }, reading.sumOf { it.all }))
                read.turns.values.any { it.failed } -> Note(stringResource(R.string.usage_threads_failed))
                left > 0 -> Note(pluralStringResource(R.plurals.usage_threads_left, left, left))
            }
        }
        read.account?.takeIf { it.sharesWith.isNotEmpty() }?.let { mine -> Note(stringResource(R.string.usage_shared, listed(listOf(mine.name) + read.limits?.accounts.orEmpty().filter { it.key in mine.sharesWith }.map { it.name }))) }
    }
}

@Composable
private fun UsedLine(row: UsedRow, scene: UseScene, measure: UsageMeasure, before: () -> Unit = {}) {
    val amount = amountWords(row.spent.of(measure), measure, LocalResources.current)
    EndRow(row.name, if (row.about == null) amount else stringResource(R.string.usage_join, amount, row.about), scene.share(row.spent, measure), onClick = row.open?.let { open -> { open(before) } })
}

@Composable
private fun RowList(title: String, scene: UseScene, rows: List<UsedRow>, measure: UsageMeasure, close: () -> Unit) = SheetBody(title) {
    LazyColumn(Modifier.weight(1f, fill = false).layoutWider(16.dp)) { items(rows.size) { UsedLine(rows[it], scene, measure, close) } }
}

/** What went into one model: each kind of token, and what a turn with it comes to. */
@Composable
internal fun ModelSheet(model: ModelUsage, scene: UseScene, name: String) = SheetBody(name) {
    val each = scene.facts.perModel[model.model]
    Column(Modifier.layoutWider(20.dp).verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
        Facts(listOf(
            Fact(tokens(model.spent.tokens.toDouble()), stringResource(R.string.usage_tokens)),
            Fact(if (model.unpriced) stringResource(R.string.settings_unpriced) else dollars(model.spent.cost), stringResource(R.string.usage_worth)),
        ), Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        Kinds(model.tokens)
        if (each != null) Rows(Modifier.padding(top = 12.dp)) { ValueRow(stringResource(R.string.usage_average_turn), "${tokens(each.tokens.toDouble())}  ·  ${dollars(each.cost)}") }
    }
}

@Composable
private fun Kinds(tokens: dev.mako.vita.protocol.TokenCounts, title: String? = null) = ShareLine(
    title,
    listOf(
        R.string.settings_type_read to tokens.cachedInputTokens, R.string.settings_type_input to tokens.uncachedInputTokens, R.string.settings_type_write to tokens.cacheCreationTokens,
        R.string.settings_type_output to tokens.outputTokens - tokens.thinking, R.string.settings_type_thinking to tokens.thinking,
    ).map { (name, value) -> Slice(stringResource(name), value.toDouble(), tokens(value.toDouble())) },
)

private fun UseScene.share(spent: Spent, measure: UsageMeasure): String = totals.spent.of(measure).let { whole -> percent(if (whole > 0) (spent.of(measure) / whole).coerceAtMost(1.0) else 0.0) }

private fun ThreadUse.projectOf(groups: List<ProjectGroup>): String = groups.find { group -> group.members.any { it.environmentId == environmentId && it.project.id == projectId } }?.key.orEmpty()

/** The way to everything else that is known. It says so when something is missing. */
@Composable
internal fun MoreRow(read: UsageRead) {
    val open = openSettings()
    val away = read.machines.filter { it.link != Link.Online && !it.pending && read.answers[it.id to read.span.ask]?.summary == null }
    Rows(Modifier.padding(top = 12.dp)) {
        OpenRow(stringResource(R.string.usage_more_numbers), note = read.oldness(LocalResources.current) ?: if (away.isEmpty()) stringResource(R.string.usage_more_about) else pluralStringResource(R.plurals.settings_note_absent, away.size, listed(away.map { it.label }))) { open(SettingsPages.UsageMore, null, it) }
    }
}

/** Everything else that is known about the period the page of usage shows, and what keeps the numbers from being exact. */
@Composable
internal fun UsageMorePage(onBack: (() -> Unit)?) {
    val read = rememberUsage()
    val scene = read.use
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    Page(stringResource(R.string.usage_more_numbers), onBack) {
        item(key = "period") {
            FlowRow(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                read.account?.let { Text(it.name, Vita.type.value, color = Vita.colors.muted) }
                UsagePeriod(read.span)
            }
        }
        if (scene != null && scene.totals.records > 0) {
            item(key = "facts") { UseFacts(scene, read.measure, read.turns) }
            item(key = "list") { Rows(Modifier.padding(top = 20.dp)) { ValueRow(stringResource(R.string.settings_list_title)) { navigator.sheet { SlotList(scene) } } } }
            item(key = "kinds") { AllKinds(scene.totals) }
        }
        if (scene == null || scene.totals.records == 0L) item(key = "status") {
            val status = when {
                read.limits == null || read.machines.any { it.pending } && !read.anything -> stringResource(R.string.settings_usage_reading)
                read.state.machines.isEmpty() -> stringResource(R.string.settings_usage_offline)
                read.machines.isEmpty() -> stringResource(R.string.settings_scope_no_machine_title)
                read.unread -> stringResource(R.string.settings_usage_failed)
                read.ready.isEmpty() && !read.anything -> stringResource(R.string.settings_usage_offline)
                read.readable.isEmpty() && !read.anything -> stringResource(R.string.settings_usage_denied)
                !read.anything || scene == null -> stringResource(R.string.settings_usage_reading)
                else -> read.emptyPeriod(resources)
            }
            Note(status)
        }
        read.limits?.let { limits -> item(key = "accounts") { AccountPages(limits, read.showUsed) } }
        if (!read.anything || read.unread) item(key = "recovery") { UsageRecovery(read) }
        item(key = "notes") {
            UsageNotes(scene, read.measure, read.machines, read.answers, read.turns, read.span, limitProblems(read.sources, read.machines, read.failed, read.limits?.limits?.isNotEmpty() == true, resources), read.now)
        }
    }
}

/** A few things that are true about the period, each once. */
@Composable
internal fun UseFacts(scene: UseScene, measure: UsageMeasure, turns: Map<String, MachineTurns>) {
    val navigator = LocalNavigator.current
    val totals = scene.totals
    val stretch = scene.stretch
    val counts = totals.tokens
    val input = counts.uncachedInputTokens + counts.cachedInputTokens + counts.cacheCreationTokens
    val weekly = stretch.slots.any { it.keys.size > 1 }
    val resources = LocalResources.current
    Column {
        val average = scene.facts.average
        val longest = scene.facts.longest
        val facts = listOfNotNull(
            if (counts.cachedInputTokens > 0) Fact(percent(counts.cachedInputTokens.toDouble() / input), stringResource(R.string.settings_fact_cached)) else null,
            if (counts.cachedInputTokens == 0L || totals.cacheSavingsKnown == Known.Unavailable) null
            else dollars(totals.cacheSavings).let { Fact(if (totals.cacheSavingsKnown == Known.Partial) stringResource(R.string.settings_at_least, it) else it, stringResource(R.string.settings_fact_savings)) },
            scene.busiest?.takeIf { scene.active > 1 }?.let { Fact(stretch.name(it, resources, plain = true), stringResource(if (stretch.hourly) R.string.usage_busiest_hour else if (weekly) R.string.usage_busiest_week else R.string.usage_busiest_day)) },
            if (scene.active > 1 && !weekly) Fact(amount(totals.spent.of(measure) / scene.active, measure), stringResource(if (stretch.hourly) R.string.usage_average_hour else R.string.usage_average_day)) else null,
            if (scene.facts.turns > 0) Fact(number(scene.facts.turns.toDouble()), stringResource(R.string.usage_turns_name)) else null,
            if (scene.threads.isNotEmpty()) Fact(number(scene.threads.size.toDouble()), stringResource(R.string.usage_threads_name)) else null,
            scene.sessions?.takeIf { it > 0 }?.let { Fact(number(it.toDouble()), stringResource(R.string.usage_sessions_name)) },
            scene.sessions?.takeIf { it > 0 }?.let { Fact(amount(totals.spent.of(measure) / it, measure), stringResource(R.string.usage_average_session)) },
            average?.let { Fact(amount(it.of(measure), measure), stringResource(R.string.usage_average_turn)) },
            longest?.let { turn -> Fact(span(turn.use.lasted!!), stringResource(R.string.usage_longest_turn)) { navigator.open(Route.Thread(turn.environmentId, turn.threadId, turns[turn.environmentId]?.threads?.get(turn.threadId)?.title.orEmpty())) } },
        )
        facts.chunked(2).forEachIndexed { at, pair -> Facts(pair, Modifier.padding(horizontal = 24.dp).padding(top = if (at == 0) 12.dp else 18.dp)) }
    }
}

/** All of it by kind of token and, where some of it was hurried, by speed. */
@Composable
private fun AllKinds(totals: UsageTotals) {
    Column {
        Kinds(totals.tokens, stringResource(R.string.usage_kinds))
        val by = totals.costByType
        ShareLine(
            stringResource(R.string.usage_worth).replaceFirstChar { it.titlecase(Locale.getDefault()) },
            listOf(R.string.settings_type_read to by.cacheRead, R.string.settings_type_input to by.input, R.string.settings_type_write to by.cacheWrite, R.string.settings_type_output to by.output, R.string.settings_type_other to totals.costUnsplit)
                .map { (name, value) -> Slice(stringResource(name), if (value < 0.005) 0.0 else value, dollars(value)) },
        )
        if (totals.fastCost + totals.ultrafastCost > 0) {
            ShareLine(
                stringResource(R.string.settings_by_speed),
                listOf(R.string.settings_speed_standard to totals.standardCost, R.string.settings_speed_fast to totals.fastCost, R.string.settings_speed_ultrafast to totals.ultrafastCost)
                    .map { (name, value) -> Slice(stringResource(name), value, dollars(value)) },
            )
            if (totals.speedPremium > 0) Note(stringResource(R.string.settings_speed_premium, dollars(totals.speedPremium)))
        }
    }
}

/** The columns as a list, newest first, for reading exact values or with a screen reader. */
@Composable
private fun SlotList(scene: UseScene) = SheetBody(stringResource(R.string.settings_list_title)) {
    val resources = LocalResources.current
    val used = remember(scene) { scene.bars.indices.reversed().map { it to scene.bars[it] }.filter { it.second.tokens > 0 || it.second.cost > 0 } }
    LazyColumn(Modifier.weight(1f, fill = false).layoutWider(16.dp)) { items(used.size) { at -> KeyRow(scene.stretch.name(used[at].first, resources), tokens(used[at].second.tokens.toDouble()), dollars(used[at].second.cost), null) } }
}

/** Everything that keeps the numbers from being exact, and what they are not. */
@Composable
internal fun UsageNotes(scene: UseScene?, measure: UsageMeasure, machines: List<Machine>, answers: Map<Pair<String, UsageAsk>, MachineUsage>, turns: Map<String, MachineTurns>, span: UsageSpan, limits: List<String>, now: Long) {
    val resources = LocalResources.current
    val mine = machines.associateWith { answers[it.id to span.ask] }
    val (problems, skipped) = remember(mine.values.toList()) { usageProblems(mine.values.flatMap { it?.summary?.sources.orEmpty() }) }
    val used = scene?.takeIf { it.totals.records > 0 }
    val notes = buildList {
        addAll(limits)
        if (used != null) {
            val list = mine.values.mapNotNull { it?.summary?.pricing }.filter { it.fetchedAt != null && it.source.isNotEmpty() }.maxByOrNull { it.fetchedAt!! }
            val said = used.book.entries.filter { it.bucket.costSource == "providerReported" }.sumOf { it.spent.cost }
            add(if (list == null) resources.getString(R.string.usage_prices_plain) else resources.getString(R.string.usage_prices, priceList(list.source), day(list.fetchedAt!!)))
            if (said > used.totals.spent.cost / 100) add(resources.getString(R.string.usage_prices_said, dollars(said)))
            val without = used.totals.models.sumOf { it.unpricedTokens }
            if (without > used.totals.spent.tokens / 1000.0) add(resources.getString(R.string.usage_unpriced, percent((without / used.totals.spent.tokens).coerceAtMost(1.0))))
        }
        machines.filter { it.link != Link.Online && !it.pending }.forEach { away ->
            val answer = mine[away]
            val at = answer?.summary?.at ?: answer?.readAt?.takeIf { it > 0 }
            add(if (at != null) resources.getString(R.string.usage_away_since, away.label, since(at, now)) else resources.getQuantityString(R.plurals.settings_note_absent, 1, away.label))
        }
        val loading = mine.filterValues { it?.loading == true }.keys.filter { it.ready }
        if (loading.isNotEmpty()) add(resources.getString(R.string.settings_note_updating, listed(loading.map { it.label })))
        mine.filter { (machine, answer) -> answer?.failed == true && machine.ready }.keys.takeIf { it.isNotEmpty() }?.let { failed -> add(resources.getString(R.string.settings_note_failed, listed(failed.map { it.label }))) }
        machines.filter { it.ready && it.granted != null && !it.may(Scope.DiagnosticsRead) }.takeIf { it.isNotEmpty() }?.let { add(resources.getQuantityString(R.plurals.settings_note_denied, it.size, listed(it.map { one -> one.label }))) }
        used?.totals?.mismatched?.forEach { (label, behind) -> add(resources.getString(if (behind) R.string.settings_note_old_server else R.string.settings_note_old_app, label)) }
        if (used?.totals?.sharedFolders?.isNotEmpty() == true) add(resources.getString(R.string.settings_note_shared))
        addAll(problems)
        if (skipped > 0) add(resources.getQuantityString(R.plurals.settings_note_skipped, skipped.toInt(), skipped.toInt()))
    }
    Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { notes.distinct().forEach { Text(it, Vita.type.small, color = Vita.colors.muted) } }
}

/** What people call the list at [source]. */
private fun priceList(source: String): String = if ("litellm" in source.lowercase()) "LiteLLM" else runCatching { java.net.URI(source).host }.getOrNull() ?: source

private fun day(iso: String): String = runCatching { Instant.parse(iso).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault())) }.getOrDefault(iso)

/** How limits are said, and which computers count. Each says how current its numbers are. */
@Composable
internal fun UsageFilter() {
    val graph = LocalGraph.current
    val state by remember(graph) { SettingsScope.of(graph) }.observe()
    val store = remember(graph) { UsageStore.of(graph) }
    val answers by store.answers.collectAsStateWithLifecycle()
    val chosen by store.computers.collectAsStateWithLifecycle()
    val measure by graph.prefs.state(ChosenMeasure)
    val ids = state.machines.map { it.id }.toSet()
    fun choose(next: Set<String>?) { store.computers.value = next }
    SheetBody(stringResource(R.string.settings_usage_filter)) {
        Column(Modifier.layoutWider(16.dp).verticalScroll(rememberScrollState())) {
            Setting(Spot.ShowUsed)
            PickRow(stringResource(R.string.usage_count_by), listOf(Choice(UsageMeasure.Tokens, stringResource(R.string.usage_by_tokens)), Choice(UsageMeasure.Worth, stringResource(R.string.usage_by_worth))), measure) { graph.prefs[ChosenMeasure] = it }
            if (state.machines.size > 1) {
                Text(stringResource(R.string.usage_computers), Vita.type.label, Modifier.padding(start = 20.dp, top = 16.dp, bottom = 4.dp), color = Vita.colors.muted)
                CardRows {
                    ChoiceRow(stringResource(R.string.settings_usage_all_machines), chosen == null) { if (chosen != null) choose(null) }
                    state.machines.forEach { machine ->
                        val answer = answers[machine.id to UsageAsk.Recent]
                        val status = when {
                            machine.link != Link.Online -> if (answer?.summary != null) stringResource(R.string.settings_status_saved) else machine.statusText(LocalResources.current)
                            machine.granted != null && !machine.may(Scope.DiagnosticsRead) -> stringResource(R.string.settings_status_denied)
                            answer?.failed == true -> stringResource(R.string.settings_usage_failed)
                            answer == null || answer.loading -> stringResource(R.string.settings_status_updating)
                            else -> stringResource(R.string.settings_status_current)
                        }
                        ToggleRow(machine.label, chosen == null || machine.id in chosen.orEmpty(), note = status) { choose(toggleEnvironment(chosen, ids, ids, machine.id)) }
                    }
                }
            }
        }
    }
}

/** One subscription: its limits, where it is signed in, and the resets it has saved up. */
@Composable
fun UsageAccountPage(key: String, onBack: (() -> Unit)?) {
    val graph = LocalGraph.current
    val resources = LocalResources.current
    val scope = remember(graph) { SettingsScope.of(graph) }
    val state by scope.observe()
    val showUsed by graph.prefs.state(DevicePrefs.showUsageConsumed)
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    WhileSeen {
        while (true) {
            now = System.currentTimeMillis()
            delay(60_000 - now % 60_000)
        }
    }
    var revealed by remember(key) { mutableStateOf(false) }
    if (key.startsWith(PoolKey)) return PoolPage(key.removePrefix(PoolKey), state, showUsed, now, onBack)
    val account = remember(state, key) { collectLimitAccounts(state.machines.map { LimitSource(it.id, it.label, it.config?.limits) }).find { it.key == key } }
    if (account == null) {
        Page(stringResource(R.string.settings_account), onBack) { item { AccountMissing(state) } }
        return
    }
    val pool = remember(account, now) { collectLimitPools(listOf(account), now).first() }
    Page(account.displayName ?: providerName(account.driver), onBack) {
        item(key = "limits") {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) { pool.shown.forEach { LimitRow(it, listOf(account), now, showUsed) } }
        }
        section("about", resources.getString(R.string.settings_account)) {
            account.email?.let { email ->
                LinkedValue(stringResource(R.string.settings_email), if (revealed) email else masked(email), stringResource(if (revealed) R.string.settings_hide else R.string.settings_reveal)) { revealed = !revealed }
            }
            account.plan?.let { LinkedValue(stringResource(R.string.settings_plan), it) }
            val where = if (account.environments.isEmpty()) account.sourceLabel.orEmpty() else listed(account.environments.map { it.label })
            if (where.isNotEmpty()) LinkedValue(stringResource(R.string.settings_signed_in_on), where)
            LinkedValue(stringResource(R.string.settings_checked), since(account.limits.checkedMillis, now))
        }
        val credits = account.limits.resetCredits
        if (credits != null && account.redeem != null) {
            section("credits", resources.getString(R.string.settings_saved_resets), resources.getString(R.string.settings_saved_resets_note)) { SavedResets(account, state) }
        }
        account.limits.externalUsage?.let { link ->
            section("external") {
                val openPage = rememberOpenPage()
                LinkRow(link.label) { openPage(link.url) }
            }
        }
    }
}

@Composable
private fun AccountMissing(state: ScopeState) {
    if (state.available.isEmpty()) NoMachine(state.copy(selectedIds = null, projectKey = null))
    else Empty(stringResource(R.string.settings_account_gone_title), stringResource(R.string.settings_account_gone))
}

/** All accounts of one agent together, and each of them in the line of every limit. */
@Composable
private fun PoolPage(driver: String, state: ScopeState, showUsed: Boolean, now: Long, onBack: (() -> Unit)?) {
    val pool = remember(state, now, driver) { collectLimitPools(collectLimitAccounts(state.machines.map { LimitSource(it.id, it.label, it.config?.limits) }), now).find { it.driver == driver } }
    Page(stringResource(R.string.usage_together, providerName(driver)), onBack) {
        if (pool == null) item { AccountMissing(state) }
        else item(key = "limits") { Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) { pool.shown.forEach { LimitRow(it, pool.accounts, now, showUsed) } } }
    }
}

@Composable
private fun LinkedValue(name: String, value: String, action: String? = null, onTap: (() -> Unit)? = null) =
    Box(
        Modifier.cardRow(20.dp).then(if (onTap == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.touchRow(label = action, inset = 0.dp, onClick = onTap))
            .fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        NameAndValue(
            name = { Text(name, Vita.type.row) },
            value = { Text(value, Vita.type.small, color = Vita.colors.muted) },
        )
    }

@Composable
private fun SavedResets(account: LimitAccount, state: ScopeState) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val work = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var outcome by remember { mutableStateOf<String?>(null) }
    val credits = account.limits.resetCredits ?: return
    val redeem = account.redeem ?: return
    val machine = state.machines.find { it.id == redeem.environmentId }
    val may = machine?.ready == true && machine.may(Scope.ProvidersManage)
    fun expiry(at: String?) = at?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }?.let { resources.getString(R.string.settings_expires_in, span(it - System.currentTimeMillis())) }

    fun use(creditId: String?, detail: String) = navigator.confirm(resources.getString(R.string.settings_credit_title), detail, resources.getString(R.string.settings_credit_use), danger = false) {
        busy = true
        outcome = null
        work.launch {
            val input = JsonObject((redeem.input + listOfNotNull(creditId?.let { "creditId" to it })).mapValues { JsonPrimitive(it.value) })
            outcome = attempt { machine!!.connection.call("provider.consumeResetCredit", input).obj() }.fold({ result ->
                result?.get("warning").str() ?: resources.getString(
                    when (result?.get("outcome").str()) {
                        "reset" -> R.string.settings_credit_reset
                        "nothingToReset" -> R.string.settings_credit_nothing
                        "alreadyRedeemed" -> R.string.settings_credit_already
                        else -> R.string.settings_credit_none
                    },
                )
            }, { it.message ?: resources.getString(R.string.settings_credit_failed) })
            busy = false
        }
    }

    val options = credits.options
    if (options != null && "instanceId" in redeem.input) {
        options.forEach { option ->
            RowBody(option.label, listOfNotNull(option.description, expiry(option.expiresAt)).joinToString("\n"), true) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${option.availableCount}", Vita.type.small, color = Vita.colors.muted)
                    Button(stringResource(R.string.settings_credit_use), tone = Tone.Quiet, enabled = may && !busy && option.availableCount > 0) {
                        use(option.creditId, "${option.description} ${resources.getString(R.string.settings_credit_final)}")
                    }
                }
            }
        }
    } else {
        val count = credits.availableCount
        RowBody(if (count == 0) stringResource(R.string.settings_credit_empty) else pluralStringResource(R.plurals.settings_credits, count, count), expiry(credits.nextExpiresAt), true) {
            if (count > 0) Button(stringResource(R.string.settings_credit_use), tone = Tone.Quiet, enabled = may && !busy) { use(null, resources.getString(R.string.settings_credit_detail)) }
        }
    }
    if (!may) Text(stringResource(R.string.settings_credit_denied), Vita.type.small, Modifier.padding(12.dp), color = Vita.colors.muted)
    outcome?.let { Text(it, Vita.type.small, Modifier.padding(12.dp)) }
}
