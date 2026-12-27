package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.theme.Vita

private fun inWords(value: Double): String = java.text.NumberFormat.getInstance().format(value)

/** Marks for the whole numbers of [range], with every [every]th one named. */
fun wholeNumbers(range: IntRange, every: Int) = Scale(range.last - range.first + 1, { range.first + it }, { if ((range.first + it) % every == 0) Mark.Whole else Mark.Small }) { at ->
    (range.first + at).takeIf { it % every == 0 }?.let { inWords(it.toDouble()) }
}

/** Marks for text sizes in half points. Every [every]th whole point is named, so that large names keep apart. */
fun halfPoints(range: IntRange, every: Int = 1) = Scale(range.last - range.first + 1, { range.first + it }, { if ((range.first + it) % 2 == 0) Mark.Whole else Mark.Small }) { at ->
    (range.first + at).takeIf { it % (2 * every) == 0 }?.let { inWords(it / 2.0) }
}

/**
 * A number on a ruler. Its [figure] rolls, and a touch on it types another one, which [onType] understands.
 * [about] says in words what the number means.
 */
@Composable
fun <T> NumberDial(
    name: String, scale: Scale<T>, index: Int, figure: String, modifier: Modifier = Modifier, unit: String? = null, about: String? = null, between: Float = 0f, enabled: Boolean = true,
    describe: (T) -> String, onType: (Double) -> Unit, onChange: (Int) -> Unit,
) = Column(modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
    var typing by remember { mutableStateOf(false) }
    val now = describe(scale.at(index.coerceIn(0, scale.size - 1)))
    if (typing) Typed(name, figure) { typed ->
        typing = false
        typed?.replace(',', '.')?.toDoubleOrNull()?.let(onType)
    } else Row(
        Modifier.heightIn(min = 78.dp).touchWords(enabled) { typing = true }
            .clearAndSetSemantics {
                contentDescription = name
                stateDescription = now
                role = Role.Button
                if (enabled) onClick { typing = true; true }
            },
    ) {
        Figures(figure, Vita.type.figure, Modifier.alignByBaseline(), color = if (enabled) Vita.colors.ink else Vita.colors.faint, align = Alignment.CenterHorizontally)
        if (unit != null) Text(unit, Vita.type.unit, Modifier.alignByBaseline().padding(start = 8.dp), color = Vita.colors.muted)
    }
    if (about != null) Text(about, Vita.type.value.copy(textAlign = TextAlign.Center), Modifier.padding(horizontal = 20.dp).padding(top = 2.dp), color = Vita.colors.muted)
    if (enabled) Ruler(scale, index, Modifier.padding(top = 18.dp).semantics { contentDescription = name }, between, describe = describe, onChange = onChange)
}

@Composable
private fun Typed(name: String, before: String, onDone: (String?) -> Unit) {
    var typed by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val seen = remember { booleanArrayOf(false) }
    val told = remember { booleanArrayOf(false) }
    // The key on the keyboard takes the field away, which then loses its focus, too.
    fun done() { if (!told[0]) { told[0] = true; onDone(typed.ifEmpty { null }) } }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        typed, { next -> typed = next.filter { it.isDigit() || it == '.' || it == ',' }.take(6) },
        Modifier.fillMaxWidth().focusRequester(focus).onFocusChanged { if (it.isFocused) seen[0] = true else if (seen[0]) done() }.semantics { contentDescription = name },
        textStyle = Vita.type.figure.copy(color = Vita.colors.ink, textAlign = TextAlign.Center), singleLine = true, cursorBrush = SolidColor(Vita.colors.teal),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done), keyboardActions = KeyboardActions { done() },
        decorationBox = { field ->
            Box(contentAlignment = Alignment.Center) {
                if (typed.isEmpty()) Text(before, Vita.type.figure.copy(textAlign = TextAlign.Center), Modifier.clearAndSetSemantics { }, color = Vita.colors.faint, maxLines = 1)
                field()
            }
        },
    )
}
