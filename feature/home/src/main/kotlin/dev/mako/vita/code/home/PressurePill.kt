package dev.mako.vita.code.home

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.pressureAbout
import dev.mako.vita.code.ui.pressureTitle
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HidePressure
import dev.mako.vita.protocol.PressureKind

internal fun summary(notes: List<PressureNote>): String {
    val only = notes.singleOrNull()
    if (only != null) return pressureTitle(only.kinds[0], only.machine)
    val sentence = when (notes.map { it.kinds[0] }.distinct().singleOrNull()) {
        PressureKind.Memory -> R.plurals.home_pressure_memory_many
        PressureKind.Disk -> R.plurals.home_pressure_disk_many
        PressureKind.Io -> R.plurals.home_pressure_io_many
        PressureKind.Cpu -> R.plurals.home_pressure_cpu_many
        null -> R.plurals.home_pressure_many
    }
    return sayCount(sentence, notes.size)
}

/** The computers in trouble, each named where the page begins. A touch leads to what is known about it, and one that was put away stays quiet until its trouble is over. */
@Composable
internal fun PressureRows(notes: List<PressureNote>, parts: HomeParts, modifier: Modifier = Modifier) = Column(modifier.fillMaxWidth().animateContentSize(Springs.spatial())) {
    notes.forEach { note -> key(note.environmentId) { PressureRow(note, parts) } }
}

@Composable
private fun PressureRow(note: PressureNote, parts: HomeParts) {
    val kind = note.kinds.first()
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }
            .press { parts.navigator.showPressure(parts.store, parts.actions) }.background(Vita.colors.raised, Shapes.field).heightIn(min = 56.dp).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(HomeIcons.Warning, size = 20.dp, color = Vita.colors.amber)
        Column(Modifier.weight(1f).padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(pressureTitle(kind, note.machine), Vita.type.label)
            Text(pressureAbout(kind, note.pressure), Vita.type.small, color = Vita.colors.muted, maxLines = 3)
            Box(Modifier.heightIn(min = 48.dp).press { parts.navigator.open(Route.Environment(note.environmentId)) }, contentAlignment = Alignment.CenterStart) {
                Text(stringResource(R.string.home_pressure_health), Vita.type.label, color = Vita.colors.iris)
            }
        }
        IconButton(Icons.Close, stringResource(R.string.home_pressure_hide_until), tint = Vita.colors.muted) { parts.actions.hidePressure(listOf(note), HidePressure.UntilClear) }
    }
}

internal fun Navigator.showPressure(store: HomeStore, actions: HomeActions) = sheet { close ->
    val state by store.state.collectAsStateWithLifecycle()
    val notes = state.pressure
    SheetBody(if (notes.isEmpty()) stringResource(R.string.home_pressure_clear_title) else summary(notes)) {
        LazyColumn(Modifier.weight(1f, fill = false)) {
            for (note in notes) {
                items(note.kinds, key = { "${note.environmentId}:$it" }) { kind ->
                    Column(Modifier.padding(start = 4.dp, end = 4.dp, bottom = 12.dp)) {
                        if (notes.size > 1 || note.kinds.size > 1) Text(pressureTitle(kind, note.machine), Vita.type.row, Modifier.padding(bottom = 4.dp))
                        Text(pressureAbout(kind, note.pressure), Vita.type.body, color = Vita.colors.muted)
                    }
                }
                // Shared processes have no thread, and several of them can have the same name.
                itemsIndexed(note.agents, key = { index, agent -> "${note.environmentId}:${agent.threadId ?: "shared:$index"}" }) { _, agent ->
                    ValueRow(
                        agent.name, agent.usage, Modifier.widened(), trailing = if (!agent.movable && !agent.stoppable) null else ({
                            Row {
                                if (agent.movable) IconButton(HomeIcons.Handoff, stringResource(R.string.home_move_agent, agent.name), tint = Vita.colors.muted) {
                                    close()
                                    actions.continueElsewhere(note.environmentId, checkNotNull(agent.threadId))
                                }
                                if (agent.stoppable) IconButton(Icons.Stop, stringResource(R.string.home_stop_agent, agent.name), tint = Vita.colors.rose) { actions.forceStop(note.environmentId, agent) }
                            }
                        }),
                        onClick = agent.threadId?.let { id -> { close(); open(Route.Thread(note.environmentId, id, agent.name)) } },
                    )
                }
            }
        }
        if (notes.isNotEmpty()) {
            Text(stringResource(R.string.home_hide), Vita.type.label, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 8.dp), color = Vita.colors.muted)
            Column(Modifier.widened()) {
                fun hide(how: HidePressure) {
                    close()
                    actions.hidePressure(notes, how)
                }
                if (notes.all { it.pressure.knowsEpisodes }) ValueRow(stringResource(R.string.home_pressure_until)) { hide(HidePressure.UntilClear) }
                ValueRow(pluralStringResource(R.plurals.home_pressure_hours, 1, 1)) { hide(HidePressure.Hour) }
                ValueRow(stringResource(R.string.home_tomorrow)) { hide(HidePressure.Tomorrow) }
            }
        } else {
            Box(Modifier.padding(4.dp)) { Text(stringResource(R.string.home_pressure_clear), Vita.type.body, color = Vita.colors.muted) }
        }
    }
}
