package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.kit.ToggleRow
import android.content.res.Resources
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HelpEffort
import dev.mako.vita.code.data.HelpWay
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.code.data.helpModel
import dev.mako.vita.code.data.helpProblem
import dev.mako.vita.code.data.helpWay
import dev.mako.vita.code.data.textModel
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.HelperModels
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadShell
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.put

/** A computer that may start work for this phone, and what its agents offer. */
private class Helper(val machine: Machine, val catalog: ModelCatalog) {
    val offered = HelperModels.offered(catalog).filterNot { it.legacy }

    fun model(feature: SmartFeature?, key: String?) = helpModel(catalog, machine.config, feature, key)

    /** The model T3 writes its own short texts with, where it also writes [feature]. */
    fun textModel(feature: SmartFeature, help: WritingHelp) = if (way(feature, help) == HelpWay.TextModel) machine.connection.textModel() else null
    fun way(feature: SmartFeature, help: WritingHelp) = machine.connection.helpWay(feature, help)

    /** The model that would write [feature] now, with the account it runs on. Null when nothing can. */
    fun writer(feature: SmartFeature, help: WritingHelp): String? {
        val way = way(feature, help) ?: return null
        val own = if (way == HelpWay.TextModel) machine.connection.textModel() else null
        if (own != null) {
            val instance = own.key.substringBefore('/')
            return listOfNotNull(own.name, catalog.providers.find { it.instanceId == instance }?.name ?: instance).joinToString(" · ")
        }
        return model(feature, help.model(feature))?.let { "${it.name} · ${it.provider}" }
    }

    /** What writes [feature] without a choice, or everything when null: then there is only a name if it is the same for all. */
    fun automatic(feature: SmartFeature?): String? =
        if (feature == null) listOf(SmartFeature.Polish, SmartFeature.Reply).map(::automatic).distinct().singleOrNull() else textModel(feature, WritingHelp())?.name ?: model(feature, null)?.name
}

/** Who writes what on this computer, of all that is switched on: T3's own text model, and agents. The agent that writes most comes first. */
private class Writers(val agents: List<Pair<String, List<SmartFeature>>>, val unasked: Set<String>, val textModel: String?)

private fun Helper.writers(help: WritingHelp): Writers {
    val all = SmartFeature.entries.filter(help::allows)
    val models = all.filter { way(it, help).let { way -> way != null && way != HelpWay.TextModel } }.mapNotNull { feature -> model(feature, help.model(feature))?.let { feature to it } }
    val usual = model(null, help.model)?.provider
    return Writers(
        models.groupBy({ it.second.provider }, { it.first }).toList().sortedWith(compareByDescending<Pair<String, List<SmartFeature>>> { it.first == usual }.thenByDescending { it.second.size }),
        models.map { it.second }.filter { HelperModels.actsUnasked(machine.config, it.instanceId) }.mapTo(HashSet()) { it.provider },
        all.firstNotNullOfOrNull { textModel(it, help)?.name },
    )
}

private fun List<SmartFeature>.names(resources: Resources) = listed(map { resources.getString(it.text.title) })

/** Every model and agent that writes and whose limits that uses. */
private fun Writers.account(resources: Resources, usual: String?): String = if (textModel != null) {
    (listOf(resources.getString(R.string.settings_help_text_model, textModel)) + agents.map { (agent, features) -> resources.getString(R.string.settings_help_writes, agent, features.names(resources)) }).joinToString("\n")
} else when (agents.size) {
    0 -> if (usual == null) resources.getString(R.string.settings_help_account_any) else resources.getString(R.string.settings_help_account, usual)
    1 -> resources.getString(R.string.settings_help_account, agents[0].first)
    2 -> resources.getString(R.string.settings_help_two, agents[0].first, agents[1].first, agents[1].second.names(resources))
    else -> (agents.map { (agent, features) -> resources.getString(R.string.settings_help_writes, agent, features.names(resources)) } + resources.getString(R.string.settings_help_each)).joinToString("\n")
}

/** What a user should know about agents that may use T3's own tools without asking, once for each of them. */
private fun List<Writers>.warnings(resources: Resources): List<String> = flatMap { it.unasked }.distinct().map { agent ->
    val features = flatMap { all -> all.agents.filter { it.first == agent && agent in all.unasked }.flatMap { it.second } }.distinct().sorted()
    // With nothing else at work there is nothing to tell apart.
    if (all { it.textModel == null && it.agents.size <= 1 && agent in it.unasked }) resources.getString(R.string.settings_help_tools, agent)
    else resources.getString(R.string.settings_help_tools_for, agent, features.names(resources))
}

