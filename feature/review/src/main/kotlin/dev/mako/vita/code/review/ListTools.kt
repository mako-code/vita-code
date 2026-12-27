package dev.mako.vita.code.review

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.SearchTools
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.viewNameError
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The search and the filter, as over the threads, and below them the choice made most, always in sight. What the filter leaves is said in the field. */
@Composable
internal fun ListTools(shows: String, search: String, filtered: Boolean, options: List<String>, selected: Int, onSearch: () -> Unit, onFilter: (Origin) -> Unit, onSelect: (Int) -> Unit) =
    Column(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SearchTools(if (filtered) shows else say(R.string.review_search), search, say(R.string.review_filters), filtered, onSearch = onSearch, onFilter = onFilter)
        Segments(options, selected, onSelect = onSelect)
    }

/**
 * How rows go to a new place: on a spring when one of them comes or goes, and at once when what stands [above] them
 * grows or shrinks. That does so at once too, and rows that followed later would lie over it on their way.
 */
@Composable
internal fun rowMotion(above: Any): FiniteAnimationSpec<IntOffset>? {
    var still by remember(above) { mutableStateOf(true) }
    LaunchedEffect(above) {
        delay(250)
        still = false
    }
    return if (still) null else Springs.spatial()
}

/** Goes back to where the list was [before] its search, once it is [whole] again. A shorter one has no such place. */
internal suspend fun LazyListState.returnTo(before: Pair<Int, Int>, whole: () -> Boolean) {
    withTimeoutOrNull(1_000) { snapshotFlow(whole).first { it } }
    // The rows come with the next frame, and going to a place is read by the one after.
    withFrameNanos { }
    scrollToItem(before.first, before.second)
}

/** Sets of filters kept under a name. */
@Stable
internal class Views(
    val all: List<Pair<String, String>>, val current: String?, val modified: Boolean, private val worthSaving: Boolean, private val suggestion: String,
    private val onPick: (String) -> Unit, private val onSave: (String) -> Unit, private val onUpdate: (String) -> Unit, private val onRename: (String, String) -> Unit, private val onDelete: (String) -> Unit,
) {
    val name: String? get() = all.find { it.first == current }?.second

    /** Null while there is none, and nothing worth keeping either. */
    fun page(navigator: Navigator): Page? {
        if (all.isEmpty() && !worthSaving) return null
        val name = name
        return Page(say(R.string.review_views), if (name != null && modified) "$name *" else name, Icons.View) {
            listOf(
                all.map { (id, label) -> Act(label, icon = Icons.View, chosen = id == current) { onPick(id) } },
                listOfNotNull(
                    if (name != null && modified) Act(say(R.string.review_view_update, name), icon = Icons.SaveView) { onUpdate(current!!) } else null,
                    Act(say(R.string.review_view_save_this), icon = Icons.SaveView) { navigator.sheet { close -> NameSheet(say(R.string.review_view_save), suggestion, all, null, close, onSave) } },
                    if (name != null) Act(say(R.string.review_view_rename_named, name), icon = Icons.Rename) { navigator.sheet { close -> NameSheet(say(R.string.review_view_rename), name, all, current, close) { onRename(current!!, it) } } } else null,
                ),
                if (name == null) emptyList() else listOf(Ask(say(R.string.review_view_delete_named, name), say(R.string.review_view_delete_ask, name), say(R.string.review_delete), icon = Icons.Trash) { onDelete(current!!) }),
            )
        }
    }
}

@Composable
private fun NameSheet(title: String, first: String, taken: List<Pair<String, String>>, editing: String?, close: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(first) }
    var problem by remember { mutableStateOf<String?>(null) }
    SheetBody(title) {
        TextBox(name, { name = it; problem = null }, say(R.string.review_view_name))
        if (problem != null) Text(problem!!, Vita.type.small, Modifier.padding(start = 4.dp, top = 8.dp), color = Vita.colors.rose)
        Button(say(R.string.review_save), Modifier.fillMaxWidth().padding(top = 16.dp)) {
            problem = viewNameError(name, taken, editing)
            if (problem == null) {
                onDone(name.trim())
                close()
            }
        }
    }
}

/** One of many, with a search on top once there are too many to look through. */
internal fun <T> pickOne(name: String, options: List<Pair<T, String>>, selected: T, icon: String? = null, onPick: (T) -> Unit): Entry {
    if (options.size < 12) return choices(name, options, selected, icon, onPick)
    return Panel(name, options.find { it.first == selected }?.second, icon) { close ->
        var query by remember { mutableStateOf("") }
        val found = options.filter { folded(query.trim()) in folded(it.second) }
        PickPanel(query, { query = it }, say(R.string.review_search), empty = if (found.isEmpty()) say(R.string.review_nothing_matches) else null) {
            items(found) { (value, words) -> PickLine(words, value == selected) { close(); onPick(value) } }
        }
    }
}
