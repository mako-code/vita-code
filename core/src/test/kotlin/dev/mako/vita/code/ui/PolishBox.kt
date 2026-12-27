package dev.mako.vita.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.Vita

/** A message box as plain as it gets, to try the polish on. */
@Composable
internal fun PolishBox(field: TextFieldState, state: PolishState, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    val layout = androidx.compose.runtime.remember { arrayOf<(() -> TextLayoutResult?)?>(null) }
    SideEffect {
        state.shown(layout, { layout[0]?.invoke() }, { scroll.value })
    }
    Column(modifier.fillMaxWidth().background(Vita.colors.raised, Shapes.card).polishEdge(state, Shapes.card, Vita.colors.raised).padding(12.dp)) {
        BasicTextField(
            field, Modifier.fillMaxWidth().padding(12.dp, 6.dp, 12.dp, 12.dp).heightIn(min = 25.dp), textStyle = Vita.type.body.copy(color = Vita.colors.ink), scrollState = scroll,
            lineLimits = TextFieldLineLimits.MultiLine(1, 8), cursorBrush = SolidColor(Vita.colors.accent), onTextLayout = { layout[0] = it },
            decorator = { inner -> Box(Modifier.polishText(state).clipToBounds()) { inner() } },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { Icon(Icons.Plus, size = 21.dp, color = Vita.colors.muted) }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(44.dp).polishButton(state), contentAlignment = Alignment.Center) { Icon(if (state.landed > 0) Icons.Back else Icons.Pencil, size = 21.dp, color = if (state.busy) Vita.colors.ink else Vita.colors.muted) }
            Box(Modifier.size(42.dp).background(Vita.colors.accent, CircleShape))
        }
    }
}
