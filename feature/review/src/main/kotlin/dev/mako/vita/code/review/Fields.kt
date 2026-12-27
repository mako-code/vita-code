package dev.mako.vita.code.review

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyListState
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.reference
import dev.mako.vita.protocol.review.Completion
import dev.mako.vita.protocol.review.FilterOptions
import dev.mako.vita.protocol.review.PullCapabilities
import dev.mako.vita.protocol.review.completionAt
import dev.mako.vita.protocol.take
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A tab stays composed while hidden, and its search field can scroll out of the list. */
@Composable
internal fun ListSearchKeys(list: LazyListState, searching: Boolean, find: () -> Unit, close: () -> Unit) {
    val shown = LocalTabShown.current
    val frame = LocalHomeFrame.current
    BackHandler(enabled = searching && shown && !frame.under, onBack = close)
    OnScreenKey(ScreenKey.Find, enabled = shown && !frame.covered) {
        find()
        list.requestScrollToItem(0)
    }
}

/** The search field of a list. Back hides the keyboard first and closes the search after that. */
@Composable
fun SearchLine(value: String, label: String, onChange: (String) -> Unit, onSubmit: () -> Unit, below: Dp = 12.dp, /** Counts how often somebody wanted to search. Each time the cursor goes into the field. */ asked: Int = 0, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(asked) { focus.requestFocus() }
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = below), verticalAlignment = Alignment.CenterVertically) {
        SearchField(value, label, onChange, Modifier.weight(1f).focusRequester(focus)) { keyboard?.hide(); onSubmit() }
        QuietAction(say(R.string.review_cancel), Modifier.semantics { contentDescription = say(R.string.review_close_search) }, onClick = onClose)
    }
}

/** Who and what a text field can suggest while someone types `@`, `#` or `!`. */
class Suggestions(val connection: EnvironmentConnection, val projectId: String, val capabilities: PullCapabilities)

/** A field for writing Markdown. Names and references are suggested above the keyboard as they are typed. */
@Composable
fun WritingField(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    suggestions: Suggestions? = null,
    singleLine: Boolean = false,
    minHeight: androidx.compose.ui.unit.Dp = 48.dp,
    maxLines: Int = if (singleLine) 1 else 12,
    maxLength: Int = 65_536,
    style: TextStyle = Vita.type.body,
    fill: Color = Vita.colors.lifted,
    focused: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
) {
    var field by remember { mutableStateOf(TextFieldValue(value, TextRange(value.length))) }
    if (field.text != value) field = field.copy(value, TextRange(value.length))
    val focus = remember { FocusRequester() }
    if (focused) LaunchedEffect(Unit) { focus.requestFocus() }
    var closed by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val typing = suggestions?.let { completionAt(field.text, field.selection.end, it.capabilities.mentions == true, it.capabilities.referenceSigils.orEmpty()) }
        ?.takeIf { field.selection.collapsed && closed != field.text to it.start }
    Column(modifier) {
        if (typing != null) {
            Completions(typing, suggestions) { insert ->
                val after = field.text.getOrNull(typing.end)
                val space = if (after == ')' || after == ' ') "" else " "
                val text = field.text.replaceRange(typing.start, typing.end, insert + space)
                val caret = typing.start + insert.length + if (after == ')') 0 else 1
                field = TextFieldValue(text, TextRange(caret.coerceAtMost(text.length)))
                closed = text to typing.start
                onChange(text)
            }
        }
        BasicTextField(
            field,
            {
                if (it.text.length > maxLength) return@BasicTextField
                field = it
                if (it.text != value) onChange(it.text)
            },
            Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
            textStyle = style.copy(color = Vita.colors.ink), cursorBrush = SolidColor(Vita.colors.ink), singleLine = singleLine, maxLines = maxLines,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            decorationBox = { inner ->
                Row(Modifier.heightIn(min = minHeight).background(fill, Shapes.field).padding(start = 12.dp, end = if (trailing == null) 12.dp else 0.dp), verticalAlignment = if (minHeight > 60.dp) Alignment.Top else Alignment.CenterVertically) {
                    Box(Modifier.weight(1f).padding(vertical = 11.dp)) {
                        if (field.text.isEmpty()) Text(label, style, color = Vita.colors.faint, maxLines = if (singleLine) 1 else 3)
                        inner()
                    }
                    trailing?.invoke()
                }
            },
        )
    }
}

@Composable
private fun Completions(typing: Completion, from: Suggestions, onPick: (String) -> Unit) {
    var found by remember { mutableStateOf<FilterOptions?>(null) }
    LaunchedEffect(typing.sigil, typing.query) {
        if (typing.query.isNotEmpty()) delay(250)
        runCatching {
            from.connection.ask("pullRequests.filterOptions", buildJsonObject {
                put("kind", if (typing.sigil == '@') "authors" else "references")
                put("projectId", from.projectId)
                if (typing.sigil != '@') put("sigil", typing.sigil.toString())
                if (typing.query.isNotEmpty()) put("query", typing.query.take(100))
            }, FilterOptions.serializer())
        }.onSuccess { found = it }.onFailure { if (it is kotlinx.coroutines.CancellationException) throw it }
    }
    val query = typing.query.lowercase()
    val options = if (typing.sigil == '@') {
        found?.authors.orEmpty().filter { query in it.login.lowercase() || query in it.name.orEmpty().lowercase() }.take(6).map { Triple("@${it.login}", it.name.orEmpty(), it.login) }
    } else {
        found?.references.orEmpty().filter { query in it.reference.lowercase() || query in it.title.lowercase() }.take(6).map { Triple(it.reference, it.title, it.reference) }
    }
    if (options.isEmpty()) return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (insert, detail, _) ->
            Column(Modifier.heightIn(min = 48.dp).press { onPick(insert) }.background(Vita.colors.lifted, Shapes.tile).padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.Center) {
                Text(insert, Vita.type.label, maxLines = 1)
                if (detail.isNotEmpty()) Text(detail.take(40), Vita.type.small, color = Vita.colors.muted, maxLines = 1)
            }
        }
    }
}
