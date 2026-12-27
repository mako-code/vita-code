package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.play.FindPicture
import dev.mako.vita.code.ui.play.grow.about
import dev.mako.vita.code.ui.play.grow.title
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.play.Family
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.Growth

@Composable
internal fun FindsRow(growth: Growth) {
    val open = openSettings()
    val title = stringResource(Family.Finds.title)
    val finds = growth.finds
    if (finds.isEmpty()) {
        ValueRow(title, note = stringResource(R.string.room_empty))
    } else {
        val latest = Finds.of(finds.maxBy { it.value }.key)?.title
        OpenRow(title, fraction(finds.size, Finds.all.size), note = latest?.let { stringResource(it) }) { open(SettingsPages.Finds, null, it) }
    }
}

@Composable
internal fun FindsPage(onBack: (() -> Unit)?) {
    val growth = petGrowth()
    val found = remember(growth.finds) { growth.finds.entries.sortedByDescending { it.value } }
    SettingPage(stringResource(Family.Finds.title), onBack) {
        if (found.isEmpty()) item("empty") { Text(stringResource(R.string.room_empty), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted) }
        found.chunked(6).forEachIndexed { index, group ->
            section("finds-$index") {
                group.forEach { (id, day) ->
                    val find = Finds.of(id) ?: return@forEach
                    Row(
                        Modifier.cardRow(RowEdge).fillMaxWidth().padding(horizontal = RowEdge, vertical = 14.dp).semantics(mergeDescendants = true) { },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FindPicture(find.id, Modifier.size(48.dp))
                        Column(Modifier.weight(1f).padding(start = 16.dp)) {
                            Text(stringResource(find.title), Vita.type.row)
                            Text(description(find.about), Vita.type.value, Modifier.padding(top = 2.dp), color = Vita.colors.muted)
                            Text(dateOf(day), Vita.type.label, Modifier.padding(top = 6.dp), color = Vita.colors.muted)
                        }
                    }
                }
            }
        }
    }
}
