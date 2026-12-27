package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.Scope

/** The step that is missing before any computer can write. */
internal sealed interface HelpSetup {
    /** Connections are still being made. */
    data object Wait : HelpSetup
    data object Pair : HelpSetup
    data class Reach(val id: String, val label: String) : HelpSetup

    /** What a phone may do there is given when it is paired. */
    data class Allow(val label: String) : HelpSetup
    data class Agent(val label: String) : HelpSetup
}

/** The one that is nearest to work decides, so that there is one next step and not a list. */
internal fun helpSetup(machines: List<Machine>): HelpSetup {
    if (machines.any { it.pending }) return HelpSetup.Wait
    val ready = machines.filter { it.ready }
    ready.find { it.granted == null || it.may(Scope.OrchestrationOperate) }?.let { return HelpSetup.Agent(it.label) }
    ready.firstOrNull()?.let { return HelpSetup.Allow(it.label) }
    return machines.firstOrNull()?.let { HelpSetup.Reach(it.id, it.label) } ?: HelpSetup.Pair
}

/** Leads to the step that failed. [agents] says what the agents of a connected computer lack. */
@Composable
internal fun HelpSetupRow(setup: HelpSetup, agents: String?) {
    val navigator = LocalNavigator.current
    val open = openSettings()
    val nobody = stringResource(R.string.settings_help_nobody)
    when (setup) {
        HelpSetup.Wait -> ValueRow(stringResource(R.string.settings_link_connecting))
        HelpSetup.Pair -> LinkRow(nobody, detail = stringResource(R.string.settings_help_nobody_detail)) { navigator.open(Route.Pair()) }
        is HelpSetup.Allow -> LinkRow(nobody, detail = stringResource(R.string.settings_help_allow, setup.label)) { navigator.open(Route.Pair()) }
        is HelpSetup.Reach -> LinkRow(nobody, detail = stringResource(R.string.settings_help_reach, setup.label)) { open(SettingsPages.Computer + setup.id, null, null) }
        is HelpSetup.Agent -> LinkRow(nobody, detail = agents) { open(SettingsPages.Providers, null, null) }
    }
}

/** A computer the sample can be written on, and what would write it there. */
internal class SamplePlace(val machine: Machine, val writer: String?)

/** Shows what writes now and, when asked, has it polish one sentence of ours. Nothing of the user's is sent. */
@Composable
internal fun HelpSampleRows(places: List<SamplePlace>, allowed: Boolean) {
    val smart = LocalGraph.current.smart
    val open = openSettings()
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val place = places.find { it.machine.id == picked } ?: places.firstOrNull() ?: return
    if (places.size > 1) PickRow(stringResource(R.string.settings_help_sample_on), places.map { Choice(it.machine.id, it.machine.label) }, place.machine.id, open = false) { picked = it }
    ValueRow(stringResource(R.string.settings_help_writer), place.writer ?: stringResource(R.string.settings_help_writer_none))
    val key = "settings-sample/${place.machine.id}"
    var task by remember(smart, key) { mutableStateOf(smart.task(key)) }
    // How many answers there were before this one. Those may be from another model, or from an earlier visit.
    var before by remember(key, place.writer) { mutableStateOf<Int?>(null) }
    val asked = before != null
    DisposableEffect(smart, key, place.writer) { onDispose { if (task.running) smart.cancel(key) } }
    val sample = stringResource(R.string.settings_help_sample_text)
    val polish = stringResource(R.string.settings_help_polish)
    val running = asked && task.running
    ValueRow(
        stringResource(R.string.settings_help_sample), if (running) stringResource(R.string.settings_help_sample_stop) else null, Modifier.spot(Spot.HelpSample), enabled = allowed && place.writer != null,
        note = if (allowed) stringResource(R.string.settings_help_sample_detail, place.machine.label) else stringResource(R.string.settings_help_sample_off, polish), noteBelow = true,
    ) {
        if (running) smart.cancel(key) else {
            before = task.finished
            task = smart.polishTask(key, sample, place.machine.id, null)
        }
    }
    Column(Modifier.cardRow(RowEdge).fillMaxWidth().padding(horizontal = RowEdge, vertical = 13.dp)) {
        Text(stringResource(R.string.settings_help_sample_before), Vita.type.small, color = Vita.colors.muted)
        Text(sample, Vita.type.body, Modifier.padding(top = 2.dp))
        val error = task.error.takeIf { asked && !running }
        val result = task.text.takeIf { !running && error == null && before.let { it != null && task.finished > it } }
        Reveal(running || result != null) {
            Text(stringResource(if (running) R.string.settings_help_sample_working else R.string.settings_help_sample_after), Vita.type.small, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.muted)
            if (result != null) Text(result, Vita.type.body, Modifier.padding(top = 2.dp))
        }
        if (error != null) Text(error, Vita.type.small, Modifier.padding(top = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
    }
    if (place.writer == null || asked && !running && task.error != null) {
        if (place.machine.ready) LinkRow(stringResource(R.string.settings_help_check_agents)) { open(SettingsPages.Providers, null, null) }
        else LinkRow(stringResource(R.string.settings_help_check_computer, place.machine.label)) { open(SettingsPages.Computer + place.machine.id, null, null) }
    }
}
