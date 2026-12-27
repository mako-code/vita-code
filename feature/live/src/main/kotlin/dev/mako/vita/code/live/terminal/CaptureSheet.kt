package dev.mako.vita.code.live.terminal

import dev.mako.vita.code.ui.Shapes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.R
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.TerminalContextMax

/** Chooses which of the visible lines go along with the next message. */
@Composable
internal fun CaptureSheet(text: String, onAttach: (from: Int, to: Int, text: String) -> Unit) {
    val lines = remember(text) { text.trimEnd('\n').split('\n') }
    var range by remember { mutableStateOf(lines.indices) }
    var anchor by remember { mutableStateOf<Int?>(null) }
    val chosen = remember(range) { lines.subList(range.first, range.last + 1).joinToString("\n") }
    val tooLong = chosen.length > TerminalContextMax
    SheetBody(stringResource(R.string.live_terminal_output)) {
        Text(
            when {
                tooLong -> stringResource(R.string.live_lines_too_many)
                anchor != null -> stringResource(R.string.live_lines_pick_last)
                range == lines.indices -> stringResource(R.string.live_lines_pick)
                else -> stringResource(R.string.live_lines_range, "${range.first + 1}", "${range.last + 1}")
            },
            Vita.type.small, Modifier.padding(start = 4.dp, bottom = 12.dp), color = if (tooLong) Vita.colors.rose else Vita.colors.muted,
        )
        LazyColumn(Modifier.weight(1f, fill = false).clip(Shapes.tile)) {
            itemsIndexed(lines, contentType = { _, _ -> "line" }) { index, line ->
                val on = index in range
                val spoken = stringResource(R.string.live_line, "${index + 1}", line)
                Row(
                    Modifier.fillMaxWidth()
                        .semantics(mergeDescendants = true) {
                            selected = on
                            contentDescription = spoken
                        }
                        .touchRow(inset = 0.dp, covered = true) {
                            val first = anchor
                            range = if (first == null) index..index else minOf(first, index)..maxOf(first, index)
                            anchor = if (first == null) index else null
                        }
                        .background(if (on) Vita.colors.lifted else Vita.colors.ground)
                        .heightIn(min = 48.dp).padding(horizontal = 4.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${index + 1}", Vita.type.code.copy(textAlign = TextAlign.End), Modifier.widthIn(min = 26.dp), color = Vita.colors.faint)
                    Text(line.ifEmpty { " " }, Vita.type.code, Modifier.weight(1f), color = if (on) Vita.colors.ink else Vita.colors.muted)
                }
            }
        }
        Button(stringResource(R.string.live_attach_to_message), Modifier.fillMaxWidth().padding(top = 16.dp), enabled = chosen.isNotBlank() && !tooLong) {
            onAttach(range.first + 1, range.last + 1, chosen)
        }
    }
}
