package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.workflowChanges
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Only offer replacement after the comparison for this exact pair of files is ready. */
@Composable
internal fun WorkflowDiff(title: String, before: String, after: String, ready: @Composable () -> Unit = {}) {
    key(before, after) {
        Text(title, Vita.type.label)
        val lines = produceState<List<DiffLine>?>(null) {
            value = withContext(Dispatchers.Default) { workflowChanges(before, after) }
        }.value
        if (lines == null) {
            Text(say(R.string.thread_loading), Vita.type.small, color = Vita.colors.muted)
        } else {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                items(lines) { line ->
                    val color = if (line.change == Change.Add) Vita.colors.mint else Vita.colors.rose
                    Row(Modifier.fillMaxWidth().background(color.copy(alpha = 0.1f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text("${line.change.marker} ${line.number}", Vita.type.code, Modifier.padding(end = 12.dp), color)
                        SelectionContainer {
                            Text(line.text.replace('\r', '␍').ifEmpty { "↵" }, Vita.type.code)
                        }
                    }
                }
            }
            ready()
        }
    }
}