internal data class HelpText(val title: Int, val detail: Int, val sent: Int)

internal val SmartFeature.text: HelpText
    get() = when (this) {
        SmartFeature.Polish -> HelpText(R.string.settings_help_polish, R.string.settings_help_polish_detail, R.string.settings_help_polish_sent)
        SmartFeature.Reply -> HelpText(R.string.settings_help_reply, R.string.settings_help_reply_detail, R.string.settings_help_thread_sent)
        SmartFeature.CatchUp -> HelpText(R.string.settings_help_catch_up, R.string.settings_help_catch_up_detail, R.string.settings_help_thread_sent)
        SmartFeature.Recap -> HelpText(R.string.settings_help_recap, R.string.settings_help_recap_detail, R.string.settings_help_recap_sent)
        SmartFeature.Progress -> HelpText(R.string.settings_help_progress, R.string.settings_help_progress_detail, R.string.settings_help_progress_sent)
        SmartFeature.Summary -> HelpText(R.string.settings_help_summary, R.string.settings_help_summary_detail, R.string.settings_help_summary_sent)
    }

internal val HelpEffort.title: Int
    get() = when (this) {
        HelpEffort.Snappy -> R.string.settings_help_snappy
        HelpEffort.Balanced -> R.string.settings_help_balanced
        HelpEffort.Thorough -> R.string.settings_help_thorough
    }

@Composable
fun WritingHelpPage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val resources = LocalResources.current
    val help by prefs.state(DevicePrefs.writingHelp)
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val helpers = rememberHelpers(state)
    fun set(change: (WritingHelp) -> WritingHelp) { prefs[DevicePrefs.writingHelp] = change(prefs[DevicePrefs.writingHelp]) }
    val open = openSettings()
    // A link from Notifications can lead here while the master switch is off.
    val pending = LocalAim.current?.spot?.takeUnless { help.on || it == Spot.Help || it == Spot.HelpUsed }
    SettingPage(stringResource(R.string.settings_page_help), onBack) {
        section("main", title = pending?.let { resources.getString(it.title) }) {
            ToggleRow(stringResource(R.string.settings_helpers_enable), help.on, Modifier.spot(Spot.Help)) { on -> set { it.copy(on = on) } }
            if (help.on) Where(helpers, state, help) { set(it) }
        }
        section("used", resources.getString(R.string.settings_help_used)) {
            Column(Modifier.spot(Spot.HelpUsed)) { Used(helpers) }
        }
        if (help.on && helpers.isNotEmpty()) section("sample", resources.getString(R.string.settings_help_sample_title)) {
            HelpSampleRows(helpers.map { SamplePlace(it.machine, it.writer(SmartFeature.Polish, help)) }, help.allows(SmartFeature.Polish))
        }
        if (help.on) {
            // There every text is a thread that can be seen in T3 while it is written.
            val without = helpers.filter { it.way(SmartFeature.Reply, help) == HelpWay.Thread }.map { it.machine.label }
            section("asked", resources.getString(R.string.settings_help_asked), if (without.isEmpty()) null else resources.getString(R.string.settings_help_no_side_chats, listed(without))) {
                RequestedHelpers(help) { set(it) }
            }
            section("itself", resources.getString(R.string.settings_help_itself), resources.getString(R.string.settings_help_itself_note)) {
                AutomaticHelpers(help, { set(it) }) { feature -> helpers.isNotEmpty() && helpers.all { it.way(feature, help) == null } }
            }
            val apartFromT3 = if (helpers.any { it.machine.connection.textModel() != null }) listOf(resources.getString(R.string.settings_help_other_model)) else emptyList()
            section("model", note = (apartFromT3 + helpers.map { it.writers(help) }.warnings(resources)).joinToString("\n").ifEmpty { null }) {
                ModelRow(null, help, helpers, Modifier.spot(Spot.HelpModel)) { key -> set { it.copy(model = key) } }
                DefaultEffort(help) { set(it) }
                val apart = SmartFeature.entries.count { feature -> help.features[feature.key]?.let { it.model != null || it.effort != null } == true }
                OpenRow(
                    stringResource(R.string.settings_help_each_model), if (apart == 0) stringResource(R.string.settings_help_each_same) else pluralStringResource(R.plurals.settings_help_each_apart, apart, apart), Modifier.spot(Spot.HelpEach),
                ) { open(SettingsPages.HelpEach, null, it) }
            }
        }
        if (help.on) {
            val cleanup = helpers.filter { it.machine.offersCleanup() }
            if (cleanup.isNotEmpty()) section("cleanup") {
                Column(Modifier.spot(Spot.HelpCleanup)) {
                    cleanup.forEach { helper -> CleanupModelRow(helper.machine, helper.offered, scope) }
                }
            }
        }
        if (help.on) item("privacy") { Note(stringResource(R.string.settings_help_sent_note)) }
    }
}

