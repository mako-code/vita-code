package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita

/** What a [FindBar] says: what is searched, and the names of its buttons. */
class FindWords(val label: String, val close: String, val previous: String, val next: String)

/**
 * Takes the place of a page's header while something is looked for on it. [result] says which hit is shown and of how many.
 * [onStep] goes on by one hit, or back. The field has the focus at once, and again whenever [asked] is another number.
 */
@Composable
fun FindBar(query: String, onQuery: (String) -> Unit, words: FindWords, result: String, found: Boolean, onStep: (Int) -> Unit, asked: Int = 0, onClose: () -> Unit) {
    val colors = Vita.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(asked) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 4.dp).heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(Icons.Close, words.close, onClick = onClose)
        BasicTextField(
            query, onQuery, Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = words.label },
            textStyle = Vita.type.row.copy(color = colors.ink), singleLine = true, cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions { onStep(1) },
            decorationBox = { field ->
                if (query.isEmpty()) Text(words.label, Vita.type.row, color = colors.faint, maxLines = 1)
                field()
            },
        )
        if (query.isNotBlank()) {
            // The row measures this before the field. Leave 48 dp for it and for each arrow.
            val space = Modifier.layout { measurable, constraints ->
                val width = (constraints.maxWidth - 3 * 48.dp.roundToPx()).coerceAtLeast(0)
                val label = measurable.measure(constraints.copy(maxWidth = width))
                layout(label.width, label.height) { label.placeRelative(0, 0) }
            }
            Text(result, Vita.type.small.copy(fontFeatureSettings = "tnum"), space.padding(horizontal = 6.dp).horizontalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.muted, maxLines = 1)
        }
        IconButton(Icons.ChevronUp, words.previous, tint = if (found) colors.ink else colors.faint) { onStep(-1) }
        IconButton(Icons.Chevron, words.next, tint = if (found) colors.ink else colors.faint) { onStep(1) }
    }
}
