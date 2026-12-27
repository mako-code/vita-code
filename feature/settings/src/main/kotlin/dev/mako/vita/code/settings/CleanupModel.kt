package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.HelperModels
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal const val Cleanup = "speechPostProcessingModelSelection"

/** A computer-wide preference, never changed by selecting a writing helper or sending a prompt. */
internal fun Machine.offersCleanup(): Boolean =
    (granted == null || may(Scope.OrchestrationOperate)) && connection.descriptor.value?.has("freshContext") == true &&
        Cleanup in settings && (settings[Cleanup].obj() != null || config?.providers.orEmpty().any(HelperModels::canGenerate) ||
        settings.services(ServiceGroup.Writing).any { it.enabled })

internal fun Machine.mayChangeCleanup(): Boolean =
    ready && offersCleanup() && may(Scope.SettingsWrite) && policy?.locks(Cleanup) != true

private fun Machine.stillOffers(previous: Machine, choice: CatalogModel?): Boolean {
    if (!mayChangeCleanup() || settings[Cleanup] != previous.settings[Cleanup]) return false
    if (choice == null) return settings["textGenerationModelSelection"] == previous.settings["textGenerationModelSelection"]
    val current = config?.providers?.firstOrNull { it.instanceId == choice.instanceId } ?: return false
    val before = previous.config?.providers?.firstOrNull { it.instanceId == choice.instanceId } ?: return false
    // Usage counters and diagnostics can change during the confirmation without changing the model.
    return before.driver == current.driver && before.auth == current.auth && HelperModels.canGenerate(current) &&
        (before.models == current.models || current.models.any { it.slug == choice.slug })
}

@Composable
internal fun CleanupModelRow(machine: Machine, offered: List<CatalogModel>, scope: SettingsScope) {
    val resources = LocalResources.current
    val navigator = LocalNavigator.current
    val options = remember(machine.config, offered) {
        val supported = machine.config?.providers.orEmpty().filter(HelperModels::canGenerate).mapTo(HashSet()) { it.instanceId }
        offered.filter { it.instanceId in supported }.associateBy(HelperModels::key)
    }
    val current = machine.settings[Cleanup].obj()
    val key = current?.let { "${it["instanceId"].str()}/${it["model"].str()}" }.orEmpty()
    val title = stringResource(R.string.settings_cleanup_model)
    val default = stringResource(R.string.settings_cleanup_default)
    val follows = HelperModels.textModel(machine.config, followDefault = true)
    val selected = if (current == null) follows?.name ?: default else options[key]?.name ?: current["model"].str()
    val detail = stringResource(R.string.settings_cleanup_detail, machine.label)
    val services = remember(machine.settings["textGenerators"], machine.granted, machine.policy) {
        machine.settings.services(ServiceGroup.Writing)
            .filter { it.enabled && machine.canEdit(it.group, it.id) }.associateBy { "@${it.id}" }
    }
    if (options.isEmpty() && current == null && services.isEmpty()) return
    val enabled = machine.mayChangeCleanup()
    LinkRow(title, selected, if (enabled) detail else "$detail\n${stringResource(R.string.settings_cleanup_read_only)}", enabled) {
        val choices = listOf(Choice("", default, follows?.name)) + options.map { (id, model) ->
            Choice(id, model.name, model.provider)
        } + services.map { (id, service) -> Choice(id, service.name, service.host) }
        navigator.sheet { close ->
            SearchPicker(title, choices, key, detail) { choice ->
                close()
                if (choice == key) return@SearchPicker
                val service = services[choice]
                if (service != null) {
                    navigator.sheet { done -> ServiceModels(machine, service, back = done, close = done) }
                    return@SearchPicker
                }
                val model = options[choice]
                val name = model?.let { "${it.name} · ${it.provider}" } ?: default
                navigator.confirmCleanup(resources, scope, machine, name, model?.instanceId, model?.slug) {
                    it.stillOffers(machine, model)
                }
            }
        }
    }
}

internal fun Navigator.confirmCleanup(
    resources: Resources,
    scope: SettingsScope,
    machine: Machine,
    name: String,
    instance: String?,
    model: String?,
    compatible: (Machine) -> Boolean,
) {
    confirm(
        resources.getString(R.string.settings_cleanup_confirm, machine.label),
        resources.getString(R.string.settings_cleanup_effect, name),
        resources.getString(R.string.settings_save),
        danger = false,
    ) {
        val live = scope.live(machine)
        if (live == null || !compatible(live)) toast(resources.getString(R.string.settings_cleanup_changed))
        else scope.writeTo(machine.id, buildJsonObject {
            put(Cleanup, if (instance == null || model == null) JsonNull else buildJsonObject {
                put("instanceId", instance)
                put("model", model)
            })
        })
    }
}
