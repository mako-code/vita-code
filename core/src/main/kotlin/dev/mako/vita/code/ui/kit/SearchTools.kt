package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.namedPress
import dev.mako.vita.code.ui.theme.Vita

private val FieldHeight = 50.dp

/** The ground of a search field, with its glass, for the field itself and for what stands in for it on a list. */
@Composable
fun SearchFrame(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) = Row(
    modifier.heightIn(min = FieldHeight).background(Vita.colors.raised, Squircle(18.dp)).padding(start = 16.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
) {
    Icon(Icons.Search, size = 19.dp, color = Vita.colors.muted)
    content()
}

/**
 * Above every list: the field that leads to its search, and at its end what the list shows. [words] stand in the
 * field. [search] and [filter] say what a touch does. The filter is white while it holds something back, like
 * everything somebody has chosen.
 */
@Composable
fun SearchTools(words: String, search: String, filter: String, filtered: Boolean, modifier: Modifier = Modifier, field: Modifier = Modifier, onSearch: () -> Unit, action: (@Composable () -> Unit)? = null, onFilter: (Origin) -> Unit) {
    SearchTools(filter, filtered, modifier.then(field), onFilter, action) { place ->
        SearchFrame(place.namedPress(search) { onSearch() }) { Text(words, Vita.type.body, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 1) }
    }
}

/** Share the filter and its space with lists that search in place. */
@Composable
fun SearchTools(filter: String, filtered: Boolean, modifier: Modifier = Modifier, onFilter: (Origin) -> Unit, action: (@Composable () -> Unit)? = null, field: @Composable (Modifier) -> Unit) {
    val origin = rememberOrigin(corner = 14.dp, side = 0.dp)
    Row(modifier.fillMaxWidth().background(Vita.colors.raised, Squircle(18.dp)), verticalAlignment = Alignment.CenterVertically) {
        field(Modifier.weight(1f))
        action?.invoke()
        FilterTool(filter, filtered, Modifier.menuOrigin(origin)) { onFilter(origin) }
    }
}

/** The sign at the end of the field. As big as a finger needs it, and its ground a little smaller than the field. */
@Composable
private fun FilterTool(label: String, filtered: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) = Box(
    Modifier.namedPress(label) { onClick() }.size(FieldHeight).padding(4.dp).then(modifier).background(if (filtered) Vita.colors.accent else Vita.colors.raised, Squircle(14.dp)),
    contentAlignment = Alignment.Center,
) { Icon(Icons.Filter, color = if (filtered) Vita.colors.onAccent else Vita.colors.muted) }

/** A search field that stays where it is while somebody types. [onSubmit] hears the keyboard's own search key. */
@Composable
fun SearchField(value: String, label: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, onSubmit: (() -> Unit)? = null) = BasicTextField(
    value, onChange, modifier.semantics { contentDescription = label },
    textStyle = Vita.type.body.copy(color = Vita.colors.ink), cursorBrush = SolidColor(Vita.colors.ink), singleLine = true,
    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
    keyboardActions = if (onSubmit == null) KeyboardActions.Default else KeyboardActions(onSearch = { onSubmit() }),
    decorationBox = { field ->
        SearchFrame {
            Box(Modifier.weight(1f)) {
                if (value.isEmpty()) Text(label, Vita.type.body, Modifier.clearAndSetSemantics { }, color = Vita.colors.muted, maxLines = 1)
                field()
            }
            if (value.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.core_clear_search), tint = Vita.colors.muted) { onChange("") }
        }
    },
)