/** What each task uses in place of the model for all of them, and what it sends. */
@Composable
fun HelpEachPage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val resources = LocalResources.current
    val help by prefs.state(DevicePrefs.writingHelp)
    val state by rememberSettingsScope().observe()
    val helpers = rememberHelpers(state)
    fun set(change: (WritingHelp) -> WritingHelp) { prefs[DevicePrefs.writingHelp] = change(prefs[DevicePrefs.writingHelp]) }
    SettingPage(stringResource(R.string.settings_help_each_model), onBack) {
        SmartFeature.entries.forEach { feature ->
            val unasked = helpers.filter { it.way(feature, help).let { way -> way != null && way != HelpWay.TextModel } }.mapNotNull { helper -> helper.model(feature, help.model(feature))?.takeIf { HelperModels.actsUnasked(helper.machine.config, it.instanceId) }?.provider }.distinct()
            section(
                feature.key, resources.getString(feature.text.title),
                (listOf(resources.getString(R.string.settings_help_sends, resources.getString(feature.text.sent))) + unasked.map { resources.getString(R.string.settings_help_tools, it) }).joinToString("\n"),
            ) {
                ModelRow(feature, help, helpers) { key -> set { it.with(feature) { own -> own.copy(model = key) } } }
                EffortRow(feature, help) { effort -> set { it.with(feature) { own -> own.copy(effort = effort) } } }
            }
        }
    }
}

@Composable
private fun rememberHelpers(state: ScopeState): List<Helper> =
    remember(state.machines) { state.machines.filter { it.ready && (it.granted == null || it.may(Scope.OrchestrationOperate)) }.map { Helper(it, ModelCatalog.of(it.config, null, null)) }.filter {
        it.offered.isNotEmpty() || it.machine.connection.textModel() != null || it.machine.offersCleanup()
    } }

/** Whose computer and account this runs on. It is the first thing the page says. */
@Composable
private fun Where(helpers: List<Helper>, state: ScopeState, help: WritingHelp, set: ((WritingHelp) -> WritingHelp) -> Unit) {
    if (helpers.isEmpty()) {
        // A connected computer without an agent that may write needs one there, not another computer.
        return HelpSetupRow(helpSetup(state.machines), helpProblem(state.machines.map { it.connection }))
    }
    val one = helpers.singleOrNull()
    val resources = LocalResources.current
    val accounts = helpers.map { it.machine.label to it.writers(help).account(resources, it.model(null, help.model)?.provider) }
    val detail = when {
        one != null -> accounts[0].second
        accounts.distinctBy { it.second }.size == 1 -> "${stringResource(R.string.settings_help_own_threads)}\n${accounts[0].second}"
        else -> (listOf(stringResource(R.string.settings_help_own_threads)) + accounts.map { (label, account) -> resources.getString(R.string.settings_help_on_computer, label, account) }).joinToString("\n")
    }
    ValueRow(if (one != null) stringResource(R.string.settings_help_runs_on, one.machine.label) else stringResource(R.string.settings_help_runs_many))
    Explain(detail)
    if (one != null) return
    // Nobody steps in unless the user says who: the thread's text goes to that computer.
    val none = Choice<String?>(null, stringResource(R.string.settings_help_none))
    PickRow(
        stringResource(R.string.settings_help_otherwise), listOf(none) + helpers.map { Choice<String?>(it.machine.id, it.machine.label) },
        help.environmentId?.takeIf { id -> helpers.any { it.machine.id == id } }, note = stringResource(R.string.settings_help_otherwise_detail), modifier = Modifier.spot(Spot.HelpOtherwise), open = false,
    ) { id -> set { it.copy(environmentId = id) } }
}

@Composable
internal fun RequestedHelpers(help: WritingHelp, set: ((WritingHelp) -> WritingHelp) -> Unit) {
    listOf(SmartFeature.Polish to Spot.HelpPolish, SmartFeature.Reply to Spot.HelpReply, SmartFeature.CatchUp to Spot.HelpCatchUp).forEach { (feature, spot) ->
        FeatureRow(feature, help, Modifier.spot(spot), set = set)
    }
}

