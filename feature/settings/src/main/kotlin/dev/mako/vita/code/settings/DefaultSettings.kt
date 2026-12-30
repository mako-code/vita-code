package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.protocol.HelperModels
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.optionValues
import dev.mako.vita.protocol.str
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val Overrides = "projectSettingsOverrides"
internal const val TitleInstructionsKey = "threadTitleInstructions"
internal const val BaseFolderKey = "addProjectBaseDirectory"
internal const val KeepPullsKey = "sidebarAutoSettleKeepPullRequests"

/** The models a computer starts from. A project can have its own, except for the fallback. */
/** [writes] is for models that write a text apart from a thread, and [services] for those a text service can write as well. */
internal enum class ModelSetting(val key: String, val title: Int, val detail: Int, val unset: Int, val spot: Spot, val writes: Boolean = false, val services: Boolean = false) {
    Default("defaultModelSelection", R.string.settings_default_model, R.string.settings_default_model_detail, R.string.settings_help_automatic, Spot.DefaultModel),
    Fallback("fallbackModelSelection", R.string.settings_default_fallback, R.string.settings_default_fallback_detail, R.string.settings_help_none, Spot.FallbackModel),
    Text("textGenerationModelSelection", R.string.settings_default_text, R.string.settings_default_text_detail, R.string.settings_help_automatic, Spot.TextModel, writes = true, services = true),
    Writer("sourceControlWriterModelSelection", R.string.writing_model, R.string.writing_model_detail, R.string.writing_model_unset, Spot.WritingModel, writes = true, services = true),

    /** Reads the checkout over many steps, which a text service can't do, nor every agent. */
    Guide("reviewGuideModelSelection", R.string.writing_guide_model, R.string.writing_guide_model_detail, R.string.writing_guide_model_unset, Spot.GuideModel, writes = true),
}

private const val AutomaticAgent = "codex"
private const val AutomaticSlug = "gpt-6-luna"

/** The text model has no null. With this, its own default, a server takes another agent where Codex can't run. */
internal val AutomaticText: JsonObject =
    WireJson.parseToJsonElement("""{"instanceId":"$AutomaticAgent","model":"$AutomaticSlug","options":[{"id":"reasoningEffort","value":"low"}]}""").obj()!!

private fun JsonElement?.selection(): ModelSelection? =
    obj()?.let { runCatching { WireJson.decodeFromJsonElement(ModelSelection.serializer(), it) }.getOrNull() }

/** Older servers write the options of a model in another form. */
internal fun sameModel(a: ModelSelection?, b: ModelSelection?): Boolean =
    if (a == null || b == null) a == b
    else a.instanceId == b.instanceId && a.model == b.model && optionValues(a.options) == optionValues(b.options)

/** A server that doesn't know a setting leaves it out. A project needs one that keeps values for projects as well. */
internal fun SettingsTarget.knows(key: String): Boolean =
    key in stored && (projectId == null || (key in ProjectSettingKeys && Overrides in stored))

internal fun ScopeState.know(key: String): Boolean = targets.isNotEmpty() && targets.all { it.knows(key) }

/** A server without this capability would settle those threads all the same. */
internal fun ScopeState.offersKeepPulls(): Boolean =
    targets.any { it.effective["sidebarAutoSettleAfterDays"].long() != null } &&
        targets.all { target -> selected.find { it.id == target.environmentId }?.config.can("threadAutoSettlementScope") }

/** One computer or checkout, with the accounts and models it has. */
internal class ModelPlace(val target: SettingsTarget, val machine: Machine) {
    private val project = target.projectId?.let { machine.projects[it] }
    private val all by lazy { ModelCatalog.of(machine.config, target.projectId, project?.workspaceRoot) }
    private val writers by lazy { ModelCatalog.of(machine.config?.writing(), target.projectId, project?.workspaceRoot) }
    private val guides by lazy { ModelCatalog.of(machine.config?.writing { it.investigatesCheckout }, target.projectId, project?.workspaceRoot) }

