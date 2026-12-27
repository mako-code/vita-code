package dev.mako.vita.code.review

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.file.Quiet
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.kit.NameAndValue
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.label

/** One of many: a page of the menu whose value says what holds now. */
internal fun <T> choices(name: String, options: List<Pair<T, String>>, selected: T, icon: String? = null, onPick: (T) -> Unit): Page =
    Page(name, options.find { it.first == selected }?.second, icon) { listOf(options.map { (value, words) -> Act(words, chosen = value == selected) { onPick(value) } }) }

/** On or off. The menu shows the new state for a moment before it closes. */
internal fun toggle(name: String, on: Boolean, icon: String? = null, onChange: (Boolean) -> Unit): Act {
    fun word(on: Boolean) = say(if (on) R.string.review_ticked else R.string.review_unticked)
    return Act(name, word(on), icon, done = word(!on)) { onChange(!on) }
}

/** What can be done with anything that has an address on a host. */
internal fun addressStrip(url: String, host: String?, context: Context, navigator: Navigator): List<Act> = listOf(
    Act(say(R.string.review_share), icon = Icons.Share) { Links.share(context, url) },
    Act(say(R.string.review_copy_link), icon = Icons.Link) { Links.copy(context, url); navigator.toast(say(R.string.review_link_copied)) },
    Act(if (host == null) say(dev.mako.vita.code.core.R.string.core_menu_browser) else say(dev.mako.vita.code.core.R.string.core_menu_on_github, host), icon = Icons.Globe) { Links.browse(context, url) },
)

/** A row whose value answers most, and which opens into its menu for the rest. */
@Composable
internal fun MenuRow(name: String, value: String?, trailing: (@Composable () -> Unit)? = null, menu: () -> Menu) {
    val origin = rememberOrigin(16.dp, 0.dp)
    val menus = LocalMenus.current
    ValueRow(name, value, Modifier.menuOrigin(origin), trailing = trailing) { menus.open(menu(), origin) }
}

/** A list to search and pick from, inside a menu. Its rows know themselves which of them hold. */
@Composable
internal fun PickPanel(query: String, onQuery: (String) -> Unit, label: String, note: String? = null, empty: String? = null, rows: LazyListScope.() -> Unit) = Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
    TextBox(query, onQuery, label, Modifier.padding(horizontal = 8.dp), leading = Icons.Search)
    if (note != null) Text(note, Vita.type.small, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = Vita.colors.muted)
    LazyColumn(Modifier.fillMaxWidth().padding(top = 6.dp).heightIn(max = 336.dp)) {
        rows()
        if (empty != null) item(key = "empty") { Text(empty, Vita.type.body, Modifier.padding(horizontal = 20.dp, vertical = 14.dp), color = Vita.colors.muted) }
    }
}

/** One line of a [PickPanel]. The one that holds has the white bar, or a tick where several can. */
@Composable
internal fun PickLine(name: String, on: Boolean, several: Boolean = false, detail: String? = null, tone: dev.mako.vita.protocol.review.Tone = dev.mako.vita.protocol.review.Tone.Plain, leading: (@Composable () -> Unit)? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = Vita.colors
    val white = on && !several
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp).then(if (white) Modifier.background(colors.accent, Shapes.tile) else Modifier)
            .semantics(mergeDescendants = true) { selected = on }.touchRow(enabled, inset = 0.dp, onClick = onClick).heightIn(min = 48.dp).padding(start = 12.dp, end = if (several) 0.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        leading?.invoke()
        Box(Modifier.weight(1f)) {
            NameAndValue(
                name = { Text(name, Vita.type.row, color = if (white) colors.onAccent else colors.ink, maxLines = 2) },
                value = if (detail.isNullOrEmpty()) null else ({ Text(detail, Vita.type.value, color = if (white) colors.onAccent else colors.of(tone), maxLines = 1) }),
            )
        }
        if (several) Tick(on, name)
    }
}

/** What stands in a bar that holds picked lines: which they are, and what to do with them. All but the [main] thing are signs, since the words need the room. */
@Composable
internal fun LinesBar(name: String, detail: String?, main: DockAct, onCopy: (() -> Unit)?, onQuote: (() -> Unit)? = null, onDrop: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(9.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
) {
    IconButton(Icons.Close, say(R.string.review_drop_lines), tint = Vita.colors.muted, onClick = onDrop)
    Column(Modifier.weight(1f).semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }) {
        Text(name, Vita.type.label, maxLines = 1)
        if (detail != null) Text(detail, Vita.type.tiny, color = Vita.colors.muted, maxLines = 1)
    }
    if (onCopy != null) IconButton(Icons.Copy, say(dev.mako.vita.code.core.R.string.core_menu_copy), onClick = onCopy)
    if (onQuote != null) IconButton(Icons.Quote, say(R.string.review_quote), onClick = onQuote)
    Button(main.name, Modifier.padding(start = 4.dp), enabled = main.enabled, onClick = main.run)
}