@Composable
internal fun AutomaticHelpers(
    help: WritingHelp, set: ((WritingHelp) -> WritingHelp) -> Unit, unavailable: (SmartFeature) -> Boolean = { false },
) {
    val resources = LocalResources.current
    listOf(SmartFeature.Recap to Spot.HelpRecap, SmartFeature.Progress to Spot.HelpProgress, SmartFeature.Summary to Spot.HelpSummary).forEach { (feature, spot) ->
        val off = unavailable(feature)
        FeatureRow(feature, help, Modifier.spot(spot), if (off) stringResource(R.string.settings_help_newer) else null, set)
        if (feature == SmartFeature.Progress) Reveal(help.chosen(feature) && !off) {
            PickRow(stringResource(R.string.settings_help_pace), WritingHelp.ProgressPaces.map { Choice(it, paceText(it, resources)) }, help.progressEvery, modifier = Modifier.spot(Spot.HelpPace)) { pace ->
                set { it.copy(progressEvery = pace) }
            }
        }
    }
}

@Composable
private fun FeatureRow(feature: SmartFeature, help: WritingHelp, modifier: Modifier, /** Why it does nothing here although it is on. */ problem: String? = null, set: ((WritingHelp) -> WritingHelp) -> Unit) =
    ToggleRow(stringResource(feature.text.title), help.chosen(feature), modifier, note = problem ?: stringResource(feature.text.detail)) { on -> set { it.with(feature) { own -> own.copy(on = on) } } }

internal fun paceText(seconds: Int, text: Resources): String = if (seconds == 60) text.getString(R.string.settings_help_every_minute) else text.getQuantityString(R.plurals.settings_help_every, seconds, seconds)

/** [feature] null is the model for everything that has none of its own. */
@Composable
private fun ModelRow(feature: SmartFeature?, help: WritingHelp, helpers: List<Helper>, modifier: Modifier = Modifier, onPick: (String?) -> Unit) {
    val navigator = LocalNavigator.current
    val title = stringResource(R.string.settings_model)
    val own = if (feature == null) help.model else help.features[feature.key]?.model
    val offered = remember(helpers) { helpers.flatMap { helper -> helper.offered.map { it to helper.machine.label } }.groupBy { (model, _) -> HelperModels.key(model) } }
    // What is used without a choice here: the one for everything, or each computer's own default.
    val follows = feature != null && !feature.quick && help.model != null
    val usual = helpers.map { if (follows) it.model(feature, help.model)?.name else it.automatic(feature) }.distinct()
    val automatic = usual.singleOrNull()?.let { stringResource(if (follows) R.string.settings_help_rest_named else R.string.settings_help_automatic_named, it) }
        ?: stringResource(if (follows) R.string.settings_help_rest else R.string.settings_help_automatic)
    val shown = own?.let { offered[it]?.first()?.first?.name ?: it.substringAfter('/') }
    val missing = helpers.filter { own != null && offered[own]?.any { (_, label) -> label == it.machine.label } != true }.map { it.machine.label }
    val retained = remember(helpers) {
        helpers.flatMap { helper ->
            val cleanup = helper.machine.connection.textModel()?.key
            helper.offered.filter { it.driver == "codex" && HelperModels.key(it) != cleanup }
        }.groupBy(HelperModels::key, CatalogModel::provider).mapValues { it.value.distinct() }
    }
    val choices = listOf(
        Choice("", automatic, if (follows) null else stringResource(if (if (feature == null) helpers.any { it.machine.connection.textModel() != null } else helpers.any { it.textModel(feature, WritingHelp()) != null }) R.string.settings_help_text_model_choice else if (feature?.quick == true) R.string.settings_help_quick else R.string.settings_help_default)),
    ) + offered.map { (key, places) ->
        val model = places.first().first
        val provider = if (places.size < helpers.size) stringResource(R.string.settings_help_only_on, model.provider, listed(places.map { it.second })) else model.provider
        val keeps = retained[key].orEmpty()
        val description = when {
            keeps.isEmpty() -> provider
            keeps.singleOrNull() == provider -> stringResource(R.string.settings_help_keeps_chats, provider)
            else -> "$provider\n${stringResource(R.string.settings_help_keeps_chats, listed(keeps))}"
        }
        Choice(key, model.name, description)
    }
    val leftOut = remember(helpers) { helpers.flatMap { helper -> helper.catalog.providers.filter { it.problem == null && it.models.isNotEmpty() && !HelperModels.writes(it) } }.map { it.name }.distinct() }
    val note = if (leftOut.isEmpty()) null else stringResource(R.string.settings_help_left_out, listed(leftOut))
    val keeping = retained[own ?: help.model.takeIf { follows }].orEmpty()
    val detail = listOfNotNull(
        if (feature == null) null else stringResource(if (own == null) R.string.settings_help_inherited else R.string.settings_help_own),
        if (missing.isEmpty()) null else stringResource(R.string.settings_help_missing, listed(missing)),
        if (keeping.isEmpty()) null else stringResource(R.string.settings_help_keeps_chats, listed(keeping)),
    ).joinToString("\n").ifEmpty { null }
    LinkRow(
        title, shown ?: automatic, detail, offered.isNotEmpty() || own != null, modifier,
    ) { navigator.sheet { close -> SearchPicker(title, choices, own.orEmpty(), note) { onPick(it.ifEmpty { null }); close() } } }
    if (feature != null) Reveal(own != null) { ValueRow(stringResource(R.string.settings_help_reset_model), automatic) { onPick(null) } }
}