    fun catalog(setting: ModelSetting): ModelCatalog = if (setting == ModelSetting.Guide) guides else if (setting.writes) writers else all

    fun owns(setting: ModelSetting): Boolean = setting.key in target.overrides

    /** The selection in force, or null while the setting stands as it came. */
    fun saved(setting: ModelSetting): ModelSelection? {
        // Until a server has moved it, the default of a project is still on the project itself.
        val old = project?.defaultModelSelection
        if (setting == ModelSetting.Default && old != null && !owns(setting) && target.stored["projectSettingsFolded"].bool() != true) return old
        val now = target.effective[setting.key].selection()
        return now.takeUnless { setting == ModelSetting.Text && sameModel(it, AutomaticText.selection()) }
    }

    fun services(): List<RemoteService> = machine.settings.services(ServiceGroup.Writing)

    fun service(setting: ModelSetting, id: String?): RemoteService? =
        if (setting.services) services().find { it.id == id } else null

    fun name(setting: ModelSetting, selection: ModelSelection): String =
        if (service(setting, selection.instanceId) != null) selection.model.substringAfterLast('/')
        else all.model(selection)?.name ?: selection.model

    /** Which account it is, where that is a question. */
    fun account(setting: ModelSetting, selection: ModelSelection): String? {
        service(setting, selection.instanceId)?.let { return it.name }
        val provider = all.provider(selection.instanceId) ?: return null
        return provider.name.takeIf { all.providers.count { it.driver == provider.driver } > 1 }
    }

    /** Why the saved model can't run here now. */
    fun problem(setting: ModelSetting, turnedOff: String): String? {
        val now = saved(setting) ?: return null
        service(setting, now.instanceId)?.let { return if (it.enabled) null else turnedOff }
        // The accounts can come later than the settings.
        return if (all.providers.isEmpty()) null else all.problem(now)
    }

    /** Whether a model from the list of [shown] is here, too, on the same kind of account. */
    fun runs(setting: ModelSetting, selection: ModelSelection, shown: ModelPlace): Boolean {
        val here = service(setting, selection.instanceId)
        val there = shown.service(setting, selection.instanceId)
        if (here != null || there != null) return here != null && there != null && here.enabled && here.kind == there.kind && here.address == there.address
        val models = catalog(setting)
        val provider = models.provider(selection.instanceId) ?: return false
        if (provider.off || provider.driver != shown.catalog(setting).provider(selection.instanceId)?.driver) return false
        val model = models.model(selection) ?: return false
        return !model.hidden && model.unavailable == null
    }

    /** An older server can have another model as its default. There this one would be a choice, and a wrong one. */
    fun canBeAutomatic(): Boolean {
        val agent = machine.config?.providers?.find { it.instanceId == AutomaticAgent } ?: return true
        return !agent.enabled || agent.models.any { it.slug == AutomaticSlug }
    }
}

/** Only the agents and models that can write a text apart from a thread. */
private fun ServerConfig.writing(able: (ServerProvider) -> Boolean = { true }): ServerConfig = copy(providers = providers.filter { HelperModels.canGenerate(it) && able(it) }.map { provider ->
    provider.copy(
        models = provider.models.filter { it.writesText },
        folders = provider.folders.map { folder -> folder.copy(models = folder.models?.filter { it.writesText }) },
    )
})

internal fun ScopeState.modelPlaces(): List<ModelPlace> =
    targets.mapNotNull { target -> selected.find { it.id == target.environmentId }?.let { ModelPlace(target, it) } }

/** Whether these are still the same pairings, and may be written to. */
private fun SettingsScope.holds(places: List<ModelPlace>): Boolean {
    val now = state.value
    return now.mayWrite(places.map { it.machine.id }) && places.all { place ->
        now.available.any { it.connection === place.machine.connection && (place.target.projectId == null || place.target.projectId in it.projects) }
    }
}

