package dev.mako.vita.code.settings

import android.icu.text.MeasureFormat
import android.icu.util.MeasureUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.protocol.Scope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The settings apply to the named computer, including its other clients. Never change them on
 * connection, and never write back a superseded copy of its background activity settings. */
@Composable
internal fun ProviderActivityRows(machine: Machine, activity: ProviderActivitySettings) {
    val graph = LocalGraph.current
    val scope = remember(graph) { SettingsScope.of(graph) }
    val navigator = LocalNavigator.current
    val resources = LocalResources.current
    val policy = machine.policy
    val editable = machine.may(Scope.SettingsWrite) && machine.may(Scope.ProvidersManage)
    fun allowed(key: String): Boolean = editable && activity.affected(key).none { policy?.locks(it) == true }

    fun save(patch: JsonObject?) {
        val key = patch?.keys?.singleOrNull() ?: return
        val host = machine.connection
        val latest = scope.state.value.available.find { it.connection === host }
        val live = latest?.copy(link = host.link.value, config = host.config.value, granted = host.scopes.value)
        val fields = activity.affected(key)
        if (live == null || !live.ready || !live.may(Scope.SettingsWrite) || !live.may(Scope.ProvidersManage) ||
            fields.any { live.policy?.locks(it) == true || live.settings[it] != machine.settings[it] || latest.settings[it] != machine.settings[it] }) {
            navigator.toast(resources.getString(R.string.settings_activity_changed))
            return
        }
        scope.writeTo(machine.id, patch)
    }

    activity.updates?.let { on ->
        SwitchRow(stringResource(R.string.settings_activity_updates), on, enabled = allowed(AutoUpdate)) {
            save(change(AutoUpdate, JsonPrimitive(it)))
        }
    }
    activity.interval?.let { current ->
        val off = stringResource(R.string.settings_off)
        val choices = remember(current, off) {
            listOf(0L, 60000L, 300000L, 900000L, 1800000L, 3600000L, current).distinct().sorted().map {
                val label = when {
                    it == 0L -> off
                    it % 60000L == 0L -> span(it)
                    it % 1000L == 0L -> measured(MeasureFormat.FormatWidth.SHORT, listOf(MeasureUnit.SECOND to it / 1000L))
                    else -> measured(MeasureFormat.FormatWidth.SHORT, listOf(MeasureUnit.MILLISECOND to it))
                }
                Choice(it, label)
            }
        }
        val field = activity.intervalPatch(current)!!.keys.single()
        PickRow(stringResource(R.string.settings_activity_checks), choices, current, enabled = allowed(field), open = false) {
            save(activity.intervalPatch(it))
        }
    }
    activity.pauseOnBattery?.let { on ->
        SwitchRow(stringResource(R.string.settings_activity_pause), on, stringResource(R.string.settings_activity_power, machine.label),
            enabled = allowed("backgroundActivity")) { save(activity.pausePatch(it)) }
    }
    activity.compaction?.let { current ->
        val options = listOfNotNull(
            Choice("onReturn", stringResource(R.string.settings_activity_return)),
            Choice("beforeCacheExpires", stringResource(R.string.settings_activity_cache)),
            Choice("off", stringResource(R.string.settings_fold_never)).takeIf { activity.compactPatch("off") != null },
        )
        PickRow(stringResource(R.string.settings_activity_compact), options, current, enabled = allowed("idleCompaction"), open = false) {
            save(activity.compactPatch(it))
        }
    }
    if (!editable) Explain(stringResource(R.string.settings_read_only))
    else if (policy != null && listOf(AutoUpdate, "idleCompaction", "backgroundActivity").any { !allowed(it) }) {
        Explain(stringResource(R.string.settings_managed_by, policy.organization))
    }
}
