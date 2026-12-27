package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.coroutines.delay

/** A sheet whose title, words and rows all start on the screen's margin. */
@Composable
internal fun Panel(title: String, detail: String? = null, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp)) {
        Text(title, Vita.type.title, Modifier.padding(horizontal = 24.dp).semantics { heading() }, maxLines = 2)
        if (detail != null) Text(detail, Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, top = 2.dp), color = Vita.colors.muted)
        Box(Modifier.padding(top = 12.dp))
        content()
    }
}

@Composable
internal fun Note(text: String, modifier: Modifier = Modifier, color: Color = Vita.colors.muted) =
    Text(text, Vita.type.body, modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = color)

/** A word that does something, for rows and lines where a button would shout. */
@Composable
internal fun Word(text: String, modifier: Modifier = Modifier, color: Color = Vita.colors.ink, enabled: Boolean = true, onClick: () -> Unit) {
    Box(modifier.press(enabled, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        Text(text, Vita.type.label, color = if (enabled) color else Vita.colors.faint, maxLines = 1)
    }
}

/** Rows in the shape of what is coming, shown only when it takes a while. */
@Composable
internal fun LoadingRows(count: Int = 3, height: Int = 44) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(150)
        late = true
    }
    if (late) Column { repeat(count) { Skeleton(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp).heightIn(min = height.dp)) } }
}