@Composable
internal fun DefaultEffort(help: WritingHelp, set: ((WritingHelp) -> WritingHelp) -> Unit) {
    EffortRow(null, help, Modifier.spot(Spot.HelpEffort)) { effort -> set { it.copy(effort = effort ?: HelpEffort.Snappy) } }
}

@Composable
private fun EffortRow(feature: SmartFeature?, help: WritingHelp, modifier: Modifier = Modifier, onPick: (HelpEffort?) -> Unit) {
    val levels = listOf(
        Choice<HelpEffort?>(HelpEffort.Snappy, stringResource(HelpEffort.Snappy.title), stringResource(R.string.settings_help_snappy_detail)),
        Choice<HelpEffort?>(HelpEffort.Balanced, stringResource(HelpEffort.Balanced.title)),
        Choice<HelpEffort?>(HelpEffort.Thorough, stringResource(HelpEffort.Thorough.title), stringResource(R.string.settings_help_thorough_detail)),
    )
    val title = stringResource(R.string.settings_help_effort)
    if (feature == null) return PickRow(title, levels, help.effort, modifier = modifier, onPick = onPick)
    // What it does without a choice of its own.
    val usual = help.copy(features = emptyMap()).effort(feature)
    val steady = feature.quick || feature == SmartFeature.Recap
    val follow = Choice<HelpEffort?>(
        null, stringResource(if (steady) R.string.settings_help_automatic_named else R.string.settings_help_rest_named, stringResource(usual.title)),
        if (steady) stringResource(R.string.settings_help_often) else null,
    )
    val own = help.features[feature.key]?.effort
    PickRow(title, listOf(follow) + levels, own, note = stringResource(if (own == null) R.string.settings_help_inherited else R.string.settings_help_own), modifier = modifier, open = false, onPick = onPick)
    Reveal(own != null) { ValueRow(stringResource(R.string.settings_help_reset_effort), stringResource(usual.title)) { onPick(null) } }
}

/** What help was used for lately, and the threads earlier versions left on the computers while there are any. */
@Composable
private fun Used(helpers: List<Helper>) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val graph = LocalGraph.current
    val uses by graph.prefs.state(DevicePrefs.helpUses)
    val ids = helpers.map { it.machine.id }
    var reads by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf(false) }
    var old by remember(ids) { mutableStateOf<Map<Machine, List<ThreadShell>>>(emptyMap()) }
    LaunchedEffect(ids, reads) {
        val all = coroutineScope { helpers.map { helper -> async { helper.machine to attempt { helper.machine.connection.oldHelperThreads() } } }.awaitAll() }
        old = all.mapNotNull { (machine, threads) -> threads.getOrNull()?.ifEmpty { null }?.let { machine to it } }.toMap()
    }
    HelperUsageRows(uses, helpers.map { it.machine })
    val total = old.values.sumOf { it.size }
    if (total == 0) return
    AskRow(
        stringResource(R.string.settings_help_remove), stringResource(R.string.settings_help_remove_title), stringResource(R.string.settings_remove_item),
        detail = pluralStringResource(R.plurals.settings_help_remove_detail, total, total, listed(old.keys.map { it.label })), enabled = !removing,
    ) {
        removing = true
        graph.scope.launch {
            // Read again, because a row can have been on screen for long.
            val left = old.entries.sumOf { (machine, shown) ->
                val threads = attempt { machine.connection.oldHelperThreads() }.getOrElse { return@sumOf shown.size }
                threads.count { thread -> attempt { machine.connection.dispatch("thread.delete") { put("threadId", thread.id) } }.isFailure }
            }
            if (left > 0) navigator.toast(resources.getQuantityString(R.plurals.settings_help_remove_failed, left, left))
            removing = false
            reads++
        }
    }
}