@Composable
internal fun ScopeState.modelValue(setting: ModelSetting): String {
    val places = remember(this) { modelPlaces() }
    val saved = places.firstOrNull()?.saved(setting)
    return when {
        places.isEmpty() || places.any { !sameModel(it.saved(setting), saved) } -> stringResource(R.string.settings_mixed)
        saved == null -> stringResource(setting.unset)
        else -> places.first().name(setting, saved)
    }
}

@Composable
internal fun ModelSettingRow(setting: ModelSetting, state: ScopeState, scope: SettingsScope) {
    if (!state.know(setting.key)) return
    val navigator = LocalNavigator.current
    val places = remember(state) { state.modelPlaces() }
    val shown = places.firstOrNull() ?: return
    val saved = shown.saved(setting)
    val mixed = places.any { !sameModel(it.saved(setting), saved) }
    val organization = state.targets.lockedBy(setting.key)
    val turnedOff = stringResource(R.string.settings_turned_off)
    val problems = if (mixed) emptyList() else places.mapNotNull { place -> place.problem(setting, turnedOff)?.let { place.target.label to it } }
    val problem = problems.firstOrNull()?.let { (label, words) -> if (problems.size == places.size) words else stringResource(R.string.settings_help_on_computer, label, words) }
    val account = if (mixed || saved == null) null else shown.account(setting, saved)
    val detail = organization?.let { stringResource(R.string.settings_managed_by, it) } ?: problem
        ?: listOfNotNull(account, stringResource(setting.detail)).joinToString(" · ")
    LinkRow(stringResource(setting.title), state.modelValue(setting), detail, state.mayWrite() && organization == null, Modifier.spot(setting.spot)) {
        navigator.sheet { close -> ModelSettingSheet(setting, places, saved.takeUnless { mixed }, mixed, scope, close) }
    }
}

/** The model picker of the app, with what a setting can be besides a model above it. */
@Composable
private fun ModelSettingSheet(setting: ModelSetting, places: List<ModelPlace>, saved: ModelSelection?, mixed: Boolean, scope: SettingsScope, close: () -> Unit) {
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val shown = places.first()
    val changed = stringResource(R.string.settings_cleanup_changed)
    val told = remember { arrayOfNulls<String>(1) }

    fun write(value: JsonElement, to: List<ModelPlace> = places) {
        if (!scope.holds(places)) navigator.toast(changed)
        else if (to.isNotEmpty()) scope.write(change(setting.key, value), to.map { it.target })
    }

    /** Where the model isn't there, the choice made for that computer stays. */
    fun pick(selection: ModelSelection) {
        val (able, lacking) = places.partition { it.runs(setting, selection, shown) }
        write(WireJson.encodeToJsonElement(ModelSelection.serializer(), selection), able)
        // An option of the same model is no reason to say it again.
        val name = "${selection.instanceId}/${selection.model}"
        if (lacking.isNotEmpty() && told[0] != name) navigator.toast(resources.getString(R.string.settings_default_kept, listed(lacking.map { it.target.label }.distinct())))
        told[0] = name
    }

    val project = shown.target.projectId != null
    val extras = buildList {
        if (project && places.any { it.owns(setting) }) add(ModelExtra(stringResource(R.string.settings_default_inherit)) {
            // Except for the text model null is a value of its own for a project, so giving that one up is a request apart.
            if (setting == ModelSetting.Text) write(JsonNull)
            else if (!scope.holds(places) || !scope.reset(setOf(setting.key))) navigator.toast(changed)
        })
        val unset = !mixed && saved == null
        if (setting != ModelSetting.Text) add(ModelExtra(stringResource(setting.unset), chosen = unset) { write(JsonNull) })
        else if (!project && places.all { it.canBeAutomatic() }) add(ModelExtra(stringResource(setting.unset), chosen = unset) { write(AutomaticText) })
        if (setting.services) shown.services().filter { it.enabled && shown.machine.canEdit(it.group, it.id) }.forEach { service ->
            val current = saved?.takeIf { it.instanceId == service.id }
            add(ModelExtra(service.name, service.host.takeIf { it != service.name }, current != null) {
                navigator.sheet { done -> WritingServiceModels(shown.machine, service, current?.model) { done(); pick(ModelSelection(service.id, it)) } }
            })
        }
    }
    TaskModelSheet(shown.catalog(setting), saved, { pick(it) }, close, stringResource(setting.title), extras)
}

/** What a text service offers. Its models are asked for by the computer, never by the phone. */
@Composable
private fun WritingServiceModels(machine: Machine, service: RemoteService, chosen: String?, onPick: (String) -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    var models by remember { mutableStateOf<List<Choice<String>>?>(null) }
    LaunchedEffect(round) {
        models = null
        models = attempt { withTimeoutOrNull(30_000) { machine.writingModels(service.id) } }.getOrNull().orEmpty()
    }
    val choices = models
    if (!choices.isNullOrEmpty()) return SearchPicker(service.name, choices, chosen, service.host, onPick)
    ScrollableSettingSheet(service.name) {
        if (choices == null) Note(stringResource(R.string.settings_permissions_checking))
        else {
            Problem(stringResource(R.string.service_failed))
            Rows { ValueRow(stringResource(R.string.settings_pair_retry)) { round++ } }
        }
    }
}

/** Whether thread titles have anything to set here. */
internal fun ScopeState.offersTitles(): Boolean = know(ModelSetting.Text.key) || know(TitleInstructionsKey)

@Composable
internal fun TitleSettings(state: ScopeState, scope: SettingsScope) {
    ModelSettingRow(ModelSetting.Text, state, scope)
    if (state.know(TitleInstructionsKey)) DefaultText(Spot.TitleInstructions, TitleInstructionsKey, R.string.settings_default_titles_hint, false, state, scope)
}

/** Belongs to a whole computer, so it isn't there while a project is chosen. */
@Composable
internal fun BaseFolderSetting(state: ScopeState, scope: SettingsScope) {
    if (state.know(BaseFolderKey)) DefaultText(Spot.BaseFolder, BaseFolderKey, R.string.settings_default_base_hint, true, state, scope)
}

@Composable
private fun DefaultText(spot: Spot, key: String, hint: Int, singleLine: Boolean, state: ScopeState, scope: SettingsScope) =
    Column(Modifier.spot(spot).padding(top = 10.dp)) { DraftField(state, scope, key, stringResource(spot.title), stringResource(hint), singleLine) }

@Composable
internal fun ScopeState.titlesValue(): String = Shared.of(targets, TitleInstructionsKey).let { shared ->
    stringResource(if (shared.mixed) R.string.settings_mixed else if (shared.value.str().isNullOrBlank()) R.string.settings_help_none else R.string.settings_branch_custom)
}

@Composable
internal fun ScopeState.baseFolderValue(): String = Shared.of(targets, BaseFolderKey).let { shared ->
    if (shared.mixed) stringResource(R.string.settings_mixed) else shared.value.str()?.ifBlank { null } ?: "~/"
}

/** For auto-settle by age. It says nothing about threads whose pull request was merged. */
@Composable
internal fun KeepPullsRow(state: ScopeState, scope: SettingsScope) = Reveal(state.offersKeepPulls()) {
    val shared = Shared.of(state.targets, KeepPullsKey)
    val organization = state.targets.lockedBy(KeepPullsKey)
    SwitchRow(
        stringResource(R.string.settings_settle_keep), if (shared.mixed) null else shared.value.bool() ?: false,
        organization?.let { stringResource(R.string.settings_managed_by, it) } ?: stringResource(R.string.settings_settle_keep_detail),
        state.mayWrite() && organization == null, Modifier.spot(Spot.SettleKeepPulls),
    ) { scope.write(change(KeepPullsKey, JsonPrimitive(it))) }
}
